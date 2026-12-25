package com.changescope.ui.cherrypick

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.changescope.analysis.Graphify
import com.changescope.analysis.RadialLayout
import com.changescope.cherrypick.BranchHistory
import com.changescope.cherrypick.HistoryBuilder
import com.changescope.cherrypick.PickReport
import com.changescope.cherrypick.PickSimulator
import com.changescope.data.BranchInfo
import com.changescope.data.Comparison
import com.changescope.data.Services
import com.changescope.domain.CodeGraph
import com.changescope.domain.DeltaError
import com.changescope.domain.Project
import com.changescope.domain.Snapshot
import com.changescope.ui.LoadedGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The branch being analysed: its history, the target's snapshot and graph, and which commits the target already has. */
class AnalysedBranch(
    val target: String,
    val source: String,
    val comparison: Comparison,
    val history: BranchHistory,
    val targetSnapshot: Snapshot,
    val targetGraph: CodeGraph,
    val applied: Set<Int>,
    /** Commits on the source branch older than the analysed window, treated as part of the base. */
    val skippedOlder: Int
)

/**
 * Cherry-pick check for one repository: choose the target and source branches, analyse the commits the target lacks,
 * pick commits, and replay them onto the target to see what else they need and what will conflict.
 */
class CherryPickController(private val scope: CoroutineScope, private val s: Services) {
    var projectId by mutableStateOf<Long?>(null); private set
    var branches by mutableStateOf<List<BranchInfo>>(emptyList()); private set
    var branchesLoading by mutableStateOf(false); private set
    var target by mutableStateOf<String?>(null)
    var source by mutableStateOf<String?>(null)
    var comparison by mutableStateOf<Comparison?>(null); private set
    var comparing by mutableStateOf(false); private set
    var analysed by mutableStateOf<AnalysedBranch?>(null); private set
    var progress by mutableStateOf<Pair<Int, Int>?>(null); private set
    var step by mutableStateOf<String?>(null); private set
    var picks by mutableStateOf<Set<Int>>(emptySet()); private set
    var report by mutableStateOf<PickReport?>(null); private set
    var reportGraph by mutableStateOf<LoadedGraph?>(null); private set
    var checking by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    private var job: Job? = null

    val busy get() = branchesLoading || comparing || progress != null || checking

