package io.github.xmajorsavage.openobd2.protocol

class FormulaException(message: String) : Exception(message)

/**
 * Safe math expression evaluator for PID formulas in community vehicle profiles,
 * e.g. "((A * 256) + B) / 4" or "A - 40".
 *
 * Supported: numbers, variables A..N (response data bytes), + - * / %, ^ (power),
 * bitwise & and |, parentheses, unary minus, and the functions abs, min, max, sqrt,
 * round, floor, ceil, int and signed (two's complement).
 * Nothing is executed as code, so untrusted profile formulas cannot run arbitrary logic.
 */
object FormulaEvaluator {

    fun evaluate(formula: String, bytes: Map<Char, Double>): Double {
        val parser = Parser(formula, bytes.mapKeys { it.key.uppercaseChar() })
        val value = parser.parseExpression()
        parser.expectEnd()
        if (value.isNaN() || value.isInfinite()) throw FormulaException("Formula result is not a finite number")
        return value
    }

    /** Convenience overload: maps data[0] -> A, data[1] -> B, ... */
    fun evaluate(formula: String, data: List<Int>): Double =
        evaluate(formula, data.mapIndexed { i, b -> ('A' + i) to b.toDouble() }.toMap())

    /** Checks syntax without needing byte values. Returns an error message or null if OK. */
    fun validate(formula: String): String? {
        val vars = ('A'..'N').associateWith { 1.0 }
        return try {
            evaluate(formula, vars)
            null
        } catch (e: FormulaException) {
            e.message ?: "Invalid formula"
        }
    }

    private class Parser(private val s: String, private val vars: Map<Char, Double>) {
        private var pos = 0

        fun parseExpression(): Double = parseBitwiseOr()

        private fun parseBitwiseOr(): Double {
            var v = parseBitwiseAnd()
            while (true) {
                skipWs()
                if (peek() == '|') {
                    pos++
                    v = (v.toLong() or parseBitwiseAnd().toLong()).toDouble()
                } else return v
            }
        }

        private fun parseBitwiseAnd(): Double {
            var v = parseAdditive()
            while (true) {
                skipWs()
                if (peek() == '&') {
                    pos++
                    v = (v.toLong() and parseAdditive().toLong()).toDouble()
                } else return v
            }
        }

        private fun parseAdditive(): Double {
            var v = parseTerm()
            while (true) {
                skipWs()
                when (peek()) {
                    '+' -> { pos++; v += parseTerm() }
                    '-' -> { pos++; v -= parseTerm() }
                    else -> return v
                }
            }
        }

        private fun parseTerm(): Double {
            var v = parseUnary()
            while (true) {
                skipWs()
                when (peek()) {
                    '*' -> { pos++; v *= parseUnary() }
                    '/' -> {
                        pos++
                        val d = parseUnary()
                        if (d == 0.0) throw FormulaException("Division by zero")
                        v /= d
                    }
                    '%' -> { pos++; v %= parseUnary() }
                    else -> return v
                }
            }
        }

        private fun parseUnary(): Double {
            skipWs()
            return when (peek()) {
                '-' -> { pos++; -parseUnary() }
                '+' -> { pos++; parseUnary() }
                else -> parsePower()
            }
        }

        private fun parsePower(): Double {
            val base = parsePrimary()
            skipWs()
            if (peek() == '^') {
                pos++
                return Math.pow(base, parseUnary())
            }
            return base
        }

        private fun parsePrimary(): Double {
            skipWs()
            val c = peek() ?: throw FormulaException("Unexpected end of formula")
            if (c == '(') {
                pos++
                val v = parseExpression()
                skipWs()
                if (peek() != ')') throw FormulaException("Missing ')'")
                pos++
                return v
            }
            if (c.isDigit() || c == '.') {
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                return s.substring(start, pos).toDoubleOrNull() ?: throw FormulaException("Bad number")
            }
            if (c.isLetter()) {
                val start = pos
                while (pos < s.length && s[pos].isLetter()) pos++
                val word = s.substring(start, pos)
                skipWs()
                if (peek() == '(') return callFunction(word.lowercase())
                if (word.length == 1) {
                    val key = word.uppercase()[0]
                    return vars[key] ?: throw FormulaException("No value for variable " + key)
                }
                if (word.lowercase() == "pi") return Math.PI
                throw FormulaException("Unknown name '" + word + "'")
            }
            throw FormulaException("Unexpected character '" + c + "'")
        }

        private fun callFunction(name: String): Double {
            pos++ // '('
            val args = mutableListOf<Double>()
            skipWs()
            if (peek() != ')') {
                args += parseExpression()
                skipWs()
                while (peek() == ',') {
                    pos++
                    args += parseExpression()
                    skipWs()
                }
            }
            if (peek() != ')') throw FormulaException("Missing ')' after " + name + "(")
            pos++
            fun need(n: Int) { if (args.size != n) throw FormulaException(name + " expects " + n + " argument(s)") }
            return when (name) {
                "abs" -> { need(1); kotlin.math.abs(args[0]) }
                "sqrt" -> { need(1); kotlin.math.sqrt(args[0]) }
                "round" -> { need(1); Math.round(args[0]).toDouble() }
                "floor" -> { need(1); kotlin.math.floor(args[0]) }
                "ceil" -> { need(1); kotlin.math.ceil(args[0]) }
                "int" -> { need(1); args[0].toLong().toDouble() }
                "min" -> { if (args.size < 2) throw FormulaException("min expects 2+ arguments"); args.min() }
                "max" -> { if (args.size < 2) throw FormulaException("max expects 2+ arguments"); args.max() }
                "signed" -> {
                    need(1)
                    val v = args[0].toLong()
                    when {
                        v in 0..0xFF && v > 0x7F -> (v - 0x100).toDouble()
                        v in 0x100..0xFFFF && v > 0x7FFF -> (v - 0x10000).toDouble()
                        else -> v.toDouble()
                    }
                }
                else -> throw FormulaException("Unknown function '" + name + "'")
            }
        }

        fun expectEnd() {
            skipWs()
            if (pos < s.length) throw FormulaException("Unexpected '" + s[pos] + "' at position " + pos)
        }

        private fun peek(): Char? = if (pos < s.length) s[pos] else null

        private fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
    }
}
