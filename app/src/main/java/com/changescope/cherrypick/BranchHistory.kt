package com.changescope.cherrypick

import com.changescope.analysis.Graphify
import com.changescope.analysis.Impact
import com.changescope.analysis.fastLines
import com.changescope.data.BranchCommit
import com.changescope.domain.ChangeKind
import com.changescope.domain.CodeGraph
import com.changescope.domain.EdgeType
import com.changescope.domain.Method
import com.changescope.domain.NodeKind
import com.changescope.domain.Snapshot

/** Base-side origin of a line: it existed before the first branch commit (or comes from outside the branch). */
const val BASE_ORIGIN = -1

/**
 * One file a commit changed. [before] and [after] are its lines in the commit's parent and in the commit (null when the
 * file did not exist). [beforeOrigin] says, for each line of [before], which branch commit last wrote it (a blame over
 * the branch), and [beforeFunctions] gives the functions in [before] as (name, first line, last line), 1-based.
 */
class FileDelta(
    val path: String,
    val before: List<String>?,
    val after: List<String>?,
    val beforeOrigin: IntArray,
    val hunks: List<Hunk>,
    val beforeFunctions: List<Triple<String, Int, Int>>
) {
    val added get() = before == null
    val deleted get() = after == null
    val linesAdded get() = hunks.sumOf { it.bEnd - it.bStart }
    val linesRemoved get() = hunks.sumOf { it.aEnd - it.aStart }

    /** The innermost function of [before] containing 0-based line [line], if any. */
    fun functionAt(line: Int): String? = beforeFunctions.filter { line + 1 in it.second..it.third }.minByOrNull { it.third - it.second }?.first
}

/**
 * Something a commit's changed code uses: [target] is the node id (function, route, file), [from] the changed node that
 * uses it, and [signature] / [bodyHash] describe the version of [target] the commit was written against.
 */
data class Requirement(val target: String, val from: String, val type: EdgeType, val signature: String?, val bodyHash: Int?)

/** A function, route or file the commit added, modified or deleted, with its signature before and after. */
data class SymbolChange(val id: String, val kind: ChangeKind, val sigBefore: String?, val sigAfter: String?) {
    val signatureChanged get() = kind == ChangeKind.MODIFIED && sigBefore != null && sigAfter != null && sigBefore != sigAfter
}

/** What one branch commit did, measured against its parent, plus what its changed code relies on. */
class CommitDelta(
    val index: Int,
    val commit: BranchCommit,
    /** The commit's first parent is not the previous listed commit, so its diff is measured against that commit instead. */
    val nonLinear: Boolean,
    /** A merge whose merged-in commits are also in the list: its changes belong to them, so it is never a dependency. */
    val absorbed: Boolean,
    val files: Map<String, FileDelta>,
    val changes: List<SymbolChange>,
    val requires: List<Requirement>
) {
    val added: Set<String> = changes.filter { it.kind == ChangeKind.ADDED }.map { it.id }.toSet()
    val modified: Set<String> = changes.filter { it.kind == ChangeKind.MODIFIED || it.kind == ChangeKind.MODULE || it.kind == ChangeKind.RENAMED }.map { it.id }.toSet()
    val deleted: Set<String> = changes.filter { it.kind == ChangeKind.DELETED }.map { it.id }.toSet()
    val addedFiles: Set<String> = files.values.filter { it.added }.map { it.path }.toSet()
    val touched: Set<String> = added + modified + deleted

    fun summary(): String {
        val fns = changes.filter { it.kind != ChangeKind.MODULE }
        val parts = buildList {
            fns.count { it.kind == ChangeKind.ADDED }.takeIf { it > 0 }?.let { add("+$it") }
            fns.count { it.kind == ChangeKind.MODIFIED }.takeIf { it > 0 }?.let { add("~$it") }
            fns.count { it.kind == ChangeKind.DELETED }.takeIf { it > 0 }?.let { add("-$it") }
        }
        return (if (parts.isEmpty()) "no function changes" else parts.joinToString(" ") + " functions") + ", ${files.size} file${if (files.size == 1) "" else "s"}"
    }
}

enum class DepKind(val label: String, val hard: Boolean) {
    SYMBOL("uses code it adds", true),
    SIGNATURE("calls code whose signature it changed", true),
    TEXT("edits lines it wrote", true),
    DOCS_TEXT("edits the same documentation lines", false),
    BEHAVIOR("calls code whose body it changed", false)
}

/** Commit [from] depends on earlier commit [on]. Hard dependencies break or conflict without [on]; soft ones may change behaviour. */
data class Dep(val from: Int, val on: Int, val kind: DepKind, val detail: String)

