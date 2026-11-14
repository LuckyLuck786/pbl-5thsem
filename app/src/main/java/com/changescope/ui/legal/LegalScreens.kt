package com.changescope.ui.legal

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Tag
import com.changescope.ui.theme.Palette

private const val VERSION = "0.7.0"
private const val UPDATED = "14 November 2026"

@Composable
private fun Para(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
fun AboutScreen(vm: AppViewModel) {
    Page("About ChangeScope", "Version $VERSION", onBack = { vm.back() }) {
        Panel {
            Para("ChangeScope compares two revisions of a Python repository, maps changed lines to functions, traces potential impact through a partial call graph, and ranks regression tests with an explainable heuristic.")
            Para("This Android build is a self-contained simulation of the PRD. The analysis engine runs on the device against bundled demo repositories, because Android cannot run Git, Python or a FastAPI backend.")
        }
        Panel {
            SectionLabel("Requirement status")
            listOf(
                "FR-01 Register project" to "Done", "FR-02 Compare revisions" to "Done", "FR-03 Changed functions" to "Done",
                "FR-04 Dependency graph" to "Partial", "FR-05 Coverage mapping" to "Done", "FR-06 Rank tests" to "Done",
                "FR-07 Explain results" to "Done", "FR-08 Analysis jobs" to "Done", "FR-09 Execute tests" to "Simulated",
                "FR-10 Export report" to "Markdown, JSON", "Phase 2 ML model" to "Not started", "Phase 2 evaluation" to "Simulated"
            ).forEach { (k, v) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    when (v) {
                        "Done" -> Tag(v, Palette.Ok, Palette.OkSoft)
                        "Not started" -> Tag(v)
                        else -> Tag(v, Palette.Warn, Palette.WarnSoft)
                    }
                }
            }
        }
        Panel {
            SectionLabel("Engine")
            KeyValue("Parser", "Line-based Python subset")
            KeyValue("Diff", "Longest common subsequence")
            KeyValue("Graph", "Typed caller to callee edges, reverse BFS")
            KeyValue("Storage", "SQLite on device")
        }
        Row {
            LinkButton("Terms", { vm.open(Screen.Terms) })
            LinkButton("Privacy", { vm.open(Screen.Privacy) })
        }
    }
}

@Composable
fun TermsScreen(vm: AppViewModel) {
    Page("Terms of use", "Last updated $UPDATED", onBack = { vm.back() }) {
        Panel {
            SectionLabel("1. What this is")
            Para("ChangeScope is a student semester project provided for learning and demonstration. It is not a commercial product and comes with no warranty.")
            SectionLabel("2. Advisory results")
            Para("Impact predictions and test rankings are heuristic. Affected does not mean broken, and a low rank does not mean a test can be skipped safely. You remain responsible for what you test and ship.")
            SectionLabel("3. Approved repositories")
            Para("Only repositories on the approved list can be analysed. Do not attempt to point the tool at code you are not allowed to read.")
            SectionLabel("4. Test execution")
            Para("Test runs in this build are simulated. Outcomes come from controlled faults in the demo repositories and do not reflect real executions.")
            SectionLabel("5. Changes")
            Para("These terms may change as the project develops. The date above shows the latest revision.")
        }
    }
}

@Composable
fun PrivacyScreen(vm: AppViewModel) {
    Page("Privacy policy", "Last updated $UPDATED", onBack = { vm.back() }) {
        Panel {
            SectionLabel("Data we store")
            Para("Project names, repository paths, analysis inputs (revisions and method), job logs and test outcomes. Everything is kept in a SQLite database on this device.")
            SectionLabel("Data we send")
            Para("None. The app has no network permission, no analytics and no crash reporting. Reports leave the device only when you choose Share or Copy.")
            SectionLabel("Source code")
            Para("The engine reads the bundled demo repositories only. It never executes project code, and job logs exclude source contents.")
            SectionLabel("Deleting data")
            Para("Delete a project from the dashboard to remove it with all its analyses and test runs. Uninstalling the app removes everything.")
        }
    }
}
