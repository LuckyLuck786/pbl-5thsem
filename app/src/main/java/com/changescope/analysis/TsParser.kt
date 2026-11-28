package com.changescope.analysis

import com.changescope.domain.FnDef
import com.changescope.domain.ImportBinding
import com.changescope.domain.Lang
import com.changescope.domain.ParsedModule
import com.changescope.domain.TestDef

/**
 * Brace-matching parser for TypeScript, TSX, JavaScript and JSX. It records module-scope functions
 * (declarations, arrow functions and known React wrappers), class methods and object-literal methods,
 * imports with resolved target files, default exports, and it()/test() blocks in test files. Anonymous
 * callbacks belong to the function or module that contains them.
 */
object TsParser {
    val EXTENSIONS = listOf(".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs")
    private const val ID = """[A-Za-z_$][\w$]*"""
    private val FUNCTION_DECL = Regex("""\bfunction\s*\*?\s*($ID)\s*(?:<[^>(){}]*>)?\s*\(""")
    private val CONST_DECL = Regex("""\b(?:const|let|var)\s+($ID)\s*(?::[^=;]{1,200}?)?=\s*""")
    private val CLASS_DECL = Regex("""\bclass\s+($ID)[^{;]*\{""")
    private val METHOD = Regex("""^\s*(?:(?:public|private|protected|static|async|readonly|override|abstract|get|set)\s+)*\*?\s*($ID)\s*(?:<[^>(){}]*>)?\s*\(""")
    private val PROPERTY_FN = Regex("""^\s*(?:(?:public|private|protected|static|readonly)\s+)*($ID)\s*(?::[^=]{1,200}?)?=\s*(?:async\s+)?(?:\([^)]*\)|$ID)\s*(?::[^=]{1,100}?)?=>""")
    private val OBJ_PROP_FN = Regex("""^\s*($ID)\s*:\s*(?:async\s+)?(?:function\b|\([^)]*\)\s*(?::[^=]{1,100}?)?=>|$ID\s*=>)""")
    private val WRAPPERS = setOf("useCallback", "useMemo", "memo", "forwardRef", "React.memo", "React.forwardRef", "observer")
    private val NOT_METHODS = setOf("if", "for", "while", "switch", "catch", "return", "function", "with", "else", "do", "try", "new", "await", "typeof")
    private val IMPORT_END = Regex("""from\s*['"][^'"]+['"]|^\s*import\s+['"]""")
    private val TOP_DECL = Regex("""^(?:export\s+)?(?:default\s+)?(?:async\s+)?(?:const|let|var|function|class|interface|type|enum)\s+($ID)""")
    private val ASYNC_PREFIX = Regex("""^async\s+""")
    private val FN_EXPR = Regex("""^function\b[^(]*\(""")
    private val ARROW_AFTER_PARAMS = Regex("""^\s*(?::[^=]{0,150}?)?=>""")
    private val GENERIC_PARAMS = Regex("""^<[^>]*>\s*\(""")
    private val SINGLE_PARAM_ARROW = Regex("""^$ID\s*=>""")
    private val NAMESPACE_IMPORT = Regex("""\*\s+as\s+($ID)""")
    private val NAMED_IMPORTS = Regex("""\{([^}]*)\}""")
    private val AS = Regex("""\s+as\s+""")
    private val DEFAULT_IMPORT = Regex("""^\s*($ID)""")
    private val TEST_TITLE = Regex("""^\s*['"`]([^'"`]{1,160})['"`]""")
    private val IMPORT_FROM = Regex("""^import\s+(type\s+)?(.*?)\s*from\s*['"]([^'"]+)['"]""", RegexOption.DOT_MATCHES_ALL)
    private val IMPORT_BARE = Regex("""^import\s+['"]([^'"]+)['"]""")
    private val REQUIRE = Regex("""\b(?:const|let|var)\s+($ID)\s*=\s*require\(\s*['"]([^'"]+)['"]\s*\)""")
    private val EXPORT_DEFAULT_FN = Regex("""\bexport\s+default\s+(?:async\s+)?function\s*\*?\s*($ID)""")
    private val EXPORT_DEFAULT_NAME = Regex("""\bexport\s+default\s+($ID)\s*;?\s*$""")
    private val TEST_CALL = Regex("""\b(it|test)(?:\.(?:only|skip|concurrent))?\s*\(""")

