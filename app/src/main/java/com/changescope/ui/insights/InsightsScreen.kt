package com.changescope.ui.insights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.changescope.analysis.Graphify
import com.changescope.domain.CodeGraph
import com.changescope.domain.IMPACT_EDGES
import com.changescope.domain.NodeKind
import com.changescope.domain.Project
import com.changescope.insights.Architecture
import com.changescope.insights.History
import com.changescope.ui.AppViewModel
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.Radius
import com.changescope.ui.components.ScoreBar
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Segmented
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.components.Tag
import com.changescope.ui.components.formatTime
import com.changescope.ui.graph.NodeStyle
import com.changescope.ui.graph.WebOverlay
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

private val TABS = listOf("Hotspots", "Coupling", "Routes", "Architecture", "Dependencies", "Dead code")
private const val LIST_LIMIT = 40
private const val MINE_UNAUTH = 30
private const val MINE_AUTH = 100

@Composable
fun InsightsScreen(vm: AppViewModel, projectId: Long) {
    val p = vm.project(projectId) ?: return
    val g = vm.graphs[projectId]?.graph
    LaunchedEffect(projectId) { vm.insights.load(projectId); vm.openGraph(p) }
    var tab by rememberSaveable { mutableStateOf(TABS[0]) }
    Page("Insights", p.fullName, onBack = { vm.back() }) {
        Row(Modifier.fillMaxWidth()) {
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                item { Segmented(TABS, tab, { it }, { tab = it }) }
            }
        }
        if (g == null) { SkeletonPanel(4); return@Page }
        when (tab) {
            "Hotspots", "Coupling" -> HistoryTabs(vm, p, g, tab == "Hotspots")
            "Routes" -> RoutesTab(vm, g)
            "Architecture" -> ArchitectureTab(vm, p, g)
            "Dependencies" -> DependenciesTab(vm, p, g)
            else -> DeadCodeTab(vm, g)
        }
    }
}

private fun showOnWeb(vm: AppViewModel, overlay: WebOverlay) { vm.overlay = overlay; vm.home() }

