package com.fivebroz.android.data

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import android.util.Log
import java.io.File

/**
 * Hard storage budget. The app itself is ~80 MB; everything it caches must stay
 * small enough that the whole footprint reads like Stremio/Nuvio (<250 MB),
 * not the 2 GB of orphaned stream files a killed process used to leave behind.
 *
 * Caps (cache only — offline downloads and IPTV data are never touched):
 *  - image cache (Coil): 48 MB, enforced by Coil's own disk cache
 *  - stream cache (libtorrent + TorrServer): 96 MB, oldest evicted first
 *  - frames: 8 MB, share clips: 16 MB
 * At every cold start the stream caches are wiped outright: nothing is playing
 * yet, so every byte there is a leftover from a process that never got to clean
 * up (TV switched off, app killed). That is what frees the accumulated GBs on
 * first launch of a fixed build, with no trip to system settings.
 */
object Storage {
    const val IMAGE_CACHE_CAP = 48L * 1024 * 1024
    const val STREAM_CACHE_CAP = 96L * 1024 * 1024
    const val FRAMES_CAP = 8L * 1024 * 1024
    const val SHARE_CAP = 16L * 1024 * 1024

    /** Files touched this recently may belong to the stream playing right now. */
    private const val ACTIVE_GRACE_MS = 15 * 60 * 1000L

    fun imageCacheDir(ctx: Context) = File(ctx.cacheDir, "image_cache")
    fun torrentDir(ctx: Context) = File(ctx.cacheDir, "torrents")
    fun torrServerDir(ctx: Context) = File(ctx.cacheDir, "torrserver")
    /** Where TorrServer lived before 5.09 (filesDir, so Android never counted or cleared it as cache). */
    fun legacyTorrServerDir(ctx: Context) = File(ctx.filesDir, "torrserver")
    fun framesDir(ctx: Context) = File(ctx.filesDir, "frames")
    fun shareDir(ctx: Context) = File(ctx.cacheDir, "share")

    fun dirSize(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun wipeContents(dir: File) {
        dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
    }

    /** Delete oldest files (by mtime) until [dir] is at or under [cap]. */
    fun trimToCap(dir: File, cap: Long, protectRecent: Boolean = false) {
        if (!dir.exists()) return
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        var total = files.sumOf { it.length() }
        if (total <= cap) return
        val now = System.currentTimeMillis()
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= cap) break
            if (protectRecent && now - f.lastModified() < ACTIVE_GRACE_MS) continue
            val len = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) total -= len
        }
        // prune now-empty directories (deepest first), keep the root
        dir.walkBottomUp().filter { it.isDirectory && it != dir }
            .forEach { if (it.listFiles().isNullOrEmpty()) runCatching { it.delete() } }
    }

    /**
     * Cold-start sweep. Runs off the main thread from Application.onCreate,
     * before any player or engine exists. Offline downloads (external
     * files/offline) and the encrypted IPTV login are outside every path here.
     */
    fun cleanupOnStart(ctx: Context) {
        val app = ctx.applicationContext
        runCatching {
            val before = cacheBytes(app)
            // Stream leftovers: nothing can be playing at cold start.
            wipeContents(torrentDir(app))
            wipeContents(torrServerDir(app))
            // Pre-5.09 TorrServer cache in filesDir: the whole directory goes;
            // the server now runs from cacheDir and recreates what it needs.
            runCatching { legacyTorrServerDir(app).deleteRecursively() }
            wipeContents(shareDir(app))
            runCatching { File(app.cacheDir, "torrserver.log").delete() }
            trimToCap(framesDir(app), FRAMES_CAP)
            trimToCap(imageCacheDir(app), IMAGE_CACHE_CAP)
            app.externalCacheDir?.let { trimToCap(it, STREAM_CACHE_CAP) }
            deleteStaleUpdateApks(app)
            val freed = before - cacheBytes(app)
            if (freed > 0) Log.i("5broz", "storage sweep freed ${freed / 1_000_000} MB")
        }.onFailure { Log.w("5broz", "storage sweep failed: $it") }
    }

    /**
     * Periodic cap enforcement while the app runs (called about once a minute).
     * The active stream's files are protected by the recent-mtime grace; older
     * titles are evicted first. Never touches downloads or IPTV data.
     */
    fun enforceCaps(ctx: Context) {
        val app = ctx.applicationContext
        runCatching {
            trimToCap(torrentDir(app), STREAM_CACHE_CAP / 2, protectRecent = true)
            trimToCap(torrServerDir(app), STREAM_CACHE_CAP / 2, protectRecent = true)
            trimToCap(legacyTorrServerDir(app), STREAM_CACHE_CAP / 2, protectRecent = true) // leftover server from an older build
            trimToCap(shareDir(app), SHARE_CAP, protectRecent = true)
            trimToCap(framesDir(app), FRAMES_CAP)
        }
    }

    /** Settings «مسح الكاش»: every cache, nothing else. Returns bytes freed. */
    fun clearCache(ctx: Context): Long {
        val app = ctx.applicationContext
        val before = cacheBytes(app)
        runCatching { coil.Coil.imageLoader(app).diskCache?.clear() }
        wipeContents(torrentDir(app))
        wipeContents(torrServerDir(app))
        runCatching { legacyTorrServerDir(app).deleteRecursively() }
        wipeContents(shareDir(app))
        wipeContents(framesDir(app))
        runCatching { File(app.cacheDir, "torrserver.log").delete() }
        app.externalCacheDir?.let { wipeContents(it) }
        deleteStaleUpdateApks(app)
        return (before - cacheBytes(app)).coerceAtLeast(0)
    }

    /** Update APKs for versions already installed are dead weight (~80 MB each). */
    private fun deleteStaleUpdateApks(ctx: Context) {
        val installed = runCatching {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode
            else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }.getOrDefault(Long.MAX_VALUE)
        ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.listFiles()
            ?.filter { it.name.startsWith("5broz-") && it.name.endsWith(".apk") }
            ?.forEach { f ->
                val code = f.name.removePrefix("5broz-").removeSuffix(".apk").toLongOrNull()
                if (code == null || code <= installed) runCatching { f.delete() }
            }
    }

    /** Everything Android would call cache, plus the legacy TorrServer dir it wouldn't. */
    fun cacheBytes(ctx: Context): Long {
        val app = ctx.applicationContext
        var total = dirSize(app.cacheDir) + dirSize(legacyTorrServerDir(app))
        app.externalCacheDir?.let { total += dirSize(it) }
        return total
    }

    data class Sizes(val app: Long, val cache: Long, val downloads: Long)

    fun sizes(ctx: Context): Sizes {
        val app = ctx.applicationContext
        val appBytes = runCatching {
            val ssm = app.getSystemService(StorageStatsManager::class.java)
            ssm.queryStatsForUid(StorageManager.UUID_DEFAULT, app.applicationInfo.uid).appBytes
        }.getOrElse { runCatching { File(app.applicationInfo.sourceDir).length() }.getOrDefault(0L) }
        return Sizes(appBytes, cacheBytes(app), dirSize(Offline.dir(app)))
    }
}
