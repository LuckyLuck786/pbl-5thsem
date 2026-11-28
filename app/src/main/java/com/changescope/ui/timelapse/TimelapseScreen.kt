package com.changescope.ui.timelapse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.changescope.ui.AppViewModel
import com.changescope.ui.components.Banner
import com.changescope.ui.components.BannerKind
import com.changescope.ui.components.Page
import com.changescope.ui.components.Panel
import com.changescope.ui.components.PrimaryButton
import com.changescope.ui.components.SecondaryButton
import com.changescope.ui.components.Segmented
import com.changescope.ui.components.SkeletonPanel
import com.changescope.ui.graph.NodeStyle
import com.changescope.ui.graph.SpiderWeb
import com.changescope.ui.graph.WebOverlay
import com.changescope.ui.theme.MonoSmall
import com.changescope.ui.theme.Palette
import kotlinx.coroutines.delay

private const val FRAME_MS = 900L

/**
 * The repository growing commit by commit on the current web's layout. Code that no longer exists at the newest
 * commit has no place in that layout, so the time-lapse shows how today's code came to be.
 */
@Composable
fun TimelapseScreen(vm: AppViewModel, projectId: Long) {
    val p = vm.project(projectId) ?: return
    val lg = vm.graphs[projectId]
    val st = vm.timelapses[projectId]
    var count by remember { mutableIntStateOf(10) }
    var frame by remember(st?.frames?.size) { mutableIntStateOf((st?.frames?.size ?: 1) - 1) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(playing, st?.frames?.size) {
        while (playing && st != null && st.frames.size > 1) {
            delay(FRAME_MS)
            frame = if (frame >= st.frames.lastIndex) 0 else frame + 1
        }
    }
    Page("Time-lapse", p.fullName, onBack = { vm.back() }, scroll = false) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (st == null || (st.frames.isEmpty() && st.error != null)) {
                Panel {
                    Text("Watch the repository grow", style = MaterialTheme.typography.titleMedium)
                    Text("DELTA graphifies each of the last commits (downloading snapshots it does not have) and replays them on the web.",
                        style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    Segmented(listOf(5, 10, 20), count, { "$it commits" }, { count = it })
                    PrimaryButton("Build time-lapse", { vm.buildTimelapse(p, count) }, enabled = lg != null)
                }
            }
            st?.error?.let { Banner(it, BannerKind.ERROR) }
            if (st != null && st.running) {
                LinearProgressIndicator(progress = { st.done.toFloat() / st.total }, modifier = Modifier.fillMaxWidth(), color = Palette.Accent, trackColor = Palette.Sunken, drawStopIndicator = {})
                Text("Graphified ${st.done} of ${st.total} commits", style = MonoSmall, color = Palette.Muted)
            }
            val f = st?.frames?.getOrNull(frame)
            if (f != null && st.frames.size > 1) {
                Text("${frame + 1}/${st.frames.size}  ${f.sha.take(7)}  ${f.message}", style = MonoSmall, maxLines = 1)
                Text("${lg?.layout?.nodes?.keys?.count { it in f.nodes } ?: 0} nodes on today's web, ${f.added.size} new in this commit, ${f.removed} removed",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                Slider(frame.toFloat(), { frame = it.toInt(); playing = false }, valueRange = 0f..st.frames.lastIndex.toFloat(), steps = (st.frames.size - 2).coerceAtLeast(0),
                    colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(if (playing) "Pause" else "Play", { playing = !playing })
                    SecondaryButton("Rebuild", { playing = false; vm.buildTimelapse(p, count) }, enabled = !st.running)
                }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            val f = st?.frames?.getOrNull(frame)
            if (lg == null) Column(Modifier.padding(16.dp)) { SkeletonPanel(4) }
            else if (f != null) {
                val overlay = remember(f) {
                    WebOverlay("Commit ${f.sha.take(7)}", f.added.associateWith { NodeStyle(Palette.Changed, true, 1f) } +
                        f.nodes.filter { it !in f.added }.associateWith { com.changescope.ui.graph.nodeStyle(lg.graph, it, null) },
                        visible = f.nodes, legend = listOf(Palette.Changed to "New in this commit"))
                }
                SpiderWeb(lg, false, false, null, null, null, 0, {}, Modifier.fillMaxSize(), overlay)
            } else SpiderWeb(lg, false, true, null, null, null, 0, {}, Modifier.fillMaxSize())
        }
    }
}
