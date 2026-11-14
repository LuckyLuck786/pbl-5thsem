package com.changescope.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.changescope.domain.CoverageState
import com.changescope.domain.JobStatus
import com.changescope.domain.Outcome
import com.changescope.ui.theme.Palette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

val Radius = RoundedCornerShape(4.dp)
val Gutter = 16.dp

private val TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm").withZone(ZoneId.systemDefault())
fun formatTime(epochMs: Long): String = TIME.format(Instant.ofEpochMilli(epochMs))
fun formatDuration(ms: Long): String = if (ms < 1000) "$ms ms" else "%.1f s".format(ms / 1000.0)

/** Full-screen page with a plain header and a scrolling body. */
@Composable
fun Page(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    scroll: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxSize().background(Palette.Paper).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxWidth().background(Palette.Surface)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) TextButton(onClick = onBack, shape = Radius) { Text("Back", color = Palette.Accent) }
                else Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                actions()
            }
            HorizontalDivider(color = Palette.Border)
        }
        val body = Modifier.fillMaxWidth().weight(1f)
        Column(
            if (scroll) body.verticalScroll(rememberScrollState()).padding(Gutter) else body,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 14.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = Radius, color = Palette.Surface, border = BorderStroke(1.dp, Palette.Border)) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier, style = MaterialTheme.typography.labelSmall, color = Palette.Muted, fontWeight = FontWeight.SemiBold)
}

@Composable
fun Tag(text: String, fg: Color = Palette.Muted, bg: Color = Palette.Sunken) {
    Box(Modifier.background(bg, RoundedCornerShape(3.dp)).border(1.dp, fg.copy(alpha = 0.35f), RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = fg, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun StatusTag(status: JobStatus) = when (status) {
    JobStatus.QUEUED -> Tag("Queued")
    JobStatus.RUNNING -> Tag("Running", Palette.Accent, Palette.AccentSoft)
    JobStatus.COMPLETED -> Tag("Completed", Palette.Ok, Palette.OkSoft)
    JobStatus.FAILED -> Tag("Failed", Palette.Bad, Palette.BadSoft)
    JobStatus.CANCELLED -> Tag("Cancelled", Palette.Warn, Palette.WarnSoft)
}

@Composable
fun OutcomeTag(outcome: Outcome) = when (outcome) {
    Outcome.PASSED -> Tag("Passed", Palette.Ok, Palette.OkSoft)
    Outcome.FAILED -> Tag("Failed", Palette.Bad, Palette.BadSoft)
    Outcome.TIMEOUT -> Tag("Timeout", Palette.Warn, Palette.WarnSoft)
    Outcome.INFRA_ERROR -> Tag("Infra error", Palette.Warn, Palette.WarnSoft)
    Outcome.SKIPPED -> Tag("Skipped")
}

@Composable
fun CoverageTag(c: CoverageState) = when (c) {
    CoverageState.FRESH -> Tag(c.label, Palette.Ok, Palette.OkSoft)
    CoverageState.STALE -> Tag(c.label, Palette.Warn, Palette.WarnSoft)
    CoverageState.MISSING -> Tag(c.label, Palette.Bad, Palette.BadSoft)
}

@Composable
fun KeyValue(key: String, value: String, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(key, Modifier.width(120.dp), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        Text(value, Modifier.weight(1f), style = if (mono) com.changescope.ui.theme.MonoSmall else MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(onClick, modifier, enabled = enabled, shape = Radius, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp)) { Text(text) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Palette.Ink) {
    OutlinedButton(onClick, modifier, enabled = enabled, shape = Radius, border = BorderStroke(1.dp, Palette.BorderStrong),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) { Text(text, color = if (enabled) color else Palette.Faint) }
}

@Composable
fun LinkButton(text: String, onClick: () -> Unit, color: Color = Palette.Accent) {
    TextButton(onClick, shape = Radius, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text(text, color = color) }
}

enum class BannerKind { INFO, WARN, ERROR, OK }

@Composable
fun Banner(text: String, kind: BannerKind = BannerKind.INFO, content: @Composable ColumnScope.() -> Unit = {}) {
    val (fg, bg) = when (kind) {
        BannerKind.INFO -> Palette.Accent to Palette.AccentSoft
        BannerKind.WARN -> Palette.Warn to Palette.WarnSoft
        BannerKind.ERROR -> Palette.Bad to Palette.BadSoft
        BannerKind.OK -> Palette.Ok to Palette.OkSoft
    }
    Surface(Modifier.fillMaxWidth(), shape = Radius, color = bg, border = BorderStroke(1.dp, fg.copy(alpha = 0.3f))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = fg)
            content()
        }
    }
}

/** Placeholder block shown while async content loads. */
@Composable
fun Skeleton(modifier: Modifier = Modifier, height: Dp = 14.dp, fraction: Float = 1f) {
    val alpha by rememberInfiniteTransition(label = "skeleton").animateFloat(
        0.45f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "skeletonAlpha"
    )
    Box(modifier.fillMaxWidth(fraction).height(height).alpha(alpha).background(Palette.Sunken, RoundedCornerShape(3.dp)))
}

@Composable
fun SkeletonPanel(lines: Int = 3) {
    Panel {
        Skeleton(height = 16.dp, fraction = 0.5f)
        repeat(lines) { Skeleton(fraction = if (it % 2 == 0) 0.9f else 0.7f) }
    }
}

@Composable
fun EmptyState(title: String, body: String, action: (@Composable () -> Unit)? = null) {
    Panel(padding = 20.dp) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        action?.invoke()
    }
}

@Composable
fun ScoreBar(fraction: Float, color: Color = Palette.Accent, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).background(Palette.Sunken, RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).background(color, RoundedCornerShape(2.dp)))
    }
}

@Composable
fun Divider() = HorizontalDivider(color = Palette.Border)

/** Row of selectable segments; a lighter alternative to chips with crisp corners. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.border(1.dp, Palette.BorderStrong, Radius)) {
        options.forEachIndexed { i, o ->
            val on = o == selected
            Box(
                Modifier.background(if (on) Palette.Accent else Color.Transparent)
                    .then(if (i > 0) Modifier.border(width = 0.5.dp, color = Palette.Border) else Modifier)
            ) {
                TextButton(onClick = { onSelect(o) }, shape = RoundedCornerShape(0.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(label(o), color = if (on) Color.White else Palette.Ink, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
