package com.changescope.evaluation

import com.changescope.analysis.Engine
import com.changescope.domain.FixtureRepo
import com.changescope.domain.Method
import com.changescope.domain.TestCase
import kotlin.random.Random

data class ChangeMetrics(val firstFailure: Double?, val apfd: Double?, val recallAtBudget: Double?)

data class MethodRow(val name: String, val group: String, val firstFailure: Double?, val apfd: Double?, val recall: Double?)

data class Curve(val name: String, val points: List<Pair<Int, Double>>)

data class ChangeCase(val base: String, val target: String, val message: String, val failing: Int, val curves: List<Curve>)

data class EvaluationReport(
    val rows: List<MethodRow>,
    val cases: List<ChangeCase>,
    val evaluated: Int,
    val passingOnly: Int,
    val budgetMs: Int
)

/**
 * Phase 2 evaluation (PRD section 12) over consecutive commits of a fixture repo. Labels are the
 * controlled faults recorded per commit, never the heuristic's own output.
 */
object Evaluation {
    const val RANDOM_RUNS = 200
    const val RANDOM_SEED = 42
    const val DEFAULT_BUDGET_MS = 1000
    const val EXISTING = "Existing order"
    const val RANDOM = "Random (mean of $RANDOM_RUNS)"

    fun metrics(order: List<TestCase>, failing: Set<String>, budgetMs: Int): ChangeMetrics {
        if (failing.isEmpty()) return ChangeMetrics(null, null, null)
        val positions = order.mapIndexedNotNull { i, t -> if (t.id in failing) i + 1 else null }
        val n = order.size.toDouble()
        val m = failing.size.toDouble()
        val apfd = 1 - positions.sum() / (n * m) + 1 / (2 * n)
        var used = 0
        var found = 0
        for (t in order) { used += t.durationMs; if (used > budgetMs) break; if (t.id in failing) found++ }
        return ChangeMetrics(positions.first().toDouble(), apfd, found / m)
    }

    fun curve(name: String, order: List<TestCase>, failing: Set<String>): Curve {
        var used = 0
        var found = 0
        val pts = mutableListOf(0 to 0.0)
        for (t in order) {
            used += t.durationMs
            if (t.id in failing) found++
            pts += used to (found.toDouble() / failing.size)
        }
        return Curve(name, pts)
    }

    fun run(repo: FixtureRepo, budgetMs: Int = DEFAULT_BUDGET_MS): EvaluationReport {
        val names = listOf(EXISTING, RANDOM) + Method.entries.map { it.label }
        val perMethod = names.associateWith { mutableListOf<ChangeMetrics>() }
        val cases = mutableListOf<ChangeCase>()
        var passingOnly = 0
        for (i in 1 until repo.commits.size) {
            val base = repo.commits[i - 1].hash
            val target = repo.commits[i]
            val failing = target.faults.keys
            if (failing.isEmpty()) { passingOnly++; continue }
            val orders = linkedMapOf(EXISTING to repo.tests)
            Method.entries.forEach { m -> orders[m.label] = Engine.analyze(repo, base, target.hash, m).ranking.map { it.test } }
            orders.forEach { (name, order) -> perMethod.getValue(name) += metrics(order, failing, budgetMs) }
            val rnd = Random(RANDOM_SEED + i)
            val randomRuns = List(RANDOM_RUNS) { metrics(repo.tests.shuffled(rnd), failing, budgetMs) }
            perMethod.getValue(RANDOM) += ChangeMetrics(
                randomRuns.mapNotNull { it.firstFailure }.average(),
                randomRuns.mapNotNull { it.apfd }.average(),
                randomRuns.mapNotNull { it.recallAtBudget }.average()
            )
            cases += ChangeCase(base, target.hash, target.message, failing.size,
                listOf(EXISTING, Method.COVERAGE.label, Method.GRAPH.label, Method.COMBINED.label, Method.ALL.label)
                    .map { curve(it, orders.getValue(it), failing) })
        }
        val rows = names.map { n ->
            val ms = perMethod.getValue(n)
            val group = when (n) {
                EXISTING, RANDOM -> "Baseline"
                Method.GRAPH.label -> "Baseline"
                else -> "Ablation"
            }
            MethodRow(n, group, ms.mapNotNull { it.firstFailure }.averageOrNull(), ms.mapNotNull { it.apfd }.averageOrNull(),
                ms.mapNotNull { it.recallAtBudget }.averageOrNull())
        }
        return EvaluationReport(rows, cases, cases.size, passingOnly, budgetMs)
    }

    private fun List<Double>.averageOrNull() = if (isEmpty()) null else average()
}
