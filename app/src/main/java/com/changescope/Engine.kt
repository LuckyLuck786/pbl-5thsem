package com.changescope

data class Fn(val file: String, val name: String, val body: String) { val id get() = "$file::$name" }
data class Change(val id: String, val kind: String)
data class Edge(val src: String, val dst: String, val resolved: Boolean)
data class Ranked(val test: String, val score: Double, val evidence: String)
data class Analysis(
    val id: Int, val base: String, val target: String, val method: String,
    val changes: List<Change>, val moduleLevel: List<String>, val edges: List<Edge>,
    val dist: Map<String, Int>, val unresolved: List<String>, val ranking: List<Ranked>
)

/** Fixture "repository" standing in for a local Git repo (FR-01/FR-02). */
object Repo {
    const val name = "demo-shop"
    val commits = listOf("a1b2c3", "d4e5f6")
    const val coverageBase = "a1b2c3"
    val files = mapOf(
        "a1b2c3" to mapOf(
            "pricing.py" to """
TAX = 0.18
def tax(x):
    return x * TAX
def total(items):
    return sum(items) + tax(sum(items))
def legacy_discount(x):
    return x * 0.9
""".trimIndent(),
            "orders.py" to """
def checkout(cart):
    return total(cart)
def receipt(cart):
    return fmt(checkout(cart))
def fmt(v):
    return str(v)
""".trimIndent()
        ),
        "d4e5f6" to mapOf(
            "pricing.py" to """
TAX = 0.20
def tax(x):
    return round(x * TAX, 2)
def total(items):
    return sum(items) + tax(sum(items))
def apply_coupon(x):
    return x - 5
""".trimIndent(),
            "orders.py" to """
def checkout(cart):
    return total(cart)
def receipt(cart):
    return print_pdf(fmt(checkout(cart)))
def fmt(v):
    return str(v)
""".trimIndent()
        )
    )
    /** Baseline per-test coverage (FR-05). Empty list = missing coverage. */
    val coverage = mapOf(
        "test_tax" to listOf("pricing.py::tax"),
        "test_total" to listOf("pricing.py::total", "pricing.py::tax"),
        "test_checkout" to listOf("orders.py::checkout", "pricing.py::total", "pricing.py::tax"),
        "test_receipt" to listOf("orders.py::receipt", "orders.py::checkout", "orders.py::fmt"),
        "test_fmt" to listOf("orders.py::fmt"),
        "test_discount" to listOf("pricing.py::legacy_discount"),
        "test_untracked" to emptyList()
    )
}

object Engine {
    const val METHOD = "coverage+graph-heuristic v1"
    private val IGNORE = setOf("sum", "str", "round", "print", "len", "range", "int", "float", "min", "max")

    // Regex-based stand-in for Python AST parsing (FR-03).
    private fun parse(file: String, src: String): Pair<List<Fn>, Set<String>> {
        val lines = src.lines(); val fns = mutableListOf<Fn>(); val mod = mutableSetOf<String>()
        var i = 0
        while (i < lines.size) {
            val m = Regex("^def (\\w+)\\(").find(lines[i])
            if (m != null) {
                var j = i + 1
                while (j < lines.size && (lines[j].startsWith(" ") || lines[j].isBlank())) j++
                fns += Fn(file, m.groupValues[1], lines.subList(i, j).joinToString("\n")); i = j
            } else { if (lines[i].isNotBlank()) mod += lines[i]; i++ }
        }
        return fns to mod
    }

    fun analyze(id: Int, base: String, target: String): Analysis {
        val b = Repo.files.getValue(base).mapValues { parse(it.key, it.value) }
        val t = Repo.files.getValue(target).mapValues { parse(it.key, it.value) }
        val bf = b.values.flatMap { it.first }.associateBy { it.id }
        val tf = t.values.flatMap { it.first }.associateBy { it.id }

        val changes = (bf.keys + tf.keys).sorted().mapNotNull { k ->
            when {
                k !in tf -> Change(k, "DELETED")
                k !in bf -> Change(k, "ADDED")
                bf[k]!!.body != tf[k]!!.body -> Change(k, "MODIFIED")
                else -> null
            }
        }
        val moduleLevel = (b.keys + t.keys).sorted().filter {
            (b[it]?.second ?: emptySet()) != (t[it]?.second ?: emptySet())
        }.map { "$it: module-level change" }

        // Typed edges, direction caller -> callee (FR-04). Unresolved calls are marked.
        val known = (bf + tf).values
        val edges = linkedSetOf<Edge>()
        for (fnSet in listOf(bf, tf)) for (fn in fnSet.values) {
            Regex("(\\w+)\\(").findAll(fn.body.lines().drop(1).joinToString("\n"))
                .map { it.groupValues[1] }.filter { it !in IGNORE }.forEach { c ->
                    val callee = known.firstOrNull { it.name == c }
                    edges += if (callee != null) Edge(fn.id, callee.id, true) else Edge(fn.id, c, false)
                }
        }

        // Reverse traversal from changed nodes to callers.
        val dist = mutableMapOf<String, Int>()
        val q = ArrayDeque<String>()
        changes.forEach { dist[it.id] = 0; q.add(it.id) }
        while (q.isNotEmpty()) {
            val cur = q.removeFirst()
            edges.filter { it.resolved && it.dst == cur && it.src !in dist }
                .forEach { dist[it.src] = dist.getValue(cur) + 1; q.add(it.src) }
        }

        // Deterministic ranking heuristic (FR-06/FR-07).
        val changedIds = changes.map { it.id }.toSet()
        val ranking = Repo.coverage.map { (test, cov) ->
            if (cov.isEmpty()) Ranked(test, 0.5, "No baseline coverage (missing data, not proof of no impact)")
            else {
                val overlap = cov.filter { it in changedIds }
                val d = cov.mapNotNull { dist[it] }.minOrNull()
                val s = overlap.size * 10.0 + (d?.let { 5.0 / (1 + it) } ?: 0.0)
                Ranked(test, s, "overlap=${overlap.map { it.substringAfter("::") }}, min graph distance=${d ?: "none"}, coverage@${Repo.coverageBase}")
            }
        }.sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.test })

        return Analysis(id, base, target, METHOD, changes, moduleLevel, edges.toList(), dist,
            edges.filter { !it.resolved }.map { "${it.src} -> ${it.dst}()" }, ranking)
    }

    /** Markdown report export (FR-10). */
    fun report(a: Analysis) = buildString {
        appendLine("# ChangeScope Report #${a.id}")
        appendLine("Project: ${Repo.name}\nBase: ${a.base}  Target: ${a.target}\nMethod: ${a.method} (advisory; affected != broken)\n")
        appendLine("## Changes")
        a.changes.forEach { appendLine("- ${it.kind}: ${it.id}") }
        a.moduleLevel.forEach { appendLine("- $it") }
        appendLine("\n## Potentially affected (distance)")
        a.dist.entries.sortedBy { it.value }.forEach { appendLine("- ${it.key} (d=${it.value})") }
        appendLine("\n## Ranked tests (score type: heuristic, not a probability)")
        a.ranking.forEachIndexed { i, r -> appendLine("${i + 1}. ${r.test} [${"%.2f".format(r.score)}] ${r.evidence}") }
        appendLine("\n## Limitations")
        appendLine("- Partial call resolution; unresolved calls: ${a.unresolved.ifEmpty { listOf("none") }}")
        appendLine("- Missing/stale coverage is never proof of no impact.")
    }
}
