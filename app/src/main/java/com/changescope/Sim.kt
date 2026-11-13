package com.changescope

import kotlin.random.Random

data class Outcome(val test: String, val outcome: String, val ms: Int)
data class EvalRow(val method: String, val firstFail: Double, val recall3: Double)

/** Simulated isolated worker (FR-09) and evaluation (Phase 2). All labels are CONTROLLED FAULTS, not real bugs. */
object Sim {
    val failing = setOf("test_tax", "test_total", "test_checkout")

    fun runTests(order: List<String>, timeoutMs: Int = 1200): List<Outcome> {
        var used = 0
        return order.map { t ->
            val ms = 120 + (t.length * 13) % 200; used += ms
            when {
                used > timeoutMs -> Outcome(t, "TIMEOUT", ms)
                t == "test_untracked" -> Outcome(t, "INFRA_ERROR", ms)
                t in failing -> Outcome(t, "FAILED", ms)
                else -> Outcome(t, "PASSED", ms)
            }
        }
    }

    fun evaluate(a: Analysis): List<EvalRow> {
        val tests = Repo.coverage.keys.toList(); val changed = a.changes.map { it.id }.toSet()
        fun m(name: String, o: List<String>) = EvalRow(name, (o.indexOfFirst { it in failing } + 1).toDouble(),
            o.take(3).count { it in failing }.toDouble() / failing.size)
        val rnd = Random(42)
        val rs = List(200) { m("", tests.shuffled(rnd)) }
        return listOf(
            m("Existing order", tests),
            EvalRow("Random (200 runs)", rs.map { it.firstFail }.average(), rs.map { it.recall3 }.average()),
            m("Coverage-only", tests.sortedByDescending { t -> Repo.coverage[t]!!.count { it in changed } }),
            m("Graph-only", tests.sortedBy { t -> Repo.coverage[t]!!.mapNotNull { a.dist[it] }.minOrNull() ?: 99 }),
            m("Combined heuristic", a.ranking.map { it.test })
        )
    }
}
