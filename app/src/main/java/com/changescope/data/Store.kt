package com.changescope.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.changescope.domain.AnalysisRecord
import com.changescope.domain.JobStatus
import com.changescope.domain.Method
import com.changescope.domain.Outcome
import com.changescope.domain.Project
import com.changescope.domain.TestResult
import com.changescope.domain.TestRun

/**
 * SQLite persistence (PRD section 9). Only inputs and outcomes are stored; analysis results are
 * recomputed on demand because the engine is deterministic for a given revision pair and method.
 */
class Store(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE projects (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, path TEXT NOT NULL UNIQUE, created_at INTEGER NOT NULL)")
        db.execSQL(
            "CREATE TABLE analyses (id INTEGER PRIMARY KEY AUTOINCREMENT, project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE, " +
                "base TEXT NOT NULL, target TEXT NOT NULL, method TEXT NOT NULL, status TEXT NOT NULL, stage TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL, finished_at INTEGER, error TEXT, retry_of INTEGER, log TEXT NOT NULL DEFAULT '')"
        )
        db.execSQL(
            "CREATE TABLE test_runs (id INTEGER PRIMARY KEY AUTOINCREMENT, analysis_id INTEGER NOT NULL REFERENCES analyses(id) ON DELETE CASCADE, " +
                "started_at INTEGER NOT NULL, finished_at INTEGER, budget_ms INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE test_outcomes (run_id INTEGER NOT NULL REFERENCES test_runs(id) ON DELETE CASCADE, position INTEGER NOT NULL, " +
                "test_id TEXT NOT NULL, outcome TEXT NOT NULL, ms INTEGER NOT NULL, detail TEXT NOT NULL)"
        )
        // Seed the primary demo repository so the walkthrough works on a fresh install.
        val demo = Fixtures.approved.first()
        db.insert("projects", null, ContentValues().apply {
            put("name", demo.defaultName); put("path", demo.path); put("created_at", System.currentTimeMillis())
        })
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        listOf("test_outcomes", "test_runs", "analyses", "projects").forEach { db.execSQL("DROP TABLE IF EXISTS $it") }
        onCreate(db)
    }

    fun projects(): List<Project> = readableDatabase.rawQuery("SELECT id, name, path, created_at FROM projects ORDER BY id", null).use { c ->
        c.map { Project(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3)) }
    }

    fun addProject(name: String, path: String): Long = writableDatabase.insertOrThrow("projects", null, ContentValues().apply {
        put("name", name); put("path", path); put("created_at", System.currentTimeMillis())
    })

    fun deleteProject(id: Long) { writableDatabase.delete("projects", "id = ?", arrayOf(id.toString())) }

    fun analyses(): List<AnalysisRecord> = readableDatabase.rawQuery(
        "SELECT id, project_id, base, target, method, status, stage, created_at, finished_at, error, retry_of, log FROM analyses ORDER BY id DESC", null
    ).use { c ->
        c.map {
            AnalysisRecord(
                it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), Method.valueOf(it.getString(4)),
                JobStatus.valueOf(it.getString(5)), it.getString(6), it.getLong(7),
                if (it.isNull(8)) null else it.getLong(8), if (it.isNull(9)) null else it.getString(9),
                if (it.isNull(10)) null else it.getLong(10), it.getString(11).split('\n').filter { l -> l.isNotEmpty() }
            )
        }
    }

    fun insertAnalysis(r: AnalysisRecord): Long = writableDatabase.insertOrThrow("analyses", null, r.values())

    fun updateAnalysis(r: AnalysisRecord) { writableDatabase.update("analyses", r.values(), "id = ?", arrayOf(r.id.toString())) }

    fun runs(analysisId: Long, testsById: Map<String, com.changescope.domain.TestCase>): List<TestRun> {
        val db = readableDatabase
        return db.rawQuery("SELECT id, started_at, finished_at, budget_ms FROM test_runs WHERE analysis_id = ? ORDER BY id DESC", arrayOf(analysisId.toString())).use { c ->
            c.map { row ->
                val runId = row.getLong(0)
                val results = db.rawQuery("SELECT position, test_id, outcome, ms, detail FROM test_outcomes WHERE run_id = ? ORDER BY position", arrayOf(runId.toString())).use { o ->
                    o.map { r ->
                        testsById[r.getString(1)]?.let { t -> TestResult(r.getInt(0), t, Outcome.valueOf(r.getString(2)), r.getInt(3), r.getString(4)) }
                    }.filterNotNull()
                }
                TestRun(runId, analysisId, row.getLong(1), if (row.isNull(2)) null else row.getLong(2), row.getInt(3), results)
            }
        }
    }

    fun saveRun(run: TestRun): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val id = db.insertOrThrow("test_runs", null, ContentValues().apply {
                put("analysis_id", run.analysisId); put("started_at", run.startedAt); put("finished_at", run.finishedAt); put("budget_ms", run.budgetMs)
            })
            run.results.forEach { r ->
                db.insertOrThrow("test_outcomes", null, ContentValues().apply {
                    put("run_id", id); put("position", r.position); put("test_id", r.test.id)
                    put("outcome", r.outcome.name); put("ms", r.ms); put("detail", r.detail)
                })
            }
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    private fun AnalysisRecord.values() = ContentValues().apply {
        put("project_id", projectId); put("base", base); put("target", target); put("method", method.name)
        put("status", status.name); put("stage", stage); put("created_at", createdAt); put("finished_at", finishedAt)
        put("error", error); put("retry_of", retryOf); put("log", log.joinToString("\n"))
    }

    private fun <T> Cursor.map(f: (Cursor) -> T): List<T> {
        val out = mutableListOf<T>()
        while (moveToNext()) out += f(this)
        return out
    }

    companion object {
        const val DB_NAME = "changescope.db"
        const val DB_VERSION = 1
    }
}
