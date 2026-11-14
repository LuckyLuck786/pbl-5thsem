package com.changescope.ui.evaluation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.changescope.domain.Method
import com.changescope.evaluation.ChangeCase
import com.changescope.evaluation.Evaluation
import com.changescope.evaluation.MethodRow
import com.changescope.ui.AppViewModel
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.Divider
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.SectionLabel
import com.changescope.ui.components.Segmented
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.components.Tag
import com.changescope.ui.components.formatDuration
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette

/** Phase 2 evaluation: baseline comparison, ablation and discovery curves over controlled faults. */
@Composable
fun EvaluationScreen(vm: AppViewModel, projectId: Long) {
    val p = vm.project(projectId) ?: return
    LaunchedEffect(projectId) { vm.ensureEvaluation(projectId) }
    val report = vm.evaluation(projectId)

    Page("Evaluation", "${p.name}, consecutive commits", onBack = { vm.back() }) {
        Banner(
            "Labels are controlled faults injected into fixture commits, not real historical bugs. The dataset is tiny, so these numbers are illustrative only and make no accuracy claim.",
            BannerKind.WARN
        )
        if (report == null) { SkeletonPanel(4); SkeletonPanel(6); SkeletonPanel(3); return@Page }

        Panel(padding = 0.dp) {
            Column(Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp)) {
                SectionLabel("Method comparison")
                Text("${report.evaluated} changes with failing tests evaluated. ${report.passingOnly} passing-only changes reported separately and excluded from averages.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                Header("Method", 1.6f); Header("First fail", 1f); Header("APFD", 0.8f); Header("Recall@${formatDuration(report.budgetMs.toLong())}", 1f)
            }
            Divider()
            val best = report.rows.mapNotNull { it.apfd }.maxOrNull()
            report.rows.forEachIndexed { i, row ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1.6f)) {
                        Text(row.name, style = MaterialTheme.typography.bodyMedium, fontWeight = if (row.apfd == best) FontWeight.SemiBold else FontWeight.Normal)
                        Text(row.group, style = MaterialTheme.typography.labelSmall, color = Palette.Faint)
                    }
                    Cell(row.firstFailure?.let { "%.1f".format(it) }, 1f)
                    Cell(row.apfd?.let { "%.2f".format(it) }, 0.8f)
                    Cell(row.recall?.let { "%.0f%%".format(it * 100) }, 1f)
                }
            }
        }

        Panel {
            SectionLabel("APFD by method (higher is better)")
            BarChart(report.rows)
        }

        var caseIdx by remember(projectId) { mutableIntStateOf(0) }
        val case = report.cases.getOrNull(caseIdx)
        if (case != null) Panel {
            SectionLabel("Fault discovery vs cumulative runtime")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Segmented(report.cases.indices.toList(), caseIdx, { report.cases[it].target }, { caseIdx = it })
            }
            Text("${case.base}..${case.target}: ${case.message}. ${case.failing} failing test${if (case.failing == 1) "" else "s"}.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            LineChart(case)
        }

        Panel {
            SectionLabel("Ablation")
            val cov = report.rows.firstOrNull { it.name == Method.COVERAGE.label }?.apfd
            listOf(Method.COVERAGE, Method.COMBINED, Method.COVERAGE_HISTORY, Method.ALL).forEach { m ->
                val row = report.rows.first { it.name == m.label }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ablationName(m), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(row.apfd?.let { "%.2f".format(it) } ?: "n/a", style = MonoSmall)
                    Spacer(Modifier.width(10.dp))
                    val delta = if (row.apfd != null && cov != null) row.apfd - cov else null
                    Box(Modifier.width(64.dp)) {
                        if (m == Method.COVERAGE) Tag("reference")
                        else if (delta != null) Tag("%+.2f".format(delta), if (delta >= 0) Palette.Ok else Palette.Bad, if (delta >= 0) Palette.OkSoft else Palette.BadSoft)
                    }
                }
            }
        }

        Panel {
            SectionLabel("How metrics are computed")
            listOf(
                "First fail: 1-based position of the first failing test in the order. Lower is better.",
                "APFD: average percentage of faults detected, 1 - (sum of failing positions) / (n x m) + 1 / (2n).",
                "Recall within budget: share of failing tests reached before the cumulative runtime passes the budget.",
                "Random: mean over ${Evaluation.RANDOM_RUNS} shuffles with fixed seeds, so results are reproducible.",
                "History features only use failures from revisions before the change being evaluated.",
                "Changes with no failing tests have undefined metrics and are counted separately, not averaged as zero."
            ).forEach { Text("- $it", style = MaterialTheme.typography.bodySmall, color = Palette.Muted) }
        }
    }
}

