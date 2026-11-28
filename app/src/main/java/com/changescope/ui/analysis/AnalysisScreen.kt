package com.changescope.ui.analysis

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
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
import com.changescope.analysis.Report
import com.changescope.domain.AnalysisRecord
import com.changescope.domain.AnalysisResult
import com.changescope.domain.ChangeKind
import com.changescope.domain.JobStatus
import com.changescope.domain.Project
import com.changescope.domain.Ranked
import com.changescope.ui.AppViewModel
import com.changescope.ui.LoadedGraph
import com.changescope.ui.Screen
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.CoverageTag
import com.changescope.ui.components.Divider
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.Radius
import com.changescope.ui.components.ScoreBar
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Segmented
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.components.StatusTag
import com.changescope.ui.components.Tag
import com.changescope.ui.components.formatDuration
import com.changescope.ui.components.formatTime
import com.changescope.ui.graph.KindTag
import com.changescope.ui.graph.NodeDetails
import com.changescope.ui.graph.FocusRequest
import com.changescope.ui.graph.SpiderWeb
import com.changescope.ui.graph.WebLegend
import com.changescope.ui.graph.shortLabel
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

private val TABS = listOf("Impact", "Changes", "Tests", "Risk and AI", "Report")
private const val LIST_LIMIT = 60
private const val RUN_TOP = 10

@Composable
fun AnalysisScreen(vm: AppViewModel, id: Long) {
    val rec = vm.record(id) ?: return
    val p = vm.project(rec.projectId)
    if (p == null) {
        Page("Analysis #$id", onBack = { vm.back() }) { EmptyState("Repository removed", "This analysis belonged to a repository that is no longer connected.") }
        return
    }
    LaunchedEffect(id, rec.status) { vm.ensureResult(id) }
    var tab by rememberSaveable(id) { mutableIntStateOf(0) }
    val r = vm.result(id)
    val loaded = vm.resultGraph(id)
    Page("Analysis #$id" + (rec.pr?.let { "  PR #$it" } ?: ""), "${p.fullName}  ${rec.base.take(7)}..${rec.target.take(7)}", onBack = { vm.back() }, scroll = rec.status != JobStatus.COMPLETED || tab != 0,
        actions = { StatusTag(rec.status); Spacer(Modifier.width(8.dp)) }) {
        when (rec.status) {
            JobStatus.QUEUED, JobStatus.RUNNING -> Progress(vm, rec)
            JobStatus.FAILED -> {
                Banner(rec.error ?: "The analysis failed.", BannerKind.ERROR) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val order = vm.commits(rec.projectId).map { it.sha }
                        if (order.indexOf(rec.base) > order.indexOf(rec.target)) PrimaryButton("Swap and retry", { vm.retry(rec, swap = true) })
                        SecondaryButton("Retry", { vm.retry(rec) })
                        LinkButton("Edit", { vm.replace(Screen.Compare(rec.projectId, rec.base, rec.target)) })
                    }
                }
                JobLog(rec)
            }
            JobStatus.CANCELLED -> {
                Banner("This analysis was cancelled before it finished.", BannerKind.WARN) { SecondaryButton("Retry", { vm.retry(rec) }) }
                JobLog(rec)
            }
            JobStatus.COMPLETED -> {
                ScrollableTabRow(
                    selectedTabIndex = tab, edgePadding = 0.dp, containerColor = Palette.Paper, contentColor = Palette.Accent,
                    indicator = { pos -> TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[tab]), color = Palette.Accent) },
                    divider = { Divider() }
                ) { TABS.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t, color = if (tab == i) Palette.Accent else Palette.Muted) }) } }
                if (r == null || loaded == null) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { SkeletonPanel(4); SkeletonPanel(3) }
                } else when (tab) {
                    0 -> ImpactTab(vm, rec, r, loaded)
                    1 -> ChangesTab(r, loaded)
                    2 -> TestsTab(vm, p, rec, r)
                    3 -> RiskTab(vm, rec, r, loaded)
                    4 -> ReportTab(vm, p, rec, r, loaded)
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
        LinearProgressIndicator(progress = { (current + 1f) / AppViewModel.STAGES.size }, modifier = Modifier.fillMaxWidth(),
            color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {})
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
        SecondaryButton("Cancel", { vm.cancel(rec.id) }, enabled = vm.isActive(rec.id), color = Palette.Bad)
        Text("You can leave this screen; the job keeps running.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
    }
    JobLog(rec)
    SkeletonPanel(3)
}

