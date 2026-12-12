package com.fivebroz.android.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant

/** Device-local settings: access gate + which profile is watching. */
object Prefs {
    private lateinit var sp: SharedPreferences
    private var dir: java.io.File? = null

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("5broz", Context.MODE_PRIVATE)
        dir = ctx.applicationContext.filesDir
    }

    val testAddon: String? get() = sp.getString("test_addon", null)
    // Debug-only switches the e2e runs use to photograph seasonal / evening moments.
    private val dbg get() = com.fivebroz.android.BuildConfig.DEBUG
    val forcedSeason: String? get() = if (dbg) sp.getString("force_season", null) else null
    val forceMovieNight: Boolean get() = dbg && sp.getBoolean("force_night", false)
    val forceRecap: Boolean get() = dbg && sp.getBoolean("force_recap", false)

    fun cacheFile(name: String): java.io.File? = dir?.let { java.io.File(it, name) }

    /** This profile's recent searches, newest first. */
    var recentSearches: List<String>
        get() = (sp.getString(k("recent"), "") ?: "").split("\n").filter { it.isNotBlank() }
        set(v) = sp.edit().putString(k("recent"), v.take(8).joinToString("\n")).apply()

    fun rememberSearch(q: String) {
        val t = q.trim()
        if (t.length < 2) return
        recentSearches = listOf(t) + recentSearches.filter { !it.equals(t, ignoreCase = true) }
    }

    /**
     * The household token, encrypted on the device with an AndroidKeyStore key
     * (same seal as the live login) and excluded from backup. Older builds kept
     * it in plain text under "house"; it is migrated on first read and the
     * plain copy removed.
     */
    @Volatile private var houseCache: String? = null
    var houseToken: String
        get() {
            houseCache?.let { return it }
            val sealed = sp.getString("house_enc", null)
            val opened = sealed?.let { openSeal(it) }
            if (opened != null) {
                houseCache = opened
                return opened
            }
            val legacy = sp.getString("house", "") ?: ""
            if (legacy.isNotBlank()) houseToken = legacy // migrates + clears the plain copy
            return legacy
        }
        set(v) {
            houseCache = v
            val e = sp.edit().remove("house")
            if (v.isBlank()) e.remove("house_enc") else e.putString("house_enc", seal(v))
            e.apply()
        }

    private fun sealKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("5broz.house", null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder("5broz.house", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return g.generateKey()
    }

    private fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, sealKey()) }
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun openSeal(sealed: String): String? = runCatching {
        val (iv, body) = sealed.split(":", limit = 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, sealKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(body, Base64.NO_WRAP)))
    }.getOrNull()

    /** When this profile's synced settings last changed on this device (see Sync). */
    var syncTs: Long
        get() = sp.getLong(k("syncTs"), 0L)
        set(v) = sp.edit().putLong(k("syncTs"), v).apply()

    var gatePassed: Boolean
        get() = sp.getBoolean("gate", false)
        set(v) = sp.edit().putBoolean("gate", v).apply()

    var profileId: String?
        get() = sp.getString("pid", null)
        set(v) = sp.edit().putString("pid", v).apply()

    var profileName: String
        get() = sp.getString("pname", "") ?: ""
        set(v) = sp.edit().putString("pname", v).apply()

    /** downloads wait for Wi-Fi instead of using mobile data */
    var downloadWifiOnly: Boolean
        get() = sp.getBoolean("dl_wifi", false)
        set(v) = sp.edit().putBoolean("dl_wifi", v).apply()

    /** a downloaded film or episode is removed from the device once it's watched to the end */
    var deleteWatched: Boolean
        get() = sp.getBoolean("dl_delwatched", false)
        set(v) = sp.edit().putBoolean("dl_delwatched", v).apply()

    /** the last download speed seen on this device (bytes a second), to estimate times before starting */
    /** «جهّزني للسفر»: when the person leaves (epoch ms), 0 when none */
    var travelDeadline: Long
        get() = sp.getLong("dl_deadline", 0L)
        set(v) = sp.edit().putLong("dl_deadline", v).apply()

    /** the last time the downloads page was looked at: what finished after it is «جديد» */
    var downloadsSeenAt: Long
        get() = sp.getLong("dl_seen", 0L)
        set(v) = sp.edit().putLong("dl_seen", v).apply()

    /** the newest finish already announced on screen (so each is said once, when the app is in front) */
    var downloadsToldAt: Long
        get() = sp.getLong("dl_told", 0L)
        set(v) = sp.edit().putLong("dl_told", v).apply()

    var lastDownloadSpeed: Long
        get() = sp.getLong("dl_speed", 0L)
        set(v) = sp.edit().putLong("dl_speed", v).apply()

    var profileKids: Boolean
        get() = sp.getBoolean("pkids", false)
        set(v) = sp.edit().putBoolean("pkids", v).apply()

    var profileFamily: Boolean
        get() = sp.getBoolean("pfamily", false)
        set(v) = sp.edit().putBoolean("pfamily", v).apply()

    var profileAvatar: String
        get() = sp.getString("pavatar", "") ?: ""
        set(v) = sp.edit().putString("pavatar", v).apply()

    var profileSymbol: String
        get() = sp.getString("psymbol", "") ?: ""
        set(v) = sp.edit().putString("psymbol", v).apply()

    /** The chosen profile, for drawing its avatar. */
    fun current() = Profile(profileId ?: "", profileName, profileAvatar, profileSymbol, profileKids, profileFamily, false)

    fun choose(p: Profile) {
        profileAvatar = p.avatar ?: ""
        profileSymbol = p.symbol ?: ""
        profileId = p.id
        profileName = p.name
        profileKids = p.isKids
        profileFamily = p.family
        com.fivebroz.android.ui.Look.load() // each profile has its own colours
        Sync.pull() // favourites + subtitle settings from the family's other devices
    }

    fun clearProfile() {
        sp.edit().remove("pid").remove("pname").remove("pkids").remove("pfamily")
            .remove("pavatar").remove("psymbol").apply()
    }

    var seenDebridNotice: Boolean
        get() = sp.getBoolean("seenDebrid", false)
        set(v) = sp.edit().putBoolean("seenDebrid", v).apply()

    // Per-profile player preferences.
    private fun k(name: String) = "${profileId ?: "x"}.$name"
    var subLang: String // "ar", "en" or "off"
        get() = sp.getString(k("subLang"), "ar") ?: "ar"
        set(v) = sp.edit().putString(k("subLang"), v).apply().also { Sync.dirty() }
    var subScale: Float
        get() = sp.getFloat(k("subScale"), 1.1f)
        set(v) = sp.edit().putFloat(k("subScale"), v).apply().also { Sync.dirty() }

    /** Subtitle delay chosen for one video (Nuvio keeps it per profile and per video). */
    fun subDelay(videoId: String): Float = sp.getFloat(k("delay.$videoId"), 0f)
    fun setSubDelay(videoId: String, v: Float) = sp.edit().putFloat(k("delay.$videoId"), v).apply()

    /** Subtitle look: text colour, a dark box behind it, height above the bottom (0–0.35). */
    /** The subtitle typeface (see SubFonts). */
    var subFont: String
        get() = sp.getString(k("subFont"), "plex") ?: "plex"
        set(v) = sp.edit().putString(k("subFont"), v).apply().also { Sync.dirty() }
    /** Stop the film while the subtitle panel is open. */
    var subPausePicking: Boolean
        get() = sp.getBoolean(k("subPausePicking"), false)
        set(v) = sp.edit().putBoolean(k("subPausePicking"), v).apply().also { Sync.dirty() }
    var subColor: String
        get() = sp.getString(k("subColor"), "white") ?: "white"
        set(v) = sp.edit().putString(k("subColor"), v).apply().also { Sync.dirty() }
    var subBox: Boolean
        get() = sp.getBoolean(k("subBox"), false)
        set(v) = sp.edit().putBoolean(k("subBox"), v).apply().also { Sync.dirty() }
    var subPos: Float
        get() = sp.getFloat(k("subPos"), 0.08f)
        set(v) = sp.edit().putFloat(k("subPos"), v).apply().also { Sync.dirty() }
    /** TV: switch the screen to the film's frame rate (smoother motion). */
    var matchFrameRate: Boolean
        get() = sp.getBoolean("matchFps", true)
        set(v) = sp.edit().putBoolean("matchFps", v).apply()
    var nightMode: Boolean
        get() = sp.getBoolean(k("night"), false)
        set(v) = sp.edit().putBoolean(k("night"), v).apply()

    /** One-time hints ("hold for 2×"…) shown once per device. */
    fun tipSeen(key: String) = sp.getBoolean("tip.$key", false)
    fun setTipSeen(key: String) = sp.edit().putBoolean("tip.$key", true).apply()

    // ---- look & behaviour (Settings) ----
    /** -1 = the profile's default (gold; warm amber for kids). */
    var accent: Int
        get() = sp.getInt(k("accent"), -1)
        set(v) = sp.edit().putInt(k("accent"), v).apply()
    var amoled: Boolean
        get() = sp.getBoolean(k("amoled"), false)
        set(v) = sp.edit().putBoolean(k("amoled"), v).apply()
    /** Accessibility: interface text size step 0=عادي 1=كبير 2=أكبر (per profile). */
    var fontScaleStep: Int
        get() = sp.getInt(k("fontStep"), 0).coerceIn(0, 2)
        set(v) = sp.edit().putInt(k("fontStep"), v.coerceIn(0, 2)).apply()
    /** Accessibility: brighter secondary text and stronger focus borders. */
    var highContrast: Boolean
        get() = sp.getBoolean(k("contrast"), false)
        set(v) = sp.edit().putBoolean(k("contrast"), v).apply()
    /** Goal/kickoff alerts for followed clubs & leagues, checked locally (see FootballAlerts). */
    var footballAlerts: Boolean
        get() = sp.getBoolean(k("fbAlerts"), true)
        set(v) = sp.edit().putBoolean(k("fbAlerts"), v).apply()
    /** Home cards: "poster" (tall) or "wide" (landscape). */
    var cardStyle: String
        get() = sp.getString(k("cards"), "poster") ?: "poster"
        set(v) = sp.edit().putString(k("cards"), v).apply()
    var hiddenRows: Set<String>
        get() = sp.getStringSet(k("hiddenRows"), emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet(k("hiddenRows"), v).apply()
    /** Home row titles in the order the person chose (others keep their place after). */
    var rowOrder: List<String>
        get() = (sp.getString(k("rowOrder"), "") ?: "").split("\n").filter { it.isNotBlank() }
        set(v) = sp.edit().putString(k("rowOrder"), v.joinToString("\n")).apply()
    /** "auto" = fastest source starts by itself; "manual" = always show the list. */
    var streamMode: String
        get() = sp.getString(k("streamMode"), "auto") ?: "auto"
        set(v) = sp.edit().putString(k("streamMode"), v).apply()
    /** Try the source that worked last time for this video first. */
    /** Where this profile stopped in a video, kept on the device too, so a downloaded film starts there without asking the network. */
    fun localResume(videoId: String): Pair<Long, Long>? =
        sp.getString(k("resume.$videoId"), null)?.split(',')?.let { (it[0].toLongOrNull() ?: return null) to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
    fun setLocalResume(videoId: String, pos: Long, dur: Long) = sp.edit().putString(k("resume.$videoId"), "$pos,$dur").apply()

    fun lastSource(videoId: String): String? = sp.getString("last.$videoId", null)
    fun setLastSource(videoId: String, key: String) = sp.edit().putString("last.$videoId", key).apply()
    var trailerBackground: Boolean
        get() = sp.getBoolean("trailerBg", false)
        set(v) = sp.edit().putBoolean("trailerBg", v).apply()
    /** The home tab this profile was on last ("" = everything). */
    /** Kinds of home this profile hid from the top bar (Settings → الرئيسية); "الكل" always stays. */
    var hiddenTabs: Set<String>
        get() = sp.getStringSet(k("hiddenTabs"), emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet(k("hiddenTabs"), v).apply()
    var homeTab: String
        get() = sp.getString(k("homeTab"), "") ?: ""
        set(v) = sp.edit().putString(k("homeTab"), v).apply()
    var heroTrailer: Boolean
        get() = sp.getBoolean("heroTrailer", true)
        set(v) = sp.edit().putBoolean("heroTrailer", v).apply()
    var screensaver: Boolean
        get() = sp.getBoolean("saver", true)
        set(v) = sp.edit().putBoolean("saver", v).apply()

    /** Blur pictures of episodes not watched yet (no spoilers). */
    var spoilerBlur: Boolean
        get() = sp.getBoolean(k("spoiler"), false)
        set(v) = sp.edit().putBoolean(k("spoiler"), v).apply()

    fun forgetSearch(q: String) {
        recentSearches = recentSearches.filter { it != q }
    }

    /** Show English under the Arabic line. */
    /** The old libtorrent engine instead of TorrServer (whole device, for comparing). */
    var oldEngine: Boolean
        get() = sp.getBoolean("oldEngine", false)
        set(v) = sp.edit().putBoolean("oldEngine", v).putBoolean("engineChosen", true).apply()
    /** The engine was picked by hand in Settings: no taking turns. */
    val engineChosen: Boolean get() = sp.getBoolean("engineChosen", false)
    /** True for TorrServer, false for libtorrent, alternating from one torrent play to the next. */
    fun nextEngineTurn(): Boolean {
        val n = sp.getInt("engineTurn", 0)
        sp.edit().putInt("engineTurn", n + 1).apply()
        return n % 2 == 0
    }
    var subSecond: Boolean
        get() = sp.getBoolean(k("subSecond"), false)
        set(v) = sp.edit().putBoolean(k("subSecond"), v).apply().also { Sync.dirty() }
    /** Audio language picked for a series, kept for its next episodes. */
    fun audioLang(metaId: String): String? = sp.getString(k("audio.$metaId"), null)
    fun setAudioLang(metaId: String, v: String?) = sp.edit().putString(k("audio.$metaId"), v).apply()
}

/** A title another member recommended, with their name and word. */
data class Rec(val id: String, val item: Preview, val from: String, val note: String?)

data class Profile(
    val id: String,
    val name: String,
    val avatar: String?, // "linear-gradient(...)" or a data:image URL
    val symbol: String?,
    val isKids: Boolean,
    val family: Boolean,
    /** Whether a PIN is set. The PIN itself never reaches the app. */
    val hasPin: Boolean,
)

data class Suggestion(
    val id: String,
    val item: Preview,
    val addedBy: String?,
    val votes: Int,
    val votedByMe: Boolean,
)

data class ResumeItem(val item: Preview, val videoId: String, val progress: Float, val leftSec: Int = 0)

/**
 * The household database (Supabase PostgREST). Same tables the website uses,
 * so progress, lists and profiles are shared between web, phone and TV.
 */
object Db {
    const val URL = "https://tnaswphvdieoifaiudhz.supabase.co/rest/v1"

    // Public anon key (already shipped in the website bundle).
    const val KEY =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InRuYXN3cGh2ZGllb2lmYWl1ZGh6Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTM1NTc3MTksImV4cCI6MjEwOTEzMzcxOX0.e88g7l60jaYGJXmgavGtKq2zz8gUdr1K7DNP6AEynWs"

    /** Every database request carries the household token (given by the server after the access code). */
    val headers: Map<String, String>
        get() = Prefs.houseToken.let { t ->
            if (t.isBlank()) mapOf("apikey" to KEY, "Authorization" to "Bearer $KEY")
            else mapOf("apikey" to KEY, "Authorization" to "Bearer $KEY", "x-house" to t)
        }

    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun select(path: String): JSONArray = JSONArray(Net.get("$URL/$path", headers))

    private suspend fun upsert(table: String, conflict: String, row: JSONObject) {
        Net.send(
            "POST",
            "$URL/$table?on_conflict=$conflict",
            JSONArray().put(row).toString(),
            headers + mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"),
        )
    }

    private val pid: String? get() = Prefs.profileId?.takeIf { it != "guest" }

    /** Subtitle timing someone in the family fixed for this exact file and subtitle (offset s, scale, who). */
    data class SharedSync(val offset: Float, val scale: Double, val by: String?)

    suspend fun sharedSync(key: String): SharedSync? = try {
        select("sub_offsets?select=offset_sec,scale,by_name&key=eq.${q(key)}").optJSONObject(0)?.let {
            SharedSync(it.optDouble("offset_sec", 0.0).toFloat(), it.optDouble("scale", 1.0), it.optString("by_name").takeIf { n -> n.isNotBlank() && n != "null" })
        }
    } catch (_: Exception) { null }

    suspend fun saveSharedSync(key: String, offset: Float, scale: Double) {
        runCatching {
            upsert("sub_offsets", "key", JSONObject().put("key", key).put("offset_sec", offset.toDouble()).put("scale", scale)
                .put("by_name", Prefs.profileName.takeIf { it.isNotBlank() } ?: JSONObject.NULL).put("updated_at", java.time.Instant.now().toString()))
        }
    }

    // ---------- profiles (through our server: the PIN never reaches the app) ----------

    private val houseHeaders: Map<String, String>
        get() = Prefs.houseToken.takeIf { it.isNotBlank() }?.let { mapOf("x-house" to it) } ?: emptyMap()

    private fun parseProfile(o: JSONObject): Profile? {
        val id = o.str("id") ?: return null
        return Profile(
        id = id,
        name = o.str("name") ?: "",
        avatar = o.str("avatar"),
        symbol = o.str("symbol"),
        isKids = o.bool("is_kids"),
        family = o.bool("family"),
        hasPin = o.optBoolean("has_pin", false),
        )
    }

    private suspend fun profileAction(body: JSONObject): JSONObject =
        JSONObject(Net.send("POST", "${Net.SITE}/api/profiles", body.toString(), houseHeaders))

    suspend fun profiles(): List<Profile> =
        JSONObject(Net.get("${Net.SITE}/api/profiles", houseHeaders))
            .optJSONArray("profiles").mapObjects(::parseProfile)

    /** The server checks the PIN (with its own lockout/cool-down); we only learn yes/no/wait. */
    sealed interface PinResult {
        data object Ok : PinResult
        data object Wrong : PinResult
        data class RateLimited(val retryAfterSec: Int) : PinResult
        data object Failed : PinResult // no network / server trouble: not the person's fault
    }

    suspend fun verifyPin(id: String, pin: String): PinResult = try {
        val o = profileAction(JSONObject().put("action", "verify").put("id", id).put("pin", pin))
        when {
            o.optBoolean("ok") -> PinResult.Ok
            o.optString("error") == "rate" -> PinResult.RateLimited(o.optInt("retryAfterSec", 60))
            o.optString("error").isNotBlank() -> PinResult.Failed
            else -> PinResult.Wrong
        }
    } catch (_: Exception) {
        PinResult.Failed
    }

    private fun profileBody(p: Profile, newPin: String?, clearPin: Boolean): JSONObject {
        val body = JSONObject()
            .put("name", p.name)
            .put("avatar", p.avatar ?: JSONObject.NULL)
            .put("symbol", p.symbol ?: JSONObject.NULL)
            .put("is_kids", p.isKids)
            .put("family", p.family)
        // No pin field = keep the current one (the app never receives it to resend).
        if (newPin != null) body.put("pin", newPin)
        if (clearPin) body.put("clearPin", true)
        return body
    }

    suspend fun createProfile(p: Profile, newPin: String?): Profile? = try {
        profileAction(profileBody(p, newPin, false).put("action", "create"))
            .optJSONObject("profile")?.let(::parseProfile)
    } catch (_: Exception) {
        null
    }

    suspend fun updateProfile(p: Profile, newPin: String?, clearPin: Boolean): Boolean = try {
        profileAction(profileBody(p, newPin, clearPin).put("action", "update").put("id", p.id))
            .optJSONObject("profile") != null
    } catch (_: Exception) {
        false
    }

    suspend fun deleteProfile(id: String): Boolean = try {
        profileAction(JSONObject().put("action", "delete").put("id", id)).optBoolean("ok")
    } catch (_: Exception) {
        false
    }

    // ---------- per-profile sync (live favourites + subtitle settings; see Sync) ----------

    /** The synced blob, or (null, true) while the profile_sync table doesn't exist yet. */
    suspend fun syncGet(profileId: String): Pair<JSONObject?, Boolean> {
        val o = profileAction(JSONObject().put("action", "sync-get").put("profileId", profileId))
        return o.optJSONObject("sync") to o.optBoolean("unavailable", false)
    }

    suspend fun syncPut(profileId: String, data: JSONObject) {
        profileAction(JSONObject().put("action", "sync-put").put("profileId", profileId).put("data", data))
    }

    // ---------- watch progress ----------

    data class YearRecap(val year: Int, val titles: Int, val episodes: Int, val hours: Int, val top: Preview?, val topCount: Int, val films: Int)

    /** "ملخص 5broz": what this profile watched since 1 January. */
    suspend fun yearRecap(): YearRecap? {
        val p = pid ?: return null
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        return try {
            val rows = select(
                "watch_progress?select=meta_id,video_id,type,name,poster,position_sec,duration_sec,finished" +
                    "&profile_id=eq.${q(p)}&updated_at=gte.$year-01-01&limit=2000",
            )
            var secs = 0L
            var episodes = 0
            var films = 0
            val perTitle = HashMap<String, Pair<Preview, Int>>()
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                val meta = r.str("meta_id") ?: continue
                val pos = r.optLong("position_sec", 0)
                if (pos < 120) continue
                secs += if (r.optBoolean("finished")) maxOf(pos, r.optLong("duration_sec", pos)) else pos
                val series = r.str("type") == "series"
                if (series) episodes++ else films++
                val prev = perTitle[meta]
                perTitle[meta] = (prev?.first ?: Preview(meta, if (series) "series" else "movie", r.str("name") ?: "", r.str("poster"))) to ((prev?.second ?: 0) + 1)
            }
            if (perTitle.isEmpty()) return YearRecap(year, 0, 0, 0, null, 0, 0)
            val top = perTitle.values.maxByOrNull { it.second }
            YearRecap(year, perTitle.size, episodes, (secs / 3600).toInt(), top?.first, top?.second ?: 0, films)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun continueWatching(): List<ResumeItem> = continueWatchingOrNull() ?: emptyList()

    /** «كمّل», or null when it couldn't be read (a slow or failed request): the caller keeps what it had. */
    suspend fun continueWatchingOrNull(): List<ResumeItem>? {
        // test builds only: the emulator run has no history, so it can ask for one to see "كمّل"
        if (com.fivebroz.android.BuildConfig.DEBUG && java.io.File("/data/local/tmp/5broz-fake-resume").exists()) {
            return listOf(
                ResumeItem(Preview("tt0111161", "movie", "الخلاص من شاوشانك"), "tt0111161", 0.36f),
                ResumeItem(Preview("tt0903747", "series", "بريكنج باد"), "tt0903747:1:3", 0.6f),
            )
        }
        val p = pid ?: return emptyList()
        return try {
            select(
                "watch_progress?select=meta_id,video_id,type,name,poster,position_sec,duration_sec" +
                    // all of it, however old (one card per title below), like Stremio's own row
                    "&profile_id=eq.${q(p)}&finished=eq.false&position_sec=gte.30&order=updated_at.desc&limit=1000",
            ).mapObjects { r ->
                val metaId = r.str("meta_id") ?: return@mapObjects null
                val pos = r.optInt("position_sec", 0)
                val dur = r.optInt("duration_sec", 0)
                if (pos < 30) return@mapObjects null // skip accidental opens
                val ep = Regex(":(\\d+):(\\d+)$").find(r.str("video_id") ?: "")
                ResumeItem(
                    item = Preview(
                        id = metaId,
                        type = if (r.str("type") == "series") "series" else "movie",
                        name = r.str("name") ?: "",
                        poster = r.str("poster"),
                        // where the series was left: "م٥ ح٢٣"
                        badge = ep?.let { "م${it.groupValues[1]} ح${it.groupValues[2]}" },
                    ),
                    videoId = r.str("video_id") ?: metaId,
                    progress = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                    leftSec = if (dur > pos) dur - pos else 0,
                )
            }.distinctBy { it.item.id } // one card per title: its newest episode (rows come newest first)
        } catch (_: Exception) {
            null
        }
    }

    /** When this profile last watched anything of [metaId] (epoch ms), or null. */
    suspend fun lastWatchedAt(metaId: String): Long? {
        if (com.fivebroz.android.BuildConfig.DEBUG && java.io.File("/data/local/tmp/5broz-fake-resume").exists()) {
            return System.currentTimeMillis() - 30L * 86_400_000
        }
        val p = pid ?: return null
        return runCatching {
            select("watch_progress?select=updated_at&profile_id=eq.${q(p)}&meta_id=eq.${q(metaId)}&order=updated_at.desc&limit=1")
                .optJSONObject(0)?.str("updated_at")?.let { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }
        }.getOrNull()
    }

    /** Something watched on this day a year ago (or else a month ago): "في مثل هذا اليوم". */
    data class OnThisDay(val item: Preview, val when_: String, val episode: String?)

    suspend fun onThisDay(): OnThisDay? {
        if (com.fivebroz.android.BuildConfig.DEBUG && java.io.File("/data/local/tmp/5broz-fake-resume").exists()) {
            return OnThisDay(Preview("tt0903747", "series", "بريكنج باد"), "قبل سنة بالضبط", "الموسم 2، الحلقة 9")
        }
        val p = pid ?: return null
        fun day(c: java.util.Calendar): Pair<String, String> {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val a = f.format(c.time)
            c.add(java.util.Calendar.DAY_OF_MONTH, 1)
            return a to f.format(c.time)
        }
        val ago = listOf(
            "قبل سنة بالضبط" to java.util.Calendar.getInstance().apply { add(java.util.Calendar.YEAR, -1) },
            "قبل شهر بالضبط" to java.util.Calendar.getInstance().apply { add(java.util.Calendar.MONTH, -1) },
        )
        for ((label, c) in ago) {
            val (from, to) = day(c)
            val r = runCatching {
                select(
                    "watch_progress?select=meta_id,type,name,poster,season,episode,position_sec" +
                        "&profile_id=eq.${q(p)}&updated_at=gte.$from&updated_at=lt.$to&position_sec=gte.300" +
                        "&order=position_sec.desc&limit=1",
                ).optJSONObject(0)
            }.getOrNull() ?: continue
            val metaId = r.str("meta_id") ?: continue
            val ep = r.optInt("season", 0).takeIf { it > 0 }?.let { s -> "الموسم $s، الحلقة ${r.optInt("episode", 0)}" }
            return OnThisDay(
                Preview(metaId, if (r.str("type") == "series") "series" else "movie", r.str("name") ?: "", r.str("poster")),
                label,
                ep,
            )
        }
        return null
    }

    /** Whether this title is in the profile's continue-watching row. */
    suspend fun hasResume(metaId: String): Boolean {
        val p = pid ?: return false
        return try {
            select("watch_progress?select=video_id&profile_id=eq.${q(p)}&meta_id=eq.${q(metaId)}&finished=eq.false&position_sec=gte.30&limit=1").length() > 0
        } catch (_: Exception) {
            false
        }
    }

    /** Takes a title out of continue watching (keeps what was finished — episode check marks stay). */
    suspend fun clearResume(metaId: String): Boolean {
        val p = pid ?: return false
        return try {
            Net.send(
                "DELETE",
                "$URL/watch_progress?profile_id=eq.${q(p)}&meta_id=eq.${q(metaId)}&finished=eq.false",
                null,
                headers + mapOf("Prefer" to "return=minimal"),
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Where this video was left (seconds) and how long it is (0 if unknown). */
    suspend fun resumeInfo(videoId: String): Pair<Long, Long> {
        val p = pid ?: return 0L to 0L
        return try {
            val a = select("watch_progress?select=position_sec,duration_sec,finished&profile_id=eq.${q(p)}&video_id=eq.${q(videoId)}")
            val o = a.optJSONObject(0) ?: return 0L to 0L
            if (o.bool("finished")) 0L to 0L else o.optLong("position_sec", 0) to o.optLong("duration_sec", 0)
        } catch (_: Exception) {
            0L to 0L
        }
    }

    suspend fun resumePosition(videoId: String): Long {
        val p = pid ?: return 0
        return try {
            val a = select("watch_progress?select=position_sec,finished&profile_id=eq.${q(p)}&video_id=eq.${q(videoId)}")
            val o = a.optJSONObject(0) ?: return 0
            if (o.bool("finished")) 0 else o.optLong("position_sec", 0)
        } catch (_: Exception) {
            0
        }
    }

    suspend fun saveProgress(
        metaId: String,
        videoId: String,
        type: String,
        name: String,
        poster: String?,
        positionSec: Long,
        durationSec: Long,
    ) {
        val p = pid ?: return
        val finished = durationSec > 0 && positionSec >= durationSec * 0.92
        try {
            upsert(
                "watch_progress", "profile_id,video_id",
                JSONObject()
                    .put("profile_id", p)
                    .put("meta_id", metaId)
                    .put("video_id", videoId)
                    .put("type", type)
                    .put("name", name)
                    .put("poster", poster ?: JSONObject.NULL)
                    .put("position_sec", positionSec)
                    .put("duration_sec", if (durationSec > 0) durationSec else JSONObject.NULL)
                    .put("finished", finished)
                    .put("updated_at", Instant.now().toString()),
            )
        } catch (_: Exception) {
        }
    }

    /** Video ids this profile has finished (for episode check marks). */
    suspend fun finishedIds(metaId: String): Set<String> {
        val p = pid ?: return emptySet()
        return try {
            select("watch_progress?select=video_id&profile_id=eq.${q(p)}&meta_id=eq.${q(metaId)}&finished=eq.true")
                .mapObjects { it.str("video_id") }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    // ---------- tonight: suggestions + votes (shared with the website) ----------

    suspend fun suggestions(): List<Suggestion> = try {
        val sugs = select("watch_suggestions?select=id,meta_id,type,name,poster,added_by&order=created_at.desc")
        val votes = select("watch_votes?select=suggestion_id,profile_id")
        val me = pid
        val counts = HashMap<String, Int>()
        val mine = HashSet<String>()
        for (i in 0 until votes.length()) {
            val v = votes.optJSONObject(i) ?: continue
            val sid = v.str("suggestion_id") ?: continue
            counts[sid] = (counts[sid] ?: 0) + 1
            if (me != null && v.str("profile_id") == me) mine += sid
        }
        sugs.mapObjects { o ->
            val id = o.str("id") ?: return@mapObjects null
            Suggestion(
                id = id,
                item = Preview(
                    id = o.str("meta_id") ?: return@mapObjects null,
                    type = if (o.str("type") == "series") "series" else "movie",
                    name = o.str("name") ?: "",
                    poster = o.str("poster"),
                ),
                addedBy = o.str("added_by"),
                votes = counts[id] ?: 0,
                votedByMe = id in mine,
            )
        }.sortedByDescending { it.votes }
    } catch (_: Exception) {
        emptyList()
    }

    /** «ترشيحات الأعضاء»: what the others recommended to this profile (or to everyone), newest first,
     *  without the ones it dismissed or already finished. */
    suspend fun recsForMe(): List<Rec> = try {
        val me = pid ?: return emptyList()
        val rows = select("recommendations?select=id,from_profile,to_profile,meta_id,type,name,poster,background,note,created_at" +
            "&or=(to_profile.eq.${q(me)},to_profile.is.null)&from_profile=neq.${q(me)}&order=created_at.desc&limit=40")
        val gone = select("recommendation_dismissals?select=recommendation_id&profile_id=eq.${q(me)}")
            .mapObjects { it.str("recommendation_id") }.toHashSet()
        val done = select("watch_progress?select=meta_id&profile_id=eq.${q(me)}&finished=is.true")
            .mapObjects { it.str("meta_id") }.toHashSet()
        val names = profiles().associate { it.id to it.name }
        val seen = HashSet<String>()
        rows.mapObjects { o ->
            val id = o.str("id") ?: return@mapObjects null
            val meta = o.str("meta_id") ?: return@mapObjects null
            if (id in gone || meta in done || !seen.add(meta)) return@mapObjects null
            Rec(
                id = id,
                item = Preview(meta, o.str("type") ?: "movie", o.str("name") ?: "", poster = o.str("poster"), background = o.str("background")),
                from = names[o.str("from_profile")] ?: "",
                note = o.str("note")?.takeIf { it.isNotBlank() },
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** Recommend a title to some profiles (an empty list = everyone), with a word or not. */
    suspend fun recommend(item: Preview, to: List<String>, note: String?): Boolean = try {
        val me = pid ?: throw IllegalStateException("no profile")
        val arr = JSONArray()
        for (t in to.ifEmpty { listOf<String?>(null) }) arr.put(
            JSONObject().put("from_profile", me).put("to_profile", t ?: JSONObject.NULL)
                .put("meta_id", item.id).put("type", item.type).put("name", item.name)
                .put("poster", item.poster ?: JSONObject.NULL).put("background", item.background ?: JSONObject.NULL)
                .put("note", note?.trim()?.take(140)?.ifBlank { null } ?: JSONObject.NULL),
        )
        Net.send("POST", "$URL/recommendations", arr.toString(), headers + mapOf("Prefer" to "return=minimal"))
        true
    } catch (_: Exception) {
        false
    }

    suspend fun dismissRec(id: String) {
        val me = pid ?: return
        try {
            Net.send("POST", "$URL/recommendation_dismissals", JSONArray().put(JSONObject().put("recommendation_id", id).put("profile_id", me)).toString(),
                headers + mapOf("Prefer" to "resolution=ignore-duplicates,return=minimal"))
        } catch (_: Exception) {
        }
    }

    suspend fun suggest(item: Preview): Boolean = try {
        Net.send(
            "POST", "$URL/watch_suggestions?on_conflict=meta_id",
            JSONArray().put(
                JSONObject().put("meta_id", item.id).put("type", item.type).put("name", item.name)
                    .put("poster", item.poster ?: JSONObject.NULL)
                    .put("added_by", Prefs.profileName.ifBlank { null } ?: JSONObject.NULL),
            ).toString(),
            headers + mapOf("Prefer" to "resolution=ignore-duplicates,return=minimal"),
        )
        true
    } catch (_: Exception) {
        false
    }

    suspend fun removeSuggestion(id: String) {
        try {
            Net.send("DELETE", "$URL/watch_suggestions?id=eq.${q(id)}", null, headers)
        } catch (_: Exception) {
        }
    }

    suspend fun toggleVote(suggestionId: String, voted: Boolean) {
        val p = pid ?: return
        try {
            if (voted) {
                Net.send("DELETE", "$URL/watch_votes?suggestion_id=eq.${q(suggestionId)}&profile_id=eq.${q(p)}", null, headers)
            } else {
                Net.send(
                    "POST", "$URL/watch_votes",
                    JSONArray().put(JSONObject().put("suggestion_id", suggestionId).put("profile_id", p)).toString(),
                    headers + mapOf("Prefer" to "return=minimal"),
                )
            }
        } catch (_: Exception) {
        }
    }

    // ---------- ratings: 1 = liked, -1 = not for me ----------

    suspend fun rating(metaId: String): Int {
        val p = pid ?: return 0
        return try {
            select("ratings?select=value&profile_id=eq.${q(p)}&meta_id=eq.${q(metaId)}").optJSONObject(0)?.optInt("value") ?: 0
        } catch (_: Exception) {
            0
        }
    }

    /** The newest title this profile liked (رهيب first) and everything it didn't. */
    suspend fun ratingTaste(): Pair<String?, Set<String>> {
        val p = pid ?: return null to emptySet()
        return try {
            val rows = select("ratings?select=meta_id,value&profile_id=eq.${q(p)}&order=created_at.desc&limit=200")
                .mapObjects { r -> (r.str("meta_id") ?: return@mapObjects null) to r.optInt("value") }
            val liked = rows.firstOrNull { it.second >= 2 }?.first ?: rows.firstOrNull { it.second == 1 }?.first
            liked to rows.filter { it.second < 0 }.map { it.first }.toSet()
        } catch (_: Exception) {
            null to emptySet()
        }
    }

    suspend fun setRating(metaId: String, value: Int) {
        val p = pid ?: return
        try {
            if (value == 0) Net.send("DELETE", "$URL/ratings?profile_id=eq.${q(p)}&meta_id=eq.${q(metaId)}", null, headers)
            else upsert("ratings", "profile_id,meta_id", JSONObject().put("profile_id", p).put("meta_id", metaId).put("value", value))
        } catch (_: Exception) {
        }
    }

    // ---------- addons (shared by the whole household, like Stremio / Nuvio) ----------

    data class Addon(val url: String, val name: String, val enabled: Boolean = true, val position: Int = 0, val catalogs: Boolean = true)

    @Volatile private var addonCache: Pair<Long, List<String>>? = null

    suspend fun addons(): List<Addon> = try {
        select("household_addons?select=url,name,enabled,position,catalogs&order=position.asc,added_at.asc").mapObjects { r ->
            Addon(
                r.str("url") ?: return@mapObjects null, r.str("name") ?: "",
                enabled = r.optBoolean("enabled", true), position = r.optInt("position", 0), catalogs = r.optBoolean("catalogs", true),
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** Addon URLs for stream requests (cached a few minutes). */
    suspend fun addonUrls(): List<String> {
        addonCache?.let { (at, list) -> if (System.currentTimeMillis() - at < 5 * 60_000) return list }
        var list = addons().filter { it.enabled }.map { it.url }
        // CI only: a debug build can be pointed at a test addon without touching the household list.
        if (com.fivebroz.android.BuildConfig.DEBUG) Prefs.testAddon?.let { list = list + it }
        addonCache = System.currentTimeMillis() to list
        return list
    }

    suspend fun addAddon(url: String, name: String): Boolean = try {
        upsert(
            "household_addons", "url",
            JSONObject().put("url", url).put("name", name).put("added_by", Prefs.profileName.ifBlank { null } ?: JSONObject.NULL),
        )
        addonCache = null
        true
    } catch (_: Exception) {
        false
    }

    /** Turn an addon on/off, show its catalogs on the home page or not, or move it. */
    suspend fun updateAddon(url: String, enabled: Boolean? = null, position: Int? = null, catalogs: Boolean? = null) {
        val o = JSONObject()
        enabled?.let { o.put("enabled", it) }
        position?.let { o.put("position", it) }
        catalogs?.let { o.put("catalogs", it) }
        try {
            Net.send("PATCH", "$URL/household_addons?url=eq.${q(url)}", o.toString(), headers + mapOf("Prefer" to "return=minimal"))
        } catch (_: Exception) {
        }
        addonCache = null
    }

    /** "Watched": closes it in continue watching and ticks its episodes. */
    suspend fun markWatched(item: Preview): Boolean {
        val p = pid ?: return false
        return try {
            Net.send(
                "PATCH", "$URL/watch_progress?profile_id=eq.${q(p)}&meta_id=eq.${q(item.id)}&finished=eq.false",
                JSONObject().put("finished", true).toString(), headers + mapOf("Prefer" to "return=minimal"),
            )
            if (item.type == "movie") saveProgress(item.id, item.id, item.type, item.name, item.poster, 1, 1)
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun removeAddon(url: String) {
        try {
            Net.send("DELETE", "$URL/household_addons?url=eq.${q(url)}", null, headers)
        } catch (_: Exception) {
        }
        addonCache = null
    }

    // ---------- my list ----------

    suspend fun library(): List<Preview> {
        // test builds only: a few saved titles so the emulator run can see «قائمتي» and its filters
        if (com.fivebroz.android.BuildConfig.DEBUG && java.io.File("/data/local/tmp/5broz-fake-library").exists()) {
            return listOf(
                Preview("tt0111161", "movie", "الخلاص من شاوشانك", "https://image.tmdb.org/t/p/w500/9cqNxx0GxF0bflZmeSMuL5tnGzr.jpg"),
                Preview("tt0903747", "series", "بريكنج باد", "https://image.tmdb.org/t/p/w500/ztkUQFLlC19CCMYHW9o1zWhJRNq.jpg"),
                Preview("tt0108778", "series", "أصدقاء", "https://image.tmdb.org/t/p/w500/lMqqaErxkHLpRoR2byygKhpvCLp.jpg"),
                Preview("tt0468569", "movie", "فارس الظلام", "https://image.tmdb.org/t/p/w500/qJ2tW6WMUDux911r6m7haRef0WH.jpg"),
            )
        }
        val p = pid ?: return emptyList()
        return try {
            select("library_items?select=meta_id,type,name,poster&profile_id=eq.${q(p)}&order=added_at.desc")
                .mapObjects { r ->
                    Preview(
                        id = r.str("meta_id") ?: return@mapObjects null,
                        type = if (r.str("type") == "series") "series" else "movie",
                        name = r.str("name") ?: "",
                        poster = r.str("poster"),
                    )
                }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Per title: being watched now, seen before, and when last touched (for «قائمتي»'s filters). */
    data class WatchState(val watching: Boolean, val seen: Boolean, val last: Long)

    suspend fun watchState(): Map<String, WatchState> {
        val p = pid ?: return emptyMap()
        return try {
            val rows = select("watch_progress?select=meta_id,finished,position_sec,updated_at&profile_id=eq.${q(p)}&order=updated_at.desc&limit=5000")
            val out = HashMap<String, WatchState>()
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                val id = r.str("meta_id") ?: continue
                val fin = r.bool("finished")
                val mid = !fin && r.optInt("position_sec", 0) >= 30
                val t = runCatching { Instant.parse(r.optString("updated_at")).toEpochMilli() }.getOrDefault(0L)
                val o = out[id]
                out[id] = WatchState(
                    watching = (o?.watching ?: false) || mid,
                    seen = (o?.seen ?: false) || fin,
                    last = maxOf(o?.last ?: 0L, t),
                )
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    suspend fun inLibrary(metaId: String): Boolean {
        val p = pid ?: return false
        return try {
            select("library_items?select=id&profile_id=eq.${q(p)}&meta_id=eq.${q(metaId)}").length() > 0
        } catch (_: Exception) {
            false
        }
    }

    /** Many rows at once (an import): one request per few hundred rows. */
    private suspend fun upsertMany(table: String, conflict: String, rows: List<JSONObject>) {
        rows.chunked(300).forEach { part ->
            Net.send(
                "POST",
                "$URL/$table?on_conflict=$conflict",
                JSONArray(part).toString(),
                headers + mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"),
            )
        }
    }

    /** What came over from Stremio / Nuvio: My List, where each thing stopped, what was finished. */
    suspend fun importAll(library: JSONArray, progress: JSONArray, watched: JSONArray, mirror: Boolean = false) {
        val p = pid ?: throw IllegalStateException("اختر ملفك أولاً.")
        val now = Instant.now()
        fun objs(a: JSONArray) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        // the date it carries from where it came (Stremio/Trakt), never one in the future
        fun at(o: JSONObject, fallback: Instant): String =
            (o.optString("at").takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { Instant.parse(it) }.getOrNull() }
                ?.takeIf { it.isBefore(now) } ?: fallback).toString()
        upsertMany(
            "library_items", "profile_id,meta_id",
            objs(library).map {
                JSONObject().put("profile_id", p).put("meta_id", it.getString("id")).put("type", it.optString("type", "movie"))
                    .put("name", it.optString("name")).put("poster", it.opt("poster") ?: JSONObject.NULL).put("added_at", at(it, now))
            },
        )
        // finished first, then the paused ones on top (an episode can't be both)
        upsertMany(
            "watch_progress", "profile_id,video_id",
            objs(watched).mapIndexed { i, it ->
                JSONObject().put("profile_id", p).put("meta_id", it.getString("metaId")).put("video_id", it.getString("videoId"))
                    .put("type", it.optString("type", "movie")).put("name", it.optString("name")).put("poster", it.opt("poster") ?: JSONObject.NULL)
                    .put("position_sec", 1).put("duration_sec", 1).put("finished", true)
                    .put("updated_at", at(it, now.minusSeconds(86400L * 30 + i)))
            },
        )
        upsertMany(
            "watch_progress", "profile_id,video_id",
            objs(progress).mapIndexed { i, it ->
                JSONObject().put("profile_id", p).put("meta_id", it.getString("metaId")).put("video_id", it.getString("videoId"))
                    .put("type", it.optString("type", "movie")).put("name", it.optString("name")).put("poster", it.opt("poster") ?: JSONObject.NULL)
                    .put("position_sec", it.optLong("position")).put("duration_sec", it.optLong("duration")).put("finished", false)
                    .put("updated_at", at(it, now.minusSeconds(86400L * 30 + i)))
            },
        )
        if (!mirror) return
        // Mirror: whatever this profile had here that isn't in the account it came from goes away.
        // Done after everything above is saved, so a failed import never leaves the profile empty.
        val keepTitles = objs(library).map { it.getString("id") }.toSet()
        val keepVideos = (objs(watched) + objs(progress)).map { it.getString("videoId") }.toSet()
        // the server hands out at most a thousand rows at a time: read them all, page by page
        suspend fun all(path: String, col: String): List<String> {
            val out = ArrayList<String>()
            var from = 0
            while (true) {
                val page = select("$path&order=$col.asc&limit=1000&offset=$from").mapObjects { it.str(col) }
                out += page
                if (page.size < 1000) break
                from += 1000
            }
            return out
        }
        val hadTitles = all("library_items?select=meta_id&profile_id=eq.${q(p)}", "meta_id")
        val hadVideos = all("watch_progress?select=video_id&profile_id=eq.${q(p)}", "video_id")
        suspend fun drop(table: String, col: String, ids: List<String>) = ids.chunked(40).forEach { part ->
            val list = part.joinToString(",") { "\"" + it.replace("\"", "") + "\"" }
            Net.send("DELETE", "$URL/$table?profile_id=eq.${q(p)}&$col=in.(${q(list)})", null, headers + mapOf("Prefer" to "return=minimal"))
        }
        // an empty side from the other account is more likely a hiccup than the truth: leave that side alone
        if (keepTitles.isNotEmpty()) drop("library_items", "meta_id", hadTitles.filter { it !in keepTitles })
        if (keepVideos.isNotEmpty()) drop("watch_progress", "video_id", hadVideos.filter { it !in keepVideos })
    }

    suspend fun setInLibrary(item: Preview, saved: Boolean) {
        val p = pid ?: return
        if (saved && item.type == "movie") Api.prepare("movie", item.id)
        try {
            if (saved) {
                upsert(
                    "library_items", "profile_id,meta_id",
                    JSONObject()
                        .put("profile_id", p)
                        .put("meta_id", item.id)
                        .put("type", item.type)
                        .put("name", item.name)
                        .put("poster", item.poster ?: JSONObject.NULL)
                        .put("added_at", Instant.now().toString()),
                )
            } else {
                Net.send("DELETE", "$URL/library_items?profile_id=eq.${q(p)}&meta_id=eq.${q(item.id)}", null, headers)
            }
        } catch (_: Exception) {
        }
    }
}
