package com.changescope.analysis

import com.changescope.domain.AnalysisRecord
import com.changescope.domain.AnalysisResult
import com.changescope.domain.Project
import com.changescope.insights.Risk
import com.changescope.insights.RiskScore
import com.changescope.insights.TestGap
import org.json.JSONArray
import org.json.JSONObject

/** Report export (FR-10): revisions, method version, changes, ranked tests, evidence and limitations. */
object Report {
    const val SCORE_TYPE = "Heuristic score (not a failure probability)"
    private val REGEX_SPECIAL = Regex("""[.*+?^${'$'}{}()|\[\]\\]""")
    val LIMITATIONS = listOf(
        "Parsers cover Python, TypeScript/JavaScript, Java, Kotlin and Go without a full compiler. Dynamic dispatch and runtime-generated calls are not traced; framework routes are matched to requests by path.",
        "Test links are static (calls a test reaches within ${Graphify.TEST_LINK_DEPTH} hops), not measured coverage.",
        "A test with no link is missing data, never proof of no impact.",
        "Scores are heuristic rankings, not failure probabilities.",
        "Only the most recent 100 commits of the default branch are listed."
    )

    fun markdown(project: Project, rec: AnalysisRecord, r: AnalysisResult, risk: RiskScore? = null, gaps: List<TestGap> = emptyList()) = buildString {
        appendLine("# DELTA report: analysis #${rec.id}")
        appendLine()
        appendLine("| Field | Value |")
        appendLine("|---|---|")
        appendLine("| Repository | ${project.fullName} (${project.branch}) |")
        appendLine("| Base | `${r.baseSha}` |")
        appendLine("| Target | `${r.targetSha}` |")
        appendLine("| Method | ${r.method.label}, ${r.method.version} |")
        appendLine("| Score type | $SCORE_TYPE |")
        rec.pr?.let { appendLine("| Pull request | #$it |") }
        risk?.let { appendLine("| Change risk | ${"%.2f".format(it.value)} (${it.level.name.lowercase()}, ${Risk.VERSION}) |") }
        appendLine()
        appendLine("Predictions are advisory: affected does not mean broken.")
        appendLine()
        appendLine("## File changes (${r.fileChanges.size})")
        r.fileChanges.forEach { f -> appendLine("- ${f.kind}: `${f.path}`${f.oldPath?.let { " (from `$it`)" } ?: ""} +${f.added} -${f.removed}") }
        appendLine()
        appendLine("## Changed code (${r.changes.size})")
        r.changes.forEach { c -> appendLine("- ${c.kind}: `${c.id}`${if (c.names.isNotEmpty()) " (${c.names.joinToString()})" else ""}") }
        appendLine()
        appendLine("## Potentially affected (${r.affectedIds.size})")
        r.affectedIds.forEach { appendLine("- `$it` (distance ${r.dist[it]})") }
        appendLine()
        risk?.let { rs ->
            appendLine("## Change risk")
            rs.factors.forEach { appendLine("- ${it.name} (weight ${it.weight}): ${"%.2f".format(it.value)}, ${it.detail}") }
            appendLine()
        }
        if (gaps.isNotEmpty()) {
            appendLine("## Test gaps: changed or affected code no test reaches (${gaps.size})")
            gaps.forEach { appendLine("- `${it.id}`${if (it.changed) " (changed)" else ""}, used by ${it.fanIn}") }
            appendLine()
        }
        appendLine("## Ranked tests")
        appendLine("| # | Test | Score | Link | Evidence |")
        appendLine("|---|---|---|---|---|")
        r.ranking.forEach { appendLine("| ${it.rank} | `${it.test.id}` | ${"%.2f".format(it.score)} | ${it.coverage.label} | ${it.evidence} |") }
        appendLine()
        appendLine("## Limitations")
        LIMITATIONS.forEach { appendLine("- $it") }
    }

    fun json(project: Project, rec: AnalysisRecord, r: AnalysisResult, risk: RiskScore? = null, gaps: List<TestGap> = emptyList()): String = JSONObject().apply {
        put("analysis_id", rec.id)
        put("repository", project.fullName)
        put("branch", project.branch)
        put("base_sha", r.baseSha)
        put("target_sha", r.targetSha)
        put("method", r.method.label)
        put("method_version", r.method.version)
        put("score_type", SCORE_TYPE)
        put("file_changes", JSONArray(r.fileChanges.map {
            JSONObject().put("path", it.path).put("kind", it.kind.name).put("old_path", it.oldPath ?: JSONObject.NULL).put("added", it.added).put("removed", it.removed)
        }))
        put("changes", JSONArray(r.changes.map { JSONObject().put("id", it.id).put("kind", it.kind.name).put("names", JSONArray(it.names)) }))
        put("affected", JSONArray(r.affectedIds.map { JSONObject().put("id", it).put("distance", r.dist[it]) }))
        put("ranking", JSONArray(r.ranking.map {
            JSONObject().put("rank", it.rank).put("test", it.test.id).put("score", it.score).put("link", it.coverage.name)
                .put("evidence", it.evidence).put("path", JSONArray(it.path))
        }))
        rec.pr?.let { put("pull_request", it) }
        risk?.let { rs ->
            put("risk", JSONObject().put("value", rs.value).put("level", rs.level.name).put("version", Risk.VERSION)
                .put("factors", JSONArray(rs.factors.map { JSONObject().put("name", it.name).put("value", it.value).put("weight", it.weight).put("detail", it.detail) })))
        }
        put("test_gaps", JSONArray(gaps.map { JSONObject().put("id", it.id).put("changed", it.changed).put("fan_in", it.fanIn) }))
        put("limitations", JSONArray(LIMITATIONS))
    }.toString(2)

    /** Shell commands that run the top tests in the repository's own test runners. */
    fun runCommands(r: AnalysisResult, top: Int): String {
        val tests = r.ranking.take(top).map { it.test }
        val py = tests.filter { it.file.endsWith(".py") }.map { "${it.file}::${it.name.replace(".", "::")}" }
        val go = tests.filter { it.file.endsWith(".go") }
        val jvm = tests.filter { it.file.endsWith(".java") || it.file.endsWith(".kt") }
        val ts = tests.filter { !it.file.endsWith(".py") && it !in go && it !in jvm }
        return buildString {
            if (py.isNotEmpty()) appendLine("pytest " + py.joinToString(" ") { "\"$it\"" })
            go.groupBy { it.file.substringBeforeLast('/', ".") }.forEach { (dir, gt) -> appendLine("go test ./$dir -run '^(${gt.joinToString("|") { it.name }})$'") }
            if (jvm.isNotEmpty()) appendLine("./gradlew test " + jvm.joinToString(" ") { "--tests \"*${it.name}\"" })
            ts.groupBy { it.file }.forEach { (file, ts2) ->
                appendLine("npx vitest run \"$file\" -t \"${ts2.joinToString("|") { it.name.substringBefore(" #").replace(REGEX_SPECIAL, "\\\\$0").replace("\"", "\\\"") }}\"")
            }
        }.trim()
    }
}
