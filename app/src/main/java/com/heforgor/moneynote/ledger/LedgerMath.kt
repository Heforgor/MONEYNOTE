package com.heforgor.moneynote.ledger

import java.math.BigInteger
import java.text.NumberFormat
import java.util.Locale

internal const val MAX_AMOUNT = 999_999_999_999_999L
private val limit = BigInteger.valueOf(MAX_AMOUNT)

internal fun formatMoney(value: Number): String = NumberFormat.getIntegerInstance(Locale.KOREA).format(value)
internal fun parseAmount(text: String): Long? = text.toLongOrNull()?.takeIf { it in 1..MAX_AMOUNT }
internal fun validTradeAmount(amount: Long, expense: Boolean): Boolean =
    amount in 1..MAX_AMOUNT || (expense && amount in -MAX_AMOUNT..-1L)

internal fun parseTradeAmount(text: String, kind: TradeKind): Long? =
    text.toLongOrNull()?.takeIf { validTradeAmount(it, kind == TradeKind.EXPENSE) }

internal fun appendDigit(text: String, digit: String): String =
    (text + digit).trimStart('0').ifEmpty { "0" }.takeIf { it.length <= MAX_AMOUNT.toString().length } ?: text

internal enum class TradeKind(val label: String) {
    EXPENSE("지출"), INCOME("수입"), TRANSFER("이체")
}

internal enum class AssetKind(val label: String, val icon: String) {
    CASH("현금", "💵"), BANK("은행", "🏦"), CARD("카드", "💳"),
    CHECK_CARD("체크카드", "💳"), PREPAID("선불식카드", "💳"),
    SAVINGS("저축", "💰"), INVESTMENT("투자", "📈"),
    OVERDRAFT("마이너스 통장", "🏦"), LOAN("대출", "🏦"),
    INSURANCE("보험", "🛡️"), OTHER("기타", "🧾");

    companion object {
        val existingGroups = listOf(CASH, BANK, CARD)
    }
}

internal data class Totals(val income: BigInteger, val expense: BigInteger) {
    val net: BigInteger get() = income - expense
}

internal fun totals(entries: Iterable<Trade>): Totals {
    var income = BigInteger.ZERO
    var expense = BigInteger.ZERO
    for (entry in entries) {
        when (entry.kind) {
            TradeKind.INCOME -> income += entry.amount.toBigInteger()
            TradeKind.EXPENSE -> expense += entry.amount.toBigInteger()
            TradeKind.TRANSFER -> Unit
        }
    }
    return Totals(income, expense)
}

internal fun balance(asset: Asset, entries: Iterable<Trade>): BigInteger {
    var result = asset.openingBalance.toBigInteger()
    for (entry in entries) {
        val amount = entry.amount.toBigInteger()
        if (entry.assetId == asset.id) {
            result += if (entry.kind == TradeKind.INCOME) amount else -amount
        }
        if (entry.kind == TradeKind.TRANSFER && entry.destinationId == asset.id) result += amount
    }
    return result
}

/** Standard precedence and left associativity. Fractional won are truncated only at the end. */
internal fun calculate(expression: String): Long? {
    if (expression.length !in 1..100) return null
    val tokens = Regex("[0-9]+|[+−×÷]").findAll(expression).map { it.value }.toList()
    if (tokens.joinToString("") != expression || tokens.size % 2 == 0) return null
    return try {
        var total = Fraction(BigInteger.ZERO)
        var term = Fraction(tokens.first().toBigInteger())
        var sign = "+"
        for (index in 1 until tokens.size step 2) {
            val next = tokens[index + 1].toBigInteger()
            when (val operation = tokens[index]) {
                "×" -> term = Fraction(term.numerator * next, term.denominator)
                "÷" -> {
                    if (next.signum() == 0) return null
                    term = Fraction(term.numerator, term.denominator * next)
                }
                else -> {
                    total = total.add(term, sign)
                    sign = operation
                    term = Fraction(next)
                }
            }
        }
        val result = total.add(term, sign)
        (result.numerator / result.denominator).takeIf { it in BigInteger.ZERO..limit }?.toLong()
    } catch (_: NumberFormatException) {
        null
    }
}

private data class Fraction(val numerator: BigInteger, val denominator: BigInteger = BigInteger.ONE) {
    fun add(other: Fraction, sign: String): Fraction {
        val signed = if (sign == "−") -other.numerator else other.numerator
        return Fraction(numerator * other.denominator + signed * denominator, denominator * other.denominator)
    }
}
