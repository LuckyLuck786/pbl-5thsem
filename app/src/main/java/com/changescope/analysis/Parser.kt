package com.changescope.analysis

import com.changescope.domain.FnDef

/** A Python import: `local` is the name bound in the importing file, `module` the dotted module it came from. */
data class PyImport(val local: String, val module: String, val name: String?, val line: Int)

data class ParsedFile(
    val path: String,
    val functions: List<FnDef>,
    val classes: Set<String>,
    val imports: List<PyImport>,
    /** Line numbers (1-based) that sit outside every function body. */
    val moduleLines: Set<Int>,
    /** Names bound at module level, by line: assignments and imports. */
    val moduleNames: Map<Int, List<String>>
)

/**
 * Line-based parser for the supported Python subset: top-level functions, classes with methods,
 * `import x` and `from x import a, b as c`. This stands in for the AST parser in the PRD (FR-03);
 * nested functions, decorators and dynamic dispatch are not resolved.
 */
object Parser {
    private val DEF = Regex("""^def\s+(\w+)\s*\(""")
    private val CLASS = Regex("""^class\s+(\w+)""")
    private val FROM_IMPORT = Regex("""^from\s+([\w.]+)\s+import\s+(.+)$""")
    private val IMPORT = Regex("""^import\s+([\w.]+)(?:\s+as\s+(\w+))?\s*$""")
    private val ASSIGN = Regex("""^(\w+)\s*=""")

    fun parse(path: String, source: String): ParsedFile {
        val lines = source.lines()
        val fns = mutableListOf<FnDef>()
        val classes = mutableSetOf<String>()
        val imports = mutableListOf<PyImport>()
        val moduleLines = mutableSetOf<Int>()
        val moduleNames = mutableMapOf<Int, List<String>>()
        var currentClass: String? = null
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val stripped = line.trimStart()
            val indent = line.length - stripped.length
            val lineNo = i + 1
            if (stripped.isEmpty() || stripped.startsWith("#")) { i++; continue }

            val def = DEF.find(stripped)
            if (def != null && (indent == 0 || currentClass != null)) {
                var j = i + 1
                var last = i
                while (j < lines.size) {
                    val l = lines[j]
                    if (l.isBlank()) { j++; continue }
                    if (l.length - l.trimStart().length <= indent) break
                    last = j; j++
                }
                val name = def.groupValues[1]
                val qual = if (indent > 0 && currentClass != null) "$currentClass.$name" else name
                if (indent == 0) currentClass = null
                fns += FnDef("$path::$qual", path, qual, lineNo, last + 1, lines.subList(i, last + 1))
                i = last + 1
                continue
            }

            if (indent == 0) {
                currentClass = null
                val cls = CLASS.find(stripped)
                if (cls != null) {
                    currentClass = cls.groupValues[1]
                    classes += currentClass
                    moduleLines += lineNo
                    moduleNames[lineNo] = listOf(currentClass)
                    i++; continue
                }
                moduleLines += lineNo
                FROM_IMPORT.find(stripped)?.let { m ->
                    val names = m.groupValues[2].removeSurrounding("(", ")").split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    val bound = names.map { n ->
                        val parts = n.split(Regex("""\s+as\s+"""))
                        val local = parts.getOrElse(1) { parts[0] }.trim()
                        imports += PyImport(local, m.groupValues[1], parts[0].trim(), lineNo)
                        local
                    }
                    moduleNames[lineNo] = bound
                }
                IMPORT.find(stripped)?.let { m ->
                    val local = m.groupValues[2].ifEmpty { m.groupValues[1].substringBefore('.') }
                    imports += PyImport(local, m.groupValues[1], null, lineNo)
                    moduleNames[lineNo] = listOf(local)
                }
                ASSIGN.find(stripped)?.let { moduleNames[lineNo] = listOf(it.groupValues[1]) }
            } else {
                // Class attributes and other indented statements outside a function count as module-level.
                moduleLines += lineNo
            }
            i++
        }
        return ParsedFile(path, fns, classes, imports, moduleLines, moduleNames)
    }

    /** "shop.pricing" -> "shop/pricing.py" */
    fun moduleToPath(module: String) = module.replace('.', '/') + ".py"
}
