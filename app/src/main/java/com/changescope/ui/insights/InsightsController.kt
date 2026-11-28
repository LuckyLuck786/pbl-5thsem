package com.changescope.ui.insights

import androidx.compose.runtime.mutableStateMapOf
import com.changescope.data.Services
import com.changescope.deps.Dependencies
import com.changescope.deps.Dependency
import com.changescope.deps.VulnReach
import com.changescope.domain.CodeGraph
import com.changescope.domain.DeltaError
import com.changescope.domain.Project
import com.changescope.insights.ArchRule
import com.changescope.insights.CommitFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MiningState(val done: Int, val total: Int, val running: Boolean, val error: String? = null)

data class VulnState(val running: Boolean, val deps: List<Dependency> = emptyList(), val results: List<VulnReach> = emptyList(), val checkedAt: Long? = null, val error: String? = null)

/** History mining (files per commit), dependency vulnerability checks and architecture rules for one repository at a time. */
class InsightsController(private val scope: CoroutineScope, private val s: Services) {
    val mining = mutableStateMapOf<Long, MiningState>()
    val history = mutableStateMapOf<Long, List<CommitFiles>>()
    val vulns = mutableStateMapOf<Long, VulnState>()
    val rules = mutableStateMapOf<Long, List<ArchRule>>()

    fun load(projectId: Long) {
        scope.launch {
            val (h, r) = withContext(Dispatchers.IO) { s.store.history(projectId) to s.store.rules(projectId) }
            history[projectId] = h; rules[projectId] = r
        }
    }

    /** Reads the changed files of up to [limit] recent commits (one GitHub request each, skipping commits already mined). */
    fun mine(p: Project, limit: Int) {
        if (mining[p.id]?.running == true) return
        scope.launch {
            val commits = withContext(Dispatchers.IO) { s.store.commits(p.id) }.takeLast(limit)
            val known = withContext(Dispatchers.IO) { s.store.commitFiles(p.id) }.keys
            val todo = commits.filter { it.sha !in known }
            mining[p.id] = MiningState(0, todo.size, true)
            try {
                todo.forEachIndexed { i, c ->
                    val files = withContext(Dispatchers.IO) { s.github.commitFiles(s.ref(p), c.sha) }
                    withContext(Dispatchers.IO) { s.store.putCommitFiles(p.id, c.sha, files) }
                    mining[p.id] = MiningState(i + 1, todo.size, true)
                }
                mining[p.id] = MiningState(todo.size, todo.size, false)
            } catch (e: CancellationException) { throw e } catch (e: DeltaError) {
                mining[p.id] = (mining[p.id] ?: MiningState(0, todo.size, false)).copy(running = false, error = e.message)
            }
            history[p.id] = withContext(Dispatchers.IO) { s.store.history(p.id) }
        }
    }

    /** Looks up every versioned dependency in OSV.dev and maps the vulnerable ones to the code that imports them. */
    fun checkVulns(p: Project, g: CodeGraph) {
        if (vulns[p.id]?.running == true) return
        scope.launch {
            val deps = withContext(Dispatchers.Default) { Dependencies.parse(s.cache.load(s.ref(p), g.sha).extras) }
            vulns[p.id] = VulnState(true, deps)
            try {
                val ids = withContext(Dispatchers.IO) { s.osv.query(deps) }
                val details = HashMap<String, com.changescope.deps.Vuln>()
                val results = deps.zip(ids).filter { it.second.isNotEmpty() }.map { (d, vs) ->
                    val vl = vs.take(MAX_DETAILS_PER_DEP).map { id -> details.getOrPut(id) { withContext(Dispatchers.IO) { s.osv.details(id) } } }
                    val (files, fns) = withContext(Dispatchers.Default) { Dependencies.reach(d, g) }
                    VulnReach(d, vl, files, fns)
                }.sortedWith(compareByDescending<VulnReach> { it.functions.size }.thenByDescending { it.vulns.size })
                vulns[p.id] = VulnState(false, deps, results, System.currentTimeMillis())
            } catch (e: CancellationException) { throw e } catch (e: DeltaError) {
                vulns[p.id] = VulnState(false, deps, error = e.message)
            }
        }
    }

    fun addRule(projectId: Long, from: String, to: String) {
        scope.launch {
            withContext(Dispatchers.IO) { s.store.addRule(projectId, from.trim().trim('/'), to.trim().trim('/')) }
            rules[projectId] = withContext(Dispatchers.IO) { s.store.rules(projectId) }
        }
    }

    fun deleteRule(projectId: Long, id: Long) {
        scope.launch {
            withContext(Dispatchers.IO) { s.store.deleteRule(id) }
            rules[projectId] = withContext(Dispatchers.IO) { s.store.rules(projectId) }
        }
    }

    companion object { private const val MAX_DETAILS_PER_DEP = 5 }
}
