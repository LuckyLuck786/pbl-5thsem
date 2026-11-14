package com.changescope.analysis

import com.changescope.domain.AnalysisError
import com.changescope.domain.AnalysisResult
import com.changescope.domain.ChangeKind
import com.changescope.domain.Commit
import com.changescope.domain.CoverageState
import com.changescope.domain.Edge
import com.changescope.domain.EdgeType
import com.changescope.domain.FileChange
import com.changescope.domain.FixtureRepo
import com.changescope.domain.FnChange
import com.changescope.domain.FnDef
import com.changescope.domain.Method
import com.changescope.domain.ModuleChange
import com.changescope.domain.Ranked
import com.changescope.domain.TestCase

/**
 * Static impact analysis over two revisions (FR-02..FR-07). Pure and deterministic:
 * identical inputs and method versions always give identical output.
 */
object Engine {
    const val SCORE_TYPE = "Heuristic score (not a failure probability)"
    const val RENAME_SIMILARITY = 0.6
    const val MISSING_COVERAGE_SCORE = 2.0
    private const val OVERLAP_WEIGHT = 10.0
    private const val GRAPH_WEIGHT_COMBINED = 5.0
    private const val GRAPH_WEIGHT_ONLY = 10.0
    private const val HISTORY_WEIGHT = 3.0

    private val CALL = Regex("""([A-Za-z_][\w.]*)\s*\(""")
    private val TOKEN = Regex("""[A-Za-z_]\w*""")
    private val STRING = Regex(""""[^"]*"|'[^']*'""")
    private val KEYWORDS = setOf("if", "elif", "while", "for", "return", "not", "and", "or", "in", "is", "with", "assert", "lambda", "yield", "raise", "def", "class")
    private val BUILTINS = setOf(
        "sum", "str", "round", "print", "len", "range", "int", "float", "min", "max", "list", "dict", "set",
        "tuple", "abs", "sorted", "enumerate", "zip", "isinstance", "super", "open", "bool",
        "ValueError", "KeyError", "TypeError", "Exception", "RuntimeError"
    )
    private val IGNORED_METHODS = setOf(
        "get", "append", "items", "keys", "values", "format", "join", "strip", "split", "update",
        "pop", "extend", "lower", "upper", "replace", "startswith", "endswith", "copy"
    )

    private class Revision(val commit: Commit) {
        val files: Map<String, ParsedFile> = commit.files.mapValues { Parser.parse(it.key, it.value) }
        val fns: Map<String, FnDef> = files.values.flatMap { it.functions }.associateBy { it.id }
    }

    fun validate(repo: FixtureRepo, base: String, target: String): Pair<Commit, Commit> {
        val b = repo.commit(base) ?: throw AnalysisError("Base revision '$base' was not found in ${repo.path}.", "BASE_NOT_FOUND")
        val t = repo.commit(target) ?: throw AnalysisError("Target revision '$target' was not found in ${repo.path}.", "TARGET_NOT_FOUND")
        if (b.hash == t.hash) throw AnalysisError("Base and target are the same revision. Pick two different commits.", "SAME_REVISION")
        if (repo.indexOf(base) > repo.indexOf(target)) {
            throw AnalysisError("Base ${b.hash} is newer than target ${t.hash}. Swap the revisions so the base comes first.", "ORDER")
        }
        return b to t
    }

