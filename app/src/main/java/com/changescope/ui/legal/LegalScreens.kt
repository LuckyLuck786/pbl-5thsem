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

private const val VERSION = "2.0.0"
private const val UPDATED = "21 November 2026"

@Composable
private fun Para(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
fun AboutScreen(vm: AppViewModel) {
    Page("About DELTA", "Version $VERSION", onBack = { vm.back() }) {
        Panel {
            Para("DELTA (Dependency and Execution Linked Test Analysis) graphifies a GitHub repository on the phone: every Python, TypeScript, JavaScript, Java, Kotlin and Go function becomes a node in a spider web around the repository, linked by calls, references, imports and HTTP requests between services.")
            Para("Comparing two commits colours the web: changed code in orange, code that depends on it in red, everything else in green. Tests are ranked by how directly they reach the change, with the evidence for each rank.")
        }
        Panel {
            SectionLabel("Requirement status")
            listOf(
                "FR-01 Register repository" to "Done", "FR-02 Compare revisions" to "Done", "FR-03 Changed functions" to "Done",
                "FR-04 Dependency graph" to "Partial", "FR-05 Coverage mapping" to "Static", "FR-06 Rank tests" to "Done",
                "FR-07 Explain results" to "Done", "FR-08 Analysis jobs" to "Done", "FR-09 Execute tests" to "Command export",
                "FR-10 Export report" to "Markdown, JSON", "Phase 2 ML model" to "Not started", "Research study" to "Done",
                "CI ground truth and APFD" to "Done", "Cross-service routes" to "Done", "Pull requests and sign-in" to "Done",
                "Co-change and hotspots" to "Done", "Change risk and test gaps" to "Done", "Cycles and rules" to "Done",
                "Vulnerable dependencies" to "Done", "Time-lapse and export" to "Done", "Watch and notify" to "Done", "AI explanation (opt-in)" to "Done", "Cherry-pick check" to "Done"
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
            KeyValue("Graphify", "On-device parsers for Python, TypeScript/JavaScript, Java, Kotlin and Go")
            KeyValue("Graph", "Modules, functions, routes, tests; call, reference, import and HTTP edges")
            KeyValue("Impact", "Reverse breadth-first search from changed code, across services")
            KeyValue("Storage", "SQLite and cached zip snapshots on the phone; secrets in the Android Keystore")
            KeyValue("Network", "GitHub and OSV.dev over HTTPS; an AI provider only if you opt in")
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
            Para("DELTA is a student semester project provided for learning, demonstration and research. It comes with no warranty.")
            SectionLabel("2. Advisory results")
            Para("Impact predictions and test rankings are heuristic. Affected does not mean broken, and a low rank does not mean a test can be skipped safely. You remain responsible for what you test and ship.")
            SectionLabel("3. Repositories")
            Para("Connect only repositories you are allowed to read. DELTA downloads source snapshots, pull requests and CI logs from GitHub with your token if you sign in, and is subject to GitHub's terms and rate limits.")
            SectionLabel("3a. AI providers")
            Para("If you turn on AI explanations, you use your own API key under the provider's terms (xAI, Groq or Google). You decide what is sent; AI text can be wrong and must be checked.")
            SectionLabel("4. Test execution")
            Para("DELTA never runs a repository's code. It can give you a command to run the ranked tests yourself.")
            SectionLabel("5. Changes")
            Para("These terms may change as the project develops. The date above shows the latest revision.")
        }
    }
}

@Composable
fun PrivacyScreen(vm: AppViewModel) {
    Page("Privacy policy", "Last updated $UPDATED", onBack = { vm.back() }) {
        Panel {
            SectionLabel("Data DELTA stores")
            Para("Repository names, commit lists and changed-file lists, downloaded source snapshots, CI results, starred functions, rules and analysis history, in app-private storage on this phone. A GitHub token and AI API keys, if you add them, are encrypted with a key held in the Android Keystore. App backup is disabled.")
            SectionLabel("Network use")
            Para("DELTA contacts api.github.com, codeload.github.com and github.com (sign-in) over HTTPS for repositories, commits, pull requests and GitHub Actions results, and api.osv.dev to look up dependency vulnerabilities (only package names and versions are sent). It has no account of its own, no analytics and no crash reporting.")
            SectionLabel("AI explanations (off by default)")
            Para("Only when you turn this on and press Send, the text shown on screen (changed code of one analysis, its impact paths, test gaps and test names) is sent to the provider you chose: api.x.ai (Grok), api.groq.com (Groq) or generativelanguage.googleapis.com (Gemini). Their privacy policies then apply.")
            SectionLabel("Notifications")
            Para("If you watch a repository, a background job checks GitHub for new commits about every 30 minutes and notifies you on this phone. Nothing about you is sent.")
            SectionLabel("Source code")
            Para("Source is parsed as text on the phone and never executed. It leaves the phone only to an AI provider you explicitly send it to, or when you choose Share or Copy.")
            SectionLabel("Deleting data")
            Para("Remove a repository from the Repositories screen to delete its snapshots, graph, history and analyses. Sign out and remove keys in Settings. Uninstalling the app removes everything.")
        }
    }
}
