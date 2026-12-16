package com.heforgor.moneynote.ledger

import androidx.room.withTransaction
import java.time.LocalDate
import java.time.LocalTime

internal data class DraftPhoto(val id: String, val jpeg: ByteArray? = null)

internal data class TradeDraft(
    val id: String = ledgerId(),
    val revision: Long? = null,
    val kind: TradeKind = TradeKind.EXPENSE,
    val day: LocalDate = LocalDate.now(),
    val time: LocalTime = LocalTime.now().withSecond(0).withNano(0),
    val amount: String = "",
    val categoryId: String? = null,
    val assetId: String? = null,
    val destinationId: String? = null,
    val title: String = "",
    val tagIds: Set<String> = emptySet(),
    val memo: String = "",
    val photos: List<DraftPhoto> = emptyList(),
    val feeAmount: String = ""
)

internal const val MAX_PHOTOS = 12
internal const val MAX_PHOTO_BYTES = 600_000

internal enum class RequiredTradeField { AMOUNT, CATEGORY, ASSET, DESTINATION }

internal class TradeInputException(
    val draftId: String, val field: RequiredTradeField, message: String
) : IllegalArgumentException(message)

internal data class CategoryImpact(val descendants: Set<String>, val trades: Int, val budgets: Int) {
    val referenced get() = trades > 0 || budgets > 0
}

internal class CategoryPreferences(context: android.content.Context) {
    private val values = context.getSharedPreferences("ledger-category-display", android.content.Context.MODE_PRIVATE)

    fun read(): Map<TradeKind, Boolean> = listOf(TradeKind.INCOME, TradeKind.EXPENSE)
        .filter { values.contains(it.name) }.associateWith { values.getBoolean(it.name, false) }

    fun write(kind: TradeKind, enabled: Boolean): Boolean {
        require(kind != TradeKind.TRANSFER)
        return values.edit().putBoolean(kind.name, enabled).commit()
    }
}

