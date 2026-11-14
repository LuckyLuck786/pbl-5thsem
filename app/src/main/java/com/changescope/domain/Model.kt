package com.changescope.domain

/** Core data model, mirroring PRD section 11 (Project, Analysis, Function, DependencyEdge, Prediction, TestRun, TestOutcome). */

enum class ChangeKind { ADDED, MODIFIED, DELETED, RENAMED }

enum class EdgeType { CALL, REFERENCE }

enum class JobStatus { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }

enum class CoverageState(val label: String) {
    FRESH("Fresh coverage"),
    STALE("Stale coverage"),
    MISSING("No coverage")
}

enum class Outcome { PASSED, FAILED, TIMEOUT, INFRA_ERROR, SKIPPED }

/** Ranking methods. COMBINED is the documented default heuristic (FR-06); the others exist for comparison and ablation. */
enum class Method(val label: String, val version: String, val description: String) {
    COMBINED("Coverage + graph", "heuristic-v2.0", "Changed-code overlap from baseline coverage, plus reverse call-graph distance."),
    COVERAGE("Coverage only", "coverage-v1.0", "Counts covered functions that changed. Ignores the call graph."),
    GRAPH("Graph only", "graph-v1.0", "Distance from a changed node to any covered function. Ignores overlap counts."),
    COVERAGE_HISTORY("Coverage + history", "history-v1.0", "Coverage overlap plus failures seen on earlier revisions only."),
    ALL("All features", "all-v1.0", "Coverage overlap, graph distance and prior failures together.")
}

/** One revision of a fixture repository. [faults] are controlled faults introduced by this commit: test id to failure message. */
data class Commit(
    val hash: String,
    val message: String,
    val author: String,
    val date: String,
    val files: Map<String, String>,
    val faults: Map<String, String> = emptyMap()
)

data class TestCase(val id: String, val covers: List<String>, val durationMs: Int) {
    val name get() = id.substringAfter("::")
    val file get() = id.substringBefore("::")
}

/** An approved local repository bundled with the app (FR-01: only approved repositories can be registered). */
data class FixtureRepo(
    val path: String,
    val defaultName: String,
    val description: String,
    val commits: List<Commit>,
    val tests: List<TestCase>,
    val coverageBaseline: String,
    val infraBroken: Map<String, String> = emptyMap()
) {
    fun commit(hash: String) = commits.firstOrNull { it.hash == hash }
    fun indexOf(hash: String) = commits.indexOfFirst { it.hash == hash }
}

data class Project(val id: Long, val name: String, val path: String, val createdAt: Long)

data class FnDef(val id: String, val file: String, val qualName: String, val start: Int, val end: Int, val body: List<String>)

data class FileChange(val path: String, val kind: ChangeKind, val oldPath: String?, val added: Int, val removed: Int)

data class FnChange(val id: String, val kind: ChangeKind, val baseLines: List<Int>, val targetLines: List<Int>)

data class ModuleChange(val file: String, val lines: List<Int>, val names: List<String>) {
    val nodeId get() = "$file::<module>"
}

data class Edge(val src: String, val dst: String, val type: EdgeType, val resolved: Boolean, val note: String = "")

data class Ranked(
    val rank: Int,
    val test: TestCase,
    val score: Double,
    val coverage: CoverageState,
    val overlap: List<String>,
    val distance: Int?,
    val priorFailures: Int,
    val path: List<String>,
    val evidence: String
)

data class AnalysisResult(
    val baseHash: String,
    val targetHash: String,
    val method: Method,
    val fileChanges: List<FileChange>,
    val fnChanges: List<FnChange>,
    val moduleChanges: List<ModuleChange>,
    val functions: Map<String, FnDef>,
    val edges: List<Edge>,
    val dist: Map<String, Int>,
    val parent: Map<String, String>,
    val ranking: List<Ranked>,
    val coverageNote: String,
    val faults: Map<String, String>,
    val renames: Map<String, String>
) {
    val changedIds: Set<String> get() = fnChanges.map { it.id }.toSet() + moduleChanges.map { it.nodeId }
    val unresolved: List<Edge> get() = edges.filter { !it.resolved }
    val affectedIds: List<String> get() = dist.filter { it.value > 0 }.keys.sortedWith(compareBy({ dist[it] }, { it }))

    /** Maps a baseline function id through file renames detected in this analysis. */
    fun mapId(id: String): String {
        val path = id.substringBefore("::")
        return renames[path]?.let { it + "::" + id.substringAfter("::") } ?: id
    }
}

data class AnalysisRecord(
    val id: Long,
    val projectId: Long,
    val base: String,
    val target: String,
    val method: Method,
    val status: JobStatus,
    val stage: String,
    val createdAt: Long,
    val finishedAt: Long?,
    val error: String?,
    val retryOf: Long?,
    val log: List<String>
)

data class TestResult(val position: Int, val test: TestCase, val outcome: Outcome, val ms: Int, val detail: String)

data class TestRun(
    val id: Long,
    val analysisId: Long,
    val startedAt: Long,
    val finishedAt: Long?,
    val budgetMs: Int,
    val results: List<TestResult>
)

/** Raised for user-actionable analysis errors. The message is shown in the UI as-is, so it must never contain a stack trace. */
class AnalysisError(message: String, val code: String) : Exception(message)
