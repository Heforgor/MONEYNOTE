package com.heforgor.moneynote.ledger

import androidx.room.withTransaction
import java.time.LocalDateTime

internal fun assetEditToken(asset: Asset, profile: AssetProfile): String =
    listOf(asset.id, asset.name, asset.kind, asset.openingBalance, asset.orderIndex, asset.active,
        profile.groupId, profile.memo, profile.includeInTotal, profile.deleted, profile.openedDay, profile.paymentAssetId,
        profile.phone, profile.smsKeyword, profile.app, profile.closingDay, profile.paymentDay, profile.mode, profile.goal)
        .let { fields ->
            pcRecordStamp(org.json.JSONArray().apply { fields.forEach { put(it?.toString()) } })
        }

internal class AssetStore(private val db: LedgerDatabase) {
    private val assets = db.assetData()
    private val ledger = db.ledger()

    suspend fun saveInfo(
        info: Asset, profile: AssetProfile, group: AssetGroup, target: Long?, now: LocalDateTime,
        expected: String? = null, balanceBeforeEdit: String? = null
    ) = db.withTransaction {
        require(info.name.isNotBlank() && profile.assetId == info.id) { "자산 이름을 입력하세요." }
        require(target == null || target in -MAX_AMOUNT..MAX_AMOUNT) { "잔액 범위를 확인하세요." }
        val old = ledger.asset(info.id)
        require(old == null || old.kind == info.kind) { "기존 자산의 계산 유형은 변경할 수 없습니다." }
        val current = assets.profile(info.id) ?: AssetProfile(info.id)
        require(expected == null || (old != null && assetEditToken(old, current) == expected)) { "자산이 변경되었습니다. 다시 열어 주세요." }
        require(!current.deleted) { "삭제된 자산을 먼저 복구하세요." }
        val storedGroup = assets.group(group.id) ?: defaultAssetGroups.firstOrNull { it.id == group.id }
        require(storedGroup?.kind == info.kind && !storedGroup.deleted) { "같은 유형의 활성 그룹을 선택하세요." }
        if (assets.group(storedGroup.id) == null) assets.putGroup(storedGroup)
        validateCard(info, profile)
        val day = now.toLocalDate().toEpochDay()
        val normalized = if (old == null) info.copy(openingBalance = target ?: 0L)
            else info.copy(openingBalance = old.openingBalance)
        ledger.putAssets(listOf(normalized))
        assets.putProfile(profile.copy(groupId = storedGroup.id, deleted = false,
            openedDay = if (old == null) day else current.openedDay, mode = current.mode, goal = current.goal))
        if (old != null && target != null) {
            val adjustments = assets.adjustmentsFor(info.id).filter { it.day <= day }
            val before = balance(old, ledger.assetTrades(info.id).filter { it.day <= day }) +
                adjustments.fold(java.math.BigInteger.ZERO) { sum, entry -> sum + entry.delta.toBigInteger() }
            require(balanceBeforeEdit == null || balanceBeforeEdit == before.toString()) { "잔액이 변경되었습니다. 다시 확인해 주세요." }
            val delta = (target.toBigInteger() - before).longValueExact()
            if (delta != 0L) assets.addAdjustment(AssetAdjustment(
                ledgerId(), info.id, day, now.toLocalTime().toSecondOfDay() / 60, delta
            ))
        }
    }

    private suspend fun validateCard(info: Asset, profile: AssetProfile) {
        if (info.kind != AssetKind.CARD) return
        require(listOfNotNull(profile.closingDay, profile.paymentDay).all { it in 1..31 }) {
            "정산일과 결제일은 1~31일이어야 합니다."
        }
        val id = profile.paymentAssetId ?: return
        val account = ledger.asset(id)
        val settings = assets.profile(id)
        require(id != info.id && account != null && account.kind != AssetKind.CARD &&
            ((account.active && settings?.deleted != true) || assets.profile(info.id)?.paymentAssetId == id)) {
            "사용할 수 있는 카드 결제 계좌를 선택하세요."
        }
    }

    suspend fun visibility(id: String, visible: Boolean) = db.withTransaction {
        val asset = requireNotNull(ledger.asset(id))
        require(assets.profile(id)?.deleted != true) { "삭제된 자산을 먼저 복구하세요." }
        ledger.putAssets(listOf(asset.copy(active = visible)))
    }

    suspend fun deleteOrRestore(id: String, deleted: Boolean) = db.withTransaction {
        requireNotNull(ledger.asset(id))
        assets.putProfile((assets.profile(id) ?: AssetProfile(id)).copy(deleted = deleted))
    }

    suspend fun reorderAssets(groupIds: List<String>) = db.withTransaction {
        require(groupIds.distinct().size == groupIds.size)
        val byId = ledger.assetList().associateBy { it.id }
        ledger.putAssets(groupIds.mapIndexed { index, id -> requireNotNull(byId[id]).copy(orderIndex = index) })
    }

    suspend fun saveGroups(updated: List<AssetGroup>) = db.withTransaction {
        val current = (defaultAssetGroups + assets.groupList()).associateBy { it.id }.toMutableMap()
        for (group in updated) {
            require(group.name.isNotBlank()) { "자산그룹 이름을 입력하세요." }
            require(current[group.id]?.kind?.let { it == group.kind } != false) { "계산 유형을 변경할 수 없습니다." }
            current[group.id] = group.copy(name = group.name.trim())
        }
        val names = current.values.filterNot { it.deleted }.map { it.name.trim() }
        require(names.distinct().size == names.size) { "같은 이름의 자산그룹이 있습니다." }
        for (group in updated) assets.putGroup(current.getValue(group.id))
    }

    suspend fun performance(id: String, mode: CardPerformanceMode, goal: Long?) = db.withTransaction {
        require(ledger.asset(id)?.kind == AssetKind.CARD) { "신용카드를 선택하세요." }
        require(goal == null || goal in 1..MAX_AMOUNT) { "목표 금액을 확인하세요." }
        val profile = assets.profile(id) ?: AssetProfile(id)
        assets.putProfile(profile.copy(mode = mode, goal = goal))
    }

    suspend fun exclude(tradeId: String, excluded: Boolean) = db.withTransaction {
        val trade = requireNotNull(ledger.trade(tradeId)) { "거래가 삭제되었습니다." }
        require(trade.kind == TradeKind.EXPENSE && trade.transferId == null && ledger.asset(trade.assetId)?.kind == AssetKind.CARD) {
            "카드 이용 거래만 실적에서 제외할 수 있습니다."
        }
        if (excluded) assets.exclude(CardExclusion(tradeId)) else assets.include(tradeId)
    }
}
