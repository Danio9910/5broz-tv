package com.fivebroz.android.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.fivebroz.android.BuildConfig
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Net
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * How long "تشغيل" takes on the family's own devices, split into its stages: finding sources,
 * the first piece of a torrent, and the player's own buffering until the first picture.
 * One small row per attempt; nothing about who watched or what.
 */
object PlayTiming {
    private var t0 = 0L
    private var sourcesMs = -1
    private var candidates = 0
    private var torrents = 0
    private var pieceMs = -1
    private var race = 0
    private var bufferStart = 0L
    private var offline = false
    private var resumed = false
    private var type: String? = null
    private var sent = true

    /** Which torrent engine served this play ("ts" TorrServer, "lt" libtorrent), for the comparison. */
    @Volatile var engine: String? = null

    fun begin(type: String) {
        engine = null
        t0 = System.currentTimeMillis(); this.type = type
        sourcesMs = -1; candidates = 0; torrents = 0; pieceMs = -1; race = 0; bufferStart = 0L
        offline = false; resumed = false; sent = false
    }
    fun sources(n: Int, torrents: Int, offline: Boolean) {
        if (sent) return
        sourcesMs = (System.currentTimeMillis() - t0).toInt(); candidates = n; this.torrents = torrents; this.offline = offline
    }
    fun resumedAt(sec: Long?) { if (!sent) resumed = (sec ?: 0L) > 0L }
    fun firstPiece(raceSize: Int) { if (!sent) { pieceMs = (System.currentTimeMillis() - t0).toInt(); race = raceSize } }
    fun buffering() { if (!sent) bufferStart = System.currentTimeMillis() }

    /** outcome: ok (picture shown), failed, left (backed out while loading). */
    fun finish(ctx: Context, tv: Boolean, outcome: String, torrent: Boolean?, note: String? = null) {
        if (sent || t0 == 0L) return
        sent = true
        val now = System.currentTimeMillis()
        val row = JSONObject()
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            .put("kind", if (tv) "tv" else "phone")
            .put("android", Build.VERSION.SDK_INT)
            .put("app_version", BuildConfig.VERSION_NAME + if (BuildConfig.DEBUG) "-debug" else "")
            .put("net", net(ctx))
            .put("content_type", type)
            .put("resumed", resumed).put("offline", offline)
            .put("sources_ms", if (sourcesMs >= 0) sourcesMs else JSONObject.NULL)
            .put("candidates", candidates).put("torrents", torrents)
            .put("first_piece_ms", if (pieceMs >= 0) pieceMs else JSONObject.NULL)
            .put("race_size", race)
            .put("picture_ms", if (outcome == "ok") (now - t0).toInt() else JSONObject.NULL)
            .put("buffer_ms", if (outcome == "ok" && bufferStart > 0) (now - bufferStart).toInt() else JSONObject.NULL)
            .put("outcome", outcome)
            .put("source_kind", when (torrent) { true -> "torrent"; false -> "direct"; null -> JSONObject.NULL })
            .put("note", (listOfNotNull(engine?.let { "engine=$it" }, note).joinToString(" | ").ifBlank { null })?.take(700) ?: JSONObject.NULL)
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { Net.send("POST", "${Db.URL}/play_timings", row.toString(), Db.headers + mapOf("Prefer" to "return=minimal")) }
        }
    }

    private fun net(ctx: Context): String = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "none"
        when {
            c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> "other"
        }
    }.getOrDefault("unknown")
}
