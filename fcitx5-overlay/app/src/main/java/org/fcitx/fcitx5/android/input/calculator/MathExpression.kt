/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 JianYue Contributors
 */
package org.fcitx.fcitx5.android.input.calculator

import kotlin.math.pow

/**
 * Lightweight expression finder + evaluator for IME calculator suggestions.
 * Includes light typo normalization (full-width ops, x/÷, Chinese decimal, etc.).
 */
object MathExpression {

    data class Match(
        /** Substring as it appears in the source (for deletion length). */
        val raw: String,
        /** Normalized expression used for evaluation. */
        val normalized: String,
        val result: String,
    )

    /**
     * Find a trailing evaluable expression in [text], with light correction.
     * Examples: `1+1`, `（2＋3）×4`, `1。5*2=`.
     */
    fun findTrailing(text: String): Match? {
        if (text.isBlank()) return null
        val end = text.length
        var start = end
        var depth = 0
        var sawDigit = false
        var sawOp = false
        while (start > 0) {
            val ch = text[start - 1]
            when {
                ch.isWhitespace() -> start--
                ch in '0'..'9' || ch in '０'..'９' || ch == '.' || ch == '。' -> {
                    sawDigit = true
                    start--
                }
                ch == ')' || ch == '）' -> {
                    depth++
                    start--
                }
                ch == '(' || ch == '（' -> {
                    if (depth == 0) break
                    depth--
                    start--
                }
                isOperatorChar(ch) -> {
                    sawOp = true
                    start--
                }
                ch == '=' || ch == '＝' -> {
                    // allow trailing '=' like `1+1=`
                    if (start == end) {
                        start--
                    } else break
                }
                else -> break
            }
            // keep scanning; bound length
            if (end - start > 64) {
                start = end - 64
                break
            }
        }
        while (start < end && text[start].isWhitespace()) start++
        if (!sawDigit || !sawOp || start >= end) return null
        var sliceEnd = end
        while (sliceEnd > start) {
            val c = text[sliceEnd - 1]
            if (c == '=' || c == '＝' || c.isWhitespace()) sliceEnd-- else break
        }
        val raw = text.substring(start, sliceEnd)
        if (raw.isEmpty()) return null
        val normalized = normalize(raw) ?: return null
        if (!normalized.any { it in "+-*/%" }) return null
        // Reject date/phone-like dashed numbers (`2024-01-01`, `138-0000-0000`) when
        // the only operator is `-` and there are 2+ separators.
        if (!normalized.any { it in "+*/%" }) {
            val parts = normalized.split('-')
            if (parts.size >= 3 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) }) {
                return null
            }
        }
        val value = evaluate(normalized) ?: return null
        return Match(raw = raw, normalized = normalized, result = formatResult(value))
    }

    fun normalize(input: String): String? {
        val sb = StringBuilder()
        for (ch in input.trim()) {
            when (ch) {
                in '０'..'９' -> sb.append('0' + (ch - '０'))
                '。', '．' -> sb.append('.')
                '＋' -> sb.append('+')
                '－', '—', '–', '−' -> sb.append('-')
                '×', '✕', '✖', '＊', '·', 'x', 'X' -> sb.append('*')
                '÷', '／' -> sb.append('/')
                '（' -> sb.append('(')
                '）' -> sb.append(')')
                '％' -> sb.append('%')
                '＝', '=' -> {} // strip equals
                in '0'..'9', '.', '+', '-', '*', '/', '%', '(', ')' -> sb.append(ch)
                else -> if (ch.isWhitespace()) {
                    // skip
                } else return null
            }
        }
        var s = sb.toString()
        // light typo fixes: collapse duplicate binary ops (keep last)
        s = s.replace(Regex("([+*/%]){2,}"), { it.value.last().toString() })
        // `--` → unary handled by parser; `+-` → `-`, `-+` → `-`
        s = s.replace("+-", "-").replace("-+", "-")
        // trailing operator → incomplete
        if (s.isEmpty() || s.last() in "+-*/%") return null
        if (s.first() in "*/%") return null
        return s
    }

    fun evaluate(expr: String): Double? = try {
        val p = Parser(expr)
        val v = p.parseExpression()
        if (!p.eof()) null else v
    } catch (_: Exception) {
        null
    }

    private fun formatResult(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "错误"
        val asLong = v.toLong()
        return if (v == asLong.toDouble() && v in -1e15..1e15) {
            asLong.toString()
        } else {
            // trim trailing zeros
            val s = "%.10f".format(v).trimEnd('0').trimEnd('.')
            s
        }
    }

    private fun isOperatorChar(ch: Char): Boolean =
        ch == '+' || ch == '-' || ch == '*' || ch == '/' || ch == '%' ||
            ch == '＋' || ch == '－' || ch == '—' || ch == '–' || ch == '−' ||
            ch == '×' || ch == '✕' || ch == '✖' || ch == '＊' || ch == '·' ||
            ch == 'x' || ch == 'X' || ch == '÷' || ch == '／' || ch == '％'

    private class Parser(private val s: String) {
        private var i = 0

        fun eof() = i >= s.length

        private fun peek(): Char? = s.getOrNull(i)

        private fun next(): Char = s[i++]

        fun parseExpression(): Double {
            var v = parseTerm()
            while (true) {
                when (peek()) {
                    '+' -> {
                        next(); v += parseTerm()
                    }
                    '-' -> {
                        next(); v -= parseTerm()
                    }
                    else -> return v
                }
            }
        }

        private fun parseTerm(): Double {
            var v = parseFactor()
            while (true) {
                when (peek()) {
                    '*' -> {
                        next(); v *= parseFactor()
                    }
                    '/' -> {
                        next()
                        val d = parseFactor()
                        if (d == 0.0) error("div0")
                        v /= d
                    }
                    '%' -> {
                        next()
                        val d = parseFactor()
                        if (d == 0.0) error("div0")
                        v %= d
                    }
                    else -> return v
                }
            }
        }

        private fun parseFactor(): Double {
            when (peek()) {
                '+' -> {
                    next(); return parseFactor()
                }
                '-' -> {
                    next(); return -parseFactor()
                }
                '(' -> {
                    next()
                    val v = parseExpression()
                    if (peek() != ')') error("paren")
                    next()
                    // optional ^ power after paren
                    return maybePower(v)
                }
            }
            return maybePower(parseNumber())
        }

        private fun maybePower(base: Double): Double {
            // support a^b via ** optional? skip; use ^ if present
            if (peek() == '^') {
                next()
                return base.pow(parseFactor())
            }
            return base
        }

        private fun parseNumber(): Double {
            val start = i
            while (peek()?.isDigit() == true) next()
            if (peek() == '.') {
                next()
                while (peek()?.isDigit() == true) next()
            }
            if (start == i) error("num")
            return s.substring(start, i).toDouble()
        }
    }
}
