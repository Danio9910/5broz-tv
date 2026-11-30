package com.fivebroz.android.player

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.LinkedBlockingDeque
import kotlin.math.abs

/**
 * Small frames of the film for the scenes strip and the preview over the timeline.
 * Two sources: what was on screen while you watched (a copy every 20 s, free), and frames
 * read from the stream itself for the parts not watched yet (one at a time, in the
 * background, only while the film has plenty buffered so playback never waits for them).
 */
class Thumbs {
    /** Frames by position (ms, snapped to [GRID]). Read by the UI. */
    val frames = mutableStateMapOf<Long, ImageBitmap>()
    @Volatile private var url: String? = null
    @Volatile private var headers: Map<String, String> = emptyMap()
    private val queue = LinkedBlockingDeque<Pair<String, Long>>()
    private val asked = HashSet<Long>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var worker: Thread? = null
    private var lastCopy = 0L

    companion object {
        const val GRID = 10_000L
        private const val W = 320
        fun snap(ms: Long) = (ms + GRID / 2) / GRID * GRID
    }

    /** A new file is playing: forget the old frames. */
    fun reset(newUrl: String?, h: Map<String, String>) {
        if (newUrl == url) return
        url = newUrl
        headers = h
        queue.clear()
        synchronized(asked) { asked.clear() }
        frames.clear()
    }

    /** The frame nearest [ms], if one is within [within] ms. */
    fun near(ms: Long, within: Long): ImageBitmap? {
        var best: Long? = null
        for (k in frames.keys) if (abs(k - ms) <= within && (best == null || abs(k - ms) < abs(best - ms))) best = k
        return best?.let { frames[it] }
    }

    /** Ask for the frame at [ms]; [first] puts it ahead of the background ones. */
    fun request(ms: Long, first: Boolean = false) {
        val u = url ?: return
        val k = snap(ms)
        if (frames.containsKey(k)) return
        synchronized(asked) { if (!asked.add(k) && !first) return }
        if (first) queue.offerFirst(u to k) else queue.offerLast(u to k)
        startWorker()
    }

    /** Copy what is on screen now (cheap; at most every 20 s unless [force]). */
    fun copyScreen(s: SurfaceView?, posMs: Long, force: Boolean = false) {
        if (s == null || !s.holder.surface.isValid || s.width == 0 || s.height == 0) return
        val now = System.currentTimeMillis()
        if (!force && now - lastCopy < 20_000) return
        lastCopy = now
        val k = snap(posMs)
        val h = (W * s.height / s.width.toFloat()).toInt().coerceIn(90, 320)
        val bmp = Bitmap.createBitmap(W, h, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(s, bmp, { r -> if (r == PixelCopy.SUCCESS) frames[k] = bmp.asImageBitmap() }, main)
        }
    }

    /** The picture on screen right now at full size, for finding faces. */
    fun grabScreen(s: SurfaceView?, done: (Bitmap?) -> Unit) {
        if (s == null || !s.holder.surface.isValid || s.width == 0 || s.height == 0) { done(null); return }
        val w = minOf(s.width, 1280)
        val h = (w * s.height / s.width.toFloat()).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(s, bmp, { r -> done(if (r == PixelCopy.SUCCESS) bmp else null) }, main)
        }.onFailure { done(null) }
    }

    private fun startWorker() {
        if (worker?.isAlive == true) return
        worker = Thread({
            while (true) {
                val (u, k) = queue.pollFirst(30, java.util.concurrent.TimeUnit.SECONDS) ?: break
                if (u != url || frames.containsKey(k)) continue
                val bmp = readFrame(u, k) ?: continue
                main.post { if (u == url) frames[k] = bmp.asImageBitmap() }
            }
        }, "5broz-thumbs").apply { priority = Thread.MIN_PRIORITY; isDaemon = true; start() }
    }

    private fun readFrame(u: String, ms: Long): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(u, headers)
            val b = r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, W, W * 9 / 16)
            b
        } catch (t: Throwable) {
            Log.w("5broz", "thumb at ${ms / 1000}s failed: $t")
            null
        } finally {
            runCatching { r.release() }
        }
    }
}
