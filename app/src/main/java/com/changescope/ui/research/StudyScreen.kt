package com.changescope.ui.research

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.changescope.research.HistoryStudy
import com.changescope.ui.AppViewModel
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.Divider
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Segmented
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

private val PAIR_OPTIONS = listOf(5, 10, 20)

/** Replays DELTA over recent history and exports a CSV for the research paper. */
@Composable
fun StudyScreen(vm: AppViewModel, projectId: Long) {
    val p = vm.project(projectId) ?: return
    LaunchedEffect(projectId) { vm.ensureCommits(projectId); vm.ci.load(projectId); vm.insights.load(projectId) }
    val study = vm.studies[projectId]
    var pairs by rememberSaveable { mutableIntStateOf(PAIR_OPTIONS[1]) }
    val ctx = LocalContext.current
    Page("Research study", p.fullName, onBack = { vm.back() }) {
        Text("Analyses each of the last N commits against its parent and records change size, impact-set size, test reachability and analysis time. " +
            "Each snapshot is downloaded once (about 0.5 to 5 MB). No accuracy is claimed: that needs real pass/fail labels.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Panel {
            SectionLabel("Commit pairs")
            Segmented(PAIR_OPTIONS, pairs, { "$it" }, { pairs = it })
            PrimaryButton("Run study", { vm.runStudy(projectId, pairs) }, enabled = study == null || study.done >= study.total || study.error != null)
        }
        CiSection(vm, p)
        RiskSection(vm, p)
        if (study != null) {
            Panel {
                Text("${study.done} of ${study.total} pairs", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(progress = { if (study.total == 0) 0f else study.done.toFloat() / study.total }, modifier = Modifier.fillMaxWidth(),
                    color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {})
                study.error?.let { Banner(it, BannerKind.ERROR) }
            }
            if (study.rows.isNotEmpty()) {
                val rows = study.rows
                Panel {
                    SectionLabel("Summary")
                    KeyValue("Median impact", "%.1f%% of the graph".format(rows.map { it.impactRatio }.sorted()[rows.size / 2] * 100))
                    KeyValue("Mean affected", "%.1f nodes".format(rows.map { it.affected }.average()))
                    KeyValue("Tests reached", "%.1f of %d on average".format(rows.map { it.testsHit }.average(), rows.first().testsTotal))
                    KeyValue("Analysis time", "%.0f ms mean, %d ms max".format(rows.map { it.analysisMs }.average(), rows.maxOf { it.analysisMs }))
                    SecondaryButton("Share CSV", {
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv")
                            .putExtra(Intent.EXTRA_SUBJECT, "delta-study-${p.repo}.csv").putExtra(Intent.EXTRA_TEXT, HistoryStudy.csv(rows)), "Share study"))
                    })
                }
                Panel(padding = 0.dp) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        androidx.compose.foundation.layout.Column {
                            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                listOf("Target" to 70, "Files" to 44, "Changed" to 60, "Affected" to 64, "Impact" to 60, "Tests hit" to 64, "ms" to 50, "Message" to 260).forEach { (h, w) ->
                                    Text(h, Modifier.width(w.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = Palette.Muted)
                                }
                            }
                            rows.forEach { r ->
                                Divider()
                                Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    listOf(r.target to 70, "${r.filesChanged}" to 44, "${r.nodesChanged}" to 60, "${r.affected}" to 64,
                                        "%.1f%%".format(r.impactRatio * 100) to 60, "${r.testsHit}" to 64, "${r.analysisMs}" to 50, r.message to 260).forEach { (v, w) ->
                                        Text(v, Modifier.width(w.dp), style = MonoSmall, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val CI_WINDOW = 20

/** CI ground truth from GitHub Actions and the APFD evaluation of DELTA's rankings against it. */
@Composable
private fun CiSection(vm: AppViewModel, p: com.changescope.domain.Project) {
    val ctx = LocalContext.current
    val window = vm.commits(p.id).takeLast(CI_WINDOW)
    val fetch = vm.ci.fetch[p.id]
    val stored = vm.ci.commits[p.id].orEmpty()
    val eval = vm.ci.evaluation[p.id]
    SectionLabel("CI ground truth (GitHub Actions)")
    Panel {
        Text("Reads the GitHub Actions results of the last $CI_WINDOW commits: pytest, vitest, jest and Playwright failures from the job logs. " +
            "With these real outcomes DELTA measures how early each ranking method finds the failing tests (APFD).",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        if (!vm.services.signedIn) Banner("Logs need GitHub sign-in. Signed out, only job-level pass or fail is read, which cannot name failing tests.", BannerKind.WARN) {
            com.changescope.ui.components.LinkButton("Settings", { vm.open(com.changescope.ui.Screen.Settings) })
        }
        KeyValue("Fetched", "${window.count { it.sha in stored }} of ${window.size} commits")
        KeyValue("With failures", "${window.mapNotNull { stored[it.sha] }.count { it.failedJobs > 0 }} commits, ${window.mapNotNull { stored[it.sha] }.sumOf { it.failingTests }} failing tests named")
        if (fetch?.running == true) {
            LinearProgressIndicator(progress = { if (fetch.total == 0) 1f else fetch.done.toFloat() / fetch.total }, modifier = Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {})
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Fetch CI results", { vm.ci.fetch(p, window) }, enabled = window.isNotEmpty())
            PrimaryButton("Evaluate rankings", { vm.ci.evaluate(p, window) }, enabled = stored.isNotEmpty() && eval?.running != true)
        }
        fetch?.error?.let { Banner(it, BannerKind.ERROR) }
    }
    window.reversed().mapNotNull { stored[it.sha]?.let { s -> it to s } }.filter { it.second.failedJobs > 0 }.take(8).forEach { (c, s) ->
        Panel {
            Text("${c.short}  ${c.message}", style = MonoSmall, maxLines = 1)
            s.jobs.filter { it.conclusion == "failure" }.forEach { j ->
                Text("Failed job: ${j.name}", style = MaterialTheme.typography.bodySmall, color = Palette.Bad)
                j.log?.failures?.take(5)?.forEach { f -> Text("  ${f.file ?: ""} ${f.name}", style = MonoSmall) }
                j.log?.failedFiles?.forEach { f -> Text("  $f (whole file failed)", style = MonoSmall) }
                if (j.log == null) Text("  log not read (sign in to read logs)", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
            }
        }
    }
    if (eval != null) Panel {
        Text("Ranking evaluation", style = MaterialTheme.typography.titleMedium)
        if (eval.running) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken)
        eval.error?.let { Banner(it, BannerKind.ERROR) }
        if (!eval.running && eval.environment > 0) Text("${eval.environment} commit${if (eval.environment == 1) "" else "s"} failed only with whole-file errors (for example pytest collection or import errors). " +
            "Those come from the CI environment rather than the change, so they are reported but not ranked.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        if (!eval.running && eval.pairs.isEmpty()) Text(
            if (eval.considered == 0) "No fetched commit has failing tests, so there is nothing to rank against. Real failures are rare in healthy repositories; fetch older commits or another repository."
            else "Commits with failures were found, but their failing tests could not be matched to tests DELTA found statically.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        if (eval.pairs.isNotEmpty()) {
            KeyValue("Pairs", "${eval.pairs.size} with failing tests")
            val summary = com.changescope.research.Evaluation.summary(eval.pairs)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("Method" to 150, "APFD" to 56, "1st fail" to 56, "Recall@10" to 70).forEach { (h, w) -> Text(h, Modifier.width(w.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = Palette.Muted) }
            }
            summary.forEach { (m, sc) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(m to 150, "%.2f".format(sc.apfd) to 56, "${sc.firstFail}" to 56, "%.0f%%".format(sc.recallAtK * 100) to 70).forEach { (v, w) -> Text(v, Modifier.width(w.dp), style = MonoSmall, maxLines = 1) }
                }
            }
            Text("Static test links and few labelled commits: treat these numbers as a measurement on this repository, not a general result.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
            SecondaryButton("Share CSV", {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv")
                    .putExtra(Intent.EXTRA_SUBJECT, "delta-apfd-${p.repo}.csv").putExtra(Intent.EXTRA_TEXT, com.changescope.research.Evaluation.csv(eval.pairs)), "Share evaluation"))
            })
        }
    }
}

/** Validates the change-risk score against later fix commits (SZZ-style labels) with ROC AUC. */
@Composable
private fun RiskSection(vm: AppViewModel, p: com.changescope.domain.Project) {
    val st = vm.ci.risk[p.id]
    val mined = vm.insights.history[p.id]?.size ?: 0
    SectionLabel("Risk score validation")
    Panel {
        Text("Scores each recent commit with DELTA's risk score (${com.changescope.insights.Risk.VERSION}) and checks whether a later commit with a fix-like message " +
            "touched the same files within 10 commits. AUC 0.5 means no better than chance; 1.0 means every later-fixed commit scored higher than every other.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        KeyValue("Mined history", "$mined commits" + if (mined == 0) " (mine it in Insights first)" else "")
        if (st?.running == true) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken)
        else SecondaryButton("Validate risk score", { vm.ci.validateRisk(p, vm.commits(p.id).takeLast(CI_WINDOW)) }, enabled = mined > 1)
        st?.error?.let { Banner(it, BannerKind.ERROR) }
        st?.let { s ->
            if (s.rows.isNotEmpty()) {
                KeyValue("Commits scored", "${s.rows.size}, ${s.rows.count { it.laterFixed }} later fixed")
                KeyValue("ROC AUC", s.auc?.let { "%.2f".format(it) } ?: "needs both fixed and unfixed commits")
                s.rows.sortedByDescending { it.risk }.take(10).forEach { r ->
                    Text("%.2f  %s  %s%s".format(r.risk, r.sha, r.message.take(48), if (r.laterFixed) "  (later fixed)" else ""), style = MonoSmall, maxLines = 1)
                }
            }
        }
    }
}
