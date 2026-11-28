package com.changescope.analysis

import com.changescope.domain.AnalysisResult
import com.changescope.domain.ChangeKind
import com.changescope.domain.CodeGraph
import com.changescope.domain.CoverageState
import com.changescope.domain.EdgeType
import com.changescope.domain.FileChange
import com.changescope.domain.FnDef
import com.changescope.domain.IMPACT_EDGES
import com.changescope.domain.Method
import com.changescope.domain.NodeChange
import com.changescope.domain.NodeKind
import com.changescope.domain.Ranked
import com.changescope.domain.TestDef

/**
 * Change impact between two graphified revisions (FR-02..FR-07): file and function changes, module-level
 * changes, reverse traversal over call/reference edges, and a deterministic test ranking with evidence.
 */
object Impact {
    const val RENAME_SIMILARITY = 0.6
    const val MISSING_LINK_SCORE = 2.0
    private const val OVERLAP_WEIGHT = 10.0
    private const val GRAPH_WEIGHT_COMBINED = 5.0
    private const val GRAPH_WEIGHT_ONLY = 10.0

    fun analyze(base: CodeGraph, target: CodeGraph, method: Method): AnalysisResult {
        val bFiles = base.modules.keys
        val tFiles = target.modules.keys
        val removed = (bFiles - tFiles).sorted()
        val added = (tFiles - bFiles).toMutableSet()
        val renames = linkedMapOf<String, String>()
        for (old in removed) {
            val oldLines = base.modules.getValue(old).lines
            val best = added.filter { it.substringAfterLast('.') == old.substringAfterLast('.') }
                .maxByOrNull { similarity(oldLines, target.modules.getValue(it).lines) }
            if (best != null && similarity(oldLines, target.modules.getValue(best).lines) >= RENAME_SIMILARITY) {
                renames[old] = best; added -= best
            }
        }
        fun mapPath(p: String) = renames[p] ?: p
        fun mapId(id: String) = mapPath(id.substringBefore("::")) + "::" + id.substringAfter("::")

        val fileChanges = mutableListOf<FileChange>()
        val changes = mutableListOf<NodeChange>()
        val deleted = mutableListOf<FnDef>()

        val pairs = (bFiles - removed.toSet()).map { it to it } + renames.map { it.key to it.value }
        for ((bp, tp) in pairs.sortedBy { it.second }) {
            val bm = base.modules.getValue(bp)
            val tm = target.modules.getValue(tp)
            if (bm.lines == tm.lines && bp == tp) continue
            val (plus, minus) = lineDelta(bm.lines, tm.lines)
            fileChanges += FileChange(tp, if (bp != tp) ChangeKind.RENAMED else ChangeKind.MODIFIED, bp.takeIf { it != tp }, plus, minus)

            val bFns = bm.functions.associateBy { it.qualName }
            val tFns = tm.functions.associateBy { it.qualName }
            for (name in (bFns.keys + tFns.keys).sorted()) {
                val bf = bFns[name]; val tf = tFns[name]
                when {
                    tf == null -> { changes += NodeChange("$tp::$name", ChangeKind.DELETED, emptyList()); deleted += bf!!.copy(id = "$tp::$name", file = tp) }
                    bf == null -> changes += NodeChange(tf.id, ChangeKind.ADDED, (tf.start..tf.end).toList())
                    else -> {
                        val bBody = body(bm.lines, bf.start, bf.end)
                        val tBody = body(tm.lines, tf.start, tf.end)
                        if (normalize(bBody) != normalize(tBody)) {
                            val baseSet = bBody.map { it.trim() }.groupingBy { it }.eachCount().toMutableMap()
                            val lines = tBody.mapIndexedNotNull { i, l ->
                                val k = l.trim()
                                val c = baseSet[k] ?: 0
                                if (c > 0) { baseSet[k] = c - 1; null } else if (k.isNotEmpty()) tf.start + i else null
                            }
                            changes += NodeChange(tf.id, ChangeKind.MODIFIED, lines)
                        }
                    }
                }
            }
            val bMod = bm.moduleLines.sorted().map { bm.lines[it - 1].trim() }
            val tModLines = tm.moduleLines.sorted()
            val bCount = bMod.groupingBy { it }.eachCount().toMutableMap()
            val changedT = tModLines.filter { l ->
                val k = tm.lines[l - 1].trim(); val c = bCount[k] ?: 0
                if (c > 0) { bCount[k] = c - 1; false } else true
            }
            val removedB = bCount.filter { it.value > 0 }.keys
            // Module-level lines inside an Express route registration belong to that route (its inline handler).
            val routeSpans = target.routes.filter { it.file == tp && it.handler == null }
            val inRoute = changedT.filter { l -> routeSpans.any { l in it.start..it.end } }
            for (r in routeSpans) {
                val lines = inRoute.filter { it in r.start..r.end }
                if (lines.isNotEmpty()) changes += NodeChange(r.id, if (base.nodes.containsKey(r.id)) ChangeKind.MODIFIED else ChangeKind.ADDED, lines)
            }
            val changedModule = changedT - inRoute.toSet()
            if (changedModule.isNotEmpty() || removedB.isNotEmpty()) {
                val names = (changedModule.flatMap { tm.moduleNames[it].orEmpty() } +
                    bm.moduleLines.filter { bm.lines[it - 1].trim() in removedB }.flatMap { bm.moduleNames[it].orEmpty() }).distinct()
                changes += NodeChange(Graphify.moduleId(tp), ChangeKind.MODULE, changedModule, names)
            }
        }
        for (p in added.sorted()) {
            val tm = target.modules.getValue(p)
            fileChanges += FileChange(p, ChangeKind.ADDED, null, tm.lines.size, 0)
            changes += NodeChange(Graphify.moduleId(p), ChangeKind.ADDED, (1..tm.lines.size).toList())
            tm.functions.forEach { changes += NodeChange(it.id, ChangeKind.ADDED, (it.start..it.end).toList()) }
        }
        for (p in removed.filter { it !in renames }) {
            val bm = base.modules.getValue(p)
            fileChanges += FileChange(p, ChangeKind.DELETED, null, 0, bm.lines.size)
            bm.functions.forEach { changes += NodeChange(it.id, ChangeKind.DELETED, emptyList()); deleted += it }
        }

        // Reverse traversal over the target graph's call and reference edges.
        val traversable = IMPACT_EDGES
        // Test code is ranked separately, so it never counts as affected application code.
        fun isTestCode(id: String) = target.nodes[id]?.kind == NodeKind.TEST || target.nodes[id]?.file?.let { target.modules[it]?.isTest } == true
        val callers = target.edges.filter { it.type in traversable && !isTestCode(it.src) }.groupBy { it.dst }
        val dist = linkedMapOf<String, Int>()
        val parent = mutableMapOf<String, String>()
        val queue = ArrayDeque<String>()
        for (c in changes) if (c.kind != ChangeKind.DELETED && c.id in target.nodes) { dist[c.id] = 0; queue += c.id }
        // Callers of deleted functions (seen in the base graph) are affected at distance 1.
        val baseCallers = base.edges.filter { it.type in traversable }.groupBy { mapId(it.dst) }
        for (d in deleted) for (e in baseCallers[d.id].orEmpty()) {
            val caller = mapId(e.src)
            if (caller in target.nodes && caller !in dist && !isTestCode(caller)) { dist[caller] = 1; parent[caller] = d.id; queue += caller }
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (e in callers[cur].orEmpty().sortedBy { it.src }) {
                if (e.src !in dist && target.nodes[e.src]?.kind != NodeKind.REPO) {
                    dist[e.src] = dist.getValue(cur) + 1; parent[e.src] = cur; queue += e.src
                }
            }
        }

        val changedIds = changes.filter { it.kind != ChangeKind.DELETED }.map { it.id }.toSet() + deleted.map { it.id }
        val ranking = rank(target, method, changedIds, dist, parent)
        return AnalysisResult(base.sha, target.sha, method, fileChanges, changes, deleted, dist, parent, ranking, renames)
    }

