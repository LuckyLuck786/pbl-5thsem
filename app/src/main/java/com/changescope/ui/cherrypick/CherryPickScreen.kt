package com.changescope.ui.cherrypick

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.changescope.cherrypick.CommitDelta
import com.changescope.cherrypick.Labels
import com.changescope.cherrypick.PickReport
import com.changescope.cherrypick.PickSimulator
import com.changescope.cherrypick.Verdict
import com.changescope.domain.ChangeKind
import com.changescope.domain.Project
import com.changescope.ui.AppViewModel
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.Radius
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.components.Tag
import com.changescope.ui.graph.SpiderWeb
import com.changescope.ui.graph.WebLegend
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

private const val ARC_SPACING_DP = 40f
private const val ARC_HEIGHT_DP = 150f

/**
 * Cherry-pick check: which commits of one branch can be applied to another on their own, which other commits they
 * need, where git will conflict, and what the result changes on the target.
 */
@Composable
fun CherryPickScreen(vm: AppViewModel, projectId: Long) {
    val p = vm.project(projectId) ?: return
    val c = vm.cherryPick
    LaunchedEffect(projectId) { c.open(p) }
    Page("Cherry-pick check", p.fullName, onBack = { vm.back() }) {
        Text("Pick commits from one branch and see whether they can go onto another on their own: what else they need, where git will conflict, " +
            "and what they change there. Nothing is changed on GitHub.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        c.error?.let { Banner(it, BannerKind.ERROR) { LinkButton("Dismiss", { c.error = null }) } }
        BranchPanel(vm, p)
        val a = c.analysed
        c.progress?.let { (done, total) ->
            Panel {
                Text("Analysing the branch", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {})
                c.step?.let { Text(it, style = MonoSmall, color = Palette.Muted, maxLines = 1) }
                SecondaryButton("Cancel", { c.cancel() }, color = Palette.Bad)
            }
            SkeletonPanel(3)
        }
        if (a != null) {
            DiagramPanel(c, a)
            CommitList(c, a)
            Panel {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryButton(if (c.checking) "Checking..." else "Check ${c.picks.size} picked", { c.check() }, enabled = c.picks.isNotEmpty() && !c.checking)
                    if (c.picks.isNotEmpty()) LinkButton("Clear", { c.clearPicks() })
                }
                if (c.checking) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken)
                    c.step?.let { Text(it, style = MonoSmall, color = Palette.Muted) }
                }
            }
            c.report?.let { ReportPanel(vm, c, a, it) }
        }
    }
}

@Composable
private fun BranchPanel(vm: AppViewModel, p: Project) {
    val c = vm.cherryPick
    Panel {
        SectionLabel("Branches")
        if (c.branchesLoading) { SkeletonPanel(2); return@Panel }
        if (c.branches.size < 2 && c.error == null) {
            Text("This repository has ${c.branches.size} branch${if (c.branches.size == 1) "" else "es"}. Cherry-picking needs two.", style = MaterialTheme.typography.bodySmall)
            return@Panel
        }
        BranchPicker("Take commits from", c.source, c.branches.map { it.name }) { c.chooseSource(it) }
        BranchPicker("Apply them onto", c.target, c.branches.map { it.name }) { c.chooseTarget(it) }
        val cmp = c.comparison
        if (cmp == null) {
            PrimaryButton(if (c.comparing) "Comparing..." else "Find commits to pick", { c.compare(p) }, enabled = !c.busy && c.source != null && c.target != null)
        } else {
            KeyValue("Branch point", "${cmp.mergeBase.take(7)}  (${c.source} is ${cmp.aheadBy} ahead, ${cmp.behindBy} behind ${c.target})", mono = true)
            if (c.analysed == null && c.progress == null && cmp.commits.isNotEmpty()) {
                val n = minOf(cmp.commits.size, CherryPickController.MAX_COMMITS)
                val downloads = remember(cmp, c.target) { c.downloadsNeeded(p) }
                Text((if (downloads == 0) "Every snapshot is cached, so this runs offline." else "DELTA downloads $downloads snapshots (each once, then cached).") +
                    " Every commit is graphified on the phone." +
                    (if (cmp.aheadBy > n) " Only the newest $n of ${cmp.aheadBy} commits are analysed; older ones count as part of the branch point." else "") +
                    (if (!vm.services.signedIn && downloads > 0) " Signed out, that uses $downloads of GitHub's 60 requests per hour." else ""),
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                PrimaryButton("Analyse $n commits", { c.analyse(p) })
            }
        }
    }
}

@Composable
private fun BranchPicker(label: String, value: String?, options: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(130.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Box {
            SecondaryButton(value ?: "Choose", { open = true })
            DropdownMenu(open, { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(o, style = MonoSmall) }, onClick = { open = false; onPick(o) }) }
            }
        }
    }
}

