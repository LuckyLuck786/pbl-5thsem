package com.changescope.research

import kotlin.random.Random

/** Fault-detection metrics for one ordering of tests against the tests that really failed in CI. */
data class OrderScore(val apfd: Double, val firstFail: Int, val recallAtK: Double)

/** One evaluated commit pair: each method's score, plus the random baseline (mean of [Evaluation.RANDOM_RUNS] shuffles). */
data class PairEvaluation(val base: String, val target: String, val tests: Int, val failing: Int, val scores: Map<String, OrderScore>)

/**
 * Compares rankings with real CI outcomes. APFD (Elbaum et al.) treats each failing test as a fault:
 * APFD = 1 - (sum of failing positions) / (n * m) + 1 / (2n), with n ranked tests and m failing ones.
 * Only tests with a known outcome are ranked, so missing CI data never counts for or against a method.
 */
object Evaluation {
    const val RANDOM_RUNS = 200
    const val RECALL_K = 10
    const val RANDOM = "Random (mean of 200)"
    const val EXISTING = "Existing order"

    fun score(order: List<String>, failing: Set<String>, k: Int = RECALL_K): OrderScore? {
        val n = order.size
        val positions = order.withIndex().filter { it.value in failing }.map { it.index + 1 }
        val m = positions.size
        if (n == 0 || m == 0) return null
        val apfd = 1.0 - positions.sum().toDouble() / (n.toDouble() * m) + 1.0 / (2 * n)
        return OrderScore(apfd, positions.first(), positions.count { it <= k }.toDouble() / m)
    }

    /**
     * [rankings] maps a method name to its ranked test ids; [known] are the tests with a CI outcome, [failing] the failed ones.
     * [existing] is the repository's own test order (file then line), the baseline a developer gets without DELTA.
     */
    fun evaluate(base: String, target: String, rankings: Map<String, List<String>>, existing: List<String>, known: Set<String>, failing: Set<String>, seed: Long = 7): PairEvaluation? {
        val f = failing intersect known
        if (f.isEmpty()) return null
        val scores = linkedMapOf<String, OrderScore>()
        for ((name, order) in rankings) score(order.filter { it in known }, f)?.let { scores[name] = it }
        score(existing.filter { it in known }, f)?.let { scores[EXISTING] = it }
        val pool = existing.filter { it in known }
        val rnd = Random(seed)
        val runs = (1..RANDOM_RUNS).mapNotNull { score(pool.shuffled(rnd), f) }
        if (runs.isNotEmpty()) scores[RANDOM] = OrderScore(runs.map { it.apfd }.average(), runs.map { it.firstFail }.average().toInt(), runs.map { it.recallAtK }.average())
        return PairEvaluation(base, target, pool.size, f.size, scores)
    }

    /** Mean of each method's scores over the evaluated pairs. */
    fun summary(pairs: List<PairEvaluation>): Map<String, OrderScore> {
        val names = pairs.flatMap { it.scores.keys }.distinct()
        return names.associateWith { n ->
            val s = pairs.mapNotNull { it.scores[n] }
            OrderScore(s.map { it.apfd }.average(), s.map { it.firstFail }.average().toInt(), s.map { it.recallAtK }.average())
        }
    }

    fun csv(pairs: List<PairEvaluation>): String = buildString {
        appendLine("base,target,tests_with_outcome,failing,method,apfd,first_fail,recall_at_$RECALL_K")
        for (p in pairs) for ((m, s) in p.scores) appendLine(listOf(p.base, p.target, p.tests, p.failing, "\"$m\"", "%.4f".format(s.apfd), s.firstFail, "%.3f".format(s.recallAtK)).joinToString(","))
    }
}
