package dev.omalauncher.ui

import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

/**
 * Arithmetic typed into the bar, answered above it: `42 x 18`, `(3+4)*2`, `2^10`, `15%`.
 * Plain numbers and words aren't sums, so typing an app's name never shows an answer.
 */
internal object Calculator {
    private val ALLOWED = Regex("[0-9.\\s+\\-*/xX×÷^%()]+")
    private val OPERATOR = Regex("[0-9.)%]\\s*[+\\-*/xX×÷^]\\s*[0-9.(+\\-]|[0-9.)]\\s*%")

    /** Whether [input] is a sum rather than a number or a word: digits joined by at least one operator. */
    fun isSum(input: String): Boolean {
        val s = input.trim()
        return s.isNotEmpty() && ALLOWED.matches(s) && s.any(Char::isDigit) && OPERATOR.containsMatchIn(s)
    }

    /** The answer to [input], or null if it isn't a sum or has none (dividing by zero, unbalanced brackets). */
    fun evaluate(input: String): Double? {
        if (!isSum(input)) return null
        return runCatching { Parser(input.trim()).parse() }.getOrNull()?.takeIf { it.isFinite() }
    }

    /**
     * [value] the way a calculator shows it: no trailing zeros, ten significant digits (or every digit of a longer whole
     * part, so 123457 × 98765 isn't rounded to 12193230610), scientific when huge or tiny.
     */
    fun format(value: Double): String {
        if (value == 0.0) return "0"
        val a = abs(value)
        if (a >= 1e15 || a < 1e-9) return String.format(Locale.ROOT, "%.6e", value).replace(Regex("\\.?0+e"), "e")
        val whole = if (a >= 1) log10(a).toInt() + 1 else 0
        return BigDecimal(value).round(MathContext(maxOf(10, whole))).stripTrailingZeros().toPlainString()
    }

    /** [input] with typed operators as they're printed: `42 x 18` → `42 × 18`. */
    fun pretty(input: String) =
        input
            .trim()
            .replace(Regex("\\s*[*xX]\\s*"), " × ")
            .replace(Regex("\\s*/\\s*"), " ÷ ")
            .replace(Regex("\\s*([+^]|(?<=[0-9.)%])-)\\s*"), " $1 ")
            .replace(Regex("\\s+"), " ")

    /**
     * Recursive descent, loosest first: sums, products, signs, powers (right to left,
     * so -2^2 is -4), then `%` after a number and brackets.
     */
    private class Parser(
        private val s: String,
    ) {
        private var i = 0

        fun parse(): Double {
            val v = sum()
            skipSpaces()
            check(i == s.length) { "unexpected '${s[i]}'" }
            return v
        }

        private fun skipSpaces() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun eat(vararg ops: Char): Char? {
            skipSpaces()
            if (i < s.length && s[i] in ops) return s[i++]
            return null
        }

        private fun sum(): Double {
            var v = product()
            while (true) {
                v =
                    when (eat('+', '-')) {
                        '+' -> v + product()
                        '-' -> v - product()
                        else -> return v
                    }
            }
        }

        private fun product(): Double {
            var v = sign()
            while (true) {
                v =
                    when (eat('*', 'x', 'X', '×', '/', '÷')) {
                        '*', 'x', 'X', '×' -> v * sign()
                        '/', '÷' -> sign().let { d -> check(d != 0.0) { "division by zero" }; v / d }
                        else -> return v
                    }
            }
        }

        private fun sign(): Double =
            when (eat('-', '+')) {
                '-' -> -sign()
                '+' -> sign()
                else -> power()
            }

        private fun power(): Double {
            val base = percent()
            return if (eat('^') != null) base.pow(sign()) else base
        }

        private fun percent(): Double {
            var v = primary()
            while (eat('%') != null) v /= 100
            return v
        }

        private fun primary(): Double {
            if (eat('(') != null) {
                val v = sum()
                checkNotNull(eat(')')) { "missing )" }
                return v
            }
            skipSpaces()
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(start, i).toDouble()
        }
    }
}
