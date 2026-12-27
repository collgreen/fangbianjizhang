package com.example.fangbianjizhang.ui.record

import java.math.BigDecimal
import java.math.RoundingMode

internal const val MAX_EXPRESSION_LENGTH = 120
internal const val OPERATORS = "+-×÷"

/** 每一项保留精确的分子和分母，全部加减完才舍入到分。 */
internal fun evaluateAmount(expression: String): String? {
    if (expression.length > MAX_EXPRESSION_LENGTH) return null
    val input = expression.trimEnd { it in OPERATORS }
    if (input.isEmpty() || input.any { it !in '0'..'9' && it != '.' && it !in OPERATORS }) return null
    var sum = BigDecimal.ZERO
    var denominator = BigDecimal.ONE
    var term = BigDecimal.ONE
    var divisor = BigDecimal.ONE
    var operation = '+'
    var start = 0
    for (index in 0..input.length) {
        val next = input.getOrNull(index) ?: '+'
        if (next !in OPERATORS) continue
        val value = input.substring(start, index).toBigDecimalOrNull() ?: return null
        when (operation) {
            '+' -> term = value
            '-' -> term = -value
            '×' -> term *= value
            '÷' -> {
                if (value.signum() == 0) return null
                divisor *= value
            }
        }
        if (next == '+' || next == '-') {
            sum = sum * divisor + term * denominator
            denominator *= divisor
            divisor = BigDecimal.ONE
        }
        operation = next
        start = index + 1
    }
    if (sum.signum() < 0) return null
    return sum.divide(denominator, 2, RoundingMode.HALF_UP).toPlainString()
}
