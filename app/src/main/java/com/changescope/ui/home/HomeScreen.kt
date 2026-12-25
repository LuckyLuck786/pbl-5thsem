package com.changescope.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.changescope.domain.NodeKind
import kotlinx.coroutines.launch
import com.changescope.ui.AppViewModel
import com.changescope.ui.GRAPHIFY_STAGES
import com.changescope.ui.GraphifyState
import com.changescope.ui.Screen
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.Radius
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Skeleton
import com.changescope.ui.components.Tag
import com.changescope.ui.graph.NodeDetails
import com.changescope.ui.graph.FocusRequest
import com.changescope.ui.graph.SpiderWeb
import com.changescope.ui.graph.WebLegend
import com.changescope.ui.graph.shortLabel
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

const val DEMO_REPO = "LuckyLuck786/lms-ai-platform"
private const val SEARCH_RESULTS = 6

@Composable
fun HomeScreen(vm: AppViewModel) {
    val p = vm.selected
    if (!vm.loaded) {
        Page("DELTA", "Dependency and Execution Linked Test Analysis") { Panel { Skeleton(height = 300.dp) } }
        return
    }
    if (p == null) { ConnectPage(vm); return }
    val state = vm.graphify[p.id]
    val loaded = vm.graphs[p.id]
    LaunchedEffect(p.id) { vm.openGraph(p); vm.ensureCommits(p.id) }
    val sub = loaded?.let { "${it.sha.take(7)}  ·  ${it.graph.stats.files} files  ·  ${it.graph.stats.functions} functions" } ?: "Graphifying"

    Page(p.fullName, sub, scroll = false, actions = {
        LinkButton("Repos", { vm.open(Screen.Projects) })
        if (loaded != null) LinkButton("Compare", { vm.open(Screen.Compare(p.id)) })
    }) {
        vm.message?.let { m -> Box(Modifier.padding(horizontal = 12.dp)) { Banner(m, BannerKind.OK) { LinkButton("Dismiss", { vm.message = null }) } } }
        when {
            state?.error != null -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                GraphifyProgress(state)
                Banner(state.error, BannerKind.ERROR) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Retry", { vm.runGraphify(p.id) })
                        SecondaryButton("Other repository", { vm.open(Screen.Projects) })
                    }
                }
            }
            loaded == null -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                GraphifyProgress(state ?: GraphifyState(0, "Starting", null))
                Panel { Skeleton(height = 260.dp); Skeleton(fraction = 0.6f) }
            }
            else -> GraphView(vm, p.id, loaded)
        }
    }
}

