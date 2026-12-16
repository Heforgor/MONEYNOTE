package com.heforgor.moneynote.ledger

import android.app.Application
import android.net.Uri
import android.database.sqlite.SQLiteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate

internal data class LedgerSnapshot(
    val trades: List<Trade> = emptyList(),
    val categories: List<Category> = emptyList(),
    val assets: List<Asset> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val memos: List<DayMemo> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val subcategoryModes: Map<TradeKind, Boolean> = emptyMap(),
    val assetSettings: AssetSettings = AssetSettings()
) {
    fun showSubcategories(kind: TradeKind): Boolean =
        subcategoryModes[kind] ?: categories.any { it.kind == kind && it.parentId == null && it.subcategories }
}

internal class LedgerModel(application: Application) : AndroidViewModel(application) {
    private val database = LedgerDatabase.open(application)
    private val categoryPreferences = CategoryPreferences(application)
    @Volatile private var subcategoryModes = categoryPreferences.read()
    private val repository = LedgerRepository(database) { subcategoryModes[it] ?: true }
    private val backups = LedgerBackupStore(application, database)
    private val assetStore = AssetStore(database)
    var pendingRestore by mutableStateOf<RestorePlan?>(null)
        private set
    var restoredData by mutableStateOf<RestoreSummary?>(null)
        private set
    var backupSaved by mutableStateOf(false)
        private set
    var snapshot by mutableStateOf(LedgerSnapshot())
        private set
    var ready by mutableStateOf(false)
        private set
    var importingPhoto by mutableStateOf(false)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var draft by mutableStateOf<TradeDraft?>(null)
        private set
    var memoDraft by mutableStateOf<DayMemo?>(null)
        private set
    private var originalMemo: DayMemo? = null
    val editingSavedMemo: Boolean get() = originalMemo != null

    var quickOpen by mutableStateOf(false)
        private set
    var quickText by mutableStateOf("")
        private set
    var quickDrafts by mutableStateOf<List<TradeDraft>>(emptyList())
        private set
    var quickEditingId by mutableStateOf<String?>(null)
        private set
    var quickRequiredField by mutableStateOf<RequiredTradeField?>(null)
        private set

    private var initialDraft: TradeDraft? = null
    val original: TradeDraft? get() = initialDraft
    val dirty: Boolean get() = draft != initialDraft

    init { connect() }

