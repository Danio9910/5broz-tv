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
    @Synchronized
    fun estimate(subStarts: LongArray, allowEar: Boolean): Fit? {
        if (subStarts.isEmpty()) return null
        if (file.size >= 8) return fit(file, subStarts, 200, 0.45f)?.let { refine(it, file, subStarts, "file") }
        if (allowEar && ear.size >= 30) fit(ear, subStarts, 300, 0.28f, needPeak = 1.6f)?.let { return Fit(it.first / 1000f, 1.0, "ear", it.second, ear.size) }
        return null
    }

    /** The film's position, kept fresh by the screen (the sound runs on another thread). */
    @Volatile var posMs = 0L

    /** Vote: every (event, line) pair within two minutes votes for the slide between them. */
    private fun fit(ev: List<Long>, subs: LongArray, bin: Int, minAgree: Float, needPeak: Float = 1f): Pair<Long, Float>? {
        val votes = HashMap<Long, Int>()
        for (e in ev) {
            // each event votes once per bin
            val seen = HashSet<Long>()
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
        val agree = (votes[best.key] ?: 0).toFloat() / ev.size
        if (agree < minAgree) return null
        if (second > 0 && best.value.toFloat() / second < needPeak) return null
        return (best.key * bin + bin / 2) to agree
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
        private var baseMs = 0L
        private var frames = 0L
        private var acc = 0.0
        private var accN = 0
        private var prev = 0.0
        private var floor = 1e9
        private var loud = 0
        private var quiet = 0

        override fun flush(sampleRateHz: Int, channelCount: Int, enc: Int) {
            rate = sampleRateHz; channels = channelCount; encoding = enc
            baseMs = -1; frames = 0; acc = 0.0; accN = 0; loud = 0; quiet = 0; floor = 1e9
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
                // a gentle high-pass keeps rumble and bass out of it
                val hp = v - 0.95 * prev
                prev = v
                acc += hp * hp
                accN++
                frames++
                if (accN >= step) {
                    val rms = sqrt(acc / accN)
                    acc = 0.0; accN = 0
                    floor = if (rms < floor) rms else floor * 1.002 // drifts up slowly, falls fast
                    val speaking = rms > floor * 3.2 && rms > 0.004
                    if (speaking) {
                        loud++
                        if (loud == 4 && quiet >= 6) speechAt(baseMs + frames * 1000 / rate - 200) // 200 ms of voice after 300 ms of quiet
                        if (loud >= 4) quiet = 0
                    } else {
                        quiet++
                        if (quiet >= 2) loud = 0
                    }
                }
            }
        }
    })
}
