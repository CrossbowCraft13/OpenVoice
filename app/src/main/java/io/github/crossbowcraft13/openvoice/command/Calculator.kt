package io.github.crossbowcraft13.openvoice.command

import kotlin.math.pow
import kotlin.math.sqrt

/** Evaluates spoken arithmetic such as "15 percent of 80" or "3 plus 4 times 2". */
object Calculator {
    /** Returns the tidy expression and its value, or null when [text] is not arithmetic. */
    fun evaluate(text: String): Pair<String, Double>? {
        val expression = Numbers.wordsToDigits(text.lowercase())
            .replace(Regex("(?<=\\d),(?=\\d{3})"), "")
            .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*(?:%|percent) of"), "$1 / 100 *")
            .replace(Regex("(?:the )?square root of"), "sqrt")
            .replace(Regex("\\bpoint (?=\\d)"), ".")
            .replace(Regex("(?<=\\d) \\.(?=\\d)"), ".")
            .replace("plus", "+").replace("minus", "-")
            .replace(Regex("multiplied by|times|\\bx\\b|×"), "*")
            .replace(Regex("divided by|over|÷"), "/")
            .replace("squared", "^ 2").replace("cubed", "^ 3")
            .replace(Regex("to the power of"), "^")
            .trim(' ', '?', '.', '=')
        if (!Regex("[+*/^]|sqrt|\\d\\s*-").containsMatchIn(expression)) return null
        val tokens = Regex("\\d+(?:\\.\\d+)?|sqrt|[-+*/^()]").findAll(expression).toList()
        if (tokens.joinToString("") { it.value } != expression.replace(" ", "")) return null
        val value = runCatching { Parser(tokens.map { it.value }).parse() }.getOrNull() ?: return null
        if (value.isInfinite() || value.isNaN()) return null
        return expression to value
    }

    fun format(value: Double): String {
        if (value == Math.rint(value) && kotlin.math.abs(value) < 1e15) return value.toLong().toString()
        return java.math.BigDecimal(value).round(java.math.MathContext(6)).stripTrailingZeros().toPlainString()
    }

    private class Parser(private val tokens: List<String>) {
        private var at = 0
        private fun peek() = tokens.getOrNull(at)
        private fun take(vararg options: String) = peek()?.takeIf { it in options }?.also { at++ }

        fun parse(): Double = sum().also { require(at == tokens.size) }

        private fun sum(): Double {
            var left = product()
            while (true) left = when (take("+", "-") ?: return left) {
                "+" -> left + product()
                else -> left - product()
            }
        }

        private fun product(): Double {
            var left = factor()
            while (true) left = when (take("*", "/") ?: return left) {
                "*" -> left * factor()
                else -> left / factor()
            }
        }

        private fun factor(): Double {
            if (take("-") != null) return -factor()
            val base = when {
                take("sqrt") != null -> return sqrt(factor())
                take("(") != null -> sum().also { requireNotNull(take(")")) }
                else -> requireNotNull(tokens.getOrNull(at++)).toDouble()
            }
            return if (take("^") != null) base.pow(factor()) else base
        }
    }
}