@Composable
private fun JobLog(rec: AnalysisRecord) {
    Panel {
        SectionLabel("Job log")
        rec.log.forEach { Text(it, style = MonoSmall, color = Palette.Muted) }
        rec.finishedAt?.let { Text("Duration ${formatDuration(it - rec.createdAt)}, started ${formatTime(rec.createdAt)}", style = MaterialTheme.typography.bodySmall, color = Palette.Faint) }
    }
}

// ------------------------------------------------------------------ Impact: the target's spider web, coloured by impact

@Composable
private fun ImpactTab(vm: AppViewModel, rec: AnalysisRecord, r: AnalysisResult, loaded: LoadedGraph) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var focus by remember { mutableStateOf<FocusRequest?>(null) }
    var resetKey by remember { mutableIntStateOf(0) }
    val g = loaded.graph
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Tag("${r.changedIds.size} changed", Palette.Changed, Palette.ChangedSoft)
                Tag("${r.affectedIds.size} affected", Palette.Affected, Palette.AffectedSoft)
                Tag("${r.deleted.size} deleted")
                Tag("${r.fileChanges.size} files")
                Tag("${r.ranking.count { it.overlap.isNotEmpty() || it.distance != null }} tests reach it", Palette.Test, Palette.TestSoft)
                vm.risk(rec.id)?.let { rs -> Tag("Risk ${"%.2f".format(rs.value)} ${rs.level.name.lowercase()}", riskColor(rs.level), Palette.Sunken) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                WebLegend(true, Modifier.weight(1f))
                LinkButton("Fit", { selected = null; resetKey++ })
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            SpiderWeb(loaded, false, true, r, selected, focus, resetKey, { selected = it }, Modifier.fillMaxSize())
            selected?.let { id ->
                Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 320.dp).padding(8.dp), shape = Radius, color = Palette.Surface,
                    border = BorderStroke(1.dp, Palette.BorderStrong)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        NodeDetails(g, id, r, onSelect = { selected = it; focus = FocusRequest(it) }, onFocus = { focus = FocusRequest(id) }, onClose = { selected = null },
                            starred = id in vm.stars[rec.projectId].orEmpty(), onStar = { vm.toggleStar(rec.projectId, id) })
                    }
                }
            }
        }
        // Quick list of what changed, tappable to locate it in the web.
        Column(Modifier.fillMaxWidth().height(150.dp).background(Palette.Surface).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp)) {
            SectionLabel("Changed and affected")
            (r.changedIds.sorted() + r.affectedIds).take(LIST_LIMIT).forEach { nid ->
                Row(Modifier.fillMaxWidth().clickable { selected = nid; focus = FocusRequest(nid) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(120.dp)) { KindTag(g, nid, r) }
                    Text(shortLabel(g, nid), style = MonoSmall, maxLines = 1)
                }
            }
            if (r.changedIds.isEmpty() && r.affectedIds.isEmpty()) Text(
                "No supported source code changed between these commits (only docs, config or other files). Pick an older base to see impact.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
    }
}

// ------------------------------------------------------------------ Changes

