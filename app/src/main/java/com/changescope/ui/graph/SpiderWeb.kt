package com.changescope.ui.graph

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.changescope.analysis.WebLayout
import com.changescope.domain.AnalysisResult
import com.changescope.domain.CodeGraph
import com.changescope.domain.NodeKind
import com.changescope.ui.LoadedGraph
import com.changescope.ui.theme.Palette
import kotlin.math.max
import kotlin.math.min

private const val MIN_ZOOM = 0.08f
private const val MAX_ZOOM = 6f
private const val HIT_SLOP = 14f
private const val GRID = 48f
private const val MAX_LABELS = 140
private const val FOCUS_SCREEN_SCALE = 2.6f
private const val MIN_NODE_DP = 3.2f

/** A request to centre the view on a node; [nonce] makes repeated requests for the same node distinct. */
data class FocusRequest(val id: String, val nonce: Long = System.nanoTime())

/** How a node is painted: fill colour, whether it is emphasised, and the alpha applied to it. */
data class NodeStyle(val fill: Color, val emphasis: Boolean, val alpha: Float)

/**
 * A view laid over the web (hotspots, coupling, cycles, vulnerable code, time-lapse): its own node styles, extra
 * edges, an optional set of visible nodes, and a legend. Nodes without a style fade into the background.
 */
data class WebOverlay(
    val title: String,
    val styles: Map<String, NodeStyle>,
    val edges: List<Pair<String, String>> = emptyList(),
    val edgeColor: Color = Palette.Affected,
    val visible: Set<String>? = null,
    val legend: List<Pair<Color, String>> = emptyList()
)

fun nodeStyle(g: CodeGraph, id: String, impact: AnalysisResult?): NodeStyle {
    val kind = g.nodes[id]?.kind
    if (impact == null) return when (kind) {
        NodeKind.REPO -> NodeStyle(Palette.Ink, true, 1f)
        NodeKind.ENTRY -> NodeStyle(Palette.Accent, true, 1f)
        NodeKind.MODULE -> NodeStyle(Palette.ModuleNode, false, 1f)
        NodeKind.TEST -> NodeStyle(Palette.Test, false, 0.9f)
        NodeKind.ROUTE -> NodeStyle(Palette.Route, false, 1f)
        else -> NodeStyle(Palette.Unaffected, false, 1f)
    }
    if (kind == NodeKind.REPO) return NodeStyle(Palette.Ink, true, 1f)
    if (id in impact.changedIds) return NodeStyle(Palette.Changed, true, 1f)
    val d = impact.dist[id]
    if (d != null && d > 0) return NodeStyle(Palette.Affected, true, 1f)
    // Unaffected code stays green but recedes, so orange and red read at a glance.
    return when (kind) {
        NodeKind.ENTRY -> NodeStyle(Palette.Accent, false, 0.85f)
        NodeKind.MODULE -> NodeStyle(Palette.ModuleNode, false, 0.28f)
        NodeKind.TEST -> NodeStyle(Palette.Test, false, 0.28f)
        else -> NodeStyle(Palette.Unaffected, false, 0.38f)
    }
}

/**
 * The spider-web graph: rings by distance from the centre node, each subtree in its own wedge, every function a
 * circle. Pan with one finger, pinch to zoom, double-tap to zoom in, tap a node to select it.
 */
