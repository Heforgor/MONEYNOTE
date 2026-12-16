package com.heforgor.moneynote.ledger

import java.time.LocalDateTime
import java.util.Locale

private val trailingAmount = Regex("""(?<![\d.,+−-])([0-9]{1,3}(?:[ \u00a0][0-9]{3})+|[0-9][0-9,]*)\s*원?$""")
private val wonDigits = Regex("""[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,3}(?:[ \u00a0][0-9]{3})+""")
private val words = Regex("""[^\p{L}\p{N}]+""")
private val expenseKeywords = mapOf(
    "식비" to listOf("치킨", "식사", "점심", "저녁", "김밥", "피자", "샌드위치", "도시락"),
    "카페/간식" to listOf("커피", "카페", "라테", "라떼", "아메리카노", "디저트", "간식"),
    "교통" to listOf("택시", "버스", "지하철", "기차", "주차", "교통비"),
    "주거/통신" to listOf("월세", "관리비", "전기요금", "통신비", "인터넷요금"),
    "의료/건강" to listOf("병원", "약국", "진료", "진료비", "약값"),
    "문화/여가" to listOf("영화", "공연", "전시", "콘서트"),
    "교육" to listOf("학원", "수강료", "교재"),
    "경조사" to listOf("축의금", "조의금", "부의금")
)

internal fun recognizeQuickExpense(
    input: String, snapshot: LedgerSnapshot, now: LocalDateTime = LocalDateTime.now()
): TradeDraft? {
    val text = input.trim()
    val tail = trailingAmount.find(text) ?: return null
    val rawAmount = tail.groupValues[1]
    if (!wonDigits.matches(rawAmount)) return null
    val amount = parseAmount(rawAmount.filter { it in '0'..'9' }.trimStart('0')) ?: return null
    val detail = text.substring(0, tail.range.first).trimEnd()
    if (detail.isBlank() || detail.last() in ".,+-−₩") return null

    // An explicit @name is accepted only when exactly one active asset has that name.
    val marker = detail.lastIndexOf(" @")
    val asset = if (marker > 0) {
        val name = detail.substring(marker + 2).trim()
        snapshot.assets.filter { snapshot.assetSettings.visible(it) && it.name == name }.singleOrNull()
    } else null
    val title = if (asset == null) detail else detail.substring(0, marker).trimEnd()
    if (title.isBlank() || title.length > 300) return null
    return TradeDraft(
        day = now.toLocalDate(), time = now.toLocalTime().withSecond(0).withNano(0),
        amount = amount.toString(), title = title, assetId = asset?.id,
        categoryId = expenseCategory(title, snapshot)
    )
}

internal fun Category.selectable(parent: Category?): Boolean =
    active && (parentId == null || parent?.active == true)

internal fun expenseCategory(title: String, snapshot: LedgerSnapshot): String? {
    val categories = snapshot.categories.associateBy { it.id }
    val available = snapshot.categories.filter {
        it.kind == TradeKind.EXPENSE && it.selectable(categories[it.parentId]) &&
            (it.parentId == null || snapshot.showSubcategories(TradeKind.EXPENSE))
    }
    val activeIds = available.map { it.id }.toSet()
    val normalized = normalize(title)
    val history = snapshot.trades.asSequence()
        .filter { it.kind == TradeKind.EXPENSE && normalize(it.title) == normalized }
        .mapNotNull { it.categoryId?.takeIf(activeIds::contains) }
        .distinct().take(2).toList()
    if (history.isNotEmpty()) return history.singleOrNull()

    val wordsInTitle = normalized.split(' ')
    val namedMatches = available.filter {
        val label = normalize(it.name)
        label.isNotBlank() && (label == normalized || label in wordsInTitle)
    }
    if (namedMatches.isNotEmpty()) return namedMatches.singleOrNull()?.id

    val label = expenseKeywords.entries.filter { (_, keywords) ->
        keywords.any(wordsInTitle::contains)
    }.singleOrNull()?.key ?: return null
    return available.filter { it.parentId == null && it.name == label }.singleOrNull()?.id
}

private fun normalize(value: String): String = value.lowercase(Locale.ROOT).replace(words, " ").trim()
