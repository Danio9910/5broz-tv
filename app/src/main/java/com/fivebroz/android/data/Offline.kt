package com.fivebroz.android.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A film or episode kept on this device for watching without internet (on a flight, say). */
data class OfflineItem(
    val videoId: String,
    val metaId: String,
    val type: String,
    val name: String,
    val label: String,
    val poster: String?,
    /** "waiting", "finding" (looking for a source), "downloading", "done", "failed" */
    val status: String,
    val progress: Float = 0f,
    val bytes: Long = 0,
    val total: Long = 0,
    val path: String? = null,
    val infoHash: String? = null,
    val fileIdx: Int? = null,
    val url: String? = null,
    val error: String? = null,
    /** subtitle languages to keep with it ("ara", "eng"…), saved next to the file as .vtt */
    val subLangs: List<String> = listOf("ara"),
    /** the chosen file's name (subtitles are matched to it) */
    val filename: String? = null,
    /** a season download: the quality asked for ("4K", "1080p", "720p", "SD"); the service picks each episode's best file in it */
    val quality: String? = null,
    /** the current speed in bytes a second (0 when not moving) */
    val speed: Long = 0,
    /** when it finished (epoch ms), for «جاهز» since you last looked */
    val doneAt: Long = 0,
)

/** The list of downloads, kept in this device's settings (downloads are per device, not per profile). */
object Offline {
    private const val KEY = "offline.items"

    fun dir(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "offline").apply { mkdirs() }

    @Synchronized
    fun all(ctx: Context): List<OfflineItem> {
        val raw = ctx.getSharedPreferences("5broz", Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        return runCatching { JSONArray(raw) }.getOrDefault(JSONArray()).mapObjects { o ->
            OfflineItem(
                videoId = o.str("videoId") ?: return@mapObjects null,
                metaId = o.str("metaId") ?: "",
                type = o.str("type") ?: "movie",
                name = o.str("name") ?: "",
                label = o.str("label") ?: "",
                poster = o.str("poster"),
                status = o.str("status") ?: "waiting",
                progress = o.optDouble("progress", 0.0).toFloat(),
                bytes = o.optLong("bytes"),
                total = o.optLong("total"),
                path = o.str("path"),
                infoHash = o.str("infoHash"),
                fileIdx = o.int("fileIdx"),
                url = o.str("url"),
                error = o.str("error"),
                subLangs = o.optJSONArray("subLangs")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: listOf("ara"),
                filename = o.str("filename"),
                quality = o.str("quality"),
                speed = o.optLong("speed"),
                doneAt = o.optLong("doneAt"),
            )
        }
    }

    @Synchronized
    private fun save(ctx: Context, list: List<OfflineItem>) {
        val a = JSONArray()
        list.forEach { i ->
            a.put(
                JSONObject().put("videoId", i.videoId).put("metaId", i.metaId).put("type", i.type).put("name", i.name)
                    .put("label", i.label).put("poster", i.poster ?: JSONObject.NULL).put("status", i.status)
                    .put("progress", i.progress.toDouble()).put("bytes", i.bytes).put("total", i.total)
                    .put("path", i.path ?: JSONObject.NULL).put("infoHash", i.infoHash ?: JSONObject.NULL)
                    .put("fileIdx", i.fileIdx ?: JSONObject.NULL).put("url", i.url ?: JSONObject.NULL)
                    .put("error", i.error ?: JSONObject.NULL)
                    .put("subLangs", JSONArray(i.subLangs)).put("filename", i.filename ?: JSONObject.NULL).put("quality", i.quality ?: JSONObject.NULL).put("speed", i.speed).put("doneAt", i.doneAt),
            )
        }
        ctx.getSharedPreferences("5broz", Context.MODE_PRIVATE).edit().putString(KEY, a.toString()).apply()
    }

    @Synchronized
    fun put(ctx: Context, item: OfflineItem) {
        val list = all(ctx).filter { it.videoId != item.videoId } + item
        save(ctx, list)
    }

    @Synchronized
    fun update(ctx: Context, videoId: String, f: (OfflineItem) -> OfflineItem) {
        save(ctx, all(ctx).map { if (it.videoId == videoId) f(it) else it })
    }

    @Synchronized
    fun remove(ctx: Context, videoId: String) {
        val it = all(ctx).firstOrNull { x -> x.videoId == videoId }
        it?.path?.let { p -> runCatching { File(p).delete(); subsFor(File(p)).forEach { s -> s.delete() }; artFor(File(p)).toList().filterNotNull().forEach { a -> a.delete() } } }
        save(ctx, all(ctx).filter { x -> x.videoId != videoId })
    }

    /** Moves a download one place up (earlier) or down in the queue. */
    @Synchronized
    fun move(ctx: Context, videoId: String, up: Boolean) {
        val list = all(ctx).toMutableList()
        val i = list.indexOfFirst { it.videoId == videoId }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) return
        val x = list[i]; list[i] = list[j]; list[j] = x
        save(ctx, list)
    }

    /** The subtitles kept next to a downloaded file: "<file>.<lang>.vtt". */
    fun subsFor(file: File): List<File> =
        file.parentFile?.listFiles { f -> f.name.startsWith(file.name + ".") && f.name.endsWith(".vtt") }?.toList().orEmpty()

    /** The film's wide picture and logo, kept next to its file ("<file>.bg.jpg", "<file>.logo.png"). */
    fun artFor(file: File): Pair<File?, File?> =
        File(file.parentFile, file.name + ".bg.jpg").takeIf { it.exists() && it.length() > 0 } to
            File(file.parentFile, file.name + ".logo.png").takeIf { it.exists() && it.length() > 0 }

    /** The finished file for this video, if it's on the device. */
    fun fileFor(ctx: Context, videoId: String): File? =
        all(ctx).firstOrNull { it.videoId == videoId && it.status == "done" }?.path?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
}

/** "باقي 12 دقيقة" / "باقي ساعة و20 دقيقة" / "باقي 3 ساعات", for [seconds] left. */
fun leftText(seconds: Long): String {
    if (seconds < 60) return "باقي أقل من دقيقة"
    val m = (seconds + 59) / 60
    if (m < 60) return "باقي ${minutes(m)}"
    val h = m / 60
    val r = m % 60
    val hs = when (h) { 1L -> "ساعة"; 2L -> "ساعتين"; in 3L..10L -> "$h ساعات"; else -> "$h ساعة" }
    return if (r < 5 || h >= 5) "باقي $hs" else "باقي $hs و ${minutes(r)}"
}

private fun minutes(m: Long) = when (m) { 1L -> "دقيقة"; 2L -> "دقيقتين"; in 3L..10L -> "$m دقايق"; else -> "$m دقيقة" }

/** "3.2 MB/ث" */
fun speedText(bytesPerSec: Long): String =
    "⁦" + (if (bytesPerSec >= 1_000_000L) String.format(java.util.Locale.US, "%.1f MB", bytesPerSec / 1e6) else "${bytesPerSec / 1000} KB") + "⁩/ث"