    private fun rank(g: CodeGraph, method: Method, changed: Set<String>, dist: Map<String, Int>, parent: Map<String, String>): List<Ranked> {
        data class Row(val t: TestDef, val score: Double, val cov: CoverageState, val overlap: List<String>, val d: Int?, val path: List<String>, val ev: String)
        val rows = g.tests.map { t ->
            val links = g.testLinks[t.id].orEmpty()
            if (links.isEmpty()) {
                return@map Row(t, MISSING_LINK_SCORE, CoverageState.MISSING, emptyList(), null, listOf(t.id),
                    "No static link from this test to project code. This is missing data, not proof of no impact.")
            }
            val overlap = links.filter { it in changed }.sorted()
            val nearest = links.filter { it in dist }.minWithOrNull(compareBy({ dist.getValue(it) }, { it }))
            val d = nearest?.let { dist.getValue(it) }
            val gScore = d?.let { 1.0 / (1 + it) } ?: 0.0
            val o = overlap.size.toDouble()
            val score = when (method) {
                Method.COVERAGE -> OVERLAP_WEIGHT * o
                Method.GRAPH -> GRAPH_WEIGHT_ONLY * gScore
                Method.COMBINED -> OVERLAP_WEIGHT * o + GRAPH_WEIGHT_COMBINED * gScore
            }
            val path = if (nearest == null) emptyList() else {
                val chain = mutableListOf(nearest)
                while (chain.last() in parent && chain.size < 50) chain += parent.getValue(chain.last())
                chain.reversed() + t.id
            }
            val ev = buildList {
                add(if (overlap.isEmpty()) "Reaches no changed function." else "Reaches ${overlap.size} changed node${if (overlap.size == 1) "" else "s"}: ${overlap.take(4).joinToString { it.substringAfter("::") }}${if (overlap.size > 4) ", ..." else ""}.")
                add(when (d) { null -> "No call path from the change to code this test reaches."; 0 -> "Directly exercises changed code."; else -> "Nearest changed code is $d call${if (d == 1) "" else "s"} away." })
                add("Links are static (calls within ${Graphify.TEST_LINK_DEPTH} hops), not measured coverage.")
            }.joinToString(" ")
            Row(t, score, CoverageState.STATIC, overlap, d, path, ev)
        }
        return rows.sortedWith(compareByDescending<Row> { it.score }.thenBy { it.t.id })
            .mapIndexed { i, r -> Ranked(i + 1, r.t, r.score, r.cov, r.overlap, r.d, r.path, r.ev) }
    }

