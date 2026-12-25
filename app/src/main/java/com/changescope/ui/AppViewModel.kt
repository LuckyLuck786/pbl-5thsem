package com.changescope.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.changescope.ai.ExplainPrompt
import com.changescope.analysis.Impact
import com.changescope.analysis.RadialLayout
import com.changescope.analysis.WebLayout
import com.changescope.data.PullInfo
import com.changescope.data.RepoUrl
import com.changescope.data.Services
import com.changescope.data.Store
import com.changescope.domain.AnalysisRecord
import com.changescope.domain.AnalysisResult
import com.changescope.domain.CodeGraph
import com.changescope.domain.CommitInfo
import com.changescope.domain.DeltaError
import com.changescope.domain.JobStatus
import com.changescope.domain.Method
import com.changescope.domain.Project
import com.changescope.domain.RepoRef
import com.changescope.insights.GraphExport
import com.changescope.insights.History
import com.changescope.insights.Risk
import com.changescope.insights.RiskScore
import com.changescope.insights.Timelapse
import com.changescope.insights.TimelapseFrame
import com.changescope.research.HistoryStudy
import com.changescope.research.StudyRow
import com.changescope.ui.account.AccountController
import com.changescope.ui.graph.WebOverlay
import com.changescope.ui.insights.InsightsController
import com.changescope.ui.research.CiController
import com.changescope.watch.WatchHit
import com.changescope.watch.Watcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Home : Screen
    data object Projects : Screen
    data class Compare(val projectId: Long, val base: String? = null, val target: String? = null) : Screen
    data class Analysis(val id: Long) : Screen
    data object History : Screen
    data class Study(val projectId: Long) : Screen
    data class Insights(val projectId: Long) : Screen
    data class Pulls(val projectId: Long) : Screen
    data class Timelapse(val projectId: Long) : Screen
    data class CherryPick(val projectId: Long) : Screen
    data object Settings : Screen
    data object About : Screen
    data object Terms : Screen
    data object Privacy : Screen
}

/** Progress of the on-device Graphify pipeline for one repository. */
data class GraphifyState(val stage: Int, val detail: String, val fraction: Float?, val error: String? = null) {
    val running get() = error == null && stage < GRAPHIFY_STAGES.size
}

val GRAPHIFY_STAGES = listOf("Checking repository", "Reading commit history", "Downloading snapshot", "Parsing source files", "Linking calls and tests", "Weaving the web")

/** A graph ready to draw: the graph plus its spider-web layouts (with and without test nodes). */
class LoadedGraph(val sha: String, val graph: CodeGraph, val layout: WebLayout) {
    private var withTests: WebLayout? = null
    fun layout(includeTests: Boolean): WebLayout = if (!includeTests) layout else withTests ?: RadialLayout.layout(graph, true).also { withTests = it }
}

data class StudyState(val done: Int, val total: Int, val rows: List<StudyRow>, val error: String? = null)

data class PullsState(val loading: Boolean, val pulls: List<PullInfo> = emptyList(), val error: String? = null)

data class TimelapseState(val done: Int, val total: Int, val frames: List<TimelapseFrame> = emptyList(), val error: String? = null) {
    val running get() = error == null && done < total
}

