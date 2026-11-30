package com.fivebroz.android.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Detail
import com.fivebroz.android.data.Episode
import com.fivebroz.android.data.Net
import com.fivebroz.android.player.PlayArgs
import com.fivebroz.android.player.PlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "وش صار قبل؟": back to a series after a week or more, the episode you're about to watch is
 * preceded by three plain sentences of what happened before it. Null when not worth showing.
 */
@Composable
fun rememberRecap(d: Detail, next: Episode?): String? {
    var text by remember(d.base.id, next?.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(d.base.id, next?.id) {
        if (next == null || (next.season <= 1 && next.episode <= 1)) return@LaunchedEffect
        val last = Db.lastWatchedAt(d.base.id) ?: return@LaunchedEffect
        if (System.currentTimeMillis() - last < 7L * 86_400_000) return@LaunchedEffect
        text = Api.recap(d.base.type, d.base.id, next.season, next.episode)
    }
    return text
}

@Composable
fun RecapCard(text: String, next: Episode?, g: Dp) {
    Column(
        Modifier.padding(horizontal = g, vertical = 10.dp).widthIn(max = 760.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.07f)).border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("وش صار قبل؟", style = MaterialTheme.typography.titleMedium)
        Text(text, color = C.Paper.copy(alpha = 0.86f), style = MaterialTheme.typography.bodyLarge)
        next?.let { Text("قبل الموسم ${it.season}، الحلقة ${it.episode}", color = C.Muted, style = MaterialTheme.typography.labelMedium) }
    }
}

/**
 * "دوّر بالجملة": a line typed into search that belongs to a film or episode. One card above
 * the results, with the line and "شغّل من اللقطة", which finds the moment in the English
 * subtitles and starts there.
 */
@Composable
fun QuoteCard(q: Api.Quote, g: Dp, onOpen: (com.fivebroz.android.data.Preview) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var finding by remember(q) { mutableStateOf(false) }
    var note by remember(q) { mutableStateOf<String?>(null) }
    Row(
        Modifier.padding(horizontal = g, vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.07f)).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(120.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
            Img(q.item.background ?: q.item.poster, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("هذي الجملة من", color = C.Muted, style = MaterialTheme.typography.labelMedium)
            Text(q.item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (q.season != null && q.episode != null) Text("الموسم ${q.season}، الحلقة ${q.episode}", color = C.Paper.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
            q.line?.let {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                    Text("“$it”", Modifier.fillMaxWidth(), color = C.Paper.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 6.dp)) {
                GoldButton(if (finding) "ندوّر على اللقطة…" else "شغّل من اللقطة", {
                    if (finding) return@GoldButton
                    finding = true
                    note = null
                    scope.launch {
                        val ok = runCatching { playAtLine(ctx, q) }.getOrDefault(false)
                        finding = false
                        if (!ok) note = "ما لقينا اللقطة بالضبط، افتح الصفحة وشغّله."
                    }
                }, icon = Icons.Play)
                Text(
                    "افتح صفحته",
                    Modifier.clip(RoundedCornerShape(50)).clickable { onOpen(q.item) }.padding(horizontal = 6.dp, vertical = 6.dp),
                    color = C.Paper.copy(alpha = 0.65f),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            note?.let { Text(it, color = C.Muted, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

/** Find where the line is said (English subtitles of that film/episode) and start there. */
private suspend fun playAtLine(ctx: Context, q: Api.Quote): Boolean {
    val d = Api.detail(q.item.type, q.item.id) ?: return false
    val ep = if (d.base.type == "series") d.episodes.firstOrNull { it.season == q.season && it.episode == q.episode } else null
    if (d.base.type == "series" && ep == null) return false
    val videoId = ep?.id ?: d.base.id
    if (!videoId.startsWith("tt")) return false
    val line = q.line ?: return false
    val subs = Api.subtitles(d.base.type, videoId).filter { it.lang.lowercase().startsWith("en") }.take(3)
    var at: Long? = null
    for (s in subs) {
        val text = withContext(Dispatchers.IO) { runCatching { Net.get(s.url) }.getOrNull() } ?: continue
        at = findLine(text, line)
        if (at != null) break
    }
    val start = at ?: return false
    PlayerActivity.start(
        ctx,
        PlayArgs(
            type = d.base.type,
            metaId = d.base.id,
            name = d.base.name,
            poster = d.base.poster,
            videoId = videoId,
            label = ep?.let { "م${it.season} · ح${it.episode}" } ?: "",
            startSec = (start / 1000 - 4).coerceAtLeast(0),
        ),
    )
    return true
}

private fun words(s: String) = s.lowercase().replace(Regex("<[^>]+>"), " ").split(Regex("[^\\p{L}\\p{N}']+")).filter { it.length > 1 }

/** Start (ms) of the cue that best holds [line] (with the next cue, for lines split in two). */
internal fun findLine(srtOrVtt: String, line: String): Long? {
    val want = words(line).toSet()
    if (want.size < 2) return null
    val time = Regex("(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->")
    val cues = ArrayList<Pair<Long, String>>()
    srtOrVtt.replace("\r", "").split(Regex("\n\\s*\n")).forEach { block ->
        val m = time.find(block) ?: return@forEach
        val (h, mi, se, ms) = m.destructured
        val t = h.toLong() * 3_600_000 + mi.toLong() * 60_000 + se.toLong() * 1000 + ms.toLong()
        val body = block.substring(m.range.last + 1).substringAfter('\n', "")
        cues += t to body
    }
    var best: Pair<Long, Double>? = null
    for (i in cues.indices) {
        val have = (words(cues[i].second) + (cues.getOrNull(i + 1)?.second?.let(::words) ?: emptyList())).toSet()
        val score = want.count { it in have }.toDouble() / want.size
        if (best == null || score > best.second) best = cues[i].first to score
    }
    return best?.takeIf { it.second >= 0.6 }?.first
}
