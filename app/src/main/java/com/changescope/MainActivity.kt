package com.changescope

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App() } }
    }
}

private val RED = Color(0xFFD32F2F); private val AMBER = Color(0xFFF9A825); private val PURPLE = Color(0xFF7B1FA2)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    var tab by remember { mutableIntStateOf(0) }
    var runs by remember { mutableStateOf(listOf<Analysis>()) }
    var current by remember { mutableStateOf<Analysis?>(null) }
    var stage by remember { mutableStateOf("idle") }
    var base by remember { mutableStateOf(Repo.commits[0]) }
    var target by remember { mutableStateOf(Repo.commits[1]) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var outcomes by remember { mutableStateOf<List<Outcome>?>(null) }
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val tabs = listOf("Home", "Changes", "Graph", "Tests", "History", "Eval")

    fun run() {
        if (base == target) { error = "Base and target must differ."; stage = "failed"; return }
        error = null; outcomes = null
        job = scope.launch {
            try {
                for (s in listOf("queued", "parsing diff", "building graph", "mapping coverage", "ranking tests")) { stage = s; delay(600) }
                val a = Engine.analyze(runs.size + 1, base, target)
                runs = runs + a; current = a; stage = "completed"
            } catch (e: CancellationException) { stage = "cancelled"; throw e }
            catch (e: Exception) { stage = "failed"; error = e.message }
        }
    }

    Scaffold(bottomBar = {
        NavigationBar { tabs.forEachIndexed { i, t ->
            NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = {}, label = { Text(t, style = MaterialTheme.typography.labelSmall) }) } }
    }) { pad ->
        Column(Modifier.padding(pad).padding(12.dp).verticalScroll(rememberScrollState())) {
            val a = current
            when (tab) {
                0 -> {
                    Text("ChangeScope", style = MaterialTheme.typography.headlineSmall)
                    Text("Project: ${Repo.name} (approved local fixture repo)")
                    Text("Baseline coverage: ${Repo.coverageBase}. Predictions are advisory: affected does not mean broken.")
                    Spacer(Modifier.height(8.dp))
                    Text("Base commit"); Row { Repo.commits.forEach { FilterChip(base == it, { base = it }, { Text(it) }); Spacer(Modifier.width(6.dp)) } }
                    Text("Target commit"); Row { Repo.commits.forEach { FilterChip(target == it, { target = it }, { Text(it) }); Spacer(Modifier.width(6.dp)) } }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Button(onClick = { run() }, enabled = job?.isActive != true) { Text(if (stage == "failed" || stage == "cancelled") "Retry" else "Start analysis") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { job?.cancel() }, enabled = job?.isActive == true) { Text("Cancel") }
                    }
                    Text("Status: $stage")
                    error?.let { Text(it, color = RED) }
                    if (job?.isActive == true) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("Recent analyses: ${runs.size}")
                    a?.let { Button(onClick = {
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, Engine.report(it)), "Export report"))
                    }) { Text("Export report (Markdown)") } }
                }
                1 -> if (a == null) Empty() else {
                    Text("Change summary (${a.base} -> ${a.target})", style = MaterialTheme.typography.titleMedium)
                    a.changes.forEach { Text("${it.kind}: ${it.id}") }
                    a.moduleLevel.forEach { Text(it) }
                    Spacer(Modifier.height(8.dp)); Text("Unresolved calls", style = MaterialTheme.typography.titleSmall)
                    if (a.unresolved.isEmpty()) Text("none") else a.unresolved.forEach { Text(it) }
                }
                2 -> if (a == null) Empty() else GraphView(a)
                3 -> if (a == null) Empty() else {
                    Text("Test ranking - method: ${a.method}", style = MaterialTheme.typography.titleMedium)
                    Text("Score type: heuristic (not a failure probability)")
                    a.ranking.forEachIndexed { i, r ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.padding(8.dp)) {
                                Text("${i + 1}. ${r.test}  [${"%.2f".format(r.score)}]")
                                Text(r.evidence, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Execution is separate from analysis and needs explicit action. Simulated worker, 1.2s wall-clock limit.", style = MaterialTheme.typography.bodySmall)
                    Button(enabled = !running, onClick = {
                        scope.launch { running = true; outcomes = null; delay(900); outcomes = Sim.runTests(a.ranking.map { it.test }); running = false }
                    }) { Text("Run tests in isolated worker (simulated)") }
                    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                    outcomes?.let { o ->
                        Text("Observed outcomes vs recommended order", style = MaterialTheme.typography.titleSmall)
                        o.forEachIndexed { i, x -> Text("${i + 1}. ${x.test}: ${x.outcome} (${x.ms} ms)") }
                        val ff = o.indexOfFirst { it.outcome == "FAILED" } + 1
                        Text(if (ff > 0) "First failure found at position $ff." else "No failures observed.")
                        Text("Infra errors/timeouts recorded separately, not counted as failures.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                4 -> {
                    Text("Analysis history", style = MaterialTheme.typography.titleMedium)
                    if (runs.isEmpty()) Text("No runs yet.")
                    runs.reversed().forEach { r ->
                        TextButton(onClick = { current = r; tab = 1 }) { Text("#${r.id}  ${r.base} -> ${r.target}  (${r.method})") }
                    }
                }
                5 -> if (a == null) Empty() else {
                    Text("Evaluation (Phase 2, simulated)", style = MaterialTheme.typography.titleMedium)
                    Text("Labels are controlled faults on the fixture, not real bugs. Tiny dataset: illustrative only, no accuracy claim.", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    Sim.evaluate(a).forEach { Text("${it.method}: first failure @ ${"%.1f".format(it.firstFail)}, recall@3 = ${"%.2f".format(it.recall3)}") }
                }
            }
        }
    }
}

@Composable fun Empty() { Text("No analysis yet. Run one from Home.") }

@Composable
fun GraphView(a: Analysis) {
    var depth by remember { mutableIntStateOf(3) }
    var selected by remember { mutableStateOf<String?>(null) }
    val changed = a.changes.map { it.id }.toSet()
    val affected = a.dist.filter { it.key !in changed && it.value <= depth }.keys.toList()
    val visible = changed + affected
    val tests = Repo.coverage.filter { (_, f) -> f.any { it in visible } }.keys.toList()
    Text("Impact explorer", style = MaterialTheme.typography.titleMedium)
    Text("Red = changed, amber = affected, purple = test. Solid = call, dashed = coverage.", style = MaterialTheme.typography.bodySmall)
    Text("Max depth filter"); Row { (1..3).forEach { FilterChip(depth == it, { depth = it }, { Text("$it") }); Spacer(Modifier.width(6.dp)) } }
    val pos = mutableMapOf<String, Offset>()
    listOf(changed.toList(), affected, tests).forEachIndexed { c, l -> l.forEachIndexed { r, n -> pos[n] = Offset(40f + c * 330f, 50f + r * 90f) } }
    Canvas(Modifier.fillMaxWidth().height(((maxOf(tests.size, affected.size, changed.size) + 1) * 90).dp)) {
        val paint = android.graphics.Paint().apply { textSize = 26f; color = android.graphics.Color.BLACK }
        a.edges.filter { it.resolved }.forEach { e ->
            val s = pos[e.src]; val d = pos[e.dst]
            if (s != null && d != null) drawLine(Color.DarkGray, s, d, 3f)
        }
        Repo.coverage.forEach { (t, fns) -> fns.forEach { f ->
            val s = pos[t]; val d = pos[f]
            if (s != null && d != null) drawLine(PURPLE, s, d, 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
        } }
        pos.forEach { (n, p) ->
            val col = if (n in changed) RED else if (n in tests) PURPLE else AMBER
            drawCircle(col, 14f, p)
            val tag = if (n in changed) "[CHANGED] " else if (n in tests) "[TEST] " else "[AFFECTED] "
            drawContext.canvas.nativeCanvas.drawText(tag + n.substringAfter("::"), p.x + 20f, p.y + 8f, paint)
        }
    }
    Text("Table view (accessible alternative)", style = MaterialTheme.typography.titleSmall)
    visible.forEach { n -> TextButton(onClick = { selected = n }) { Text("$n  (distance ${a.dist[n]})") } }
    selected?.let { s ->
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(8.dp)) {
            Text("Node: $s"); Text("Change: ${a.changes.firstOrNull { it.id == s }?.kind ?: "not changed"}")
            Text("Calls: ${a.edges.filter { it.src == s }.map { it.dst.substringAfter("::") }}")
            Text("Called by: ${a.edges.filter { it.dst == s }.map { it.src.substringAfter("::") }}")
            Text("Linked tests: ${Repo.coverage.filter { s in it.value }.keys}")
        } }
    }
}
