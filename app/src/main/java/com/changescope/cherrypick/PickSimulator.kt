package com.changescope.cherrypick

import com.changescope.analysis.Graphify
import com.changescope.analysis.Impact
import com.changescope.analysis.fastLines
import com.changescope.data.SnapshotReader
import com.changescope.domain.AnalysisResult
import com.changescope.domain.ChangeKind
import com.changescope.domain.CodeGraph
import com.changescope.domain.Method
import com.changescope.domain.Snapshot
import com.changescope.insights.Risk
import com.changescope.insights.RiskScore

enum class ConflictKind(val label: String) {
    CONTENT("The commit and the target both changed these lines"),
    MISSING_FILE("The commit edits a file the target does not have"),
    ADD_ADD("The commit adds a file the target already has with other content"),
    MODIFY_DELETE("The commit deletes a file the target has changed")
}

/**
 * A place where git would stop. [causes] are the skipped branch commits that wrote the conflicting lines on the branch:
 * pulling them first removes the conflict. With no causes the target itself changed those lines, so only a manual merge helps.
 */
data class PickConflict(
    val commit: Int, val path: String, val kind: ConflictKind, val baseLines: IntRange?, val function: String?,
    val causes: Set<Int>, val ours: List<String>, val theirs: List<String>
) {
    val targetSide get() = causes.isEmpty()
}

/** The picked code uses [req] but the result does not contain it. [provider] is the skipped commit that adds it, if any. */
/**
 * The result lacks [req]'s target. [atBranchPoint]: it existed where the analysed commits start, so an older commit
 * of the branch (outside the analysed window) added it, or the target removed it since.
 */
data class MissingSymbol(val commit: Int, val req: Requirement, val provider: Int?, val atBranchPoint: Boolean = false) {
    val why get() = if (atBranchPoint) "the target does not have it; it comes from an older commit of the branch, before the analysed ones, or the target removed it"
        else "neither the target nor any analysed commit provides it"
}

/** The result has [req]'s target, but not the version the commit was written against. */
data class VersionMismatch(val commit: Int, val req: Requirement, val targetSignature: String?, val provider: Int?) {
    /** A different parameter list: calls written for the branch's version will likely fail. Otherwise only the body differs. */
    val signature get() = req.signature != null && targetSignature != null && targetSignature != req.signature
}

/** Commit [by] has to come along because commit [needed] relies on it. */
data class Reason(val needed: Int, val by: Int, val kind: DepKind, val detail: String)

/** A later, skipped commit that changes what the plan brings in: often a fix or a revert of it. */
data class FollowUp(val commit: Int, val fix: Boolean, val revert: Boolean, val detail: String)

enum class Verdict(val label: String, val description: String) {
    ALREADY_APPLIED("Already on the target", "The target already contains these changes; cherry-picking would be empty."),
    SAFE("Safe to cherry-pick", "It applies cleanly, and everything it uses is on the target in the version it expects."),
    SAFE_WITH_WARNINGS("Safe, with warnings", "It applies cleanly and nothing it uses is missing; read the warnings before pushing."),
    NEEDS_COMMITS("Needs other commits", "On its own it breaks or conflicts. Cherry-pick the listed commits with it, in this order."),
    CONFLICT("Will conflict", "Even with its dependencies git will stop with conflicts, or a call will not match its target, so a manual fix is needed."),
    DOCS_CONFLICT("Applies, with documentation conflicts", "The code applies cleanly; git will stop on documentation files such as the changelog. Keep both sides there and continue."),
    BLOCKED("Breaks the target", "It uses code the target does not have and no analysed commit provides.")
}

/** The target after applying a set of commits: merged files, conflicts, what is missing or mismatched, and its graph. */
class Simulation(
    val files: Map<String, String>,
    val conflicts: List<PickConflict>,
    val missing: List<MissingSymbol>,
    val mismatches: List<VersionMismatch>,
    val graph: CodeGraph
)

