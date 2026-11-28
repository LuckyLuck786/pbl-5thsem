package com.changescope.analysis

/**
 * Blanks string literals, comments and regex literals with spaces while keeping every newline and every
 * other character in place, so line numbers and brace structure stay intact for the parsers.
 */
object SourceMask {

    fun python(src: String): String {
        val out = StringBuilder(src)
        var i = 0
        val n = src.length
        while (i < n) {
            val c = src[i]
            when {
                c == '#' -> {
                    while (i < n && src[i] != '\n') { out[i] = ' '; i++ }
                }
                c == '"' || c == '\'' -> {
                    val triple = i + 2 < n && src[i + 1] == c && src[i + 2] == c
                    val q = if (triple) "$c$c$c" else "$c"
                    i += q.length
                    while (i < n) {
                        if (src[i] == '\\' && i + 1 < n) { blank(out, i); blank(out, i + 1); i += 2; continue }
                        if (src.startsWith(q, i)) { i += q.length; break }
                        if (!triple && src[i] == '\n') break
                        blank(out, i); i++
                    }
                }
                else -> i++
            }
        }
        return out.toString()
    }

    /** Java, Kotlin and Go: line and block comments, string and char literals, Go raw strings and text blocks. */
    fun clike(src: String, lang: com.changescope.domain.Lang): String {
        val out = StringBuilder(src)
        val n = src.length
        var i = 0
        while (i < n) {
            val c = src[i]
            when {
                c == '/' && i + 1 < n && src[i + 1] == '/' -> while (i < n && src[i] != '\n') { blank(out, i); i++ }
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    blank(out, i); blank(out, i + 1); i += 2
                    while (i < n && !(src[i] == '*' && i + 1 < n && src[i + 1] == '/')) { blank(out, i); i++ }
                    if (i < n) { blank(out, i); blank(out, i + 1); i += 2 }
                }
                c == '"' && src.startsWith("\"\"\"", i) && lang != com.changescope.domain.Lang.GO -> {
                    i += 3
                    while (i < n && !src.startsWith("\"\"\"", i)) { blank(out, i); i++ }
                    i += 3
                }
                c == '`' && lang == com.changescope.domain.Lang.GO -> {
                    i++
                    while (i < n && src[i] != '`') { blank(out, i); i++ }
                    i++
                }
                c == '"' || c == '\'' -> {
                    i++
                    while (i < n && src[i] != c && src[i] != '\n') {
                        if (src[i] == '\\' && i + 1 < n && src[i + 1] != '\n') { blank(out, i); i++ }
                        blank(out, i); i++
                    }
                    i++
                }
                else -> i++
            }
        }
        return out.toString()
    }

    fun typescript(src: String): String {
        val out = StringBuilder(src)
        val n = src.length
        var i = 0
        // Stack of template-literal brace depths; when non-empty we are inside ${ ... } of a template.
        val templateDepth = ArrayDeque<Int>()
        var braceDepth = 0
        var lastSignificant = '\u0000'
        var lastWord = ""
        while (i < n) {
            val c = src[i]
            when {
                c == '/' && i + 1 < n && src[i + 1] == '/' -> {
                    while (i < n && src[i] != '\n') { blank(out, i); i++ }
                }
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    blank(out, i); blank(out, i + 1); i += 2
                    while (i < n && !(src[i] == '*' && i + 1 < n && src[i + 1] == '/')) { blank(out, i); i++ }
                    if (i < n) { blank(out, i); blank(out, i + 1); i += 2 }
                }
                c == '\'' || c == '"' -> {
                    i++
                    while (i < n && src[i] != c && src[i] != '\n') {
                        if (src[i] == '\\' && i + 1 < n && src[i + 1] != '\n') { blank(out, i); i++ }
                        blank(out, i); i++
                    }
                    if (i < n && src[i] == c) i++
                    lastSignificant = 'a'; lastWord = ""
                }
                c == '`' -> {
                    i = skipTemplate(src, out, i + 1, templateDepth, braceDepth)
                    lastSignificant = 'a'; lastWord = ""
                }
                c == '/' && regexAllowed(lastSignificant, lastWord) -> {
                    val end = regexEnd(src, i + 1)
                    if (end > 0) {
                        for (k in i + 1 until end) blank(out, k)
                        i = end + 1
                        while (i < n && src[i].isLetter()) i++
                        lastSignificant = 'a'; lastWord = ""
                    } else { lastSignificant = c; i++ }
                }
                c == '{' -> { braceDepth++; lastSignificant = c; lastWord = ""; i++ }
                c == '}' -> {
                    if (templateDepth.isNotEmpty() && templateDepth.last() == braceDepth) {
                        templateDepth.removeLast()
                        i = skipTemplate(src, out, i + 1, templateDepth, braceDepth)
                        lastSignificant = 'a'; lastWord = ""
                    } else { braceDepth--; lastSignificant = c; lastWord = ""; i++ }
                }
                c.isLetterOrDigit() || c == '_' || c == '$' -> {
                    val s = i
                    while (i < n && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '$')) i++
                    lastWord = src.substring(s, i); lastSignificant = 'a'
                }
                c.isWhitespace() -> i++
                else -> { lastSignificant = c; lastWord = ""; i++ }
            }
        }
        return out.toString()
    }

    /** Blanks template text from [start] until the closing backtick or the next `${`, returning the next index to scan. */
    private fun skipTemplate(src: String, out: StringBuilder, start: Int, stack: ArrayDeque<Int>, braceDepth: Int): Int {
        var i = start
        while (i < src.length) {
            val ch = src[i]
            if (ch == '\\' && i + 1 < src.length) { blank(out, i); blank(out, i + 1); i += 2; continue }
            if (ch == '`') return i + 1
            if (ch == '$' && i + 1 < src.length && src[i + 1] == '{') {
                stack.addLast(braceDepth)
                return i + 2
            }
            blank(out, i); i++
        }
        return i
    }

    private val REGEX_PREV = "(,=:[!&|?{};+-*%~^".toSet()
    private val REGEX_KEYWORDS = setOf("return", "typeof", "case", "in", "of", "delete", "void", "throw", "new", "yield", "await")

    private fun regexAllowed(prev: Char, word: String) =
        prev == '\u0000' || prev in REGEX_PREV || (prev == 'a' && word in REGEX_KEYWORDS)

    /** Index of the closing slash of a regex literal starting after [start], or -1 if this is not a regex on one line. */
    private fun regexEnd(src: String, start: Int): Int {
        var i = start
        var inClass = false
        if (i < src.length && (src[i] == '/' || src[i] == '*')) return -1
        while (i < src.length) {
            val ch = src[i]
            when {
                ch == '\n' -> return -1
                ch == '\\' -> i++
                ch == '[' -> inClass = true
                ch == ']' -> inClass = false
                ch == '/' && !inClass -> return i
            }
            i++
        }
        return -1
    }

    private fun blank(out: StringBuilder, i: Int) {
        if (i < out.length && out[i] != '\n') out[i] = ' '
    }
}
