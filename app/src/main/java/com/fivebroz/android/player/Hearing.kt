package com.fivebroz.android.player

import android.content.Context
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.fivebroz.android.data.Api
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingDeque

/**
 * Subtitles for a film that has none anywhere: a second, silent player reads the film's sound
 * a few minutes ahead of where you are, a minute at a time; each minute goes to the server, which
 * writes down what is said (Whisper) and puts it into Arabic (DeepSeek). The lines arrive before
 * the scene does.
 *
 * The silent player decodes as fast as it can (its "speaker" swallows the sound at once), so every
 * format the real player can play works here too, AC3 and DTS included.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class Hearing(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val url: String,
    private val dataSource: DataSource.Factory,
    private val audioLanguage: String?,
    /** Where the person is in the film now (ms). */
    private val nowMs: () -> Long,
    /** All lines so far, in order, whenever more arrive. */
    private val onLines: (List<Triple<Long, Long, String>>) -> Unit,
    private val onNote: (String) -> Unit,
) {
    private class Chunk(val startMs: Long, val pcm: ShortArray, val n: Int)

    private val queue = LinkedBlockingDeque<Chunk>()
    private var player: ExoPlayer? = null
    private var uploader: Job? = null
    private var watcher: Job? = null
    private val lines = java.util.TreeMap<Long, Triple<Long, Long, String>>()
    @Volatile private var lang: String? = null
    /** Heard up to here (ms, film time); new reading starts here. */
    @Volatile var doneUntilMs = 0L
        private set
    @Volatile private var readFromMs = 0L
    val running: Boolean get() = player != null

    /** Lines already saved from an earlier viewing. */
    fun seed(existing: List<Triple<Long, Long, String>>) {
        existing.forEach { lines[it.first] = it }
    }

    fun start(fromMs: Long) {
        stop()
        // skip what was already heard
        val covered = lines.values.lastOrNull { it.first <= fromMs + 60_000 }?.let { last -> if (last.second > fromMs) last.second else null }
        readFromMs = maxOf(0L, (covered ?: fromMs) - 1000)
        doneUntilMs = readFromMs
        sinkAt = readFromMs
        Log.i("5broz", "hearing start at ${readFromMs}ms (asked $fromMs)")
        queue.clear()
        val sink = CaptureSink()
        val p = ExoPlayer.Builder(ctx)
            .setRenderersFactory(
                object : DefaultRenderersFactory(ctx) {
                    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink = sink
                }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER).setEnableDecoderFallback(true),
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .build()
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .apply { audioLanguage?.let { setPreferredAudioLanguage(it) } }
            .build()
        p.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.w("5broz", "hearing player error: ${error.errorCodeName} ${error.message}")
                onNote("ما قدرنا نقرأ صوت هالنسخة")
            }
        })
        p.setMediaItem(MediaItem.fromUri(url))
        p.seekTo(readFromMs)
        p.volume = 0f
        p.prepare()
        p.playWhenReady = true
        player = p
        uploader = scope.launch { upload() }
        // If the person jumps far ahead (or back before what is done), read from there instead.
        watcher = scope.launch {
            while (isActive) {
                delay(3000)
                val now = nowMs()
                val behind = now < readFromMs - 5_000
                val gap = now > doneUntilMs + 90_000 && now > sinkAt + 90_000
                if ((behind && lines.subMap(now - 10_000, now + 60_000).isEmpty()) || gap) {
                    Log.i("5broz", "hearing: jump to $now (read from $readFromMs, done $doneUntilMs)")
                    start(now)
                    return@launch
                }
            }
        }
    }

    fun stop() {
        watcher?.cancel(); watcher = null
        uploader?.cancel(); uploader = null
        player?.release(); player = null
        queue.clear()
    }

    @Volatile private var sinkAt = 0L

    private suspend fun upload() {
        var failures = 0
        while (scope.isActive) {
            val c = withContext(Dispatchers.IO) { queue.pollFirst(1, java.util.concurrent.TimeUnit.SECONDS) } ?: continue
            val wav = wav(c.pcm, c.n)
            val heard = Api.hear(wav, c.startMs / 1000.0, lang)
            when {
                heard == null -> {
                    failures++
                    if (failures >= 3) { onNote("الترجمة من الصوت ما تشتغل الحين — جرّب بعدين"); return }
                    queue.offerFirst(c); delay(4000)
                }
                heard.retryAfterSec > 0 -> {
                    onNote("ننتظر شوي… (حد الاستخدام)")
                    queue.offerFirst(c); delay(heard.retryAfterSec * 1000L)
                }
                else -> {
                    failures = 0
                    if (lang == null && heard.lang.isNotBlank()) lang = langCode(heard.lang)
                    heard.cues.forEach { lines[it.first] = it }
                    doneUntilMs = maxOf(doneUntilMs, c.startMs + c.n * 1000L / RATE)
                    Log.i("5broz", "hearing: ${c.startMs / 1000}s +${c.n / RATE}s → ${heard.cues.size} lines (${heard.lang}) first=${heard.cues.firstOrNull()?.third?.take(50)}")
                    onLines(lines.values.toList())
                }
            }
        }
    }

    private fun langCode(name: String): String? = when (name.lowercase()) {
        "english", "en" -> "en"; "french", "fr" -> "fr"; "spanish", "es" -> "es"; "german", "de" -> "de"
        "italian", "it" -> "it"; "japanese", "ja" -> "ja"; "korean", "ko" -> "ko"; "turkish", "tr" -> "tr"
        "hindi", "hi" -> "hi"; "russian", "ru" -> "ru"; "chinese", "zh" -> "zh"; "portuguese", "pt" -> "pt"
        "arabic", "ar" -> "ar"; "persian", "fa" -> "fa"; "urdu", "ur" -> "ur"
        else -> null
    }

    private fun wav(pcm: ShortArray, n: Int): ByteArray {
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(n * 2)
        for (i in 0 until n) b.putShort(pcm[i])
        return b.array()
    }

    /**
     * The silent player's "speaker": takes the decoded sound at once, folds it to 16 kHz mono, and
     * cuts it into minutes. It holds back (so decoding pauses) when the server is behind or when
     * it is far enough ahead of the person.
     */
    private inner class CaptureSink : AudioSink {
        private var rate = 0
        private var channels = 0
        private var encoding = C.ENCODING_INVALID
        private var streamOffsetUs = 0L
        private var baseUs = C.TIME_UNSET // renderer time of the first sample since the last flush
        private var frames = 0L
        private var ended = false
        private var params = PlaybackParameters.DEFAULT

        private var buf = ShortArray(RATE * 60)
        private var n = 0
        private var chunkStartMs = -1L
        private var first = true
        private var acc = 0.0
        private var accN = 0
        private var phase = 0L

        override fun setListener(listener: AudioSink.Listener) {}
        override fun supportsFormat(format: Format) = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED
        override fun getFormatSupport(format: Format): Int =
            if (MimeTypes.AUDIO_RAW == format.sampleMimeType && (format.pcmEncoding == C.ENCODING_PCM_16BIT || format.pcmEncoding == C.ENCODING_PCM_FLOAT)) {
                AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            } else AudioSink.SINK_FORMAT_UNSUPPORTED

        override fun getCurrentPositionUs(sourceEnded: Boolean): Long =
            if (baseUs == C.TIME_UNSET || rate == 0) AudioSink.CURRENT_POSITION_NOT_SET else baseUs + frames * 1_000_000L / rate

        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            rate = inputFormat.sampleRate
            channels = inputFormat.channelCount
            encoding = inputFormat.pcmEncoding
        }

        override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) { streamOffsetUs = outputStreamOffsetUs }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            if (baseUs == C.TIME_UNSET) {
                baseUs = presentationTimeUs
                // if the player never told us its time offset, the first sound is where we asked it to start
                if (streamOffsetUs == 0L && presentationTimeUs > 100_000_000_000L) streamOffsetUs = presentationTimeUs - readFromMs * 1000
                Log.i("5broz", "hearing: first sound at ${(presentationTimeUs - streamOffsetUs) / 1000}ms (${rate} Hz x$channels)")
            }
            val mediaMs = ((baseUs - streamOffsetUs) / 1000 + frames * 1000 / maxOf(rate, 1))
            sinkAt = mediaMs
            // hold back: the server has two minutes waiting, or we are six minutes ahead of the person
            if (queue.size >= 2 || mediaMs > nowMs() + 6 * 60_000) return false
            if (chunkStartMs < 0) chunkStartMs = mediaMs
            val b = buffer.order(ByteOrder.nativeOrder())
            val bytesPerFrame = channels * if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
            val count = b.remaining() / bytesPerFrame
            for (i in 0 until count) {
                var s = 0.0
                if (encoding == C.ENCODING_PCM_FLOAT) repeat(channels) { s += b.float } else repeat(channels) { s += b.short / 32768.0 }
                acc += s / channels
                accN++
                phase += RATE
                if (phase >= rate) {
                    phase -= rate
                    val v = (acc / accN * 32767).toInt().coerceIn(-32768, 32767)
                    acc = 0.0; accN = 0
                    buf[n++] = v.toShort()
                    // the first piece is short, so the first lines come quickly
                    val want = if (first) RATE * 20 else RATE * 60
                    if (n >= want) emit(frames + i + 1)
                }
            }
            frames += count
            return true
        }

        private fun emit(atFrame: Long) {
            if (n > RATE) queue.offer(Chunk(chunkStartMs, buf, n))
            first = false
            buf = ShortArray(RATE * 60)
            chunkStartMs = ((baseUs - streamOffsetUs) / 1000 + atFrame * 1000 / maxOf(rate, 1))
            n = 0
        }

        override fun play() {}
        override fun handleDiscontinuity() {}
        override fun playToEndOfStream() { if (n > 0) emit(frames); ended = true }
        override fun isEnded() = ended
        override fun hasPendingData() = false
        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) { params = playbackParameters }
        override fun getPlaybackParameters() = params
        override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {}
        override fun getSkipSilenceEnabled() = false
        private var attrs = AudioAttributes.DEFAULT
        override fun setAudioAttributes(audioAttributes: AudioAttributes) { attrs = audioAttributes }
        override fun getAudioAttributes(): AudioAttributes = attrs
        override fun setAudioSessionId(audioSessionId: Int) {}
        override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) {}
        override fun getAudioTrackBufferSizeUs() = 0L
        override fun enableTunnelingV21() {}
        override fun disableTunneling() {}
        override fun setVolume(volume: Float) {}
        override fun pause() {}
        override fun flush() {
            baseUs = C.TIME_UNSET; frames = 0; ended = false
            n = 0; chunkStartMs = -1; acc = 0.0; accN = 0; phase = 0
        }
        override fun reset() { flush() }
    }

    companion object { const val RATE = 16_000 }
}
