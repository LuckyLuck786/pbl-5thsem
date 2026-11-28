package com.changescope.analysis

import com.changescope.domain.FnDef
import com.changescope.domain.ImportBinding
import com.changescope.domain.Lang
import com.changescope.domain.ParsedModule
import com.changescope.domain.TestDef

/**
 * Indentation-based Python parser. Finds functions, async functions and methods (nested ones are qualified
 * as Outer.inner), module-level lines and names, imports (absolute, relative and parenthesised) and test
 * functions. Source is masked first so strings and comments never confuse it.
 */
object PythonParser {
    private val DEF = Regex("""^(?:async\s+)?def\s+(\w+)\s*\(""")
    private val CLASS = Regex("""^class\s+(\w+)""")
    private val ASSIGN = Regex("""^(\w+)\s*(?::[^=]+)?=(?!=)""")
    private val FROM = Regex("""^from\s+(\.*)([\w.]*)\s+import\s+(.+)$""")
    private val IMPORT = Regex("""^import\s+(.+)$""")
    private val AS = Regex("""\s+as\s+""")
    private val NAME = Regex("""[A-Za-z_]\w*""")
    private val ASSIGNED = Regex("""([A-Za-z_]\w*(?:\s*,\s*[A-Za-z_]\w*)*)\s*(?::[^=\n]{1,80})?(?:=(?!=)|:=)""")
    private val FOR_VARS = Regex("""\bfor\s+([A-Za-z_][\w\s,()]{0,80}?)\s+in\b""")
    private val AS_NAME = Regex("""\bas\s+([A-Za-z_]\w*)""")
    private val PARAMS = Regex("""def\s+\w+\s*\(([^)]{0,600})\)|lambda\b([^:]{0,200}):""")
    private val PARAM_NAME = Regex("""(?:^|[,(*\s])([A-Za-z_]\w*)\s*(?=[:=,)]|$)""")

    fun isTestPath(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name.startsWith("test_") || name.endsWith("_test.py") || name == "conftest.py" ||
            path.split('/').dropLast(1).any { it == "tests" || it == "test" }
    }

    fun parse(path: String, source: String, exists: (String) -> Boolean): ParsedModule {
        val lines = source.fastLines()
        val masked = SourceMask.python(source).fastLines()
        val fns = mutableListOf<FnDef>()
        val moduleNames = mutableMapOf<Int, List<String>>()
        val imports = mutableListOf<ImportBinding>()
        val inFunction = BooleanArray(lines.size + 2)
        // Scope stack of (indent, qualified name) for classes and functions.
        val scope = ArrayDeque<Pair<Int, String>>()

        var i = 0
        while (i < masked.size) {
            val line = masked[i]
            val stripped = line.trimStart()
            if (stripped.isEmpty()) { i++; continue }
            val indent = line.length - stripped.length
            while (scope.isNotEmpty() && scope.last().first >= indent) scope.removeLast()
            val prefix = scope.joinToString(".") { it.second }

            val def = DEF.find(stripped)
            val cls = CLASS.find(stripped)
            when {
                def != null -> {
                    val name = def.groupValues[1]
                    val qual = if (prefix.isEmpty()) name else "$prefix.$name"
                    val end = blockEnd(masked, i, indent)
                    fns += FnDef("$path::$qual", path, qual, i + 1, end + 1, Lang.PYTHON)
                    for (k in i..end) inFunction[k + 1] = true
                    scope.addLast(indent to name)
                    if (indent == 0) moduleNames[i + 1] = listOf(name)
                }
                cls != null -> {
                    scope.addLast(indent to cls.groupValues[1])
                    if (indent == 0) moduleNames[i + 1] = listOf(cls.groupValues[1])
                }
                indent == 0 -> {
                    var full = stripped
                    // Parenthesised imports and other bracketed statements may span lines.
                    var j = i
                    if (full.startsWith("from ") && full.contains('(') && !full.contains(')')) {
                        while (j + 1 < masked.size && !full.contains(')')) { j++; full += " " + masked[j].trim() }
                    }
                    parseImport(path, full.replace("(", " ").replace(")", " ").replace("\\", " "), i + 1, exists)?.let { b ->
                        imports += b
                        moduleNames[i + 1] = b.map { it.local }
                    }
                    ASSIGN.find(stripped)?.let { moduleNames[i + 1] = listOf(it.groupValues[1]) }
                }
            }
            i++
        }
        val moduleLines = (1..lines.size).filter { !inFunction[it] && lines[it - 1].isNotBlank() }.toSet()
        val isTest = isTestPath(path)
        val tests = if (!isTest) emptyList() else fns.filter { it.qualName.substringAfterLast('.').startsWith("test") }
            .map { TestDef(it.id, path, it.qualName, it.start, it.end, Lang.PYTHON) }
        return ParsedModule(path, Lang.PYTHON, lines, fns, imports, moduleLines, moduleNames, isTest, tests, masked, declared = declaredNames(masked))
    }

