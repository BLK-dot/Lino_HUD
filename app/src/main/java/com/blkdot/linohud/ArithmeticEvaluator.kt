package com.blkdot.linohud

import java.math.BigDecimal
import java.math.MathContext

/**
 * Small deterministic arithmetic evaluator. It deliberately accepts only
 * arithmetic expressions, never arbitrary natural-language text.
 */
object ArithmeticEvaluator {
    private val mathContext = MathContext.DECIMAL128

    fun answer(prompt: String): String? {
        var expression = prompt.trim().lowercase()
        expression = expression.replace(
            Regex("^(?:¿?cuánto es|cuanto es|calcula|resuelve|cuánto da|cuanto da|resultado de)\\s+"),
            ""
        )
        expression = expression.trim().trimEnd('?', '¿', '.', '!')
            .replace('×', '*')
            .replace('÷', '/')
            .replace('−', '-')
        expression = expression.replace(Regex("(?<=\\d)\\s*[xX]\\s*(?=\\d)"), "*")
        if (expression.isBlank() || !expression.matches(Regex("[0-9\\s.,()+*/%\\-]+"))) return null

        return runCatching {
            val result = Parser(expression.replace(',', '.')).parse()
            val normalized = result.stripTrailingZeros().toPlainString().replace('.', ',')
            "El resultado es $normalized."
        }.getOrNull()
    }

    private class Parser(private val source: String) {
        private var position = 0

        fun parse(): BigDecimal {
            val value = expression()
            skipSpaces()
            require(position == source.length) { "Expresión incompleta" }
            return value
        }

        private fun expression(): BigDecimal {
            var value = term()
            while (true) {
                skipSpaces()
                value = when (peek()) {
                    '+' -> { position++; value.add(term(), mathContext) }
                    '-' -> { position++; value.subtract(term(), mathContext) }
                    else -> return value
                }
            }
        }

        private fun term(): BigDecimal {
            var value = factor()
            while (true) {
                skipSpaces()
                value = when (peek()) {
                    '*' -> { position++; value.multiply(factor(), mathContext) }
                    '/' -> {
                        position++
                        value.divide(factor(), mathContext)
                    }
                    else -> return value
                }
            }
        }

        private fun factor(): BigDecimal {
            skipSpaces()
            when (peek()) {
                '+' -> { position++; return factor() }
                '-' -> { position++; return factor().negate(mathContext) }
                '(' -> {
                    position++
                    val nested = expression()
                    skipSpaces()
                    require(peek() == ')') { "Falta cerrar el paréntesis" }
                    position++
                    return percentageSuffix(nested)
                }
            }

            val start = position
            var decimalSeen = false
            while (position < source.length) {
                val ch = source[position]
                if (ch.isDigit()) {
                    position++
                } else if (ch == '.' && !decimalSeen) {
                    decimalSeen = true
                    position++
                } else {
                    break
                }
            }
            require(position > start) { "Falta un número" }
            return percentageSuffix(source.substring(start, position).toBigDecimal())
        }

        private fun percentageSuffix(value: BigDecimal): BigDecimal {
            skipSpaces()
            if (peek() == '%') {
                position++
                return value.divide(BigDecimal("100"), mathContext)
            }
            return value
        }

        private fun skipSpaces() {
            while (position < source.length && source[position].isWhitespace()) position++
        }

        private fun peek(): Char? = source.getOrNull(position)
    }
}
