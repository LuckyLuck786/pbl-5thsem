package com.changescope.ui.compare

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.changescope.analysis.Report
import com.changescope.domain.CommitInfo
import com.changescope.domain.Method
import com.changescope.ui.AppViewModel
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

private const val COLLAPSED = 8

/** Pick a base commit and a target commit from the repository's real history (FR-02). */
@Composable
fun CompareScreen(vm: AppViewModel, projectId: Long, presetBase: String?, presetTarget: String?) {
    val p = vm.project(projectId) ?: return
    LaunchedEffect(projectId) { vm.ensureCommits(projectId) }
    val commits = vm.commits(projectId)
    Page("Compare commits", p.fullName, onBack = { vm.back() }, actions = { LinkButton("Cherry-pick", { vm.replace(com.changescope.ui.Screen.CherryPick(p.id)) }) }) {
        if (commits.isEmpty()) { SkeletonPanel(5); return@Page }
        var base by rememberSaveable { mutableStateOf(presetBase ?: commits[(commits.size - 2).coerceAtLeast(0)].sha) }
        var target by rememberSaveable { mutableStateOf(presetTarget ?: commits.last().sha) }
        var method by rememberSaveable { mutableStateOf(Method.COMBINED) }
        val bi = commits.indexOfFirst { it.sha == base }
        val ti = commits.indexOfFirst { it.sha == target }

        Text("The target's whole graph is shown with changed functions in orange and everything they affect in red.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        SectionLabel("1. Base commit (older)")
        CommitPicker(commits, base) { base = it }
        SectionLabel("2. Target commit (newer)")
        CommitPicker(commits, target) { target = it }
        when {
            base == target -> Banner("Base and target are the same commit. Pick two different commits.", BannerKind.ERROR)
            bi > ti -> Banner("The base is newer than the target. The job will stop with an error you can fix with Swap and retry.", BannerKind.WARN)
            else -> Text("${ti - bi} commit${if (ti - bi == 1) "" else "s"} between base and target.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        SectionLabel("3. Ranking method")
        Panel(padding = 4.dp) {
            Method.entries.forEach { m ->
                Row(Modifier.fillMaxWidth().clickable { method = m }.padding(6.dp), verticalAlignment = Alignment.Top) {
                    RadioButton(m == method, { method = m }, colors = RadioButtonDefaults.colors(selectedColor = Palette.Accent))
                    Column(Modifier.weight(1f).padding(top = 10.dp)) {
                        Row {
                            Text(m.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(8.dp))
                            Text(m.version, style = MonoSmall, color = Palette.Muted)
                        }
                        Text(m.description, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                }
            }
        }
        Panel {
            KeyValue("Score type", Report.SCORE_TYPE)
            KeyValue("Test links", "Static: what each test calls within a few hops. No test is run.")
            KeyValue("Network", "Snapshots download once and are then reused offline.")
        }
        PrimaryButton("Start analysis", { vm.startAnalysis(projectId, base, target, method) }, Modifier.fillMaxWidth(), enabled = base != target)
    }
}

@Composable
private fun CommitPicker(commits: List<CommitInfo>, selected: String, onSelect: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    // Newest first reads naturally; the selected commit is always shown.
    val newestFirst = commits.reversed()
    val shown = if (expanded) newestFirst else (newestFirst.take(COLLAPSED) + newestFirst.filter { it.sha == selected }).distinct()
    Panel(padding = 4.dp) {
        shown.forEach { c ->
            Row(Modifier.fillMaxWidth().clickable { onSelect(c.sha) }.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(c.sha == selected, { onSelect(c.sha) }, colors = RadioButtonDefaults.colors(selectedColor = Palette.Accent))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.short, style = MonoSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Text(c.message, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    }
                    Text("${c.author}, ${c.date}", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
            }
        }
        if (commits.size > COLLAPSED) LinkButton(if (expanded) "Show fewer" else "Show all ${commits.size} commits", { expanded = !expanded })
    }
}