/** The analysed branch: one delta per commit (oldest first) and the dependencies between commits. */
/** [baseIds]: symbols present at the branch point, the state the first analysed commit was written on. */
class BranchHistory(val repoName: String, val baseSha: String, val deltas: List<CommitDelta>, val baseIds: Set<String> = emptySet()) {
    val deps: List<Dep> by lazy { DependencyGraph.compute(deltas) }

    /** Earlier commits [index] needs, following hard dependencies transitively (an estimate; the simulation confirms it). */
    fun hardClosure(index: Int): Set<Int> {
        val out = linkedSetOf<Int>()
        val queue = ArrayDeque(listOf(index))
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (d in deps) if (d.from == cur && d.kind.hard && out.add(d.on)) queue += d.on
        }
        return out
    }

    fun dependents(index: Int): List<Dep> = deps.filter { it.on == index }
}

/**
 * Walks a branch commit by commit. Each commit is graphified (re-parsing only changed files), compared with its parent
 * for function, route and module changes, diffed line by line for every text file, and blamed so every line knows
 * which branch commit wrote it. Only two graphs are held at a time.
 */
/**
 * Walks a branch commit by commit. [target] (the branch the commits will be picked onto) is optional: when given, lines
 * that a merge brings in from outside the branch and that the target already has are not blamed on the merge.
 */
class HistoryBuilder(private val repoName: String, base: Snapshot, private val target: Snapshot? = null, private val progress: (String) -> Unit = {}) {
    private val cache = Graphify.ParseCache()
    private var prevSnap = base
    private var prevGraph = Graphify.build(repoName, base, cache = cache)
    private val baseIds = prevGraph.nodes.keys.toSet()
    private var prevSha = base.sha
    /** Blame after each processed commit: path -> branch commit that wrote each line. Files never touched are all base. */
    private val originsBySha = HashMap<String, Map<String, IntArray>>().apply { put(base.sha, emptyMap()) }
    private val deltas = mutableListOf<CommitDelta>()
    private val inWindow = HashSet<String>()
    val baseSha = base.sha

    /**
     * Adds the next commit (oldest first). Its changes are measured against its first parent, as `git cherry-pick`
     * does; when that parent is not the previous commit, [loadSnapshot] supplies it (and a merge's second parent).
     */
    fun add(commit: BranchCommit, snap: Snapshot, loadSnapshot: (String) -> Snapshot = { error("No snapshot for $it") }): CommitDelta {
        val i = deltas.size
        val p1 = commit.parents.firstOrNull()
        val nonLinear = p1 != null && p1 != prevSha
        val parentSnap: Snapshot
        val parentGraph: CodeGraph
        if (nonLinear) {
            progress("Graphifying the parent of ${commit.short}")
            parentSnap = loadSnapshot(p1!!)
            parentGraph = Graphify.build(repoName, parentSnap, cache = cache)
        } else { parentSnap = prevSnap; parentGraph = prevGraph }
        val parentOrigins = originsBySha[p1] ?: emptyMap()
        progress("Graphifying ${commit.short}")
        val graph = Graphify.build(repoName, snap, cache = cache)
        val r = Impact.analyze(parentGraph, graph, Method.COMBINED)
        val absorbed = commit.isMerge && commit.parents.drop(1).any { it in inWindow }
        // A merge of a branch outside the window, such as "Merge branch 'stable'" when stable is the target.
        val foreignMerge = commit.isMerge && !absorbed
        // For a merge, lines that come unchanged from the merged-in side keep that side's blame.
        val second = if (commit.isMerge) commit.parents.drop(1).firstOrNull { it in inWindow }?.let { sha -> runCatching { loadSnapshot(sha) }.getOrNull()?.let { it to originsBySha[sha].orEmpty() } } else null
        val oldPath = r.renames.entries.associate { (o, n) -> n to o }
        fun baseId(id: String) = (oldPath[id.substringBefore("::")] ?: id.substringBefore("::")) + "::" + id.substringAfter("::")

        val files = linkedMapOf<String, FileDelta>()
        val before = parentSnap.allText
        val after = snap.allText
        val origins = HashMap(parentOrigins)
        for (path in (before.keys + after.keys).sorted()) {
            val b = before[path]
            val a = after[path]
            if (b == a) continue
            val bl = b?.fastLines()
            val al = a?.fastLines()
            val hunks = LineDiff.diff(bl.orEmpty(), al.orEmpty())
            val bo = parentOrigins[path]?.takeIf { it.size == bl.orEmpty().size } ?: IntArray(bl.orEmpty().size) { BASE_ORIGIN }
            val fns = parentGraph.modules[path]?.functions?.map { Triple(it.qualName, it.start, it.end) }.orEmpty()
            files[path] = FileDelta(path, bl, al, bo, hunks, fns)
            if (al == null) { origins.remove(path); continue }
            var ao = advance(bo, hunks, al.size, i)
            if (second != null) {
                val sl = second.first.allText[path]?.fastLines()
                if (sl != null) {
                    val so = second.second[path]?.takeIf { it.size == sl.size } ?: IntArray(sl.size) { BASE_ORIGIN }
                    val fromSecond = advance(so, LineDiff.diff(sl, al), al.size, i)
                    ao = IntArray(al.size) { k -> if (ao[k] == i) fromSecond[k] else ao[k] }
                }
            }
            val tl = if (foreignMerge) target?.allText?.get(path)?.fastLines() else null
            if (tl != null) {
                val inTarget = advance(IntArray(tl.size) { BASE_ORIGIN }, LineDiff.diff(tl, al), al.size, i)
                ao = IntArray(al.size) { k -> if (ao[k] == i && inTarget[k] == BASE_ORIGIN) BASE_ORIGIN else ao[k] }
            }
            origins[path] = ao
        }
        originsBySha[commit.sha] = origins

        val changes = r.changes.map { c ->
            when (c.kind) {
                ChangeKind.DELETED -> SymbolChange(c.id, c.kind, signature(parentGraph, baseId(c.id)), null)
                ChangeKind.ADDED -> SymbolChange(c.id, c.kind, null, signature(graph, c.id))
                else -> SymbolChange(c.id, c.kind, signature(parentGraph, baseId(c.id)), signature(graph, c.id))
            }
        } + r.fileChanges.filter { it.kind == ChangeKind.RENAMED }.map { SymbolChange(Graphify.moduleId(it.path), ChangeKind.RENAMED, null, null) }

        val requires = requirements(parentGraph, graph, changes)
        val delta = CommitDelta(i, commit, nonLinear, absorbed, files, changes, requires)
        deltas += delta
        inWindow += commit.sha
        prevGraph = graph
        prevSnap = snap
        prevSha = commit.sha
        return delta
    }

