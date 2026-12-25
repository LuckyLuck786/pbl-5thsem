package com.changescope

import com.changescope.analysis.Graphify
import com.changescope.cherrypick.BranchHistory
import com.changescope.cherrypick.ConflictKind
import com.changescope.cherrypick.DepKind
import com.changescope.cherrypick.HistoryBuilder
import com.changescope.cherrypick.LineDiff
import com.changescope.cherrypick.Merge3
import com.changescope.cherrypick.PickSimulator
import com.changescope.cherrypick.Verdict
import com.changescope.data.BranchCommit
import com.changescope.data.GitHubClient
import com.changescope.domain.RepoRef
import com.changescope.domain.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scenario: a feature branch has commits 1-20. Commits 1-10 are already on main. From 11-20 only commit 13 is
 * wanted. Commit 13 uses send_otp (added by 11), calls issue_tokens with the two-argument signature 12 introduced, and
 * edits a line 12 wrote. Commit 15 later fixes 13. The check must say: not safe alone, pull 11 and 12 with it, watch 15.
 */
class CherryPickTest {
    private val auth0 = """
def hash_pw(p):
    return p[::-1]


def issue_tokens(user):
    return {"user": user}


def login(user, pw):
    h = hash_pw(pw)
    return issue_tokens(user)
""".trimStart()

    private val routes0 = """
from api.auth import login


def handle_login(req):
    return login(req["user"], req["pw"])
""".trimStart()

    private val test0 = """
from api.auth import login


def test_login():
    assert login("a", "b")["user"] == "a"
""".trimStart()

    private val base = mapOf("api/auth.py" to auth0, "api/routes.py" to routes0, "api/tests/test_auth.py" to test0, "README.md" to "# Shop\n")

    /** Cumulative states after each of the 20 commits (index 0 = commit 1). */
    private val states: List<Pair<String, Map<String, String>>> by lazy {
        val out = mutableListOf<Pair<String, Map<String, String>>>()
        var cur = base
        for (k in 1..10) { cur = cur + ("api/feature_$k.py" to "def feature_$k():\n    return $k\n"); out += "Add feature $k" to cur }
        // 11: adds send_otp.
        cur = cur + ("api/auth.py" to cur.getValue("api/auth.py") + "\n\ndef send_otp(user):\n    return \"otp-\" + user\n"); out += "Add one-time passwords" to cur
        // 12: issue_tokens gains a parameter; login's call is updated.
        cur = cur + ("api/auth.py" to cur.getValue("api/auth.py").replace("def issue_tokens(user):\n    return {\"user\": user}", "def issue_tokens(user, opts):\n    return {\"user\": user, \"opts\": opts}")
            .replace("    return issue_tokens(user)", "    return issue_tokens(user, {})")); out += "Pass options to issue_tokens" to cur
        // 13: the wanted commit. New verify route using 11 and 12, and an edit of 12's line in login.
        cur = cur + ("api/routes.py" to cur.getValue("api/routes.py") + "\n\ndef verify(req):\n    code = send_otp(req[\"user\"])\n    return issue_tokens(req[\"user\"], {\"otp\": code})\n")
        cur = cur + ("api/routes.py" to cur.getValue("api/routes.py").replace("from api.auth import login", "from api.auth import login, send_otp, issue_tokens"))
        cur = cur + ("api/auth.py" to cur.getValue("api/auth.py").replace("    return issue_tokens(user, {})", "    return issue_tokens(user, {\"via\": \"password\"})")); out += "Verify one-time passwords" to cur
        // 14: unrelated.
        cur = cur + ("api/feature_14.py" to "def feature_14():\n    return 14\n"); out += "Add feature 14" to cur
        // 15: fixes 13's verify.
        cur = cur + ("api/routes.py" to cur.getValue("api/routes.py").replace("    code = send_otp(req[\"user\"])", "    code = send_otp(req[\"user\"]) or \"\"")); out += "Fix verify when no code is sent" to cur
        // 16-20: unrelated.
        for (k in 16..20) { cur = cur + ("api/feature_$k.py" to "def feature_$k():\n    return $k\n"); out += "Add feature $k" to cur }
        out
    }

    private fun sha(k: Int) = "c%02d".format(k)

    private fun history(): BranchHistory {
        val b = HistoryBuilder("acme/shop", snap("base", base))
        states.forEachIndexed { i, (msg, files) -> b.add(BranchCommit(sha(i + 1), msg, "dev", "2026-12-01", listOf(if (i == 0) "base" else sha(i))), snap(sha(i + 1), files)) }
        return b.build()
    }

    private fun snap(sha: String, files: Map<String, String>) =
        Snapshot(sha, files.filterKeys { Graphify.isSupported(it) }, 0, emptyMap(), files.filterKeys { !Graphify.isSupported(it) })

    /** main = the branch after commit 10, plus its own README edit. */
    private val main by lazy { states[9].second + ("README.md" to "# Shop\n\nRelease notes live in CHANGELOG.\n") }

