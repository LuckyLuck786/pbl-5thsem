package com.changescope.ui.graph

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.toArgb
import com.changescope.analysis.WebLayout
import com.changescope.domain.CodeGraph
import com.changescope.domain.NodeKind
import com.changescope.ui.theme.Palette

/** Renders the whole spider web (and an overlay, if any) to a square bitmap for sharing, independent of the screen's zoom. */
object WebImage {
    private const val SIZE = 2400
    private const val MARGIN = 60f
    private const val LABEL_PX = 26f

    fun render(g: CodeGraph, layout: WebLayout, overlay: WebOverlay?): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Palette.Paper.toArgb())
        val scale = (SIZE / 2f - MARGIN) / layout.extent
        c.translate(SIZE / 2f, SIZE / 2f)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        stroke.color = Palette.Web.toArgb(); stroke.strokeWidth = 2f
        layout.ringRadii.forEach { c.drawCircle(0f, 0f, it * scale, stroke) }
        fun visible(id: String) = overlay?.visible == null || id in overlay.visible || g.nodes[id]?.kind == NodeKind.REPO
        val tree = Path()
        for ((p, ch) in layout.treeEdges) {
            if (!visible(p) || !visible(ch)) continue
            val a = layout.nodes[p] ?: continue; val b = layout.nodes[ch] ?: continue
            tree.moveTo(a.x * scale, a.y * scale); tree.lineTo(b.x * scale, b.y * scale)
        }
        stroke.color = Palette.BorderStrong.copy(alpha = 0.6f).toArgb(); stroke.strokeWidth = 1.4f
        c.drawPath(tree, stroke)
        overlay?.let { o ->
            val path = Path()
            for ((s, d) in o.edges) {
                val a = layout.nodes[s] ?: continue; val b = layout.nodes[d] ?: continue
                path.moveTo(a.x * scale, a.y * scale); path.quadTo((a.x + b.x) * 0.3f * scale, (a.y + b.y) * 0.3f * scale, b.x * scale, b.y * scale)
            }
            stroke.color = o.edgeColor.copy(alpha = 0.8f).toArgb(); stroke.strokeWidth = 4f
            c.drawPath(path, stroke)
        }
        val ordered = layout.nodes.values.filter { visible(it.id) }.sortedBy { overlay?.styles?.containsKey(it.id) == true }
        for (n in ordered) {
            val st = overlay?.styles?.get(n.id) ?: nodeStyle(g, n.id, null).let { if (overlay != null && g.nodes[n.id]?.kind != NodeKind.REPO) it.copy(alpha = 0.2f) else it }
            fill.color = st.fill.copy(alpha = st.alpha).toArgb()
            val r = maxOf(n.radius * scale, if (st.emphasis) 9f else 5f)
            c.drawCircle(n.x * scale, n.y * scale, r, fill)
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = LABEL_PX; color = Palette.Ink.toArgb(); typeface = android.graphics.Typeface.MONOSPACE }
        for (n in layout.nodes.values) {
            val kind = g.nodes[n.id]?.kind
            val label = kind == NodeKind.REPO || kind == NodeKind.ENTRY || (overlay != null && overlay.styles.size <= 40 && n.id in overlay.styles)
            if (!label || !visible(n.id)) continue
            val t = g.nodes[n.id]?.let { if (it.kind == NodeKind.FUNCTION) it.label.substringAfterLast('.') + "()" else it.label } ?: continue
            c.drawText(t, n.x * scale + n.radius * scale + 8f, n.y * scale + LABEL_PX / 3, text)
        }
        text.textSize = 34f
        c.drawText("${g.repoName} @ ${g.sha.take(7)}" + (overlay?.let { "  ·  ${it.title}" } ?: ""), -SIZE / 2f + MARGIN, SIZE / 2f - MARGIN / 2, text)
        return bmp
    }
}
