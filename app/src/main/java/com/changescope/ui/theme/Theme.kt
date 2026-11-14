package com.changescope.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Design tokens. One definition per color; screens import from here. */
object Palette {
    val Paper = Color(0xFFF6F5F1)
    val Surface = Color(0xFFFCFBF8)
    val Sunken = Color(0xFFEFEDE7)
    val Ink = Color(0xFF1D1F22)
    val Muted = Color(0xFF5E6266)
    val Faint = Color(0xFF8A8D90)
    val Border = Color(0xFFD8D5CC)
    val BorderStrong = Color(0xFFB9B5AA)
    val Accent = Color(0xFF1F4E79)
    val AccentSoft = Color(0xFFE2EAF2)

    // PRD section 8: red = changed, amber = potentially affected, purple = tests.
    val Changed = Color(0xFFB3261E)
    val ChangedSoft = Color(0xFFF7E3E1)
    val Affected = Color(0xFFA86A0C)
    val AffectedSoft = Color(0xFFF8EEDB)
    val Test = Color(0xFF5B3A8E)
    val TestSoft = Color(0xFFECE6F4)

    val Ok = Color(0xFF2F6B3A)
    val OkSoft = Color(0xFFE3EFE4)
    val Warn = Color(0xFF8A5A00)
    val WarnSoft = Color(0xFFF6ECD6)
    val Bad = Color(0xFFB3261E)
    val BadSoft = Color(0xFFF7E3E1)

    /** Series colors for charts, chosen to stay distinct without relying on hue alone (labels are always drawn). */
    val Series = listOf(Color(0xFF8A8D90), Color(0xFF2E7D8C), Color(0xFFA86A0C), Color(0xFF1F4E79), Color(0xFFB3261E))
}

val Mono = FontFamily.Monospace

private val AppTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, letterSpacing = 0.sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 19.sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 0.4.sp),
        bodyMedium = bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp),
        labelSmall = labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.3.sp)
    )
}

val MonoSmall = TextStyle(fontFamily = Mono, fontSize = 12.sp, lineHeight = 17.sp)

@Composable
fun ChangeScopeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Palette.Accent,
            onPrimary = Color.White,
            primaryContainer = Palette.AccentSoft,
            onPrimaryContainer = Palette.Accent,
            secondary = Palette.Muted,
            background = Palette.Paper,
            onBackground = Palette.Ink,
            surface = Palette.Surface,
            onSurface = Palette.Ink,
            surfaceVariant = Palette.Sunken,
            onSurfaceVariant = Palette.Muted,
            outline = Palette.Border,
            outlineVariant = Palette.Border,
            error = Palette.Bad,
            secondaryContainer = Palette.AccentSoft,
            onSecondaryContainer = Palette.Accent,
            surfaceContainer = Palette.Surface,
            surfaceContainerLow = Palette.Surface,
            surfaceContainerHigh = Palette.Sunken
        ),
        typography = AppTypography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(2.dp),
            small = RoundedCornerShape(3.dp),
            medium = RoundedCornerShape(4.dp),
            large = RoundedCornerShape(4.dp),
            extraLarge = RoundedCornerShape(6.dp)
        ),
        content = content
    )
}
