package com.fivebroz.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fivebroz.android.R

/** Accent and background choices (Settings → المظهر). Read as state so the app recolours at once. */
object Look {
    val accents = listOf(
        "ذهبي" to Color(0xFFC8A96A),
        "أبيض" to Color(0xFFF2F2F5),
        "أحمر" to Color(0xFFD9534F),
        "أزرق" to Color(0xFF5B9BD5),
        "بنفسجي" to Color(0xFF9B7BD4),
        "أخضر" to Color(0xFF5DBB8A),
        "عنبري" to Color(0xFFE0A33A),
    )
    var accent by androidx.compose.runtime.mutableStateOf(accents[1].second)
    var amoled by androidx.compose.runtime.mutableStateOf(false)
    /** Accessibility (Settings): 0 عادي, 1 كبير, 2 أكبر — scales every text style. */
    var fontStep by androidx.compose.runtime.mutableIntStateOf(0)
    /** Accessibility: brighter secondary text, stronger borders/focus. */
    var highContrast by androidx.compose.runtime.mutableStateOf(false)
    val fontScale: Float get() = when (fontStep) { 1 -> 1.15f; 2 -> 1.3f; else -> 1f }

    fun load() {
        val i = com.fivebroz.android.data.Prefs.accent.let { if (it < 0) (if (com.fivebroz.android.data.Prefs.profileKids) 6 else 1) else it } // white by default now (Apple TV-calm)
        accent = accents.getOrNull(i)?.second ?: accents[1].second
        amoled = com.fivebroz.android.data.Prefs.amoled
        fontStep = com.fivebroz.android.data.Prefs.fontScaleStep
        highContrast = com.fivebroz.android.data.Prefs.highContrast
    }
}

/**
 * The sport identity: deep stadium-night greens and blues with electric accents.
 * Static colours only — the richness comes from gradients and contrast, never
 * from animation a weak TV would pay for every frame.
 */
object Sport {
    val Night = Color(0xFF04140F)      // stadium night, green-black
    val Deep = Color(0xFF07231B)
    val Pitch = Color(0xFF0B3D2A)      // pitch green
    val Emerald = Color(0xFF00C853)
    val Lime = Color(0xFF9BE15D)
    val Cyan = Color(0xFF22D3EE)
    val Royal = Color(0xFF2563EB)
    val Violet = Color(0xFF8B5CF6)
    val Magenta = Color(0xFFEC4899)
    val Amber = Color(0xFFFFB020)
    val Red = Color(0xFFFF3B47)
    val Card = Color(0xFF0D211B)
    val CardHi = Color(0xFF14352A)
    // Reference-inspired light sport surface: clean paper, white cards, hot pink.
    val PaperBg = Color(0xFF060607)
    val PaperCard = Color(0xFF141416)
    val InkText = Color(0xFFF5F5F2)
    val InkMuted: Color get() = if (Look.highContrast) Color(0xFFD6D6DE) else Color(0xFF9B9BA4)
    val Pink = Color(0xFFD9E021) // the one sport accent, used sparingly
    val VioletDeep = Color(0xFF8B93F8)
    val Hairline: Color get() = if (Look.highContrast) Color(0xFF4A4A52) else Color(0xFF26262B)
    val Surface = Color(0xFF141416)
    val SurfaceHi = Color(0xFF1C1C20)
}

object C {
    val Ink950: Color get() = if (Look.amoled) Color.Black else Color(0xFF0A0A0B)
    val Ink900: Color get() = if (Look.amoled) Color(0xFF070707) else Color(0xFF111113)
    val Ink800 = Color(0xFF1A1A1D)
    val Ink700 = Color(0xFF26262B)
    val Ink600 = Color(0xFF3A3A42)
    val Paper = Color(0xFFF4F1EA)
    val Muted: Color get() = if (Look.highContrast) Color(0xFFDEDEE6) else Color(0xFFA9A9B2) // secondary text
    val Gold: Color get() = Look.accent
    val Danger = Color(0xFFE07A6B)
}

/**
 * IBM Plex Sans Arabic everywhere (one family, like Apple TV). The old names stay so callers
 * don't change: Cairo = the UI family; Cormorant/Amiri = the same family at its heaviest.
 */