    private fun plan(target: Map<String, String>, vararg picks: Int) =
        history().let { h -> h to PickSimulator.plan(h, snap("main", target), Graphify.build("acme/shop", snap("main", target)), picks.map { it - 1 }.toSet()) }

    @Test fun diffAndMergeBehaveLikeGit() {
        val a = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf(com.changescope.cherrypick.Hunk(2, 3, 2, 4)), LineDiff.diff(a, listOf("a", "b", "X", "Y", "d", "e")))
        val clean = Merge3.merge(a, listOf("A", "b", "c", "d", "e"), listOf("a", "b", "c", "d", "E"))
        assertTrue(clean.clean); assertEquals(listOf("A", "b", "c", "d", "E"), clean.lines)
        val clash = Merge3.merge(a, listOf("a", "b", "1", "d", "e"), listOf("a", "b", "2", "d", "e"))
        assertEquals(1, clash.conflicts.size)
        assertFalse("adjacent edits conflict, as in git", Merge3.merge(a, listOf("a", "B", "c", "d", "e"), listOf("a", "b", "C", "d", "e")).clean)
    }

    @Test fun branchDependenciesComeFromSymbolsSignaturesAndBlame() {
        val h = history()
        val kinds = h.deps.filter { it.from == 12 }.groupBy { it.on }.mapValues { (_, d) -> d.map { it.kind }.toSet() }
        assertTrue(kinds.toString(), DepKind.SYMBOL in kinds.getValue(10))
        assertTrue(kinds.toString(), DepKind.SIGNATURE in kinds.getValue(11))
        assertTrue(kinds.toString(), DepKind.TEXT in kinds.getValue(11))
        assertEquals(setOf(10, 11), h.hardClosure(12).filter { it >= 10 }.toSet())
        assertTrue("15 depends on 13", h.dependents(12).any { it.from == 14 })
    }

    @Test fun commitsAlreadyOnTheTargetAreRecognised() {
        val h = history()
        assertEquals((0..9).toSet(), PickSimulator.applied(h, snap("main", main)))
        assertEquals(Verdict.ALREADY_APPLIED, plan(main, 3).second.verdict)
    }

    @Test fun pickingOnlyCommit13NeedsCommits11And12() {
        val (h, r) = plan(main, 13)
        assertEquals(Verdict.NEEDS_COMMITS, r.verdict)
        assertEquals(listOf(10, 11, 12), r.plan)
        val why = r.reasons.groupBy { it.by }.mapValues { (_, rs) -> rs.map { it.kind }.toSet() }
        assertTrue(why.toString(), DepKind.SYMBOL in why.getValue(10))
        assertTrue(why.toString(), why.getValue(11).any { it == DepKind.SIGNATURE || it == DepKind.TEXT })
        assertTrue("clean once 11 and 12 come along: ${r.conflicts}", r.conflicts.isEmpty())
        assertTrue("15 fixes 13: ${r.followUps}", r.followUps.any { it.commit == 14 && it.fix })
        assertTrue(r.impact!!.changedIds.any { it.endsWith("routes.py::verify") })
        assertTrue(PickSimulator.commands(h, r, "main").contains("git cherry-pick -x c11 c12 c13"))
        assertTrue(PickSimulator.markdown(h, r, "main", "feature").contains("Needs other commits"))
    }

    @Test fun anUnrelatedCommitIsSafeAlone() {
        val r = plan(main, 14).second
        assertEquals(Verdict.SAFE, r.verdict)
        assertEquals(listOf(13), r.plan)
    }

    @Test fun targetSideEditsAreRealConflicts() {
        val diverged = main + ("api/auth.py" to main.getValue("api/auth.py").replace("    return issue_tokens(user)", "    return issue_tokens(user)  # audited"))
        val r = plan(diverged, 13).second
        assertEquals(Verdict.CONFLICT, r.verdict)
        assertTrue(r.conflicts.toString(), r.conflicts.any { it.path == "api/auth.py" && it.kind == ConflictKind.CONTENT && it.targetSide })
    }

    @Test fun codeNoCommitProvidesBlocksThePick() {
        // main dropped hash_pw; commit 13's login edit keeps calling it, and no branch commit adds it.
        val noHash = main + ("api/auth.py" to main.getValue("api/auth.py").replace("def hash_pw(p):\n    return p[::-1]\n\n\n", "")
            .replace("    h = hash_pw(pw)\n", "    h = pw\n"))
        val r = plan(noHash, 11, 12, 13).second
        assertTrue(r.verdict.toString(), r.verdict == Verdict.BLOCKED || r.verdict == Verdict.CONFLICT)
    }

    @Test fun compareAsksGitHubForTheNewestCommits() {
        // expressjs/express 4.x...master has 329 commits. With per_page=100 GitHub returns the oldest 100, so the window missed the newest.
        val url = GitHubClient().compareUrl(RepoRef("expressjs", "express"), "4.x", "master")
        assertEquals("https://api.github.com/repos/expressjs/express/compare/4.x...master", url)
    }
}
