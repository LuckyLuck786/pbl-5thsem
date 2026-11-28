package com.changescope.ui.pulls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.changescope.domain.Method
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.components.Tag
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

/** Pull requests of the repository; each can be analysed against the commit it branched from. */
@Composable
fun PullsScreen(vm: AppViewModel, projectId: Long) {
    val p = vm.project(projectId) ?: return
    LaunchedEffect(projectId) { if (vm.pulls[projectId] == null) vm.loadPulls(p) }
    val st = vm.pulls[projectId]
    Page("Pull requests", p.fullName, onBack = { vm.back() }, actions = { LinkButton("Refresh", { vm.loadPulls(p) }) }) {
        if (!vm.services.signedIn) Banner("Signed out: pull requests use GitHub's 60 requests per hour. Sign in in Settings for 5000.", BannerKind.INFO) {
            LinkButton("Settings", { vm.open(Screen.Settings) })
        }
        Text("Analysing a pull request compares its newest commit with the commit it branched from, like GitHub's Files changed view.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        st?.error?.let { Banner(it, BannerKind.ERROR) { LinkButton("Retry", { vm.loadPulls(p) }) } }
        if (st == null || (st.loading && st.pulls.isEmpty())) { SkeletonPanel(3); SkeletonPanel(3); return@Page }
        if (st.pulls.isEmpty() && st.error == null) EmptyState("No pull requests", "This repository has no open or closed pull requests.")
        st.pulls.forEach { pr ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("#${pr.number}", style = MaterialTheme.typography.titleMedium, color = Palette.Muted)
                    Spacer(Modifier.width(8.dp))
                    Text(pr.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                    when {
                        pr.merged -> Tag("Merged", Palette.Test, Palette.TestSoft)
                        pr.state == "open" -> Tag("Open", Palette.Ok, Palette.OkSoft)
                        else -> Tag("Closed", Palette.Bad, Palette.BadSoft)
                    }
                }
                Text("${pr.headRef} into ${pr.baseRef}  ·  ${pr.author}  ·  ${pr.updated}", style = MonoSmall, color = Palette.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Analyse", { vm.analyzePull(p, pr, Method.COMBINED) })
                }
            }
        }
    }
}