    fun isSupported(path: String) = EXTENSIONS.any { path.endsWith(it) } && !path.endsWith(".d.ts") && !path.contains(".min.")

    fun isTestPath(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name.contains(".test.") || name.contains(".spec.") ||
            path.split('/').dropLast(1).any { it == "__tests__" || it == "tests" || it == "test" || it == "e2e" }
    }

    fun parse(path: String, source: String, exists: (String) -> Boolean): ParsedModule {
        val lines = source.fastLines()
        val maskedText = SourceMask.typescript(source)
        val masked = maskedText.fastLines()
        val lineStart = IntArray(masked.size + 1)
        run { var off = 0; masked.forEachIndexed { i, l -> lineStart[i] = off; off += l.length + 1 }; lineStart[masked.size] = off }
        fun lineOf(offset: Int): Int { var lo = 0; var hi = masked.size - 1; while (lo < hi) { val mid = (lo + hi + 1) / 2; if (lineStart[mid] <= offset) lo = mid else hi = mid - 1 }; return lo + 1 }
        val depth = braceDepths(maskedText)

        val fns = mutableListOf<FnDef>()
        val ranges = mutableListOf<IntRange>()
        fun add(qual: String, startOff: Int, endOff: Int) {
            if (endOff <= startOff || fns.any { it.qualName == qual }) return
            val s = lineOf(startOff); val e = lineOf(endOff)
            fns += FnDef("$path::$qual", path, qual, s, e, Lang.TYPESCRIPT)
            ranges += s..e
        }

        // 1. function declarations at module scope
        for (m in FUNCTION_DECL.findAll(maskedText)) {
            if (depth[m.range.first] != 0) continue
            val open = m.range.last
            val body = bodyAfterParams(maskedText, open) ?: continue
            add(m.groupValues[1], m.range.first, matchBrace(maskedText, body))
        }
        // 2. const/let/var bindings to arrow functions, function expressions or React wrappers, at module scope
        for (m in CONST_DECL.findAll(maskedText)) {
            if (depth[m.range.first] != 0) continue
            val name = m.groupValues[1]
            val end = functionValueEnd(maskedText, m.range.last + 1)
            if (end != null) add(name, m.range.first, end)
            else objectMethods(maskedText, m.range.last + 1, name, depth, ::add)
        }
        // 3. classes: methods and arrow properties
        for (m in CLASS_DECL.findAll(maskedText)) {
            if (depth[m.range.first] != 0) continue
            val open = m.range.last
            val close = matchBrace(maskedText, open)
            val cls = m.groupValues[1]
            var off = open + 1
            while (off < close) {
                val lineEnd = maskedText.indexOf('\n', off).let { if (it < 0 || it > close) close else it }
                if (depth[off] == depth[open] + 1) {
                    val text = maskedText.substring(off, lineEnd)
                    val mm = METHOD.find(text)
                    val pm = PROPERTY_FN.find(text)
                    if (pm != null) {
                        val arrow = maskedText.indexOf("=>", off + pm.range.first)
                        val end = arrowBodyEnd(maskedText, arrow + 2)
                        add("$cls.${pm.groupValues[1]}", off, end)
                        off = maxOf(end, lineEnd); continue
                    } else if (mm != null && mm.groupValues[1] !in NOT_METHODS) {
                        val paren = off + mm.range.last
                        val body = bodyAfterParams(maskedText, paren)
                        if (body != null && body < close) {
                            val end = matchBrace(maskedText, body)
                            add("$cls.${mm.groupValues[1]}", off, end)
                            off = maxOf(end, lineEnd); continue
                        }
                    }
                }
                off = lineEnd + 1
            }
        }

        val inFn = BooleanArray(lines.size + 2)
        ranges.forEach { r -> for (k in r) if (k < inFn.size) inFn[k] = true }
        val moduleLines = (1..lines.size).filter { !inFn[it] && masked[it - 1].isNotBlank() }.toSet()

        // Imports read from the original text (the masker blanks the module specifiers).
        val imports = mutableListOf<ImportBinding>()
        val moduleNames = mutableMapOf<Int, List<String>>()
        var i = 0
        while (i < lines.size) {
            val t = masked[i].trimStart()
            if (t.startsWith("import") && depth[lineStart[i]] == 0) {
                var stmt = lines[i]; var j = i
                while (!IMPORT_END.containsMatchIn(stmt) && j + 1 < lines.size && j - i < 40) { j++; stmt += " " + lines[j] }
                val bound = parseImport(path, stmt.trim(), i + 1, exists)
                imports += bound
                if (bound.isNotEmpty()) moduleNames[i + 1] = bound.map { it.local }
                i = j + 1; continue
            }
            REQUIRE.find(lines[i])?.let { r ->
                imports += ImportBinding(r.groupValues[1], null, resolveSpec(path, r.groupValues[2], exists), r.groupValues[2], i + 1)
            }
            if (depth[lineStart[i]] == 0) {
                TOP_DECL.find(t)?.let {
                    moduleNames[i + 1] = listOf(it.groupValues[1])
                }
            }
            i++
        }
        val defaultExport = EXPORT_DEFAULT_FN.find(maskedText)?.groupValues?.get(1)
            ?: masked.firstNotNullOfOrNull { EXPORT_DEFAULT_NAME.find(it.trim())?.groupValues?.get(1) }

        val isTest = isTestPath(path)
        val tests = if (isTest) findTests(path, source, maskedText, ::lineOf) else emptyList()
        return ParsedModule(path, Lang.TYPESCRIPT, lines, fns.sortedBy { it.start }, imports, moduleLines, moduleNames,
            isTest, tests, masked, defaultExport)
    }

