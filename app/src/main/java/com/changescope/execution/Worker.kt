package com.changescope.execution

import com.changescope.domain.FixtureRepo
import com.changescope.domain.Outcome
import com.changescope.domain.TestCase
import com.changescope.domain.TestResult

/**
 * Simulated restricted test worker (FR-09). It never runs project code: outcomes come from the
 * controlled faults recorded in the fixture. Limits mirror what a real sandbox would enforce.
 */
object Worker {
    const val PER_TEST_TIMEOUT_MS = 1000
    const val INFRA_MS = 90
    val LIMITS = listOf(
        "Network" to "Disabled",
        "CPU" to "1 core",
        "Memory" to "256 MB",
        "Per-test timeout" to "$PER_TEST_TIMEOUT_MS ms",
        "Output" to "64 KB per test",
        "Filesystem" to "Read-only checkout, no home directory"
    )

    /** Runs one test, given the wall-clock time already used. Infra errors and timeouts are never counted as test failures. */
    fun runOne(repo: FixtureRepo, faults: Map<String, String>, test: TestCase, position: Int, usedMs: Int, budgetMs: Int): TestResult = when {
        usedMs >= budgetMs -> TestResult(position, test, Outcome.SKIPPED, 0, "Not run: time budget of $budgetMs ms used up")
        test.id in repo.infraBroken -> TestResult(position, test, Outcome.INFRA_ERROR, INFRA_MS, repo.infraBroken.getValue(test.id))
        test.durationMs > PER_TEST_TIMEOUT_MS -> TestResult(position, test, Outcome.TIMEOUT, PER_TEST_TIMEOUT_MS, "Killed after $PER_TEST_TIMEOUT_MS ms")
        test.id in faults -> TestResult(position, test, Outcome.FAILED, test.durationMs, faults.getValue(test.id))
        else -> TestResult(position, test, Outcome.PASSED, test.durationMs, "")
    }

    fun runAll(repo: FixtureRepo, faults: Map<String, String>, order: List<TestCase>, budgetMs: Int): List<TestResult> {
        var used = 0
        return order.mapIndexed { i, t -> runOne(repo, faults, t, i + 1, used, budgetMs).also { used += it.ms } }
    }
}