class PickReport(
    val picks: List<Int>,
    /** Every commit to cherry-pick, oldest first: the picks plus what they need. */
    val plan: List<Int>,
    val reasons: List<Reason>,
    val applied: Set<Int>,
    val verdict: Verdict,
    val conflicts: List<PickConflict>,
    val missing: List<MissingSymbol>,
    val signatureMismatches: List<VersionMismatch>,
    val behaviourChanges: List<VersionMismatch>,
    val followUps: List<FollowUp>,
    val impact: AnalysisResult?,
    val risk: RiskScore?,
    val graph: CodeGraph?,
    val passes: Int
) {
    val extra get() = plan - picks.toSet()
}

/**
 * Cherry-pick check. Picked commits are replayed onto the target branch the way git does it (a three-way merge of each
 * changed file: commit parent -> commit, onto the target). The result is graphified, and every function, route and file
 * the picked code uses is looked up in it. Whatever is missing, has another signature, or conflicts is traced back to the
 * branch commit that provides it (by symbol history and line blame); those commits are added and the replay repeats
 * until nothing more is needed. The final replay is compared with the target to show the impact and the tests to run.
 */
object PickSimulator {
    const val MAX_PASSES = 12

    /** Files a commit renamed (old path -> new path): a deleted and an added file that share at least half their lines, as git's rename detection does. */
    fun renames(d: CommitDelta): Map<String, String> {
        val gone = d.files.values.filter { it.deleted && it.before != null }
        val born = d.files.values.filter { it.added && it.after != null }.toMutableList()
        val out = linkedMapOf<String, String>()
        for (g in gone) {
            val best = born.maxByOrNull { com.changescope.analysis.Impact.similarity(g.before!!, it.after!!) } ?: continue
            if (com.changescope.analysis.Impact.similarity(g.before!!, best.after!!) >= RENAME_SIMILARITY) { out[g.path] = best.path; born -= best }
        }
        return out
    }

    private const val RENAME_SIMILARITY = 0.5

    /** Branch commits whose changes the target already has (merged, or cherry-picked under another sha). */
    fun applied(history: BranchHistory, target: Snapshot): Set<Int> {
        val text = target.allText
        return history.deltas.filter { d -> d.files.isNotEmpty() && d.files.values.all { fd -> fileApplied(fd, text[fd.path]?.fastLines()) } }.map { it.index }.toSet()
    }

    private fun fileApplied(fd: FileDelta, ours: List<String>?): Boolean = when {
        fd.after == null -> ours == null
        fd.before == null -> ours != null && (ours == fd.after || containsBlock(ours, fd.after))
        ours == null -> false
        else -> {
            val m = Merge3.merge(fd.before, ours, fd.after)
            (m.clean && m.lines == ours) || fd.hunks.all { h ->
                val inserted = fd.after.subList(h.bStart, h.bEnd)
                if (inserted.any { it.isNotBlank() }) containsBlock(ours, inserted)
                else !containsBlock(ours, fd.before.subList(h.aStart, h.aEnd))
            }
        }
    }

    private fun containsBlock(hay: List<String>, block: List<String>): Boolean {
        val b = block.map { it.trim() }
        if (b.isEmpty()) return true
        val h = hay.map { it.trim() }
        outer@ for (i in 0..h.size - b.size) {
            for (k in b.indices) if (h[i + k] != b[k]) continue@outer
            return true
        }
        return false
    }

