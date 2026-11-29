package com.fivebroz.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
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

    fun load() {
        val i = com.fivebroz.android.data.Prefs.accent.let { if (it < 0) (if (com.fivebroz.android.data.Prefs.profileKids) 6 else 1) else it } // white by default now (Apple TV-calm)
        accent = accents.getOrNull(i)?.second ?: accents[1].second
        amoled = com.fivebroz.android.data.Prefs.amoled
    }
}

object C {
    val Ink950: Color get() = if (Look.amoled) Color.Black else Color(0xFF0A0A0B)
    val Ink900: Color get() = if (Look.amoled) Color(0xFF070707) else Color(0xFF111113)
    val Ink800 = Color(0xFF1A1A1D)
    val Ink700 = Color(0xFF26262B)
    val Ink600 = Color(0xFF3A3A42)
    val Paper = Color(0xFFF4F1EA)
    val Muted = Color(0xFFA9A9B2) // secondary text: readable on a modest screen in daylight
    val Gold: Color get() = Look.accent
    val Danger = Color(0xFFE07A6B)
}

@OptIn(ExperimentalTextApi::class)
private fun cairo(w: Int) = Font(
    R.font.cairo,
    weight = FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w)),
)

@OptIn(ExperimentalTextApi::class)
private fun cormorant(w: Int) = Font(
    R.font.cormorant,
    weight = FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w)),
)

val Cairo = FontFamily(cairo(400), cairo(500), cairo(600), cairo(700))
/**
 * One family everywhere (like Apple TV): the old display names now point at heavy Cairo, so
 * the wordmark, numerals and title cards match the rest of the app.
 */
@OptIn(ExperimentalTextApi::class)
private fun heavy(asked: Int, real: Int) = Font(
    R.font.cairo,
    weight = FontWeight(asked),
    variationSettings = FontVariation.Settings(FontVariation.weight(real)),
)
val Cormorant = FontFamily(heavy(400, 800), heavy(500, 800), heavy(600, 800), heavy(700, 900))
val Amiri = FontFamily(heavy(400, 700), heavy(700, 800))

/** Whether we are running on a television (D-pad, 10-foot UI). */
val LocalIsTv = staticCompositionLocalOf { false }

/** Touch device with a large screen (tablet / foldable open). */
val LocalIsTablet = staticCompositionLocalOf { false }

@Composable
fun FiveBrozTheme(content: @Composable () -> Unit) {
    val base = TextStyle(fontFamily = Cairo, color = C.Paper)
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
            displayLarge = base.copy(fontSize = 36.sp, fontWeight = FontWeight.SemiBold, lineHeight = 46.sp),
            headlineMedium = base.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 34.sp),
            titleLarge = base.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp),
            titleMedium = base.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
            bodyLarge = base.copy(fontSize = 15.sp, lineHeight = 25.sp),
            bodyMedium = base.copy(fontSize = 13.sp, lineHeight = 21.sp),
            labelLarge = base.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
            labelMedium = base.copy(fontSize = 12.sp),
        ),
        content = content,
    )
}
