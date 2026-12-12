package com.fivebroz.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * «مباشر»: live channels from the household's own IPTV subscription (Xtream Codes API).
 *
 * The server, user name and password are typed in on this device (or sent to it over the home
 * network from a phone that scanned its QR code) and kept only here, encrypted with a key that
 * never leaves the device (Android Keystore). They are never sent to 5broz's servers; the app
 * talks to the provider directly.
 */
object Live {
    data class Login(val server: String, val user: String, val pass: String)
    data class Category(val id: String, val name: String)
    data class Channel(
        val id: Long, val name: String, val logo: String?, val category: String, val num: Int,
        /** Catch-up days the provider advertises for this channel (0 = none). */
        val archiveDays: Int = 0,
    )
    data class Now(val now: String?, val next: String?)

    /** One programme from the provider's guide. Times are epoch milliseconds, device timezone. */
    data class Programme(
        val channelId: Long, val title: String, val desc: String,
        val start: Long, val end: Long,
    ) {
        fun isLive(now: Long = System.currentTimeMillis()) = now in start until end
        fun progress(now: Long = System.currentTimeMillis()): Float =
            if (end <= start) 0f else ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)

        /**
         * The commentator, only when the guide data itself names one («المعلق: …»,
         * «تعليق …», «بصوت …», "commentator: …"). Never guessed: most providers leave
         * this out, and then the UI simply does not show a commentator.
         */
        val commentator: String? get() {
            val text = "$title\n$desc"
            val patterns = listOf(
                Regex("""(?:المعلّ?ق|معلق المباراة)\s*[:：\-]?\s*([^\n|•·،,]{2,40})"""),
                Regex("""(?:تعليق|بصوت)\s*[:：\-]?\s*([^\n|•·،,]{2,40})"""),
                Regex("""(?i)(?:commentator|commentary)\s*[:：\-]?\s*([^\n|•·,]{2,40})"""),
            )
            for (p in patterns) {
                val m = p.find(text) ?: continue
                val name = m.groupValues[1].trim().trim('-', '–', ':', ' ')
                // a real name is short and has no digits or brackets
                if (name.length in 2..40 && name.none { it.isDigit() || it == '(' || it == ')' }) return name
            }
            return null
        }
    }

    data class Guide(val byChannel: Map<Long, List<Programme>>, val at: Long) {
        fun of(channelId: Long): List<Programme> = byChannel[channelId].orEmpty()
        fun current(channelId: Long, now: Long = System.currentTimeMillis()): Programme? =
            of(channelId).firstOrNull { it.isLive(now) }
        fun upcoming(channelId: Long, now: Long = System.currentTimeMillis()): List<Programme> =
            of(channelId).filter { it.end > now }
    }

    /** A match found in the guide: a programme on a sports channel, or one that reads like a match. */
    data class Match(val channel: Channel, val programme: Programme)

    data class Subscription(
        val status: String?, val expDate: Long?, val maxConnections: Int?,
        val activeConnections: Int?, val trial: Boolean,
    )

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
        guideMem = null
        cacheFile().delete()
        guideFile().delete()
    }

    fun forget() {
        sp.edit().remove("login").remove("sub").apply()
        loginCache = null
        mem = null
        guideMem = null
        cacheFile().delete()
        guideFile().delete()
    }

    /** "https://host:port" as typed (with or without http, with a trailing slash or a path). */
    fun normalize(server: String): String {
        var s = server.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        s = s.removeSuffix("/player_api.php").removeSuffix("/get.php")
        return s
    }

    /**
     * A subscription pasted as one link: the provider's get.php / player_api.php URL,
     * an m3u URL carrying username/password, or "server|user|pass" on one line.
     * Parsed on the device only; nothing is sent anywhere.
     */
    fun parseLink(text: String): Login? {
        val t = text.trim()
        if (t.isEmpty()) return null
        // server|user|pass (also with commas or newlines between the three)
        val parts = t.split('|', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size == 3 && !t.contains("username=")) {
            return Login(normalize(parts[0]), parts[1], parts[2])
        }
        val user = Regex("""[?&]username=([^&]+)""").find(t)?.groupValues?.get(1)
        val pass = Regex("""[?&]password=([^&]+)""").find(t)?.groupValues?.get(1)
        if (user != null && pass != null) {
            val base = t.substringBefore('?')
                .removeSuffix("/get.php").removeSuffix("/player_api.php")
                .removeSuffix("/playlist.m3u").removeSuffix(".m3u")
            if (base.contains("://")) {
                return Login(
                    normalize(base),
                    URLDecoder.decode(user, "UTF-8"),
                    URLDecoder.decode(pass, "UTF-8"),
                )
            }
        }
        return null
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun api(l: Login, action: String? = null, extra: String = "") =
        "${l.server}/player_api.php?username=${enc(l.user)}&password=${enc(l.pass)}" +
            (action?.let { "&action=$it" } ?: "") + extra

    // ---- subscription state (not secret: expiry and connection counts) ----
    val subscription: Subscription?
        get() = sp.getString("sub", null)?.let { s ->
            runCatching {
                val j = JSONObject(s)
                Subscription(
                    status = j.optString("status").takeIf { it.isNotBlank() },
                    expDate = j.optLong("exp", 0).takeIf { it > 0 },
                    maxConnections = j.optInt("max", 0).takeIf { it > 0 },
                    activeConnections = if (j.has("active")) j.optInt("active") else null,
                    trial = j.optBoolean("trial"),
                )
            }.getOrNull()
        }

    private fun keepSubscription(info: JSONObject) {
        val exp = info.optString("exp_date").toLongOrNull()?.times(1000)
            ?: info.optLong("exp_date", 0).takeIf { it > 0 }?.times(1000)
        val j = JSONObject()
            .put("status", info.optString("status"))
            .put("exp", exp ?: 0)
            .put("max", info.optString("max_connections").toIntOrNull() ?: info.optInt("max_connections"))
            .put("trial", info.optString("is_trial") == "1" || info.optInt("is_trial") == 1)
        if (info.has("active_cons")) {
            j.put("active", info.optString("active_cons").toIntOrNull() ?: info.optInt("active_cons"))
        }
        sp.edit().putString("sub", j.toString()).apply()
    }

    /** Checks a login before keeping it. Null when fine, otherwise what to tell the person. */
    suspend fun check(l: Login): String? = try {
        val o = JSONObject(Net.get(api(l)))
        val info = o.optJSONObject("user_info")
        when {
            info == null -> "السيرفر ما رد بشكل مفهوم. تأكد من الرابط."
            info.optInt("auth", 0) != 1 -> "اسم المستخدم أو كلمة المرور غلط."
            info.optString("status").let { it.isNotEmpty() && !it.equals("Active", true) } -> "الاشتراك غير فعّال عند المزوّد."
            else -> { keepSubscription(info); null }
        }
    } catch (e: Exception) {
        "ما قدرنا نوصل للسيرفر. تأكد من الرابط والنت."
    }

    /** Refresh expiry / connection counts for the saved login. Quiet on failure. */
    suspend fun refreshSubscription() {
        val l = login ?: return
        runCatching {
            val info = JSONObject(Net.get(api(l))).optJSONObject("user_info") ?: return
            keepSubscription(info)
        }
    }

    // ---- channels ----
    data class Lineup(val categories: List<Category>, val channels: List<Channel>, val at: Long)
    @Volatile private var mem: Lineup? = null

    private fun cacheFile() = File(app.filesDir, "live-lineup.json")

    /** The lineup: the copy kept from last time straight away, refreshed from the provider when older than 6 hours. */
    /** Memory only — never touches disk, safe to call while composing a tab. */
    fun peekLineup(): Lineup? = mem

    /** Memory only — never touches disk, safe to call while composing a tab. */
    fun peekGuide(): Guide? = guideMem

    /**
     * Parse the kept lineup + guide files once, off the main thread. Tab entry
     * used to read and JSON-parse both files (thousands of channels) inside
     * composition, freezing the whole app for seconds on a weak TV.
     */
    suspend fun warmCaches() = withContext(Dispatchers.IO) {
        runCatching { cached() }
        runCatching { cachedGuide() }
        Unit
    }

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
            val archive = if (j.optInt("tv_archive", 0) == 1 || j.optString("tv_archive") == "1") {
                j.optInt("tv_archive_duration", 0).takeIf { it > 0 } ?: 1
            } else 0
            Channel(
                id = id,
                name = j.optString("name").trim(),
                logo = j.optString("stream_icon").takeIf { it.startsWith("http") },
                category = j.optString("category_id"),
                num = j.optInt("num", i),
                archiveDays = archive,
            )
        }
        return Lineup(c, ch, o.optLong("at"))
    }

    /** Where a channel plays: the provider's MPEG-TS stream (what IPTV players use; HLS as a fallback). */
    fun url(ch: Channel, hls: Boolean = false): String? {
        val l = login ?: return null
        return "${l.server}/live/${enc(l.user)}/${enc(l.pass)}/${ch.id}.${if (hls) "m3u8" else "ts"}"
    }

    /** Catch-up for a past programme, when the provider advertises an archive for the channel. */
    fun catchupUrl(ch: Channel, p: Programme): String? {
        val l = login ?: return null
        if (ch.archiveDays <= 0) return null
        val fmt = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US)
        val minutes = ((p.end - p.start) / 60_000).coerceIn(1, 24 * 60)
        return "${l.server}/timeshift/${enc(l.user)}/${enc(l.pass)}/$minutes/${fmt.format(Date(p.start))}/${ch.id}.ts"
    }

    // ---- the guide (EPG) ----
    @Volatile private var guideMem: Guide? = null
    private fun guideFile() = File(app.filesDir, "live-guide.json")

    private fun decodeTitle(s: String?): String {
        if (s.isNullOrBlank()) return ""
        return runCatching { String(Base64.decode(s, Base64.DEFAULT)).trim() }.getOrNull()
            ?.takeIf { it.isNotBlank() && it.none { c -> c == '�' } } ?: s.trim()
    }

    private fun parseListings(channelId: Long, list: JSONArray): List<Programme> {
        val out = ArrayList<Programme>()
        for (i in 0 until list.length()) {
            val j = list.optJSONObject(i) ?: continue
            val title = decodeTitle(j.optString("title"))
            if (title.isBlank()) continue
            var start = j.optLong("start_timestamp", 0) * 1000
            var end = j.optLong("stop_timestamp", 0) * 1000
            if (start <= 0) start = parseGuideTime(j.optString("start"))
            if (end <= 0) end = parseGuideTime(j.optString("end"))
            if (start <= 0) continue
            if (end <= start) end = start + 3600_000
            out += Programme(channelId, title, decodeTitle(j.optString("description")), start, end)
        }
        return out.sortedBy { it.start }
    }

    private fun parseGuideTime(s: String): Long {
        if (s.isBlank()) return 0
        val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm")
        for (p in patterns) {
            val t = runCatching {
                SimpleDateFormat(p, Locale.US).apply { timeZone = TimeZone.getDefault() }.parse(s)?.time ?: 0
            }.getOrDefault(0)
            if (t > 0) return t
        }
        return 0
    }

    private suspend fun fetchGuideFor(l: Login, ch: Channel): List<Programme> {
        // short guide first (now + upcoming); some providers only answer the full table
        val short = runCatching {
            val o = JSONObject(Net.get(api(l, "get_short_epg", "&stream_id=${ch.id}&limit=12"), timeoutSec = 6))
            parseListings(ch.id, o.optJSONArray("epg_listings") ?: JSONArray())
        }.getOrDefault(emptyList())
        if (short.isNotEmpty()) return short
        return runCatching {
            val o = JSONObject(Net.get(api(l, "get_simple_data_table", "&stream_id=${ch.id}"), timeoutSec = 8))
            val all = parseListings(ch.id, o.optJSONArray("epg_listings") ?: JSONArray())
            val now = System.currentTimeMillis()
            all.filter { it.end > now - 6 * 3600_000L }.take(24)
        }.getOrDefault(emptyList())
    }

    /** The guide kept on the device, shown instantly while a fresh one loads behind it. */
    fun cachedGuide(): Guide? = guideMem ?: loadGuideFile()

    /**
     * The guide for the channels that matter (favourites, recent, sports) — never one
     * request per channel in a lineup of thousands, and never a blank screen waiting on
     * the slowest channel: the kept copy is handed over first, then each channel's fresh
     * programmes are merged in as they land. Every lookup has a short fuse.
     */
    suspend fun guideStreaming(
        channels: List<Channel>,
        force: Boolean = false,
        onProgress: (Guide) -> Unit,
    ): Guide = withContext(Dispatchers.IO) {
        val l = login ?: return@withContext Guide(emptyMap(), 0)
        val wanted = channels.distinctBy { it.id }.take(64)
        val cachedGuide = cachedGuide()
        if (cachedGuide != null) withContext(Dispatchers.Main) { onProgress(cachedGuide) }
        val fresh = !force && cachedGuide != null &&
            System.currentTimeMillis() - cachedGuide.at < 30 * 60_000L &&
            wanted.all { cachedGuide.byChannel.containsKey(it.id) }
        if (fresh) return@withContext cachedGuide!!

        // channels with nothing kept go first, so the schedule fills where it was empty
        val ordered = wanted.sortedBy { cachedGuide?.byChannel?.containsKey(it.id) == true }
        val merged = HashMap(cachedGuide?.byChannel ?: emptyMap())
        var lastEmit = 0L
        val sem = Semaphore(8)
        coroutineScope {
            ordered.map { ch ->
                async {
                    sem.withPermit {
                        val programmes = fetchGuideFor(l, ch)
                        synchronized(merged) { merged[ch.id] = programmes }
                        // Batch progress: one UI update per channel (48 of them)
                        // re-ran match/channel matching on the main thread each
                        // time and froze tab entry. Emit at most ~once a second.
                        val now = System.currentTimeMillis()
                        val emit = synchronized(merged) {
                            if (now - lastEmit >= 900) { lastEmit = now; true } else false
                        }
                        if (emit) {
                            val snapshot = Guide(HashMap(merged), now)
                            withContext(Dispatchers.Main) { onProgress(snapshot) }
                        }
                    }
                }
            }.awaitAll()
        }
        Guide(merged, System.currentTimeMillis()).also {
            guideMem = it
            val withProgrammes = merged.values.count { it.isNotEmpty() }
            SourceHealth.record(
                app, "live-guide", withProgrammes > 0,
                if (withProgrammes > 0) "وصل جدول $withProgrammes قناة" else ArabicErrors.describe("guide"),
            )
            saveGuideFile(it)
            withContext(Dispatchers.Main) { onProgress(it) }
        }
    }

    suspend fun guide(channels: List<Channel>, force: Boolean = false): Guide =
        guideStreaming(channels, force) {}

    private fun loadGuideFile(): Guide? {
        val f = guideFile()
        if (!f.exists()) return null
        return runCatching {
            val o = JSONObject(f.readText())
            val map = HashMap<Long, List<Programme>>()
            val chans = o.optJSONObject("chans") ?: JSONObject()
            val keys = chans.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val arr = chans.optJSONArray(k) ?: continue
                val list = ArrayList<Programme>()
                for (i in 0 until arr.length()) {
                    val j = arr.optJSONObject(i) ?: continue
                    list += Programme(
                        k.toLong(), j.optString("t"), j.optString("d"),
                        j.optLong("s"), j.optLong("e"),
                    )
                }
                map[k.toLong()] = list
            }
            Guide(map, o.optLong("at"))
        }.getOrNull()?.also { guideMem = it }
    }

    private fun saveGuideFile(g: Guide) {
        runCatching {
            val chans = JSONObject()
            for ((id, list) in g.byChannel) {
                val arr = JSONArray()
                for (p in list) {
                    arr.put(JSONObject().put("t", p.title).put("d", p.desc).put("s", p.start).put("e", p.end))
                }
                chans.put(id.toString(), arr)
            }
            guideFile().writeText(JSONObject().put("at", g.at).put("chans", chans).toString())
        }
    }

    /** What's on now/next for one channel (kept for the player overlay). */
    suspend fun now(ch: Channel): Now? {
        val g = runCatching { guide(listOf(ch)) }.getOrNull() ?: return null
        val list = g.upcoming(ch.id)
        val cur = g.current(ch.id)
        val next = list.firstOrNull { it.start > System.currentTimeMillis() }
        return Now(cur?.title ?: list.firstOrNull()?.title, next?.title)
    }

    // ---- matches ----
    private val sportWords = listOf(
        "رياض", "sport", "bein", "بي إن", "بين سبورت", "ssc", "الكأس", "alkass", "دوري",
        "كورة", "كرة", "football", "soccer", "champions", "premier", "laliga", "la liga",
        "serie a", "bundesliga", "ligue", "أبطال", "ابطال", "نايل سبورت", "on sport", "أون سبورت",
        "ad sport", "أبوظبي الرياضية", "dubai sport", "دبي الرياضية", "thmanyah", "ثمانية",
    )
    private val matchWords = listOf(
        "مباراة", "مباراه", "ضد", " vs ", " v ", "نهائي", "نصف النهائي", "ربع النهائي",
        "ديربي", "كلاسيكو", "match", "final", "semi-final", "quarter",
    )

    /** Guide filler that is not a programme at all — never shown as a match. */
    private val junkTitles = listOf(
        "end of transmission", "test channel", "test card", "no programme", "no program",
        "no information", "off air", "off-air", "closedown", "to be announced", "tba",
        "انتهى البث", "نهاية البث", "قناة اختبار", "لا يوجد برنامج", "بدون عنوان",
    )

    fun isJunkTitle(title: String): Boolean {
        val t = title.trim().lowercase()
        return t.length < 3 || junkTitles.any { it in t }
    }

    fun isSportsChannel(ch: Channel, categoryName: String?): Boolean {
        val text = "${ch.name} ${categoryName ?: ""}".lowercase()
        return sportWords.any { it in text }
    }

    /**
     * Today's matches from the guide: programmes on sports channels (or titled like a match)
     * that are live now or start before tomorrow ends. Sorted live first, then by start time.
     * The commentator appears only when the guide data names one (see [Programme.commentator]).
     */
    fun matches(lineup: Lineup, guide: Guide, now: Long = System.currentTimeMillis()): List<Match> {
        val catName = lineup.categories.associate { it.id to it.name }
        val dayEnd = now + 36 * 3600_000L
        val out = ArrayList<Match>()
        val byId = lineup.channels.associateBy { it.id }
        for ((chId, programmes) in guide.byChannel) {
            val ch = byId[chId] ?: continue
            if (programmes.isEmpty()) continue
            val sports = isSportsChannel(ch, catName[ch.category])
            for (p in programmes) {
                if (p.end < now - 30 * 60_000L || p.start > dayEnd) continue
                if (isJunkTitle(p.title)) continue
                val titled = matchWords.any { it in p.title.lowercase() } ||
                    "×" in p.title || " - " in p.title || " – " in p.title
                // A sports channel alone does not make every filler slot a match:
                // the title itself must read like one.
                if (titled) out += Match(ch, p)
            }
        }
        // the same match on several channels stays several cards: each is a way to watch it
        return out.sortedWith(
            compareByDescending<Match> { it.programme.isLive(now) }.thenBy { it.programme.start },
        )
    }

    /** Search programmes (and matches) by title, not only channel names. */
    fun searchProgrammes(lineup: Lineup, guide: Guide, query: String): List<Match> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        val byId = lineup.channels.associateBy { it.id }
        val now = System.currentTimeMillis()
        val out = ArrayList<Match>()
        for ((id, programmes) in guide.byChannel) {
            val ch = byId[id] ?: continue
            for (p in programmes) {
                if (p.end < now || isJunkTitle(p.title)) continue
                if (q in p.title.lowercase() || q in p.desc.lowercase()) out += Match(ch, p)
            }
        }
        return out.sortedBy { it.programme.start }.take(40)
    }

    // ---- favourites: ordered, per profile, on this device ----
    private fun profileKey(): String = runCatching { Prefs.profileId }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: "device"

    private fun favKey() = "fav.${profileKey()}"

    /** Ordered favourite channel ids for the current profile. */
    fun favourites(): List<Long> {
        val raw = sp.getString(favKey(), null)
        if (raw != null) return raw.split(',').mapNotNull { it.toLongOrNull() }
        // first run for this profile: inherit the old device-wide favourites
        val old = sp.getStringSet("fav", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }
        if (old.isNotEmpty()) setFavourites(old)
        return old
    }

    fun setFavourites(ids: List<Long>) {
        sp.edit().putString(favKey(), ids.distinct().joinToString(",")).apply()
        Sync.dirty() // favourites follow the profile to the family's other devices
    }

    fun isFavourite(id: Long) = id in favourites()

    fun toggleFavourite(id: Long) {
        val cur = favourites()
        setFavourites(if (id in cur) cur - id else cur + id)
    }

    /** Move a favourite one step in the family's own order. */
    fun moveFavourite(id: Long, step: Int) {
        val cur = favourites().toMutableList()
        val i = cur.indexOf(id)
        val j = i + step
        if (i < 0 || j !in cur.indices) return
        cur[i] = cur[j].also { cur[j] = cur[i] }
        setFavourites(cur)
    }

    // ---- hidden and locked ----
    private fun idSet(key: String): Set<Long> =
        sp.getString(key, "")!!.split(',').mapNotNull { it.toLongOrNull() }.toSet()

    private fun putIdSet(key: String, v: Set<Long>) =
        sp.edit().putString(key, v.joinToString(",")).apply()

    var hiddenChannels: Set<Long>
        get() = idSet("hidden.ch")
        set(v) = putIdSet("hidden.ch", v)

    var hiddenCategories: Set<String>
        get() = sp.getString("hidden.cat", "")!!.split(',').filter { it.isNotBlank() }.toSet()
        set(v) = sp.edit().putString("hidden.cat", v.joinToString(",")).apply()

    var lockedChannels: Set<Long>
        get() = idSet("locked.ch")
        set(v) = putIdSet("locked.ch", v)

    var lockedCategories: Set<String>
        get() = sp.getString("locked.cat", "")!!.split(',').filter { it.isNotBlank() }.toSet()
        set(v) = sp.edit().putString("locked.cat", v.joinToString(",")).apply()

    fun isLocked(ch: Channel) = ch.id in lockedChannels || ch.category in lockedCategories

    val hasLockPin: Boolean get() = sp.getString("lock.pin", null) != null

    fun setLockPin(pin: String) {
        val hash = MessageDigest.getInstance("SHA-256").digest(pin.toByteArray())
        sp.edit().putString("lock.pin", Base64.encodeToString(hash, Base64.NO_WRAP)).apply()
    }

    fun verifyLockPin(pin: String): Boolean {
        val saved = sp.getString("lock.pin", null) ?: return true
        val hash = MessageDigest.getInstance("SHA-256").digest(pin.toByteArray())
        return MessageDigest.isEqual(Base64.decode(saved, Base64.NO_WRAP), hash)
    }

    // ---- recent channels (last five) ----
    fun recentChannels(): List<Long> =
        sp.getString("recent", "")!!.split(',').mapNotNull { it.toLongOrNull() }

    var lastChannel: Long
        get() = sp.getLong("last", -1)
        set(v) = sp.edit().putLong("last", v).apply()

    /** Note a channel as watched: newest first, five kept. */
    fun noteWatched(id: Long) {
        lastChannel = id
        val next = (listOf(id) + recentChannels().filter { it != id }).take(5)
        sp.edit().putString("recent", next.joinToString(",")).apply()
    }

    // ---- multi-screen tile memory: last channel chosen for each tile slot ----
    fun tileChannel(slot: Int): Long = sp.getLong("tile.$slot", -1)
    fun setTileChannel(slot: Int, id: Long) = sp.edit().putLong("tile.$slot", id).apply()

    // ---- reminders ----
    data class Reminder(val channelId: Long, val channelName: String, val title: String, val start: Long)

    fun reminders(): List<Reminder> {
        val raw = sp.getString("reminders", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                Reminder(j.optLong("ch"), j.optString("name"), j.optString("title"), j.optLong("start"))
            }.filter { it.start > System.currentTimeMillis() - 3600_000 }
        }.getOrDefault(emptyList())
    }

    fun hasReminder(channelId: Long, start: Long) =
        reminders().any { it.channelId == channelId && it.start == start }

    /** Add or remove a reminder; returns true when it is now set. Scheduling lives in [LiveReminders]. */
    fun toggleReminder(r: Reminder): Boolean {
        val cur = reminders()
        val exists = cur.any { it.channelId == r.channelId && it.start == r.start }
        val next = if (exists) cur.filterNot { it.channelId == r.channelId && it.start == r.start } else cur + r
        val arr = JSONArray()
        for (x in next) {
            arr.put(JSONObject().put("ch", x.channelId).put("name", x.channelName).put("title", x.title).put("start", x.start))
        }
        sp.edit().putString("reminders", arr.toString()).apply()
        if (exists) LiveReminders.cancel(app, r) else LiveReminders.schedule(app, r)
        return !exists
    }
}
