package com.changescope.insights

import com.changescope.analysis.Graphify
import com.changescope.domain.CodeGraph
import com.changescope.domain.IMPACT_EDGES
import com.changescope.domain.NodeKind
import kotlin.math.ln

/** Files changed by one commit, oldest commit first in a history. */
data class CommitFiles(val sha: String, val message: String, val files: List<String>)

/** Two files that change together: [support] commits touched both; [confidence] is support over the changes of [a]. */
data class Coupling(val a: String, val b: String, val support: Int, val confidence: Double, val staticLink: Boolean)

/** A file's change frequency and how much of the graph depends on it. */
data class Hotspot(val file: String, val changes: Int, val fanIn: Int, val score: Double)

/**
 * Evolutionary coupling (Zimmermann et al., 2004) and hotspots mined from commit history. Bulk commits that touch many
 * files at once (formatting, renames, merges) are skipped because they couple everything with everything.
 */
object History {
    const val MAX_FILES_PER_COMMIT = 20
    const val MIN_SUPPORT = 2
    const val MIN_CONFIDENCE = 0.5

    /** Number of commits that touched each source file in the graph. */
    fun churn(history: List<CommitFiles>, g: CodeGraph): Map<String, Int> =
        history.flatMap { c -> c.files.filter { it in g.modules }.distinct() }.groupingBy { it }.eachCount()

    fun coupling(history: List<CommitFiles>, g: CodeGraph): List<Coupling> {
        val changes = churn(history, g)
        val pairs = HashMap<Pair<String, String>, Int>()
        for (c in history) {
            val fs = c.files.filter { it in g.modules }.distinct().sorted()
            if (fs.size < 2 || fs.size > MAX_FILES_PER_COMMIT) continue
            for (i in fs.indices) for (j in i + 1 until fs.size) pairs.merge(fs[i] to fs[j], 1, Int::plus)
        }
        val linked = staticFileLinks(g)
        return pairs.filter { it.value >= MIN_SUPPORT }.flatMap { (p, n) ->
            listOf(p.first to p.second, p.second to p.first).map { (a, b) -> Coupling(a, b, n, n.toDouble() / changes.getValue(a), (a to b) in linked || (b to a) in linked) }
        }.filter { it.confidence >= MIN_CONFIDENCE }
            // Keep one direction per pair: the stronger one.
            .groupBy { setOf(it.a, it.b) }.values.map { both -> both.maxWith(compareBy({ it.confidence }, { it.a })) }
            .sortedWith(compareByDescending<Coupling> { it.support }.thenByDescending { it.confidence }.thenBy { it.a })
    }

    /** Hotspot score: change frequency times log of how many nodes depend on the file (CodeScene-style churn x importance). */
    fun hotspots(history: List<CommitFiles>, g: CodeGraph): List<Hotspot> {
        val churn = churn(history, g)
        val fanIn = fileFanIn(g)
        return churn.map { (f, n) -> Hotspot(f, n, fanIn[f] ?: 0, n * (1 + ln(1.0 + (fanIn[f] ?: 0)))) }
            .sortedWith(compareByDescending<Hotspot> { it.score }.thenBy { it.file })
    }

    /** Heat in 0..1 per node (files and their functions), from the hotspot score; for the home overlay. */
    fun heat(hotspots: List<Hotspot>, g: CodeGraph): Map<String, Float> {
        val max = hotspots.maxOfOrNull { it.score } ?: return emptyMap()
        if (max <= 0) return emptyMap()
        val byFile = hotspots.associate { it.file to (it.score / max).toFloat() }
        return g.nodes.values.mapNotNull { n -> n.file?.let { f -> byFile[f]?.let { n.id to it } } }.toMap()
    }

    /** Number of distinct nodes in other files that call or reference something in each file. */
    fun fileFanIn(g: CodeGraph): Map<String, Int> {
        val out = HashMap<String, MutableSet<String>>()
        for (e in g.edges) {
            if (e.type !in IMPACT_EDGES) continue
            val df = g.nodes[e.dst]?.file ?: continue
            val sf = g.nodes[e.src]?.file
            if (sf == df || g.nodes[e.src]?.kind == NodeKind.TEST) continue
            out.getOrPut(df) { HashSet() } += e.src
        }
        return out.mapValues { it.value.size }
    }

    /** Ordered file pairs with any static edge between their nodes (imports included). */
    private fun staticFileLinks(g: CodeGraph): Set<Pair<String, String>> {
        val out = HashSet<Pair<String, String>>()
        for (e in g.edges) {
            val a = g.nodes[e.src]?.file ?: continue
            val b = g.nodes[e.dst]?.file ?: continue
            if (a != b) out += a to b
        }
        return out
    }

    /** Module node ids for a coupling, for drawing it on the web. */
    fun edge(c: Coupling) = Graphify.moduleId(c.a) to Graphify.moduleId(c.b)
}