/** Status of one commit for display: what the target has, what is picked, what the last check added. */
private enum class RowStatus(val label: String, val color: Color) {
    APPLIED("On target", Palette.Faint), PICKED("Picked", Palette.Changed), REQUIRED("Required", Palette.Affected),
    FOLLOW_UP("Follow-up", Palette.Test), NONE("", Palette.ModuleNode)
}

private fun status(c: CherryPickController, a: AnalysedBranch, i: Int): RowStatus {
    val r = c.report
    return when {
        i in a.applied -> RowStatus.APPLIED
        i in c.picks -> RowStatus.PICKED
        r != null && i in r.plan -> RowStatus.REQUIRED
        r != null && r.followUps.any { it.commit == i } -> RowStatus.FOLLOW_UP
        else -> RowStatus.NONE
    }
}

/** Arc diagram of the branch: one dot per commit, oldest left; an arc joins a commit to each earlier commit it depends on. */
@Composable
private fun DiagramPanel(c: CherryPickController, a: AnalysedBranch) {
    val deltas = a.history.deltas
    val density = LocalDensity.current.density
    Panel {
        SectionLabel("Commit dependencies")
        Text("Tap a dot to pick a commit. Solid arcs: it breaks or conflicts without the earlier commit. Dashed: it may behave differently.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        val widthDp = (deltas.size + 1) * ARC_SPACING_DP
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Canvas(
                Modifier.width(widthDp.dp).height(ARC_HEIGHT_DP.dp).pointerInput(deltas.size) {
                    detectTapGestures { pos ->
                        val i = kotlin.math.floor((pos.x / density - ARC_SPACING_DP / 2) / ARC_SPACING_DP).toInt()
                        if (i in deltas.indices) c.toggle(i)
                    }
                }
            ) {
                val step = ARC_SPACING_DP * density
                val baseY = size.height - 26f * density
                fun x(i: Int) = step / 2 + (i + 0.5f) * step
                val focus = c.picks
                for (d in a.history.deps) {
                    val x1 = x(d.from); val x2 = x(d.on)
                    val h = minOf(baseY - 6f * density, (x1 - x2) * 0.45f)
                    val path = Path().apply { moveTo(x1, baseY); cubicTo(x1, baseY - h, x2, baseY - h, x2, baseY) }
                    val related = d.from in focus || d.on in focus
                    val color = when {
                        !d.kind.hard -> Palette.Warn
                        related -> Palette.Affected
                        else -> Palette.Muted
                    }.copy(alpha = if (focus.isEmpty() || related) 0.85f else 0.25f)
                    drawPath(path, color, style = Stroke(width = (if (d.kind.hard) 1.8f else 1.2f) * density,
                        pathEffect = if (d.kind.hard) null else PathEffect.dashPathEffect(floatArrayOf(6f * density, 4f * density))))
                }
                for (i in deltas.indices) {
                    val st = status(c, a, i)
                    val r = if (st == RowStatus.PICKED || st == RowStatus.REQUIRED) 7f else 5f
                    drawCircle(st.color, r * density, Offset(x(i), baseY))
                }
            }
            Row(Modifier.width(widthDp.dp).padding(top = (ARC_HEIGHT_DP - 18).dp)) {
                Spacer(Modifier.width((ARC_SPACING_DP / 2).dp))
                deltas.forEach { d -> Text("${d.index + 1}", Modifier.width(ARC_SPACING_DP.dp), style = MaterialTheme.typography.labelSmall, color = Palette.Muted,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(RowStatus.PICKED, RowStatus.REQUIRED, RowStatus.FOLLOW_UP, RowStatus.APPLIED, RowStatus.NONE).forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(s.color, CircleShape)); Spacer(Modifier.width(4.dp))
                    Text(s.label.ifEmpty { "Not involved" }, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (a.skippedOlder > 0) Text("${a.skippedOlder} older commits are part of the branch point.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
}

@Composable
private fun CommitList(c: CherryPickController, a: AnalysedBranch) {
    var open by remember { mutableStateOf<Int?>(null) }
    SectionLabel("Commits on ${a.source} that ${a.target} lacks (oldest first)")
    Panel(padding = 0.dp) {
        a.history.deltas.forEach { d ->
            val st = status(c, a, d.index)
            val needs = a.history.deps.filter { it.from == d.index && it.kind.hard }.map { it.on }.distinct()
            val neededBy = a.history.deps.filter { it.on == d.index && it.kind.hard }.map { it.from }.distinct()
            Column(Modifier.fillMaxWidth().clickable { open = if (open == d.index) null else d.index }.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(d.index in c.picks, { c.toggle(d.index) }, enabled = d.index !in a.applied,
                        colors = CheckboxDefaults.colors(checkedColor = Palette.Changed))
                    Text("${d.index + 1}", Modifier.width(26.dp), style = MaterialTheme.typography.labelLarge, color = Palette.Muted)
                    Column(Modifier.weight(1f)) {
                        Text("${d.commit.short}  ${d.commit.message}", style = MonoSmall, maxLines = 1, fontWeight = FontWeight.SemiBold)
                        Text(d.summary() + (if (needs.isNotEmpty()) "  ·  needs ${needs.joinToString { "${it + 1}" }}" else "") +
                            (if (neededBy.isNotEmpty()) "  ·  needed by ${neededBy.joinToString { "${it + 1}" }}" else ""),
                            style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1)
                    }
                    if (st != RowStatus.NONE) Tag(st.label, st.color, Palette.Sunken)
                    if (d.commit.isMerge) { Spacer(Modifier.width(4.dp)); Tag("Merge", Palette.Warn, Palette.WarnSoft) }
                }
                if (open == d.index) CommitDetails(a, d)
            }
            com.changescope.ui.components.Divider()
        }
    }
}

@Composable
private fun CommitDetails(a: AnalysedBranch, d: CommitDelta) {
    Column(Modifier.fillMaxWidth().background(Palette.Sunken).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        KeyValue("Commit", "${d.commit.sha.take(12)} by ${d.commit.author}, ${d.commit.date}", mono = true)
        if (d.nonLinear) Text("Its parent is not the previous commit in this list; its changes are measured against that commit.", style = MaterialTheme.typography.bodySmall, color = Palette.Warn)
        val fns = d.changes.filter { it.kind != ChangeKind.MODULE && it.kind != ChangeKind.RENAMED }
        if (fns.isNotEmpty()) {
            SectionLabel("Functions and routes")
            fns.take(12).forEach { ch ->
                Text("${ch.kind.name.lowercase()}  ${Labels.of(ch.id)}" + if (ch.signatureChanged) "   signature ${ch.sigBefore} -> ${ch.sigAfter}" else "", style = MonoSmall)
            }
        }
        SectionLabel("Files")
        d.files.values.take(12).forEach { f ->
            Text("${if (f.added) "added" else if (f.deleted) "deleted" else "edited"}  ${f.path}  +${f.linesAdded} -${f.linesRemoved}", style = MonoSmall)
        }
        val deps = a.history.deps.filter { it.from == d.index }
        if (deps.isNotEmpty()) {
            SectionLabel("Depends on")
            deps.take(10).forEach { dep -> Text("${dep.on + 1} (${dep.kind.label}): ${dep.detail}", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun ReportPanel(vm: AppViewModel, c: CherryPickController, a: AnalysedBranch, r: PickReport) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val h = a.history
    fun label(i: Int) = "${i + 1}  ${h.deltas[i].commit.short}  ${h.deltas[i].commit.message}"
    val kind = when (r.verdict) {
        Verdict.SAFE, Verdict.ALREADY_APPLIED -> BannerKind.OK
        Verdict.SAFE_WITH_WARNINGS, Verdict.NEEDS_COMMITS, Verdict.DOCS_CONFLICT -> BannerKind.WARN
        Verdict.CONFLICT, Verdict.BLOCKED -> BannerKind.ERROR
    }
    Banner("${r.verdict.label}. ${r.verdict.description}", kind) {
        if (r.verdict == Verdict.NEEDS_COMMITS) SecondaryButton("Pick the required commits too", { c.pickPlan() })
    }
    if (r.plan.isNotEmpty()) Panel {
        SectionLabel("Cherry-pick these, in this order")
        r.plan.forEach { i ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label(i), Modifier.weight(1f), style = MonoSmall, maxLines = 1)
                if (i in r.picks) Tag("Picked", Palette.Changed, Palette.ChangedSoft) else Tag("Required", Palette.Affected, Palette.AffectedSoft)
            }
        }
        r.risk?.let { KeyValue("Change risk", "%.2f %s on the target".format(it.value, it.level.name.lowercase())) }
    }
    if (r.reasons.isNotEmpty()) Panel {
        SectionLabel("Why the extra commits are needed")
        r.reasons.forEach { rs -> Text("${rs.by + 1} (${rs.kind.label}): ${rs.detail}", style = MaterialTheme.typography.bodySmall) }
    }
    if (r.conflicts.isNotEmpty()) Panel {
        SectionLabel("Conflicts git will report (${r.conflicts.size})")
        r.conflicts.forEach { k ->
            Text("${k.path}${k.function?.let { "  ($it)" } ?: ""}${k.baseLines?.let { "  lines ${it.first + 1}-${it.last + 1}" } ?: ""}", style = MonoSmall, fontWeight = FontWeight.SemiBold)
            Text(k.kind.label + if (k.targetSide) ". The target changed these lines itself: resolve by hand." else ". Caused by ${k.causes.joinToString { "${it + 1}" }}.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Bad)
            if (k.ours.isNotEmpty() || k.theirs.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ConflictSide("Target", k.ours, Modifier.weight(1f))
                ConflictSide("Commit ${k.commit + 1}", k.theirs, Modifier.weight(1f))
            }
        }
    }
    if (r.missing.isNotEmpty()) Panel {
        SectionLabel("Missing on the target")
        r.missing.forEach { m ->
            Text("${Labels.of(m.req.from)} (commit ${m.commit + 1}) uses ${Labels.of(m.req.target)}", style = MonoSmall, color = Palette.Bad)
            Text(m.why.replaceFirstChar { it.uppercase() } + ".", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
    }
    if (r.signatureMismatches.isNotEmpty()) Panel {
        SectionLabel("Calls that will not match")
        r.signatureMismatches.forEach { m -> Text("${Labels.of(m.req.from)} calls ${m.req.signature}; the target has ${m.targetSignature}", style = MonoSmall, color = Palette.Bad) }
    }
    if (r.behaviourChanges.isNotEmpty()) Panel {
        SectionLabel("Will behave differently than on ${a.source}")
        r.behaviourChanges.forEach { m ->
            Text("${Labels.of(m.req.from)} calls ${Labels.of(m.req.target)}: its body on ${a.target} differs" + (m.provider?.let { " (commit ${it + 1} changed it on the branch)" } ?: " (changed on ${a.target})"),
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (r.followUps.isNotEmpty()) Panel {
        SectionLabel("Later commits that touch the same code")
        r.followUps.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label(f.commit), Modifier.weight(1f), style = MonoSmall, maxLines = 1)
                if (f.revert) Tag("Revert", Palette.Bad, Palette.BadSoft) else if (f.fix) Tag("Fix", Palette.Test, Palette.TestSoft)
            }
            Text(f.detail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
    }
    val impact = r.impact
    val lg = c.reportGraph
    if (impact != null && lg != null) Panel {
        SectionLabel("Impact on ${a.target} after the pick")
        Text("${impact.changedIds.size} changed, ${impact.affectedIds.size} affected, ${impact.ranking.count { it.overlap.isNotEmpty() || it.distance != null }} tests reach it",
            style = MaterialTheme.typography.bodySmall)
        WebLegend(true)
        Surface(Modifier.fillMaxWidth().height(380.dp), shape = Radius, border = BorderStroke(1.dp, Palette.Border)) {
            var sel by remember { mutableStateOf<String?>(null) }
            SpiderWeb(lg, false, true, impact, sel, null, 0, { sel = it }, Modifier.fillMaxSize())
        }
        val tests = impact.ranking.filter { it.overlap.isNotEmpty() || it.distance != null }.take(8)
        if (tests.isNotEmpty()) {
            SectionLabel("Run these tests after picking")
            tests.forEach { Text("${it.test.name}  (${it.test.file})", style = MonoSmall, maxLines = 1) }
            SecondaryButton("Copy test command", { clipboard.setText(AnnotatedString(com.changescope.analysis.Report.runCommands(impact, 10))); vm.message = "Test command copied." })
        }
    }
    if (r.plan.isNotEmpty() && r.verdict != Verdict.BLOCKED) Panel {
        SectionLabel("Commands")
        val cmd = PickSimulator.commands(h, r, a.target)
        Box(Modifier.fillMaxWidth().background(Palette.Sunken).horizontalScroll(rememberScrollState()).padding(8.dp)) { Text(cmd, style = MonoSmall, softWrap = false) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Copy commands", { clipboard.setText(AnnotatedString(cmd)); vm.message = "Commands copied." })
            SecondaryButton("Share report", {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Cherry-pick check: ${h.repoName}")
                    .putExtra(Intent.EXTRA_TEXT, PickSimulator.markdown(h, r, a.target, a.source)), "Share report"))
            })
        }
    }
    if (r.verdict == Verdict.ALREADY_APPLIED) EmptyState("Nothing to pick", "${a.target} already contains the picked commits' changes.")
}

@Composable
private fun ConflictSide(title: String, lines: List<String>, modifier: Modifier) {
    Column(modifier.background(Palette.Sunken).padding(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
        lines.forEach { Text(it, style = MonoSmall, maxLines = 1) }
        if (lines.isEmpty()) Text("(nothing)", style = MonoSmall, color = Palette.Faint)
    }
}
