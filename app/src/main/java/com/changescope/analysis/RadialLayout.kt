package com.changescope.analysis

import com.changescope.domain.CodeGraph
import com.changescope.domain.EdgeType
import com.changescope.domain.NodeKind
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

data class Placed(val id: String, val x: Float, val y: Float, val radius: Float, val depth: Int)

/** A spider-web layout: rings by depth from the centre, each subtree in its own angular wedge. Units are dp at zoom 1. */
data class WebLayout(
    val nodes: Map<String, Placed>,
    val parent: Map<String, String>,
    val ringRadii: List<Float>,
    val treeEdges: List<Pair<String, String>>,
    val crossEdges: List<Pair<String, String>>,
    val extent: Float,
    /** Requests between services (client to route, route to handler), drawn in their own colour. */
    val httpEdges: List<Pair<String, String>> = emptyList()
)

object RadialLayout {
    private const val FIRST_RING = 230f
    private const val RING_GAP = 120f
    private const val NODE_SPACING = 22f
    private val EDGE_ORDER = listOf(EdgeType.CONTAINS, EdgeType.CALL, EdgeType.REFERENCE, EdgeType.HTTP, EdgeType.IMPORT)

    fun layout(g: CodeGraph, includeTests: Boolean = false): WebLayout {
        val include = g.nodes.filterValues { includeTests || it.kind != NodeKind.TEST }.keys
        val out = g.edges.filter { it.src in include && it.dst in include }.groupBy { it.src }
            .mapValues { (_, es) -> es.sortedWith(compareBy({ EDGE_ORDER.indexOf(it.type) }, { it.dst })).map { it.dst }.distinct() }
        val parent = linkedMapOf<String, String>()
        val depth = linkedMapOf(Graphify.REPO_ID to 0)
        val children = linkedMapOf<String, MutableList<String>>()

        fun attach(child: String, par: String) {
            parent[child] = par
            depth[child] = depth.getValue(par) + 1
            children.getOrPut(par) { mutableListOf() } += child
        }
        fun bfs(seeds: List<String>) {
            val q = ArrayDeque(seeds)
            while (q.isNotEmpty()) {
                val cur = q.removeFirst()
                for (n in out[cur].orEmpty()) if (n !in depth && n != Graphify.REPO_ID) { attach(n, cur); q += n }
            }
        }
        bfs(listOf(Graphify.REPO_ID))
        // Unreached modules hang off the entry of their top-level folder (or the centre); their functions follow.
        val entryByGroup = g.entries.associateBy { group(it) }
        while (true) {
            val module = include.filter { it !in depth && (g.nodes[it]?.kind == NodeKind.MODULE || g.nodes[it]?.kind == NodeKind.ENTRY) }.minOrNull()
                ?: include.filter { it !in depth }.minOrNull() ?: break
            val file = g.nodes[module]?.file
            val par = when {
                g.nodes[module]?.kind == NodeKind.MODULE || g.nodes[module]?.kind == NodeKind.ENTRY -> entryByGroup[group(module)]?.takeIf { it in depth } ?: Graphify.REPO_ID
                file != null && Graphify.moduleId(file) in depth -> Graphify.moduleId(file)
                else -> Graphify.REPO_ID
            }
            attach(module, par)
            bfs(listOf(module))
        }

        // Leaf counts drive wedge sizes.
        val leaves = HashMap<String, Int>()
        fun countLeaves(n: String): Int = leaves.getOrPut(n) { children[n]?.sumOf { countLeaves(it) }?.coerceAtLeast(1) ?: 1 }
        countLeaves(Graphify.REPO_ID)

        val maxDepth = depth.values.maxOrNull() ?: 0
        val perDepth = depth.values.groupingBy { it }.eachCount()
        val radii = MutableList(maxDepth + 1) { 0f }
        for (d in 1..maxDepth) {
            val needed = (perDepth[d] ?: 0) * NODE_SPACING / (2 * PI).toFloat()
            radii[d] = max(if (d == 1) FIRST_RING else radii[d - 1] + RING_GAP, needed)
        }

        val indegree = g.edges.filter { it.type == EdgeType.CALL || it.type == EdgeType.REFERENCE || it.type == EdgeType.HTTP }.groupingBy { it.dst }.eachCount()
        val placed = HashMap<String, Placed>()
        fun place(n: String, a0: Double, a1: Double) {
            val d = depth.getValue(n)
            val a = (a0 + a1) / 2
            val r = radii[d]
            placed[n] = Placed(n, (r * cos(a)).toFloat(), (r * sin(a)).toFloat(), nodeRadius(g, n, indegree[n] ?: 0), d)
            val kids = children[n].orEmpty()
            val total = kids.sumOf { leaves.getValue(it) }.toDouble()
            var start = a0
            for (k in kids) {
                val span = (a1 - a0) * leaves.getValue(k) / total
                place(k, start, start + span)
                start += span
            }
        }
        place(Graphify.REPO_ID, -PI / 2, 3 * PI / 2)

        val tree = parent.map { (c, p) -> p to c }
        val treeSet = tree.flatMap { listOf(it, it.second to it.first) }.toHashSet()
        val cross = g.edges.asSequence()
            .filter { (it.type == EdgeType.CALL || it.type == EdgeType.REFERENCE) && it.src in placed && it.dst in placed }
            .map { it.src to it.dst }.filter { it !in treeSet }.distinct().toList()
        val http = g.edges.filter { it.type == EdgeType.HTTP && it.src in placed && it.dst in placed }.map { it.src to it.dst }.distinct()
        return WebLayout(placed, parent, radii.drop(1), tree, cross, (radii.lastOrNull() ?: FIRST_RING) + 40f, http)
    }

    private fun group(moduleNodeId: String): String {
        val path = moduleNodeId.substringBefore("::")
        return if (path.contains('/')) path.substringBefore('/') else ""
    }

    private fun nodeRadius(g: CodeGraph, id: String, indeg: Int): Float = when (g.nodes[id]?.kind) {
        NodeKind.REPO -> 34f
        NodeKind.ENTRY -> 20f
        NodeKind.MODULE -> 9f
        NodeKind.ROUTE -> 7f
        else -> 5.5f + minOf(7f, ln(1.0 + indeg).toFloat() * 1.8f)
    }
}
