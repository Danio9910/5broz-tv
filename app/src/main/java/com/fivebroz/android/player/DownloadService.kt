package com.fivebroz.android.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.fivebroz.android.MainActivity
import com.fivebroz.android.R
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Net
import com.fivebroz.android.data.Offline
import com.fivebroz.android.data.OfflineItem
import com.fivebroz.android.data.Prefs
import com.fivebroz.torrent.TorrentEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Keeps downloading while the phone is in a pocket: one download at a time, in order,
 * with a progress notification. Direct links are copied; torrents are fetched whole by the
 * built-in engine and kept on the device.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Stops this download on purpose: paused by hand, waiting for Wi-Fi, or out of storage. */
    private class Stop(val status: String, val why: String? = null) : Exception(status)

    /** Checked every second or two while a file comes in. */
    private fun check(item: OfflineItem) {
        val now = Offline.all(this).firstOrNull { x -> x.videoId == item.videoId } ?: throw Stop("cancelled")
        if (now.status == "paused") throw Stop("paused")
        if (Prefs.downloadWifiOnly && metered(this)) throw Stop("nowifi", "ينتظر الواي فاي")
        if (freeBytes(this) < 250_000_000L) throw Stop("nospace", "المساحة خلصت — وقّفنا التنزيل")
    }

    private fun progressText(p: Float, speed: Long, left: Long): String =
        "${(p * 100).toInt()}٪" + (if (speed > 0) " · ${com.fivebroz.android.data.speedText(speed)}" else "") +
            (if (speed > 0 && left > 0) " · ${com.fivebroz.android.data.leftText(left / speed)}" else "")
    private var running = false

    companion object {
        private const val CHANNEL = "downloads"
        /** «جاهز»: a sound and a banner (the progress stays quiet on [CHANNEL]) */
        private const val READY = "downloads_ready"
        private const val NOTE = 7311
        const val ACT_PAUSE = "com.fivebroz.dl.PAUSE_ALL"
        const val ACT_RESUME = "com.fivebroz.dl.RESUME_ALL"

        private fun readyChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (nm.getNotificationChannel(READY) == null) nm.createNotificationChannel(
                    NotificationChannel(READY, "تنزيل جاهز", NotificationManager.IMPORTANCE_HIGH).apply { description = "لما يخلص فيلم أو حلقة أو موسم" },
                )
            }
        }

        /** Opens the player straight on a downloaded film or episode. */
        private fun playIntent(ctx: Context, i: OfflineItem): PendingIntent {
            val u = android.net.Uri.Builder().scheme("fivebroz").authority("play")
                .appendQueryParameter("type", i.type).appendQueryParameter("metaId", i.metaId).appendQueryParameter("videoId", i.videoId)
                .appendQueryParameter("name", i.name).appendQueryParameter("label", i.label).apply { i.poster?.let { appendQueryParameter("poster", it) } }.build()
            val it = Intent(Intent.ACTION_VIEW, u, ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(ctx, i.videoId.hashCode(), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /** A banner with a sound: the film is ready, or the season is complete; «شغّل» opens it. */
        fun announce(ctx: Context, id: Int, title: String, text: String, play: OfflineItem?) {
            readyChannel(ctx)
            val b = NotificationCompat.Builder(ctx, READY)
                .setSmallIcon(R.drawable.ic_stat_5)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setContentIntent(play?.let { playIntent(ctx, it) } ?: PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            if (play != null) b.addAction(0, "شغّل", playIntent(ctx, play))
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(id, b.build()) }
            // the TV (most don't show notifications over the picture) and an open app: a note at the bottom of the screen too
            android.os.Handler(android.os.Looper.getMainLooper()).post { com.fivebroz.android.ui.ItemEvents.toastMs = 7000L; com.fivebroz.android.ui.ItemEvents.toast = "$title — $text" }
        }

        /** The wide picture and the logo, next to the file, so the player's waiting screen needs no network. */
        suspend fun saveArt(type: String, metaId: String, video: java.io.File) {
            runCatching {
                val d = Api.detail(type, metaId) ?: return
                val pairs = listOfNotNull(
                    (d.base.background ?: d.base.poster)?.let { it.replace("/w780/", "/w1280/") to java.io.File(video.parentFile, "${video.name}.bg.jpg") },
                    d.base.logo?.let { it to java.io.File(video.parentFile, "${video.name}.logo.png") },
                )
                for ((url, f) in pairs) {
                    if (f.exists() && f.length() > 0) continue
                    Net.client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                        val b = r.body?.bytes()
                        if (r.isSuccessful && b != null && b.isNotEmpty()) f.writeBytes(b)
                    }
                }
            }.onFailure { e -> Log.w("5broz", "offline art $metaId", e) }
        }

        /** «جرّب إشعار» in the settings: see whether this device shows one over what's on screen. */
        fun testNotify(ctx: Context) {
            announce(ctx, NOTE + 99, "إشعار تجربة من 5broz", "لو شفت هذا فوق الشاشة، تنبيهات التنزيل بتوصلك كذا", null)
        }

        /** Queue a film/episode and make sure the service is working on the list. */
        fun enqueue(ctx: Context, item: OfflineItem) {
            Offline.put(ctx, item.copy(status = "waiting", progress = 0f, error = null))
            kick(ctx)
        }

        fun kick(ctx: Context) {
            val i = Intent(ctx, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun pause(ctx: Context, videoId: String) {
            Offline.update(ctx, videoId) { x -> if (x.status == "done") x else x.copy(status = "paused", speed = 0) }
        }

        fun resume(ctx: Context, videoId: String) {
            Offline.update(ctx, videoId) { x -> if (x.status == "done") x else x.copy(status = "waiting", error = null) }
            kick(ctx)
        }

        fun pauseAll(ctx: Context) = Offline.all(ctx).filter { it.status != "done" }.forEach { pause(ctx, it.videoId) }

        fun resumeAll(ctx: Context) {
            Offline.all(ctx).filter { it.status in listOf("paused", "failed", "nospace", "nowifi") }.forEach { x ->
                Offline.update(ctx, x.videoId) { it.copy(status = "waiting", error = null) }
            }
            kick(ctx)
        }

        /** On mobile data (or a metered hotspot) rather than Wi-Fi. */
        fun metered(ctx: Context): Boolean = runCatching {
            val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
            cm.isActiveNetworkMetered
        }.getOrDefault(false)

        fun freeBytes(ctx: Context): Long = runCatching { android.os.StatFs(Offline.dir(ctx).path).availableBytes }.getOrDefault(Long.MAX_VALUE)

        private var watching = false

        /** Downloads waiting for Wi-Fi start again by themselves when it's back. */
        fun watchNetwork(ctx: Context) {
            if (watching) return
            watching = true
            runCatching {
                val app = ctx.applicationContext
                val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
                cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) {
                        if (c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && Offline.all(app).any { it.status == "nowifi" }) {
                            Offline.all(app).filter { it.status == "nowifi" }.forEach { x -> Offline.update(app, x.videoId) { it.copy(status = "waiting") } }
                            runCatching { kick(app) }
                        }
                    }
                })
            }
        }

        fun cancel(ctx: Context, videoId: String) {
            val it = Offline.all(ctx).firstOrNull { x -> x.videoId == videoId }
            it?.infoHash?.let { h -> runCatching { Torrents.get(ctx).stopDownload(h, true) } }
            Offline.remove(ctx, videoId)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(applicationContext)
        when (intent?.action) {
            ACT_PAUSE -> pauseAll(this)
            ACT_RESUME -> Offline.all(this).filter { it.status in listOf("paused", "failed", "nospace", "nowifi") }
                .forEach { x -> Offline.update(this, x.videoId) { it.copy(status = "waiting", error = null) } }
        }
        startForegroundCompat(note("نجهّز التنزيل…", 0, true))
        if (!running) {
            running = true
            scope.launch { work() }
        }
        return START_STICKY
    }

    private suspend fun work() {
        while (scope.isActive) {
            val next = Offline.all(this).firstOrNull { it.status == "waiting" || it.status == "finding" || it.status == "downloading" }
                ?: break
            // on mobile data with «Wi-Fi only» on: everything waits, and starts again by itself on Wi-Fi
            if (Prefs.downloadWifiOnly && metered(this)) {
                Offline.all(this).filter { it.status in listOf("waiting", "finding", "downloading") }
                    .forEach { x -> Offline.update(this, x.videoId) { it.copy(status = "nowifi", speed = 0) } }
                show("التنزيلات", "تنتظر الواي فاي", 0, false, done = true)
                break
            }
            runCatching { fetch(next) }.onFailure { e ->
                if (e is Stop) {
                    if (e.status != "cancelled") Offline.update(this, next.videoId) { it.copy(status = e.status, error = e.why, speed = 0) }
                    if (e.status == "nowifi") {
                        Offline.all(this).filter { it.status == "waiting" }.forEach { x -> Offline.update(this, x.videoId) { it.copy(status = "nowifi") } }
                        show("التنزيلات", "تنتظر الواي فاي", 0, false, done = true)
                    }
                    if (e.status == "nospace") show(next.name, "المساحة خلصت — وقّفنا التنزيل", 0, false, done = true)
                } else {
                    Log.w("5broz", "download failed ${next.videoId}", e)
                    Offline.update(this, next.videoId) { it.copy(status = "failed", error = "تعذّر التنزيل", speed = 0) }
                }
            }
            // out of room: the rest of the queue waits too, instead of failing one after another
            if (Offline.all(this).any { it.status == "nospace" }) break
        }
        running = false
        // paused by hand: a quiet line that keeps «كمّل» one tap away
        val paused = Offline.all(this).count { it.status == "paused" }
        if (paused > 0) runCatching {
            val resume = PendingIntent.getService(this, ACT_RESUME.hashCode(), Intent(this, DownloadService::class.java).setAction(ACT_RESUME), PendingIntent.FLAG_IMMUTABLE)
            getSystemService(NotificationManager::class.java).notify(
                NOTE,
                NotificationCompat.Builder(this, CHANNEL.also { channel() }).setSmallIcon(R.drawable.ic_stat_5)
                    .setContentTitle("التنزيلات موقّفة").setContentText("$paused موقّف — كمّلها متى ما تبي")
                    .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                    .addAction(0, "كمّل", resume).build(),
            )
        }
        withContext(Dispatchers.Main) {
            ServiceCompat.stopForeground(this@DownloadService, if (paused > 0) ServiceCompat.STOP_FOREGROUND_DETACH else ServiceCompat.STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    private suspend fun fetch(item: OfflineItem) {
        var it = item
        // a file picked by hand comes with its own link or torrent; otherwise the best one is chosen here
        if (it.url == null && it.infoHash == null) {
            Offline.update(this, it.videoId) { x -> x.copy(status = "finding") }
            show(it.name, "نختار أفضل نسخة…", 0, true)
            val streams = Api.streams(it.type, it.videoId)
            // Smaller, widely playable files suit a phone better than 4K remuxes.
            val ranked = rank(streams, isTv = false)
            // a season download asks for one quality: that quality first, the nearest other if this episode has none
            val inQuality = it.quality?.let { q -> ranked.filter { s -> bucketOf(s.quality) == q } }.orEmpty()
            val best = (inQuality.ifEmpty { ranked }).map { s -> s.stream }
                .sortedBy { s -> if (it.quality != null || (s.sizeBytes ?: 0L) in 300_000_000L..4_500_000_000L) 0 else 1 }
                .firstOrNull() ?: throw IllegalStateException("no source")
            it = it.copy(url = best.url, infoHash = best.infoHash, fileIdx = best.fileIdx, filename = it.filename ?: best.filename)
            Offline.update(this, it.videoId) { _ -> it.copy(status = "downloading") }
            if (best.url == null && best.infoHash != null) {
                // remember trackers through the magnet only
                it = it.copy(url = null)
                magnets[it.videoId] = TorrentEngine.magnet(best.infoHash, TorrentEngine.trackersFrom(emptyList()) + best.trackers.filter { t -> !t.startsWith("dht:") }.map { t -> t.removePrefix("tracker:") })
            }
        }
        if (it.url != null) direct(it) else torrent(it)
    }

    private val magnets = HashMap<String, String>()

    /**
     * One finished: a film or a lone episode gets its own banner; episodes of a season downloaded together share one
     * quiet line («3 من 24 جاهزة») until the last, which says the season is complete.
     */
    private fun ready(item: OfflineItem) {
        val sn = item.videoId.split(":").takeIf { it.size >= 3 }?.get(1)?.toIntOrNull()
        val group = if (sn == null) emptyList() else Offline.all(this).filter { x -> x.metaId == item.metaId && x.videoId.split(":").getOrNull(1)?.toIntOrNull() == sn }
        val id = NOTE + 1 + (if (group.size >= 2) "${item.metaId}:$sn" else item.videoId).hashCode().and(0xffff)
        if (group.size < 2) {
            announce(this, id, item.name, (if (item.label.isNotBlank()) "${item.label} — " else "") + "جاهز للمشاهدة بدون نت ✓", Offline.all(this).firstOrNull { it.videoId == item.videoId })
            return
        }
        val done = group.count { it.status == "done" }
        if (done == group.size) {
            val first = group.sortedBy { it.videoId.split(":").getOrNull(2)?.toIntOrNull() ?: 0 }.first()
            announce(this, id, item.name, "الموسم $sn جاهز كامل · ${group.size} حلقة ✓", first)
        } else {
            show("${item.name} · الموسم $sn", "$done من ${group.size} حلقة جاهزة", done * 100 / group.size, false, done = true)
        }
    }

    /** «جهّزني للسفر» set a time to leave: ten minutes before it, if the downloads aren't finished, say so once. */
    private var lastDeadlineCheck = 0L
    private fun deadline() {
        val now = System.currentTimeMillis()
        if (now - lastDeadlineCheck < 60_000) return
        lastDeadlineCheck = now
        val at = Prefs.travelDeadline
        if (at <= 0 || now < at - 10 * 60_000L) return
        Prefs.travelDeadline = 0
        val left = Offline.all(this).filter { it.status != "done" }
        if (left.isEmpty()) return
        val bytes = left.sumOf { x -> if (x.total > 0) (x.total - x.bytes).coerceAtLeast(0) else 0L }
        announce(this, NOTE + 50, "موعدك قرب والتنزيل ما خلص", "باقي ${left.size} · ${com.fivebroz.android.data.leftText(bytes / Prefs.lastDownloadSpeed.coerceAtLeast(1)).removePrefix("باقي ")} تقريباً", null)
    }

    /** The chosen subtitle languages, saved next to the file so they work with no network. Best match to
     *  the file's name per language; a missing one is simply skipped. */
    private suspend fun keepArt(item: OfflineItem, video: java.io.File) = saveArt(item.type, item.metaId, video)

    private suspend fun keepSubs(item: OfflineItem, video: java.io.File) {
        if (item.subLangs.isEmpty()) return
        runCatching {
            show(item.name, "نجهّز الترجمة…", 100, true)
            val subs = Api.subtitles(item.type, item.videoId, filename = item.filename ?: video.name)
            for (lang in item.subLangs) {
                val best = SubSync.best(subs, item.filename ?: video.name) { s -> s.lang == lang || (lang == "ara" && s.isArabic) || (lang == "eng" && s.isEnglish) } ?: continue
                val req = okhttp3.Request.Builder().url(Api.subtitleProxy(best.url)).build()
                Net.client.newCall(req).execute().use { r ->
                    val body = r.body?.string()
                    if (r.isSuccessful && body != null && "-->" in body) java.io.File(video.parentFile, "${video.name}.$lang.vtt").writeText(body)
                }
            }
        }.onFailure { e -> Log.w("5broz", "offline subtitles ${item.videoId}", e) }
    }

    private suspend fun direct(item: OfflineItem) {
        val dir = Offline.dir(this)
        val name = (item.name + " " + item.label).replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(60).ifBlank { item.videoId } + ".mp4"
        val f = File(dir, name)
        val tmp = File(dir, "$name.part")
        val req = okhttp3.Request.Builder().url(item.url!!).apply { if (tmp.exists()) header("Range", "bytes=${tmp.length()}-") }.build()
        Net.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            val body = r.body ?: throw IllegalStateException("empty")
            val resumed = r.code == 206
            val total = (if (resumed) tmp.length() else 0L) + body.contentLength().coerceAtLeast(0)
            if (body.contentLength() > 0 && body.contentLength() + 200_000_000L > freeBytes(this)) throw Stop("nospace", "المساحة ما تكفي لهذا الملف")
            java.io.FileOutputStream(tmp, resumed).use { out ->
                val buf = ByteArray(256 * 1024)
                var done = if (resumed) tmp.length() else 0L
                var last = 0L
                var lastBytes = done
                var speed = 0L
                body.byteStream().use { inp ->
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 1500) {
                            check(item)
                            deadline()
                            // speed: smoothed over the last few seconds
                            if (last > 0) {
                                val inst = (done - lastBytes) * 1000 / (now - last).coerceAtLeast(1)
                                speed = if (speed == 0L) inst else (speed * 7 + inst * 3) / 10
                                Prefs.lastDownloadSpeed = speed
                            }
                            last = now
                            lastBytes = done
                            val p = if (total > 0) done.toFloat() / total else 0f
                            Offline.update(this, item.videoId) { x -> x.copy(status = "downloading", progress = p, bytes = done, total = total, speed = speed) }
                            show(item.name, progressText(p, speed, total - done), (p * 100).toInt(), total <= 0)
                        }
                    }
                }
            }
        }
        tmp.renameTo(f)
        keepSubs(item, f)
        keepArt(item, f)
        Offline.update(this, item.videoId) { x -> x.copy(status = "done", progress = 1f, path = f.absolutePath, speed = 0, doneAt = System.currentTimeMillis()) }
        ready(item)
    }

    private suspend fun torrent(item: OfflineItem) {
        val engine = Torrents.get(this)
        val hash = item.infoHash ?: throw IllegalStateException("no hash")
        val magnet = magnets[item.videoId] ?: TorrentEngine.magnet(hash, TorrentEngine.trackersFrom(emptyList()))
        engine.startDownload(magnet, File(Offline.dir(this), "t"))
        var stalled = 0
        while (true) {
            delay(2000)
            if (Offline.all(this).none { x -> x.videoId == item.videoId }) {
                engine.stopDownload(hash, true)
                return
            }
            try { check(item) } catch (e: Stop) { engine.stopDownload(hash, false); throw e }
            deadline()
            val info = engine.downloadInfo(hash, item.fileIdx)
            if (info == null) { if (++stalled > 30) throw IllegalStateException("lost"); continue }
            val p = if (info.size > 0) info.done.toFloat() / info.size else 0f
            val bps = info.bytesPerSec.toLong().coerceAtLeast(0)
            if (bps > 0) Prefs.lastDownloadSpeed = bps
            Offline.update(this, item.videoId) { x -> x.copy(status = "downloading", progress = p, bytes = info.done, total = info.size, path = info.path?.absolutePath, speed = bps) }
            show(item.name, if (info.hasMetadata) progressText(p, bps, info.size - info.done) else "نبحث عن مصادر…", (p * 100).toInt(), !info.hasMetadata)
            if (info.finished) {
                // keep the file, let go of the torrent
                engine.stopDownload(hash, false)
                info.path?.let { p -> keepSubs(item, p); keepArt(item, p) }
                Offline.update(this, item.videoId) { x -> x.copy(status = "done", progress = 1f, path = info.path?.absolutePath, speed = 0, doneAt = System.currentTimeMillis()) }
                ready(item)
                return
            }
        }
    }

    private fun channel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "التنزيلات", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun note(text: String, pct: Int, indeterminate: Boolean, title: String = "تنزيل للمشاهدة بدون نت", done: Boolean = false) =
        NotificationCompat.Builder(this, CHANNEL.also { channel() })
            .setSmallIcon(R.drawable.ic_stat_5)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(!done)
            .setProgress(if (done) 0 else 100, pct, indeterminate && !done)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .apply {
                if (!done) {
                    val act = { a: String -> PendingIntent.getService(this@DownloadService, a.hashCode(), Intent(this@DownloadService, DownloadService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE) }
                    addAction(0, "وقّف", act(ACT_PAUSE))
                }
            }
            .build()

    private fun show(title: String, text: String, pct: Int, indeterminate: Boolean, done: Boolean = false) {
        runCatching {
            getSystemService(NotificationManager::class.java).notify(if (done) NOTE + title.hashCode() else NOTE, note(text, pct, indeterminate, title, done))
        }
    }

    private fun startForegroundCompat(n: android.app.Notification) {
        ServiceCompat.startForeground(
            this, NOTE, n,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** "4K" / "1080p" / "720p" / "SD", as the quality bar groups them */
fun bucketOf(quality: String): String = when {
    quality.contains("4K", true) || quality.contains("2160") -> "4K"
    quality.contains("1080") -> "1080p"
    quality.contains("720") -> "720p"
    else -> "SD"
}
