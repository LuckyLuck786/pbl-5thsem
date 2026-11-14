package com.changescope.ui.graph

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.changescope.domain.AnalysisResult
import com.changescope.domain.EdgeType
import com.changescope.domain.TestCase
import com.changescope.ui.components.Divider
import com.changescope.ui.components.EmptyState
import com.changescope.ui.components.KeyValue
import com.changescope.ui.components.LinkButton
import com.changescope.ui.components.Panel
import com.changescope.ui.components.Radius
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Segmented
import com.changescope.ui.components.Tag
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class NodeKind(val label: String) { CHANGED("Changed"), AFFECTED("Affected"), TEST("Test") }

private const val NODE_W = 230f
private const val NODE_H = 56f
private const val COL_GAP = 110f
private const val ROW_GAP = 22f
private const val PAD = 24f
private const val MIN_SCALE = 0.35f
private const val MAX_SCALE = 2.5f
private const val ZOOM_STEP = 1.25f
private const val ALL_DEPTHS = 99
private val DEPTHS = listOf(1, 2, 3, ALL_DEPTHS)

fun nodeLabel(id: String): String = when {
    id.endsWith("::<module>") -> id.substringBefore("::").substringAfterLast('/') + " (module)"
    else -> id.substringAfter("::")
}

fun kindOf(r: AnalysisResult, id: String, isTest: Boolean = false) = when {
    isTest -> NodeKind.TEST
    id in r.changedIds -> NodeKind.CHANGED
    else -> NodeKind.AFFECTED
}

private fun colors(k: NodeKind) = when (k) {
    NodeKind.CHANGED -> Palette.Changed to Palette.ChangedSoft
    NodeKind.AFFECTED -> Palette.Affected to Palette.AffectedSoft
    NodeKind.TEST -> Palette.Test to Palette.TestSoft
}

@Composable
fun NodeKindTag(r: AnalysisResult, id: String, isTest: Boolean = false) {
    val k = kindOf(r, id, isTest)
    val (fg, bg) = colors(k)
    Tag(k.label, fg, bg)
}

private data class Node(val id: String, val kind: NodeKind, val rect: Rect, val title: String, val subtitle: String)

/**
 * Impact explorer (PRD section 8). Starts from changed nodes and a bounded neighbourhood; supports
 * pan and pinch zoom, depth and module filters, a legend, tap-to-inspect and an accessible table.
 */
