package com.changescope.domain

/** Core data model for DELTA (Dependency and Execution Linked Test Analysis). Pure Kotlin, no Android types. */

enum class Lang(val label: String) {
    PYTHON("Python"), TYPESCRIPT("TypeScript / JavaScript"), JAVA("Java"), KOTLIN("Kotlin"), GO("Go")
}

/**
 * REPO is the synthetic centre node, ENTRY an entry-point module, MODULE any other file, FUNCTION a named function or method,
 * ROUTE an HTTP endpoint registered with a web framework (FastAPI, Flask, Express).
 */
enum class NodeKind { REPO, ENTRY, MODULE, FUNCTION, TEST, ROUTE }

/**
 * CONTAINS: module owns function. CALL: code calls a function. REFERENCE: code uses another module's value. IMPORT: file imports file.
 * HTTP: code sends a request to a route, or a route dispatches to its handler (crosses service boundaries).
 */
enum class EdgeType { CONTAINS, CALL, REFERENCE, IMPORT, HTTP }

/** Edge types that carry impact: a change to the destination may affect the source. */
val IMPACT_EDGES = setOf(EdgeType.CALL, EdgeType.REFERENCE, EdgeType.HTTP)

enum class ChangeKind { ADDED, MODIFIED, DELETED, RENAMED, MODULE }

enum class JobStatus { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }

enum class CoverageState(val label: String) {
    STATIC("Static link"),
    MISSING("No link")
}

/** Ranking methods. COMBINED is the documented default heuristic (FR-06); the others exist for comparison and ablation. */
enum class Method(val label: String, val version: String, val description: String) {
    COMBINED("Coverage + graph", "heuristic-v3.0", "Changed functions a test reaches, plus reverse call-graph distance."),
    COVERAGE("Coverage only", "coverage-v2.0", "Counts changed functions a test reaches. Ignores graph distance."),
    GRAPH("Graph only", "graph-v2.0", "Distance from a changed node to anything the test reaches.")
}

/** A whole repository at one commit: path to source text for supported files only. */
data class Snapshot(
    val sha: String,
    val files: Map<String, String>,
    val skipped: Int = 0,
    /** Non-source files DELTA reads too: dependency manifests and CI workflow definitions. */
    val extras: Map<String, String> = emptyMap(),
    /** Every other text file (configs, SQL, docs), read only when a feature needs whole-repository text, such as the cherry-pick check. */
    val texts: Map<String, String> = emptyMap()
) {
    /** Every file DELTA read, by path: source, manifests and other text. */
    val allText: Map<String, String> get() = texts + extras + files
}

data class FnDef(
    val id: String,
    val file: String,
    val qualName: String,
    val start: Int,
    val end: Int,
    val lang: Lang
)

/** A test case found statically: a Python test function, or a TS it()/test() block. */
data class TestDef(val id: String, val file: String, val name: String, val start: Int, val end: Int, val lang: Lang)

/** An import binding: [local] name in this file bound to [name] (null = whole module) of [targetFile] (null = external package). */
data class ImportBinding(val local: String, val name: String?, val targetFile: String?, val spec: String, val line: Int)

data class ParsedModule(
    val path: String,
    val lang: Lang,
    val lines: List<String>,
    val functions: List<FnDef>,
    val imports: List<ImportBinding>,
    /** 1-based line numbers outside every named function. */
    val moduleLines: Set<Int>,
    /** Names bound at module level, by line. */
    val moduleNames: Map<Int, List<String>>,
    val isTest: Boolean,
    val tests: List<TestDef>,
    /** Code with strings and comments blanked, same line structure; used for call extraction. */
    val masked: List<String>,
    /** Name of the default export (TypeScript), if any. */
    val defaultExport: String? = null,
    /** Every identifier declared anywhere in the file (locals, parameters, closures); used to avoid false unresolved calls. */
    val declared: Set<String> = emptySet()
)