private fun ablationName(m: Method) = when (m) {
    Method.COVERAGE -> "Coverage"
    Method.COMBINED -> "Coverage + graph"
    Method.COVERAGE_HISTORY -> "Coverage + history"
    Method.ALL -> "All feature groups"
    Method.GRAPH -> "Graph"
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Header(text: String, w: Float) =
    Text(text, Modifier.weight(w), style = MaterialTheme.typography.labelSmall, color = Palette.Muted, fontWeight = FontWeight.SemiBold)

@Composable
private fun androidx.compose.foundation.layout.RowScope.Cell(text: String?, w: Float) =
    Text(text ?: "n/a", Modifier.weight(w), style = MonoSmall)

private val LABEL = TextStyle(fontSize = 11.sp, color = Palette.Ink)
private val AXIS = TextStyle(fontSize = 10.sp, color = Palette.Muted)

@Composable
private fun BarChart(rows: List<MethodRow>) {
    val m = rememberTextMeasurer()
    val data = rows.filter { it.apfd != null }
    val rowH = 26.dp
    Canvas(Modifier.fillMaxWidth().height(rowH * data.size + 18.dp)) {
        val labelW = size.width * 0.42f
        val barMax = size.width - labelW - 44f
        val h = rowH.toPx()
        data.forEachIndexed { i, r ->
            val y = i * h
            drawText(m, r.name, Offset(0f, y + h / 2 - 8f), LABEL, overflow = TextOverflow.Ellipsis, maxLines = 1, size = Size(labelW - 8f, h))
            val w = (r.apfd!!.toFloat().coerceIn(0f, 1f)) * barMax
            val color = if (r.group == "Baseline") Palette.Faint else Palette.Accent
            drawRect(Palette.Sunken, Offset(labelW, y + h * 0.25f), Size(barMax, h * 0.5f))
            drawRect(color, Offset(labelW, y + h * 0.25f), Size(w, h * 0.5f))
            drawText(m, "%.2f".format(r.apfd), Offset(labelW + barMax + 6f, y + h / 2 - 8f), AXIS)
        }
        val axisY = data.size * h + 2f
        listOf(0f, 0.5f, 1f).forEach { t -> drawText(m, "%.1f".format(t), Offset(labelW + t * barMax - 6f, axisY), AXIS) }
    }
}

@Composable
private fun LineChart(case: ChangeCase) {
    val m = rememberTextMeasurer()
    val maxX = case.curves.flatMap { c -> c.points.map { it.first } }.maxOrNull()?.coerceAtLeast(1) ?: 1
    Canvas(Modifier.fillMaxWidth().height(220.dp)) {
        val left = 40f; val bottom = size.height - 26f; val top = 8f; val right = size.width - 8f
        fun px(x: Int) = left + (x.toFloat() / maxX) * (right - left)
        fun py(y: Double) = bottom - y.toFloat() * (bottom - top)
        listOf(0.0, 0.5, 1.0).forEach { y ->
            drawLine(Palette.Border, Offset(left, py(y)), Offset(right, py(y)), 1f)
            drawText(m, "${(y * 100).toInt()}%", Offset(0f, py(y) - 7f), AXIS)
        }
        drawText(m, "0 ms", Offset(left, bottom + 6f), AXIS)
        drawText(m, "${maxX} ms", Offset(right - 54f, bottom + 6f), AXIS)
        case.curves.forEachIndexed { i, c ->
            val path = Path()
            c.points.forEachIndexed { j, (x, y) ->
                // Step chart: discovery only changes when a test finishes.
                if (j == 0) path.moveTo(px(x), py(y)) else { path.lineTo(px(x), py(c.points[j - 1].second)); path.lineTo(px(x), py(y)) }
            }
            drawPath(path, Palette.Series[i % Palette.Series.size], style = Stroke(if (c.name == Method.COMBINED.label) 3.5f else 2f))
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        case.curves.forEachIndexed { i, c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 14.dp, height = 3.dp).background(Palette.Series[i % Palette.Series.size]))
                Spacer(Modifier.width(4.dp))
                Text(c.name, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