@Composable
fun GraphView(r: AnalysisResult, tests: List<TestCase>) {
    if (r.changedIds.isEmpty()) {
        EmptyState("Nothing changed", "The two revisions have identical Python sources, so there is no impact to show.")
        return
    }
    var depth by remember { mutableIntStateOf(2) }
    var module by remember { mutableStateOf<String?>(null) }
    var showTests by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<String?>(null) }
    var zoomLevel by remember { mutableFloatStateOf(0.8f) }
    var offset by remember { mutableStateOf(Offset(PAD, PAD)) }

    val covers = remember(r, tests) { tests.associate { t -> t.id to t.covers.map(r::mapId) } }
    val files = remember(r) { r.dist.keys.map { it.substringBefore("::") }.distinct().sorted() }
    val fnNodes = r.dist.filter { (id, d) -> d <= depth && (module == null || id.substringBefore("::") == module) }
    val testNodes = if (!showTests) emptyList() else tests.filter { t -> covers.getValue(t.id).any { it in fnNodes } }.map { it.id }

    // Layered layout: column = graph distance from the change, tests in the last column.
    val nodes = remember(fnNodes, testNodes, r) {
        val out = mutableListOf<Node>()
        val layers = fnNodes.entries.groupBy({ it.value }, { it.key }).toSortedMap()
        var col = 0
        for ((_, ids) in layers) {
            ids.sorted().forEachIndexed { row, id -> out += node(r, id, col, row) }
            col++
        }
        testNodes.sorted().forEachIndexed { row, id -> out += node(r, id, col, row, isTest = true) }
        out
    }
    val byId = nodes.associateBy { it.id }
    val highlight = remember(selected, r, covers) { highlightSet(r, selected, covers) }
    val latestNodes by rememberUpdatedState(nodes)
    val measurer = rememberTextMeasurer()

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Impact explorer", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            LinkButton("Zoom in", { zoomLevel = (zoomLevel * ZOOM_STEP).coerceAtMost(MAX_SCALE) })
            LinkButton("Out", { zoomLevel = (zoomLevel / ZOOM_STEP).coerceAtLeast(MIN_SCALE) })
            LinkButton("Reset", { zoomLevel = 0.8f; offset = Offset(PAD, PAD) })
        }
        Legend()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Depth", Modifier.width(56.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Segmented(DEPTHS, depth, { if (it == ALL_DEPTHS) "All" else "$it" }, { depth = it })
            Spacer(Modifier.weight(1f))
            FilterChip(showTests, { showTests = !showTests }, label = { Text("Tests") }, shape = RoundedCornerShape(3.dp),
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Palette.TestSoft, selectedLabelColor = Palette.Test))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Module", Modifier.width(56.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            FilterChip(module == null, { module = null }, label = { Text("All") }, shape = RoundedCornerShape(3.dp))
            files.forEach { f ->
                FilterChip(module == f, { module = if (module == f) null else f }, label = { Text(f.substringAfterLast('/'), fontFamily = FontFamily.Monospace) },
                    shape = RoundedCornerShape(3.dp))
            }
        }

        Box(Modifier.fillMaxWidth().height(440.dp).clipToBounds().background(Palette.Paper).border(1.dp, Palette.Border, Radius)) {
            Canvas(
                Modifier.fillMaxWidth().height(440.dp)
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val next = (zoomLevel * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                            offset = (offset - centroid) * (next / zoomLevel) + centroid + pan
                            zoomLevel = next
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { p ->
                            val world = (p - offset) / zoomLevel
                            val hit = latestNodes.firstOrNull { it.rect.contains(world) }?.id
                            selected = if (hit == selected) null else hit
                        }
                    }
            ) {
                withTransform({ translate(offset.x, offset.y); scale(zoomLevel, zoomLevel, Offset.Zero) }) {
                    drawEdges(r, nodes, byId, covers, highlight)
                    nodes.forEach { drawNode(measurer, it, selected == it.id, highlight.isEmpty() || it.id in highlight) }
                }
            }
            Text(
                "Drag to pan, pinch to zoom, tap a node for details. ${nodes.size} nodes shown.",
                Modifier.align(Alignment.BottomStart).background(Palette.Surface.copy(alpha = 0.9f)).padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall, color = Palette.Muted
            )
        }
    }

    selected?.let { NodeDetails(r, it, tests, covers) { selected = null } }

    // Accessible table alternative to the canvas.
    Panel(padding = 0.dp) {
        Box(Modifier.padding(start = 14.dp, top = 12.dp)) { SectionLabel("Table view") }
        nodes.forEachIndexed { i, n ->
            if (i > 0) Divider()
            Row(
                Modifier.fillMaxWidth().clickable { selected = n.id }.background(if (selected == n.id) Palette.AccentSoft else Color.Transparent)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.width(78.dp)) { val (fg, bg) = colors(n.kind); Tag(n.kind.label, fg, bg) }
                Column(Modifier.weight(1f)) {
                    Text(n.title, style = MonoSmall)
                    Text(n.subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
                r.dist[n.id]?.let { Text("d=$it", style = MonoSmall, color = Palette.Muted) }
            }
        }
    }
}

private fun node(r: AnalysisResult, id: String, col: Int, row: Int, isTest: Boolean = false): Node {
    val x = col * (NODE_W + COL_GAP)
    val y = row * (NODE_H + ROW_GAP)
    val kind = kindOf(r, id, isTest)
    val file = id.substringBefore("::")
    val sub = when (kind) {
        NodeKind.CHANGED -> "CHANGED  ${file.substringAfterLast('/')}"
        NodeKind.AFFECTED -> "AFFECTED d=${r.dist[id]}  ${file.substringAfterLast('/')}"
        NodeKind.TEST -> "TEST  ${file.substringAfterLast('/')}"
    }
    return Node(id, kind, Rect(x, y, x + NODE_W, y + NODE_H), nodeLabel(id), sub)
}

