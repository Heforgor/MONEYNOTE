package com.heforgor.moneynote.ledger

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

@Entity(tableName = "asset_groups")
internal data class AssetGroup(
    @PrimaryKey val id: String, val name: String, val kind: AssetKind, val position: Int, val deleted: Boolean = false
)

internal enum class CardPerformanceMode(val label: String) { PREVIOUS("전월실적"), AVERAGE("3개월 평균") }

@Entity(tableName = "asset_profiles", foreignKeys = [
    ForeignKey(Asset::class, ["id"], ["assetId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(AssetGroup::class, ["id"], ["groupId"]),
    ForeignKey(Asset::class, ["id"], ["paymentAssetId"])
], indices = [Index("groupId"), Index("paymentAssetId")])
internal data class AssetProfile(
    @PrimaryKey val assetId: String, val groupId: String? = null, val memo: String = "",
    val includeInTotal: Boolean = true, val deleted: Boolean = false, val openedDay: Long? = null,
    val paymentAssetId: String? = null, val phone: String = "", val smsKeyword: String = "", val app: String = "",
    val closingDay: Int? = null, val paymentDay: Int? = null,
    val mode: CardPerformanceMode = CardPerformanceMode.PREVIOUS, val goal: Long? = null
)

@Entity(tableName = "asset_adjustments", foreignKeys = [
    ForeignKey(Asset::class, ["id"], ["assetId"])
], indices = [Index("assetId")])
internal data class AssetAdjustment(
    @PrimaryKey val id: String, val assetId: String, val day: Long, val minute: Int, val delta: Long
)

@Entity(tableName = "card_exclusions", foreignKeys = [
    ForeignKey(Trade::class, ["id"], ["tradeId"], onDelete = ForeignKey.CASCADE)
])
internal data class CardExclusion(@PrimaryKey val tradeId: String)

@Dao
internal interface AssetDao {
    @Query("SELECT * FROM asset_groups ORDER BY position, id") fun groups(): Flow<List<AssetGroup>>
    @Query("SELECT * FROM asset_profiles") fun profiles(): Flow<List<AssetProfile>>
    @Query("SELECT * FROM asset_profiles") suspend fun profileList(): List<AssetProfile>
    @Query("SELECT * FROM asset_adjustments ORDER BY day, minute, id") fun adjustments(): Flow<List<AssetAdjustment>>
    @Query("SELECT tradeId FROM card_exclusions") fun exclusions(): Flow<List<String>>
    @Query("SELECT * FROM asset_profiles WHERE assetId = :id") suspend fun profile(id: String): AssetProfile?
    @Query("SELECT * FROM asset_adjustments WHERE assetId = :id") suspend fun adjustmentsFor(id: String): List<AssetAdjustment>
    @Query("SELECT * FROM asset_groups WHERE id = :id") suspend fun group(id: String): AssetGroup?
    @Query("SELECT * FROM asset_groups ORDER BY position, id") suspend fun groupList(): List<AssetGroup>
    @Upsert suspend fun putGroup(group: AssetGroup)
    @Upsert suspend fun putProfile(profile: AssetProfile)
    @Insert suspend fun addAdjustment(adjustment: AssetAdjustment)
    @Upsert suspend fun exclude(exclusion: CardExclusion)
    @Query("DELETE FROM card_exclusions WHERE tradeId = :id") suspend fun include(id: String)
}

internal data class AssetSettings(
    val groups: List<AssetGroup> = emptyList(),
    val profiles: Map<String, AssetProfile> = emptyMap(),
    val adjustments: List<AssetAdjustment> = emptyList(),
    val exclusions: Set<String> = emptySet()
) {
    fun profile(id: String): AssetProfile = profiles[id] ?: AssetProfile(id)
    fun visible(asset: Asset): Boolean = asset.active && !profile(asset.id).deleted
    fun groupsIncludingDefaults(): List<AssetGroup> =
        (groups + defaultAssetGroups.filter { default -> groups.none { it.id == default.id } })
            .sortedWith(compareBy<AssetGroup> { it.position }.thenBy { it.id })

    fun groupFor(asset: Asset): String {
        val assigned = profile(asset.id).groupId
        val group = groups.firstOrNull { it.id == assigned && !it.deleted }
        if (group != null) return group.id
        val default = defaultAssetGroups.first { it.kind == asset.kind }
        return if (groups.any { it.id == default.id && it.deleted }) "ungrouped-${asset.kind.name}" else default.id
    }

    fun visibleGroups(assets: List<Asset>): List<AssetGroup> {
        val fallback = assets.mapNotNull {
            val id = groupFor(it)
            if (id.startsWith("ungrouped-")) AssetGroup(id, "${it.kind.label} · 미지정", it.kind, Int.MAX_VALUE) else null
        }
        return groupsIncludingDefaults().filterNot { it.deleted } + fallback.distinctBy { it.id }
    }

    fun ordered(assets: List<Asset>): List<Asset> {
        val positions = groupsIncludingDefaults().mapIndexed { index, group -> group.id to index }.toMap()
        return assets.sortedWith(compareBy<Asset> { positions[groupFor(it)] ?: Int.MAX_VALUE }
            .thenBy { it.orderIndex }.thenBy { it.id })
    }
}

internal val defaultAssetGroups = AssetKind.entries.mapIndexed { position, kind ->
    AssetGroup("asset-group-${kind.name}", kind.label, kind, position)
}

internal fun AssetDao.observeSettings(): Flow<AssetSettings> =
    combine(groups(), profiles(), adjustments(), exclusions()) { groups, profiles, adjustments, exclusions ->
        AssetSettings(groups, profiles.associateBy { it.assetId }, adjustments, exclusions.toSet())
    }