@Composable
fun SpiderWeb(
    loaded: LoadedGraph,
    includeTests: Boolean,
    showLinks: Boolean,
    impact: AnalysisResult?,
    selected: String?,
    focus: FocusRequest?,
    resetKey: Int,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
    overlay: WebOverlay? = null
) {
    val g = loaded.graph
    val layout = remember(loaded, includeTests) { loaded.layout(includeTests) }
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember(layout) { mutableFloatStateOf(0f) }
    var offset by remember(layout) { mutableStateOf(Offset.Zero) }
    // Until the user pans, zooms or focuses, the web keeps fitting the view (the first size can be a transient one).
    var userMoved by remember(layout) { mutableStateOf(false) }
    val paths = remember(layout) { buildPaths(layout) }
    val httpPath = remember(layout) { curves(layout, layout.httpEdges) }
    val grid = remember(layout) { buildGrid(layout) }
    val styles = remember(layout, impact, overlay) {
        layout.nodes.keys.associateWith { id ->
            if (overlay == null) nodeStyle(g, id, impact)
            else overlay.styles[id] ?: nodeStyle(g, id, null).let { if (g.nodes[id]?.kind == NodeKind.REPO) it else it.copy(emphasis = false, alpha = 0.16f) }
        }
    }
    val overlayPath = remember(layout, overlay) { overlay?.let { curves(layout, it.edges) } }
    // Time-lapse shows only part of the graph: draw just the spokes between visible nodes.
    val visibleTree = remember(layout, overlay) {
        overlay?.visible?.let { v -> Path().apply { for ((p, c) in layout.treeEdges) if (p in v && c in v || p == com.changescope.analysis.Graphify.REPO_ID && c in v) { val a = layout.nodes[p] ?: continue; val b = layout.nodes[c] ?: continue; moveTo(a.x, a.y); lineTo(b.x, b.y) } } }
    }
    // Emphasised nodes are drawn last so changed (orange) and affected (red) nodes are never hidden.
    val drawOrder = remember(layout, styles) { layout.nodes.entries.sortedBy { (id, _) -> if (styles.getValue(id).emphasis) (if (impact != null && id in impact.changedIds) 2 else 1) else 0 }.map { it.key to it.value } }
    val impactPath = remember(layout, impact) { impact?.let { impactEdges(layout, it) } }
    val fontResolver = LocalFontFamilyResolver.current
    val measurer = remember(fontResolver) { TextMeasurer(fontResolver, Density(1f), LayoutDirection.Ltr, 400) }
    val labelCache = remember(layout) { HashMap<String, TextLayoutResult>() }
    val latestLayout by rememberUpdatedState(layout)
    val latestGrid by rememberUpdatedState(grid)

    fun fit() {
        if (size.width == 0) return
        val s = min(size.width, size.height) / 2f / (layout.extent * density) * 0.95f
        zoom = s.coerceIn(MIN_ZOOM, MAX_ZOOM)
        offset = Offset(size.width / 2f, size.height / 2f)
    }
    LaunchedEffect(layout, size) { if (zoom == 0f || !userMoved) fit() }
    LaunchedEffect(resetKey) { if (resetKey > 0) { userMoved = false; fit() } }
    LaunchedEffect(focus) {
        val p = focus?.let { layout.nodes[it.id] } ?: return@LaunchedEffect
        if (size.width == 0) return@LaunchedEffect
        userMoved = true
        zoom = max(zoom, FOCUS_SCREEN_SCALE / density)
        val scale = zoom * density
        offset = Offset(size.width / 2f - p.x * scale, size.height / 2f - p.y * scale)
    }

    Box(modifier.clipToBounds().background(Palette.Paper).onSizeChanged { size = it }) {
        Canvas(
            Modifier.matchParentSize()
                .pointerInput(layout) {
                    detectTransformGestures { centroid, pan, z, _ ->
                        userMoved = true
                        val next = (zoom * z).coerceIn(MIN_ZOOM, MAX_ZOOM)
                        offset = (offset - centroid) * (next / zoom) + centroid + pan
                        zoom = next
                    }
                }
                .pointerInput(layout) {
                    detectTapGestures(
                        onDoubleTap = { p ->
                            userMoved = true
                            val next = (zoom * 1.8f).coerceAtMost(MAX_ZOOM)
                            offset = (offset - p) * (next / zoom) + p
                            zoom = next
                        },
                        onTap = { p ->
                            val scale = zoom * density
                            val w = (p - offset) / scale
                            onSelect(hit(latestLayout, latestGrid, w.x, w.y, HIT_SLOP / zoom.coerceAtLeast(0.3f)))
                        }
                    )
                }
        ) {
            if (zoom == 0f) return@Canvas
            val scale = zoom * density
            val neighbours = selected?.let { s -> (g.outgoing[s].orEmpty().map { it.dst } + g.incoming[s].orEmpty().map { it.src }).toSet() + s }
            withTransform({ translate(offset.x, offset.y); scale(scale, scale, Offset.Zero) }) {
                val px = 1f / scale
                // Web rings.
                layout.ringRadii.forEach { r -> drawCircle(Palette.Web, r, Offset.Zero, style = Stroke(1.4f * px)) }
                // Spokes (the layout tree) and cross links (every other call or reference).
                val dim = if (selected != null || impact != null || overlay != null) 0.35f else 1f
                if (visibleTree != null) drawPath(visibleTree, Palette.BorderStrong.copy(alpha = 0.7f), style = Stroke(1f * px))
                else drawPath(paths.first, Palette.BorderStrong.copy(alpha = 0.55f * dim), style = Stroke(1f * px))
                if (showLinks && visibleTree == null) drawPath(paths.second, Palette.Muted.copy(alpha = 0.07f * dim), style = Stroke(0.8f * px))
                if (showLinks && visibleTree == null) drawPath(httpPath, Palette.Route.copy(alpha = 0.16f * dim), style = Stroke(1f * px))
                impactPath?.let { drawPath(it, Palette.Affected.copy(alpha = 0.75f), style = Stroke(2.2f * density * px)) }
                if (overlay != null) overlayPath?.let { drawPath(it, overlay.edgeColor.copy(alpha = 0.8f), style = Stroke(1.8f * density * px)) }
                if (selected != null) drawSelection(g, layout, selected, px)
                // Nodes: never smaller than MIN_NODE_DP on screen, so the whole web stays visible when zoomed out.
                val minR = MIN_NODE_DP * density * px
                for ((id, n) in drawOrder) {
                    if (overlay?.visible != null && id !in overlay.visible && g.nodes[id]?.kind != NodeKind.REPO) continue
                    val st = styles.getValue(id)
                    val a = if (neighbours != null && id !in neighbours) 0.18f else st.alpha
                    val hot = (impact != null || overlay != null) && st.emphasis && g.nodes[id]?.kind != NodeKind.REPO
                    val r = if (hot) max(n.radius * 1.6f, minR * 2.2f) else max(n.radius, minR)
                    if (hot) drawCircle(st.fill.copy(alpha = 0.22f * a), r * 2.1f, Offset(n.x, n.y))
                    drawCircle(st.fill.copy(alpha = a), r, Offset(n.x, n.y))
                    if (st.emphasis || id == selected) drawCircle(Color.White.copy(alpha = a), r, Offset(n.x, n.y), style = Stroke(max(0.6f * px, r * 0.18f)))
                }
                selected?.let { s -> layout.nodes[s]?.let { n -> drawCircle(Palette.Ink, n.radius + 5f, Offset(n.x, n.y), style = Stroke(2.5f * px)) } }
                drawLabels(g, layout, measurer, labelCache, scale, density, size, offset, selected, neighbours, impact, overlay?.visible, overlay?.styles?.keys)
            }
        }
        Text(
            "${layout.nodes.size} nodes  ·  pinch to zoom  ·  tap a node",
            Modifier.align(Alignment.BottomEnd).background(Palette.Surface.copy(alpha = 0.85f)),
            style = MaterialTheme.typography.labelSmall, color = Palette.Muted
        )
    }
}

