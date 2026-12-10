package com.fivebroz.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * «مباشر»: live channels from the household's own IPTV subscription (Xtream Codes API).
 *
 * The server, user name and password are typed in on this device and kept only here, encrypted
 * with a key that never leaves the device (Android Keystore). They are never sent to 5broz's
 * servers; the app talks to the provider directly.
 */
object Live {
    data class Login(val server: String, val user: String, val pass: String)
    data class Category(val id: String, val name: String)
    data class Channel(val id: Long, val name: String, val logo: String?, val category: String, val num: Int)
    data class Now(val now: String?, val next: String?)

    private lateinit var app: Context
    fun init(ctx: Context) { app = ctx.applicationContext }

    private val sp get() = app.getSharedPreferences("5broz.live", Context.MODE_PRIVATE)

    // ---- the login, encrypted on the device ----
    private const val ALIAS = "5broz.live"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return g.generateKey()
    }

    private fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.doFinal(plain.toByteArray())
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun open(sealed: String): String? = runCatching {
        val (iv, body) = sealed.split(":", limit = 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(body, Base64.NO_WRAP)))
    }.getOrNull()

    @Volatile private var loginCache: Login? = null
    val login: Login?
        get() {
            loginCache?.let { return it }
            val s = sp.getString("login", null) ?: return null
            val j = open(s)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
            return Login(j.optString("s"), j.optString("u"), j.optString("p")).also { loginCache = it }
        }

    fun save(l: Login) {
        val j = JSONObject().put("s", l.server).put("u", l.user).put("p", l.pass)
        sp.edit().putString("login", seal(j.toString())).apply()
        loginCache = l
        mem = null
        cacheFile().delete()
    }

    fun forget() {
        sp.edit().remove("login").apply()
        loginCache = null
        mem = null
        cacheFile().delete()
    }

    /** "https://host:port" as typed (with or without http, with a trailing slash or a path). */
    fun normalize(server: String): String {
        var s = server.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        s = s.removeSuffix("/player_api.php").removeSuffix("/get.php")
        return s
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun api(l: Login, action: String? = null, extra: String = "") =
        "${l.server}/player_api.php?username=${enc(l.user)}&password=${enc(l.pass)}" +
            (action?.let { "&action=$it" } ?: "") + extra

    /** Checks a login before keeping it. Null when fine, otherwise what to tell the person. */
    suspend fun check(l: Login): String? = try {
        val o = JSONObject(Net.get(api(l)))
        val info = o.optJSONObject("user_info")
        when {
            info == null -> "السيرفر ما رد بشكل مفهوم. تأكد من الرابط."
            info.optInt("auth", 0) != 1 -> "اسم المستخدم أو كلمة المرور غلط."
            info.optString("status").let { it.isNotEmpty() && !it.equals("Active", true) } -> "الاشتراك غير فعّال عند المزوّد."
            else -> null
        }
    } catch (e: Exception) {
        "ما قدرنا نوصل للسيرفر. تأكد من الرابط والنت."
    }

    // ---- channels ----
    data class Lineup(val categories: List<Category>, val channels: List<Channel>, val at: Long)
    @Volatile private var mem: Lineup? = null

    private fun cacheFile() = File(app.filesDir, "live-lineup.json")

    /** The lineup: the copy kept from last time straight away, refreshed from the provider when older than 6 hours. */
    fun cached(): Lineup? {
        mem?.let { return it }
        val f = cacheFile()
        if (!f.exists()) return null
        return runCatching { parse(JSONObject(f.readText())) }.getOrNull()?.also { mem = it }
    }

    suspend fun lineup(force: Boolean = false): Lineup = withContext(Dispatchers.IO) {
        val l = login ?: throw IllegalStateException("no login")
        cached()?.let { if (!force && System.currentTimeMillis() - it.at < 6 * 3600_000L) return@withContext it }
        val cats = JSONArray(Net.get(api(l, "get_live_categories")))
        val chans = JSONArray(Net.get(api(l, "get_live_streams")))
        val raw = JSONObject().put("cats", cats).put("chans", chans).put("at", System.currentTimeMillis())
        runCatching { cacheFile().writeText(raw.toString()) }
        parse(raw).also { mem = it }
    }

    private fun parse(o: JSONObject): Lineup {
        val cats = o.optJSONArray("cats") ?: JSONArray()
        val chans = o.optJSONArray("chans") ?: JSONArray()
        val c = (0 until cats.length()).mapNotNull { i ->
            cats.optJSONObject(i)?.let { Category(it.optString("category_id"), it.optString("category_name").trim()) }
        }
        val ch = (0 until chans.length()).mapNotNull { i ->
            val j = chans.optJSONObject(i) ?: return@mapNotNull null
            val id = j.optLong("stream_id", -1).takeIf { it >= 0 } ?: return@mapNotNull null
            Channel(
                id = id,
                name = j.optString("name").trim(),
                logo = j.optString("stream_icon").takeIf { it.startsWith("http") },
                category = j.optString("category_id"),
                num = j.optInt("num", i),
            )
        }
        return Lineup(c, ch, o.optLong("at"))
    }

    /** Where a channel plays: the provider's MPEG-TS stream (what IPTV players use; HLS as a fallback). */
    fun url(ch: Channel, hls: Boolean = false): String? {
        val l = login ?: return null
        return "${l.server}/live/${enc(l.user)}/${enc(l.pass)}/${ch.id}.${if (hls) "m3u8" else "ts"}"
    }

    // ---- what's on now (when the provider gives a guide) ----
    private val nowCache = java.util.concurrent.ConcurrentHashMap<Long, Pair<Long, Now>>()

    suspend fun now(ch: Channel): Now? {
        nowCache[ch.id]?.let { (t, n) -> if (System.currentTimeMillis() - t < 10 * 60_000L) return n }
        val l = login ?: return null
        return runCatching {
            val o = JSONObject(Net.get(api(l, "get_short_epg", "&stream_id=${ch.id}&limit=2")))
            val list = o.optJSONArray("epg_listings") ?: JSONArray()
            fun title(i: Int) = list.optJSONObject(i)?.optString("title")?.let { t ->
                runCatching { String(Base64.decode(t, Base64.DEFAULT)).trim() }.getOrNull()?.takeIf { it.isNotBlank() }
            }
            Now(title(0), title(1))
        }.getOrNull()?.also { nowCache[ch.id] = System.currentTimeMillis() to it }
    }

    // ---- favourites and the last channel (this device) ----
    var favourites: Set<Long>
        get() = sp.getStringSet("fav", emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()
        set(v) = sp.edit().putStringSet("fav", v.map { it.toString() }.toSet()).apply()

    fun toggleFavourite(id: Long) {
        favourites = favourites.let { if (id in it) it - id else it + id }
    }

    var lastChannel: Long
        get() = sp.getLong("last", -1)
        set(v) = sp.edit().putLong("last", v).apply()
}
