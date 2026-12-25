package com.changescope

import com.changescope.analysis.Graphify
import com.changescope.cherrypick.HistoryBuilder
import com.changescope.cherrypick.PickSimulator
import com.changescope.data.BranchCommit
import com.changescope.data.SnapshotReader
import com.changescope.domain.Snapshot
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Manual research check: predicts, for every non-merge commit in a branch window, which files `git cherry-pick` of that
 * commit alone onto a target ref will conflict in. Compare the output with real git (docs/RESEARCH_RESULTS.md shows how).
 *
 * DELTA_GIT_REPO=<local clone> DELTA_COMMITS=<file: sha|parents,comma|author|date|message per line, oldest first>
 * DELTA_TARGET=<ref> DELTA_OUT=<output file>
 */
class CherryPickGitCheck {
    @Test fun predictConflicts() {
        val repo = System.getenv("DELTA_GIT_REPO"); assumeTrue(repo != null)
        val dir = File(repo!!)
        val zips = File(System.getenv("DELTA_OUT")!!).parentFile.resolve("zips").apply { mkdirs() }
        fun snap(ref: String): Snapshot {
            val f = File(zips, ref.replace('/', '_') + ".zip")
            if (!f.isFile) ProcessBuilder("git", "archive", "--prefix=x/", "-o", f.absolutePath, ref).directory(dir).start().waitFor()
            return SnapshotReader.read(ref, f.inputStream(), allText = true)
        }
        val commits = File(System.getenv("DELTA_COMMITS")!!).readLines().filter { it.isNotBlank() }.map { l ->
            l.split("|", limit = 5).let { BranchCommit(it[0], it[4], it[2], it[3], it[1].split(",")) }
        }
        val t0 = System.nanoTime()
        val target = snap(System.getenv("DELTA_TARGET")!!)
        val b = HistoryBuilder("check", snap(commits.first().parents.first()), target)
        for (c in commits) b.add(c, snap(c.sha)) { snap(it) }
        val h = b.build()
        val buildMs = (System.nanoTime() - t0) / 1_000_000
        val applied = PickSimulator.applied(h, target)
        val out = StringBuilder()
        var simMs = 0L
        for (d in h.deltas) {
            if (d.commit.isMerge) continue
            val s0 = System.nanoTime()
            val sim = PickSimulator.simulate(h, target, setOf(d.index), applied)
            simMs += (System.nanoTime() - s0) / 1_000_000
            out.appendLine(d.commit.sha + "|" + sim.conflicts.map { it.path }.distinct().sorted().joinToString(","))
        }
        File(System.getenv("DELTA_OUT")!!).writeText(out.toString())
        // The full check per commit: verdict and the commits to cherry-pick, in order (replayed with git by the script).
        val targetGraph = Graphify.build("check", target)
        val plans = StringBuilder()
        for (d in h.deltas) {
            if (d.commit.isMerge || d.index in applied) continue
            val r = PickSimulator.plan(h, target, targetGraph, setOf(d.index))
            plans.appendLine(listOf(d.commit.sha, r.verdict.name, r.plan.joinToString(",") { h.deltas[it].commit.sha + (if (h.deltas[it].commit.isMerge) ":m" else "") },
                r.conflicts.map { it.path }.distinct().sorted().joinToString(","),
                r.missing.joinToString(";") { it.toString() }).joinToString("|"))
        }
        File(System.getenv("DELTA_OUT") + ".plans").writeText(plans.toString())
        File(System.getenv("DELTA_OUT") + ".timing").writeText("history_ms=$buildMs commits=${commits.size} simulate_ms_total=$simMs applied=${applied.size}\n")
    }
}
