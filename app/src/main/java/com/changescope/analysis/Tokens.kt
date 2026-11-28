package com.changescope.analysis

/** A use of a name on one line: a call `a.b(`, a JSX element `<Card`, or a plain reference `handler`. */
data class NameUse(val kind: Kind, val expr: String) {
    enum class Kind { CALL, JSX, REF }
}

/**
 * Single-pass scanner over a masked line. Replaces three regexes (calls, JSX, identifiers) that were slow on
 * Android's regex engine. A dotted chain followed by `(` (optionally after a short `<...>` type argument) is a
 * call; otherwise only the head of a chain is reported as a reference.
 */
object Tokens {
    private const val MAX_GENERIC = 80

    private fun isStart(c: Char) = c.isLetter() || c == '_' || c == '$'
    private fun isPart(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'

    fun scan(line: String, jsx: Boolean): List<NameUse> {
        val out = ArrayList<NameUse>(4)
        val n = line.length
        var i = 0
        while (i < n) {
            val c = line[i]
            if (jsx && c == '<' && i + 1 < n && line[i + 1].isUpperCase()) {
                var j = i + 1
                while (j < n && (isPart(line[j]) || line[j] == '.')) j++
                if (j >= n || line[j].isWhitespace() || line[j] == '/' || line[j] == '>') out += NameUse(NameUse.Kind.JSX, line.substring(i + 1, j))
                i = j; continue
            }
            if (!isStart(c) || (i > 0 && (isPart(line[i - 1]) || line[i - 1] == '.'))) {
                // Skip the rest of an identifier or number so its tail is not read as a new name.
                if (isPart(c)) { while (i < n && isPart(line[i])) i++ } else i++
                continue
            }
            val start = i
            val parts = ArrayList<String>(2)
            var j = i
            while (true) {
                val s = j
                while (j < n && isPart(line[j])) j++
                parts += line.substring(s, j)
                var k = j
                while (k < n && line[k] == ' ') k++
                val dot = when {
                    k < n && line[k] == '.' && k + 1 < n && line[k + 1] != '.' -> k + 1
                    k + 1 < n && line[k] == '?' && line[k + 1] == '.' -> k + 2
                    else -> -1
                }
                if (dot < 0) break
                var m = dot
                while (m < n && line[m] == ' ') m++
                if (m >= n || !isStart(line[m])) break
                j = m
            }
            var k = j
            while (k < n && line[k] == ' ') k++
            if (k < n && line[k] == '<') {
                val close = line.indexOf('>', k)
                if (close in (k + 1)..(k + MAX_GENERIC) && line.substring(k + 1, close).none { it == '(' || it == ';' || it == '=' || it == '<' }) {
                    k = close + 1
                    while (k < n && line[k] == ' ') k++
                }
            }
            if (k < n && line[k] == '(') out += NameUse(NameUse.Kind.CALL, parts.joinToString("."))
            else out += NameUse(NameUse.Kind.REF, parts[0])
            i = if (j > start) j else start + 1
        }
        return out
    }
}
