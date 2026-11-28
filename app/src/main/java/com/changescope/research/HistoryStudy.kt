package com.changescope.research

import com.changescope.analysis.Impact
import com.changescope.domain.CodeGraph
import com.changescope.domain.CommitInfo
import com.changescope.domain.CoverageState
import com.changescope.domain.Method

/** One consecutive commit pair measured for the research study. */
data class StudyRow(
    val base: String,
    val target: String,
    val message: String,
    val filesChanged: Int,
    val nodesChanged: Int,
    val affected: Int,
    val totalNodes: Int,
    val testsTotal: Int,
    val testsLinked: Int,
    val testsHit: Int,
    val analysisMs: Long
) {
    /** Share of the graph flagged as changed or affected: how much a developer would need to look at. */
    val impactRatio: Double get() = if (totalNodes == 0) 0.0 else (nodesChanged + affected).toDouble() / totalNodes
}

/**
 * Replays DELTA over a repository's history (each commit against its parent) to collect descriptive
 * statistics for the research paper: change size, impact-set size, test reachability and analysis overhead.
 * It makes no accuracy claim; pass/fail labels are needed for that.
 */
object HistoryStudy {
    fun run(pairs: List<Triple<CommitInfo, CodeGraph, CodeGraph>>): List<StudyRow> = pairs.map { (commit, base, target) ->
        val t0 = System.nanoTime()
        val r = Impact.analyze(base, target, Method.COMBINED)
        val ms = (System.nanoTime() - t0) / 1_000_000
        StudyRow(
            base = base.sha.take(7), target = target.sha.take(7), message = commit.message,
            filesChanged = r.fileChanges.size, nodesChanged = r.changedIds.size, affected = r.affectedIds.size,
            totalNodes = target.nodes.size, testsTotal = r.ranking.size,
            testsLinked = r.ranking.count { it.coverage == CoverageState.STATIC },
            testsHit = r.ranking.count { it.overlap.isNotEmpty() || it.distance != null },
            analysisMs = ms
        )
    }

    fun csv(rows: List<StudyRow>): String = buildString {
        appendLine("base,target,files_changed,nodes_changed,affected,total_nodes,impact_ratio,tests_total,tests_linked,tests_hit,analysis_ms,message")
        rows.forEach { r ->
            appendLine(listOf(r.base, r.target, r.filesChanged, r.nodesChanged, r.affected, r.totalNodes, "%.4f".format(r.impactRatio),
                r.testsTotal, r.testsLinked, r.testsHit, r.analysisMs, "\"" + r.message.replace("\"", "\"\"") + "\"").joinToString(","))
        }
    }
}