    /** Brace depth before each character. */
    private fun braceDepths(text: String): IntArray {
        val d = IntArray(text.length + 1)
        var cur = 0
        for (k in text.indices) {
            d[k] = cur
            when (text[k]) { '{' -> cur++; '}' -> if (cur > 0) cur-- }
        }
        d[text.length] = cur
        return d
    }

    fun matchBrace(text: String, open: Int): Int {
        var depth = 0
        var k = open
        while (k < text.length) {
            when (text[k]) {
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return k }
            }
            k++
        }
        return text.length - 1
    }

    private fun matchParen(text: String, open: Int): Int {
        var depth = 0
        var k = open
        while (k < text.length) {
            when (text[k]) {
                '(' -> depth++
                ')' -> { depth--; if (depth == 0) return k }
            }
            k++
        }
        return -1
    }

    /** Offset of the body's opening brace for a parameter list starting at [openParen], skipping a return type. */
    private fun bodyAfterParams(text: String, openParen: Int): Int? {
        val close = matchParen(text, openParen)
        if (close < 0) return null
        var k = close + 1
        var angle = 0; var paren = 0; var bracket = 0
        while (k < text.length) {
            val c = text[k]
            when {
                c == '<' -> angle++
                c == '>' && k > 0 && text[k - 1] == '=' -> {}
                c == '>' -> if (angle > 0) angle--
                c == '(' -> paren++
                c == ')' -> paren--
                c == '[' -> bracket++
                c == ']' -> bracket--
                c == '{' && angle == 0 && paren == 0 && bracket == 0 -> {
                    val before = text.substring(close + 1, k).trim()
                    // `): { a: string } {` would need a parser; an empty or ':'-prefixed gap is a body or a return type.
                    return if (before.isEmpty() || before.startsWith(":")) k else null
                }
                c == ';' && angle == 0 && paren == 0 -> return null
            }
            k++
        }
        return null
    }

    /** If the value starting at [start] is a function (arrow, function expression or known wrapper), returns its end offset. */
    private fun functionValueEnd(text: String, start: Int): Int? {
        var k = start
        while (k < text.length && text[k].isWhitespace()) k++
        val rest = text.substring(k, minOf(text.length, k + 300))
        val asyncLen = ASYNC_PREFIX.find(rest)?.value?.length ?: 0
        val r = rest.substring(asyncLen)
        val p = k + asyncLen
        FN_EXPR.find(r)?.let { m ->
            val body = bodyAfterParams(text, p + m.range.last) ?: return null
            return matchBrace(text, body)
        }
        if (r.startsWith("(")) {
            val close = matchParen(text, p)
            if (close < 0) return null
            val after = text.substring(close + 1, minOf(text.length, close + 200))
            val arrow = ARROW_AFTER_PARAMS.find(after) ?: return null
            return arrowBodyEnd(text, close + 1 + arrow.range.last + 1)
        }
        GENERIC_PARAMS.find(r)?.let { m ->
            val close = matchParen(text, p + m.range.last)
            val after = text.substring(close + 1, minOf(text.length, close + 200))
            val arrow = ARROW_AFTER_PARAMS.find(after) ?: return null
            return arrowBodyEnd(text, close + 1 + arrow.range.last + 1)
        }
        SINGLE_PARAM_ARROW.find(r)?.let { m -> return arrowBodyEnd(text, p + m.range.last + 1) }
        val wrapper = WRAPPERS.firstOrNull { r.startsWith("$it(") || r.startsWith("$it<") }
        if (wrapper != null) {
            val open = text.indexOf('(', p + wrapper.length)
            val close = matchParen(text, open)
            return if (close > 0) close else null
        }
        return null
    }

    /** End of an arrow function body that starts at [start] (just after `=>`). */
    private fun arrowBodyEnd(text: String, start: Int): Int {
        var k = start
        while (k < text.length && text[k].isWhitespace()) k++
        if (k < text.length && text[k] == '{') return matchBrace(text, k)
        // Expression body: runs until a terminator at depth 0.
        var depth = 0
        while (k < text.length) {
            val c = text[k]
            when (c) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> { if (depth == 0) return k - 1; depth-- }
                ';' -> if (depth == 0) return k
                ',' -> if (depth == 0) return k - 1
                '\n' -> if (depth == 0) {
                    val next = text.substring(k + 1).trimStart()
                    val prev = text.substring(start, k).trimEnd()
                    val continues = prev.endsWith("=>") || prev.endsWith("?") || prev.endsWith(":") || prev.endsWith("&&") ||
                        prev.endsWith("||") || prev.endsWith("(") || prev.endsWith("=") ||
                        next.startsWith(".") || next.startsWith("?") || next.startsWith(":") || next.startsWith("&&") || next.startsWith("||")
                    if (!continues) return k
                }
            }
            k++
        }
        return text.length - 1
    }

    /** Methods and function-valued properties of an object literal bound at module scope: `const api = { get() {}, post: () => {} }`. */
    private fun objectMethods(text: String, start: Int, owner: String, depth: IntArray, add: (String, Int, Int) -> Unit) {
        var k = start
        while (k < text.length && text[k].isWhitespace()) k++
        if (k >= text.length || text[k] != '{') return
        val close = matchBrace(text, k)
        val inner = depth[k] + 1
        var off = k + 1
        while (off < close) {
            val lineEnd = text.indexOf('\n', off).let { if (it < 0 || it > close) close else it }
            if (depth[off] == inner) {
                val line = text.substring(off, lineEnd)
                val pm = OBJ_PROP_FN.find(line)
                val mm = METHOD.find(line)
                if (pm != null) {
                    val end = functionValueEnd(text, off + line.indexOf(':', pm.range.first) + 1)
                    if (end != null) { add("$owner.${pm.groupValues[1]}", off, end); off = maxOf(end, lineEnd); continue }
                } else if (mm != null && mm.groupValues[1] !in NOT_METHODS) {
                    val body = bodyAfterParams(text, off + mm.range.last)
                    if (body != null && body < close) {
                        val end = matchBrace(text, body)
                        add("$owner.${mm.groupValues[1]}", off, end); off = maxOf(end, lineEnd); continue
                    }
                }
            }
            off = lineEnd + 1
        }
    }

    private fun parseImport(path: String, stmt: String, line: Int, exists: (String) -> Boolean): List<ImportBinding> {
        IMPORT_BARE.find(stmt)?.let { return emptyList() }
        val m = IMPORT_FROM.find(stmt) ?: return emptyList()
        val clause = m.groupValues[2].trim()
        val spec = m.groupValues[3]
        val target = resolveSpec(path, spec, exists)
        val out = mutableListOf<ImportBinding>()
        var rest = clause
        NAMESPACE_IMPORT.find(rest)?.let { out += ImportBinding(it.groupValues[1], null, target, spec, line); rest = rest.replace(it.value, "") }
        NAMED_IMPORTS.find(rest)?.let { braces ->
            braces.groupValues[1].split(',').map { it.trim().removePrefix("type ").trim() }.filter { it.isNotEmpty() }.forEach { part ->
                val pieces = part.split(AS)
                val name = pieces[0].trim()
                out += ImportBinding(pieces.getOrElse(1) { name }.trim(), name, target, spec, line)
            }
            rest = rest.replace(braces.value, "")
        }
        DEFAULT_IMPORT.find(rest.trim().trimEnd(','))?.let { out += ImportBinding(it.groupValues[1], "default", target, spec, line) }
        return out
    }

    /** Resolves an import specifier to a repository file; bare package names stay external (null). */
    fun resolveSpec(fromPath: String, spec: String, exists: (String) -> Boolean): String? {
        val dir = fromPath.substringBeforeLast('/', "")
        val base = when {
            spec.startsWith("./") || spec.startsWith("../") || spec == "." || spec == ".." -> normalize("$dir/$spec")
            spec.startsWith("@/") || spec.startsWith("~/") -> {
                val parts = dir.split('/')
                val srcIdx = parts.lastIndexOf("src")
                if (srcIdx < 0) return null
                normalize(parts.take(srcIdx + 1).joinToString("/") + "/" + spec.substring(2))
            }
            spec.startsWith("/") -> normalize(spec.removePrefix("/"))
            else -> return null
        }
        val stripped = EXTENSIONS.firstOrNull { base.endsWith(it) }?.let { base.removeSuffix(it) } ?: base
        val candidates = listOf(base) + EXTENSIONS.map { stripped + it } + EXTENSIONS.map { "$stripped/index$it" }
        return candidates.firstOrNull { exists(it) && isSupported(it) }
    }

    fun normalize(p: String): String {
        val out = ArrayDeque<String>()
        for (seg in p.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (out.isNotEmpty()) out.removeLast()
                else -> out.addLast(seg)
            }
        }
        return out.joinToString("/")
    }

    private fun findTests(path: String, source: String, masked: String, lineOf: (Int) -> Int): List<TestDef> {
        val out = mutableListOf<TestDef>()
        val seen = mutableMapOf<String, Int>()
        for (m in TEST_CALL.findAll(masked)) {
            val open = m.range.last
            val close = matchParen(masked, open)
            if (close < 0) continue
            val title = TEST_TITLE.find(source.substring(open + 1, minOf(source.length, open + 200)))
                ?.groupValues?.get(1) ?: continue
            val n = seen.merge(title, 1, Int::plus)!!
            val name = if (n > 1) "$title #$n" else title
            out += TestDef("$path::$name", path, name, lineOf(m.range.first), lineOf(close), Lang.TYPESCRIPT)
        }
        return out
    }
}
