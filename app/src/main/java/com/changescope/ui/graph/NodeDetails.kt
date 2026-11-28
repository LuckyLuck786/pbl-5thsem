package com.changescope.ui.graph

import androidx.compose.foundation.background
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.changescope.domain.AnalysisResult
import com.changescope.domain.CodeGraph
import com.changescope.domain.EdgeType
import com.changescope.domain.NodeKind
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Tag
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

private const val LIST_LIMIT = 12
private const val SOURCE_LINES = 14

fun shortLabel(g: CodeGraph, id: String): String {
    val n = g.nodes[id] ?: return id.substringAfterLast('/')
    return when (n.kind) {
        NodeKind.FUNCTION, NodeKind.TEST, NodeKind.ROUTE -> n.label
        NodeKind.REPO -> n.label
        else -> n.file ?: n.label
    }
}

@Composable
fun KindTag(g: CodeGraph, id: String, impact: AnalysisResult?) {
    val kind = g.nodes[id]?.kind
    when {
        impact != null && id in impact.changedIds -> Tag("Changed", Palette.Changed, Palette.ChangedSoft)
        impact != null && (impact.dist[id] ?: 0) > 0 -> Tag("Affected d=${impact.dist[id]}", Palette.Affected, Palette.AffectedSoft)
        kind == NodeKind.ENTRY -> Tag("Entry point", Palette.Accent, Palette.AccentSoft)
        kind == NodeKind.MODULE -> Tag("File")
        kind == NodeKind.TEST -> Tag("Test", Palette.Test, Palette.TestSoft)
        kind == NodeKind.REPO -> Tag("Repository")
        kind == NodeKind.ROUTE -> Tag("HTTP route", Palette.Route, Palette.RouteSoft)
        else -> Tag("Function", Palette.Unaffected, Palette.UnaffectedSoft)
    }
}

/** Everything DELTA knows about one node: location, callers, callees, linked tests, impact path and source. */
@Composable
fun NodeDetails(
    g: CodeGraph, id: String, impact: AnalysisResult?, onSelect: (String) -> Unit, onFocus: () -> Unit, onClose: () -> Unit,
    starred: Boolean = false, onStar: (() -> Unit)? = null
) {
    val n = g.nodes[id] ?: return
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindTag(g, id, impact)
            Spacer(Modifier.width(8.dp))
            Text(n.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            if (onStar != null && (n.kind == NodeKind.FUNCTION || n.kind == NodeKind.ROUTE)) LinkButton(if (starred) "Unstar" else "Star", onStar, if (starred) Palette.Changed else Palette.Accent)
            LinkButton("Focus", onFocus)
            LinkButton("Close", onClose)
        }
        if (n.file != null) KeyValue("Location", if (n.kind == NodeKind.MODULE || n.kind == NodeKind.ENTRY) "${n.file}, ${n.end} lines" else "${n.file}, lines ${n.start}-${n.end}", mono = true)
        n.lang?.let { KeyValue("Language", it.label) }
        if (n.kind == NodeKind.ROUTE) g.routes.firstOrNull { it.id == id }?.let { r ->
            KeyValue("Endpoint", "${r.method} ${r.path}", mono = true)
            KeyValue("Handler", r.handler?.let { h -> shortLabel(g, h) } ?: "Inline in the registration (lines ${r.start}-${r.end})")
            val senders = g.httpCalls.filter { id in it.routes }
            if (senders.isNotEmpty()) KeyValue("Requests from", senders.distinctBy { it.owner }.take(LIST_LIMIT).joinToString { "${shortLabel(g, it.owner).substringAfterLast('/')} (${it.file.substringBefore('/')})" })
        }
        if (n.kind == NodeKind.REPO) {
            KeyValue("Entry points", g.entries.joinToString { it.substringBefore("::") })
            KeyValue("Totals", "${g.stats.files} files, ${g.stats.functions} functions, ${g.stats.tests} tests, ${g.stats.calls} calls")
        }
        impact?.let { r ->
            r.changes.firstOrNull { it.id == id }?.let { c -> KeyValue("Change", c.kind.name.lowercase().replaceFirstChar { it.uppercase() } + if (c.names.isNotEmpty()) " (${c.names.joinToString()})" else "") }
            val chain = generateSequence(id) { r.parent[it] }.take(20).toList()
            if (chain.size > 1) KeyValue("Why affected", chain.joinToString("  ->  ") { shortLabel(g, it).substringAfterLast('/') })
        }
        val out = g.outgoing[id].orEmpty().filter { it.type != EdgeType.IMPORT }
        val inc = g.incoming[id].orEmpty().filter { it.type in com.changescope.domain.IMPACT_EDGES }
        NodeList(if (n.kind == NodeKind.MODULE || n.kind == NodeKind.ENTRY) "Defines and uses (${out.size})" else "Calls and uses (${out.size})", out.map { it.dst }.distinct(), g, onSelect)
        NodeList("Called or used by (${inc.size})", inc.map { it.src }.distinct(), g, onSelect)
        val tests = g.testLinks.filterValues { id in it }.keys.sorted()
        if (n.kind != NodeKind.TEST) NodeList("Tests that reach it (${tests.size})", tests, g, onSelect)
        val unresolved = g.unresolved.filter { it.src == id }
        if (unresolved.isNotEmpty()) KeyValue("Unresolved", unresolved.joinToString { it.call + "()" })
        val m = n.file?.let { g.modules[it] }
        if (m != null && n.kind != NodeKind.REPO) {
            SectionLabel("Source")
            val from = n.start.coerceAtLeast(1)
            val to = minOf(n.end, from + SOURCE_LINES - 1, m.lines.size)
            Column(Modifier.fillMaxWidth().background(Palette.Sunken).horizontalScroll(rememberScrollState()).padding(8.dp)) {
                for (l in from..to) Text("${l.toString().padStart(4)}  ${m.lines[l - 1]}", style = MonoSmall, softWrap = false)
                if (to < n.end) Text("      ... ${n.end - to} more lines", style = MonoSmall, color = Palette.Faint)
            }
        }
    }
}

@Composable
private fun NodeList(title: String, ids: List<String>, g: CodeGraph, onSelect: (String) -> Unit) {
    if (ids.isEmpty()) return
    SectionLabel(title)
    Column {
        ids.take(LIST_LIMIT).forEach { t ->
            Text(
                shortLabel(g, t), Modifier.fillMaxWidth().clickable { onSelect(t) }.padding(vertical = 3.dp),
                style = MonoSmall, color = Palette.Accent, maxLines = 1, fontWeight = FontWeight.Normal
            )
        }
        if (ids.size > LIST_LIMIT) Text("and ${ids.size - LIST_LIMIT} more", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
    }
}
