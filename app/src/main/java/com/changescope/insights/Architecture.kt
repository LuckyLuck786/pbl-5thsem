package com.changescope.insights

import com.changescope.domain.CodeGraph
import com.changescope.domain.EdgeType

/** "Files under [from] must not import files under [to]" (path prefixes; an empty prefix means the repository root). */
data class ArchRule(val id: Long, val from: String, val to: String, val builtIn: Boolean = false) {
    val text get() = if (builtIn) "Application code must not import test code" else "${from.ifEmpty { "(root)" }} must not import ${to.ifEmpty { "(root)" }}"
}

data class Violation(val rule: ArchRule, val src: String, val dst: String, val line: Int)

data class ArchReport(val cycles: List<List<String>>, val violations: List<Violation>) {
    val cycleFiles get() = cycles.flatten().toSet()
}

/** Import cycles (strongly connected components of the file import graph) and import rules. */
object Architecture {
    /** Built-in rule: application code must not import test code (test files are known from the parsers). */
    val TESTS_RULE = ArchRule(-1, "", "", builtIn = true)

    fun builtInRules(@Suppress("UNUSED_PARAMETER") g: CodeGraph): List<ArchRule> = listOf(TESTS_RULE)

    fun check(g: CodeGraph, rules: List<ArchRule>): ArchReport {
        val imports = g.modules.values.flatMap { m -> m.imports.filter { it.spec != com.changescope.analysis.JvmGoParser.SAME_PACKAGE }.mapNotNull { b -> b.targetFile?.takeIf { it != m.path }?.let { Triple(m.path, it, b.line) } } }.distinct()
        val violations = mutableListOf<Violation>()
        for (r in rules) for ((s, d, line) in imports) {
            val violated = if (r.builtIn) g.modules[s]?.isTest != true && g.modules[d]?.isTest == true else under(s, r.from) && under(d, r.to)
            if (violated) violations += Violation(r, s, d, line)
        }
        return ArchReport(cycles(g), violations.distinctBy { Triple(it.rule.id, it.src, it.dst) })
    }

    /** Tarjan's algorithm over IMPORT edges between files; returns components with more than one file. */
    fun cycles(g: CodeGraph): List<List<String>> {
        val adj = g.edges.filter { it.type == EdgeType.IMPORT }.groupBy({ it.src.substringBefore("::") }, { it.dst.substringBefore("::") })
        val index = HashMap<String, Int>(); val low = HashMap<String, Int>()
        val stack = ArrayDeque<String>(); val onStack = HashSet<String>()
        val out = mutableListOf<List<String>>()
        var counter = 0
        // Iterative to stay safe on deep import chains.
        for (root in g.modules.keys.sorted()) {
            if (root in index) continue
            val work = ArrayDeque<Pair<String, Int>>()
            work += root to 0
            while (work.isNotEmpty()) {
                val (v, i) = work.removeLast()
                if (i == 0) { index[v] = counter; low[v] = counter; counter++; stack += v; onStack += v }
                val next = adj[v].orEmpty()
                if (i < next.size) {
                    work += v to i + 1
                    val w = next[i]
                    if (w !in index) work += w to 0
                    else if (w in onStack) low[v] = minOf(low.getValue(v), index.getValue(w))
                    continue
                }
                if (low[v] == index[v]) {
                    val comp = mutableListOf<String>()
                    while (true) { val w = stack.removeLast(); onStack -= w; comp += w; if (w == v) break }
                    if (comp.size > 1) out += comp.sorted()
                }
                work.lastOrNull()?.let { (p, _) -> low[p] = minOf(low.getValue(p), low.getValue(v)) }
            }
        }
        return out.sortedByDescending { it.size }
    }

    private fun under(path: String, prefix: String) = prefix.isEmpty() || path == prefix || path.startsWith(prefix.trimEnd('/') + "/")

}