    fun open(p: Project) {
        if (projectId == p.id && branches.isNotEmpty()) return
        reset(); projectId = p.id
        branchesLoading = true
        job = scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { s.github.branches(s.ref(p)) }
                branches = list.sortedWith(compareBy({ it.name != p.branch }, { it.name }))
                target = list.firstOrNull { it.name == p.branch }?.name ?: list.firstOrNull()?.name
                source = list.firstOrNull { it.name != target }?.name
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = text(e) } finally { branchesLoading = false }
        }
    }

    private fun reset() {
        job?.cancel()
        branches = emptyList(); target = null; source = null
        clearComparison()
        error = null
    }

    private fun clearComparison() {
        comparison = null; analysed = null; picks = emptySet(); report = null; reportGraph = null; progress = null; step = null
    }

    /** Choosing the branch already on the other side swaps the two. */
    fun chooseTarget(name: String) { if (target != name) { if (source == name) source = target; target = name; clearComparison() } }
    fun chooseSource(name: String) { if (source != name) { if (target == name) target = source; source = name; clearComparison() } }

    /**
     * Snapshots [analyse] still has to download: the target, the branch point, every commit in the window, and the
     * first parent of each commit that does not follow the one before it. Cached snapshots are not counted.
     */
    fun downloadsNeeded(p: Project): Int {
        val c = comparison ?: return 0
        val window = c.commits.takeLast(MAX_COMMITS)
        if (window.isEmpty()) return 0
        val base = window.first().parents.firstOrNull() ?: c.mergeBase
        val shas = linkedSetOf(base)
        branches.firstOrNull { it.name == target }?.sha?.let { shas += it }
        var prev = base
        for (commit in window) {
            commit.parents.firstOrNull()?.takeIf { it != prev }?.let { shas += it }
            shas += commit.sha
            prev = commit.sha
        }
        return shas.count { !s.cache.has(s.ref(p), it) }
    }

    fun compare(p: Project) {
        val t = target ?: return
        val src = source ?: return
        if (t == src) { error = "Pick two different branches: the commits come from one and are applied onto the other."; return }
        clearComparison(); error = null; comparing = true
        job = scope.launch {
            try {
                val c = withContext(Dispatchers.IO) { s.github.compare(s.ref(p), t, src) }
                comparison = c
                if (c.commits.isEmpty()) error = "$t already has every commit of $src."
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = text(e) } finally { comparing = false }
        }
    }

    /** Downloads the target and every commit in the window (once; snapshots are cached) and walks the branch. */
    fun analyse(p: Project) {
        val c = comparison ?: return
        val t = target ?: return
        val src = source ?: return
        val window = c.commits.takeLast(MAX_COMMITS)
        val skippedOlder = c.aheadBy - window.size
        error = null
        job = scope.launch {
            try {
                val total = window.size + 2
                progress = 0 to total
                step = "Downloading $t"
                val targetSha = branches.firstOrNull { it.name == t }?.sha ?: withContext(Dispatchers.IO) { s.github.commit(s.ref(p), t).sha }
                val targetSnap = withContext(Dispatchers.IO) { s.cache.load(s.ref(p), targetSha, allText = true) }
                progress = 1 to total
                val baseSha = window.first().parents.firstOrNull() ?: c.mergeBase
                step = "Downloading the branch point ${baseSha.take(7)}"
                val baseSnap = withContext(Dispatchers.IO) { s.cache.load(s.ref(p), baseSha, allText = true) }
                val builder = withContext(Dispatchers.Default) { HistoryBuilder(p.fullName, baseSnap, targetSnap) }
                progress = 2 to total
                window.forEachIndexed { i, commit ->
                    step = "Commit ${i + 1} of ${window.size}: ${commit.short} ${commit.message.take(40)}"
                    val snap = withContext(Dispatchers.IO) { s.cache.load(s.ref(p), commit.sha, allText = true) }
                    withContext(Dispatchers.Default) { builder.add(commit, snap) { sha -> s.cache.load(s.ref(p), sha, allText = true) } }
                    progress = i + 3 to total
                }
                step = "Graphifying $t"
                val (history, targetGraph, applied) = withContext(Dispatchers.Default) {
                    val h = builder.build()
                    Triple(h, Graphify.build(p.fullName, targetSnap), PickSimulator.applied(h, targetSnap))
                }
                analysed = AnalysedBranch(t, src, c, history, targetSnap, targetGraph, applied, skippedOlder)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = text(e) } finally { progress = null; step = null }
        }
    }

    fun toggle(i: Int) {
        val a = analysed ?: return
        if (i in a.applied) return
        picks = if (i in picks) picks - i else picks + i
        report = null; reportGraph = null
    }

    fun clearPicks() { picks = emptySet(); report = null; reportGraph = null }

    /** Adds the commits the last check found necessary to the selection. */
    fun pickPlan() { report?.let { r -> picks = r.plan.toSet() } }

    fun check() {
        val a = analysed ?: return
        if (picks.isEmpty()) return
        checking = true; error = null; report = null; reportGraph = null
        job = scope.launch {
            try {
                val r = withContext(Dispatchers.Default) { PickSimulator.plan(a.history, a.targetSnapshot, a.targetGraph, picks) { msg -> step = msg } }
                report = r
                r.graph?.let { g -> reportGraph = withContext(Dispatchers.Default) { LoadedGraph("cherry-pick", g, RadialLayout.layout(g)) } }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = text(e) } finally { checking = false; step = null }
        }
    }

    fun cancel() { job?.cancel(); progress = null; step = null; checking = false; comparing = false }

    private fun text(e: Exception) = (e as? DeltaError)?.message ?: "Something went wrong (${e.javaClass.simpleName})."

    companion object { const val MAX_COMMITS = 50 }
}