private fun buildPaths(layout: WebLayout): Pair<Path, Path> {
    val tree = Path()
    for ((p, c) in layout.treeEdges) {
        val a = layout.nodes[p] ?: continue; val b = layout.nodes[c] ?: continue
        tree.moveTo(a.x, a.y); tree.lineTo(b.x, b.y)
    }
    val cross = Path()
    for ((s, d) in layout.crossEdges) {
        val a = layout.nodes[s] ?: continue; val b = layout.nodes[d] ?: continue
        // Curve towards the centre: the web look, and keeps long links off the rings.
        cross.moveTo(a.x, a.y); cross.quadraticTo((a.x + b.x) * 0.3f, (a.y + b.y) * 0.3f, b.x, b.y)
    }
    return tree to cross
}

private fun curves(layout: WebLayout, edges: List<Pair<String, String>>): Path {
    val p = Path()
    for ((s, d) in edges) {
        val a = layout.nodes[s] ?: continue; val b = layout.nodes[d] ?: continue
        p.moveTo(a.x, a.y); p.quadraticTo((a.x + b.x) * 0.3f, (a.y + b.y) * 0.3f, b.x, b.y)
    }
    return p
}

private fun impactEdges(layout: WebLayout, r: AnalysisResult): Path {
    val p = Path()
    for ((child, par) in r.parent) {
        val a = layout.nodes[child] ?: continue; val b = layout.nodes[par] ?: continue
        p.moveTo(a.x, a.y); p.quadraticTo((a.x + b.x) * 0.3f, (a.y + b.y) * 0.3f, b.x, b.y)
    }
    return p
}

private fun DrawScope.drawSelection(g: CodeGraph, layout: WebLayout, s: String, px: Float) {
    val n = layout.nodes[s] ?: return
    val out = Path(); val inc = Path()
    g.outgoing[s].orEmpty().forEach { e -> layout.nodes[e.dst]?.let { m -> out.moveTo(n.x, n.y); out.quadraticTo((n.x + m.x) * 0.3f, (n.y + m.y) * 0.3f, m.x, m.y) } }
    g.incoming[s].orEmpty().forEach { e -> layout.nodes[e.src]?.let { m -> inc.moveTo(m.x, m.y); inc.quadraticTo((n.x + m.x) * 0.3f, (n.y + m.y) * 0.3f, n.x, n.y) } }
    drawPath(out, Palette.Accent.copy(alpha = 0.85f), style = Stroke(1.6f * px.coerceAtLeast(0.4f)))
    drawPath(inc, Palette.Changed.copy(alpha = 0.85f), style = Stroke(1.6f * px.coerceAtLeast(0.4f)))
}

private val LABEL = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Palette.Ink)
private val LABEL_BIG = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.Ink)

