package com.heforgor.moneynote.ledger

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.util.UUID

internal class PcLedgerApi(context: Context, private val db: LedgerDatabase = LedgerDatabase.open(context)) {
    private val preferences = CategoryPreferences(context)
    private val repository = LedgerRepository(db) { preferences.read()[it] ?: true }
    private val dao = db.ledger()
    private val assets = AssetStore(db)

    suspend fun handle(method: String, path: String, body: String): JSONObject = when {
        method == "GET" && path == "/api/session" -> obj("ok" to true)
        method == "POST" && path == "/api/state" -> db.withTransaction { state(JSONObject(body)) }
        method == "POST" && path == "/api/draft" -> db.withTransaction { draft(JSONObject(body)) }
        method == "POST" && path == "/api/write" -> db.withTransaction { write(JSONObject(body)) }
        else -> throw PcProblem(404, "지원하지 않는 요청입니다.")
    }

    private suspend fun snapshot() = LedgerSnapshot(
        dao.observeTrades().first(), dao.observeCategories().first(), dao.assetList(), dao.observeTags().first(),
        dao.observeMemos().first(), dao.observeBudgets().first(), preferences.read(), db.assetData().observeSettings().first()
    )

    private suspend fun state(input: JSONObject): JSONObject {
        val month = YearMonth.parse(input.getString("month"))
        val range = monthRange(month)
        val state = snapshot()
        val orderedAssets = state.assetSettings.ordered(state.assets)
        val monthTrades = state.trades.filter { it.day in range }
        val view = input.optString("view")
        val categories = state.categories.associateBy(Category::id)
        val parent = categories.mapValues { it.value.parentId }
        val asset = input.optional("asset")
        val category = input.optional("category")
        val kind = input.optional("kind")?.let(TradeKind::valueOf)
        val query = input.optString("query").take(300)
        val candidates = if (view == "search" && input.optBoolean("all")) state.trades else monthTrades
        val matched = if (view == "search") LedgerSearchIndex(candidates).results(query).filter {
            (asset == null || assetMatches(it, setOf(asset))) &&
                (category == null || categoryMatches(it, setOf(category), parent)) &&
                (kind == null || it.kind == kind)
        } else if (view == "daily" && input.optional("day") != null) {
            val day = LocalDate.parse(input.getString("day")).toEpochDay()
            monthTrades.filter { it.day == day }
        } else monthTrades
        val today = LocalDate.now()
        val result = obj(
            "today" to today.toString(),
            "assets" to array(orderedAssets.map {
                if (view == "assets") assetItem(it, state, today)
                else obj("id" to it.id, "name" to it.name, "active" to it.active, "deleted" to state.assetSettings.profile(it.id).deleted)
            }),
            "groups" to array(state.assetSettings.groupsIncludingDefaults().filterNot(AssetGroup::deleted).map {
                obj("id" to it.id, "name" to it.name, "kind" to it.kind.name)
            }),
            "categories" to array(state.categories.map {
                obj("id" to it.id, "name" to it.name, "icon" to it.icon, "kind" to it.kind.name, "active" to
                    (it.selectable(categories[it.parentId]) && (it.parentId == null || state.showSubcategories(it.kind))))
            }),
            "tags" to array(state.tags.map { obj("id" to it.id, "name" to it.name, "active" to it.active) }),
            "summary" to totalJson(totals(matched))
        )
        when (view) {
            "assets" -> {
                val total = assetTotals(state, today)
                result.put("assetTotals", obj("assets" to total.assets.toString(), "debt" to total.debt.toString(), "net" to total.net.toString()))
            }
            "budgets" -> result.put("budgets", array(budgetUsage(state.budgets, state.categories, monthTrades).map {
                val item = it.budget
                obj("id" to item.id, "categoryId" to item.categoryId, "amount" to item.amount.toString(),
                    "used" to it.spent.toString(), "remaining" to it.remaining.toString(), "stamp" to budgetStamp(item))
            }))
            "memos" -> result.put("memos", array(state.memos.filter { it.day in range }.map {
                obj("id" to it.id, "day" to LocalDate.ofEpochDay(it.day).toString(), "title" to it.title, "body" to it.body,
                    "color" to it.color.name, "pinned" to it.pinned, "stamp" to memoStamp(it))
            }))
            "favorites" -> result.put("favorites", array(db.tools().favorites().map {
                obj("id" to it.sourceId, "title" to it.title, "kind" to it.kind.name, "assetId" to it.assetId,
                    "categoryId" to it.categoryId, "amount" to it.amount)
            }))
            "year" -> {
                val values = ledgerMonths(month.year, state.trades)
                result.put("summary", totalJson(totals(state.trades.filter { it.day in yearRange(month.year) })))
                result.put("points", array((12 downTo 1).map {
                    val key = YearMonth.of(month.year, it)
                    totalJson(values[key] ?: emptyLedgerTotals).put("key", key.toString())
                }))
            }
            "calendar" -> result.put("points", array(monthTrades.groupBy(Trade::day).map { (day, trades) ->
                totalJson(totals(trades)).put("key", LocalDate.ofEpochDay(day).toString())
            }))
            "stats" -> {
                val groups = monthTrades.filter { it.kind != TradeKind.TRANSFER }
                    .groupBy { it.kind to (parent[it.categoryId] ?: it.categoryId) }
                result.put("points", array(groups.map { (group, entries) ->
                    obj("kind" to group.first.name, "name" to (categories[group.second]?.name ?: "분류 없음"),
                        "amount" to entries.fold(BigInteger.ZERO) { sum, trade -> sum + trade.amount.toBigInteger() }.toString())
                }))
            }
            "daily", "search" -> {
                val offset = input.optInt("offset", 0).coerceAtLeast(0)
                result.put("count", matched.size)
                result.put("trades", array(matched.drop(offset).take(100).map {
                    obj("id" to it.id, "day" to LocalDate.ofEpochDay(it.day).toString(),
                        "time" to LocalTime.ofSecondOfDay(it.minute * 60L).toString(), "kind" to it.kind.name,
                        "assetId" to it.assetId, "destinationId" to it.destinationId, "categoryId" to it.categoryId,
                        "amount" to it.amount.toString(), "title" to it.title, "linkedFee" to (it.transferId != null))
                }))
            }
        }
        return result
    }