    fun analyze(repo: FixtureRepo, base: String, target: String, method: Method): AnalysisResult {
        val (bc, tc) = validate(repo, base, target)
        val b = Revision(bc)
        val t = Revision(tc)

        // FR-02: file-level changes, including renames.
        val removedPaths = b.files.keys - t.files.keys
        val addedPaths = (t.files.keys - b.files.keys).toMutableSet()
        val renames = mutableMapOf<String, String>()
        for (old in removedPaths.sorted()) {
            val best = addedPaths.maxByOrNull { LineDiffer.similarity(bc.files.getValue(old).lines(), tc.files.getValue(it).lines()) }
            if (best != null && LineDiffer.similarity(bc.files.getValue(old).lines(), tc.files.getValue(best).lines()) >= RENAME_SIMILARITY) {
                renames[old] = best
                addedPaths -= best
            }
        }
        fun mapId(id: String): String {
            val path = id.substringBefore("::")
            return renames[path]?.let { it + "::" + id.substringAfter("::") } ?: id
        }

        val fileChanges = mutableListOf<FileChange>()
        val fnChanges = mutableListOf<FnChange>()
        val moduleChanges = mutableListOf<ModuleChange>()

        val pairs = (b.files.keys - removedPaths).map { it to it } + renames.map { it.key to it.value }
        for ((bp, tp) in pairs.sortedBy { it.second }) {
            val bf = b.files.getValue(bp)
            val tf = t.files.getValue(tp)
            val d = LineDiffer.diff(bc.files.getValue(bp).lines(), tc.files.getValue(tp).lines())
            if (bp != tp) fileChanges += FileChange(tp, ChangeKind.RENAMED, bp, d.added.size, d.removed.size)
            else if (d.added.isNotEmpty() || d.removed.isNotEmpty()) fileChanges += FileChange(tp, ChangeKind.MODIFIED, null, d.added.size, d.removed.size)

            // FR-03: map changed lines onto function ranges in both revisions.
            val baseByName = bf.functions.associateBy { it.qualName }
            val targetByName = tf.functions.associateBy { it.qualName }
            for (name in (baseByName.keys + targetByName.keys).sorted()) {
                val bfn = baseByName[name]
                val tfn = targetByName[name]
                val bLines = bfn?.let { f -> d.removed.filter { it in f.start..f.end } }.orEmpty()
                val tLines = tfn?.let { f -> d.added.filter { it in f.start..f.end } }.orEmpty()
                val id = "$tp::$name"
                when {
                    tfn == null -> fnChanges += FnChange(id, ChangeKind.DELETED, (bfn!!.start..bfn.end).toList(), emptyList())
                    bfn == null -> fnChanges += FnChange(id, ChangeKind.ADDED, emptyList(), (tfn.start..tfn.end).toList())
                    bLines.isNotEmpty() || tLines.isNotEmpty() -> fnChanges += FnChange(id, ChangeKind.MODIFIED, bLines, tLines)
                }
            }
            val modBase = d.removed.filter { it in bf.moduleLines }
            val modTarget = d.added.filter { it in tf.moduleLines }
            if (modBase.isNotEmpty() || modTarget.isNotEmpty()) {
                val names = (modBase.flatMap { bf.moduleNames[it].orEmpty() } + modTarget.flatMap { tf.moduleNames[it].orEmpty() }).distinct()
                moduleChanges += ModuleChange(tp, modTarget.ifEmpty { modBase }.sorted(), names)
            }
        }
        for (p in addedPaths.sorted()) {
            fileChanges += FileChange(p, ChangeKind.ADDED, null, tc.files.getValue(p).lines().size, 0)
            t.files.getValue(p).functions.forEach { fnChanges += FnChange(it.id, ChangeKind.ADDED, emptyList(), (it.start..it.end).toList()) }
        }
        for (p in (removedPaths - renames.keys).sorted()) {
            fileChanges += FileChange(p, ChangeKind.DELETED, null, 0, bc.files.getValue(p).lines().size)
            b.files.getValue(p).functions.forEach { fnChanges += FnChange(it.id, ChangeKind.DELETED, (it.start..it.end).toList(), emptyList()) }
        }

        // FR-04: typed edges, caller -> callee, over both revisions so deleted functions keep their callers.
        val functions = linkedMapOf<String, FnDef>()
        t.fns.values.forEach { functions[it.id] = it }
        b.fns.values.forEach { f -> val id = mapId(f.id); if (id !in functions) functions[id] = f.copy(id = id) }

        val edges = linkedMapOf<Triple<String, String, EdgeType>, Edge>()
        fun add(e: Edge) { if (e.src != e.dst) edges.putIfAbsent(Triple(e.src, e.dst, e.type), e) }
        t.fns.values.forEach { f -> callEdges(f, t).forEach(::add) }
        b.fns.values.forEach { f ->
            callEdges(f, b).forEach { e -> add(e.copy(src = mapId(e.src), dst = if (e.resolved) mapId(e.dst) else e.dst)) }
        }
        for (mc in moduleChanges) {
            for (f in t.fns.values) {
                val file = t.files.getValue(f.file)
                val tokens = f.body.drop(1).flatMap { TOKEN.findAll(stripLine(it)).map { m -> m.value }.toList() }.toSet()
                val sameFile = if (f.file == mc.file) mc.names.filter { it in tokens } else emptyList()
                val imported = file.imports.filter {
                    it.name != null && Parser.moduleToPath(it.module) == mc.file && it.name in mc.names && it.local in tokens
                }.map { it.local }
                val used = (sameFile + imported).distinct()
                if (used.isNotEmpty()) add(Edge(f.id, mc.nodeId, EdgeType.REFERENCE, true, "uses ${used.joinToString()}"))
            }
        }
        val edgeList = edges.values.toList()

        // Reverse traversal from changed nodes to their callers.
        val changed = fnChanges.map { it.id } + moduleChanges.map { it.nodeId }
        val dist = linkedMapOf<String, Int>()
        val parent = mutableMapOf<String, String>()
        val queue = ArrayDeque<String>()
        changed.forEach { dist[it] = 0; queue += it }
        val callers = edgeList.filter { it.resolved }.groupBy { it.dst }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (e in callers[cur].orEmpty().sortedBy { it.src }) {
                if (e.src !in dist) { dist[e.src] = dist.getValue(cur) + 1; parent[e.src] = cur; queue += e.src }
            }
        }

