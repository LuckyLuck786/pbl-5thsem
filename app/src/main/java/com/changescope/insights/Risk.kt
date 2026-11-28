package com.changescope.insights

import com.changescope.domain.AnalysisResult
import com.changescope.domain.CodeGraph
import com.changescope.domain.IMPACT_EDGES
import com.changescope.domain.NodeKind

enum class RiskLevel { LOW, MEDIUM, HIGH }

data class RiskFactor(val name: String, val value: Double, val weight: Double, val detail: String)

/** A documented, explainable change-risk score in 0..1. It is a heuristic for prioritising review, not a defect probability. */
data class RiskScore(val value: Double, val level: RiskLevel, val factors: List<RiskFactor>)

/** A function or route the change touches or affects that no test reaches. */
data class TestGap(val id: String, val changed: Boolean, val fanIn: Int)

/**
 * Change risk from the impact graph, in the spirit of just-in-time defect prediction (size, spread, centrality,
 * test reach and history) but without a trained model, so every factor and weight is visible and fixed.
 */
object Risk {
    const val VERSION = "risk-v1.0"
    private const val SIZE_CAP = 20.0
    private const val SPREAD_CAP = 50.0
    private const val CENTRALITY_CAP = 30.0
    private val FIX_WORDS = Regex("""\b(fix(es|ed)?|bug|regression|revert|hotfix|broken|crash)\b""", RegexOption.IGNORE_CASE)

    fun score(r: AnalysisResult, g: CodeGraph, churn: Map<String, Int> = emptyMap()): RiskScore {
        val code = r.changedIds.filter { g.nodes[it]?.kind.let { k -> k == NodeKind.FUNCTION || k == NodeKind.ROUTE } } + r.deleted.map { it.id }
        val affected = r.affectedIds.filter { g.nodes[it]?.kind.let { k -> k == NodeKind.FUNCTION || k == NodeKind.ROUTE } }
        val fanIn = r.changedIds.maxOfOrNull { id -> g.incoming[id].orEmpty().count { it.type in IMPACT_EDGES } } ?: 0
        val gaps = gaps(r, g)
        val reach = code.size + affected.size
        val untested = if (reach == 0) 0.0 else gaps.size.toDouble() / reach
        val files = r.fileChanges.map { it.path }
        val hotCut = churn.values.sorted().let { if (it.isEmpty()) Int.MAX_VALUE else it[(it.size * 0.8).toInt().coerceAtMost(it.size - 1)] }
        val hot = if (files.isEmpty() || churn.isEmpty()) 0.0 else files.count { (churn[it] ?: 0) >= hotCut && (churn[it] ?: 0) > 1 }.toDouble() / files.size
        val factors = listOf(
            RiskFactor("Size", minOf(1.0, code.size / SIZE_CAP), 0.25, "${code.size} changed or deleted functions and routes"),
            RiskFactor("Spread", minOf(1.0, affected.size / SPREAD_CAP), 0.20, "${affected.size} affected functions and routes"),
            RiskFactor("Centrality", minOf(1.0, fanIn / CENTRALITY_CAP), 0.20, "most-used changed node has $fanIn callers"),
            RiskFactor("Untested", untested, 0.25, "${gaps.size} of $reach touched or affected nodes reached by no test"),
            RiskFactor("Hotspot", hot, 0.10, if (churn.isEmpty()) "no history mined yet" else "share of changed files among the most-changed 20%")
        )
        val value = if (r.changes.isEmpty()) 0.0 else factors.sumOf { it.value * it.weight }
        return RiskScore(value, when { value < 0.2 -> RiskLevel.LOW; value < 0.45 -> RiskLevel.MEDIUM; else -> RiskLevel.HIGH }, factors)
    }

    /** Changed and affected functions and routes that no test reaches, most-used first: where to add a test. */
    fun gaps(r: AnalysisResult, g: CodeGraph): List<TestGap> {
        val reached = g.testLinks.values.flatten().toHashSet()
        val ids = (r.changedIds + r.affectedIds).distinct().filter { g.nodes[it]?.kind.let { k -> k == NodeKind.FUNCTION || k == NodeKind.ROUTE } }
        return ids.filter { it !in reached }
            .map { TestGap(it, it in r.changedIds, g.incoming[it].orEmpty().count { e -> e.type in IMPACT_EDGES }) }
            .sortedWith(compareByDescending<TestGap> { it.changed }.thenByDescending { it.fanIn }.thenBy { it.id })
    }

    /**
     * SZZ-style label for validating the score on history: a commit is "later fixed" when a later commit within
     * [window] commits has a fix-like message and touches one of its source files.
     */
    fun laterFixed(history: List<CommitFiles>, index: Int, window: Int = 10): Boolean {
        val files = history[index].files.toSet()
        if (files.isEmpty()) return false
        return history.subList(index + 1, minOf(history.size, index + 1 + window)).any { c -> FIX_WORDS.containsMatchIn(c.message) && c.files.any { it in files } }
    }

    fun isFix(message: String) = FIX_WORDS.containsMatchIn(message)

    /** Area under the ROC curve: the chance a random positive outranks a random negative (ties count half). */
    fun auc(scores: List<Pair<Double, Boolean>>): Double? {
        val pos = scores.filter { it.second }.map { it.first }
        val neg = scores.filter { !it.second }.map { it.first }
        if (pos.isEmpty() || neg.isEmpty()) return null
        var wins = 0.0
        for (p in pos) for (n in neg) wins += when { p > n -> 1.0; p == n -> 0.5; else -> 0.0 }
        return wins / (pos.size * neg.size)
    }
}
