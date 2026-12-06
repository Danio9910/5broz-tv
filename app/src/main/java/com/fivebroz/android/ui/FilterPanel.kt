package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// One filter system for search, «قائمتي» and «تابع المشاهدة»: a single "الفلاتر" button, what's
// picked as small removable chips beside it, and a panel with plain sections (one choice each).

class FOpt(val label: String, val on: Boolean, val pick: () -> Unit)
class FSection(val title: String, val options: List<FOpt>)
class FToggle(val title: String, val sub: String, val on: Boolean, val flip: () -> Unit)
class FPreset(val title: String, val sub: String, val apply: () -> Unit)
class FChip(val label: String, val remove: () -> Unit)

/** The button and, beside it, what's picked (each chip takes itself off). */
@Composable
fun FilterBar(chips: List<FChip>, onOpen: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    Row(
        modifier.noSideEntry().fillMaxWidth().scrollFade(scroll).horizontalScroll(scroll).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Focusable(onOpen, shape = RoundedCornerShape(50), lift = 1.04f, ring = false) { f ->
            val active = chips.isNotEmpty()
            Row(
                Modifier
                    .height(40.dp)
                    .background(if (f) C.Paper else if (active) C.Ink700 else Color.Transparent, RoundedCornerShape(50))
                    .border(1.dp, if (f || active) Color.Transparent else Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                    .padding(start = 14.dp, end = if (active) 8.dp else 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Ic(Icons.Filter, 18.dp, if (f) C.Ink950 else C.Paper)
                Text("الفلاتر", color = if (f) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge)
                if (active) {
                    Box(Modifier.size(22.dp).background(C.Gold, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${chips.size}", color = C.Ink950, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
        chips.forEach { c ->
            Focusable(c.remove, shape = RoundedCornerShape(50), lift = 1.04f, ring = false) { f ->
                Row(
                    Modifier.height(36.dp).background(if (f) C.Paper else C.Ink800, RoundedCornerShape(50)).padding(start = 14.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(c.label, color = if (f) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Ic(Icons.Close, 13.dp, if (f) C.Ink950 else C.Muted)
                }
            }
        }
        if (chips.size > 1) {
            Focusable(onClear, shape = RoundedCornerShape(50), lift = 1.04f, ring = false) { f ->
                Text(
                    "مسح الكل",
                    Modifier.background(if (f) C.Paper else Color.Transparent, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 8.dp),
                    color = if (f) C.Ink950 else C.Muted, style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/** The panel: quick picks, then one section per question, then the yes/no ones. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FilterPanel(
    title: String,
    sections: List<FSection>,
    onClose: () -> Unit,
    onClear: () -> Unit,
    active: Int,
    presets: List<FPreset> = emptyList(),
    toggles: List<FToggle> = emptyList(),
) {
    val tv = LocalIsTv.current
    val first = remember { FocusRequester() }
    val body: @Composable (Modifier) -> Unit = { mod ->
        Column(mod) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = if (tv) 26.dp else 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (active > 0) {
                        Focusable(onClear, shape = RoundedCornerShape(50), lift = 1.04f, ring = false) { f ->
                            Text(
                                "مسح الكل",
                                Modifier.background(if (f) C.Paper else Color.Transparent, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                                color = if (f) C.Ink950 else C.Muted, style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                if (presets.isNotEmpty()) {
                    Label("بضغطة وحدة")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        presets.forEachIndexed { i, p ->
                            Focusable(p.apply, shape = RoundedCornerShape(14.dp), lift = 1.03f, ring = false, focusRequester = if (i == 0) first else null) { f ->
                                Column(
                                    Modifier.width(164.dp).heightIn(min = 78.dp)
                                        .background(if (f) C.Paper else C.Ink800, RoundedCornerShape(14.dp))
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                ) {
                                    Text(p.title, color = if (f) C.Ink950 else C.Paper, style = MaterialTheme.typography.titleSmall)
                                    Spacer(Modifier.height(3.dp))
                                    Text(p.sub, color = if (f) C.Ink950.copy(alpha = 0.7f) else C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                sections.forEachIndexed { si, sec ->
                    Label(sec.title)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        sec.options.forEachIndexed { oi, o ->
                            OptPill(o, if (presets.isEmpty() && si == 0 && oi == 0) first else null)
                        }
                    }
                }
                if (toggles.isNotEmpty()) {
                    Label("التشغيل والعائلة")
                    Column(Modifier.clip(RoundedCornerShape(14.dp)).background(C.Ink800)) {
                        toggles.forEachIndexed { i, t ->
                            if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                            Focusable(t.flip, Modifier.fillMaxWidth(), RoundedCornerShape(0.dp), lift = 1f, ring = false) { f ->
                                Row(
                                    Modifier.fillMaxWidth().background(if (f) C.Ink700 else Color.Transparent).padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(t.title, style = MaterialTheme.typography.bodyLarge)
                                        Text(t.sub, color = C.Muted, style = MaterialTheme.typography.labelMedium)
                                    }
                                    Switchy(t.on)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp)) {
                Focusable(onClose, Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), lift = 1.02f, ring = false) { f ->
                    Box(
                        Modifier.fillMaxWidth().height(52.dp).background(if (f) C.Gold else C.Paper, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Text("عرض النتائج", color = C.Ink950, style = MaterialTheme.typography.titleSmall) }
                }
            }
        }
    }
    if (tv) {
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize()) {
                body(
                    Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterRight).fillMaxHeight().width(480.dp)
                        .background(C.Ink900.copy(alpha = 0.97f)),
                )
            }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.Ink900) {
            body(Modifier.fillMaxWidth().fillMaxHeight(0.9f).navigationBarsPadding())
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, Modifier.padding(top = 22.dp, bottom = 10.dp), color = C.Muted, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun OptPill(o: FOpt, fr: FocusRequester?) {
    Focusable(o.pick, shape = RoundedCornerShape(50), lift = 1.04f, ring = false, focusRequester = fr) { f ->
        Text(
            o.label,
            Modifier
                .height(38.dp)
                .background(if (o.on) C.Paper else if (f) C.Ink700 else Color.Transparent, RoundedCornerShape(50))
                .border(if (f && !o.on) 1.5.dp else 1.dp, if (o.on) Color.Transparent else if (f) C.Paper else Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 9.dp),
            color = if (o.on) C.Ink950 else C.Paper.copy(alpha = 0.9f),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (o.on) FontWeight.SemiBold else FontWeight.Normal),
            maxLines = 1,
        )
    }
}

@Composable
private fun Switchy(on: Boolean) {
    Box(
        Modifier.width(44.dp).height(26.dp).background(if (on) C.Gold else C.Ink600, RoundedCornerShape(50)).padding(3.dp),
        contentAlignment = if (on) androidx.compose.ui.AbsoluteAlignment.CenterRight else androidx.compose.ui.AbsoluteAlignment.CenterLeft,
    ) {
        Box(Modifier.size(20.dp).background(if (on) C.Ink950 else C.Paper.copy(alpha = 0.85f), CircleShape))
    }
}
