package com.changescope.analysis

import com.changescope.domain.AnalysisRecord
import com.changescope.domain.AnalysisResult
import com.changescope.domain.Project
import com.changescope.domain.TestRun
import org.json.JSONArray
import org.json.JSONObject

/** Report export (FR-10): revisions, method version, changes, ranked tests, evidence and limitations. */
object Report {
    val LIMITATIONS = listOf(
        "Supported Python subset only: top-level functions, class methods, plain imports. Decorators, nested functions and dynamic dispatch are not resolved.",
        "Unresolved calls are listed, not guessed. Impact through them is not traced.",
        "Missing or stale coverage is never proof of no impact.",
        "Scores are heuristic rankings, not failure probabilities.",
        "Test outcomes come from a simulated worker over controlled faults, not real executions."
    )

    fun markdown(project: Project, rec: AnalysisRecord, r: AnalysisResult, run: TestRun?) = buildString {
        appendLine("# ChangeScope report: analysis #${rec.id}")
        appendLine()
        appendLine("| Field | Value |")
        appendLine("|---|---|")
        appendLine("| Project | ${project.name} (`${project.path}`) |")
        appendLine("| Base | `${r.baseHash}` |")
        appendLine("| Target | `${r.targetHash}` |")
        appendLine("| Method | ${r.method.label}, ${r.method.version} |")
        appendLine("| Score type | ${Engine.SCORE_TYPE} |")
        appendLine("| Coverage | ${r.coverageNote} |")
        appendLine()
        appendLine("Predictions are advisory: affected does not mean broken.")
        appendLine()
        appendLine("## File changes")
        r.fileChanges.forEach { f ->
            appendLine("- ${f.kind}: `${f.path}`${f.oldPath?.let { " (from `$it`)" } ?: ""} +${f.added} -${f.removed}")
        }
        appendLine()
        appendLine("## Function changes")
        r.fnChanges.forEach { appendLine("- ${it.kind}: `${it.id}`") }
        r.moduleChanges.forEach { appendLine("- MODULE-LEVEL: `${it.file}` lines ${it.lines.joinToString()} ${if (it.names.isEmpty()) "" else "(${it.names.joinToString()})"}") }
        appendLine()
        appendLine("## Potentially affected code")
        if (r.affectedIds.isEmpty()) appendLine("- none")
        r.affectedIds.forEach { appendLine("- `$it` (distance ${r.dist[it]})") }
        appendLine()
        appendLine("## Ranked tests")
        appendLine("| # | Test | Score | Coverage | Evidence |")
        appendLine("|---|---|---|---|---|")
        r.ranking.forEach { appendLine("| ${it.rank} | `${it.test.id}` | ${"%.2f".format(it.score)} | ${it.coverage.label} | ${it.evidence} |") }
        appendLine()
        appendLine("## Unresolved calls")
        if (r.unresolved.isEmpty()) appendLine("- none")
        r.unresolved.forEach { appendLine("- `${it.src}` -> `${it.dst}()`: ${it.note}") }
        if (run != null) {
            appendLine()
            appendLine("## Test run #${run.id} (simulated worker, budget ${run.budgetMs} ms)")
            run.results.forEach { appendLine("${it.position}. `${it.test.name}` ${it.outcome} ${it.ms} ms ${it.detail}") }
        }
        appendLine()
        appendLine("## Limitations")
        LIMITATIONS.forEach { appendLine("- $it") }
    }

    fun json(project: Project, rec: AnalysisRecord, r: AnalysisResult): String = JSONObject().apply {
        put("analysis_id", rec.id)
        put("project", JSONObject().put("name", project.name).put("path", project.path))
        put("base_hash", r.baseHash)
        put("target_hash", r.targetHash)
        put("method", r.method.label)
        put("method_version", r.method.version)
        put("score_type", Engine.SCORE_TYPE)
        put("file_changes", JSONArray(r.fileChanges.map {
            JSONObject().put("path", it.path).put("kind", it.kind.name).put("old_path", it.oldPath ?: JSONObject.NULL)
                .put("added", it.added).put("removed", it.removed)
        }))
        put("function_changes", JSONArray(r.fnChanges.map { JSONObject().put("id", it.id).put("kind", it.kind.name) }))
        put("module_changes", JSONArray(r.moduleChanges.map { JSONObject().put("file", it.file).put("lines", JSONArray(it.lines)) }))
        put("ranking", JSONArray(r.ranking.map {
            JSONObject().put("rank", it.rank).put("test", it.test.id).put("score", it.score)
                .put("coverage", it.coverage.name).put("evidence", it.evidence).put("path", JSONArray(it.path))
        }))
        put("unresolved_calls", JSONArray(r.unresolved.map { JSONObject().put("caller", it.src).put("call", it.dst).put("note", it.note) }))
        put("limitations", JSONArray(LIMITATIONS))
    }.toString(2)
}