/** Nodes on the evidence paths through the selected node: towards the change via parents, and out to linked tests. */
private fun highlightSet(r: AnalysisResult, selected: String?, covers: Map<String, List<String>>): Set<String> {
    if (selected == null) return emptySet()
    val out = mutableSetOf(selected)
    fun up(id: String) { var cur = id; while (cur in r.parent) { cur = r.parent.getValue(cur); out += cur } }
    if (selected in covers) {
        r.ranking.firstOrNull { it.test.id == selected }?.path?.let { out += it }
    } else {
        up(selected)
        covers.filter { (_, c) -> selected in c }.keys.forEach { out += it }
        r.parent.filter { it.value == selected }.keys.forEach { out += it }
    }
    return out
}

private fun DrawScope.drawEdges(r: AnalysisResult, nodes: List<Node>, byId: Map<String, Node>, covers: Map<String, List<String>>, hl: Set<String>) {
    fun alphaFor(a: String, b: String) = if (hl.isEmpty() || (a in hl && b in hl)) 1f else 0.15f
    for (e in r.edges) {
        if (!e.resolved) continue
        val s = byId[e.src] ?: continue
        val d = byId[e.dst] ?: continue
        val from = Offset(s.rect.left, s.rect.center.y)
        val to = Offset(d.rect.right, d.rect.center.y)
        val a = alphaFor(e.src, e.dst)
        val color = Palette.Ink.copy(alpha = 0.7f * a)
        val dash = if (e.type == EdgeType.REFERENCE) PathEffect.dashPathEffect(floatArrayOf(3f, 5f)) else null
        drawLine(color, from, to, strokeWidth = if (a == 1f && hl.isNotEmpty()) 3f else 1.8f, pathEffect = dash)
        arrow(to, from, color)
    }
    for (n in nodes) {
        if (n.kind != NodeKind.TEST) continue
        for (fn in covers[n.id].orEmpty()) {
            val d = byId[fn] ?: continue
            val a = alphaFor(n.id, fn)
            drawLine(
                Palette.Test.copy(alpha = 0.55f * a), Offset(n.rect.left, n.rect.center.y), Offset(d.rect.right, d.rect.center.y),
                strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
            )
        }
    }
}

private fun DrawScope.arrow(tip: Offset, from: Offset, color: Color) {
    val angle = atan2(from.y - tip.y, from.x - tip.x)
    val len = 11f
    val spread = 0.45f
    drawLine(color, tip, Offset(tip.x + len * cos(angle - spread), tip.y + len * sin(angle - spread)), strokeWidth = 2f)
    drawLine(color, tip, Offset(tip.x + len * cos(angle + spread), tip.y + len * sin(angle + spread)), strokeWidth = 2f)
}

private val TITLE = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.Ink)
private val SUB = TextStyle(fontSize = 10.sp, letterSpacing = 0.4.sp, color = Palette.Muted)