@Composable
private fun GraphView(vm: AppViewModel, projectId: Long, loaded: com.changescope.ui.LoadedGraph) {
    val g = loaded.graph
    var selected by rememberSaveable(loaded.sha) { mutableStateOf<String?>(null) }
    var focus by remember { mutableStateOf<FocusRequest?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var tests by rememberSaveable { mutableStateOf(false) }
    var links by rememberSaveable { mutableStateOf(true) }
    var overlay by rememberSaveable { mutableStateOf(false) }
    var resetKey by remember { mutableStateOf(0) }
    val latest = vm.latestCompleted(projectId)
    LaunchedEffect(latest?.id, overlay) { if (overlay && latest != null) vm.ensureResult(latest.id) }
    val impact = if (overlay && latest != null && latest.target == loaded.sha && vm.overlay == null) vm.result(latest.id) else null
    val webOverlay = vm.overlay
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var exportOpen by remember { mutableStateOf(false) }
    fun share(file: java.io.File, mime: String) {
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
        // ClipData carries the read grant to the share sheet's preview as well as to the chosen app.
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime).putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(file.name, uri) }
        ctx.startActivity(android.content.Intent.createChooser(send, "Share graph").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    val screenH = LocalConfiguration.current.screenHeightDp

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Radius,
                placeholder = { Text("Search functions and files") }, textStyle = MaterialTheme.typography.bodyMedium)
            if (query.length >= 2) {
                val hits = g.nodes.values.filter { it.kind != NodeKind.REPO && (it.label.contains(query, true) || (it.file?.contains(query, true) == true)) }
                    .sortedBy { it.label.length }.take(SEARCH_RESULTS)
                Surface(shape = Radius, color = Palette.Surface, border = BorderStroke(1.dp, Palette.Border)) {
                    Column {
                        if (hits.isEmpty()) Text("No match", Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                        hits.forEach { n ->
                            Text("${n.label}   ${n.file ?: ""}", Modifier.fillMaxWidth().clickable { selected = n.id; focus = FocusRequest(n.id); query = "" }.padding(10.dp),
                                style = MonoSmall, maxLines = 1)
                        }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(links, { links = !links }, label = { Text("Call links") }, shape = RoundedCornerShape(3.dp))
                FilterChip(tests, { tests = !tests }, label = { Text("Tests") }, shape = RoundedCornerShape(3.dp))
                if (latest != null && webOverlay == null) FilterChip(overlay, { overlay = !overlay }, label = { Text("Impact of #${latest.id}") }, shape = RoundedCornerShape(3.dp))
                if (webOverlay != null) FilterChip(true, { vm.overlay = null }, label = { Text("${webOverlay.title}  (clear)") }, shape = RoundedCornerShape(3.dp))
                LinkButton("Fit", { selected = null; focus = null; resetKey++ })
                LinkButton("Export", { exportOpen = !exportOpen })
            }
            if (exportOpen) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Share the graph as", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                SecondaryButton("PNG image", { scope.launch { try { share(vm.exportPng(vm.project(projectId)!!), "image/png") } catch (e: Exception) { vm.exportFailed(e) } } })
                SecondaryButton("JSON", { scope.launch { try { share(vm.exportJson(vm.project(projectId)!!), "application/json") } catch (e: Exception) { vm.exportFailed(e) } } })
            }
            if (webOverlay != null) com.changescope.ui.graph.OverlayLegend(webOverlay) else WebLegend(impact != null)
            if (overlay && latest != null && latest.target != loaded.sha) Text("Analysis #${latest.id} targets ${latest.target.take(7)}, not this snapshot. Open it from History.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Warn)
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            SpiderWeb(loaded, tests, links, impact, selected, focus, resetKey, { selected = it }, Modifier.fillMaxSize(), webOverlay)
            selected?.let { id ->
                Surface(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = (screenH * 0.42f).dp).padding(8.dp),
                    shape = Radius, color = Palette.Surface, border = BorderStroke(1.dp, Palette.BorderStrong)
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        NodeDetails(g, id, impact, onSelect = { selected = it; focus = FocusRequest(it) }, onFocus = { focus = FocusRequest(id) }, onClose = { selected = null },
                            starred = id in vm.stars[projectId].orEmpty(), onStar = { vm.toggleStar(projectId, id) })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Palette.Surface).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            LinkButton("Insights", { vm.open(Screen.Insights(projectId)) }, Palette.Muted)
            LinkButton("Pull requests", { vm.open(Screen.Pulls(projectId)) }, Palette.Muted)
            LinkButton("Cherry-pick", { vm.open(Screen.CherryPick(projectId)) }, Palette.Muted)
            LinkButton("Time-lapse", { vm.open(Screen.Timelapse(projectId)) }, Palette.Muted)
            LinkButton("History", { vm.open(Screen.History) }, Palette.Muted)
            LinkButton("Research", { vm.open(Screen.Study(projectId)) }, Palette.Muted)
            LinkButton("Refresh", { vm.runGraphify(projectId) }, Palette.Muted)
            LinkButton("Settings", { vm.open(Screen.Settings) }, Palette.Muted)
            LinkButton("About", { vm.open(Screen.About) }, Palette.Muted)
        }
    }
}

@Composable
fun GraphifyProgress(state: GraphifyState) {
    Panel {
        Text("Graphifying repository", style = MaterialTheme.typography.titleMedium)
        Text("DELTA reads every Python, TypeScript, JavaScript, Java, Kotlin and Go file, finds each function and HTTP route, and links calls, imports, requests and tests into one graph.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        LinearProgressIndicator(
            progress = { ((state.stage + (state.fraction ?: 0f)) / GRAPHIFY_STAGES.size).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {}
        )
        GRAPHIFY_STAGES.forEachIndexed { i, s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(80.dp)) {
                    when {
                        state.error != null && i == state.stage -> Tag("Failed", Palette.Bad, Palette.BadSoft)
                        i < state.stage -> Tag("Done", Palette.Ok, Palette.OkSoft)
                        i == state.stage -> Tag("Running", Palette.Accent, Palette.AccentSoft)
                        else -> Tag("Pending")
                    }
                }
                Text(s, style = MaterialTheme.typography.bodyMedium, color = if (i <= state.stage) Palette.Ink else Palette.Faint)
            }
        }
        if (state.detail.isNotEmpty()) Text(state.detail, style = MonoSmall, color = Palette.Muted)
    }
}

/** First run and "add repository": connect a public GitHub repository (FR-01). */
@Composable
fun ConnectPage(vm: AppViewModel, onBack: (() -> Unit)? = null) {
    Page("DELTA", "Dependency and Execution Linked Test Analysis", onBack = onBack) {
        Text("Connect a GitHub repository. DELTA graphifies it on this phone: every function becomes a node in a spider web around the repository, " +
            "and any two commits can be compared to see what a change affects and which tests to run first.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        ConnectForm(vm)
        SectionLabel("What happens next")
        Panel {
            listOf(
                "DELTA checks the repository and reads its last 100 commits from the GitHub API.",
                "It downloads one snapshot of the newest commit (public repositories without sign-in; private ones after signing in).",
                "It parses Python, TypeScript/JavaScript, Java, Kotlin and Go files and links calls, imports, HTTP routes and tests.",
                "The home screen shows the whole repository as a spider web. Snapshots stay on the phone for offline use."
            ).forEachIndexed { i, s -> Text("${i + 1}. $s", style = MaterialTheme.typography.bodySmall) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LinkButton("About", { vm.open(Screen.About) }, Palette.Muted)
            LinkButton("Terms", { vm.open(Screen.Terms) }, Palette.Muted)
            LinkButton("Privacy", { vm.open(Screen.Privacy) }, Palette.Muted)
        }
    }
}

@Composable
fun ConnectForm(vm: AppViewModel) {
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Panel {
        OutlinedTextField(
            input, { input = it; error = null }, Modifier.fillMaxWidth(), singleLine = true, shape = Radius,
            label = { Text("GitHub repository") }, placeholder = { Text("owner/name or https://github.com/owner/name") },
            isError = error != null, supportingText = error?.let { e -> @Composable { Text(e) } }, textStyle = MonoSmall,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { error = vm.connect(input) })
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton("Connect and graphify", { error = vm.connect(input) })
            LinkButton("Use demo repo", { input = DEMO_REPO; error = null })
        }
    }
}