    fun simulate(history: BranchHistory, target: Snapshot, set: Set<Int>, applied: Set<Int>, cache: Graphify.ParseCache? = null): Simulation {
        val base = target.allText
        val current = HashMap<String, List<String>?>()
        fun get(path: String): List<String>? = if (path in current) current[path] else base[path]?.fastLines()
        val skipped = { j: Int -> j in set || j in applied }
        val conflicts = mutableListOf<PickConflict>()
        for (i in set.sorted()) {
            val d = history.deltas[i]
            val renames = renames(d)
            for (fd in d.files.values) {
                // A rename is one delete and one add: git merges the old file's changes into the new path.
                if (fd.path in renames.values) continue
                val renamedTo = renames[fd.path]?.let { d.files.getValue(it) }
                if (renamedTo != null && fd.before != null && renamedTo.after != null) {
                    val ours = get(fd.path)
                    if (ours == null) {
                        conflicts += PickConflict(i, renamedTo.path, ConflictKind.MISSING_FILE, null, null,
                            fd.beforeOrigin.filter { it >= 0 }.filterNot { skipped(it) || history.deltas[it].absorbed }.toSet(), emptyList(), renamedTo.after.take(PREVIEW))
                        continue
                    }
                    val m = Merge3.merge(fd.before, ours, renamedTo.after)
                    current[fd.path] = null
                    // Renaming onto a path the target already uses is a rename/add conflict; the target's file stays.
                    val existing = get(renamedTo.path)
                    if (existing != null && existing != m.lines) {
                        conflicts += PickConflict(i, renamedTo.path, ConflictKind.ADD_ADD, null, null, emptySet(), existing.take(PREVIEW), m.lines.take(PREVIEW))
                        continue
                    }
                    current[renamedTo.path] = m.lines
                    for (c in m.conflicts) conflicts += PickConflict(i, renamedTo.path, ConflictKind.CONTENT, c.baseStart until c.baseEnd, fd.functionAt(c.baseStart.coerceAtMost(fd.before.size - 1).coerceAtLeast(0)),
                        DependencyGraph.touchingOrigins(fd, Hunk(c.baseStart, c.baseEnd, 0, 0)).filterNot { skipped(it) || history.deltas[it].absorbed }.toSet(), c.ours.take(PREVIEW), c.theirs.take(PREVIEW))
                    continue
                }
                val ours = get(fd.path)
                when {
                    fd.before == null -> when {
                        ours == null -> current[fd.path] = fd.after
                        ours == fd.after -> {}
                        else -> conflicts += PickConflict(i, fd.path, ConflictKind.ADD_ADD, null, null, emptySet(), ours.take(PREVIEW), fd.after.orEmpty().take(PREVIEW))
                    }
                    fd.after == null -> when {
                        ours == null -> {}
                        ours == fd.before -> current[fd.path] = null
                        else -> {
                            val causes = LineDiff.diff(fd.before, ours).flatMap { DependencyGraph.touchingOrigins(fd, it) }.filterNot { skipped(it) || history.deltas[it].absorbed }.toSet()
                            conflicts += PickConflict(i, fd.path, ConflictKind.MODIFY_DELETE, null, null, causes, ours.take(PREVIEW), emptyList())
                        }
                    }
                    ours == null -> {
                        val causes = fd.beforeOrigin.filter { it >= 0 }.filterNot { skipped(it) || history.deltas[it].absorbed }.toSet()
                        conflicts += PickConflict(i, fd.path, ConflictKind.MISSING_FILE, null, null, causes, emptyList(), fd.after.take(PREVIEW))
                    }
                    else -> {
                        val m = Merge3.merge(fd.before, ours, fd.after)
                        current[fd.path] = m.lines
                        for (c in m.conflicts) {
                            val causes = DependencyGraph.touchingOrigins(fd, Hunk(c.baseStart, c.baseEnd, 0, 0)).filterNot { skipped(it) || history.deltas[it].absorbed }.toSet()
                            conflicts += PickConflict(i, fd.path, ConflictKind.CONTENT, c.baseStart until c.baseEnd, fd.functionAt(c.baseStart.coerceAtMost(fd.before.size - 1).coerceAtLeast(0)),
                                causes, c.ours.take(PREVIEW), c.theirs.take(PREVIEW))
                        }
                    }
                }
            }
        }

        val merged = HashMap<String, String>()
        for ((p, t) in base) if (p !in current) merged[p] = t
        for ((p, l) in current) if (l != null) merged[p] = l.joinToString("\n")
        val files = merged.filterKeys { SnapshotReader.isIncluded(it) }
        val extras = merged.filterKeys { it !in files && SnapshotReader.isExtra(it) }
        val texts = merged.filterKeys { it !in files && it !in extras }
        val graph = Graphify.build(history.repoName, Snapshot("cherry-pick", files, 0, extras, texts), cache = cache)

        val missing = mutableListOf<MissingSymbol>()
        val mismatches = mutableListOf<VersionMismatch>()
        for (i in set.sorted()) {
            val d = history.deltas[i]
            // Code a later pick changes, deletes or moves to another file is not judged against this commit's expectations:
            // the later commit's own requirements describe what the code needs by then.
            val later = set.filter { it > i }.map { history.deltas[it] }
            val laterTouched = later.flatMap { it.touched }.toSet()
            val laterRemovedFiles = later.flatMap { l -> l.files.values.filter { it.deleted }.map { it.path } }.toSet()
            for (req in d.requires) {
                if (req.from !in graph.nodes || req.target in laterTouched || req.target.substringBefore("::") in laterRemovedFiles) continue
                if (req.target !in graph.nodes) {
                    missing += MissingSymbol(i, req, DependencyGraph.providerOf(history.deltas, i, req.target, skipped)?.index, req.target in history.baseIds)
                    continue
                }
                val tSig = HistoryBuilder.signature(graph, req.target)
                val sigDiffers = req.signature != null && tSig != null && tSig != req.signature
                val bodyDiffers = req.bodyHash != null && HistoryBuilder.bodyHash(graph, req.target) != req.bodyHash
                if (!sigDiffers && !bodyDiffers) continue
                val provider = history.deltas.subList(0, i).lastOrNull { j ->
                    !skipped(j.index) && !j.absorbed && j.changes.any { it.id == req.target && it.kind == ChangeKind.MODIFIED && (!sigDiffers || it.sigAfter == req.signature) }
                }
                mismatches += VersionMismatch(i, req, tSig, provider?.index)
            }
        }
        return Simulation(merged, conflicts, missing.distinctBy { it.commit to it.req.target }, mismatches.distinctBy { it.commit to it.req.target }, graph)
    }

