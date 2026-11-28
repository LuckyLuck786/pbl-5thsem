package com.changescope.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import com.changescope.domain.AnalysisRecord
import com.changescope.domain.JobStatus
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.components.Divider
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.components.StatusTag
import com.changescope.ui.components.formatTime
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

/** Analysis history: previous runs, commit hashes, timestamps and method versions. */
@Composable
fun HistoryScreen(vm: AppViewModel) {
    var projectFilter by remember { mutableStateOf(vm.selectedId) }
    var statusFilter by remember { mutableStateOf<JobStatus?>(null) }
    val rows = vm.analyses.filter { (projectFilter == null || it.projectId == projectFilter) && (statusFilter == null || it.status == statusFilter) }
    Page("Analysis history", "${vm.analyses.size} runs saved on this phone", onBack = { vm.back() }) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(projectFilter == null, { projectFilter = null }, label = { Text("All repositories") }, shape = RoundedCornerShape(3.dp))
            vm.projects.forEach { p -> FilterChip(projectFilter == p.id, { projectFilter = p.id }, label = { Text(p.repo) }, shape = RoundedCornerShape(3.dp)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(statusFilter == null, { statusFilter = null }, label = { Text("Any status") }, shape = RoundedCornerShape(3.dp))
            JobStatus.entries.forEach { s ->
                FilterChip(statusFilter == s, { statusFilter = if (statusFilter == s) null else s }, label = { Text(s.name.lowercase().replaceFirstChar { it.uppercase() }) }, shape = RoundedCornerShape(3.dp))
            }
        }
        when {
            !vm.loaded -> { SkeletonPanel(); SkeletonPanel() }
            rows.isEmpty() -> EmptyState("No matching runs", "Open a repository and choose Compare to run an analysis.")
            else -> Panel(padding = 0.dp) {
                rows.forEachIndexed { i, a ->
                    if (i > 0) Divider()
                    AnalysisRow(a, vm.project(a.projectId)?.fullName ?: "Removed repository") { vm.open(Screen.Analysis(a.id)) }
                }
            }
        }
        Text("Results are recomputed from saved snapshots and the stored method version, so they match the original run exactly.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
    }
}

@Composable
fun AnalysisRow(a: AnalysisRecord, projectName: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("#${a.id}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("${a.base.take(7)}..${a.target.take(7)}" + (a.pr?.let { "  PR #$it" } ?: ""), style = MonoSmall)
            }
            Text("$projectName, ${a.method.version}, ${formatTime(a.createdAt)}" + (a.retryOf?.let { ", retry of #$it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        StatusTag(a.status)
    }
}
