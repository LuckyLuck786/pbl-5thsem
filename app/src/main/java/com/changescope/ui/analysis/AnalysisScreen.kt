package com.changescope.ui.analysis

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.changescope.analysis.Engine
import com.changescope.analysis.Report
import com.changescope.domain.AnalysisRecord
import com.changescope.domain.AnalysisResult
import com.changescope.domain.ChangeKind
import com.changescope.domain.FixtureRepo
import com.changescope.domain.JobStatus
import com.changescope.domain.Outcome
import com.changescope.domain.Project
import com.changescope.domain.Ranked
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.CoverageTag
import com.changescope.ui.components.Divider
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.OutcomeTag
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.ScoreBar
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Segmented
import com.changescope.ui.components.Skeleton
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.components.StatusTag
import com.changescope.ui.components.Tag
import com.changescope.ui.components.formatDuration
import com.changescope.ui.components.formatTime
import com.changescope.ui.graph.GraphView
import com.changescope.ui.graph.NodeKindTag
import com.changescope.ui.graph.nodeLabel
import com.changescope.execution.Worker
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

private val TABS = listOf("Summary", "Changes", "Graph", "Tests", "Run", "Report")

@Composable
fun AnalysisScreen(vm: AppViewModel, id: Long) {
    val rec = vm.record(id) ?: return
    val p = vm.project(rec.projectId)
    if (p == null) {
        Page("Analysis #$id", onBack = { vm.back() }) { EmptyState("Project deleted", "This analysis belonged to a project that no longer exists.") }
        return
    }
    val repo = vm.repo(p)
    LaunchedEffect(id, rec.status) { vm.ensureResult(id) }
    var tab by rememberSaveable(id) { mutableIntStateOf(0) }

    Page("Analysis #$id", "${p.name}  ${rec.base}..${rec.target}", onBack = { vm.back() }, actions = {
        StatusTag(rec.status); Spacer(Modifier.width(8.dp))
    }) {
        when (rec.status) {
            JobStatus.QUEUED, JobStatus.RUNNING -> Progress(vm, rec)
            JobStatus.FAILED -> {
                Banner(rec.error ?: "The analysis failed.", BannerKind.ERROR) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (repo.indexOf(rec.base) > repo.indexOf(rec.target)) PrimaryButton("Swap and retry", { vm.retry(rec, swap = true) })
                        SecondaryButton("Retry", { vm.retry(rec) })
                        LinkButton("Edit inputs", { vm.replace(Screen.NewAnalysis(rec.projectId, rec.base, rec.target)) })
                    }
                }
                Text("Retries create a new run; this one stays in history with its error.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                JobLog(rec)
            }
            JobStatus.CANCELLED -> {
                Banner("This analysis was cancelled before it finished.", BannerKind.WARN) { SecondaryButton("Retry", { vm.retry(rec) }) }
                JobLog(rec)
            }
            JobStatus.COMPLETED -> {
                val r = vm.result(id)
                ScrollableTabRow(
                    selectedTabIndex = tab, edgePadding = 0.dp, containerColor = Palette.Paper, contentColor = Palette.Accent,
                    indicator = { pos -> TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[tab]), color = Palette.Accent) },
                    divider = { Divider() }
                ) {
                    TABS.forEachIndexed { i, t ->
                        Tab(tab == i, { tab = i }, text = { Text(t, color = if (tab == i) Palette.Accent else Palette.Muted) })
                    }
                }
                if (r == null) { SkeletonPanel(4); SkeletonPanel(3) }
                else when (tab) {
                    0 -> SummaryTab(vm, rec, r)
                    1 -> ChangesTab(r)
                    2 -> GraphView(r, repo.tests)
                    3 -> TestsTab(r)
                    4 -> RunTab(vm, rec, r, repo)
                    5 -> ReportTab(vm, p, rec, r)
                }
            }
        }
    }
}

