package com.changescope.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.changescope.domain.AnalysisRecord
import com.changescope.domain.CommitInfo
import com.changescope.domain.JobStatus
import com.changescope.domain.Method
import com.changescope.domain.Project
import com.changescope.insights.ArchRule
import com.changescope.insights.CommitFiles

/**
 * SQLite persistence. Stores connected repositories, their commit lists and analysis runs. Graphs and analysis
 * results are recomputed from cached snapshots because Graphify and Impact are deterministic.
 */
class Store(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE projects (id INTEGER PRIMARY KEY AUTOINCREMENT, owner TEXT NOT NULL, repo TEXT NOT NULL, branch TEXT NOT NULL, " +
                "head_sha TEXT, status TEXT NOT NULL, graphified_at INTEGER, created_at INTEGER NOT NULL, UNIQUE(owner, repo))"
        )
        db.execSQL(
            "CREATE TABLE commits (project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE, idx INTEGER NOT NULL, " +
                "sha TEXT NOT NULL, message TEXT NOT NULL, author TEXT NOT NULL, date TEXT NOT NULL, PRIMARY KEY(project_id, sha))"
        )
        db.execSQL(
            "CREATE TABLE analyses (id INTEGER PRIMARY KEY AUTOINCREMENT, project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE, " +
                "base TEXT NOT NULL, target TEXT NOT NULL, method TEXT NOT NULL, status TEXT NOT NULL, stage TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL, finished_at INTEGER, error TEXT, retry_of INTEGER, log TEXT NOT NULL DEFAULT '')"
        )
        createV3(db)
    }

    /** Version 3: pull-request runs, watching, stars, mined history, CI outcomes and architecture rules. */
    private fun createV3(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE analyses ADD COLUMN pr INTEGER")
        db.execSQL("ALTER TABLE projects ADD COLUMN watch INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE projects ADD COLUMN watch_sha TEXT")
        db.execSQL("CREATE TABLE stars (project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE, node_id TEXT NOT NULL, PRIMARY KEY(project_id, node_id))")
        db.execSQL("CREATE TABLE commit_files (project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE, sha TEXT NOT NULL, paths TEXT NOT NULL, PRIMARY KEY(project_id, sha))")
        db.execSQL("CREATE TABLE ci_outcomes (project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE, sha TEXT NOT NULL, fetched_at INTEGER NOT NULL, jobs TEXT NOT NULL, outcomes TEXT NOT NULL, PRIMARY KEY(project_id, sha))")
        db.execSQL("CREATE TABLE arch_rules (id INTEGER PRIMARY KEY AUTOINCREMENT, project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE, from_prefix TEXT NOT NULL, to_prefix TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion == 2) { createV3(db); return }
        // Version 1 held bundled demo fixtures only; nothing in it maps to connected repositories.
        listOf("test_outcomes", "test_runs", "analyses", "commits", "projects").forEach { db.execSQL("DROP TABLE IF EXISTS $it") }
        onCreate(db)
    }

    // ---------------------------------------------------------------- projects

    fun projects(): List<Project> = readableDatabase.rawQuery(
        "SELECT id, owner, repo, branch, head_sha, status, graphified_at, created_at, watch, watch_sha FROM projects ORDER BY id", null
    ).use { c -> c.map { Project(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.str(4), it.getString(5), it.long(6), it.getLong(7), it.getInt(8) == 1, it.str(9)) } }

    fun setWatch(id: Long, on: Boolean, sha: String?) {
        writableDatabase.update("projects", ContentValues().apply { put("watch", if (on) 1 else 0); put("watch_sha", sha) }, "id = ?", arrayOf(id.toString()))
    }

    // ---------------------------------------------------------------- stars (functions a user watches)

    fun stars(projectId: Long): Set<String> = readableDatabase.rawQuery("SELECT node_id FROM stars WHERE project_id = ?", arrayOf(projectId.toString()))
        .use { c -> c.map { it.getString(0) }.toSet() }

    fun setStar(projectId: Long, nodeId: String, on: Boolean) {
        if (on) writableDatabase.insertWithOnConflict("stars", null, ContentValues().apply { put("project_id", projectId); put("node_id", nodeId) }, SQLiteDatabase.CONFLICT_IGNORE)
        else writableDatabase.delete("stars", "project_id = ? AND node_id = ?", arrayOf(projectId.toString(), nodeId))
    }

    // ---------------------------------------------------------------- mined history (files changed per commit)

    fun commitFiles(projectId: Long): Map<String, List<String>> = readableDatabase.rawQuery("SELECT sha, paths FROM commit_files WHERE project_id = ?", arrayOf(projectId.toString()))
        .use { c -> c.map { it.getString(0) to it.getString(1).split('\n').filter { p -> p.isNotEmpty() } }.toMap() }

    fun putCommitFiles(projectId: Long, sha: String, paths: List<String>) {
        writableDatabase.insertWithOnConflict("commit_files", null, ContentValues().apply { put("project_id", projectId); put("sha", sha); put("paths", paths.joinToString("\n")) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** The project's stored history (oldest first) joined with the mined file lists; commits not mined yet are left out. */
    fun history(projectId: Long): List<CommitFiles> {
        val files = commitFiles(projectId)
        return commits(projectId).mapNotNull { c -> files[c.sha]?.let { CommitFiles(c.sha, c.message, it) } }
    }

    // ---------------------------------------------------------------- CI outcomes (one row per commit; text formats kept simple)

    fun ciOutcomes(projectId: Long): Map<String, Pair<String, String>> = readableDatabase.rawQuery("SELECT sha, jobs, outcomes FROM ci_outcomes WHERE project_id = ?", arrayOf(projectId.toString()))
        .use { c -> c.map { it.getString(0) to (it.getString(1) to it.getString(2)) }.toMap() }

    fun putCiOutcomes(projectId: Long, sha: String, jobs: String, outcomes: String) {
        writableDatabase.insertWithOnConflict("ci_outcomes", null, ContentValues().apply {
            put("project_id", projectId); put("sha", sha); put("fetched_at", System.currentTimeMillis()); put("jobs", jobs); put("outcomes", outcomes)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---------------------------------------------------------------- architecture rules

    fun rules(projectId: Long): List<ArchRule> = readableDatabase.rawQuery("SELECT id, from_prefix, to_prefix FROM arch_rules WHERE project_id = ? ORDER BY id", arrayOf(projectId.toString()))
        .use { c -> c.map { ArchRule(it.getLong(0), it.getString(1), it.getString(2)) } }

    fun addRule(projectId: Long, from: String, to: String) {
        writableDatabase.insertOrThrow("arch_rules", null, ContentValues().apply { put("project_id", projectId); put("from_prefix", from); put("to_prefix", to) })
    }

    fun deleteRule(id: Long) { writableDatabase.delete("arch_rules", "id = ?", arrayOf(id.toString())) }

    fun addProject(owner: String, repo: String, branch: String): Long = writableDatabase.insertOrThrow("projects", null, ContentValues().apply {
        put("owner", owner); put("repo", repo); put("branch", branch); put("status", STATUS_NEW); put("created_at", System.currentTimeMillis())
    })

    fun updateProject(id: Long, status: String, headSha: String? = null, branch: String? = null, graphifiedAt: Long? = null) {
        writableDatabase.update("projects", ContentValues().apply {
            put("status", status)
            headSha?.let { put("head_sha", it) }
            branch?.let { put("branch", it) }
            graphifiedAt?.let { put("graphified_at", it) }
        }, "id = ?", arrayOf(id.toString()))
    }

    fun deleteProject(id: Long) { writableDatabase.delete("projects", "id = ?", arrayOf(id.toString())) }

    // ---------------------------------------------------------------- commits (stored oldest first: idx 0 is the oldest)

    fun replaceCommits(projectId: Long, newestFirst: List<CommitInfo>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("commits", "project_id = ?", arrayOf(projectId.toString()))
            newestFirst.reversed().forEachIndexed { i, c ->
                db.insertOrThrow("commits", null, ContentValues().apply {
                    put("project_id", projectId); put("idx", i); put("sha", c.sha); put("message", c.message); put("author", c.author); put("date", c.date)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun commits(projectId: Long): List<CommitInfo> = readableDatabase.rawQuery(
        "SELECT sha, message, author, date FROM commits WHERE project_id = ? ORDER BY idx", arrayOf(projectId.toString())
    ).use { c -> c.map { CommitInfo(it.getString(0), it.getString(1), it.getString(2), it.getString(3)) } }

    // ---------------------------------------------------------------- analyses

    fun analyses(): List<AnalysisRecord> = readableDatabase.rawQuery(
        "SELECT id, project_id, base, target, method, status, stage, created_at, finished_at, error, retry_of, log, pr FROM analyses ORDER BY id DESC", null
    ).use { c ->
        c.map {
            AnalysisRecord(
                it.getLong(0), it.getLong(1), it.getString(2), it.getString(3),
                runCatching { Method.valueOf(it.getString(4)) }.getOrDefault(Method.COMBINED),
                JobStatus.valueOf(it.getString(5)), it.getString(6), it.getLong(7), it.long(8), it.str(9), it.long(10),
                it.getString(11).split('\n').filter { l -> l.isNotEmpty() },
                if (it.isNull(12)) null else it.getInt(12)
            )
        }
    }

    fun insertAnalysis(r: AnalysisRecord): Long = writableDatabase.insertOrThrow("analyses", null, r.values())

    fun updateAnalysis(r: AnalysisRecord) { writableDatabase.update("analyses", r.values(), "id = ?", arrayOf(r.id.toString())) }

    private fun AnalysisRecord.values() = ContentValues().apply {
        put("project_id", projectId); put("base", base); put("target", target); put("method", method.name)
        put("status", status.name); put("stage", stage); put("created_at", createdAt); put("finished_at", finishedAt)
        put("error", error); put("retry_of", retryOf); put("log", log.joinToString("\n")); put("pr", pr)
    }

    private fun <T> Cursor.map(f: (Cursor) -> T): List<T> {
        val out = mutableListOf<T>()
        while (moveToNext()) out += f(this)
        return out
    }

    private fun Cursor.str(i: Int): String? = if (isNull(i)) null else getString(i)
    private fun Cursor.long(i: Int): Long? = if (isNull(i)) null else getLong(i)

    companion object {
        const val DB_NAME = "delta.db"
        const val DB_VERSION = 3
        const val STATUS_NEW = "new"
        const val STATUS_GRAPHIFYING = "graphifying"
        const val STATUS_READY = "ready"
        const val STATUS_FAILED = "failed"
    }
}