data class CodeNode(
    val id: String,
    val kind: NodeKind,
    val label: String,
    val file: String?,
    val start: Int = 0,
    val end: Int = 0,
    val lang: Lang? = null
)

data class Edge(val src: String, val dst: String, val type: EdgeType)

data class Unresolved(val src: String, val call: String, val note: String)

/** An HTTP endpoint: [method] (or "ANY") and the full [path] with parameters as "*", registered in [file] on lines [start]..[end]. */
data class RouteDef(val id: String, val method: String, val path: String, val file: String, val start: Int, val end: Int, val handler: String?)

/** A request found in code: [method] is null when it cannot be read. [routes] are the matched route ids (empty when unmatched). */
data class HttpCall(val owner: String, val file: String, val line: Int, val method: String?, val path: String, val routes: List<String>)

data class GraphStats(val files: Int, val modules: Int, val functions: Int, val tests: Int, val edges: Int, val calls: Int, val unresolved: Int, val skippedFiles: Int)

/** The graphified repository: every module and function as a node, with typed edges. */
data class CodeGraph(
    val repoName: String,
    val sha: String,
    val nodes: Map<String, CodeNode>,
    val edges: List<Edge>,
    val unresolved: List<Unresolved>,
    val entries: List<String>,
    val modules: Map<String, ParsedModule>,
    val tests: List<TestDef>,
    /** Test id to ids of functions/modules the test reaches statically. */
    val testLinks: Map<String, Set<String>>,
    val stats: GraphStats,
    val routes: List<RouteDef> = emptyList(),
    val httpCalls: List<HttpCall> = emptyList()
) {
    val outgoing: Map<String, List<Edge>> by lazy { edges.groupBy { it.src } }
    val incoming: Map<String, List<Edge>> by lazy { edges.groupBy { it.dst } }
}

data class FileChange(val path: String, val kind: ChangeKind, val oldPath: String?, val added: Int, val removed: Int)

data class NodeChange(val id: String, val kind: ChangeKind, val changedLines: List<Int>, val names: List<String> = emptyList())

data class Ranked(
    val rank: Int,
    val test: TestDef,
    val score: Double,
    val coverage: CoverageState,
    val overlap: List<String>,
    val distance: Int?,
    val path: List<String>,
    val evidence: String
)

data class AnalysisResult(
    val baseSha: String,
    val targetSha: String,
    val method: Method,
    val fileChanges: List<FileChange>,
    val changes: List<NodeChange>,
    val deleted: List<FnDef>,
    val dist: Map<String, Int>,
    val parent: Map<String, String>,
    val ranking: List<Ranked>,
    val renames: Map<String, String>
) {
    val changedIds: Set<String> get() = changes.filter { it.kind != ChangeKind.DELETED }.map { it.id }.toSet()
    val affectedIds: List<String> get() = dist.filter { it.value > 0 }.keys.sortedWith(compareBy({ dist[it] }, { it }))
}

data class RepoRef(val owner: String, val name: String) {
    val fullName get() = "$owner/$name"
}

data class CommitInfo(val sha: String, val message: String, val author: String, val date: String) {
    val short get() = sha.take(7)
}

data class Project(
    val id: Long,
    val owner: String,
    val repo: String,
    val branch: String,
    val headSha: String?,
    val status: String,
    val graphifiedAt: Long?,
    val createdAt: Long,
    /** Notify when a new commit changes or affects a starred function. */
    val watch: Boolean = false,
    /** Newest commit already checked by the watcher. */
    val watchSha: String? = null
) {
    val fullName get() = "$owner/$repo"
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
    val log: List<String>,
    /** Pull request number when this run compares a pull request with the commit it branched from. */
    val pr: Int? = null
)

/** Raised for user-actionable errors. The message is shown in the UI as-is, so it must never contain a stack trace. */
class DeltaError(message: String, val code: String) : Exception(message)
