package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fivebroz.android.data.Stream
import com.fivebroz.android.player.StreamInfo
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

/**
 * The sources of a film or an episode, laid out to be read at a glance:
 *  - a quality bar on top (with how many of each),
 *  - «الأنسب لك» first: the one the app would play,
 *  - then each addon under its own heading,
 *  - every file with a coloured badge saying how it plays (ready now, a direct torrent and its
 *    sharers, a direct link, or Debrid has to fetch it first), its size and its file name.
 * To play: a tap plays. To download: a tap selects, the subtitle languages are picked under the
 * list, and the button says the size.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourcePicker(
    list: List<StreamInfo>,
    tv: Boolean,
    fr: FocusRequester?,
    onPlay: ((Stream) -> Unit)?,
    // download mode
    subLangs: List<String> = emptyList(),
    onDownload: ((Stream, List<String>) -> Unit)? = null,
) {
    val qualities = remember(list) { listOf("4K", "1080p", "720p", "SD").filter { q -> list.any { qBucket(it) == q } } }
    var q by remember(list) { mutableStateOf<String?>(null) }
    var picked by remember(list) { mutableStateOf(list.firstOrNull()) }
    var langs by remember(subLangs) { mutableStateOf(setOfNotNull(subLangs.firstOrNull { it == "ara" } ?: subLangs.firstOrNull())) }
    val facts = remember(list) { list.associateWith { com.fivebroz.android.player.facts(it.stream) } }
    // the sound languages present, most common first (Arabic always first when there)
    val audioLangs = remember(list) {
        facts.values.flatMap { it.audio }.groupingBy { it }.eachCount().entries
            .sortedWith(compareBy<Map.Entry<String, Int>>({ if (it.key == "ara") 0 else 1 }, { -it.value })).map { it.key }.take(5)
    }
    var lang by remember(list) { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf<StreamInfo?>(null) }
    val shown = list.filter { (q == null || qBucket(it) == q) && (lang == null || lang in facts[it]!!.audio) }
    val best = shown.firstOrNull()
    var opened by remember { mutableStateOf(setOf<String>()) }
    var allLangs by remember { mutableStateOf(false) }
    val groups = remember(shown) { shown.drop(1).groupBy { it.stream.source.ifBlank { "مصادر أخرى" } }.toList() }
    val pad = if (tv) 18.dp else 0.dp

    Column {
        // the quality bar
        Row(Modifier.padding(horizontal = pad), verticalAlignment = Alignment.CenterVertically) {
            Text("الجودة", color = C.Paper.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text("${list.size} مصدر", color = C.Muted, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.padding(horizontal = pad).fillMaxWidth().background(C.Ink800, RoundedCornerShape(14.dp)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Segment("الكل", list.size, q == null, Modifier.weight(1f)) { q = null }
            qualities.forEach { x -> Segment(if (x == "SD") "أقل" else x, list.count { qBucket(it) == x }, q == x, Modifier.weight(1f)) { q = x } }
        }
        // the sound: which languages the files say they carry
        if (audioLangs.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = PaddingValues(horizontal = pad),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item("all") { LangChip("كل اللغات", lang == null) { lang = null } }
                audioLangs.forEach { l ->
                    item(l) { LangChip("${flagOf(l)} ${langName(l)} · ${list.count { l in facts[it]!!.audio }}", lang == l) { lang = if (lang == l) null else l } }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        LazyColumn(
            Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(start = pad, end = pad, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (best != null) {
                item("h-best") { Heading("الأنسب لك", null) }
                item("best") {
                    SourceCard(best, facts[best]!!, top = true, fr = fr, chosen = onDownload != null && picked == best, select = onDownload != null, onDetails = { details = best }) {
                        if (onDownload != null) picked = best else onPlay?.invoke(best.stream)
                    }
                }
            }
            groups.forEach { (name, items) ->
                item("h-$name") { Heading(name, items.size) }
                val all = name in opened
                (if (all) items else items.take(6)).forEach { s ->
                    item("${name}-${s.stream.url ?: s.stream.infoHash}-${s.stream.fileIdx}-${s.stream.filename}") {
                        SourceCard(s, facts[s]!!, top = false, fr = null, chosen = onDownload != null && picked == s, select = onDownload != null, onDetails = { details = s }) {
                            if (onDownload != null) picked = s else onPlay?.invoke(s.stream)
                        }
                    }
                }
                if (!all && items.size > 6) item("more-$name") {
                    Focusable({ opened = opened + name }, Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), lift = 1.02f) {
                        Text(
                            "اعرض الكل (${items.size})",
                            Modifier.fillMaxWidth().border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp)).padding(vertical = 10.dp),
                            color = C.Paper.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
            if (shown.isEmpty()) item("none") { Text("ما فيه مصادر بهالاختيار.", color = C.Muted, modifier = Modifier.padding(vertical = 12.dp)) }
        }

        // download: which subtitles go with it, and the button with the size
        if (onDownload != null) {
            Spacer(Modifier.height(10.dp))
            if (subLangs.isNotEmpty()) {
                Text("الترجمة (تنزل مع الملف)", color = C.Paper.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = pad))
                Spacer(Modifier.height(8.dp))
                FlowRow(Modifier.padding(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (if (allLangs) subLangs else subLangs.take(4)).forEach { l ->
                        val on = l in langs
                        Focusable({ langs = if (on) langs - l else langs + l }, Modifier, RoundedCornerShape(50), lift = 1.03f) {
                            Text(
                                (if (on) "✓ " else "") + langName(l),
                                Modifier.background(if (on) C.Paper else C.Ink800, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 8.dp),
                                color = if (on) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                    if (!allLangs && subLangs.size > 4) Focusable({ allLangs = true }, Modifier, RoundedCornerShape(50), lift = 1.03f) {
                        Text(
                            "لغات أكثر (${subLangs.size - 4})",
                            Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 8.dp),
                            color = C.Muted, style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            val size = picked?.size
            val need = sizeBytesOf(size)
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val fits = need == null || need <= storageOf(ctx).first
            TimeHint(need, Modifier.padding(horizontal = pad).padding(bottom = 8.dp))
            StorageBar(need, Modifier.padding(horizontal = pad).padding(bottom = 12.dp))
            GoldButton(
                if (!fits) "المساحة ما تكفي" else if (size != null) "تنزيل · \u2066$size\u2069" else "تنزيل",
                { if (fits) picked?.let { onDownload(it.stream, langs.toList()) } },
                Modifier.padding(horizontal = pad).fillMaxWidth().alpha(if (fits) 1f else 0.45f), fill = true,
            )
        }
        details?.let { d -> SourceDetails(d, facts[d]!!) { details = null } }
    }
}

/** A long press on a file: everything its addon says about it, as it says it. */
@Composable
private fun SourceDetails(s: StreamInfo, f: com.fivebroz.android.player.Facts, onClose: () -> Unit) {
    val entryFr = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { entryFr.focusWithRetry() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .background(C.Ink900, RoundedCornerShape(20.dp)).padding(20.dp),
        ) {
            Text("تفاصيل الملف", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            fun line(k: String, v: String?) = v?.let { k to it }
            val rows = listOfNotNull(
                line("الإضافة", s.stream.source.ifBlank { null }),
                line("الجودة", s.quality + if (s.hdr) " · HDR" else ""),
                line("الحجم", s.size?.let { "\u2066$it\u2069" }),
                line("الصوت", if (f.audio.isEmpty()) "غير مذكور" else f.audio.joinToString("، ") { "${flagOf(it)} ${langName(it)}" } + if (f.arabicDub) " · مدبلج" else ""),
                line("الترجمة داخل الملف", when (f.subs) { "ara" -> "عربية"; "multi" -> "بأكثر من لغة"; "eng" -> "إنجليزية"; else -> "غير مذكورة" }),
                line("المصدر", f.origin),
                line("الصوت المحيطي", f.sound),
                line("الترميز", f.codec),
                line("حزمة", if (f.pack) "الموسم أو المسلسل كامل في ملف واحد" else null),
                line("المشاركون", s.seeders?.toString()),
            )
            rows.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(k, color = C.Muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(120.dp))
                    Text(v, color = C.Paper, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("النص كما كتبته الإضافة", color = C.Muted, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                f.raw, Modifier.fillMaxWidth().background(C.Ink800, RoundedCornerShape(12.dp)).padding(10.dp),
                color = C.Paper.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelSmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
            )
            Spacer(Modifier.height(14.dp))
            GoldButton("إغلاق", onClose, filled = false, focusRequester = entryFr)
        }
    }
}

@Composable
private fun LangChip(text: String, on: Boolean, onClick: () -> Unit) {
    Focusable(onClick, Modifier, RoundedCornerShape(50), lift = 1.03f) {
        Text(
            text, Modifier.background(if (on) C.Paper else C.Ink800, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 7.dp),
            color = if (on) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelMedium, maxLines = 1,
        )
    }
}

fun flagOf(code: String): String = when (code) {
    "ara" -> "🇸🇦"; "eng" -> "🇬🇧"; "fre" -> "🇫🇷"; "spa" -> "🇪🇸"; "ita" -> "🇮🇹"; "ger" -> "🇩🇪"; "rus" -> "🇷🇺"; "por" -> "🇧🇷"
    "jpn" -> "🇯🇵"; "kor" -> "🇰🇷"; "chi" -> "🇨🇳"; "hin" -> "🇮🇳"; "tur" -> "🇹🇷"; "pol" -> "🇵🇱"; "dut" -> "🇳🇱"; "ukr" -> "🇺🇦"
    "per" -> "🇮🇷"; "ell" -> "🇬🇷"; "swe" -> "🇸🇪"; "dan" -> "🇩🇰"; "nor" -> "🇳🇴"; "fin" -> "🇫🇮"; "cze" -> "🇨🇿"; "hun" -> "🇭🇺"
    "rum" -> "🇷🇴"; "heb" -> "🇮🇱"; "tha" -> "🇹🇭"; "vie" -> "🇻🇳"; "ind" -> "🇮🇩"; else -> "🏳️"
}

/** "4K" / "1080p" / "720p" / "SD" */
private fun qBucket(s: StreamInfo): String = when {
    s.quality.contains("4K", true) || s.quality.contains("2160") -> "4K"
    s.quality.contains("1080") -> "1080p"
    s.quality.contains("720") -> "720p"
    else -> "SD"
}

@Composable
private fun Segment(label: String, n: Int, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Focusable(onClick, modifier, RoundedCornerShape(11.dp), lift = 1f, ring = false) { f ->
        Column(
            Modifier.fillMaxWidth().background(if (on) C.Paper else if (f) C.Ink600 else Color.Transparent, RoundedCornerShape(11.dp)).padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(label, color = if (on) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
            Text("$n", color = if (on) C.Ink950.copy(alpha = 0.6f) else C.Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Heading(text: String, n: Int?) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = C.Paper, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (n != null) Text("  ·  $n", color = C.Muted, style = MaterialTheme.typography.labelMedium)
    }
}

/** How a file plays, as a coloured badge: words first, the colour only backs them up. */
private data class Badge(val text: String, val fg: Color, val bg: Color)

private fun badgeFor(s: StreamInfo): Badge = when {
    s.cached -> Badge("⚡ جاهز", Color(0xFF7BE39B), Color(0xFF7BE39B).copy(alpha = 0.14f))
    s.isTorrent && (s.seeders ?: 0) >= 10 -> Badge("تورنت · ${s.seeders} مشارك", Color(0xFF8CC8FF), Color(0xFF8CC8FF).copy(alpha = 0.14f))
    s.isTorrent -> Badge("تورنت بطيء · ${s.seeders ?: 0}", Color(0xFFF2C46B), Color(0xFFF2C46B).copy(alpha = 0.14f))
    s.uncached -> Badge("⏳ يتجهّز أول", Color(0xFFF2C46B), Color(0xFFF2C46B).copy(alpha = 0.14f))
    else -> Badge("رابط مباشر", C.Paper.copy(alpha = 0.85f), Color.White.copy(alpha = 0.08f))
}

@Composable
private fun SourceCard(s: StreamInfo, facts: com.fivebroz.android.player.Facts, top: Boolean, fr: FocusRequester?, chosen: Boolean, select: Boolean, onDetails: () -> Unit, onClick: () -> Unit) {
    val b = badgeFor(s)
    val shape = RoundedCornerShape(16.dp)
    Focusable(onClick, Modifier.fillMaxWidth(), shape, lift = 1.015f, focusRequester = fr, ring = false, onLongClick = onDetails) { f ->
        Row(
            Modifier.fillMaxWidth()
                .background(if (f) C.Ink600 else C.Ink800, shape)
                .border(if (chosen || top) 1.5.dp else 1.dp, if (chosen) C.Paper else if (top) C.Gold.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.07f), shape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // download: the pick, as a filled circle
            if (select) {
                Box(
                    Modifier.size(20.dp).border(2.dp, if (chosen) C.Paper else Color.White.copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { if (chosen) Box(Modifier.size(10.dp).background(C.Paper, CircleShape)) }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.quality, color = C.Paper, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (s.hdr) Text("  HDR", color = C.Gold, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    if (s.size != null) Text("  ·  \u2066${s.size}\u2069", color = C.Paper.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                }
                Text(
                    s.stream.filename ?: s.stream.title.lineSequence().firstOrNull() ?: s.stream.name,
                    color = C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                FactChips(facts)
                if (top && s.stream.source.isNotBlank()) Text(s.stream.source, color = C.Gold.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                b.text, Modifier.background(b.bg, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
                color = b.fg, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            )
        }
    }
}

/**
 * What the file carries, in small chips: the sound's languages (Arabic dubbing first and plain),
 * subtitles inside it, where it was taken from (a cinema recording warned), the sound, a heavy codec,
 * a whole-season pack. Only what the addon says; nothing guessed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactChips(f: com.fivebroz.android.player.Facts) {
    val green = Color(0xFF7BE39B)
    val red = Color(0xFFFF8A8D)
    val chips = buildList<Pair<String, Color>> {
        if (f.arabicDub) add("🇸🇦 مدبلج عربي" to green)
        else if (f.arabicAudio) add("🇸🇦 صوت عربي" to green)
        else if (f.arabicSubs) add("ترجمة عربية" to C.Paper)
        f.audio.filter { it != "ara" }.take(3).forEach { add("${flagOf(it)} ${langName(it)}" to C.Paper) }
        if (f.audio.isEmpty()) add("اللغة غير مذكورة" to C.Muted)
        if (f.multiAudio && f.audio.size < 2) add("أكثر من صوت" to C.Paper)
        when (f.subs) { "multi" -> add("ترجمة مدمجة بلغات" to C.Paper); "eng" -> add("ترجمة إنجليزية مدمجة" to C.Paper) }
        if (f.cam) add("⚠️ مصوّرة من السينما" to red) else f.origin?.let { add(it to C.Muted) }
        f.sound?.let { add(it to C.Muted) }
        if (f.codec == "HEVC" || f.codec == "AV1") add(f.codec to C.Muted)
        if (f.pack) add("حزمة كاملة" to C.Muted)
    }
    if (chips.isEmpty()) return
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        chips.forEach { (t, c) ->
            Text(
                t, Modifier.background(c.copy(alpha = 0.10f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                color = c, style = MaterialTheme.typography.labelSmall, maxLines = 1,
            )
        }
    }
}
