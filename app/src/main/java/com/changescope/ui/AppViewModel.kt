package com.changescope.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.changescope.analysis.Engine
import com.changescope.data.Fixtures
import com.changescope.data.Registration
import com.changescope.data.RegistrationErrors
import com.changescope.data.Store
import com.changescope.domain.AnalysisError
import com.changescope.domain.AnalysisRecord
import com.changescope.domain.AnalysisResult
import com.changescope.domain.FixtureRepo
import com.changescope.domain.JobStatus
import com.changescope.domain.Method
import com.changescope.domain.Project
import com.changescope.domain.TestResult
import com.changescope.domain.TestRun
import com.changescope.evaluation.Evaluation
import com.changescope.evaluation.EvaluationReport
import com.changescope.execution.Worker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Dashboard : Screen
    data object Register : Screen
    data class NewAnalysis(val projectId: Long, val base: String? = null, val target: String? = null) : Screen
    data class Analysis(val id: Long) : Screen
    data object History : Screen
    data class Evaluate(val projectId: Long) : Screen
    data object About : Screen
    data object Terms : Screen
    data object Privacy : Screen
}

/** Live state of a test run while the worker is executing. */
data class LiveRun(val analysisId: Long, val budgetMs: Int, val total: Int, val results: List<TestResult>)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    var stack by mutableStateOf(listOf<Screen>(Screen.Dashboard)); private set
    var loaded by mutableStateOf(false); private set
    var projects by mutableStateOf(listOf<Project>()); private set
    var analyses by mutableStateOf(listOf<AnalysisRecord>()); private set
    var liveRun by mutableStateOf<LiveRun?>(null); private set
    var message by mutableStateOf<String?>(null)

    private val results = mutableStateMapOf<Long, AnalysisResult>()
    private val runs = mutableStateMapOf<Long, List<TestRun>>()
    private val evaluations = mutableStateMapOf<Long, EvaluationReport>()
    private val jobs = mutableMapOf<Long, Job>()

    val screen: Screen get() = stack.last()

    init {
        viewModelScope.launch {
            val (p, a) = withContext(Dispatchers.IO) {
                // Jobs that were running when the app was killed cannot resume; mark them so the user can retry.
                store.analyses().filter { it.status == JobStatus.RUNNING || it.status == JobStatus.QUEUED }.forEach {
                    store.updateAnalysis(it.copy(status = JobStatus.FAILED, error = "The app closed while this analysis was running. Retry to run it again.", finishedAt = System.currentTimeMillis()))
                }
                store.projects() to store.analyses()
            }
            projects = p; analyses = a; loaded = true
        }
    }

    // ------------------------------------------------------------- navigation

    fun open(s: Screen) { stack = stack + s }
    fun replace(s: Screen) { stack = stack.dropLast(1) + s }
    fun back(): Boolean = if (stack.size > 1) { stack = stack.dropLast(1); true } else false
    fun home() { stack = listOf(Screen.Dashboard) }

    // ------------------------------------------------------------- lookups

    fun project(id: Long) = projects.firstOrNull { it.id == id }
    fun repo(p: Project): FixtureRepo = Fixtures.byPath(p.path) ?: error("Registered project ${p.path} is not an approved fixture")
    fun record(id: Long) = analyses.firstOrNull { it.id == id }
    fun result(id: Long): AnalysisResult? = results[id]
    fun runsFor(id: Long): List<TestRun> = runs[id].orEmpty()
    fun evaluation(projectId: Long): EvaluationReport? = evaluations[projectId]

    /** Recompute a completed analysis on demand (results are deterministic, so they are not stored). */
    fun ensureResult(id: Long) {
        val rec = record(id) ?: return
        if (rec.status != JobStatus.COMPLETED || id in results) return
        val p = project(rec.projectId) ?: return
        viewModelScope.launch {
            results[id] = withContext(Dispatchers.Default) { Engine.analyze(repo(p), rec.base, rec.target, rec.method) }
            val repo = repo(p)
            runs[id] = withContext(Dispatchers.IO) { store.runs(id, repo.tests.associateBy { it.id }) }
        }
    }

    fun ensureEvaluation(projectId: Long) {
        if (projectId in evaluations) return
        val p = project(projectId) ?: return
        viewModelScope.launch { evaluations[projectId] = withContext(Dispatchers.Default) { Evaluation.run(repo(p)) } }
    }

    // ------------------------------------------------------------- projects (FR-01)

    fun validateProject(name: String, path: String): RegistrationErrors = Registration.validate(name, path, projects)

    fun registerProject(name: String, path: String): RegistrationErrors {
        val errors = validateProject(name, path)
        if (!errors.ok) return errors
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.addProject(name.trim(), path.trim().trimEnd('/')) }
            reload()
            message = "Registered ${name.trim()}."
            back()
        }
        return errors
    }

    fun deleteProject(p: Project) {
        analyses.filter { it.projectId == p.id }.forEach { jobs.remove(it.id)?.cancel(); results.remove(it.id); runs.remove(it.id) }
        evaluations.remove(p.id)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.deleteProject(p.id) }
            reload()
            message = "Deleted ${p.name} and its analysis history."
        }
    }

    private suspend fun reload() {
        val (p, a) = withContext(Dispatchers.IO) { store.projects() to store.analyses() }
        projects = p; analyses = a
    }

    // ------------------------------------------------------------- analysis jobs (FR-08)

    fun startAnalysis(projectId: Long, base: String, target: String, method: Method, retryOf: Long? = null) {
        val p = project(projectId) ?: return
        val repo = repo(p)
        viewModelScope.launch {
            var rec = AnalysisRecord(0, projectId, base, target, method, JobStatus.QUEUED, STAGES[0], System.currentTimeMillis(), null, null, retryOf,
                listOf("Queued analysis of $base..$target with ${method.version}"))
            val id = withContext(Dispatchers.IO) { store.insertAnalysis(rec) }
            rec = rec.copy(id = id)
            reload()
            if (screen is Screen.NewAnalysis || screen is Screen.Analysis) replace(Screen.Analysis(id)) else open(Screen.Analysis(id))

            suspend fun update(r: AnalysisRecord) {
                rec = r
                analyses = analyses.map { if (it.id == r.id) r else it }
                withContext(Dispatchers.IO) { store.updateAnalysis(r) }
            }
            suspend fun stage(name: String, line: String) {
                update(rec.copy(status = JobStatus.RUNNING, stage = name, log = rec.log + line))
                delay(STAGE_DELAY_MS)
            }

            jobs[id] = launch {
                try {
                    delay(STAGE_DELAY_MS)
                    stage(STAGES[1], "Resolving $base and $target in ${repo.path}")
                    withContext(Dispatchers.Default) { Engine.validate(repo, base, target) }
                    stage(STAGES[2], "Parsing Python sources in both revisions")
                    val result = withContext(Dispatchers.Default) { Engine.analyze(repo, base, target, method) }
                    stage(STAGES[3], "${result.fileChanges.size} files changed, ${result.fnChanges.size} functions, ${result.moduleChanges.size} module-level")
                    stage(STAGES[4], "${result.edges.size} edges, ${result.unresolved.size} unresolved calls, ${result.affectedIds.size} affected nodes")
                    stage(STAGES[5], result.coverageNote)
                    stage(STAGES[6], "Ranked ${result.ranking.size} tests with ${method.version}")
                    results[id] = result
                    runs[id] = emptyList()
                    update(rec.copy(status = JobStatus.COMPLETED, stage = "Completed", finishedAt = System.currentTimeMillis(), log = rec.log + "Completed"))
                } catch (e: CancellationException) {
                    withContext(NonCancellable) {
                        update(rec.copy(status = JobStatus.CANCELLED, stage = "Cancelled", finishedAt = System.currentTimeMillis(), log = rec.log + "Cancelled by user"))
                    }
                    throw e
                } catch (e: AnalysisError) {
                    update(rec.copy(status = JobStatus.FAILED, stage = rec.stage, error = e.message, finishedAt = System.currentTimeMillis(), log = rec.log + "Failed: ${e.message}"))
                } catch (e: Exception) {
                    update(rec.copy(status = JobStatus.FAILED, stage = rec.stage, finishedAt = System.currentTimeMillis(),
                        error = "Analysis stopped unexpectedly (${e.javaClass.simpleName}). Retry, and report it if it happens again.",
                        log = rec.log + "Failed: ${e.javaClass.simpleName}"))
                } finally {
                    jobs.remove(id)
                }
            }
        }
    }

    fun cancel(id: Long) { jobs[id]?.cancel() }

    fun isActive(id: Long) = jobs[id]?.isActive == true

    /** A retry always creates a new, distinct run linked to the original. */
    fun retry(rec: AnalysisRecord, swap: Boolean = false) =
        startAnalysis(rec.projectId, if (swap) rec.target else rec.base, if (swap) rec.base else rec.target, rec.method, rec.id)

    // ------------------------------------------------------------- test execution (FR-09)

    fun runTests(analysisId: Long, budgetMs: Int) {
        val rec = record(analysisId) ?: return
        val result = results[analysisId] ?: return
        val repo = project(rec.projectId)?.let(::repo) ?: return
        if (liveRun != null) return
        val order = result.ranking.map { it.test }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            liveRun = LiveRun(analysisId, budgetMs, order.size, emptyList())
            var used = 0
            val done = mutableListOf<TestResult>()
            for ((i, t) in order.withIndex()) {
                val r = Worker.runOne(repo, result.faults, t, i + 1, used, budgetMs)
                if (r.ms > 0) delay((r.ms / RUN_SPEEDUP).toLong())
                used += r.ms
                done += r
                liveRun = LiveRun(analysisId, budgetMs, order.size, done.toList())
            }
            val run = TestRun(0, analysisId, started, System.currentTimeMillis(), budgetMs, done.toList())
            val id = withContext(Dispatchers.IO) { store.saveRun(run) }
            runs[analysisId] = listOf(run.copy(id = id)) + runsFor(analysisId)
            liveRun = null
        }
    }

    companion object {
        val STAGES = listOf("Queued", "Resolving revisions", "Parsing changed files", "Mapping changed functions", "Building dependency graph", "Mapping coverage", "Ranking tests")
        const val STAGE_DELAY_MS = 550L
        const val RUN_SPEEDUP = 2
    }
}
