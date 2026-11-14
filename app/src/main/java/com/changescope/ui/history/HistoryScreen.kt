package com.changescope.ui.history

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.changescope.domain.JobStatus
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.components.Divider
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.dashboard.AnalysisRow
import com.changescope.ui.theme.Palette

/** Analysis history: previous runs, commit hashes, timestamps and method versions. */
@Composable
fun HistoryScreen(vm: AppViewModel) {
    var projectFilter by remember { mutableStateOf<Long?>(null) }
    var statusFilter by remember { mutableStateOf<JobStatus?>(null) }
    val rows = vm.analyses.filter { (projectFilter == null || it.projectId == projectFilter) && (statusFilter == null || it.status == statusFilter) }

    Page("Analysis history", "${vm.analyses.size} runs saved on this device", onBack = { vm.back() }) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(projectFilter == null, { projectFilter = null }, label = { Text("All projects") }, shape = RoundedCornerShape(3.dp))
            vm.projects.forEach { p -> FilterChip(projectFilter == p.id, { projectFilter = p.id }, label = { Text(p.name) }, shape = RoundedCornerShape(3.dp)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(statusFilter == null, { statusFilter = null }, label = { Text("Any status") }, shape = RoundedCornerShape(3.dp))
            JobStatus.entries.forEach { s ->
                FilterChip(statusFilter == s, { statusFilter = if (statusFilter == s) null else s },
                    label = { Text(s.name.lowercase().replaceFirstChar { it.uppercase() }) }, shape = RoundedCornerShape(3.dp))
            }
        }
        when {
            !vm.loaded -> { SkeletonPanel(); SkeletonPanel() }
            rows.isEmpty() -> EmptyState("No matching runs", "Change the filters, or start a new analysis from the dashboard.")
            else -> Panel(padding = 0.dp) {
                rows.forEachIndexed { i, a ->
                    if (i > 0) Divider()
                    AnalysisRow(a, vm.project(a.projectId)?.name ?: "Deleted project") { vm.open(Screen.Analysis(a.id)) }
                }
            }
        }
        Text("Results are recomputed from the stored revisions and method version when you open a run, so they match the original exactly.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
    }
}