    fun connect() {
        if (ready || busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                repository.seed()
                val dao = repository.dao
                combine(
                    dao.observeTrades(), dao.observeCategories(), dao.observeAssets(), dao.observeTags(),
                    dao.observeMemos()
                ) { trades, categories, assets, tags, memos ->
                    LedgerSnapshot(trades, categories, assets, tags, memos)
                }.combine(dao.observeBudgets()) { current, budgets ->
                    current.copy(budgets = budgets)
                }.combine(database.assetData().observeSettings()) { current, settings ->
                    current.copy(assets = settings.ordered(current.assets), assetSettings = settings)
                }.collect {
                    snapshot = it.copy(subcategoryModes = subcategoryModes)
                    if (!ready) {
                        ready = true
                        busy = false
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                ready = false
                busy = false
                error = "거래 데이터를 열지 못했습니다."
            }
        }
    }

    fun open(id: String? = null) {
        if (quickOpen || memoDraft != null || draft != null) return
        if (id == null && ready && !busy) setInitial(TradeDraft())
        if (id != null) runAction { setInitial(repository.load(id)) }
    }

    private val favoritePreferences = application.getSharedPreferences("ledger-favorites", Application.MODE_PRIVATE)
    var favoriteIds by mutableStateOf(favoritePreferences.getStringSet("trade-ids", emptySet()).orEmpty().toSet())
        private set

    fun toggleFavorite() {
        val entry = draft?.takeIf { it.revision != null && !dirty } ?: return
        val updated = if (entry.id in favoriteIds) favoriteIds - entry.id else favoriteIds + entry.id
        runAction {
            require(withContext(Dispatchers.IO) {
                favoritePreferences.edit().putStringSet("trade-ids", updated).commit()
            }) { "자주사용 항목을 저장하지 못했습니다." }
            favoriteIds = updated
        }
    }

    var copiedDraft by mutableStateOf(false)
        private set

    fun copyTrade(id: String, useToday: Boolean = false) {
        if (quickEditingId != null || dirty) return
        val dateTime = if (useToday) java.time.LocalDateTime.now() else null
        runAction { setInitial(repository.copyDraft(id, dateTime), copied = true) }
    }

    fun openForAsset(asset: Asset, payment: Boolean = false) {
        if (!ready || busy || quickOpen || draft != null || memoDraft != null) return
        if (payment && asset.kind != AssetKind.CARD) return
        error = null
        val settings = snapshot.assetSettings
        val account = snapshot.assets.firstOrNull {
            it.id == settings.profile(asset.id).paymentAssetId && settings.visible(it) && it.kind != AssetKind.CARD
        }
        val due = if (payment) cardDebt(asset, snapshot, LocalDate.now()).scheduled else null
        if (due != null && due > MAX_AMOUNT.toBigInteger()) {
            error = "결제예정금액이 거래당 입력 한도를 넘습니다. 이번에 결제할 금액을 입력하세요."
        }
        val amount = due?.takeIf { it in java.math.BigInteger.ONE..MAX_AMOUNT.toBigInteger() }?.toString().orEmpty()
        setInitial(if (payment) TradeDraft(kind = TradeKind.TRANSFER, amount = amount,
            assetId = account?.id, destinationId = asset.id, title = "카드정산 결제")
        else TradeDraft(assetId = asset.id))
    }

    fun saveAssetInfo(asset: Asset, profile: AssetProfile, group: AssetGroup, target: Long?, done: () -> Unit) = runAction {
        assetStore.saveInfo(asset, profile, group, target, java.time.LocalDateTime.now())
        done()
    }

    fun assetVisibility(id: String, visible: Boolean) = runAction { assetStore.visibility(id, visible) }
    fun assetDeleted(id: String, deleted: Boolean, done: () -> Unit = {}) = runAction {
        assetStore.deleteOrRestore(id, deleted)
        done()
    }
    fun reorderAssets(ids: List<String>) = runAction { assetStore.reorderAssets(ids) }
    fun saveAssetGroups(groups: List<AssetGroup>, done: () -> Unit = {}) = runAction {
        assetStore.saveGroups(groups)
        done()
    }
    fun cardPerformance(id: String, mode: CardPerformanceMode, goal: Long?) = runAction {
        assetStore.performance(id, mode, goal)
    }
    fun cardExclusion(id: String, excluded: Boolean) = runAction { assetStore.exclude(id, excluded) }
    fun deleteAssetTrade(trade: Trade) = runAction { repository.delete(trade.id, trade.revision) }

    fun openForDay(day: LocalDate) {
        if (!ready || busy || quickOpen || draft != null || memoDraft != null) return
        error = null
        setInitial(TradeDraft(day = day))
    }

    fun openMemo(day: LocalDate, existing: DayMemo? = null) {
        if (!ready || busy || quickOpen || draft != null || memoDraft != null) return
        error = null
        originalMemo = existing
        memoDraft = existing ?: DayMemo(ledgerId(), day.toEpochDay(), "", "", MemoColor.DEFAULT, false, 0L, 0L)
    }

    fun saveBudget(budget: Budget, onSaved: () -> Unit) = runAction {
        repository.saveBudget(budget)
        onSaved()
    }

    fun deleteBudget(id: String, onDeleted: () -> Unit) = runAction {
        repository.deleteBudget(id)
        onDeleted()
    }

    fun exportLedger(period: ExportPeriod, onReady: (java.io.File) -> Unit) = runAction {
        val rows = repository.dao.exportRows(
            if (period.all) Long.MIN_VALUE else requireNotNull(period.first).toEpochDay(),
            if (period.all) Long.MAX_VALUE else requireNotNull(period.last).toEpochDay()
        )
        val file = writeLedgerAttachment(getApplication<Application>().cacheDir, rows)
        onReady(file)
    }

    fun changeMemo(transform: (DayMemo) -> DayMemo) {
        if (!busy) memoDraft = memoDraft?.let(transform)
    }

    fun endMemo() {
        val memo = memoDraft ?: return
        if (busy) return
        if (memo == originalMemo || (memo.title.isBlank() && memo.body.isBlank())) {
            finishMemo()
            return
        }
        runAction {
            repository.saveMemo(memo)
            finishMemo()
        }
    }

    fun deleteMemo() {
        val saved = originalMemo ?: return
        runAction {
            repository.deleteMemo(saved.id)
            finishMemo()
        }
    }

    private fun finishMemo() {
        originalMemo = null
        memoDraft = null
        error = null
    }

    fun change(transform: (TradeDraft) -> TradeDraft) {
        if (!busy) draft = draft?.let(transform)
    }

    fun clear() {
        if (!busy) setInitial(null)
    }

    fun openQuick() {
        if (!ready || busy || draft != null || memoDraft != null) return
        error = null
        quickOpen = true
    }

    fun closeQuick() {
        if (busy || draft != null) return
        quickOpen = false
        quickText = ""
        quickDrafts = emptyList()
        error = null
    }

    fun changeQuickText(value: String) {
        if (!busy && draft == null && value.length <= 400) {
            quickText = value
            error = null
        }
    }

    fun addQuickDraft() {
        if (!quickOpen || busy || draft != null || quickText.isBlank()) return
        val entry = recognizeQuickExpense(quickText, snapshot)
        if (entry == null) {
            error = "내용과 양수 금액을 입력해 주세요. 예: 커피 4,000원"
            return
        }
        quickDrafts = quickDrafts + entry
        quickText = ""
        error = null
    }

    fun editQuick(id: String) {
        if (!quickOpen || busy || draft != null) return
        val entry = quickDrafts.firstOrNull { it.id == id } ?: return
        error = null
        showQuickDraft(entry)
    }

    fun returnToQuick() {
        val entry = draft ?: return
        if (busy || importingPhoto || quickEditingId != entry.id) return
        quickDrafts = quickDrafts.map { if (it.id == entry.id) entry else it }
        finishQuickEdit()
        error = null
    }

    fun removeQuick(id: String) {
        if (!quickOpen || busy || importingPhoto || (draft != null && quickEditingId != id)) return
        quickDrafts = quickDrafts.filterNot { it.id == id }
        if (quickEditingId == id) finishQuickEdit()
        error = null
    }

    fun saveQuickBatch(onSaved: (TradeDraft) -> Unit) {
        val entries = quickDrafts
        if (!quickOpen || draft != null || entries.isEmpty()) return
        runAction {
            try {
                repository.saveBatch(entries)
            } catch (failure: TradeInputException) {
                showQuickDraft(entries.first { it.id == failure.draftId }, failure.field)
                error = failure.message
                return@runAction
            }
            quickDrafts = emptyList()
            quickOpen = false
            onSaved(entries.last())
        }
    }

    fun consumeQuickField() { quickRequiredField = null }

    private fun showQuickDraft(entry: TradeDraft, field: RequiredTradeField? = null) {
        quickEditingId = entry.id
        quickRequiredField = field
        setInitial(entry)
    }

    private fun finishQuickEdit() {
        quickEditingId = null
        quickRequiredField = null
        setInitial(null)
    }

    fun save(keepEntering: Boolean, onSaved: (TradeDraft) -> Unit) {
        val entry = draft ?: return
        val fromQuick = quickEditingId == entry.id
        runAction {
            try {
                repository.save(entry)
            } catch (failure: TradeInputException) {
                if (fromQuick) quickRequiredField = failure.field
                throw failure
            }
            if (fromQuick) {
                quickDrafts = quickDrafts.filterNot { it.id == entry.id }
                finishQuickEdit()
                if (quickDrafts.isEmpty()) quickOpen = false
            } else {
                setInitial(if (keepEntering) TradeDraft(kind = entry.kind, day = entry.day) else null)
            }
            onSaved(entry)
        }
    }

    fun delete(onDeleted: () -> Unit) {
        val entry = draft ?: return
        val revision = entry.revision ?: return
        runAction {
            repository.delete(entry.id, revision)
            setInitial(null)
            onDeleted()
        }
    }

    fun categories(list: List<Category>, onSaved: () -> Unit = {}) = runAction {
        repository.putCategories(list)
        onSaved()
    }

    fun setSubcategoryMode(kind: TradeKind, enabled: Boolean) = runAction {
        require(withContext(Dispatchers.IO) { categoryPreferences.write(kind, enabled) }) {
            "분류 설정을 저장하지 못했습니다."
        }
        subcategoryModes = subcategoryModes + (kind to enabled)
        snapshot = snapshot.copy(subcategoryModes = subcategoryModes)
    }

    fun categoryImpact(id: String): CategoryImpact {
        val descendants = snapshot.categories.filter { it.parentId == id }.map { it.id }.toSet()
        val ids = descendants + id
        return CategoryImpact(descendants, snapshot.trades.count { it.categoryId in ids },
            snapshot.budgets.count { it.categoryId in ids })
    }

    fun removeCategory(id: String, impact: CategoryImpact, destination: String?, onDone: () -> Unit) = runAction {
        repository.removeCategory(id, impact, destination)
        onDone()
    }

    fun assets(list: List<Asset>, onSaved: () -> Unit = {}) = runAction {
        repository.putAssets(list)
        onSaved()
    }

    fun tag(tag: Tag, onSaved: () -> Unit = {}) = runAction {
        repository.dao.putTag(tag)
        onSaved()
    }

    suspend fun photo(id: String): ByteArray? = repository.dao.photo(id)

    fun saveBackup(uri: Uri) = runAction {
        backupSaved = false
        restoredData = null
        try {
            backups.backup(uri)
            backupSaved = true
        } catch (failure: java.io.IOException) {
            throw IllegalArgumentException("SQLite 백업을 저장하지 못했습니다.")
        }
    }

    fun prepareRestore(uri: Uri) = runAction {
        backupSaved = false
        restoredData = null
        pendingRestore?.let { discardBackup(it) }
        pendingRestore = null
        try {
            pendingRestore = backups.inspect(uri)
        } catch (failure: SQLiteException) {
            throw IllegalArgumentException("파일이 손상되었거나 지원하는 SQLite 백업이 아닙니다.")
        } catch (failure: java.io.IOException) {
            throw IllegalArgumentException("선택한 백업 파일을 읽지 못했습니다.")
        }
    }

    fun confirmRestore(outgoing: Map<String, String>) {
        val plan = pendingRestore ?: return
        runAction {
            val converted = plan.legacy?.resolve(outgoing)
            val resolved = if (converted == null) plan else plan.copy(audit = converted.audit, legacy = converted)
            backups.restore(resolved)
            pendingRestore = null
            restoredData = resolved.summary()
            discardBackup(plan)
        }
    }

    fun cancelRestore() {
        if (busy) return
        val plan = pendingRestore ?: return
        pendingRestore = null
        error = null
        viewModelScope.launch { discardBackup(plan) }
    }

    private suspend fun discardBackup(plan: RestorePlan) {
        withContext(Dispatchers.IO) { deleteBackupFile(plan.file) }
    }

    fun showError(message: String?) { error = message }

    private fun setInitial(entry: TradeDraft?, copied: Boolean = false) {
        copiedDraft = copied
        initialDraft = entry
        draft = entry
    }

    private fun runAction(action: suspend () -> Unit) {
        if (busy || !ready) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "입력값을 확인하세요."
            } catch (_: Exception) {
                error = "변경 사항을 저장하거나 불러오지 못했습니다. 다시 시도하세요."
            } finally {
                busy = false
            }
        }
    }
}