private fun DrawScope.drawLabels(
    g: CodeGraph, layout: WebLayout, m: TextMeasurer, cache: HashMap<String, TextLayoutResult>, scale: Float, density: Float, size: IntSize,
    offset: Offset, selected: String?, neighbours: Set<String>?, impact: AnalysisResult?, visible: Set<String>? = null, highlighted: Set<String>? = null
) {
    // World-space viewport.
    val x0 = -offset.x / scale; val y0 = -offset.y / scale
    val x1 = x0 + size.width / scale; val y1 = y0 + size.height / scale
    var count = 0
    val ordered = layout.nodes.values.sortedByDescending { it.radius }
    for (n in ordered) {
        if (count >= MAX_LABELS) break
        if (n.x < x0 || n.x > x1 || n.y < y0 || n.y > y1) continue
        val node = g.nodes[n.id] ?: continue
        if (visible != null && n.id !in visible && node.kind != NodeKind.REPO) continue
        val screenR = n.radius * scale
        val important = node.kind == NodeKind.REPO || node.kind == NodeKind.ENTRY || n.id == selected ||
            (neighbours != null && n.id in neighbours && screenR > 4f) || (impact != null && n.id in impact.changedIds && screenR > 3f) ||
            (highlighted != null && visible == null && n.id in highlighted && highlighted.size <= 40)
        val showByZoom = when (node.kind) { NodeKind.MODULE -> screenR > 9f; else -> screenR > 11f }
        if (!important && !showByZoom) continue
        val text = when (node.kind) {
            NodeKind.REPO, NodeKind.ROUTE -> node.label
            else -> node.label.substringAfterLast('.').let { if (node.kind == NodeKind.FUNCTION) "$it()" else node.label }
        }
        val layoutText = cache.getOrPut(n.id) {
            m.measure(text, if (node.kind == NodeKind.REPO || node.kind == NodeKind.ENTRY) LABEL_BIG else LABEL, TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
                constraints = Constraints(maxWidth = 260), density = Density(1f))
        }
        // Labels keep a constant on-screen size: draw them in world space scaled by 1/scale.
        val k = density / scale
        val below = node.kind == NodeKind.REPO
        val tx = if (below) n.x - layoutText.size.width * k / 2 else n.x + n.radius + 2f
        val ty = if (below) n.y + n.radius + 2f else n.y - layoutText.size.height * k / 2
        withTransform({ translate(tx, ty); scale(k, k, Offset.Zero) }) {
            drawRect(Palette.Paper.copy(alpha = 0.75f), size = androidx.compose.ui.geometry.Size(layoutText.size.width.toFloat(), layoutText.size.height.toFloat()))
            drawText(layoutText)
        }
        count++
    }
}

private class Grid(val cells: Map<Long, List<String>>)

private fun key(cx: Int, cy: Int) = (cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL)

private fun buildGrid(layout: WebLayout): Grid {
    val cells = HashMap<Long, MutableList<String>>()
    for (n in layout.nodes.values) cells.getOrPut(key((n.x / GRID).toInt(), (n.y / GRID).toInt())) { mutableListOf() } += n.id
    return Grid(cells)
}

private fun hit(layout: WebLayout, grid: Grid, x: Float, y: Float, slop: Float): String? {
    val cx = (x / GRID).toInt(); val cy = (y / GRID).toInt()
    var best: String? = null; var bestD = Float.MAX_VALUE
    for (dx in -1..1) for (dy in -1..1) for (id in grid.cells[key(cx + dx, cy + dy)].orEmpty()) {
        val n = layout.nodes.getValue(id)
        val d = (n.x - x) * (n.x - x) + (n.y - y) * (n.y - y)
        val r = n.radius + slop
        if (d <= r * r && d < bestD) { bestD = d; best = id }
    }
    return best
}

/** Colour key: shapes are identical, so every colour is also named in text. */
@Composable
fun WebLegend(impact: Boolean, modifier: Modifier = Modifier) {
    val items = if (impact) listOf(Palette.Changed to "Changed (cause)", Palette.Affected to "Affected", Palette.Unaffected to "Not affected", Palette.Accent to "Entry point")
    else listOf(Palette.Ink to "Repository", Palette.Accent to "Entry point", Palette.ModuleNode to "File", Palette.Unaffected to "Function", Palette.Route to "HTTP route")
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEach { (c, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(c, CircleShape))
                Spacer(Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.Ink)
            }
        }
    }
}

/** Legend for an overlay, plus its title. */
@Composable
fun OverlayLegend(o: WebOverlay, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(o.title, style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
        o.legend.forEach { (c, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(c, CircleShape))
                Spacer(Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, color = Palette.Ink)
            }
        }
    }
}