        // FR-05..FR-07: coverage mapping and ranking with evidence.
        val baseIdx = repo.indexOf(bc.hash)
        val targetIdx = repo.indexOf(tc.hash)
        val faults = repo.commits.subList(baseIdx + 1, targetIdx + 1).flatMap { it.faults.entries }.associate { it.key to it.value }
        val stale = repo.coverageBaseline != bc.hash
        val changedSet = changed.toSet()
        val ranking = rank(repo, method, stale, changedSet, dist, parent, baseIdx, ::mapId)
        val coverageNote = if (stale) {
            "Coverage was collected at ${repo.coverageBaseline}, older than base ${bc.hash}. Stale coverage can miss new call paths."
        } else "Coverage was collected at the base revision ${bc.hash}."

        return AnalysisResult(
            bc.hash, tc.hash, method, fileChanges, fnChanges, moduleChanges, functions, edgeList,
            dist, parent, ranking, coverageNote, faults, renames
        )
    }

    private fun rank(
        repo: FixtureRepo, method: Method, stale: Boolean, changed: Set<String>,
        dist: Map<String, Int>, parent: Map<String, String>, baseIdx: Int, mapId: (String) -> String
    ): List<Ranked> {
        val useHistory = method == Method.COVERAGE_HISTORY || method == Method.ALL
        val rows = repo.tests.map { test ->
            // History only from revisions up to the base, so no information leaks from the change being evaluated.
            val prior = repo.commits.subList(0, baseIdx + 1).count { test.id in it.faults }
            val history = if (useHistory) HISTORY_WEIGHT * prior else 0.0
            if (test.covers.isEmpty()) {
                return@map Unranked(test, MISSING_COVERAGE_SCORE + history, CoverageState.MISSING, emptyList(), null, prior, listOf(test.id),
                    "No baseline coverage for this test. This is missing data, not proof of no impact, so it is kept above unrelated tests.")
            }
            val covered = test.covers.map(mapId)
            val overlap = covered.filter { it in changed }
            val nearest = covered.filter { it in dist }.minWithOrNull(compareBy({ dist.getValue(it) }, { it }))
            val d = nearest?.let { dist.getValue(it) }
            val g = d?.let { 1.0 / (1 + it) } ?: 0.0
            val o = overlap.size.toDouble()
            val score = when (method) {
                Method.COVERAGE -> OVERLAP_WEIGHT * o
                Method.GRAPH -> GRAPH_WEIGHT_ONLY * g
                Method.COMBINED -> OVERLAP_WEIGHT * o + GRAPH_WEIGHT_COMBINED * g
                Method.COVERAGE_HISTORY -> OVERLAP_WEIGHT * o + history
                Method.ALL -> OVERLAP_WEIGHT * o + GRAPH_WEIGHT_COMBINED * g + history
            }
            val path = if (nearest == null) emptyList() else {
                val chain = mutableListOf(nearest)
                while (chain.last() in parent) chain += parent.getValue(chain.last())
                chain.reversed() + test.id
            }
            val parts = mutableListOf<String>()
            parts += if (overlap.isEmpty()) "Covers no changed function." else
                "Covers ${overlap.size} changed function${if (overlap.size == 1) "" else "s"}: ${overlap.joinToString { it.substringAfter("::") }}."
            parts += when (d) {
                null -> "No call path from changed code to covered functions."
                0 -> "Directly exercises changed code."
                else -> "Nearest changed code is $d call${if (d == 1) "" else "s"} away."
            }
            if (prior > 0) parts += "Failed on $prior earlier revision${if (prior == 1) "" else "s"}."
            if (stale) parts += "Coverage is stale (collected at ${repo.coverageBaseline})."
            Unranked(test, score, if (stale) CoverageState.STALE else CoverageState.FRESH, overlap, d, prior, path, parts.joinToString(" "))
        }
        return rows.sortedWith(compareByDescending<Unranked> { it.score }.thenBy { it.test.durationMs }.thenBy { it.test.id })
            .mapIndexed { i, r -> Ranked(i + 1, r.test, r.score, r.coverage, r.overlap, r.distance, r.prior, r.path, r.evidence) }
    }

    private data class Unranked(
        val test: TestCase, val score: Double, val coverage: CoverageState, val overlap: List<String>,
        val distance: Int?, val prior: Int, val path: List<String>, val evidence: String
    )

    private fun stripLine(line: String) = STRING.replace(line, "\"\"").substringBefore('#')

    private fun callEdges(fn: FnDef, rev: Revision): List<Edge> {
        val file = rev.files.getValue(fn.file)
        val out = mutableListOf<Edge>()
        for (line in fn.body.drop(1)) {
            for (m in CALL.findAll(stripLine(line))) {
                val full = m.groupValues[1]
                val parts = full.split('.')
                val name = parts.last()
                val qualifier = parts.dropLast(1).firstOrNull()
                if (qualifier == null) {
                    if (name in KEYWORDS || name in BUILTINS) continue
                    val local = rev.fns["${fn.file}::$name"] ?: if (name in file.classes) rev.fns["${fn.file}::$name.__init__"] else null
                    if (local != null) { out += Edge(fn.id, local.id, EdgeType.CALL, true); continue }
                    val imp = file.imports.firstOrNull { it.local == name && it.name != null }
                    if (imp != null) {
                        val path = Parser.moduleToPath(imp.module)
                        val target = rev.fns["$path::${imp.name}"] ?: rev.fns["$path::${imp.name}.__init__"]
                        out += if (target != null) Edge(fn.id, target.id, EdgeType.CALL, true)
                        else Edge(fn.id, full, EdgeType.CALL, false, "imported from external module ${imp.module}")
                        continue
                    }
                    out += Edge(fn.id, full, EdgeType.CALL, false, "no definition found in this revision")
                } else if (qualifier == "self") {
                    val cls = fn.qualName.substringBefore('.', "")
                    val target = rev.fns["${fn.file}::$cls.$name"]
                    out += if (target != null) Edge(fn.id, target.id, EdgeType.CALL, true)
                    else Edge(fn.id, full, EdgeType.CALL, false, "method not found on $cls")
                } else {
                    val modImport = file.imports.firstOrNull { it.local == qualifier && it.name == null }
                    if (modImport != null) {
                        val target = rev.fns["${Parser.moduleToPath(modImport.module)}::$name"]
                        out += if (target != null) Edge(fn.id, target.id, EdgeType.CALL, true)
                        else Edge(fn.id, full, EdgeType.CALL, false, "external module ${modImport.module}")
                        continue
                    }
                    if (name in IGNORED_METHODS) continue
                    val candidates = rev.fns.values.filter { it.qualName.endsWith(".$name") }
                    out += if (candidates.size == 1) Edge(fn.id, candidates[0].id, EdgeType.CALL, true, "matched by unique method name")
                    else Edge(fn.id, full, EdgeType.CALL, false, "attribute call on '$qualifier' cannot be resolved statically")
                }
            }
        }
        return out
    }
}