    /**
     * Finds the smallest set of branch commits that makes [picks] apply and link on [target], then reports on it.
     * [targetGraph] is the target's own graph, for the impact of the final result.
     */
    fun plan(history: BranchHistory, target: Snapshot, targetGraph: CodeGraph, picks: Set<Int>, progress: (String) -> Unit = {}): PickReport {
        val applied = applied(history, target)
        val active = picks - applied
        if (active.isEmpty()) {
            return PickReport(picks.sorted(), emptyList(), emptyList(), applied, Verdict.ALREADY_APPLIED, emptyList(), emptyList(), emptyList(), emptyList(),
                emptyList(), null, null, null, 0)
        }
        val cache = Graphify.ParseCache()
        val set = sortedSetOf<Int>().apply { addAll(active) }
        val reasons = mutableListOf<Reason>()
        var passes = 0
        var sim: Simulation
        while (true) {
            passes++
            progress("Replaying ${set.size} commit${if (set.size == 1) "" else "s"} onto the target (pass $passes)")
            sim = simulate(history, target, set, applied, cache)
            val adds = linkedMapOf<Int, MutableList<Reason>>()
            fun need(r: Reason) { if (r.by !in set) adds.getOrPut(r.by) { mutableListOf() }.let { l -> if (l.none { it.kind == r.kind && it.detail == r.detail }) l += r } }
            fun short(i: Int) = history.deltas[i].commit.short
            for (m in sim.missing) m.provider?.let {
                need(Reason(m.commit, it, DepKind.SYMBOL, "${short(m.commit)}: ${Labels.of(m.req.from)} uses ${Labels.of(m.req.target)}, which ${short(it)} adds"))
            }
            for (mm in sim.mismatches.filter { it.signature }) mm.provider?.let {
                need(Reason(mm.commit, it, DepKind.SIGNATURE, "${short(mm.commit)}: ${Labels.of(mm.req.from)} calls ${mm.req.signature}; the target has ${mm.targetSignature}, and ${short(it)} makes that change"))
            }
            for (c in sim.conflicts) if (!Docs.isDoc(c.path)) for (j in c.causes) {
                need(Reason(c.commit, j, DepKind.TEXT, "${short(c.commit)}: edits ${c.path}${c.function?.let { " ($it)" } ?: ""} where ${short(j)} changed the lines first, so git would conflict"))
            }
            if (adds.isEmpty() || passes >= MAX_PASSES) break
            set += adds.keys
            reasons += adds.values.flatten()
        }

        val unresolved = sim.missing
        val semantic = sim.mismatches.filter { it.signature }
        val behaviour = sim.mismatches.filter { !it.signature }
        val followUps = followUps(history, set, applied)
        progress("Measuring the impact on the target")
        val impact = Impact.analyze(targetGraph, sim.graph, Method.COMBINED)
        val risk = Risk.score(impact, sim.graph)
        val codeConflicts = sim.conflicts.filterNot { Docs.isDoc(it.path) }
        val verdict = when {
            unresolved.isNotEmpty() -> Verdict.BLOCKED
            codeConflicts.isNotEmpty() || semantic.isNotEmpty() -> Verdict.CONFLICT
            sim.conflicts.isNotEmpty() -> Verdict.DOCS_CONFLICT
            set.size > active.size -> Verdict.NEEDS_COMMITS
            behaviour.isNotEmpty() || followUps.isNotEmpty() || set.any { history.deltas[it].commit.isMerge || history.deltas[it].nonLinear } -> Verdict.SAFE_WITH_WARNINGS
            else -> Verdict.SAFE
        }
        return PickReport(picks.sorted(), set.toList(), reasons, applied, verdict, sim.conflicts, unresolved, semantic, behaviour, followUps, impact, risk, sim.graph, passes)
    }