@Composable
private fun ChangesTab(r: AnalysisResult, loaded: LoadedGraph) {
    val g = loaded.graph
    Panel(padding = 0.dp) {
        Box(Modifier.padding(start = 14.dp, top = 12.dp)) { SectionLabel("Files (${r.fileChanges.size})") }
        if (r.fileChanges.isEmpty()) Text("No source file changed.", Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall)
        r.fileChanges.take(LIST_LIMIT).forEachIndexed { i, f ->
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
    Panel {
        SectionLabel("Changed code (${r.changes.size})")
        r.changes.take(LIST_LIMIT).forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChangeKindTag(c.kind)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.id.substringAfter("::").let { if (it == "<module>") "module-level code" else it }, style = MonoSmall, fontWeight = FontWeight.SemiBold)
                    Text(c.id.substringBefore("::") + if (c.names.isNotEmpty()) "  (${c.names.take(6).joinToString()})" else "", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
            }
        }
        if (r.changes.size > LIST_LIMIT) Text("and ${r.changes.size - LIST_LIMIT} more in the report", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
    val unresolved = g.unresolved.filter { u -> u.src in r.changedIds || u.src in r.dist }
    Panel {
        SectionLabel("Unresolved calls in changed or affected code")
        if (unresolved.isEmpty()) Text("None.", style = MaterialTheme.typography.bodySmall)
        unresolved.take(LIST_LIMIT).forEach { Text("${shortLabel(g, it.src)} -> ${it.call}(): ${it.note}", style = MonoSmall) }
        Text("Impact through unresolved calls is not traced.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
}

@Composable
fun ChangeKindTag(kind: ChangeKind) = when (kind) {
    ChangeKind.ADDED -> Tag("Added", Palette.Ok, Palette.OkSoft)
    ChangeKind.MODIFIED -> Tag("Modified", Palette.Changed, Palette.ChangedSoft)
    ChangeKind.DELETED -> Tag("Deleted", Palette.Bad, Palette.BadSoft)
    ChangeKind.RENAMED -> Tag("Renamed", Palette.Accent, Palette.AccentSoft)
    ChangeKind.MODULE -> Tag("Module", Palette.Changed, Palette.ChangedSoft)
}

// ------------------------------------------------------------------ Tests

@Composable
private fun TestsTab(vm: AppViewModel, p: Project, rec: AnalysisRecord, r: AnalysisResult) {
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(p.id) { vm.ci.load(p.id) }
    val ci by androidx.compose.runtime.produceState<com.changescope.ci.CommitOutcomes?>(null, vm.ci.commits[p.id]?.get(rec.target)) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { vm.ci.outcomes(p, rec.target) }
    }
    var open by remember { mutableStateOf<String?>(null) }
    val max = r.ranking.maxOfOrNull { it.score }?.takeIf { it > 0 } ?: 1.0
    Panel {
        KeyValue("Method", "${r.method.label} (${r.method.version})")
        KeyValue("Score type", Report.SCORE_TYPE)
        KeyValue("Tests", "${r.ranking.size} found, ${r.ranking.count { it.coverage.name == "STATIC" }} statically linked")
        if (r.ranking.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Copy command for top $RUN_TOP", { clipboard.setText(AnnotatedString(Report.runCommands(r, RUN_TOP))) })
        }
        Text("DELTA does not run tests on the phone. Copy the command and run it in the repository (pytest, vitest, go test, Gradle).",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        ci?.let { o -> KeyValue("CI at target", "${o.failed.size} failed, ${o.passed.size} passed, ${o.outcomes.size - o.failed.size - o.passed.size} unknown (GitHub Actions)") }
            ?: Text("Fetch CI results on the Research screen to see real pass/fail next to each test.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
    if (r.ranking.isEmpty()) EmptyState("No tests found", "No test files were recognised (test_*.py, *.test.ts, *.spec.ts, tests/ folders).")
    r.ranking.take(LIST_LIMIT).forEach { row -> RankedRow(row, max, open == row.test.id, ci?.outcomes?.get(row.test.id)) { open = if (open == row.test.id) null else row.test.id } }
}

@Composable
private fun RankedRow(row: Ranked, max: Double, expanded: Boolean, ci: com.changescope.ci.Outcome?, onToggle: () -> Unit) {
    Panel(Modifier.clickable(onClick = onToggle)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${row.rank}", Modifier.width(30.dp), style = MaterialTheme.typography.titleMedium, color = Palette.Muted)
            Column(Modifier.weight(1f)) {
                Text(row.test.name, style = MonoSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text(row.test.file, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1)
            }
            Text("%.2f".format(row.score), style = MonoSmall, fontWeight = FontWeight.SemiBold)
        }
        ScoreBar((row.score / max).toFloat(), if (row.coverage.name == "MISSING") Palette.Faint else Palette.Accent)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CoverageTag(row.coverage)
            when (ci) {
                com.changescope.ci.Outcome.FAILED -> Tag("CI failed", Palette.Bad, Palette.BadSoft)
                com.changescope.ci.Outcome.PASSED -> Tag("CI passed", Palette.Ok, Palette.OkSoft)
                else -> {}
            }
            Tag("Overlap ${row.overlap.size}")
            Tag("Distance ${row.distance ?: "none"}")
        }
        if (expanded) {
            Text(row.evidence, style = MaterialTheme.typography.bodySmall)
            if (row.path.size > 1) Column(Modifier.fillMaxWidth().background(Palette.Sunken).padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionLabel("Evidence path")
                row.path.forEachIndexed { i, n ->
                    val verb = when { i == 0 -> "changed "; i == row.path.lastIndex -> "reached by test "; else -> "used by " }
                    Text(verb + n.substringAfter("::"), style = MonoSmall, color = if (i == 0) Palette.Changed else if (i == row.path.lastIndex) Palette.Test else Palette.Affected)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Report

@Composable
private fun ReportTab(vm: AppViewModel, p: Project, rec: AnalysisRecord, r: AnalysisResult, loaded: LoadedGraph) {
    var format by rememberSaveable { mutableStateOf("Markdown") }
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val risk = vm.risk(rec.id)
    val gaps = remember(r, loaded) { com.changescope.insights.Risk.gaps(r, loaded.graph) }
    val text = remember(format, r, risk) { if (format == "Markdown") Report.markdown(p, rec, r, risk, gaps) else Report.json(p, rec, r, risk, gaps) }
    Panel {
        Text("Export report", style = MaterialTheme.typography.titleMedium)
        Text("Revisions, method version, changes, affected code, ranked tests with evidence, and limitations.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Segmented(listOf("Markdown", "JSON"), format, { it }, { format = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Share", {
                val ext = if (format == "Markdown") "md" else "json"
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "delta-${rec.id}.$ext").putExtra(Intent.EXTRA_TEXT, text), "Share report"))
            })
            SecondaryButton("Copy", { clipboard.setText(AnnotatedString(text)); vm.message = "Report copied to the clipboard." })
        }
    }
    Panel {
        SectionLabel("Preview")
        Box(Modifier.fillMaxWidth().background(Palette.Sunken).horizontalScroll(rememberScrollState()).padding(10.dp)) {
            Text(text.take(12_000), style = MonoSmall, softWrap = false)
        }
    }
}

// ------------------------------------------------------------------ Risk, test gaps and the opt-in AI explanation

fun riskColor(level: com.changescope.insights.RiskLevel) = when (level) {
    com.changescope.insights.RiskLevel.LOW -> Palette.Ok
    com.changescope.insights.RiskLevel.MEDIUM -> Palette.Warn
    com.changescope.insights.RiskLevel.HIGH -> Palette.Bad
}

@Composable
private fun RiskTab(vm: AppViewModel, rec: AnalysisRecord, r: AnalysisResult, loaded: LoadedGraph) {
    val g = loaded.graph
    LaunchedEffect(rec.projectId) { vm.insights.load(rec.projectId) }
    val risk = vm.risk(rec.id)
    val gaps = remember(r, g) { com.changescope.insights.Risk.gaps(r, g) }
    if (risk != null) Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Change risk", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Tag("%.2f %s".format(risk.value, risk.level.name.lowercase()), riskColor(risk.level), Palette.Sunken)
        }
        ScoreBar(risk.value.toFloat(), riskColor(risk.level))
        risk.factors.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.name, Modifier.width(92.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                Box(Modifier.width(70.dp)) { ScoreBar(f.value.toFloat()) }
                Spacer(Modifier.width(8.dp))
                Text(f.detail, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text("A fixed, documented heuristic (${com.changescope.insights.Risk.VERSION}) to decide how carefully to review, not a probability of a bug. " +
            "Mine the history in Insights to fill the hotspot factor.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
    Panel {
        Text("Test gaps (${gaps.size})", style = MaterialTheme.typography.titleMedium)
        Text("Changed or affected functions and routes that no test reaches, most-used first: the best places to add a test.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        if (gaps.isEmpty()) Text("Every changed or affected function is reached by at least one test.", style = MaterialTheme.typography.bodySmall)
        gaps.take(LIST_LIMIT).forEach { gp ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(84.dp)) { if (gp.changed) Tag("Changed", Palette.Changed, Palette.ChangedSoft) else Tag("Affected", Palette.Affected, Palette.AffectedSoft) }
                Column(Modifier.weight(1f)) {
                    Text(shortLabel(g, gp.id), style = MonoSmall, maxLines = 1)
                    Text("${g.nodes[gp.id]?.file ?: ""}  ·  used by ${gp.fanIn}", style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1)
                }
            }
        }
    }
    ExplainPanel(vm, rec)
}

@Composable
private fun ExplainPanel(vm: AppViewModel, rec: AnalysisRecord) {
    val st = vm.explanations[rec.id]
    val a = vm.account
    Panel {
        Text("Explain with AI", style = MaterialTheme.typography.titleMedium)
        Text("Optional. Sends this analysis's changed code, impact paths, test gaps and test names to ${a.provider.label} with your key. " +
            "Read the exact text below before sending.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        when {
            !a.consent -> Banner("Sending code to an AI provider is off.", BannerKind.INFO) { LinkButton("Turn on in Settings", { vm.open(Screen.Settings) }) }
            !a.hasKey(a.provider) -> Banner("Add a ${a.provider.label} API key first.", BannerKind.INFO) { LinkButton("Settings", { vm.open(Screen.Settings) }) }
            st == null -> SecondaryButton("Prepare request", { vm.prepareExplanation(rec.id) })
            else -> {
                if (st.answer == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(if (st.running) "Waiting for ${a.provider.label}..." else "Send to ${a.provider.label}", { vm.sendExplanation(rec.id) }, enabled = !st.running)
                    SecondaryButton("Discard", { vm.explanations.remove(rec.id) }, enabled = !st.running)
                }
                st.error?.let { Banner(it, BannerKind.ERROR) }
                st.answer?.let { ans ->
                    SectionLabel("Explanation (${st.provider})")
                    MarkdownLite(ans)
                    Text("Written by an AI model from DELTA's static facts; check it against the code.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
                    SecondaryButton("New request", { vm.explanations.remove(rec.id) })
                }
                SectionLabel("Text sent (${st.prompt.length} characters)")
                Box(Modifier.fillMaxWidth().heightIn(max = 260.dp).background(Palette.Sunken).verticalScroll(rememberScrollState()).padding(8.dp)) {
                    Text(st.prompt, style = MonoSmall)
                }
            }
        }
    }
}

/** Enough Markdown for model answers: headings, bullets, **bold** and `code`. Everything else is shown as plain text. */
@Composable
private fun MarkdownLite(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (raw in text.lines()) {
            val line = raw.trimEnd()
            if (line.isBlank()) continue
            val heading = line.startsWith("#") || (line.startsWith("**") && line.endsWith("**") && line.count { it == '*' } == 4)
            val bullet = Regex("""^\s*([-*•]|\d+\.)\s+""").find(line)
            val body = when {
                heading -> line.trimStart('#', ' ').removePrefix("**").removeSuffix("**")
                bullet != null -> "•  " + line.substring(bullet.range.last + 1)
                else -> line
            }
            Text(inlineMarkdown(body), style = if (heading) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                fontWeight = if (heading) FontWeight.SemiBold else null, modifier = if (bullet != null) Modifier.padding(start = 8.dp) else Modifier)
        }
    }
}

private fun inlineMarkdown(s: String) = androidx.compose.ui.text.buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        when {
            s.startsWith("**", i) && s.indexOf("**", i + 2) > 0 -> {
                val end = s.indexOf("**", i + 2)
                pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold)); append(s.substring(i + 2, end)); pop()
                i = end + 2
            }
            s[i] == '`' && s.indexOf('`', i + 1) > 0 -> {
                val end = s.indexOf('`', i + 1)
                pushStyle(androidx.compose.ui.text.SpanStyle(fontFamily = MonoSmall.fontFamily, background = Palette.Sunken)); append(s.substring(i + 1, end)); pop()
                i = end + 1
            }
            else -> { append(s[i]); i++ }
        }
    }
}
