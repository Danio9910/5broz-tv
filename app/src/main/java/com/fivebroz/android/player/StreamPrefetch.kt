package com.fivebroz.android.player

import android.content.Context
import android.util.Log
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Stream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Gets a title's sources while its page is open, so pressing play doesn't
 * start with a network round-trip. Also wakes the torrent engine early.
 */
object StreamPrefetch {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class Entry(val key: String, val at: Long, val job: Deferred<List<Stream>>)
    @Volatile private var entry: Entry? = null
    // source lists for the last few titles/episodes looked at (an episode the remote rests on, a
    // tapped one): play then starts without waiting for the addons
    private val lists = object : LinkedHashMap<String, Entry>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 8
    }

    private var soon: kotlinx.coroutines.Job? = null
    /** Set at start-up: the same ranking the player uses differs a little on a TV. */
    @Volatile var isTv = false
    // hidden link -> the file's own address, resolved ahead (Real-Debrid keeps these for hours)
    private val resolved = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

    /** The address the player can open directly, if one was resolved ahead and is still fresh. */
    fun resolvedFor(url: String): String? = resolved[url]?.takeIf { System.currentTimeMillis() - it.second < 40 * 60_000 }?.first

    fun forget(url: String) { resolved.remove(url) }

    /** The source the player will try first, if it is ready at Real-Debrid: resolve it now. */
    private fun resolveAhead(list: List<Stream>, videoId: String) {
        val first = runCatching { rank(list, isTv) }.getOrNull()?.firstOrNull() ?: return
        val url = first.stream.url ?: return
        if (!first.cached || resolvedFor(url) != null) return
        scope.launch { verify(url, videoId) }
    }

    /** Sources known to land on another episode's file: never played for this one. */
    private val wrong = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun isWrong(url: String) = url in wrong

    /**
     * Resolve a hidden Real-Debrid link now and check it is this episode. True when it may be
     * played (its own address is then ready); false when it is another episode's file.
     */
    suspend fun verify(url: String, videoId: String): Boolean {
        if (url in wrong) return false
        if (resolvedFor(url) != null) return true
        val r = Api.resolve(url, videoId) ?: return true // unknown: the usual way decides
        if (r.mismatch) {
            wrong += url
            com.fivebroz.android.Problems.report("wrong_episode", videoId, "", "${r.file ?: "?"} for $videoId")
            return false
        }
        r.url?.let { resolved[url] = it to System.currentTimeMillis(); warmSpot(url, it, videoId) }
        return true
    }

    private val warmed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun warmedFor(url: String) = url in warmed || resolvedFor(url)?.let { it in warmed } == true

    /**
     * Carrying on from the middle: fetch now the bits a resume needs — the end of the file (where an
     * MKV keeps its index) and the place you stopped — so the server has them at hand and the
     * connection is already open when play is pressed.
     */
    private val hints = java.util.concurrent.ConcurrentHashMap<String, Float>()
    /** Where you stopped in a video, as a share of it (the title page knows it, from any device). */
    fun hint(videoId: String, fraction: Float) { if (fraction in 0.01f..0.95f) hints[videoId] = fraction }

    private fun warmSpot(hidden: String, file: String, videoId: String) {
        val local = com.fivebroz.android.data.Prefs.localResume(videoId)
        val frac = hints[videoId]?.toDouble() ?: local?.let { (p, d) -> if (d > 0 && p >= 30 && p < d * 0.95) p.toDouble() / d else null } ?: return
        val pos = (frac * 1000).toLong(); val dur = 1000L
        scope.launch {
            runCatching {
                val c = com.fivebroz.android.data.Net.client
                fun get(range: String, keep: Int): Long? =
                    c.newCall(okhttp3.Request.Builder().url(file).header("Range", "bytes=$range").build()).execute().use { r ->
                        val total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                        r.body?.byteStream()?.let { inp -> val buf = ByteArray(64 * 1024); var got = 0; while (got < keep) { val n = inp.read(buf); if (n < 0) break; got += n } }
                        total
                    }
                val total = get("0-1", 2) ?: return@launch
                if (file.substringAfterLast('.').lowercase().startsWith("mkv")) get("${(total - 2_000_000).coerceAtLeast(0)}-", 2_000_000)
                val at = (total * (pos.toDouble() / dur)).toLong()
                get("${(at - 1_500_000).coerceAtLeast(0)}-", 3_000_000)
                warmed += hidden; warmed += file
                Log.i("5broz", "resume spot fetched ahead for $videoId (${pos}s of ${dur}s)")
            }
        }
    }

    /** [warmList] once the remote has rested on it (scrolling past episodes asks for nothing). */
    fun warmListSoon(type: String, videoId: String, ctx: Context? = null) {
        soon?.cancel()
        val app = ctx?.applicationContext
        soon = scope.launch {
            kotlinx.coroutines.delay(700)
            warmList(type, videoId)
            // its best source is a torrent: get that one going too (peers, file list, the start of
            // the video), so play doesn't wait for the swarm. One episode at a time: the latest rest.
            if (app != null) {
                val list = runCatching { synchronized(lists) { lists["$type/$videoId"] }?.job?.await() }.getOrNull().orEmpty()
                val best = runCatching { rank(list, isTv) }.getOrNull()?.firstOrNull()
                if (best != null && best.stream.url == null && best.stream.infoHash != null) warm(app, type, videoId)
            }
        }
    }

    /** Only the source list, no torrent work: cheap enough to do for every episode the remote rests on. */
    fun warmList(type: String, videoId: String) {
        val key = "$type/$videoId"
        synchronized(lists) {
            val e = lists[key]
            if (e != null && System.currentTimeMillis() - e.at < 10 * 60_000) return
            lists[key] = Entry(key, System.currentTimeMillis(), scope.async { Api.streams(type, videoId).also { resolveAhead(it, videoId) } })
        }
    }
    @Volatile private var preloaded: String? = null

    fun warm(ctx: Context, type: String, videoId: String) {
        val key = "$type/$videoId"
        val e = entry
        if (e != null && e.key == key && System.currentTimeMillis() - e.at < 10 * 60_000) return
        val app = ctx.applicationContext
        val isTv = app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
        // the list fetched a moment ago (an episode the remote rested on) is reused, not asked again
        val had = synchronized(lists) { lists[key]?.takeIf { System.currentTimeMillis() - it.at < 10 * 60_000 } }
        val job = had?.job ?: scope.async { Api.streams(type, videoId).also { resolveAhead(it, videoId) } }
        entry = had ?: Entry(key, System.currentTimeMillis(), job)
        synchronized(lists) { lists[key] = entry!! }
        scope.launch {
            try {
                // Look up the best sources' file lists now, so play only waits for the video itself.
                // the source that worked last time for this video first, like the player does
                val last = com.fivebroz.android.data.Prefs.lastSource(videoId)
                val top = rank(job.await(), isTv).map { it.stream }.filter { it.url == null && it.infoHash != null }
                    .sortedByDescending { it.infoHash == last }.take(3)
                if (top.isNotEmpty()) {
                    val magnets = top.map { com.fivebroz.torrent.TorrentEngine.magnet(it.infoHash!!, it.trackers) }
                    if (!com.fivebroz.android.data.Prefs.oldEngine && TorrServer.start(app)) {
                        // TorrServer: asking for the stats adds each torrent and fetches its file list
                        val stats = magnets.map { m -> async { TorrServer.stat(m) } }.map { it.await() }
                        // then the start of the likeliest one is fetched now, so play has it at hand
                        // (the same on mobile data: the household's plans are unlimited)
                        if (key != preloaded) {
                            val best = stats.withIndex().filter { it.value != null && it.value!!.files.isNotEmpty() }
                                .let { ok -> ok.firstOrNull { it.value!!.peers >= 3 } ?: ok.maxByOrNull { it.value!!.peers } }
                            if (best != null) {
                                val f = top[best.index].let { c -> TorrServer.pick(best.value!!.files, c.fileIdx, c.filename, c.sizeBytes, videoId) }
                                if (f != null) { preloaded = key; TorrServer.preload(magnets[best.index], f.first) }
                            }
                        }
                    } else {
                        Torrents.get(app).prefetch(magnets)
                    }
                }
            } catch (t: Throwable) {
                Log.w("5broz", "prefetch failed: $t")
            }
        }
    }

    /** The prefetched list (possibly empty), or null if it failed or isn't for this video. */
    suspend fun result(type: String, videoId: String): List<Stream>? {
        val e = entry ?: return null
        if (e.key != "$type/$videoId") return null
        return runCatching { e.job.await() }.getOrNull()
    }

    /** Sources fetched for this exact video in the last 10 minutes, if any. */
    suspend fun take(type: String, videoId: String): List<Stream>? {
        val key = "$type/$videoId"
        val e = entry?.takeIf { it.key == key } ?: synchronized(lists) { lists[key] } ?: return null
        if (System.currentTimeMillis() - e.at > 10 * 60_000) return null
        return runCatching { e.job.await() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Starts the BitTorrent session and its DHT in the background. */
    fun warmEngine(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            // after the first screens have drawn — it competes for the CPU on modest phones
            kotlinx.coroutines.delay(4000)
            try {
                // TorrServer when it runs on this device; the old engine otherwise
                if (com.fivebroz.android.data.Prefs.oldEngine || !TorrServer.start(app)) Torrents.get(app).warmUp()
            } catch (t: Throwable) {
                Log.w("5broz", "engine warm-up failed: $t")
            }
        }
    }
}
