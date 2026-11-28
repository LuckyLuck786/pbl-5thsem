package com.changescope.ui.research

import androidx.compose.runtime.mutableStateMapOf
import com.changescope.analysis.Impact
import com.changescope.ci.CiFetcher
import com.changescope.ci.CiResults
import com.changescope.ci.CommitOutcomes
import com.changescope.ci.JobResult
import com.changescope.ci.Outcome
import com.changescope.data.Services
import com.changescope.domain.CommitInfo
import com.changescope.domain.DeltaError
import com.changescope.domain.Method
import com.changescope.domain.Project
import com.changescope.insights.History
import com.changescope.insights.Risk
import com.changescope.research.Evaluation
import com.changescope.research.PairEvaluation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CiFetchState(val done: Int, val total: Int, val running: Boolean, val error: String? = null)

/** Job-level CI result per commit, as stored. */
data class CiCommit(val sha: String, val jobs: List<JobResult>) {
    val failedJobs get() = jobs.count { it.conclusion == "failure" }
    val failingTests get() = jobs.sumOf { it.log?.failures?.size ?: 0 }
}

/** [environment] counts commits whose only failures were whole-file errors (collection or import errors): not caused by the change, so not ranked. */
data class EvalState(val running: Boolean, val pairs: List<PairEvaluation> = emptyList(), val considered: Int = 0, val environment: Int = 0, val error: String? = null)

/** One row of the risk validation: the commit's risk score and whether a later fix touched its files. */
data class RiskRow(val sha: String, val message: String, val risk: Double, val laterFixed: Boolean)

data class RiskValidation(val running: Boolean, val rows: List<RiskRow> = emptyList(), val auc: Double? = null, val error: String? = null)

/**
 * Research features backed by real data: CI ground truth from GitHub Actions, the APFD evaluation of DELTA's
 * rankings against it, and the validation of the risk score against later fix commits.
 */
class CiController(private val scope: CoroutineScope, private val s: Services) {
    val fetch = mutableStateMapOf<Long, CiFetchState>()
    val commits = mutableStateMapOf<Long, Map<String, CiCommit>>()
    val evaluation = mutableStateMapOf<Long, EvalState>()
    val risk = mutableStateMapOf<Long, RiskValidation>()
    private val fetcher = CiFetcher(s.github)

    fun load(projectId: Long) {
        scope.launch {
            commits[projectId] = withContext(Dispatchers.IO) { s.store.ciOutcomes(projectId) }.mapValues { (sha, v) -> CiCommit(sha, CiFetcher.decode(v.first)) }
        }
    }

    fun fetch(p: Project, window: List<CommitInfo>) {
        if (fetch[p.id]?.running == true) return
        scope.launch {
            val have = commits[p.id].orEmpty()
            val todo = window.filter { it.sha !in have }
            fetch[p.id] = CiFetchState(0, todo.size, true)
            try {
                todo.forEachIndexed { i, c ->
                    val jobs = withContext(Dispatchers.IO) { fetcher.fetch(s.ref(p), c.sha, s.signedIn) }
                    withContext(Dispatchers.IO) { s.store.putCiOutcomes(p.id, c.sha, CiFetcher.encode(jobs), "") }
                    commits[p.id] = commits[p.id].orEmpty() + (c.sha to CiCommit(c.sha, jobs))
                    fetch[p.id] = CiFetchState(i + 1, todo.size, true)
                }
                fetch[p.id] = CiFetchState(todo.size, todo.size, false)
            } catch (e: CancellationException) { throw e } catch (e: DeltaError) {
                fetch[p.id] = (fetch[p.id] ?: CiFetchState(0, todo.size, false)).copy(running = false, error = e.message)
            }
        }
    }

    /** Outcomes of the tests DELTA found at [sha], from the stored CI jobs; null when CI was not fetched for it. */
    fun outcomes(p: Project, sha: String): CommitOutcomes? {
        val c = commits[p.id]?.get(sha) ?: return null
        val g = runCatching { s.graph(p, sha) }.getOrNull() ?: return null
        return CiResults.outcomes(sha, c.jobs, g.tests)
    }

    /** Ranks each consecutive pair whose target has failing tests in CI with all methods, and scores them against CI. */
    fun evaluate(p: Project, window: List<CommitInfo>) {
        if (evaluation[p.id]?.running == true) return
        scope.launch {
            evaluation[p.id] = EvalState(true)
            try {
                val stored = commits[p.id].orEmpty()
                val pairs = mutableListOf<PairEvaluation>()
                var considered = 0
                var environment = 0
                for (i in 1 until window.size) {
                    val ci = stored[window[i].sha] ?: continue
                    if (ci.failingTests == 0) {
                        if (ci.jobs.any { it.log?.failedFiles?.isNotEmpty() == true }) environment++
                        continue
                    }
                    considered++
                    val e = withContext(Dispatchers.Default) {
                        val bg = s.graph(p, window[i - 1].sha)
                        val tg = s.graph(p, window[i].sha)
                        val o = CiResults.outcomes(tg.sha, ci.jobs, tg.tests)
                        val known = o.outcomes.filterValues { it != Outcome.UNKNOWN }.keys
                        val rankings = Method.values().associate { m -> m.label to Impact.analyze(bg, tg, m).ranking.map { it.test.id } }
                        val existing = tg.tests.sortedWith(compareBy({ it.file }, { it.start })).map { it.id }
                        Evaluation.evaluate(window[i - 1].sha.take(7), window[i].sha.take(7), rankings, existing, known, o.failed)
                    }
                    if (e != null) pairs += e
                }
                evaluation[p.id] = EvalState(false, pairs, considered, environment)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                evaluation[p.id] = EvalState(false, error = (e as? DeltaError)?.message ?: "Evaluation failed (${e.javaClass.simpleName}).")
            }
        }
    }

    /** Scores the risk of each commit in [window] against its parent and checks it against later fix commits (SZZ-style). */
    fun validateRisk(p: Project, window: List<CommitInfo>) {
        if (risk[p.id]?.running == true) return
        scope.launch {
            risk[p.id] = RiskValidation(true)
            try {
                val history = withContext(Dispatchers.IO) { s.store.history(p.id) }
                if (history.size < 2) throw DeltaError("Mine the commit history first (Insights, History) so later fixes can be found.", "NO_HISTORY")
                val index = history.withIndex().associate { it.value.sha to it.index }
                val rows = mutableListOf<RiskRow>()
                for (i in 1 until window.size) {
                    val hi = index[window[i].sha] ?: continue
                    if (Risk.isFix(window[i].message)) continue
                    val row = withContext(Dispatchers.Default) {
                        val bg = s.graph(p, window[i - 1].sha)
                        val tg = s.graph(p, window[i].sha)
                        val r = Impact.analyze(bg, tg, Method.COMBINED)
                        if (r.changes.isEmpty()) null
                        else RiskRow(window[i].sha.take(7), window[i].message, Risk.score(r, tg, History.churn(history.take(hi), tg)).value, Risk.laterFixed(history, hi))
                    }
                    row?.let { rows += it }
                    risk[p.id] = RiskValidation(true, rows.toList())
                }
                risk[p.id] = RiskValidation(false, rows, Risk.auc(rows.map { it.risk to it.laterFixed }))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                risk[p.id] = RiskValidation(false, risk[p.id]?.rows.orEmpty(), error = (e as? DeltaError)?.message ?: "Validation failed (${e.javaClass.simpleName}).")
            }
        }
    }
}
