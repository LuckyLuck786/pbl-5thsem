package com.changescope.ui.account

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.changescope.ai.AiProvider
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.Radius
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Segmented
import com.changescope.ui.components.Tag
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

/** Secrets: a password keyboard, so the keyboard app neither autocorrects them nor learns them as suggestions. */
private val SECRET_KEYBOARD = androidx.compose.foundation.text.KeyboardOptions(
    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false
)

@Composable
fun SettingsScreen(vm: AppViewModel, requestNotifications: () -> Unit) {
    val a = vm.account
    Page("Settings", "GitHub sign-in, AI explanations and watching", onBack = { vm.back() }) {
        GitHubPanel(vm)
        AiPanel(vm)
        WatchPanel(vm, requestNotifications)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LinkButton("Privacy", { vm.open(Screen.Privacy) }, Palette.Muted)
            LinkButton("Terms", { vm.open(Screen.Terms) }, Palette.Muted)
        }
        a.error?.let { Banner(it, BannerKind.ERROR) { LinkButton("Dismiss", { a.error = null }) } }
    }
}

@Composable
private fun GitHubPanel(vm: AppViewModel) {
    val a = vm.account
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var pat by remember { mutableStateOf("") }
    SectionLabel("GitHub")
    Panel {
        if (a.login != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tag("Signed in", Palette.Ok, Palette.OkSoft)
                Text(a.login!!, style = MaterialTheme.typography.titleMedium)
            }
            Text("5000 requests per hour, private repositories your token can read, pull requests and GitHub Actions logs.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            SecondaryButton("Sign out", { a.signOut() }, color = Palette.Bad)
            return@Panel
        }
        Text("Without sign-in DELTA reads public repositories with GitHub's limit of 60 requests per hour. Sign in for 5000 per hour, " +
            "private repositories, and CI test results from GitHub Actions logs.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        val dc = a.device
        if (a.deviceFlowAvailable) {
            if (dc == null) PrimaryButton("Sign in with GitHub", { a.startDeviceFlow() }, enabled = !a.busy)
            else {
                Text("Open ${dc.verificationUri} and enter this code:", style = MaterialTheme.typography.bodyMedium)
                Text(dc.userCode, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = MonoSmall.fontFamily))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Open GitHub", {
                        clipboard.setText(AnnotatedString(dc.userCode))
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dc.verificationUri)))
                    })
                    SecondaryButton("Cancel", { a.cancelDeviceFlow() })
                }
                Text("The code is copied to the clipboard. DELTA waits here until you approve.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            }
        } else {
            Text("Browser sign-in needs an OAuth app client ID in local.properties (delta.githubClientId). A personal access token works now:",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        OutlinedTextField(pat, { pat = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Radius, label = { Text("Personal access token") },
            visualTransformation = PasswordVisualTransformation(), textStyle = MonoSmall, keyboardOptions = SECRET_KEYBOARD)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SecondaryButton(if (a.busy) "Checking..." else "Save token", { a.savePat(pat); pat = "" }, enabled = !a.busy && pat.isNotBlank())
            LinkButton("Create a token", { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens?type=beta"))) })
        }
        Text("Read-only access is enough (Contents, Metadata, Pull requests, Actions). The token is encrypted with the Android Keystore and never leaves this phone except to GitHub.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
}

@Composable
private fun AiPanel(vm: AppViewModel) {
    val a = vm.account
    SectionLabel("AI explanations (optional)")
    Panel {
        Text("An analysis can be explained in plain English by an AI provider using your own API key. This sends the changed code, " +
            "the impact paths and test names of that analysis to the provider. It is off until you allow it, and every request shows the exact text first.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Allow sending code to the AI provider", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(a.consent, { a.allowSending(it) }, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Accent))
        }
        Segmented(AiProvider.values().toList(), a.provider, { it.label }, { a.selectProvider(it) })
        val p = a.provider
        var key by remember(p) { mutableStateOf("") }
        var model by remember(p) { mutableStateOf(a.model(p)) }
        KeyValue("Key", if (a.hasKey(p)) "Saved (encrypted on this phone)" else "Not set")
        OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Radius, label = { Text("${p.label} API key") },
            visualTransformation = PasswordVisualTransformation(), textStyle = MonoSmall, keyboardOptions = SECRET_KEYBOARD)
        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Radius, label = { Text("Model") }, textStyle = MonoSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Save", { if (key.isNotBlank()) a.setKey(p, key); a.setModel(p, model); key = "" })
            SecondaryButton("Test key", { a.testKey(p) }, enabled = a.hasKey(p))
            if (a.hasKey(p)) LinkButton("Remove key", { a.setKey(p, "") }, Palette.Bad)
        }
        a.keyStatus[p]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("Works")) Palette.Ok else Palette.Muted) }
        Text("Requests go only to ${p.host} over HTTPS. Testing a key sends one short sentence, no code.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
}

@Composable
private fun WatchPanel(vm: AppViewModel, requestNotifications: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(vm.projects.size) { vm.projects.forEach { vm.loadStars(it.id) } }
    SectionLabel("Watching")
    Panel {
        Text("Star functions in a node's details, then watch the repository. Every 30 minutes DELTA checks for new commits and notifies you " +
            "when one changes or affects a starred function.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        if (vm.projects.isEmpty()) Text("Connect a repository first.", style = MaterialTheme.typography.bodySmall)
        vm.projects.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(p.fullName, style = MaterialTheme.typography.bodyMedium)
                    Text("${vm.stars[p.id]?.size ?: 0} starred" + (p.watchSha?.let { ", last checked ${it.take(7)}" } ?: ""), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
                Switch(p.watch, { on -> if (on) requestNotifications(); vm.setWatch(p, on) }, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Accent))
            }
        }
        if (vm.projects.any { it.watch }) SecondaryButton("Check now", { vm.checkWatchNow() })
        vm.watchCheck?.let { Text(it, style = MonoSmall, color = Palette.Muted) }
    }
}