@Composable
private fun MiningPanel(vm: AppViewModel, p: Project) {
    val st = vm.insights.mining[p.id]
    val mined = vm.insights.history[p.id]?.size ?: 0
    val limit = if (vm.services.signedIn) MINE_AUTH else MINE_UNAUTH
    Panel {
        Text("Commit history", style = MaterialTheme.typography.titleMedium)
        Text("Hotspots and co-change need the files each commit touched: one GitHub request per commit, saved on the phone. " +
            "Without sign-in the last $MINE_UNAUTH commits are read; signed in, up to $MINE_AUTH.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        KeyValue("Mined", "$mined commits")
        if (st?.running == true) {
            LinearProgressIndicator(progress = { if (st.total == 0) 1f else st.done.toFloat() / st.total }, modifier = Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {})
            Text("Read ${st.done} of ${st.total}", style = MonoSmall, color = Palette.Muted)
        } else SecondaryButton(if (mined == 0) "Mine history" else "Mine newer commits", { vm.insights.mine(p, limit) })
        st?.error?.let { Banner(it, BannerKind.WARN) }
    }
}

@Composable
private fun HistoryTabs(vm: AppViewModel, p: Project, g: CodeGraph, hotspots: Boolean) {
    MiningPanel(vm, p)
    val history = vm.insights.history[p.id].orEmpty()
    if (history.isEmpty()) { EmptyState("No history yet", "Mine the history above to see which files change most and which change together."); return }
    if (hotspots) {
        val hot = remember(history, g) { History.hotspots(history, g) }
        val heat = remember(hot, g) { History.heat(hot, g) }
        Panel {
            Text("Hotspots: change frequency x how much depends on the file", style = MaterialTheme.typography.titleMedium)
            PrimaryButton("Show heat on the web", {
                showOnWeb(vm, WebOverlay("Hotspots", heat.mapValues { (_, h) -> NodeStyle(heatColor(h), h > 0.5f, 0.35f + 0.65f * h) },
                    legend = listOf(heatColor(0.1f) to "Rarely changed", heatColor(0.6f) to "Often changed", heatColor(1f) to "Hottest")))
            })
        }
        val max = hot.maxOfOrNull { it.score } ?: 1.0
        Panel {
            hot.take(LIST_LIMIT).forEach { h ->
                Text(h.file, style = MonoSmall)
                ScoreBar((h.score / max).toFloat(), heatColor((h.score / max).toFloat()))
                Text("${h.changes} commits, ${h.fanIn} dependents", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            }
        }
    } else {
        val coupling = remember(history, g) { History.coupling(history, g) }
        Panel {
            Text("Files that change together", style = MaterialTheme.typography.titleMedium)
            Text("Pairs touched by at least ${History.MIN_SUPPORT} of the same commits, where at least ${(History.MIN_CONFIDENCE * 100).toInt()}% of one file's changes also touched the other. " +
                "Hidden coupling has no import or call between the files: static analysis alone would miss it.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            if (coupling.isNotEmpty()) PrimaryButton("Show coupling on the web", {
                val files = coupling.flatMap { listOf(it.a, it.b) }.toSet()
                showOnWeb(vm, WebOverlay("Co-change", files.associate { Graphify.moduleId(it) to NodeStyle(Palette.Changed, true, 1f) },
                    edges = coupling.map { History.edge(it) }, edgeColor = Palette.Changed, legend = listOf(Palette.Changed to "Changes with another file")))
            })
        }
        if (coupling.isEmpty()) EmptyState("No strong coupling", "No pair of files changed together often enough in the mined commits.")
        coupling.take(LIST_LIMIT).forEach { c ->
            Panel {
                Text(c.a, style = MonoSmall); Text(c.b, style = MonoSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag("${c.support} commits"); Tag("${(c.confidence * 100).toInt()}% confidence")
                    if (!c.staticLink) Tag("Hidden coupling", Palette.Bad, Palette.BadSoft) else Tag("Also linked in code", Palette.Ok, Palette.OkSoft)
                }
            }
        }
    }
}

fun heatColor(h: Float): Color = lerp(Color(0xFFF1E3C8), Color(0xFF9C2A00), h.coerceIn(0f, 1f))

@Composable
private fun RoutesTab(vm: AppViewModel, g: CodeGraph) {
    val cross = g.edges.count { it.type == com.changescope.domain.EdgeType.HTTP && it.dst.startsWith("route::") && g.nodes[it.src]?.file?.substringBefore('/') != g.nodes[it.dst]?.file?.substringBefore('/') }
    Panel {
        Text("HTTP routes and the requests that reach them", style = MaterialTheme.typography.titleMedium)
        KeyValue("Routes", "${g.routes.size}")
        KeyValue("Requests", "${g.httpCalls.size}, ${g.httpCalls.count { it.routes.isNotEmpty() }} matched to a route")
        KeyValue("Cross-service", "$cross links between top-level folders")
        Text("Routes come from FastAPI, Flask and Express registrations with their prefixes. A request matches the routes whose path ends with it, " +
            "because base URLs live in configuration.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        if (g.routes.isNotEmpty()) PrimaryButton("Show requests on the web", {
            val ids = g.routes.map { it.id }.toSet() + g.httpCalls.filter { it.routes.isNotEmpty() }.map { it.owner }
            showOnWeb(vm, WebOverlay("Routes", ids.associateWith { if (it.startsWith("route::")) NodeStyle(Palette.Route, true, 1f) else NodeStyle(Palette.Accent, true, 1f) },
                edges = g.edges.filter { it.type == com.changescope.domain.EdgeType.HTTP }.map { it.src to it.dst }, edgeColor = Palette.Route,
                legend = listOf(Palette.Route to "Route", Palette.Accent to "Sends a request")))
        })
    }
    if (g.routes.isEmpty()) EmptyState("No routes found", "No FastAPI, Flask or Express route registrations were recognised in this repository.")
    g.routes.sortedBy { it.path }.take(LIST_LIMIT * 2).forEach { r ->
        val senders = g.httpCalls.filter { r.id in it.routes }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tag(r.method, Palette.Route, Palette.RouteSoft); Spacer(Modifier.width(8.dp))
                Text(r.path, style = MonoSmall, modifier = Modifier.weight(1f))
            }
            Text("${r.file}:${r.start}" + (r.handler?.let { "  ->  ${it.substringAfter("::")}" } ?: ""), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            if (senders.isNotEmpty()) Text("Requested from: " + senders.distinctBy { it.owner }.take(6).joinToString { s -> "${if (s.owner.endsWith("::<module>")) s.file.substringAfterLast('/') else s.owner.substringAfterLast('/').substringAfter("::")} (${s.file.substringBefore('/')})" },
                style = MaterialTheme.typography.bodySmall)
        }
    }
    val unmatched = g.httpCalls.filter { it.routes.isEmpty() }
    if (unmatched.isNotEmpty()) Panel {
        SectionLabel("Requests with no matching route (${unmatched.size})")
        unmatched.take(LIST_LIMIT).forEach { Text("${it.method ?: "?"} ${it.path}  ${it.file}:${it.line}", style = MonoSmall) }
        Text("Usually an external API, a route in another repository, or a test that expects a 404.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
}

@Composable
private fun ArchitectureTab(vm: AppViewModel, p: Project, g: CodeGraph) {
    val rules = Architecture.builtInRules(g) + vm.insights.rules[p.id].orEmpty()
    val report = remember(g, rules) { Architecture.check(g, rules) }
    Panel {
        Text("Import cycles and rules", style = MaterialTheme.typography.titleMedium)
        KeyValue("Import cycles", "${report.cycles.size} (${report.cycleFiles.size} files)")
        KeyValue("Rule violations", "${report.violations.size}")
        if (report.cycles.isNotEmpty() || report.violations.isNotEmpty()) PrimaryButton("Show on the web", {
            val bad = report.cycleFiles.map { Graphify.moduleId(it) } + report.violations.flatMap { listOf(Graphify.moduleId(it.src), Graphify.moduleId(it.dst)) }
            val edges = report.violations.map { Graphify.moduleId(it.src) to Graphify.moduleId(it.dst) } +
                report.cycles.flatMap { cyc -> g.edges.filter { it.type == com.changescope.domain.EdgeType.IMPORT && it.src.substringBefore("::") in cyc && it.dst.substringBefore("::") in cyc }.map { it.src to it.dst } }
            showOnWeb(vm, WebOverlay("Architecture", bad.associateWith { NodeStyle(Palette.Bad, true, 1f) }, edges, Palette.Bad, legend = listOf(Palette.Bad to "In a cycle or breaking a rule")))
        })
    }
    Panel {
        SectionLabel("Rules")
        rules.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (r.builtIn) Tag("Built in") else LinkButton("Remove", { vm.insights.deleteRule(p.id, r.id) }, Palette.Bad)
            }
        }
        var from by remember { mutableStateOf("") }
        var to by remember { mutableStateOf("") }
        val tops = g.modules.keys.map { it.substringBefore('/', "") }.filter { it.isNotEmpty() }.distinct().sorted()
        Text("Add a rule: files under the first folder must not import files under the second." + if (tops.isNotEmpty()) " Top-level folders: ${tops.joinToString()}." else "",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        OutlinedTextField(from, { from = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Radius, label = { Text("Folder (for example frontend)") }, textStyle = MonoSmall)
        OutlinedTextField(to, { to = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Radius, label = { Text("Must not import (for example backend)") }, textStyle = MonoSmall)
        SecondaryButton("Add rule", { vm.insights.addRule(p.id, from, to); from = ""; to = "" }, enabled = from.isNotBlank() && to.isNotBlank())
    }
    report.cycles.take(LIST_LIMIT).forEachIndexed { i, c ->
        Panel { SectionLabel("Cycle ${i + 1} (${c.size} files)"); c.forEach { Text(it, style = MonoSmall) } }
    }
    if (report.violations.isNotEmpty()) Panel {
        SectionLabel("Violations")
        report.violations.take(LIST_LIMIT).forEach { v ->
            Text("${v.src}:${v.line}", style = MonoSmall)
            Text("imports ${v.dst}  (${v.rule.text})", style = MaterialTheme.typography.bodySmall, color = Palette.Bad)
        }
    }
    if (report.cycles.isEmpty() && report.violations.isEmpty()) EmptyState("No cycles or violations", "The import graph has no cycles and every rule holds.")
}

@Composable
private fun DependenciesTab(vm: AppViewModel, p: Project, g: CodeGraph) {
    val st = vm.insights.vulns[p.id]
    Panel {
        Text("Known vulnerabilities in dependencies", style = MaterialTheme.typography.titleMedium)
        Text("DELTA reads requirements*.txt, pyproject.toml, package.json with package-lock.json, go.mod and pom.xml, asks OSV.dev about each " +
            "versioned package (only names and versions are sent), and shows which of your functions use a vulnerable package.",
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        if (st?.running == true) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken)
        else SecondaryButton(if (st == null) "Check dependencies" else "Check again", { vm.insights.checkVulns(p, g) })
        st?.let { s ->
            KeyValue("Dependencies", "${s.deps.size} found, ${s.deps.count { it.version != null }} with a version")
            s.checkedAt?.let { KeyValue("Checked", formatTime(it)) }
            s.error?.let { Banner(it, BannerKind.ERROR) }
            if (s.results.isNotEmpty()) PrimaryButton("Show vulnerable code on the web", {
                val fns = s.results.flatMap { it.functions }.toSet()
                val files = s.results.flatMap { it.files }.map { Graphify.moduleId(it) }
                showOnWeb(vm, WebOverlay("Vulnerable dependencies", fns.associateWith { NodeStyle(Palette.Bad, true, 1f) } + files.associateWith { NodeStyle(Palette.Warn, true, 1f) },
                    legend = listOf(Palette.Bad to "Uses a vulnerable package", Palette.Warn to "Imports it")))
            })
        }
    }
    st?.takeIf { !it.running && it.checkedAt != null && it.results.isEmpty() }?.let { EmptyState("No known vulnerabilities", "OSV.dev has no advisories for the pinned versions found.") }
    st?.results?.take(LIST_LIMIT)?.forEach { v ->
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${v.dep.name} ${v.dep.version ?: ""}", Modifier.weight(1f), style = MonoSmall)
                Tag(v.dep.ecosystem)
                if (!v.dep.exact) { Spacer(Modifier.width(6.dp)); Tag("range", Palette.Warn, Palette.WarnSoft) }
            }
            Text(v.dep.manifest, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            v.vulns.forEach { x ->
                Text("${x.id}${x.severity?.let { " ($it)" } ?: ""}: ${x.summary}", style = MaterialTheme.typography.bodySmall)
                if (x.fixed.isNotEmpty()) Text("Fixed in ${x.fixed.take(3).joinToString()}", style = MaterialTheme.typography.bodySmall, color = Palette.Ok)
            }
            KeyValue("Reach", "${v.files.size} files, ${v.functions.size} functions")
            v.functions.take(8).forEach { Text(it.substringAfter("::") + "  " + it.substringBefore("::"), style = MonoSmall, color = Palette.Bad) }
        }
    }
}

@Composable
private fun DeadCodeTab(vm: AppViewModel, g: CodeGraph) {
    val dead = remember(g) {
        g.nodes.values.filter { n ->
            n.kind == NodeKind.FUNCTION && g.modules[n.file]?.isTest != true &&
                g.incoming[n.id].orEmpty().none { it.type in IMPACT_EDGES && g.nodes[it.src]?.kind != NodeKind.TEST } &&
                g.testLinks.values.none { n.id in it }
        }.sortedBy { it.id }
    }
    Panel {
        Text("Functions nothing in the repository uses", style = MaterialTheme.typography.titleMedium)
        Text("No call, reference or route reaches them, and no test does. Some are used by frameworks, reflection or code outside the repository, " +
            "so check before deleting.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        KeyValue("Candidates", "${dead.size} of ${g.stats.functions} functions")
        if (dead.isNotEmpty()) PrimaryButton("Show on the web", {
            showOnWeb(vm, WebOverlay("Possibly unused", dead.associate { it.id to NodeStyle(Palette.Faint, true, 1f) }, legend = listOf(Palette.Faint to "Nothing uses it")))
        })
    }
    if (dead.isEmpty()) EmptyState("Nothing unused", "Every function is called, referenced, routed to or tested.")
    Panel { dead.take(LIST_LIMIT * 2).forEach { Column { Text(it.label, style = MonoSmall); Text("${it.file}:${it.start}", style = MaterialTheme.typography.bodySmall, color = Palette.Muted) } } }
}