@Composable
private fun Progress(vm: AppViewModel, rec: AnalysisRecord) {
    val current = AppViewModel.STAGES.indexOf(rec.stage).coerceAtLeast(0)
    Panel {
        Text("Analysis in progress", style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(
            progress = { (current + 1f) / AppViewModel.STAGES.size }, modifier = Modifier.fillMaxWidth(),
            color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {}
        )
        AppViewModel.STAGES.forEachIndexed { i, s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(78.dp)) {
                    when {
                        i < current -> Tag("Done", Palette.Ok, Palette.OkSoft)
                        i == current -> Tag("Running", Palette.Accent, Palette.AccentSoft)
                        else -> Tag("Pending")
                    }
                }
                Text(s, style = MaterialTheme.typography.bodyMedium, color = if (i <= current) Palette.Ink else Palette.Faint)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Cancel", { vm.cancel(rec.id) }, enabled = vm.isActive(rec.id), color = Palette.Bad)
        }
        Text("You can leave this screen; the job keeps running.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
    }
    JobLog(rec)
    SectionLabel("Results")
    SkeletonPanel(3)
    SkeletonPanel(2)
}

@Composable
private fun JobLog(rec: AnalysisRecord) {
    Panel {
        SectionLabel("Job log")
        rec.log.forEach { Text(it, style = MonoSmall, color = Palette.Muted) }
    }
}

// ------------------------------------------------------------------ Summary

@Composable
private fun SummaryTab(vm: AppViewModel, rec: AnalysisRecord, r: AnalysisResult) {
    if (r.coverageNote.startsWith("Coverage was collected at ${r.baseHash}").not()) Banner(r.coverageNote, BannerKind.WARN)
    Panel {
        SectionLabel("Overview")
        KeyValue("Revisions", "${r.baseHash}..${r.targetHash}", mono = true)
        KeyValue("Method", "${r.method.label} (${r.method.version})")
        KeyValue("Score type", Engine.SCORE_TYPE)
        KeyValue("Started", formatTime(rec.createdAt))
        rec.finishedAt?.let { KeyValue("Duration", formatDuration(it - rec.createdAt)) }
        rec.retryOf?.let { KeyValue("Retry of", "#$it") }
    }
    Panel(padding = 0.dp) {
        Box(Modifier.padding(start = 14.dp, top = 12.dp)) { SectionLabel("Impact") }
        val stats = listOf(
            "Files changed" to r.fileChanges.size, "Functions changed" to r.fnChanges.size,
            "Module-level changes" to r.moduleChanges.size, "Potentially affected" to r.affectedIds.size,
            "Tests ranked" to r.ranking.size, "Unresolved calls" to r.unresolved.size
        )
        stats.chunked(2).forEachIndexed { i, pair ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(value.toString(), style = MaterialTheme.typography.headlineSmall)
                        Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                }
            }
        }
    }
    Panel {
        SectionLabel("Run these first")
        r.ranking.take(TOP_N).forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${row.rank}.", Modifier.width(24.dp), style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.weight(1f)) {
                    Text(row.test.name, style = MonoSmall, fontWeight = FontWeight.SemiBold)
                    Text(row.evidence, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 2)
                }
            }
        }
    }
    Panel {
        SectionLabel("Limitations")
        Report.LIMITATIONS.forEach { Text("- $it", style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
    }
    JobLog(rec)
}

private const val TOP_N = 3

// ------------------------------------------------------------------ Changes

@Composable
private fun ChangesTab(r: AnalysisResult) {
    var open by remember { mutableStateOf<String?>(null) }
    Panel(padding = 0.dp) {
        Box(Modifier.padding(start = 14.dp, top = 12.dp)) { SectionLabel("Files") }
        r.fileChanges.forEachIndexed { i, f ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                ChangeKindTag(f.kind)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.path, style = MonoSmall)
                    f.oldPath?.let { Text("renamed from $it", style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
                }
                Text("+${f.added} -${f.removed}", style = MonoSmall, color = Palette.Muted)
            }
        }
    }
    Panel(padding = 0.dp) {
        Box(Modifier.padding(start = 14.dp, top = 12.dp)) { SectionLabel("Functions (tap to view source)") }
        if (r.fnChanges.isEmpty()) Text("No function changes.", Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall)
        r.fnChanges.forEachIndexed { i, c ->
            if (i > 0) Divider()
            Column(Modifier.fillMaxWidth().clickable { open = if (open == c.id) null else c.id }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChangeKindTag(c.kind)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.id.substringAfter("::"), style = MonoSmall, fontWeight = FontWeight.SemiBold)
                        Text(c.id.substringBefore("::"), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                    val lines = if (c.kind == ChangeKind.DELETED) "base lines" else "changed lines"
                    val ls = c.targetLines.ifEmpty { c.baseLines }
                    if (ls.isNotEmpty()) Text("$lines ${ls.first()}-${ls.last()}", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
                if (open == c.id) r.functions[c.id]?.let { fn ->
                    Spacer(Modifier.padding(top = 6.dp))
                    val marked = if (c.kind == ChangeKind.DELETED) c.baseLines.toSet() else c.targetLines.toSet()
                    CodeBlock(fn.body, fn.start, marked, if (c.kind == ChangeKind.DELETED) Palette.BadSoft else Palette.ChangedSoft)
                    if (c.kind == ChangeKind.DELETED) Text("Shown from the base revision; this function no longer exists in the target.",
                        style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
            }
        }
    }
    Panel {
        SectionLabel("Module-level changes")
        if (r.moduleChanges.isEmpty()) Text("None. All changed lines sit inside functions.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        r.moduleChanges.forEach { m ->
            Text(m.file, style = MonoSmall, fontWeight = FontWeight.SemiBold)
            Text("Lines ${m.lines.joinToString()}" + if (m.names.isEmpty()) "" else ". Names: ${m.names.joinToString()}",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
    }
    Panel {
        SectionLabel("Unresolved calls")
        if (r.unresolved.isEmpty()) Text("None.", style = MaterialTheme.typography.bodySmall)
        r.unresolved.forEach { e ->
            Text("${e.src.substringAfter("::")} -> ${e.dst}()", style = MonoSmall)
            Text(e.note, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        Text("Impact through unresolved calls is not traced.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
}

@Composable
fun ChangeKindTag(kind: ChangeKind) = when (kind) {
    ChangeKind.ADDED -> Tag("Added", Palette.Ok, Palette.OkSoft)
    ChangeKind.MODIFIED -> Tag("Modified", Palette.Changed, Palette.ChangedSoft)
    ChangeKind.DELETED -> Tag("Deleted", Palette.Bad, Palette.BadSoft)
    ChangeKind.RENAMED -> Tag("Renamed", Palette.Accent, Palette.AccentSoft)
}

@Composable
private fun CodeBlock(lines: List<String>, firstLine: Int, marked: Set<Int>, markColor: androidx.compose.ui.graphics.Color) {
    Column(Modifier.fillMaxWidth().background(Palette.Sunken).horizontalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
        lines.forEachIndexed { i, l ->
            val n = firstLine + i
            Row(Modifier.background(if (n in marked) markColor else Palette.Sunken).padding(horizontal = 8.dp)) {
                Text(n.toString().padStart(3), style = MonoSmall, color = Palette.Faint)
                Spacer(Modifier.width(10.dp))
                Text(l, style = MonoSmall, softWrap = false)
            }
        }
    }
}

// ------------------------------------------------------------------ Tests

@Composable
private fun TestsTab(r: AnalysisResult) {
    var open by remember { mutableStateOf<String?>(r.ranking.firstOrNull()?.test?.id) }
    val max = r.ranking.maxOfOrNull { it.score }?.takeIf { it > 0 } ?: 1.0
    Panel {
        KeyValue("Method", "${r.method.label} (${r.method.version})")
        KeyValue("Score type", Engine.SCORE_TYPE)
        KeyValue("Coverage", r.ranking.groupingBy { it.coverage.label }.eachCount().entries.joinToString { "${it.value} ${it.key.lowercase()}" })
        Text(r.coverageNote, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
    }
    r.ranking.forEach { row -> RankedRow(r, row, max, open == row.test.id) { open = if (open == row.test.id) null else row.test.id } }
}

@Composable
private fun RankedRow(r: AnalysisResult, row: Ranked, max: Double, expanded: Boolean, onToggle: () -> Unit) {
    Panel(Modifier.clickable(onClick = onToggle)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${row.rank}", Modifier.width(28.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Muted)
            Column(Modifier.weight(1f)) {
                Text(row.test.name, style = MonoSmall, fontWeight = FontWeight.SemiBold)
                Text(row.test.file, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            }
            Text("%.2f".format(row.score), style = MonoSmall, fontWeight = FontWeight.SemiBold)
        }
        ScoreBar((row.score / max).toFloat(), if (row.coverage == com.changescope.domain.CoverageState.MISSING) Palette.Faint else Palette.Accent)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CoverageTag(row.coverage)
            Tag("Overlap ${row.overlap.size}")
            Tag("Distance ${row.distance ?: "none"}")
            if (row.priorFailures > 0) Tag("Prior failures ${row.priorFailures}", Palette.Warn, Palette.WarnSoft)
            Tag("${row.test.durationMs} ms")
        }
        if (expanded) {
            Text(row.evidence, style = MaterialTheme.typography.bodySmall)
            if (row.path.size > 1) EvidencePath(r, row.path) else if (row.coverage != com.changescope.domain.CoverageState.MISSING)
                Text("No evidence path: nothing this test covers is reachable from the changed code.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
    }
}

/** Evidence path from a changed node to a test (FR-07). Kinds are written out, not only colored. */
@Composable
fun EvidencePath(r: AnalysisResult, path: List<String>) {
    Column(Modifier.fillMaxWidth().background(Palette.Sunken).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionLabel("Evidence path")
        path.forEachIndexed { i, node ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val verb = when {
                    i == 0 -> ""
                    i == path.lastIndex -> "covered by "
                    else -> "called by "
                }
                if (verb.isNotEmpty()) Text(verb, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, modifier = Modifier.padding(start = 12.dp))
                NodeKindTag(r, node, isTest = i == path.lastIndex)
                Spacer(Modifier.width(6.dp))
                Text(nodeLabel(node), style = MonoSmall)
            }
        }
    }
}

// ------------------------------------------------------------------ Run

private val BUDGETS = listOf(1500, 3000, 6000)

@Composable
private fun RunTab(vm: AppViewModel, rec: AnalysisRecord, r: AnalysisResult, repo: FixtureRepo) {
    var budget by rememberSaveable { mutableIntStateOf(BUDGETS[1]) }
    val live = vm.liveRun?.takeIf { it.analysisId == rec.id }
    val runs = vm.runsFor(rec.id)
    Panel {
        Text("Test execution", style = MaterialTheme.typography.titleMedium)
        Text("Execution is separate from analysis and only starts when you ask. Tests run in the recommended order inside a restricted worker (simulated on this device).",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Worker.LIMITS.forEach { (k, v) -> KeyValue(k, v) }
        SectionLabel("Time budget")
        Segmented(BUDGETS, budget, { formatDuration(it.toLong()) }, { budget = it })
        PrimaryButton("Run ${r.ranking.size} tests in isolated worker", { vm.runTests(rec.id, budget) }, Modifier.fillMaxWidth(),
            enabled = vm.liveRun == null)
    }
    if (live != null) {
        Panel {
            Text("Running ${live.results.size} of ${live.total}", style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(progress = { live.results.size.toFloat() / live.total }, modifier = Modifier.fillMaxWidth(),
                color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {})
            live.results.forEach { ResultRow(it.position, it.test.name, it.outcome, it.ms, it.detail) }
            repeat((live.total - live.results.size).coerceAtMost(3)) { Skeleton(height = 18.dp) }
        }
    }
    val latest = runs.firstOrNull()
    if (latest == null && live == null) {
        EmptyState("No test runs yet", "Run the worker to compare observed outcomes with the recommended order.")
    }
    if (latest != null) {
        val failed = latest.results.filter { it.outcome == Outcome.FAILED }
        val first = failed.minOfOrNull { it.position }
        val expected = r.faults.size
        Panel {
            Text("Run #${latest.id}, ${formatTime(latest.startedAt)}", style = MaterialTheme.typography.titleMedium)
            KeyValue("Failures found", "${failed.size} of $expected controlled faults")
            KeyValue("First failure", first?.let { "position $it of ${latest.results.size}" } ?: "none observed")
            KeyValue("Timeouts", latest.results.count { it.outcome == Outcome.TIMEOUT }.toString())
            KeyValue("Infra errors", latest.results.count { it.outcome == Outcome.INFRA_ERROR }.toString())
            KeyValue("Skipped", "${latest.results.count { it.outcome == Outcome.SKIPPED }} (budget ${formatDuration(latest.budgetMs.toLong())})")
            Text("Timeouts and infra errors are recorded separately and never counted as test failures.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            val missed = r.faults.keys - failed.map { it.test.id }.toSet()
            if (missed.isNotEmpty()) Banner("Not observed in this run: ${missed.joinToString { it.substringAfter("::") }}. They timed out, errored, or fell outside the budget.", BannerKind.WARN)
        }
        Panel {
            SectionLabel("Observed outcome by recommended rank")
            latest.results.forEach { ResultRow(it.position, it.test.name, it.outcome, it.ms, it.detail) }
        }
    }
    if (runs.size > 1) Panel {
        SectionLabel("Earlier runs")
        runs.drop(1).forEach { run ->
            Text("#${run.id}  ${formatTime(run.startedAt)}  budget ${formatDuration(run.budgetMs.toLong())}  " +
                "${run.results.count { it.outcome == Outcome.FAILED }} failed", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (repo.infraBroken.isNotEmpty()) Text("Known worker issue: ${repo.infraBroken.values.first()}.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
}

@Composable
private fun ResultRow(position: Int, name: String, outcome: Outcome, ms: Int, detail: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$position.", Modifier.width(26.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Text(name, Modifier.weight(1f), style = MonoSmall)
            Text("$ms ms", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Spacer(Modifier.width(8.dp))
            OutcomeTag(outcome)
        }
        if (detail.isNotEmpty() && outcome != Outcome.PASSED) Text(detail, Modifier.padding(start = 26.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
    }
}

// ------------------------------------------------------------------ Report

@Composable
private fun ReportTab(vm: AppViewModel, p: Project, rec: AnalysisRecord, r: AnalysisResult) {
    var format by rememberSaveable { mutableStateOf("Markdown") }
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val text = remember(format, r, vm.runsFor(rec.id)) {
        if (format == "Markdown") Report.markdown(p, rec, r, vm.runsFor(rec.id).firstOrNull()) else Report.json(p, rec, r)
    }
    Panel {
        Text("Export report", style = MaterialTheme.typography.titleMedium)
        Text("Includes revisions, method version, changes, ranked tests with evidence, unresolved calls, the latest test run and limitations.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Segmented(listOf("Markdown", "JSON"), format, { it }, { format = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Share", {
                val ext = if (format == "Markdown") "md" else "json"
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "changescope-${rec.id}.$ext").putExtra(Intent.EXTRA_TEXT, text), "Share report"))
            })
            SecondaryButton("Copy", { clipboard.setText(AnnotatedString(text)); vm.message = "Report copied to the clipboard." })
        }
    }
    Panel {
        SectionLabel("Preview")
        Box(Modifier.fillMaxWidth().background(Palette.Sunken).horizontalScroll(rememberScrollState()).padding(10.dp)) {
            Text(text, style = MonoSmall, softWrap = false)
        }
    }
}
