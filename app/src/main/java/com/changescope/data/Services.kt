package com.changescope.data

import android.content.Context
import com.changescope.ai.AiClient
import com.changescope.analysis.Graphify
import com.changescope.deps.OsvClient
import com.changescope.domain.CodeGraph
import com.changescope.domain.Project
import com.changescope.domain.RepoRef

/** Shared data services for the screens and the background watcher. One instance per process. */
class Services private constructor(context: Context) {
    val app: Context = context.applicationContext
    val store = Store(app)
    val secure = SecureStore(app)
    val prefs = app.getSharedPreferences("delta", Context.MODE_PRIVATE)
    val github = GitHubClient(token = { secure.get(SecureStore.GITHUB_TOKEN) })
    val cache = SnapshotCache(app.filesDir, github)
    val osv = OsvClient()
    val ai = AiClient()
    private val graphCache = LinkedHashMap<String, CodeGraph>(8, 0.75f, true)

    fun ref(p: Project) = RepoRef(p.owner, p.repo)

    /** Graphifies [sha] of [p] from the snapshot cache (downloading once), keeping the few most recent graphs in memory. */
    fun graph(p: Project, sha: String, progress: (Int, Int) -> Unit = { _, _ -> }): CodeGraph {
        val key = "${p.id}:$sha"
        synchronized(graphCache) { graphCache[key] }?.let { return it }
        val snap = cache.load(ref(p), sha)
        val t0 = System.nanoTime()
        val g = Graphify.build(p.fullName, snap) { d, t, _ -> progress(d, t) }
        android.util.Log.d("DELTA", "graphify ${p.fullName}@${sha.take(7)}: ${snap.files.size} files in ${(System.nanoTime() - t0) / 1_000_000} ms")
        synchronized(graphCache) {
            graphCache[key] = g
            while (graphCache.size > GRAPH_CACHE) graphCache.remove(graphCache.keys.first())
        }
        return g
    }

    val signedIn get() = secure.get(SecureStore.GITHUB_TOKEN) != null

    companion object {
        private const val GRAPH_CACHE = 4
        @Volatile private var instance: Services? = null
        fun get(context: Context): Services = instance ?: synchronized(this) { instance ?: Services(context).also { instance = it } }
    }
}