private val plexRegular = Font(R.font.plex_regular, FontWeight.Normal)
private val plexMedium = Font(R.font.plex_medium, FontWeight.Medium)
private val plexSemi = Font(R.font.plex_semibold, FontWeight.SemiBold)
private val plexBold = Font(R.font.plex_bold, FontWeight.Bold)
val Cairo = FontFamily(plexRegular, plexMedium, plexSemi, plexBold,
    Font(R.font.plex_bold, FontWeight.ExtraBold), Font(R.font.plex_bold, FontWeight.Black))
val Cormorant = FontFamily(Font(R.font.plex_bold, FontWeight.Normal), Font(R.font.plex_bold, FontWeight.Medium), Font(R.font.plex_bold, FontWeight.SemiBold), Font(R.font.plex_bold, FontWeight.Bold))
val Amiri = Cormorant

/** Whether we are running on a television (D-pad, 10-foot UI). */
val LocalIsTv = staticCompositionLocalOf { false }

/** Touch device with a large screen (tablet / foldable open). */
val LocalIsTablet = staticCompositionLocalOf { false }

/**
 * The approved 5.08 TV layer (simulation, 2026-12-21): light above all.
 * Focus is a clear white ring plus a calm lift; a press sinks to 0.96; every
 * TV motion eases in and out (no spring, no bounce, no tilt/sweep/shadow).
 * Depth and sheen live in the backdrop and the posters only.
 */
object TvLayer {
    /** cubic-bezier(.45, 0, .2, 1) — decelerates at both ends, exactly as simulated. */
    val ease = androidx.compose.animation.core.CubicBezierEasing(0.45f, 0f, 0.2f, 1f)
    const val focusMs = 220
    const val pressMs = 160
    const val scrollMs = 260
    const val focusScale = 1.045f
    const val pressScale = 0.96f
    /** One gap between cards and rows on TV, everywhere. */
    val cardGap = 16.dp
    val rowPadV = 12.dp
    /** Concentric corners: the inner radius is the outer minus the padding between them. */
    fun innerRadius(outer: androidx.compose.ui.unit.Dp, padding: androidx.compose.ui.unit.Dp) =
        (outer - padding).coerceAtLeast(0.dp)
}

@Composable
fun FiveBrozTheme(content: @Composable () -> Unit) {
    val base = TextStyle(fontFamily = Cairo, color = C.Paper)
    val fs = Look.fontScale
    fun TextStyle.scaled(): TextStyle = copy(
        fontSize = if (fontSize.type == TextUnitType.Sp) (fontSize.value * fs).sp else fontSize,
        lineHeight = if (lineHeight.type == TextUnitType.Sp) (lineHeight.value * fs).sp else lineHeight,
    )
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.Gold,
            onPrimary = C.Ink950,
            background = C.Ink950,
            surface = C.Ink900,
            onSurface = C.Paper,
            onBackground = C.Paper,
        ),
        typography = Typography(
            // Two weights only (regular + semibold): quieter, more expensive-looking.
            displayLarge = base.copy(fontSize = 36.sp, fontWeight = FontWeight.SemiBold, lineHeight = 46.sp).scaled(),
            headlineMedium = base.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 34.sp).scaled(),
            titleLarge = base.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp).scaled(),
            titleMedium = base.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp).scaled(),
            bodyLarge = base.copy(fontSize = 15.sp, lineHeight = 25.sp).scaled(),
            bodyMedium = base.copy(fontSize = 13.sp, lineHeight = 21.sp).scaled(),
            labelLarge = base.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium).scaled(),
            labelMedium = base.copy(fontSize = 12.sp).scaled(),
            // The rest set too: left to Material's defaults they had no colour, so outside a
            // Surface they came out black on the dark page (e.g. the import screen's title).
            displayMedium = base.copy(fontSize = 32.sp, fontWeight = FontWeight.SemiBold, lineHeight = 42.sp).scaled(),
            displaySmall = base.copy(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, lineHeight = 38.sp).scaled(),
            headlineLarge = base.copy(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, lineHeight = 38.sp).scaled(),
            headlineSmall = base.copy(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp).scaled(),
            titleSmall = base.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp).scaled(),
            bodySmall = base.copy(fontSize = 12.sp, lineHeight = 19.sp).scaled(),
            labelSmall = base.copy(fontSize = 11.sp).scaled(),
        ),
        content = content,
    )
}