    private suspend fun draft(input: JSONObject): JSONObject {
        val id = input.getString("id")
        val mode = input.optString("mode")
        if (mode == "favorite") {
            val favorite = db.tools().favorites().firstOrNull { it.sourceId == id }
                ?: throw PcProblem(404, "등록된 내역을 찾을 수 없습니다.")
            return draftJson(favorite.draft()).put("id", UUID.randomUUID().toString()).put("favoriteId", id)
        }
        val trade = dao.trade(id) ?: throw PcProblem(404, "거래를 찾을 수 없습니다.")
        val base = repository.load(trade.transferId ?: id)
        val current = requireNotNull(dao.trade(base.id))
        val expected = tradeStamp(current, base)
        if (mode == "copy") {
            val now = LocalDateTime.now()
            return draftJson(base.copy(id = UUID.randomUUID().toString(), day = now.toLocalDate(),
                time = now.toLocalTime(), revision = null)).put("copyFrom", base.id).put("copyStamp", expected)
        }
        return draftJson(base).put("stamp", expected)
    }

    private suspend fun write(input: JSONObject): JSONObject {
        val id = input.getString("id")
        val expected = input.optional("stamp")
        val action = input.getString("action")
        when (action) {
            "trade", "deleteTrade" -> {
                val trade = dao.trade(id)
                val original = trade?.let {
                    if (it.transferId != null) throw PcProblem(409, "연결된 이체에서 수정하세요.")
                    repository.load(id)
                }
                checkStamp(expected, trade?.let { tradeStamp(it, requireNotNull(original)) })
                if (action == "deleteTrade") repository.delete(id, requireNotNull(trade).revision)
                else {
                    if (original == null) newId(id)
                    val copySource = input.optional("copyFrom")
                    val photos = if (original != null) original.photos else if (copySource != null) {
                        val source = dao.trade(copySource) ?: throw PcProblem(409, "복사 원본을 찾을 수 없습니다.")
                        checkStamp(input.optional("copyStamp"), tradeStamp(source, repository.load(copySource)))
                        repository.copyDraft(copySource).photos
                    } else emptyList()
                    val selectedTags = input.optJSONArray("tagIds") ?: JSONArray()
                    require(selectedTags.length() <= 300)
                    repository.save(TradeDraft(id = id, revision = original?.revision, kind = TradeKind.valueOf(input.getString("kind")),
                        day = LocalDate.parse(input.getString("day")), time = LocalTime.parse(input.getString("time")),
                        amount = input.getString("amount"), categoryId = input.optional("categoryId"),
                        assetId = input.optional("assetId"), destinationId = input.optional("destinationId"),
                        title = input.limited("title", 300), memo = input.limited("memo", 4_000),
                        tagIds = (0 until selectedTags.length()).map(selectedTags::getString).toSet(), photos = photos,
                        feeAmount = input.optString("feeAmount")))
                }
            }
            "favoriteOn", "favoriteOff" -> {
                val favorites = db.tools().favorites()
                if (action == "favoriteOff") db.tools().deleteFavorite(id)
                else {
                    val item = dao.trade(id) ?: throw PcProblem(404, "거래를 찾을 수 없습니다.")
                    val base = repository.load(item.transferId ?: id)
                    checkStamp(expected, tradeStamp(requireNotNull(dao.trade(base.id)), base))
                    db.tools().insertFavorite(FavoriteTrade.from(base, (favorites.maxOfOrNull(FavoriteTrade::position) ?: -1) + 1))
                }
            }
            "budget", "deleteBudget" -> {
                val item = dao.budget(id)
                checkStamp(expected, item?.let(::budgetStamp))
                if (action == "deleteBudget") repository.deleteBudget(requireNotNull(item).id)
                else {
                    if (item == null) newId(id)
                    repository.saveBudget(Budget(id, input.optional("categoryId"), requireNotNull(parseAmount(input.getString("amount")))))
                }
            }
            "memo", "deleteMemo" -> {
                val item = dao.memo(id)
                checkStamp(expected, item?.let(::memoStamp))
                if (action == "deleteMemo") repository.deleteMemo(requireNotNull(item).id)
                else {
                    if (item == null) newId(id)
                    repository.saveMemo(DayMemo(id, LocalDate.parse(input.getString("day")).toEpochDay(),
                        input.limited("title", 300), input.limited("body", 8_000), MemoColor.valueOf(input.getString("color")),
                        input.getBoolean("pinned"), item?.createdAt ?: 0L, item?.updatedAt ?: 0L))
                }
            }
            "asset", "archiveAsset", "restoreAsset" -> {
                val state = snapshot()
                val item = state.assets.firstOrNull { it.id == id }
                val oldProfile = state.assetSettings.profile(id)
                val today = LocalDate.now()
                checkStamp(expected, item?.let { assetItem(it, state, today).getString("stamp") })
                if (action != "asset") assets.deleteOrRestore(requireNotNull(item).id, action == "archiveAsset")
                else {
                    if (item == null) newId(id)
                    val group = state.assetSettings.groupsIncludingDefaults().firstOrNull { it.id == input.getString("groupId") }
                        ?: throw PcProblem(400, "자산 그룹을 선택하세요.")
                    val name = input.limited("name", 36).trim()
                    val target = input.optional("target")?.let { requireNotNull(it.toLongOrNull()) }
                    val edited = item?.copy(name = name, active = input.getBoolean("active")) ?:
                        Asset(id, group.kind, name, 0L, (state.assets.maxOfOrNull(Asset::orderIndex) ?: -1) + 1, input.getBoolean("active"))
                    assets.saveInfo(edited, oldProfile.copy(memo = input.limited("memo", 1_000),
                        includeInTotal = input.getBoolean("include")), group, target, LocalDateTime.now())
                }
            }
            else -> throw PcProblem(404, "지원하지 않는 작업입니다.")
        }
        return obj("ok" to true)
    }

