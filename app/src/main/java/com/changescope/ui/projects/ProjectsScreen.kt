package com.changescope.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.changescope.data.Store
import com.changescope.domain.Project
import com.changescope.ui.AppViewModel
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.Radius
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Tag
import com.changescope.ui.components.formatTime
import com.changescope.ui.home.ConnectForm
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

/** Connected repositories: switch, refresh, remove, or connect another one. */
@Composable
fun ProjectsScreen(vm: AppViewModel) {
    var pendingDelete by remember { mutableStateOf<Project?>(null) }
    Page("Repositories", "${vm.projects.size} connected", onBack = { vm.back() }) {
        SectionLabel("Connect another repository")
        ConnectForm(vm)
        SectionLabel("Connected")
        vm.projects.forEach { p ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.fullName, style = MaterialTheme.typography.titleMedium)
                        Text("${p.branch}  ${p.headSha?.take(7) ?: ""}", style = MonoSmall, color = Palette.Muted)
                    }
                    when (p.status) {
                        Store.STATUS_READY -> Tag("Ready", Palette.Ok, Palette.OkSoft)
                        Store.STATUS_FAILED -> Tag("Failed", Palette.Bad, Palette.BadSoft)
                        else -> Tag("Graphifying", Palette.Accent, Palette.AccentSoft)
                    }
                }
                p.graphifiedAt?.let { Text("Graphified ${formatTime(it)}  ·  ${vm.analyses.count { a -> a.projectId == p.id }} analyses", style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (p.id == vm.selectedId) SecondaryButton("Showing", {}, enabled = false) else PrimaryButton("Show web", { vm.select(p.id) })
                    SecondaryButton("Re-graphify", { vm.select(p.id); vm.runGraphify(p.id) })
                    Spacer(Modifier.weight(1f))
                    LinkButton("Remove", { pendingDelete = p }, Palette.Bad)
                }
            }
        }
    }
    pendingDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null }, shape = Radius, containerColor = Palette.Surface, tonalElevation = 0.dp,
            title = { Text("Remove ${p.fullName}?") },
            text = { Text("This deletes its saved snapshots, graph and ${vm.analyses.count { it.projectId == p.id }} analyses from this phone. The repository on GitHub is not touched. This cannot be undone.") },
            confirmButton = { LinkButton("Remove", { vm.deleteProject(p); pendingDelete = null }, Palette.Bad) },
            dismissButton = { LinkButton("Keep", { pendingDelete = null }) }
        )
    }
}