/** An AI explanation of one analysis: the exact prompt (shown before sending), then the answer or an error. */
data class ExplainState(val prompt: String, val running: Boolean = false, val answer: String? = null, val error: String? = null, val provider: String? = null)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val services = Services.get(app)
    private val store = services.store
    private val github = services.github
    private val cache = services.cache
    private val prefs = services.prefs

    val account = AccountController(viewModelScope, services)
    val insights = InsightsController(viewModelScope, services)
    val ci = CiController(viewModelScope, services)
    val cherryPick = com.changescope.ui.cherrypick.CherryPickController(viewModelScope, services)

    var stack by mutableStateOf(listOf<Screen>(Screen.Home)); private set
    var loaded by mutableStateOf(false); private set
    var projects by mutableStateOf(listOf<Project>()); private set
    var analyses by mutableStateOf(listOf<AnalysisRecord>()); private set
    var selectedId by mutableStateOf<Long?>(null); private set
    var message by mutableStateOf<String?>(null)
    /** A view laid over the home web by Insights or the time-lapse; null shows the plain web. */
    var overlay by mutableStateOf<WebOverlay?>(null)

    val graphify = mutableStateMapOf<Long, GraphifyState>()
    val graphs = mutableStateMapOf<Long, LoadedGraph>()
    private val commitLists = mutableStateMapOf<Long, List<CommitInfo>>()
    private val results = mutableStateMapOf<Long, AnalysisResult>()
    private val resultGraphs = mutableStateMapOf<Long, LoadedGraph>()
    private val baseGraphs = mutableStateMapOf<Long, CodeGraph>()
    val studies = mutableStateMapOf<Long, StudyState>()
    val pulls = mutableStateMapOf<Long, PullsState>()
    val timelapses = mutableStateMapOf<Long, TimelapseState>()
    val explanations = mutableStateMapOf<Long, ExplainState>()
    val stars = mutableStateMapOf<Long, Set<String>>()
    var watchCheck by mutableStateOf<String?>(null); private set
    private val jobs = mutableMapOf<Long, Job>()
    private val graphifyJobs = mutableMapOf<Long, Job>()

    val screen: Screen get() = stack.last()
    val selected: Project? get() = projects.firstOrNull { it.id == selectedId }

    init {
        viewModelScope.launch {
            val (p, a) = withContext(Dispatchers.IO) {
                store.analyses().filter { it.status == JobStatus.RUNNING || it.status == JobStatus.QUEUED }.forEach {
                    store.updateAnalysis(it.copy(status = JobStatus.FAILED, error = "The app closed while this analysis was running. Retry to run it again.", finishedAt = System.currentTimeMillis()))
                }
                store.projects().filter { it.status == Store.STATUS_GRAPHIFYING }.forEach { store.updateProject(it.id, Store.STATUS_FAILED) }
                store.projects() to store.analyses()
            }
            projects = p; analyses = a
            selectedId = prefs.getLong(KEY_SELECTED, -1).takeIf { id -> p.any { it.id == id } } ?: p.firstOrNull()?.id
            loaded = true
            selected?.let { openGraph(it) }
            Watcher.schedule(getApplication(), p.any { it.watch })
        }
    }

    // ------------------------------------------------------------- navigation

    fun open(s: Screen) { stack = stack + s }
    fun replace(s: Screen) { stack = stack.dropLast(1) + s }
    fun back(): Boolean = if (stack.size > 1) { stack = stack.dropLast(1); true } else false
    fun home() { stack = listOf(Screen.Home) }

    // ------------------------------------------------------------- lookups

    fun project(id: Long) = projects.firstOrNull { it.id == id }
    fun record(id: Long) = analyses.firstOrNull { it.id == id }
    fun result(id: Long): AnalysisResult? = results[id]
    fun resultGraph(id: Long): LoadedGraph? = resultGraphs[id]
    fun commits(projectId: Long): List<CommitInfo> = commitLists[projectId].orEmpty()
    fun ref(p: Project) = RepoRef(p.owner, p.repo)
    fun latestCompleted(projectId: Long) = analyses.firstOrNull { it.projectId == projectId && it.status == JobStatus.COMPLETED }

    fun select(id: Long) {
        selectedId = id
        overlay = null
        prefs.edit().putLong(KEY_SELECTED, id).apply()
        project(id)?.let { openGraph(it) }
        home()
    }

    // ------------------------------------------------------------- connect and Graphify (FR-01, FR-02, FR-04)

    /** Validates the input and starts Graphify; returns an error message for the input field, or null. */
    fun connect(input: String): String? {
        val ref = when (val r = RepoUrl.parse(input)) {
            is RepoUrl.Result.Error -> return r.message
            is RepoUrl.Result.Ok -> r.ref
        }
        projects.firstOrNull { it.owner.equals(ref.owner, true) && it.repo.equals(ref.name, true) }?.let { select(it.id); return null }
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) { store.addProject(ref.owner, ref.name, "main") }
            reloadProjects()
            selectedId = id
            overlay = null
            prefs.edit().putLong(KEY_SELECTED, id).apply()
            home()
            runGraphify(id)
        }
        return null
    }

    /** Opens the stored graph of a project: rebuilt offline from the cached snapshot, or fetched when missing. */
    fun openGraph(p: Project) {
        loadStars(p.id)
        if (graphs[p.id] != null || graphifyJobs[p.id]?.isActive == true) return
        val head = p.headSha
        if (p.status != Store.STATUS_READY || head == null || !cache.has(ref(p), head)) { runGraphify(p.id); return }
        graphifyJobs[p.id] = viewModelScope.launch {
            try {
                graphify[p.id] = GraphifyState(3, "Rebuilding from the saved snapshot", null)
                commitLists[p.id] = withContext(Dispatchers.IO) { store.commits(p.id) }
                val g = withContext(Dispatchers.Default) { services.graph(p, head) { d, t -> graphify[p.id] = if (d < t) GraphifyState(3, "Parsed $d of $t files", d.toFloat() / t) else GraphifyState(4, "Resolving calls, imports and tests", null) } }
                graphify[p.id] = GraphifyState(5, "Laying out ${g.nodes.size} nodes", null)
                val layout = withContext(Dispatchers.Default) { RadialLayout.layout(g) }
                graphs[p.id] = LoadedGraph(head, g, layout)
                graphify.remove(p.id)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                graphify[p.id] = GraphifyState(3, "", null, errorText(e))
            }
        }
    }

    fun runGraphify(projectId: Long) {
        val p0 = project(projectId) ?: return
        graphifyJobs[projectId]?.cancel()
        graphs.remove(projectId)
        overlay = null
        graphifyJobs[projectId] = viewModelScope.launch {
            val ref = ref(p0)
            try {
                withContext(Dispatchers.IO) { store.updateProject(projectId, Store.STATUS_GRAPHIFYING) }
                graphify[projectId] = GraphifyState(0, "Contacting github.com/${ref.fullName}", null)
                val meta = withContext(Dispatchers.IO) { github.repo(ref) }
                if (meta.isPrivate && !services.signedIn) throw DeltaError("This repository is private. Sign in with GitHub in Settings to read it.", "PRIVATE")
                graphify[projectId] = GraphifyState(1, "Listing recent commits on ${meta.defaultBranch}", null)
                val commits = withContext(Dispatchers.IO) { github.commits(ref, meta.defaultBranch) }
                if (commits.isEmpty()) throw DeltaError("This repository has no commits on ${meta.defaultBranch}.", "EMPTY")
                withContext(Dispatchers.IO) { store.replaceCommits(projectId, commits) }
                commitLists[projectId] = commits.reversed()
                val head = commits.first().sha
                graphify[projectId] = GraphifyState(2, "Downloading ${head.take(7)}", null)
                withContext(Dispatchers.IO) {
                    cache.load(ref, head) { bytes -> graphify[projectId] = GraphifyState(2, "Downloaded ${"%.1f".format(bytes / 1_048_576.0)} MB", null) }
                }
                val project = p0.copy(branch = meta.defaultBranch, headSha = head)
                val g = withContext(Dispatchers.Default) {
                    services.graph(project, head) { d, t ->
                        graphify[projectId] = if (d < t) GraphifyState(3, "Parsed $d of $t files", d.toFloat() / t)
                        else GraphifyState(4, "Resolving calls, imports and tests", null)
                    }
                }
                graphify[projectId] = GraphifyState(5, "Laying out ${g.nodes.size} nodes", null)
                val layout = withContext(Dispatchers.Default) { RadialLayout.layout(g) }
                withContext(Dispatchers.IO) { store.updateProject(projectId, Store.STATUS_READY, head, meta.defaultBranch, System.currentTimeMillis()) }
                reloadProjects()
                graphs[projectId] = LoadedGraph(head, g, layout)
                graphify.remove(projectId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(NonCancellable + Dispatchers.IO) { store.updateProject(projectId, Store.STATUS_FAILED) }
                reloadProjects()
                graphify[projectId] = GraphifyState(graphify[projectId]?.stage ?: 0, "", null, errorText(e))
            }
        }
    }

    fun deleteProject(p: Project) {
        graphifyJobs.remove(p.id)?.cancel()
        analyses.filter { it.projectId == p.id }.forEach { jobs.remove(it.id)?.cancel(); results.remove(it.id); resultGraphs.remove(it.id) }
        graphs.remove(p.id); graphify.remove(p.id); commitLists.remove(p.id); studies.remove(p.id)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.deleteProject(p.id); cache.deleteAll(ref(p)) }
            reloadProjects()
            Watcher.schedule(getApplication(), projects.any { it.watch })
            if (selectedId == p.id) {
                selectedId = projects.firstOrNull()?.id
                overlay = null
                selected?.let { openGraph(it) }
            }
            message = "Removed ${p.fullName} and its saved analyses from this device."
        }
    }

    private suspend fun reloadProjects() {
        val (p, a) = withContext(Dispatchers.IO) { store.projects() to store.analyses() }
        projects = p; analyses = a
    }

    fun ensureCommits(projectId: Long) {
        if (commitLists[projectId] != null) return
        viewModelScope.launch { commitLists[projectId] = withContext(Dispatchers.IO) { store.commits(projectId) } }
    }

    // ------------------------------------------------------------- analysis jobs (FR-08)

    /**
     * Starts a comparison. Commits normally come from the stored history and must be in order; pull requests and
     * notifications ([external]) name commits that may be outside it, so only identity is checked for them.
     */
    fun startAnalysis(projectId: Long, base: String, target: String, method: Method, retryOf: Long? = null, pr: Int? = null, external: Boolean = pr != null) {
        val p = project(projectId) ?: return
        viewModelScope.launch {
            val label = pr?.let { " (pull request #$it)" } ?: ""
            var rec = AnalysisRecord(0, projectId, base, target, method, JobStatus.QUEUED, STAGES[0], System.currentTimeMillis(), null, null, retryOf,
                listOf("Queued ${base.take(7)}..${target.take(7)}$label with ${method.version}"), pr)
            val id = withContext(Dispatchers.IO) { store.insertAnalysis(rec) }
            rec = rec.copy(id = id)
            reloadProjects()
            if (screen is Screen.Compare || screen is Screen.Analysis || screen is Screen.Pulls) replace(Screen.Analysis(id)) else open(Screen.Analysis(id))

            suspend fun update(r: AnalysisRecord) {
                rec = r
                analyses = analyses.map { if (it.id == r.id) r else it }
                withContext(Dispatchers.IO) { store.updateAnalysis(r) }
            }
            suspend fun stage(i: Int, line: String) { update(rec.copy(status = JobStatus.RUNNING, stage = STAGES[i], log = rec.log + line)) }

            jobs[id] = launch {
                try {
                    stage(1, "Resolving ${base.take(7)} and ${target.take(7)} in ${p.fullName}")
                    if (base == target) throw DeltaError("Base and target are the same commit. Pick two different commits.", "SAME_REVISION")
                    if (!external) {
                        val order = commits(projectId).map { it.sha }
                        val bi = order.indexOf(base); val ti = order.indexOf(target)
                        if (bi < 0 || ti < 0) throw DeltaError("One of the commits is no longer in this repository's recent history. Refresh the repository and pick again.", "NOT_FOUND")
                        if (bi > ti) throw DeltaError("Base ${base.take(7)} is newer than target ${target.take(7)}. Swap them so the base comes first.", "ORDER")
                    }
                    stage(2, "Loading snapshots (downloaded once, then reused offline)")
                    withContext(Dispatchers.IO) { cache.load(ref(p), base); cache.load(ref(p), target) }
                    stage(3, "Graphifying both revisions")
                    val bg = withContext(Dispatchers.Default) { services.graph(p, base) }
                    val tg = withContext(Dispatchers.Default) { services.graph(p, target) }
                    stage(4, "Comparing ${bg.stats.functions} and ${tg.stats.functions} functions")
                    val result = withContext(Dispatchers.Default) { Impact.analyze(bg, tg, method) }
                    stage(5, "${result.changedIds.size} changed nodes, ${result.affectedIds.size} affected, ${result.fileChanges.size} files")
                    val layout = withContext(Dispatchers.Default) { RadialLayout.layout(tg) }
                    stage(6, "Ranked ${result.ranking.size} tests with ${method.version}")
                    resultGraphs[id] = LoadedGraph(target, tg, layout)
                    baseGraphs[id] = bg
                    results[id] = result
                    update(rec.copy(status = JobStatus.COMPLETED, stage = "Completed", finishedAt = System.currentTimeMillis(), log = rec.log + "Completed"))
                } catch (e: CancellationException) {
                    withContext(NonCancellable) {
                        update(rec.copy(status = JobStatus.CANCELLED, stage = "Cancelled", finishedAt = System.currentTimeMillis(), log = rec.log + "Cancelled by user"))
                    }
                    throw e
                } catch (e: Exception) {
                    val msg = errorText(e)
                    update(rec.copy(status = JobStatus.FAILED, error = msg, finishedAt = System.currentTimeMillis(), log = rec.log + "Failed: $msg"))
                } finally {
                    jobs.remove(id)
                }
            }
        }
    }

    /** Recomputes a completed analysis from cached snapshots (results are deterministic, so they are not stored). */
    fun ensureResult(id: Long) {
        val rec = record(id) ?: return
        if (rec.status != JobStatus.COMPLETED || id in results || jobs.containsKey(-id)) return
        val p = project(rec.projectId) ?: return
        jobs[-id] = viewModelScope.launch {
            try {
                val bg = withContext(Dispatchers.Default) { services.graph(p, rec.base) }
                val tg = withContext(Dispatchers.Default) { services.graph(p, rec.target) }
                val r = withContext(Dispatchers.Default) { Impact.analyze(bg, tg, rec.method) }
                resultGraphs[id] = LoadedGraph(rec.target, tg, withContext(Dispatchers.Default) { RadialLayout.layout(tg) })
                baseGraphs[id] = bg
                results[id] = r
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                message = errorText(e)
            } finally { jobs.remove(-id) }
        }
    }

    fun cancel(id: Long) { jobs[id]?.cancel() }
    fun isActive(id: Long) = jobs[id]?.isActive == true

    fun retry(rec: AnalysisRecord, swap: Boolean = false) =
        startAnalysis(rec.projectId, if (swap) rec.target else rec.base, if (swap) rec.base else rec.target, rec.method, rec.id, rec.pr)

    /**
     * Change risk of a completed analysis, using mined history for the hotspot factor when available.
     * Null until the stored history is loaded, so every place that shows the score shows the same one.
     */
    fun risk(id: Long): RiskScore? {
        val r = results[id] ?: return null
        val g = resultGraphs[id]?.graph ?: return null
        val rec = record(id) ?: return null
        val history = insights.history[rec.projectId] ?: return null
        return Risk.score(r, g, History.churn(history, g))
    }

    // ------------------------------------------------------------- pull requests

    fun loadPulls(p: Project) {
        if (pulls[p.id]?.loading == true) return
        pulls[p.id] = PullsState(true, pulls[p.id]?.pulls.orEmpty())
        viewModelScope.launch {
            pulls[p.id] = try { PullsState(false, withContext(Dispatchers.IO) { github.pulls(ref(p)) }) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { PullsState(false, error = errorText(e)) }
        }
    }

    /** Compares a pull request's head with the commit it branched from (the merge base), as GitHub's "Files changed" does. */
    fun analyzePull(p: Project, pr: PullInfo, method: Method) {
        viewModelScope.launch {
            try {
                val base = withContext(Dispatchers.IO) { github.mergeBase(ref(p), pr.baseSha, pr.headSha) }
                startAnalysis(p.id, base.sha, pr.headSha, method, pr = pr.number)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { message = errorText(e) }
        }
    }

    // ------------------------------------------------------------- time-lapse

    fun buildTimelapse(p: Project, count: Int) {
        if (timelapses[p.id]?.running == true) return
        val window = commits(p.id).takeLast(count)
        if (window.size < 2) { message = "This repository needs at least two commits for a time-lapse."; return }
        timelapses[p.id] = TimelapseState(0, window.size)
        viewModelScope.launch {
            val graphsIn = mutableListOf<Pair<CommitInfo, CodeGraph>>()
            try {
                window.forEachIndexed { i, c ->
                    graphsIn += c to withContext(Dispatchers.Default) { services.graph(p, c.sha) }
                    timelapses[p.id] = TimelapseState(i + 1, window.size, Timelapse.frames(graphsIn))
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                timelapses[p.id] = TimelapseState(graphsIn.size, window.size, Timelapse.frames(graphsIn), errorText(e))
            }
        }
    }

    // ------------------------------------------------------------- AI explanation (opt-in)

    /** Builds the exact prompt for an analysis so the user can read it before anything is sent. */
    fun prepareExplanation(id: Long) {
        val r = results[id] ?: return
        val tg = resultGraphs[id]?.graph ?: return
        val bg = baseGraphs[id] ?: return
        val p = record(id)?.let { project(it.projectId) } ?: return
        val risk = risk(id) ?: return
        explanations[id] = ExplainState(ExplainPrompt.build(p.fullName, bg, tg, r, risk))
    }

    fun sendExplanation(id: Long) {
        val st = explanations[id] ?: return
        if (!account.consent) { explanations[id] = st.copy(error = "Allow sending code to an AI provider in Settings first."); return }
        val provider = account.provider
        val key = account.key(provider) ?: run { explanations[id] = st.copy(error = "Add a ${provider.label} API key in Settings first."); return }
        explanations[id] = st.copy(running = true, error = null)
        viewModelScope.launch {
            explanations[id] = try {
                val answer = withContext(Dispatchers.IO) { services.ai.explain(provider, account.model(provider), key, st.prompt) }
                st.copy(running = false, answer = answer, provider = "${provider.label}, ${account.model(provider)}")
            } catch (e: CancellationException) { throw e } catch (e: Exception) { st.copy(running = false, error = errorText(e)) }
        }
    }

    // ------------------------------------------------------------- stars and watching

    fun loadStars(projectId: Long) {
        if (stars[projectId] == null) viewModelScope.launch { stars[projectId] = withContext(Dispatchers.IO) { store.stars(projectId) } }
    }

    fun toggleStar(projectId: Long, nodeId: String) {
        val on = nodeId !in stars[projectId].orEmpty()
        stars[projectId] = if (on) stars[projectId].orEmpty() + nodeId else stars[projectId].orEmpty() - nodeId
        viewModelScope.launch(Dispatchers.IO) { store.setStar(projectId, nodeId, on) }
    }

    fun setWatch(p: Project, on: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.setWatch(p.id, on, p.headSha) }
            reloadProjects()
            Watcher.schedule(getApplication(), projects.any { it.watch })
            message = if (on) "Watching ${p.fullName}. DELTA checks every 30 minutes and notifies you when a new commit hits a starred function."
            else "Stopped watching ${p.fullName}."
        }
    }

    fun checkWatchNow() {
        watchCheck = "Checking..."
        viewModelScope.launch {
            watchCheck = try {
                val hits: List<WatchHit> = withContext(Dispatchers.IO) { Watcher.check(getApplication(), notify = true) }
                reloadProjects()
                if (hits.isEmpty()) "No new commit hit a starred function." else hits.joinToString("\n") { h ->
                    "${h.project.fullName} ${h.from.take(7)}..${h.to.take(7)}: ${(h.changed + h.affected).joinToString { it.substringAfter("::") }}"
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { errorText(e) }
        }
    }

    // ------------------------------------------------------------- export

    /** Writes the graph as node-link JSON to the app cache and returns the file for sharing. */
    suspend fun exportJson(p: Project): File = withContext(Dispatchers.IO) {
        val g = graphs[p.id]?.graph ?: throw DeltaError("Open the repository's web first.", "NO_GRAPH")
        File(services.app.cacheDir, "exports").apply { mkdirs() }.resolve("${p.repo}-${g.sha.take(7)}.graph.json").apply { writeText(GraphExport.json(g)) }
    }

    /** Draws the web (with the current overlay) to a PNG in the app cache and returns the file for sharing. */
    suspend fun exportPng(p: Project): File = withContext(Dispatchers.Default) {
        val lg = graphs[p.id] ?: throw DeltaError("Open the repository's web first.", "NO_GRAPH")
        val bmp = com.changescope.ui.graph.WebImage.render(lg.graph, lg.layout, overlay)
        File(services.app.cacheDir, "exports").apply { mkdirs() }.resolve("${p.repo}-${lg.sha.take(7)}.png").apply {
            outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
    }

    fun exportFailed(e: Exception) { message = errorText(e) }

    // ------------------------------------------------------------- research study

    fun runStudy(projectId: Long, pairs: Int) {
        val p = project(projectId) ?: return
        val commits = commits(projectId)
        if (commits.size < 2) { message = "This repository needs at least two commits for a study."; return }
        val window = commits.takeLast(pairs + 1)
        viewModelScope.launch {
            val rows = mutableListOf<StudyRow>()
            studies[projectId] = StudyState(0, window.size - 1, emptyList())
            try {
                for (i in 1 until window.size) {
                    val bg = withContext(Dispatchers.Default) { services.graph(p, window[i - 1].sha) }
                    val tg = withContext(Dispatchers.Default) { services.graph(p, window[i].sha) }
                    rows += withContext(Dispatchers.Default) { HistoryStudy.run(listOf(Triple(window[i], bg, tg))) }
                    studies[projectId] = StudyState(i, window.size - 1, rows.toList())
                    delay(1)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                studies[projectId] = StudyState(rows.size, window.size - 1, rows.toList(), errorText(e))
            }
        }
    }

    fun errorText(e: Exception) = (e as? DeltaError)?.message
        ?: "Something went wrong (${e.javaClass.simpleName}). Retry, and report it if it happens again."

    companion object {
        val STAGES = listOf("Queued", "Resolving revisions", "Loading snapshots", "Graphifying revisions", "Comparing revisions", "Tracing impact", "Ranking tests")
        private const val KEY_SELECTED = "selected_project"
    }
}