    /** Every local name: assignments, loop and with/except targets, and function or lambda parameters. */
    private fun declaredNames(masked: List<String>): Set<String> {
        val out = HashSet<String>()
        for (line in masked) {
            if (line.isBlank()) continue
            ASSIGNED.findAll(line).forEach { m -> NAME.findAll(m.groupValues[1]).forEach { out += it.value } }
            FOR_VARS.findAll(line).forEach { m -> NAME.findAll(m.groupValues[1]).forEach { out += it.value } }
            AS_NAME.findAll(line).forEach { out += it.groupValues[1] }
        }
        PARAMS.findAll(masked.joinToString("\n")).forEach { m ->
            PARAM_NAME.findAll(m.groupValues[1].ifEmpty { m.groupValues[2] }).forEach { out += it.groupValues[1] }
        }
        return out
    }

    /** Index (0-based) of the last line of the block that starts at [start] with [indent]. */
    private fun blockEnd(masked: List<String>, start: Int, indent: Int): Int {
        var last = start
        var j = start + 1
        var parens = masked[start].count { it == '(' } - masked[start].count { it == ')' }
        while (j < masked.size) {
            val l = masked[j]
            if (l.isBlank()) { j++; continue }
            val ind = l.length - l.trimStart().length
            if (parens <= 0 && ind <= indent) break
            parens += l.count { it == '(' } - l.count { it == ')' }
            last = j; j++
        }
        return last
    }

    private fun parseImport(path: String, stmt: String, line: Int, exists: (String) -> Boolean): List<ImportBinding>? {
        FROM.find(stmt)?.let { m ->
            val dots = m.groupValues[1].length
            val module = m.groupValues[2]
            val names = m.groupValues[3].split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "*" }
            val baseFile = resolveModule(path, dots, module, exists)
            return names.map { n ->
                val parts = n.split(AS)
                val name = parts[0].trim()
                val local = parts.getOrElse(1) { name }.trim()
                // "from pkg import mod" binds a submodule when one exists.
                val sub = resolveModule(path, dots, if (module.isEmpty()) name else "$module.$name", exists)
                if (sub != null && sub != baseFile) ImportBinding(local, null, sub, "$module.$name", line)
                else ImportBinding(local, name, baseFile, module, line)
            }
        }
        IMPORT.find(stmt)?.let { m ->
            return m.groupValues[1].split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
                val pieces = part.split(AS)
                val mod = pieces[0].trim()
                val local = pieces.getOrElse(1) { mod.substringBefore('.') }.trim()
                ImportBinding(local, null, resolveModule(path, 0, mod, exists), mod, line)
            }
        }
        return null
    }

    /** Resolves a dotted module to a repository file, trying every ancestor directory as a source root for absolute imports. */
    fun resolveModule(fromPath: String, dots: Int, module: String, exists: (String) -> Boolean): String? {
        val rel = module.replace('.', '/')
        val dir = fromPath.substringBeforeLast('/', "")
        val roots: List<String> = if (dots > 0) {
            var d = dir
            repeat(dots - 1) { d = d.substringBeforeLast('/', "") }
            listOf(d)
        } else {
            val parts = dir.split('/').filter { it.isNotEmpty() }
            (parts.size downTo 0).map { parts.take(it).joinToString("/") }
        }
        for (root in roots) {
            val base = listOf(root, rel).filter { it.isNotEmpty() }.joinToString("/")
            if (base.isEmpty()) continue
            for (cand in listOf("$base.py", "$base/__init__.py")) if (exists(cand)) return cand
        }
        return null
    }
}
