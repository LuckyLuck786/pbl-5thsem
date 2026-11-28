package com.changescope.deps

import com.changescope.analysis.NameUse
import com.changescope.analysis.Tokens
import com.changescope.domain.CodeGraph
import com.changescope.domain.Lang
import com.changescope.analysis.MiniJson

/** A declared dependency. [version] is exact when known (pinned or from a lock file), else the base of a range. */
data class Dependency(val name: String, val version: String?, val ecosystem: String, val manifest: String, val exact: Boolean)

data class Vuln(val id: String, val summary: String, val severity: String?, val fixed: List<String>, val aliases: List<String>)

/** A vulnerable dependency and the code that imports it: files and the functions that use the imported name. */
data class VulnReach(val dep: Dependency, val vulns: List<Vuln>, val files: List<String>, val functions: List<String>)

/**
 * Reads dependency manifests (requirements*.txt, pyproject.toml, package.json with package-lock.json, go.mod, pom.xml)
 * and maps each package to the source that imports it. Vulnerability data comes from OSV.dev (see [OsvClient]).
 */
object Dependencies {
    private val REQ = Regex("""^([A-Za-z0-9][A-Za-z0-9._-]*)(?:\[[^\]]*])?\s*(==|>=|~=|<=|>|<|!=)?\s*([0-9][^\s;,#]*)?""")
    private val GO_REQ = Regex("""^\s*([\w.\-/]+\.[\w.\-/]+)\s+v([0-9][^\s]*)""")
    private val POM_DEP = Regex("""<dependency>\s*<groupId>([^<]+)</groupId>\s*<artifactId>([^<]+)</artifactId>\s*(?:<version>([^<$]+)</version>)?""")
    private val PY_ALIASES = mapOf(
        "pyjwt" to "jwt", "beautifulsoup4" to "bs4", "pillow" to "PIL", "python-dotenv" to "dotenv", "pyyaml" to "yaml",
        "scikit-learn" to "sklearn", "opencv-python" to "cv2", "python-multipart" to "multipart", "psycopg-binary" to "psycopg",
        "psycopg2-binary" to "psycopg2", "google-genai" to "google", "python-jose" to "jose", "attrs" to "attr", "protobuf" to "google"
    )

    fun parse(extras: Map<String, String>): List<Dependency> {
        val out = mutableListOf<Dependency>()
        for ((path, text) in extras) {
            val name = path.substringAfterLast('/')
            when {
                name.startsWith("requirements") && name.endsWith(".txt") -> text.lineSequence().map { it.substringBefore('#').trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("-") }.forEach { l ->
                        REQ.find(l)?.let { m -> out += Dependency(m.groupValues[1], m.groupValues[3].ifEmpty { null }, "PyPI", path, m.groupValues[2] == "==") }
                    }
                name == "pyproject.toml" -> pyproject(text).forEach { l ->
                    REQ.find(l)?.let { m -> out += Dependency(m.groupValues[1], m.groupValues[3].ifEmpty { null }, "PyPI", path, m.groupValues[2] == "==") }
                }
                name == "package.json" -> out += packageJson(path, text, extras[path.removeSuffix("package.json") + "package-lock.json"])
                name == "go.mod" -> text.lineSequence().forEach { l -> GO_REQ.find(l)?.let { out += Dependency(it.groupValues[1], it.groupValues[2], "Go", path, true) } }
                name == "pom.xml" -> POM_DEP.findAll(text).forEach { m ->
                    out += Dependency("${m.groupValues[1].trim()}:${m.groupValues[2].trim()}", m.groupValues[3].trim().ifEmpty { null }, "Maven", path, m.groupValues[3].isNotBlank())
                }
            }
        }
        return out.distinctBy { Triple(it.ecosystem, it.name.lowercase(), it.manifest) }
    }

    private fun pyproject(text: String): List<String> {
        val block = Regex("""dependencies\s*=\s*\[([^\]]*)]""").find(text)?.groupValues?.get(1) ?: return emptyList()
        return Regex("""["']([^"']+)["']""").findAll(block).map { it.groupValues[1] }.toList()
    }

    @Suppress("UNCHECKED_CAST")
    private fun packageJson(path: String, text: String, lock: String?): List<Dependency> {
        val o = runCatching { MiniJson.parse(text) as? Map<String, Any?> }.getOrNull() ?: return emptyList()
        val locked = lock?.let { l -> runCatching { (MiniJson.parse(l) as? Map<String, Any?>)?.get("packages") as? Map<String, Any?> }.getOrNull() }
        val out = mutableListOf<Dependency>()
        for (section in listOf("dependencies", "devDependencies")) {
            val deps = o[section] as? Map<String, Any?> ?: continue
            for ((name, range) in deps) {
                val exact = ((locked?.get("node_modules/$name") as? Map<String, Any?>)?.get("version") as? String)?.takeIf { it.isNotEmpty() }
                val base = Regex("""\d+(?:\.\d+){0,2}(?:-[\w.]+)?""").find(range as? String ?: "")?.value
                out += Dependency(name, exact ?: base, "npm", path, exact != null)
            }
        }
        return out
    }

    /** The import name a Python distribution is used under. */
    fun pyImportName(dist: String): String = PY_ALIASES[dist.lowercase()] ?: dist.lowercase().replace('-', '_').replace('.', '_')

    /** Files that import [d], and functions in them that use the imported name. */
    fun reach(d: Dependency, g: CodeGraph): Pair<List<String>, List<String>> {
        val root = d.manifest.substringBeforeLast('/', "")
        val files = mutableListOf<String>()
        val fns = mutableListOf<String>()
        for (m in g.modules.values) {
            if (root.isNotEmpty() && !m.path.startsWith("$root/")) continue
            val bindings = m.imports.filter { b -> b.targetFile == null && matches(d, b.spec, m.lang) }
            if (bindings.isEmpty()) continue
            files += m.path
            val locals = bindings.map { it.local }.toSet()
            for (f in m.functions) {
                val uses = (f.start..f.end).any { l -> m.masked.getOrNull(l - 1)?.let { line -> Tokens.scan(line, false).any { u -> u.expr.split('.')[0] in locals && u.kind != NameUse.Kind.JSX } } == true }
                if (uses) fns += f.id
            }
        }
        return files to fns
    }

    private fun matches(d: Dependency, spec: String, lang: Lang): Boolean = when (d.ecosystem) {
        "PyPI" -> lang == Lang.PYTHON && spec.trimStart('.').split('.').first() == pyImportName(d.name) && !spec.startsWith(".")
        "npm" -> lang == Lang.TYPESCRIPT && (spec == d.name || spec.startsWith(d.name + "/"))
        "Go" -> lang == Lang.GO && (spec == d.name || spec.startsWith(d.name + "/"))
        "Maven" -> (lang == Lang.JAVA || lang == Lang.KOTLIN) && spec.startsWith(d.name.substringBefore(':') + ".")
        else -> false
    }
}
