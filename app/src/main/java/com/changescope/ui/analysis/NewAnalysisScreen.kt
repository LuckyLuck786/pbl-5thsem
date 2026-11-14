package com.changescope.ui.analysis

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.changescope.analysis.Engine
import com.changescope.domain.Commit
import com.changescope.domain.Method
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

@Composable
fun NewAnalysisScreen(vm: AppViewModel, s: Screen.NewAnalysis) {
    val p = vm.project(s.projectId) ?: return
    val repo = vm.repo(p)
    var base by remember { mutableStateOf(s.base ?: repo.commits[repo.commits.size - 2].hash) }
    var target by remember { mutableStateOf(s.target ?: repo.commits.last().hash) }
    var method by remember { mutableStateOf(Method.COMBINED) }
    val same = base == target
    val reversed = repo.indexOf(base) > repo.indexOf(target)
    val stale = repo.coverageBaseline != base
    val missing = repo.tests.count { it.covers.isEmpty() }

    Page("New analysis", "${p.name}  ${p.path}", onBack = { vm.back() }) {
        SectionLabel("1. Base revision")
        CommitPicker(repo.commits, base) { base = it }
        SectionLabel("2. Target revision")
        CommitPicker(repo.commits, target) { target = it }
        if (same) Banner("Base and target are the same revision. Pick two different commits.", BannerKind.ERROR)
        else if (reversed) Banner("The base is newer than the target. The job will stop at the revision check with an actionable error, which you can retry with the revisions swapped.", BannerKind.WARN)

        SectionLabel("3. Ranking method")
        Panel(padding = 4.dp) {
            Method.entries.forEach { m ->
                Row(Modifier.fillMaxWidth().clickable { method = m }.padding(8.dp), verticalAlignment = Alignment.Top) {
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

        SectionLabel("4. Coverage and limitations")
        Panel {
            KeyValue("Baseline", repo.coverageBaseline, mono = true)
            KeyValue("Status", if (stale) "Stale for this base. Coverage predates $base." else "Fresh. Collected at the base revision.")
            KeyValue("Tests", "${repo.tests.size} total, $missing without coverage")
            KeyValue("Score type", Engine.SCORE_TYPE)
            Text("Missing coverage is shown as missing, never as no impact. Calls that cannot be resolved statically are listed rather than guessed.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        PrimaryButton("Start analysis", { vm.startAnalysis(p.id, base, target, method) }, Modifier.fillMaxWidth(), enabled = !same)
    }
}

@Composable
private fun CommitPicker(commits: List<Commit>, selected: String, onSelect: (String) -> Unit) {
    Panel(padding = 4.dp) {
        commits.forEach { c ->
            Row(Modifier.fillMaxWidth().clickable { onSelect(c.hash) }.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(c.hash == selected, { onSelect(c.hash) }, colors = RadioButtonDefaults.colors(selectedColor = Palette.Accent))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.hash, style = MonoSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Text(c.message, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    }
                    Text("${c.author}, ${c.date}", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
            }
        }
    }
}
