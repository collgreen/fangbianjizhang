package com.example.fangbianjizhang.util

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

object AmountFormatter {

    /** 全局货币符号，由 FangbianApp 监听偏好设置刷新 */
    @Volatile
    var currencySymbol: String = Constants.DEFAULT_CURRENCY

    /** 金额上限：9000 亿元（以分计） */
    private val MAX_FEN = BigDecimal("90000000000000")

    /**
     * 解析用户输入的金额（元）为分。
     * 非法输入（非数字、负数、超上限）一律返回 null，调用方负责提示，绝不崩溃。
     */
    fun parse(yuan: String): Long? = try {
        val fen = BigDecimal(yuan.trim())
            .movePointRight(2)
            .setScale(0, RoundingMode.HALF_UP)
        when {
            fen.signum() < 0 -> null
            fen > MAX_FEN -> null
            else -> fen.longValueExact()
        }
    } catch (_: Exception) {
        null
    }

    /** 仅供对已校验字符串使用；未校验输入请用 [parse] */
    fun toLong(yuan: String): Long =
        parse(yuan) ?: throw NumberFormatException("金额无效: $yuan")

    /** 分 → 元字符串（两位小数）。纯整数运算，无浮点精度与 Locale 问题 */
    fun toDisplay(fen: Long): String {
        val sign = if (fen < 0) "-" else ""
        val a = abs(fen)
        return "$sign${a / 100}.${(a % 100).toString().padStart(2, '0')}"
    }

    fun toDisplayWithSymbol(fen: Long, symbol: String = currencySymbol): String =
        "$symbol${toDisplay(fen)}"
}