    fun build(): BranchHistory = BranchHistory(repoName, baseSha, deltas.toList(), baseIds)

    /** Blame step: lines kept from the parent keep their origin, new lines get this commit's index. */
    private fun advance(before: IntArray, hunks: List<Hunk>, newSize: Int, commit: Int): IntArray {
        val out = IntArray(newSize)
        var a = 0
        var b = 0
        for (h in hunks) {
            while (a < h.aStart && b < newSize) out[b++] = before[a++]
            for (k in h.bStart until h.bEnd) out[b++] = commit
            a = h.aEnd
        }
        while (b < newSize && a < before.size) out[b++] = before[a++]
        return out
    }

    companion object {
        private val NEEDED = setOf(EdgeType.CALL, EdgeType.REFERENCE, EdgeType.HTTP, EdgeType.IMPORT)

        /**
         * What the commit's changed code uses. Changed functions and routes need everything they call, reference,
         * import or request; a changed module (module-level lines, or a new file) needs only the edges it did not have before.
         */
        fun requirements(prev: CodeGraph, graph: CodeGraph, changes: List<SymbolChange>): List<Requirement> {
            val own = changes.filter { it.kind != ChangeKind.DELETED }.map { it.id }.toSet()
            val out = linkedMapOf<Pair<String, String>, Requirement>()
            for (id in own) {
                val node = graph.nodes[id] ?: continue
                val module = node.kind == NodeKind.MODULE || node.kind == NodeKind.ENTRY
                val prevEdges = if (module) prev.outgoing[id].orEmpty().map { it.dst to it.type }.toSet() else emptySet()
                for (e in graph.outgoing[id].orEmpty()) {
                    if (e.type !in NEEDED || e.dst == id || e.dst in own || e.dst == Graphify.REPO_ID) continue
                    if (module && (e.dst to e.type) in prevEdges) continue
                    out.getOrPut(e.dst to id) { Requirement(e.dst, id, e.type, signature(graph, e.dst), bodyHash(graph, e.dst)) }
                }
            }
            return out.values.toList()
        }

        /** A function's name and parameter list, whitespace-normalised: `issueTokens(user, opts)`. Null for files and routes. */
        fun signature(g: CodeGraph, id: String): String? {
            val n = g.nodes[id] ?: return null
            if (n.kind != NodeKind.FUNCTION && n.kind != NodeKind.TEST) return null
            val m = n.file?.let { g.modules[it] } ?: return null
            val text = (n.start - 1 until minOf(n.start + 7, m.lines.size)).joinToString(" ") { m.masked[it] }
            val name = n.label.substringAfterLast('.')
            val at = text.indexOf(name).takeIf { it >= 0 } ?: return null
            val open = text.indexOf('(', at).takeIf { it >= 0 } ?: return null
            var depth = 0
            for (k in open until text.length) {
                when (text[k]) { '(' -> depth++; ')' -> { depth--; if (depth == 0) return (name + text.substring(open, k + 1)).replace(Regex("\\s+"), " ").replace("( ", "(").replace(" )", ")") } }
            }
            return null
        }

        /** Hash of a node's trimmed, non-blank lines: two versions with the same hash have the same body. */
        fun bodyHash(g: CodeGraph, id: String): Int? {
            val n = g.nodes[id] ?: return null
            if (n.kind != NodeKind.FUNCTION && n.kind != NodeKind.TEST) return null
            val m = n.file?.let { g.modules[it] } ?: return null
            return (n.start - 1 until minOf(n.end, m.lines.size)).map { m.lines[it].trim() }.filter { it.isNotEmpty() }.hashCode()
        }
    }
}