internal class LedgerRepository(
    private val db: LedgerDatabase,
    private val showSubcategories: (TradeKind) -> Boolean = { true }
) {
    val dao = db.ledger()

    suspend fun seed() = db.withTransaction {
        val live = db.openHelper.writableDatabase
        val initialized = live.query("PRAGMA application_id").use { it.moveToFirst() && it.getInt(0) == MONEYNOTE_SQLITE_ID }
        if (initialized) return@withTransaction
        dao.seedAssets(AssetKind.existingGroups.map { Asset("default-${it.name}", it, it.label, 0, 0) })
        dao.seedCategories(
            defaults(TradeKind.INCOME, listOf(
                "💼 월급", "🧰 부수입", "💵 용돈", "🎁 상여", "📈 금융소득", "💰 기타"
            )) + defaults(TradeKind.EXPENSE, listOf(
                "🍚 식비", "☕ 카페/간식", "🚌 교통", "🧻 생활용품", "🛍️ 쇼핑", "🏠 주거/통신",
                "🩺 의료/건강", "🎬 문화/여가", "📚 교육", "💐 경조사", "🧾 기타"
            ))
        )
        live.execSQL("PRAGMA application_id = $MONEYNOTE_SQLITE_ID")
    }

    suspend fun load(id: String): TradeDraft = db.withTransaction {
        val requested = requireNotNull(dao.trade(id)) { "거래를 찾을 수 없습니다." }
        val entry = if (requested.transferId == null) requested else
            requireNotNull(dao.trade(requested.transferId)) { "연결된 이체를 찾을 수 없습니다." }
        TradeDraft(
            id = entry.id, revision = entry.revision, kind = entry.kind, day = LocalDate.ofEpochDay(entry.day),
            time = LocalTime.ofSecondOfDay(entry.minute * 60L), amount = entry.amount.toString(),
            categoryId = entry.categoryId, assetId = entry.assetId, destinationId = entry.destinationId,
            title = entry.title, tagIds = dao.tagIds(entry.id).toSet(), memo = entry.memo,
            photos = dao.photoIds(entry.id).map { DraftPhoto(it) },
            feeAmount = if (entry.kind == TradeKind.TRANSFER) dao.transferFee(entry.id)?.amount?.toString().orEmpty() else ""
        )
    }

    suspend fun copyDraft(id: String, dateTime: java.time.LocalDateTime? = null): TradeDraft = db.withTransaction {
        val saved = load(id)
        saved.copy(
            id = ledgerId(),
            revision = null,
            day = dateTime?.toLocalDate() ?: saved.day,
            time = dateTime?.toLocalTime()?.withSecond(0)?.withNano(0) ?: saved.time,
            photos = saved.photos.map { photo ->
                DraftPhoto(ledgerId(), requireNotNull(dao.photo(photo.id)) { "첨부 사진을 불러오지 못했습니다." })
            }
        )
    }

    suspend fun save(draft: TradeDraft) = db.withTransaction {
        write(prepare(draft))
    }

    suspend fun saveMessage(messageId: String, draft: TradeDraft) = db.withTransaction {
        require(draft.revision == null && db.tools().consumeMessages(listOf(messageId)) == 1) {
            "이미 처리한 문자입니다."
        }
        write(prepare(draft))
    }

    suspend fun saveBatch(drafts: List<TradeDraft>) = db.withTransaction {
        require(drafts.isNotEmpty() && drafts.all { it.revision == null } &&
            drafts.map { it.id }.distinct().size == drafts.size) { "저장할 임시 거래를 확인해 주세요." }
        // Validate the entire batch before writing any rows. SQLite rolls back even late write failures.
        val prepared = drafts.map { prepare(it) }
        for (trade in prepared) write(trade)
    }

    private data class PreparedTrade(
        val draft: TradeDraft, val entry: Trade, val removedPhotos: Set<String>, val fee: Long?
    )

    private suspend fun prepare(draft: TradeDraft): PreparedTrade {
        val previous = dao.trade(draft.id)
        require(previous?.revision == draft.revision && previous?.transferId == null) {
            "이미 변경된 거래이거나 연결된 이체에서 수정해야 하는 수수료입니다."
        }
        val fee = if (draft.feeAmount.isEmpty()) null else {
            require(draft.kind == TradeKind.TRANSFER) { "이체에만 수수료를 추가할 수 있습니다." }
            requireNotNull(parseAmount(draft.feeAmount)) { "수수료는 1원 이상의 유효한 금액을 입력하세요." }
        }
        val amount = parseTradeAmount(draft.amount, draft.kind)
            ?: throw TradeInputException(draft.id, RequiredTradeField.AMOUNT, "1원 이상의 유효한 금액을 입력하세요.")
        val assetId = requiredAsset(draft, draft.assetId, previous?.assetId, RequiredTradeField.ASSET)
        val destination = if (draft.kind == TradeKind.TRANSFER) {
            requiredAsset(draft, draft.destinationId, previous?.destinationId, RequiredTradeField.DESTINATION).also {
                if (it == assetId) throw TradeInputException(
                    draft.id, RequiredTradeField.DESTINATION, "출금 자산과 다른 입금 자산을 선택해 주세요."
                )
            }
        } else null
        val category = if (draft.kind == TradeKind.TRANSFER) null else {
            val item = draft.categoryId?.let { dao.category(it) }
            val parent = item?.parentId?.let { dao.category(it) }
            if (item == null || item.kind != draft.kind ||
                ((!item.selectable(parent) || (item.parentId != null && !showSubcategories(item.kind))) &&
                    item.id != previous?.categoryId)) {
                throw TradeInputException(draft.id, RequiredTradeField.CATEGORY, "분류를 선택해 주세요.")
            }
            item.id
        }
        val currentTags = dao.tagIds(draft.id).toSet()
        require(draft.tagIds.all { id -> dao.tag(id)?.let { it.active || id in currentTags } == true }) {
            "사용할 수 없는 태그가 있습니다."
        }
        val currentPhotos = dao.photoIds(draft.id).toSet()
        val photoIds = draft.photos.map { it.id }.toSet()
        require(photoIds.size == draft.photos.size && photoIds.size <= MAX_PHOTOS &&
            draft.photos.all { photo ->
                if (photo.id in currentPhotos) photo.jpeg == null
                else photo.jpeg?.size?.let { it in 1..MAX_PHOTO_BYTES } == true
            }) { "첨부 사진을 확인하세요." }
        val entry = Trade(
            draft.id, draft.kind, draft.day.toEpochDay(), draft.time.toSecondOfDay() / 60,
            amount, assetId, destination, category, draft.title.trim(), draft.memo,
            Math.addExact(previous?.revision ?: 0, 1)
        )
        return PreparedTrade(draft, entry, currentPhotos - photoIds, fee)
    }

    private suspend fun write(prepared: PreparedTrade) {
        val (draft, entry, removedPhotos, fee) = prepared
        if (draft.revision == null) dao.insertTrade(entry) else dao.updateTrade(entry)
        val previousFee = dao.transferFee(entry.id)
        if (fee != null) {
            val expense = Trade(
                id = previousFee?.id ?: ledgerId(), kind = TradeKind.EXPENSE, day = entry.day, minute = entry.minute,
                amount = fee, assetId = entry.assetId, destinationId = null, categoryId = null,
                title = "이체 수수료", memo = "", revision = Math.addExact(previousFee?.revision ?: 0L, 1L),
                transferId = entry.id
            )
            if (previousFee == null) dao.insertTrade(expense) else dao.updateTrade(expense)
        } else if (previousFee != null) {
            dao.deleteTrade(previousFee.id)
        }
        dao.clearTags(draft.id)
        dao.insertLinks(draft.tagIds.map { TradeTag(draft.id, it) })
        for (id in removedPhotos) dao.deletePhoto(draft.id, id)
        for (photo in draft.photos) {
            photo.jpeg?.let { dao.insertPhoto(TradePhoto(photo.id, draft.id, it)) }
        }
    }

    suspend fun delete(id: String, revision: Long) = db.withTransaction {
        val entry = dao.trade(id)
        require(entry?.revision == revision && entry.transferId == null) {
            "이미 변경되었거나 연결된 이체에서 삭제해야 하는 수수료입니다."
        }
        dao.deleteTrade(id)
    }

    suspend fun saveBudget(budget: Budget) = db.withTransaction {
        require(budget.amount in 1..MAX_AMOUNT) { "유효한 예산 금액을 입력하세요." }
        val previous = dao.budget(budget.id)
        if (budget.categoryId != null) {
            val category = dao.category(budget.categoryId)
            val parent = category?.parentId?.let { dao.category(it) }
            require(category?.kind == TradeKind.EXPENSE &&
                ((category.selectable(parent) && (category.parentId == null || showSubcategories(category.kind))) ||
                    previous?.categoryId == category.id)) {
                "사용할 수 있는 지출 분류를 선택하세요."
            }
        }
        require(dao.budgetFor(budget.categoryId)?.id?.let { it == budget.id } != false) {
            "이 분류에 설정된 예산이 이미 있습니다."
        }
        dao.putBudget(budget)
    }

    suspend fun deleteBudget(id: String) = db.withTransaction { dao.deleteBudget(id) }

    suspend fun saveMemo(memo: DayMemo) = db.withTransaction {
        require(memo.title.isNotBlank() || memo.body.isNotBlank()) { "메모 내용을 입력해 주세요." }
        val previous = dao.memo(memo.id)
        val now = System.currentTimeMillis()
        dao.putMemo(memo.copy(
            title = memo.title.trim(), createdAt = previous?.createdAt ?: now, updatedAt = now
        ))
    }

    suspend fun deleteMemo(id: String) = db.withTransaction { dao.deleteMemo(id) }

    suspend fun putCategories(categories: List<Category>) = db.withTransaction {
        dao.putCategories(categories)
    }

    suspend fun removeCategory(id: String, expected: CategoryImpact, destinationId: String?) = db.withTransaction {
        val item = requireNotNull(dao.category(id)) { "삭제할 분류가 없습니다." }
        require(item.active) { "이미 숨겨진 분류입니다." }
        val children = dao.childCategories(id)
        val ids = listOf(id) + children.map { it.id }
        val impact = CategoryImpact(children.map { it.id }.toSet(), dao.categoryTradeCount(ids), dao.categoryBudgetCount(ids))
        require(impact == expected) { "연결 기록이 변경되었습니다. 닫은 후 다시 확인해 주세요." }
        if (destinationId != null) {
            require(impact.budgets == 0) { "연결된 예산을 유지하려면 기존 기록 유지를 선택하세요." }
            val target = requireNotNull(dao.category(destinationId)) { "이동할 분류가 없습니다." }
            val parent = target.parentId?.let { dao.category(it) }
            require(target.id !in ids && target.kind == item.kind && target.selectable(parent) &&
                (target.parentId == null || showSubcategories(target.kind))) { "같은 유형의 유효한 분류를 선택하세요." }
            dao.moveCategoryTrades(ids, target.id)
        }
        if (impact.referenced && destinationId == null) {
            dao.putCategories((listOf(item) + children).map { it.copy(active = false) })
        } else {
            if (children.isNotEmpty()) dao.deleteCategories(children.map { it.id })
            dao.deleteCategories(listOf(id))
        }
    }

    suspend fun putAssets(assets: List<Asset>) = db.withTransaction {
        for (asset in assets) {
            require(asset.openingBalance in -MAX_AMOUNT..MAX_AMOUNT) { "초기 잔액 범위를 확인하세요." }
            val previous = dao.asset(asset.id)
            require(previous == null || previous.kind == asset.kind || !dao.hasTrades(asset.id)) {
                "저장된 거래가 있는 자산은 유형을 변경할 수 없습니다."
            }
        }
        dao.putAssets(assets)
    }

    private suspend fun requiredAsset(
        draft: TradeDraft, id: String?, previousId: String?, field: RequiredTradeField
    ): String {
        val asset = id?.let { dao.asset(it) }
        if (asset != null && ((asset.active && db.assetData().profile(asset.id)?.deleted != true) || asset.id == previousId)) return asset.id
        val message = when {
            field == RequiredTradeField.DESTINATION -> "입금 자산을 선택해 주세요."
            draft.kind == TradeKind.TRANSFER -> "출금 자산을 선택해 주세요."
            else -> "자산을 선택해 주세요."
        }
        throw TradeInputException(draft.id, field, message)
    }

    private fun defaults(kind: TradeKind, entries: List<String>): List<Category> =
        entries.mapIndexed { index, entry ->
            Category("default-${kind.name}-$index", kind, entry.substringAfter(' '),
                entry.substringBefore(' '), index)
        }
}
