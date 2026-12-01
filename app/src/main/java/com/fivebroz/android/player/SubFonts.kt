package com.fivebroz.android.player

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.fivebroz.android.R
import com.fivebroz.android.data.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/**
 * Arabic typefaces for the subtitles (all under the SIL Open Font License). They're not in the
 * app: each one comes from the site the first time it's chosen and stays on the device after.
 */
object SubFonts {
    data class Face(val slug: String, val name: String)

    val all = listOf(
        Face("plex", "بلكس (الأصلي)"),
        Face("cairo", "القاهرة"),
        Face("tajawal", "تجوّل"),
        Face("almarai", "المراعي"),
        Face("naskh", "نوتو نسخ"),
        Face("amiri", "أميري"),
        Face("messiri", "المسيري"),
        Face("readex", "ريدكس"),
        Face("kufi", "نوتو كوفي"),
        Face("changa", "تشانجا"),
        Face("vazir", "وزيرمتن"),
        Face("rubik", "روبيك"),
    )

    private val cache = HashMap<String, Typeface>()
    private val lock = Mutex()

    private fun file(ctx: Context, slug: String) = File(ctx.filesDir, "subfonts/$slug.ttf")

    /** The typeface if it's already here (the built-in one always is). */
    fun now(ctx: Context, slug: String): Typeface? {
        if (slug == "plex") return ResourcesCompat.getFont(ctx, R.font.plex_medium)
        cache[slug]?.let { return it }
        val f = file(ctx, slug)
        if (!f.exists() || f.length() < 1000) return null
        return runCatching { Typeface.createFromFile(f) }.getOrNull()?.also { cache[slug] = it }
    }

    /** Fetch it if needed, then hand it back (null when the site can't be reached). */
    suspend fun get(ctx: Context, slug: String): Typeface? {
        now(ctx, slug)?.let { return it }
        return lock.withLock {
            now(ctx, slug) ?: withContext(Dispatchers.IO) {
                runCatching {
                    val f = file(ctx, slug)
                    f.parentFile?.mkdirs()
                    val tmp = File(f.path + ".part")
                    Net.client.newCall(Request.Builder().url("${Net.SITE}/subfonts/$slug.ttf").build()).execute().use { r ->
                        if (!r.isSuccessful) error("HTTP ${r.code}")
                        tmp.outputStream().use { o -> r.body!!.byteStream().copyTo(o) }
                    }
                    tmp.renameTo(f)
                }
                now(ctx, slug)
            }
        }
    }

    /** The same face as a file, for showing each name in its own letters. */
    fun fileIfHere(ctx: Context, slug: String): File? = file(ctx, slug).takeIf { slug != "plex" && it.exists() && it.length() > 1000 }
}
