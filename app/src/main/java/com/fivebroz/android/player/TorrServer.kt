package com.fivebroz.android.player

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * TorrServer (github.com/YouROK/TorrServer, GPL-3.0) as our streaming engine: it reached the
 * first MB in a median 2 s where our libtorrent engine took 5.5 s (13 s mid-file), measured
 * side by side on the same torrents. It runs as a small local server, bound to this device
 * only (127.0.0.1), shipped inside the APK as libtorrserver.so so Android lets us run it.
 * If it can't start, the player falls back to the old engine.
 */
object TorrServer {
    const val PORT = 18990
    private const val BASE = "http://127.0.0.1:$PORT"
    @Volatile private var proc: Process? = null
    @Volatile private var ok: Boolean? = null

    data class Opened(val hash: String, val url: String, val fileName: String, val fileSize: Long)
    data class Stat(val peers: Int, val seeds: Int, val bytesPerSec: Long, val files: List<Triple<Int, String, Long>>)

    private fun http(method: String, path: String, body: String? = null, timeout: Int = 8000): String? = runCatching {
        (URL(BASE + path).openConnection() as HttpURLConnection).run {
            requestMethod = method; connectTimeout = 2000; readTimeout = timeout
            if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json"); outputStream.use { it.write(body.toByteArray()) } }
            if (responseCode !in 200..299) null else inputStream.use { String(it.readBytes()) }
        }
    }.getOrNull()

    private fun alive() = http("GET", "/echo", timeout = 1500) != null

    /** Starts the server once per app run (cheap to call again). Returns whether it is usable. */
    @Synchronized
    fun start(ctx: Context): Boolean {
        if (ok == true && alive()) return true
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libtorrserver.so")
        if (!bin.exists()) { ok = false; return false }
        if (alive()) { ok = true; return true } // left running by an earlier process of ours
        return runCatching {
            val dir = com.fivebroz.android.data.Storage.torrServerDir(ctx).apply { mkdirs() } // cacheDir: counted and clearable as cache, swept at cold start
            proc = ProcessBuilder(bin.absolutePath, "-p", "$PORT", "-i", "127.0.0.1", "-d", dir.absolutePath, "-k")
                .redirectErrorStream(true)
                .redirectOutput(File(ctx.cacheDir, "torrserver.log"))
                .start()
            var up = false
            repeat(40) { if (!up) { Thread.sleep(150); up = alive() } }
            ok = up
            Log.i("5broz", "torrserver ${if (up) "up" else "did not start"}")
            up
        }.getOrElse { Log.w("5broz", "torrserver start failed: $it"); ok = false; false }
    }

    val usable: Boolean get() = ok == true
    /** null: not tried yet; false: can't run here (the old engine takes over). */
    val state: Boolean? get() = ok

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun stat(magnet: String): Stat? {
        val j = http("GET", "/stream/x?link=${enc(magnet)}&stat", timeout = 15000)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val files = j.optJSONArray("file_stats")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { Triple(it.optInt("id"), it.optString("path"), it.optLong("length")) }
        } ?: emptyList()
        return Stat(j.optInt("active_peers"), j.optInt("connected_seeders"), j.optDouble("download_speed", 0.0).toLong(), files)
    }

    private val VIDEO = Regex("""\.(mkv|mp4|m4v|avi|mov|webm|ts|m2ts|wmv|flv)$""", RegexOption.IGNORE_CASE)

    /**
     * The file to play. TorrServer numbers a torrent's files in its own (sorted) order, which is not
     * always the torrent's order the addon's fileIdx counts in: in a season pack that put the next
     * episode on screen under this one's number. So: the addon's file name first, then its size,
     * then the episode written in the name (S09E15 / 9x15), and only then the index.
     */
    fun pick(
        files: List<Triple<Int, String, Long>>,
        fileIdx: Int?,
        filename: String? = null,
        size: Long? = null,
        videoId: String? = null,
    ): Triple<Int, String, Long>? {
        val videos = files.filter { VIDEO.containsMatchIn(it.second) }.ifEmpty { files }
        fun base(p: String) = p.substringAfterLast('/').lowercase()
        filename?.let { n -> videos.firstOrNull { base(it.second) == base(n) } }?.let { return it }
        size?.takeIf { it > 0 }?.let { sz -> videos.filter { it.third == sz }.singleOrNull() }?.let { return it }
        val ep = videoId?.split(':')?.takeIf { it.size >= 3 }?.let { it[it.size - 2].toIntOrNull() to it.last().toIntOrNull() }
        if (ep?.first != null && ep.second != null) {
            val (se, e) = ep.first!! to ep.second!!
            val rx = Regex("""(?i)(?:s0*$se[ ._-]*e0*$e|\b0*${se}x0*$e)(?!\d)""")
            videos.filter { rx.containsMatchIn(base(it.second)) }.maxByOrNull { it.third }?.let { return it }
        }
        val byIdx = fileIdx?.let { i -> files.firstOrNull { it.first == i + 1 } }?.takeIf { VIDEO.containsMatchIn(it.second) }
        // the index names another episode: don't trust it
        val wrong = byIdx != null && ep?.second != null && Regex("""(?i)s\d+[ ._-]*e(\d+)""").find(base(byIdx.second))?.groupValues?.get(1)?.toIntOrNull()?.let { it != ep.second } == true
        return byIdx.takeIf { !wrong } ?: videos.maxByOrNull { it.third }
    }

    fun playUrl(magnet: String, id: Int, name: String) =
        "$BASE/stream/${enc(name.substringAfterLast('/')).replace("+", "%20")}?link=${enc(magnet)}&index=$id&play"

    /** Fill the cache with the start of the file before anyone presses play (blocks until done). */
    fun preload(magnet: String, id: Int) {
        http("GET", "/stream/x?link=${enc(magnet)}&index=$id&preload", timeout = 90_000)
    }

    fun isOurs(url: String) = url.startsWith("$BASE/")

    /** Drop a torrent and what it cached. */
    fun remove(hash: String) { http("POST", "/torrents", """{"action":"rem","hash":"${hash.lowercase()}"}""") }

    suspend fun removeAsync(hash: String) = withContext(Dispatchers.IO) { remove(hash) }

    /** Drop every torrent the server holds (cold start / «مسح الكاش»). Best effort. */
    fun removeAll() {
        val body = http("POST", "/torrents", "{\"action\":\"list\"}") ?: return
        runCatching {
            val a = org.json.JSONArray(body)
            for (i in 0 until a.length()) {
                val h = a.optJSONObject(i)?.optString("hash").orEmpty()
                if (h.isNotBlank()) remove(h)
            }
        }
    }
}
