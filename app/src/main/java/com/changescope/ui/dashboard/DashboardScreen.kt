package com.changescope.ui.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.changescope.data.Fixtures
import com.changescope.data.RegistrationErrors
import com.changescope.domain.AnalysisRecord
import com.changescope.domain.Project
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.Divider
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.Radius
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.components.StatusTag
import com.changescope.ui.components.formatTime
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

@Composable
fun DashboardScreen(vm: AppViewModel) {
    var pendingDelete by remember { mutableStateOf<Project?>(null) }
    Page("ChangeScope", "Code change impact analysis", actions = { LinkButton("History", { vm.open(Screen.History) }) }) {
        vm.message?.let { m -> Banner(m, BannerKind.OK) { LinkButton("Dismiss", { vm.message = null }) } }

        Text(
            "Compare two revisions of a Python repository, see which code is potentially affected, and run the most relevant tests first. " +
                "Predictions are advisory: affected does not mean broken.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.Muted
        )

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Projects", Modifier.weight(1f))
            LinkButton("Register project", { vm.open(Screen.Register) })
        }
        if (!vm.loaded) { SkeletonPanel(); SkeletonPanel() }
        else if (vm.projects.isEmpty()) {
            EmptyState("No projects yet", "Register an approved local repository to start comparing revisions.") {
                PrimaryButton("Register project", { vm.open(Screen.Register) })
            }
        } else vm.projects.forEach { p -> ProjectRow(vm, p) { pendingDelete = p } }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Recent analyses", Modifier.weight(1f))
            if (vm.analyses.isNotEmpty()) LinkButton("View all", { vm.open(Screen.History) })
        }
        if (!vm.loaded) SkeletonPanel(2)
        else if (vm.analyses.isEmpty()) {
            EmptyState("No analyses yet", "Pick a project above and choose New analysis. The demo-shop project has five commits to compare.")
        } else Panel(padding = 0.dp) {
            vm.analyses.take(RECENT_COUNT).forEachIndexed { i, a ->
                if (i > 0) Divider()
                AnalysisRow(a, vm.project(a.projectId)?.name ?: "Deleted project") { vm.open(Screen.Analysis(a.id)) }
            }
        }

        Spacer(Modifier.padding(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LinkButton("About", { vm.open(Screen.About) }, Palette.Muted)
            LinkButton("Terms", { vm.open(Screen.Terms) }, Palette.Muted)
            LinkButton("Privacy", { vm.open(Screen.Privacy) }, Palette.Muted)
        }
    }

    pendingDelete?.let { p ->
        val count = vm.analyses.count { it.projectId == p.id }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            shape = Radius,
            containerColor = Palette.Surface,
            tonalElevation = 0.dp,
            title = { Text("Delete ${p.name}?") },
            text = { Text("This removes the project and its $count saved analyses and test runs from this device. The repository itself is not touched. This cannot be undone.") },
            confirmButton = { LinkButton("Delete project", { vm.deleteProject(p); pendingDelete = null }, Palette.Bad) },
            dismissButton = { LinkButton("Keep it", { pendingDelete = null }) }
        )
    }
}

private const val RECENT_COUNT = 5

@Composable
private fun ProjectRow(vm: AppViewModel, p: Project, onDelete: () -> Unit) {
    val repo = vm.repo(p)
    val count = vm.analyses.count { it.projectId == p.id }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium)
                Text(p.path, style = MonoSmall, color = Palette.Muted)
            }
        }
        Text(repo.description, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Text(
            "${repo.commits.size} commits, ${repo.tests.size} tests, coverage baseline ${repo.coverageBaseline}, $count analyses",
            style = MaterialTheme.typography.bodySmall
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton("New analysis", { vm.open(Screen.NewAnalysis(p.id)) })
            SecondaryButton("Evaluate", { vm.open(Screen.Evaluate(p.id)) })
            Spacer(Modifier.weight(1f))
            LinkButton("Delete", onDelete, Palette.Bad)
        }
    }
}

@Composable
fun AnalysisRow(a: AnalysisRecord, projectName: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("#${a.id}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("${a.base}..${a.target}", style = MonoSmall)
            }
            Text(
                "$projectName, ${a.method.version}, ${formatTime(a.createdAt)}" + (a.retryOf?.let { ", retry of #$it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted
            )
        }
        StatusTag(a.status)
    }
}

/** Project setup (FR-01). Only paths on the approved list are accepted. */
@Composable
fun RegisterScreen(vm: AppViewModel) {
    var name by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var attempted by remember { mutableStateOf(false) }
    val errors = if (attempted) vm.validateProject(name, path) else RegistrationErrors()

    Page("Register project", "Approved local repositories only", onBack = { vm.back() }) {
        Panel {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Project name") }, singleLine = true,
                isError = errors.name != null, supportingText = errors.name?.let { e -> @Composable { Text(e) } }, shape = Radius)
            OutlinedTextField(path, { path = it }, Modifier.fillMaxWidth(), label = { Text("Repository path") }, singleLine = true,
                isError = errors.path != null, supportingText = errors.path?.let { e -> @Composable { Text(e) } }, shape = Radius,
                textStyle = MonoSmall)
            PrimaryButton("Register", { attempted = true; vm.registerProject(name, path) })
        }
        SectionLabel("Approved repositories")
        Text("The analysis backend can only read repositories on this list. Arbitrary paths and shell input are rejected.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Fixtures.approved.forEach { repo ->
            val registered = vm.projects.any { it.path == repo.path }
            Panel {
                Text(repo.defaultName, style = MaterialTheme.typography.titleMedium)
                Text(repo.path, style = MonoSmall, color = Palette.Muted)
                Text(repo.description, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                if (registered) Text("Already registered", style = MaterialTheme.typography.bodySmall, color = Palette.Ok)
                else LinkButton("Use this repository", { name = repo.defaultName; path = repo.path })
            }
        }
    }
}
