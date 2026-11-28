package com.changescope.analysis

import com.changescope.domain.FnDef
import com.changescope.domain.ImportBinding
import com.changescope.domain.Lang
import com.changescope.domain.ParsedModule
import com.changescope.domain.TestDef

/**
 * Brace-language parser for Java, Kotlin and Go. Finds classes (as scopes), methods, constructors, top-level and
 * extension functions, Go functions and methods, imports and tests (@Test methods; Go TestXxx in *_test.go).
 * Imports resolve through a package index built from all files ([PackageIndex]), because these languages import
 * by package name rather than by file path.
 */
object JvmGoParser {
    /** Spec of the implicit bindings between files of one package; not real imports, so they draw no IMPORT edge. */
    const val SAME_PACKAGE = "(same package)"
    private val JAVA_TYPE = Regex("""\b(?:class|interface|enum|record)\s+(\w+)""")
    private val KT_TYPE = Regex("""\b(?:class|interface|object)\s+(\w+)""")
    private val KT_COMPANION = Regex("""\bcompanion\s+object\b""")
    private val JAVA_METHOD = Regex("""^\s*(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|protected|private|static|final|abstract|synchronized|native|default|strictfp)\s+)*(?:<[^>]{1,80}>\s+)?(?:[\w$.<>\[\],?]+(?:\s+|\s*\[\]\s*))?(\w+)\s*\(""")
    private val KT_FUN = Regex("""\bfun\s+(?:<[^>]{1,80}>\s*)?(?:([\w.<>?,\s]+)\.)?(\w+)\s*\(""")
    private val GO_FUNC = Regex("""^func\s+(?:\(\s*\w*\s*\*?\s*(\w+)(?:\[[^\]]*])?\s*\)\s*)?(\w+)\s*(?:\[[^\]]*])?\s*\(""")
    private val PACKAGE = Regex("""^\s*package\s+([\w.]+)""")
    private val IMPORT = Regex("""^\s*import\s+(static\s+)?([\w.]+)(\.\*)?(?:\s+as\s+(\w+))?\s*;?\s*$""")
    private val GO_IMPORT_LINE = Regex("""^\s*import\s+(?:(\w+|\.)\s+)?"([^"]+)"""")
    private val GO_IMPORT_ITEM = Regex("""^\s*(?:(\w+|\.|_)\s+)?"([^"]+)"""")
    private val NOT_METHODS = setOf("if", "for", "while", "switch", "catch", "return", "new", "synchronized", "else", "throw", "super", "this", "when", "try", "do")
    private const val SCOPE_LOOKAHEAD = 3
    private val TEST_ANNOTATION = Regex("""@(?:Test|ParameterizedTest|RepeatedTest|TestFactory)\b""")

    fun langOf(path: String): Lang? = when {
        path.endsWith(".java") -> Lang.JAVA
        path.endsWith(".kt") -> Lang.KOTLIN
        path.endsWith(".go") -> Lang.GO
        else -> null
    }

    fun isSupported(path: String) = langOf(path) != null

    fun isTestPath(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name.endsWith("_test.go") || name.endsWith("Test.java") || name.endsWith("Tests.java") || name.endsWith("Test.kt") || name.endsWith("Tests.kt") ||
            path.contains("/src/test/") || path.startsWith("src/test/") || path.contains("/androidTest/")
    }

    /** Package name declared by a Java/Kotlin file (Go packages are directories). */
    fun packageOf(source: String): String? = source.lineSequence().take(60).firstNotNullOfOrNull { PACKAGE.find(it)?.groupValues?.get(1) }

    fun parse(path: String, source: String, index: PackageIndex): ParsedModule {
        val lang = langOf(path)!!
        val lines = source.fastLines()
        val maskedText = SourceMask.clike(source, lang)
        val masked = maskedText.fastLines()
        val lineStart = IntArray(masked.size + 1)
        run { var off = 0; for ((i, l) in masked.withIndex()) { lineStart[i] = off; off += l.length + 1 }; lineStart[masked.size] = off }
        fun lineOf(offset: Int): Int { var lo = 0; var hi = masked.size - 1; while (lo < hi) { val mid = (lo + hi + 1) / 2; if (lineStart[mid] <= offset) lo = mid else hi = mid - 1 }; return lo + 1 }

        val fns = mutableListOf<FnDef>()
        val tests = mutableListOf<TestDef>()
        val inFunction = BooleanArray(lines.size + 2)
        // Class scopes: (start line, end line, name).
        val scopes = mutableListOf<Triple<Int, Int, String>>()
        val typeRegex = if (lang == Lang.KOTLIN) KT_TYPE else JAVA_TYPE
        if (lang != Lang.GO) for ((i, l) in masked.withIndex()) {
            val m = typeRegex.find(l) ?: continue
            val name = if (lang == Lang.KOTLIN && KT_COMPANION.containsMatchIn(l)) "Companion" else m.groupValues[1]
            val open = maskedText.indexOf('{', lineStart[i] + m.range.last)
            // A declaration without a body (Kotlin `class A(val x: Int)`) has no scope.
            if (open < 0 || lineOf(open) > i + 1 + SCOPE_LOOKAHEAD || maskedText.substring(lineStart[i] + m.range.last, open).contains(';')) continue
            if (open < 0) continue
            val close = TsParser.matchBrace(maskedText, open)
            if (close < 0) continue
            scopes += Triple(i + 1, lineOf(close), name)
        }
        fun classPrefix(line: Int): String = scopes.filter { line > it.first && line <= it.second }.sortedBy { it.first }.joinToString(".") { it.third }

        for ((i, l) in masked.withIndex()) {
            val (name, recv) = when (lang) {
                Lang.GO -> GO_FUNC.find(l)?.let { it.groupValues[2] to it.groupValues[1].ifEmpty { null } } ?: continue
                Lang.KOTLIN -> KT_FUN.find(l)?.let { it.groupValues[2] to it.groupValues[1].trim().substringAfterLast('.').substringBefore('<').ifEmpty { null } } ?: continue
                else -> {
                    val m = JAVA_METHOD.find(l) ?: continue
                    val n = m.groupValues[1]
                    if (n in NOT_METHODS || l.trimStart().startsWith("return") || l.contains("=") && l.indexOf('=') < l.indexOf('(')) continue
                    n to null
                }
            }
            val paren = maskedText.indexOf('(', lineStart[i] + l.indexOf(name).coerceAtLeast(0))
            if (paren < 0) continue
            val closeParen = matchParen(maskedText, paren)
            if (closeParen < 0) continue
            // The body starts at the first '{' after the parameter list, unless a ';' (abstract/interface) or '=' (Kotlin expression body) comes first.
            var k = closeParen + 1
            while (k < maskedText.length && maskedText[k] != '{' && maskedText[k] != ';' && maskedText[k] != '=' && !(lang == Lang.JAVA && maskedText[k] == '}')) k++
            val end: Int
            if (k < maskedText.length && maskedText[k] == '{') {
                if (lang == Lang.JAVA && !isJavaSignatureGap(maskedText.substring(closeParen + 1, k))) continue
                val close = TsParser.matchBrace(maskedText, k)
                if (close < 0) continue
                end = lineOf(close)
            } else if (lang == Lang.KOTLIN && k < maskedText.length && maskedText[k] == '=') {
                end = expressionEnd(masked, i)
            } else continue
            val qual = when (lang) {
                Lang.GO -> if (recv != null) "$recv.$name" else name
                else -> { val p = classPrefix(i + 1); val r = recv ?: ""; listOf(p, r).filter { it.isNotEmpty() }.joinToString(".").let { if (it.isEmpty()) name else "$it.$name" } }
            }
            val id = "$path::$qual"
            if (fns.any { it.id == id }) continue
            fns += FnDef(id, path, qual, i + 1, end, lang)
            for (x in (i + 1)..end) if (x < inFunction.size) inFunction[x] = true
            val annotated = (maxOf(0, i - 3)..i).any { TEST_ANNOTATION.containsMatchIn(lines[it]) }
            val isTest = when (lang) {
                Lang.GO -> path.endsWith("_test.go") && recv == null && (name.startsWith("Test") || name.startsWith("Benchmark") || name.startsWith("Example"))
                else -> annotated
            }
            if (isTest) tests += TestDef(id, path, qual, i + 1, end, lang)
        }

        val imports = imports(path, masked, lines, lang, index)
        val moduleLines = (1..lines.size).filter { !inFunction[it] && masked[it - 1].isNotBlank() }.toSet()
        val moduleNames = mutableMapOf<Int, List<String>>()
        for (s in scopes) moduleNames[s.first] = listOf(s.third)
        for (f in fns) if (!f.qualName.contains('.')) moduleNames[f.start] = listOf(f.qualName)
        return ParsedModule(path, lang, lines, fns.sortedBy { it.start }, imports, moduleLines, moduleNames, isTestPath(path) || tests.isNotEmpty(), tests, masked)
    }

    private fun imports(path: String, masked: List<String>, lines: List<String>, lang: Lang, index: PackageIndex): List<ImportBinding> {
        val out = mutableListOf<ImportBinding>()
        if (lang == Lang.GO) {
            var inBlock = false
            for ((i, raw) in lines.withIndex()) {
                val t = raw.trim()
                if (t.startsWith("import (")) { inBlock = true; continue }
                if (inBlock && t.startsWith(")")) { inBlock = false; continue }
                val m = (if (inBlock) GO_IMPORT_ITEM.find(raw) else GO_IMPORT_LINE.find(raw)) ?: continue
                val spec = m.groupValues[2]
                val alias = m.groupValues[1].ifEmpty { spec.substringAfterLast('/') }
                if (alias == "_" ) continue
                out += ImportBinding(alias, null, index.goPackageFile(spec), spec, i + 1)
            }
            // Files in the same directory share one package: their top-level names are visible without import.
            out += index.samePackage(path).map { (name, file) -> ImportBinding(name, name, file, SAME_PACKAGE, 0) }
            return out
        }
        for ((i, l) in masked.withIndex()) {
            val m = IMPORT.find(l) ?: continue
            val fq = m.groupValues[2]
            val static = m.groupValues[1].isNotEmpty()
            if (m.groupValues[3].isNotEmpty()) {
                index.namesIn(fq).forEach { (name, file) -> out += ImportBinding(name, name, file, "$fq.*", i + 1) }
                continue
            }
            val simple = fq.substringAfterLast('.')
            val local = m.groupValues[4].ifEmpty { simple }
            if (static) {
                val owner = fq.substringBeforeLast('.')
                val file = index.fileOf(owner)
                out += ImportBinding(local, "${owner.substringAfterLast('.')}.$simple", file, fq, i + 1)
            } else {
                val file = index.fileOf(fq)
                out += ImportBinding(local, simple, file, fq, i + 1)
            }
        }
        out += index.samePackage(path).filter { (n, _) -> out.none { it.local == n } }.map { (name, file) -> ImportBinding(name, name, file, SAME_PACKAGE, 0) }
        return out
    }

    private fun isJavaSignatureGap(gap: String): Boolean {
        val t = gap.trim()
        return t.isEmpty() || t.startsWith("throws")
    }

    private fun matchParen(text: String, open: Int): Int {
        var depth = 0
        for (k in open until minOf(text.length, open + 4000)) when (text[k]) {
            '(' -> depth++
            ')' -> { depth--; if (depth == 0) return k }
        }
        return -1
    }

    private fun expressionEnd(masked: List<String>, i: Int): Int {
        val indent = masked[i].length - masked[i].trimStart().length
        var j = i + 1
        while (j < masked.size) {
            val l = masked[j]
            if (l.isBlank()) break
            if (l.length - l.trimStart().length <= indent) break
            j++
        }
        return j
    }
}

/**
 * Package-level lookups for Java, Kotlin and Go: which file declares a fully qualified name, which names a package
 * exports, and (for Go) which directory a module import path points to.
 */
class PackageIndex(files: Map<String, String>, extras: Map<String, String>) {
    private val fqnToFile = HashMap<String, String>()
    private val packageNames = HashMap<String, MutableList<Pair<String, String>>>()
    private val fileToPackage = HashMap<String, String>()
    private val goModules = extras.filterKeys { it.endsWith("go.mod") }.mapNotNull { (p, t) ->
        Regex("""^module\s+(\S+)""", RegexOption.MULTILINE).find(t)?.groupValues?.get(1)?.let { it to p.substringBeforeLast('/', "") }
    }
    private val goDirs = files.keys.filter { it.endsWith(".go") && !it.endsWith("_test.go") }.groupBy { it.substringBeforeLast('/', "") }
    private val goTopNames = HashMap<String, MutableList<Pair<String, String>>>()

    init {
        val typeOrFn = Regex("""^(?:public\s+|internal\s+|private\s+|data\s+|sealed\s+|abstract\s+|open\s+|final\s+|enum\s+|annotation\s+)*(?:class|interface|object|enum|record|fun)\s+(?:<[^>]+>\s*)?(\w+)""")
        val goTop = Regex("""^(?:func\s+(\w+)\s*[\[(]|type\s+(\w+)\s|var\s+(\w+)|const\s+(\w+))""")
        for ((path, src) in files) {
            when {
                path.endsWith(".java") || path.endsWith(".kt") -> {
                    val pkg = JvmGoParser.packageOf(src) ?: ""
                    fileToPackage[path] = pkg
                    val names = mutableSetOf(path.substringAfterLast('/').substringBeforeLast('.'))
                    for (l in src.lineSequence()) typeOrFn.find(l.trimStart().takeIf { !l.startsWith(" ") && !l.startsWith("\t") } ?: continue)?.let { names += it.groupValues[1] }
                    for (n in names) {
                        fqnToFile.putIfAbsent(if (pkg.isEmpty()) n else "$pkg.$n", path)
                        packageNames.getOrPut(pkg) { mutableListOf() } += n to path
                    }
                }
                path.endsWith(".go") && !path.endsWith("_test.go") -> {
                    val dir = path.substringBeforeLast('/', "")
                    for (l in src.lineSequence()) goTop.find(l)?.let { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let { goTopNames.getOrPut(dir) { mutableListOf() } += it to path } }
                }
            }
        }
    }

    fun fileOf(fqn: String): String? = fqnToFile[fqn] ?: fqnToFile[fqn.substringBeforeLast('.')]

    fun namesIn(pkg: String): List<Pair<String, String>> = packageNames[pkg].orEmpty().distinctBy { it.first }

    fun samePackage(path: String): List<Pair<String, String>> {
        if (path.endsWith(".go")) {
            val dir = path.substringBeforeLast('/', "")
            return goTopNames[dir].orEmpty().filter { it.second != path }.distinctBy { it.first }
        }
        val pkg = fileToPackage[path] ?: return emptyList()
        return packageNames[pkg].orEmpty().filter { it.second != path }.distinctBy { it.first }
    }

    /** A representative file of the Go package at [importPath] when it is inside this repository. */
    fun goPackageFile(importPath: String): String? {
        for ((module, root) in goModules) {
            if (importPath != module && !importPath.startsWith("$module/")) continue
            val rel = importPath.removePrefix(module).trimStart('/')
            val dir = listOf(root, rel).filter { it.isNotEmpty() }.joinToString("/")
            return goDirs[dir]?.minOrNull()
        }
        return null
    }

    /** Every non-test file in the same Go directory as [file]. */
    fun goPackageFiles(file: String): List<String> = goDirs[file.substringBeforeLast('/', "")].orEmpty()
}