/** Dependencies between branch commits, from symbols (who added what a commit uses) and from line blame. */
object DependencyGraph {
    fun compute(deltas: List<CommitDelta>): List<Dep> {
        val out = linkedMapOf<Triple<Int, Int, DepKind>, Dep>()
        fun add(d: Dep) { out.putIfAbsent(Triple(d.from, d.on, d.kind), d) }
        for (c in deltas) {
            if (c.absorbed) continue
            for (req in c.requires) {
                val file = req.target.substringBefore("::")
                val adder = providerOf(deltas, c.index, req.target)
                if (adder != null) add(Dep(c.index, adder.index, DepKind.SYMBOL, "${Labels.of(req.from)} uses ${Labels.of(req.target)}, which ${adder.commit.short} adds"))
                for (j in (adder?.index ?: -1) + 1 until c.index) {
                    if (deltas[j].absorbed) continue
                    val ch = deltas[j].changes.firstOrNull { it.id == req.target && it.kind == ChangeKind.MODIFIED } ?: continue
                    if (ch.signatureChanged) add(Dep(c.index, j, DepKind.SIGNATURE, "${Labels.of(req.from)} calls ${ch.sigAfter}; ${deltas[j].commit.short} changed it from ${ch.sigBefore}"))
                    else add(Dep(c.index, j, DepKind.BEHAVIOR, "${Labels.of(req.from)} calls ${Labels.of(req.target)}, whose body ${deltas[j].commit.short} changed"))
                }
            }
            for (fd in c.files.values) {
                if (fd.before == null) continue
                for (h in fd.hunks) {
                    for (j in touchingOrigins(fd, h)) {
                        if (deltas[j].absorbed) continue
                        val where = fd.functionAt(h.aStart.coerceAtMost(fd.before.size - 1).coerceAtLeast(0))
                        add(Dep(c.index, j, if (Docs.isDoc(fd.path)) DepKind.DOCS_TEXT else DepKind.TEXT,
                            "${c.commit.short} edits ${fd.path}${where?.let { " ($it)" } ?: ""} next to or on lines ${deltas[j].commit.short} wrote"))
                    }
                }
            }
        }
        return out.values.toList()
    }

    /** The latest commit before [before] that created [target] (added it, or created its file, for example by a rename). */
    fun providerOf(deltas: List<CommitDelta>, before: Int, target: String, skip: (Int) -> Boolean = { false }): CommitDelta? {
        val file = target.substringBefore("::")
        return deltas.subList(0, before).lastOrNull { !it.absorbed && !skip(it.index) && (target in it.added || file in it.addedFiles) }
    }

    /**
     * Branch commits that wrote the lines a hunk replaces, plus the line on each side: git conflicts when two changes
     * touch with no unchanged line between them, so neighbours count.
     */
    fun touchingOrigins(fd: FileDelta, h: Hunk): Set<Int> {
        val n = fd.beforeOrigin.size
        if (n == 0) return emptySet()
        val lo = (h.aStart - 1).coerceAtLeast(0)
        val hi = (maxOf(h.aEnd, h.aStart + 1) + 1).coerceAtMost(n)
        return (lo until hi).map { fd.beforeOrigin[it] }.filter { it >= 0 }.toSet()
    }
}

/** Short display names for node ids: `file.py::Cls.fn` -> `Cls.fn()`, `route::GET /x` -> `GET /x`. */
object Labels {
    fun of(id: String): String = when {
        id.startsWith("route::") -> id.removePrefix("route::")
        id.endsWith("::<module>") -> id.substringBefore("::")
        else -> id.substringAfter("::") + "()"
    }
}

/** Documentation files: conflicts there are resolved by hand (usually by keeping both entries), never by pulling more commits. */
object Docs {
    private val EXT = setOf("md", "rst", "adoc", "asciidoc")
    private val NAMES = listOf("CHANGES", "CHANGELOG", "HISTORY", "NEWS", "AUTHORS", "RELEASE")
    fun isDoc(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name.substringAfterLast('.', "").lowercase() in EXT || NAMES.any { name.uppercase().startsWith(it) } || path.startsWith("docs/")
    }
}