    private fun body(lines: List<String>, start: Int, end: Int) = lines.subList((start - 1).coerceAtLeast(0), end.coerceAtMost(lines.size))

    private fun normalize(l: List<String>) = l.map { it.trim() }.filter { it.isNotEmpty() }

    /** Lines added and removed, counted as multiset differences (linear time, good enough for change sizes). */
    fun lineDelta(a: List<String>, b: List<String>): Pair<Int, Int> {
        val ca = a.groupingBy { it }.eachCount()
        val cb = b.groupingBy { it }.eachCount()
        val plus = cb.entries.sumOf { (k, v) -> (v - (ca[k] ?: 0)).coerceAtLeast(0) }
        val minus = ca.entries.sumOf { (k, v) -> (v - (cb[k] ?: 0)).coerceAtLeast(0) }
        return plus to minus
    }

    /** Share of non-blank lines two files have in common. */
    fun similarity(a: List<String>, b: List<String>): Double {
        val x = a.map { it.trim() }.filter { it.isNotEmpty() }
        val y = b.map { it.trim() }.filter { it.isNotEmpty() }
        if (x.isEmpty() || y.isEmpty()) return 0.0
        val cx = x.groupingBy { it }.eachCount()
        val common = y.groupingBy { it }.eachCount().entries.sumOf { (k, v) -> minOf(v, cx[k] ?: 0) }
        return common.toDouble() / maxOf(x.size, y.size)
    }
}