    /** Skipped commits after a planned one that edit its lines or its functions: likely fixes, reverts or follow-up work. */
    fun followUps(history: BranchHistory, plan: Set<Int>, applied: Set<Int>): List<FollowUp> {
        if (plan.isEmpty()) return emptyList()
        val out = mutableListOf<FollowUp>()
        for (d in history.deltas) {
            if (d.index in plan || d.index in applied || d.index < plan.min() || d.absorbed) continue
            val earlier = plan.filter { it < d.index }
            // Changelog entries next to each other say nothing about the code, so documentation files are not counted.
            val byLines = d.files.values.filter { fd -> fd.before != null && !Docs.isDoc(fd.path) && fd.hunks.any { h -> DependencyGraph.touchingOrigins(fd, h).any { it in earlier } } }.map { it.path }
            val bySymbols = d.touched.filter { id -> earlier.any { p -> id in history.deltas[p].added || id in history.deltas[p].modified } }
            if (byLines.isEmpty() && bySymbols.isEmpty()) continue
            val msg = d.commit.message
            val what = (bySymbols.map { Labels.of(it) } + byLines).distinct().take(4).joinToString()
            out += FollowUp(d.index, Risk.isFix(msg), msg.startsWith("Revert", ignoreCase = true), "${d.commit.short} changes $what, which the plan brings in")
        }
        return out
    }

    /** The git commands that perform the plan. */
    fun commands(history: BranchHistory, report: PickReport, targetBranch: String): String = buildString {
        appendLine("git fetch origin")
        appendLine("git switch $targetBranch")
        val normal = report.plan.filter { !history.deltas[it].commit.isMerge }
        if (normal.size == report.plan.size) appendLine("git cherry-pick -x " + report.plan.joinToString(" ") { history.deltas[it].commit.sha })
        else for (i in report.plan) {
            val c = history.deltas[i].commit
            appendLine(if (c.isMerge) "git cherry-pick -x -m 1 ${c.sha}" else "git cherry-pick -x ${c.sha}")
        }
    }.trim()

