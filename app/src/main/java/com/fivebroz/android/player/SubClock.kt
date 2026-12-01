package com.fivebroz.android.player

import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView

/**
 * Draws the chosen subtitles ourselves, from the film's clock plus the person's offset, so
 * moving them earlier or later is instant: nothing reloads, the picture never stops.
 */
class SubClock(private val view: SubtitleView) {
    private companion object { const val SECOND = '\u0001' }
    private class Line(val start: Long, val end: Long, val text: String)

    private var lines: List<Line> = emptyList()
    private var shown: List<Line> = emptyList()
    private var said = false
    var url: String? = null
        private set

    /** Frame-rate stretch (a subtitle timed for 25 fps on a 23.976 film drifts; this undoes it). */
    var scale = 1.0

    val hasLines: Boolean get() = lines.isNotEmpty()

    data class Pick(val text: String, val startMs: Long)

    /** The lines around now (a few before, a few after) and which one is current, for picking by ear. */
    fun around(positionMs: Long, offsetSec: Float, before: Int = 2, after: Int = 3): Pair<List<Pick>, Int> {
        if (lines.isEmpty()) return emptyList<Pick>() to -1
        val t = ((positionMs - offsetSec * 1000) / scale).toLong()
        val i = lines.indexOfLast { it.start <= t }.coerceAtLeast(0)
        val from = (i - before).coerceAtLeast(0)
        val to = (i + after).coerceAtMost(lines.lastIndex)
        return lines.subList(from, to + 1).map { Pick(it.text.replace(SECOND, '\n'), it.start) } to (i - from)
    }

    /** When each line starts (ms, as written in the file), for automatic timing. */
    fun starts(): LongArray = LongArray(lines.size) { lines[it].start }

    /** Every line, and which one is current, for picking by ear from the whole subtitle. */
    fun all(positionMs: Long, offsetSec: Float): Pair<List<Pick>, Int> {
        if (lines.isEmpty()) return emptyList<Pick>() to -1
        val t = ((positionMs - offsetSec * 1000) / scale).toLong()
        return lines.map { Pick(it.text.replace(SECOND, '\n'), it.start) } to lines.indexOfLast { it.start <= t }.coerceAtLeast(0)
    }

    /** Every line already said by [positionMs] (for "what happened so far"). */
    fun until(positionMs: Long, offsetSec: Float): List<String> {
        val t = ((positionMs - offsetSec * 1000) / scale).toLong()
        return lines.filter { it.end <= t }.map { it.text.substringBefore(SECOND) }
    }

    /** The words on screen right now (for "share this scene"). */
    val currentText: String get() = shown.joinToString("\n") { it.text.replace(SECOND, '\n') }

    fun set(url: String?, vtt: String?) {
        this.url = url
        lines = vtt?.let(::parse) ?: emptyList()
        android.util.Log.i("5broz", "subclock lines=${lines.size} first=${lines.firstOrNull()?.start} url=${url?.takeLast(40)}")
        shown = emptyList()
        view.setCues(emptyList())
    }

    /** New text for the same subtitle (lines added while watching); nothing else resets. */
    fun update(vtt: String) {
        lines = parse(vtt)
        shown = emptyList()
    }

    /** [offsetSec] > 0 shows each line later, < 0 earlier. */
    /** A line to show while nothing is said (so a change of look can be seen at once). */
    var sample: String? = null
        set(v) { field = v; shown = listOf(Line(-1, -1, "")) } // draw again

    /** Draw again with the same lines (after a change of look). */
    fun redraw() { shown = listOf(Line(-1, -1, "")) }

    fun render(positionMs: Long, offsetSec: Float) {
        val t = ((positionMs - offsetSec * 1000) / scale).toLong()
        val now = if (lines.isEmpty()) emptyList() else lines.filter { t >= it.start && t < it.end }
        if (now == shown) return
        shown = now
        val s = sample
        if (now.isEmpty() && s != null) { view.setCues(listOf(Cue.Builder().setText(styled(s)).build())); return }
        if (now.isNotEmpty() && !said) { said = true; android.util.Log.i("5broz", "subclock showing at ${positionMs}ms: ${now.first().text.take(60)}") }
        view.setCues(now.map { Cue.Builder().setText(styled(it.text)).build() })
    }

    /** The second language a little smaller under the first. */
    private fun styled(t: String): CharSequence {
        val k = t.indexOf(SECOND)
        if (k < 0) return t
        val b = android.text.SpannableStringBuilder(t.substring(0, k)).append('\n')
        val from = b.length
        b.append(t.substring(k + 1))
        b.setSpan(android.text.style.RelativeSizeSpan(0.72f), from, b.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return b
    }

    private fun parse(vtt: String): List<Line> {
        val out = ArrayList<Line>()
        val blocks = vtt.replace("\r", "").split(Regex("\n{2,}"))
        val time = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""")
        for (b in blocks) {
            val rows = b.trim().split('\n')
            val i = rows.indexOfFirst { time.containsMatchIn(it) }
            if (i < 0) continue
            val m = time.find(rows[i]) ?: continue
            val g = m.groupValues
            fun ms(h: String, mi: String, s: String, f: String) =
                ((h.toLongOrNull() ?: 0) * 3600 + mi.toLong() * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').take(3).toLong()
            val text = rows.drop(i + 1).joinToString("\n")
                // the second language (laid under the first by the server, in <i>) stays marked
                .replace(Regex("\n<i>(?=[^\n]*</i>\\s*$)"), SECOND.toString())
                .replace(Regex("<[^>]+>"), "")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
                .trim()
            if (text.isEmpty()) continue
            out += Line(ms(g[1], g[2], g[3], g[4]), ms(g[5], g[6], g[7], g[8]), text)
        }
        return out.sortedBy { it.start }
    }
}