    private fun draftJson(draft: TradeDraft) = obj(
        "id" to draft.id, "kind" to draft.kind.name, "day" to draft.day.toString(),
        "time" to draft.time.withSecond(0).withNano(0).toString(), "amount" to draft.amount, "assetId" to draft.assetId,
        "destinationId" to draft.destinationId, "categoryId" to draft.categoryId, "title" to draft.title, "memo" to draft.memo,
        "feeAmount" to draft.feeAmount, "tagIds" to array(draft.tagIds.sorted()), "photoCount" to draft.photos.size
    )

    private fun tradeStamp(trade: Trade, draft: TradeDraft) =
        pcRecordStamp(draftJson(draft).put("revision", trade.revision.toString()).put("photoIds", array(draft.photos.map { it.id })))

    private fun memoStamp(item: DayMemo) =
        pcRecordStamp(array(listOf(item.id, item.day, item.title, item.body, item.color.name, item.pinned, item.createdAt, item.updatedAt)))

    private fun budgetStamp(item: Budget) = pcRecordStamp(array(listOf(item.id, item.categoryId, item.amount)))

    private fun assetItem(item: Asset, state: LedgerSnapshot, today: LocalDate): JSONObject {
        val profile = state.assetSettings.profile(item.id)
        val balance = assetBalance(item, state, today).toString()
        val view = obj("id" to item.id, "name" to item.name, "kind" to item.kind.name, "groupId" to state.assetSettings.groupFor(item),
            "balance" to balance, "memo" to profile.memo, "active" to item.active, "deleted" to profile.deleted,
            "include" to profile.includeInTotal)
        return view.put("stamp", pcRecordStamp(array(listOf(view.toString(), item.openingBalance, item.orderIndex))))
    }

    private fun checkStamp(expected: String?, actual: String?) {
        if (expected != actual) throw PcProblem(409, "이미 변경되었거나 저장된 항목입니다. 목록을 새로고침하세요.")
    }

    private fun newId(id: String) {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
    }
}

private fun totalJson(totals: Totals) =
    obj("income" to totals.income.toString(), "expense" to totals.expense.toString(), "net" to totals.net.toString())

private fun obj(vararg fields: Pair<String, Any?>) = JSONObject().apply {
    fields.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
}
private fun array(items: Iterable<Any?>) = JSONArray().apply { items.forEach { put(it ?: JSONObject.NULL) } }
private fun JSONObject.optional(key: String) = optString(key, "").takeUnless { isNull(key) || it.isBlank() }
private fun JSONObject.limited(key: String, limit: Int) = optString(key).also { require(it.length <= limit) }
internal fun pcRecordStamp(value: Any) =
    MessageDigest.getInstance("SHA-256").digest(value.toString().toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