    fun markdown(history: BranchHistory, report: PickReport, targetBranch: String, sourceBranch: String): String = buildString {
        fun c(i: Int) = history.deltas[i].commit
        fun line(i: Int) = "`${c(i).short}` ${c(i).message}"
        appendLine("# Cherry-pick check: ${history.repoName}")
        appendLine()
        appendLine("| Field | Value |")
        appendLine("|---|---|")
        appendLine("| From branch | `$sourceBranch` |")
        appendLine("| Onto branch | `$targetBranch` |")
        appendLine("| Picked | ${report.picks.joinToString { "`${c(it).short}`" }} |")
        appendLine("| Verdict | **${report.verdict.label}**: ${report.verdict.description} |")
        report.risk?.let { appendLine("| Change risk on target | ${"%.2f".format(it.value)} (${it.level.name.lowercase()}) |") }
        appendLine()
        if (report.plan.isNotEmpty()) {
            appendLine("## Commits to cherry-pick, in order")
            report.plan.forEach { appendLine("- ${line(it)}${if (it in report.picks) " (picked)" else " (required)"}") }
            appendLine()
        }
        if (report.reasons.isNotEmpty()) {
            appendLine("## Why the extra commits are needed")
            report.reasons.forEach { appendLine("- **${c(it.by).short}** (${it.kind.label}): ${it.detail}") }
            appendLine()
        }
        val alreadyIn = report.picks.filter { it in report.applied }
        if (alreadyIn.isNotEmpty()) { appendLine("## Already on the target"); alreadyIn.forEach { appendLine("- ${line(it)}") }; appendLine() }
        if (report.conflicts.isNotEmpty()) {
            appendLine("## Conflicts git will report")
            report.conflicts.forEach { k ->
                appendLine("- `${k.path}`${k.function?.let { " in `$it`" } ?: ""}${k.baseLines?.let { " (lines ${it.first + 1}-${it.last + 1})" } ?: ""}: ${k.kind.label}" +
                    if (k.targetSide) "; the target changed these lines itself, so resolve by hand." else "; caused by ${k.causes.joinToString { "`${c(it).short}`" }}.")
            }
            appendLine()
        }
        if (report.missing.isNotEmpty()) {
            appendLine("## Missing on the target")
            report.missing.forEach { appendLine("- ${Labels.of(it.req.from)} in `${c(it.commit).short}` uses ${Labels.of(it.req.target)}: ${it.why}.") }
            appendLine()
        }
        if (report.signatureMismatches.isNotEmpty()) {
            appendLine("## Calls that will not match")
            report.signatureMismatches.forEach { appendLine("- ${Labels.of(it.req.from)} calls `${it.req.signature}`, but the target has `${it.targetSignature}`.") }
            appendLine()
        }
        if (report.behaviourChanges.isNotEmpty()) {
            appendLine("## Different behaviour than on the branch")
            report.behaviourChanges.forEach { m ->
                appendLine("- ${Labels.of(m.req.from)} calls ${Labels.of(m.req.target)}, whose body on the target differs from the branch" +
                    (m.provider?.let { " (changed by `${c(it).short}`, not picked)" } ?: " (changed on the target)") + ".")
            }
            appendLine()
        }
        if (report.followUps.isNotEmpty()) {
            appendLine("## Later commits that touch the same code")
            report.followUps.forEach { f -> appendLine("- ${line(f.commit)}${if (f.revert) " **(revert)**" else if (f.fix) " **(fix)**" else ""}: ${f.detail}") }
            appendLine()
        }
        report.impact?.let { r ->
            appendLine("## Impact on the target")
            appendLine("- ${r.changedIds.size} changed nodes, ${r.affectedIds.size} affected")
            r.ranking.filter { it.overlap.isNotEmpty() || it.distance != null }.take(10).forEach { appendLine("- run `${it.test.id}` (score ${"%.1f".format(it.score)})") }
            appendLine()
        }
        if (report.plan.isNotEmpty() && report.verdict != Verdict.BLOCKED) {
            appendLine("## Commands")
            appendLine("```")
            appendLine(commands(history, report, targetBranch))
            appendLine("```")
            appendLine()
        }
        appendLine("## Limits")
        appendLine("- Static check: code is read, not run. Calls built at runtime, configuration and database schema changes are not traced; run the tests after picking.")
        appendLine("- Conflicts are predicted with a three-way line merge like git's default; git's rename detection and merge options can differ in edge cases.")
    }

    private const val PREVIEW = 12
}
