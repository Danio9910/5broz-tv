package com.fivebroz.android.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Times the chosen subtitles by themselves, while the film plays, from one of two clocks:
 *  - "file": the film's own subtitle track (English, usually), which is timed for this exact
 *    file. A second, silent text renderer reads its cue times as playback goes; nothing extra
 *    is downloaded.
 *  - "ear": when the file has none, the moments speech starts in the sound (a simple voice
 *    detector on the audio as it is played).
 * Either way the subtitle's line starts are slid against those moments until most fall
 * together; that slide is the offset (and over a long stretch, the speed).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AutoSync {
    private val file = ArrayList<Long>()
    private val ear = ArrayList<Long>()

    @Synchronized fun fileCue(ms: Long) { if (ms >= 0 && (file.isEmpty() || abs(ms - file.last()) > 300)) file.add(ms) }
    @Synchronized fun speechAt(ms: Long) { if (ms >= 0 && (ear.isEmpty() || abs(ms - ear.last()) > 400)) ear.add(ms) }
    @Synchronized fun reset() { file.clear(); ear.clear() }

    val fileCount: Int @Synchronized get() = file.size
    val earCount: Int @Synchronized get() = ear.size

    class Fit(val offsetSec: Float, val scale: Double, val kind: String, val agree: Float, val events: Int)

    /** The best slide of [subStarts] (ms in the subtitle file) onto the film, or null if unsure. */
    /** The last vote, accepted or not, for the log. */
    @Volatile var lastVote = ""

    @Synchronized
    fun estimate(subStarts: LongArray, allowEar: Boolean): Fit? {
        if (subStarts.isEmpty()) return null
        if (file.size >= 8) {
            val v = vote(file, subStarts, 200) ?: return null
            lastVote = "file ${v.offsetMs}ms agree=${"%.2f".format(v.agree)} peak=${"%.1f".format(v.peak)}"
            return if (v.agree >= 0.45f) refine(v.offsetMs to v.agree, file, subStarts, "file") else null
        }
        if (!allowEar || ear.size < 12) return null
        val v = vote(ear, subStarts, 300) ?: return null
        lastVote = "ear ${v.offsetMs}ms agree=${"%.2f".format(v.agree)} peak=${"%.1f".format(v.peak)}"
        if (ear.size >= 25 && v.agree >= 0.3f && v.peak >= 1.6f) return Fit(v.offsetMs / 1000f, 1.0, "ear", v.agree, ear.size)
        return null
    }

    /** The film's position, kept fresh by the screen (the sound runs on another thread). */
    @Volatile var posMs = 0L

    private class Vote(val offsetMs: Long, val agree: Float, val peak: Float)

    /** Vote: every (event, line) pair within two minutes votes for the slide between them. */
    private fun vote(ev: List<Long>, subs: LongArray, bin: Int): Vote? {
        val votes = HashMap<Long, Int>()
        for (e in ev) {
            val seen = HashSet<Long>() // each event votes once per bin
            for (a in subs) {
                val d = e - a
                if (d < -120_000) break
                if (d > 120_000) continue
                val b = Math.floorDiv(d, bin.toLong())
                if (seen.add(b)) votes[b] = (votes[b] ?: 0) + 1
            }
        }
        if (votes.isEmpty()) return null
        // smooth over neighbours, so a slide halfway between two bins isn't split
        val sm = votes.keys.associateWith { (votes[it - 1] ?: 0) + (votes[it] ?: 0) + (votes[it + 1] ?: 0) }
        val best = sm.maxByOrNull { it.value } ?: return null
        val second = sm.filterKeys { abs(it - best.key) > 3 }.values.maxOrNull() ?: 0
        // centre of mass of the three bins
        val l = votes[best.key - 1] ?: 0
        val c = votes[best.key] ?: 0
        val r = votes[best.key + 1] ?: 0
        val centre = best.key * bin + bin / 2 + if (l + c + r > 0) (r - l) * bin / (l + c + r) else 0
        return Vote(centre, best.value.toFloat() / ev.size, if (second == 0) 9f else best.value.toFloat() / second)
    }

    /** With the film's own track over ten minutes or more: fit the speed too (frame-rate drift). */
    private fun refine(first: Pair<Long, Float>, ev: List<Long>, subs: LongArray, kind: String): Fit {
        val d0 = first.first
        val pairs = ArrayList<Pair<Double, Double>>()
        for (e in ev) {
            var bestA = -1L
            var bestErr = Long.MAX_VALUE
            for (a in subs) {
                val err = abs(e - (a + d0))
                if (err < bestErr) { bestErr = err; bestA = a }
            }
            if (bestErr < 700) pairs += bestA.toDouble() to e.toDouble()
        }
        if (pairs.size >= 30 && pairs.last().first - pairs.first().first > 600_000) {
            val n = pairs.size
            val mx = pairs.sumOf { it.first } / n
            val my = pairs.sumOf { it.second } / n
            val k = pairs.sumOf { (it.first - mx) * (it.second - my) } / pairs.sumOf { (it.first - mx) * (it.first - mx) }
            if (k in 0.94..1.06 && abs(k - 1) > 0.002) {
                return Fit(((my - k * mx) / 1000).toFloat(), k, kind, first.second, ev.size)
            }
        }
        return Fit(d0 / 1000f, 1.0, kind, first.second, ev.size)
    }

    /**
     * The voice detector: reads the sound as it is played, in 50 ms steps, and notes where
     * speech starts after a pause. Time is counted in samples from the moment the sound
     * (re)starts, which is the film's position then.
     */
    fun audioTap(): AudioProcessor = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
        private var rate = 0
        private var channels = 0
        private var encoding = C.ENCODING_INVALID
        private var baseMs = -1L
        private var frames = 0L
        private var acc = 0.0
        private var accN = 0
        // band-pass around the voice (about 300 Hz to 3 kHz), so bass and cymbals count less
        private var b0 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
        private var floorDb = Double.NaN
        private var loud = 0
        private var quiet = 0

        override fun flush(sampleRateHz: Int, channelCount: Int, enc: Int) {
            rate = sampleRateHz; channels = channelCount; encoding = enc
            baseMs = -1; frames = 0; acc = 0.0; accN = 0; loud = 0; quiet = 0
            x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0
            if (rate > 0) {
                val w = 2 * Math.PI * 1000.0 / rate
                val alpha = Math.sin(w) / (2 * 0.6)
                val a0 = 1 + alpha
                b0 = alpha / a0; b2 = -alpha / a0
                a1 = -2 * Math.cos(w) / a0; a2 = (1 - alpha) / a0
            }
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            if (rate == 0 || channels == 0) return
            if (baseMs < 0) baseMs = posMs
            val b = buffer.duplicate().order(ByteOrder.nativeOrder())
            val step = rate / 20 // 50 ms
            while (true) {
                val v: Double = when (encoding) {
                    C.ENCODING_PCM_16BIT -> { if (b.remaining() < 2 * channels) break; var s = 0.0; repeat(channels) { s += b.short / 32768.0 }; s / channels }
                    C.ENCODING_PCM_FLOAT -> { if (b.remaining() < 4 * channels) break; var s = 0.0; repeat(channels) { s += b.float }; s / channels }
                    else -> return
                }
                val y = b0 * v + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1; x1 = v; y2 = y1; y1 = y
                acc += y * y
                accN++
                frames++
                if (accN >= step) {
                    val db = 10 * Math.log10(acc / accN + 1e-12)
                    acc = 0.0; accN = 0
                    // the floor sinks quickly to quiet moments and rises slowly with steady noise
                    floorDb = if (floorDb.isNaN()) db else if (db < floorDb) floorDb + (db - floorDb) * 0.3 else floorDb + (db - floorDb) * 0.01
                    val speaking = db > floorDb + 7 && db > -55
                    if (speaking) {
                        loud++
                        // 150 ms of voice after at least 250 ms without
                        if (loud == 3 && quiet >= 5) speechAt(baseMs + frames * 1000 / rate - 150)
                        if (loud >= 3) quiet = 0
                    } else {
                        quiet++
                        if (quiet >= 2) loud = 0
                    }
                }
            }
        }
    })
}