private fun DrawScope.drawNode(m: TextMeasurer, n: Node, isSelected: Boolean, active: Boolean) {
    val (fg, bg) = colors(n.kind)
    val a = if (active) 1f else 0.3f
    val corner = CornerRadius(4f, 4f)
    drawRoundRect(bg.copy(alpha = a), n.rect.topLeft, n.rect.size, corner)
    drawRoundRect(fg.copy(alpha = a), n.rect.topLeft, n.rect.size, corner, style = Stroke(if (n.kind == NodeKind.CHANGED) 2.5f else 1.4f))
    if (isSelected) {
        drawRoundRect(Palette.Accent, n.rect.topLeft - Offset(4f, 4f), Size(n.rect.width + 8f, n.rect.height + 8f), CornerRadius(6f, 6f), style = Stroke(3f))
    }
    // Shape marker: square = changed, diamond-ish dot = affected, circle = test. Shape and text both carry the kind.
    val mark = Offset(n.rect.left + 14f, n.rect.top + 18f)
    when (n.kind) {
        NodeKind.CHANGED -> drawRect(fg.copy(alpha = a), mark - Offset(5f, 5f), Size(10f, 10f))
        NodeKind.AFFECTED -> drawCircle(fg.copy(alpha = a), 5f, mark, style = Stroke(2f))
        NodeKind.TEST -> drawCircle(fg.copy(alpha = a), 5f, mark)
    }
    val w = (n.rect.width - 36f).toInt().coerceAtLeast(10)
    drawText(m, n.title, Offset(n.rect.left + 26f, n.rect.top + 7f), TITLE.copy(color = TITLE.color.copy(alpha = a)),
        overflow = TextOverflow.Ellipsis, maxLines = 1, size = Size(w.toFloat(), 22f))
    drawText(m, n.subtitle, Offset(n.rect.left + 12f, n.rect.top + 33f), SUB.copy(color = fg.copy(alpha = a)),
        overflow = TextOverflow.Ellipsis, maxLines = 1, size = Size((n.rect.width - 20f), 18f))
}

@Composable
private fun Legend() {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        NodeKind.entries.forEach { k ->
            val (fg, bg) = colors(k)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(bg).border(1.5.dp, fg))
                Spacer(Modifier.width(4.dp))
                Text(k.label, style = MaterialTheme.typography.labelSmall)
            }
        }
        Text("Solid: call", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
        Text("Dotted: uses module name", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
        Text("Dashed purple: coverage", style = MaterialTheme.typography.labelSmall, color = Palette.Test)
    }
}

@Composable
private fun NodeDetails(r: AnalysisResult, id: String, tests: List<TestCase>, covers: Map<String, List<String>>, onClose: () -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Node details", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            LinkButton("Close", onClose)
        }
        val test = tests.firstOrNull { it.id == id }
        if (test != null) {
            val row = r.ranking.firstOrNull { it.test.id == id }
            KeyValue("Test", test.id, mono = true)
            row?.let {
                KeyValue("Rank", "${it.rank} of ${r.ranking.size}")
                KeyValue("Score", "%.2f".format(it.score))
                KeyValue("Coverage", it.coverage.label)
                Text(it.evidence, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            }
            KeyValue("Covers", covers[id].orEmpty().joinToString { it.substringAfter("::") }.ifEmpty { "nothing recorded" })
            return@Panel
        }
        val fn = r.functions[id]
        val change = r.fnChanges.firstOrNull { it.id == id }
        val mod = r.moduleChanges.firstOrNull { it.nodeId == id }
        KeyValue("Qualified name", id, mono = true)
        when {
            fn != null -> KeyValue("Location", "${fn.file}, lines ${fn.start}-${fn.end}")
            mod != null -> KeyValue("Location", "${mod.file}, module level, lines ${mod.lines.joinToString()}")
        }
        KeyValue("Change", change?.kind?.name?.lowercase()?.replaceFirstChar { it.uppercase() }
            ?: if (mod != null) "Module-level change (${mod.names.joinToString().ifEmpty { "no names" }})" else "Not changed, ${r.dist[id]} call(s) from a change")
        val calls = r.edges.filter { it.src == id }
        val calledBy = r.edges.filter { it.dst == id && it.resolved }
        KeyValue("Depends on", calls.filter { it.resolved }.joinToString { nodeLabel(it.dst) }.ifEmpty { "none" })
        val unresolved = calls.filter { !it.resolved }
        if (unresolved.isNotEmpty()) KeyValue("Unresolved", unresolved.joinToString { it.dst + "()" })
        KeyValue("Used by", calledBy.joinToString { nodeLabel(it.src) }.ifEmpty { "none" })
        KeyValue("Linked tests", covers.filter { (_, c) -> id in c }.keys.joinToString { it.substringAfter("::") }.ifEmpty { "none recorded" })
        val chain = generateSequence(id) { r.parent[it] }.toList()
        if (chain.size > 1) KeyValue("Path to change", chain.joinToString("  ->  ") { nodeLabel(it) })
    }
}
