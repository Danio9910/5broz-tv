package com.fivebroz.android.data

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import kotlinx.coroutines.launch
import java.net.URLEncoder

data class Preview(
    val id: String,
    val type: String, // "movie" | "series"
    val name: String,
    val poster: String? = null,
    val background: String? = null,
    val description: String? = null,
    val year: String? = null,
    val rating: String? = null,
    val logo: String? = null, // the title's own artwork (wordmark)
    val badge: String? = null, // "جديد", "حلقة جديدة", "قريباً"
    val posterClean: String? = null, // the poster without its text (hero on phones)
    val original: String? = null, // the original title in Latin letters, when it differs
)

data class Episode(
    val id: String,
    val title: String,
    val season: Int,
    val episode: Int,
    val overview: String?,
    val thumbnail: String?,
    val released: String?,
    val rating: Double? = null,
)

data class Detail(
    val base: Preview,
    val genres: List<String>,
    val runtime: String?,
    val cast: List<String>,
    val director: List<String>,
    val certification: String?,
    val episodes: List<Episode>,
    val related: List<Preview>,
    val collectionName: String?,
    val collection: List<Preview>,
    val people: List<CastMember> = emptyList(),
    val trailer: String? = null, // YouTube key
    /** Scores from other sites (MDBList), e.g. "tomatoes" -> 91. */
    val ratings: Map<String, Double> = emptyMap(),
    /** Content guide 0 none / 1 some / 2 strong, from TMDB keywords: sex, violence, drugs, scary. */
    val guide: Map<String, Int> = emptyMap(),
)

data class CastMember(val id: String, val name: String, val character: String?, val photo: String?)

/** Library filters; null = any. */
data class Browse(
    val type: String? = null, // movie | series | anime | cartoon | doc
    val genre: String? = null, // film genre id ("-": series only)
    val tvgenre: String? = null, // series genre id ("-": films only)
    val from: Int? = null,
    val to: Int? = null,
    val lang: String? = null,
    val country: String? = null, // ISO code, or "gulf"
    val sort: String = "popular", // popular | new | top
    val rating: Int? = null, // at least (6, 7, 8)
    val runtime: String? = null, // films: short | mid | long
    val family: Boolean = false,
    val dub: Boolean = false, // has a copy with Arabic sound
    val ready: Boolean = false, // plays at once (already on Real-Debrid)
) {
    /** How many things are picked (the sort order doesn't count). */
    val count: Int
        get() = listOfNotNull(type, genre ?: tvgenre, from ?: to, lang ?: country, rating, runtime).size +
            listOf(family, dub, ready).count { it }

    /** As query parameters; [prefix] keeps them apart from a search's own. */
    fun query(prefix: String = "", withSort: Boolean = true): String = buildString {
        fun add(k: String, v: Any?) { if (v != null) append("&$prefix$k=${java.net.URLEncoder.encode(v.toString(), "UTF-8")}") }
        add("type", type); add("genre", genre); add("tvgenre", tvgenre); add("from", from); add("to", to)
        add("lang", lang); add("country", country); add("rating", rating); add("runtime", runtime)
        if (family) add("family", 1)
        if (dub) add("dub", 1)
        if (ready) add("ready", 1)
        if (withSort && sort != "popular") add("sort", sort)
    }
}

data class Row(val title: String, val items: List<Preview>, val style: String? = null, val more: String? = null, val total: Int = 0)

/** A genre tile on the home page (artwork from a popular title in it). */
data class GenreTile(val id: String, val name: String, val image: String?)

data class Home(
    val heroes: List<Preview>,
    val top10: List<Preview>,
    val rows: List<Row>,
    val genres: List<GenreTile> = emptyList(),
)

data class Stream(
    val url: String?, // direct link (debrid) — or null for a torrent
    val infoHash: String? = null,
    val fileIdx: Int? = null,
    val trackers: List<String> = emptyList(),
    val name: String,
    val title: String,
    val source: String,
    val filename: String?,
    val sizeBytes: Long?,
    /** Headers some addons require for their direct links (Referer, User-Agent…). */
    val headers: Map<String, String> = emptyMap(),
)

data class Subtitle(
    val id: String,
    val url: String,
    val lang: String,
    val hash: Boolean = false, // made for this exact file — perfect timing
    val fps: Double? = null,
    val file: String? = null, // the release it was timed for
    val source: String? = null, // OpenSubtitles, SubDL…
) {
    val isArabic get() = lang.lowercase() in setOf("ara", "ar", "arabic", "العربية")
    val isEnglish get() = lang.lowercase() in setOf("eng", "en", "english")
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

private fun parsePreview(o: JSONObject): Preview? {
    val id = o.str("id") ?: return null
    return Preview(
        id = id,
        type = if (o.str("type") == "series") "series" else "movie",
        name = o.str("name") ?: "",
        poster = o.str("poster"),
        background = o.str("background"),
        description = o.str("description"),
        year = o.str("releaseInfo"),
        rating = o.str("imdbRating"),
        logo = o.str("logo"),
        badge = o.str("badge"),
        posterClean = o.str("posterClean"),
        original = o.str("originalName"),
    )
}

object Api {
    private const val B = Net.SITE

    suspend fun checkCode(code: String): Boolean = try {
        Net.postObj("$B/api/gate", JSONObject().put("code", code)).let { o ->
            o.str("house")?.let { Prefs.houseToken = it }
            o.optBoolean("ok")
        }
    } catch (_: Exception) {
        false
    }

    /** The last home page this device loaded, so the app opens instantly while the fresh one arrives. */
    private fun homeFile(kids: Boolean, tab: String) = if (kids) "home-kids.json" else if (tab.isBlank()) "home.json" else "home-$tab.json"

    fun cachedHome(kids: Boolean, tab: String = ""): Home? = try {
        Prefs.cacheFile(homeFile(kids, tab))?.takeIf { it.exists() }?.readText()?.let { parseHome(JSONObject(it)) }
    } catch (_: Exception) {
        null
    }

    suspend fun home(kids: Boolean, tab: String = ""): Home {
        val raw = Net.get(if (kids) "$B/api/home?kids=1" else if (tab.isBlank()) "$B/api/home" else "$B/api/home?tab=$tab")
        val h = parseHome(JSONObject(raw))
        if (h.heroes.isNotEmpty() || h.rows.isNotEmpty()) {
            runCatching { Prefs.cacheFile(homeFile(kids, tab))?.writeText(raw) }
        }
        return h
    }

    private fun parseHome(o: JSONObject): Home {
        val heroes = o.optJSONArray("heroes").mapObjects(::parsePreview).ifEmpty {
            listOfNotNull(o.optJSONObject("hero")?.let(::parsePreview))
        }
        return Home(
            heroes = heroes,
            top10 = o.optJSONArray("top10").mapObjects(::parsePreview),
            rows = o.optJSONArray("rows").mapObjects { r ->
                val items = r.optJSONArray("items").mapObjects(::parsePreview)
                if (items.isEmpty()) null else Row(r.str("title") ?: "", items, r.str("style"), r.str("more"), r.optInt("total"))
            },
            genres = o.optJSONArray("genres").mapObjects { g -> GenreTile(g.str("id") ?: return@mapObjects null, g.str("name") ?: "", g.str("image")) },
        )
    }

    // Title pages already fetched (or fetched ahead) this session, so they open instantly.
    private val detailCache = object : LinkedHashMap<String, Pair<Long, Detail>>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<Long, Detail>>) = size > 60
    }
    private val inflight = HashMap<String, kotlinx.coroutines.Deferred<Detail?>>()
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** Already in memory? (for drawing a title page without waiting) */
    fun detailNow(type: String, id: String): Detail? = synchronized(detailCache) { detailCache["$type/$id"]?.second }

    /** Fetch quietly ahead of a tap (focused or on screen). */
    fun prefetchDetail(type: String, id: String) {
        val k = "$type/$id"
        synchronized(detailCache) { if (detailCache[k]?.let { System.currentTimeMillis() - it.first < 600_000 } == true || k in inflight) return }
        bg.launch { runCatching { detail(type, id) } }
    }

    suspend fun detail(type: String, id: String): Detail? {
        val k = "$type/$id"
        synchronized(detailCache) {
            detailCache[k]?.let { (at, d) -> if (System.currentTimeMillis() - at < 600_000) return d }
        }
        val job = synchronized(detailCache) {
            inflight[k] ?: bg.async { runCatching { detailFresh(type, id) }.getOrNull() }.also { inflight[k] = it }
        }
        val d = try { job.await() } finally { synchronized(detailCache) { inflight.remove(k) } }
        if (d != null) synchronized(detailCache) { detailCache[k] = System.currentTimeMillis() to d }
        return d
    }

    private suspend fun detailFresh(type: String, id: String): Detail? {
        val m = Net.getObj("$B/api/detail?type=${enc(type)}&id=${enc(id)}").optJSONObject("meta")
            ?: return null
        val base = parsePreview(m) ?: return null
        val col = m.optJSONObject("collection")
        return Detail(
            base = base,
            genres = m.optJSONArray("genres").strings(),
            runtime = m.str("runtime"),
            cast = m.optJSONArray("cast").strings(),
            director = m.optJSONArray("director").strings(),
            certification = m.str("certification"),
            episodes = m.optJSONArray("videos").mapObjects { v ->
                val vid = v.str("id") ?: return@mapObjects null
                Episode(
                    id = vid,
                    title = v.str("title") ?: "",
                    season = v.optInt("season", 1),
                    episode = v.optInt("episode", 1),
                    overview = v.str("overview"),
                    thumbnail = v.str("thumbnail"),
                    released = v.str("released"),
                    rating = v.optDouble("rating").takeIf { !it.isNaN() },
                )
            },
            related = m.optJSONArray("related").mapObjects(::parsePreview),
            collectionName = col?.str("name"),
            collection = (col?.optJSONArray("items")).mapObjects(::parsePreview),
            people = m.optJSONArray("castPhotos").mapObjects { c ->
                val pid = c.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: return@mapObjects null
                CastMember(pid, c.str("name") ?: return@mapObjects null, c.str("character"), c.str("photo"))
            },
            trailer = m.str("trailer"),
            ratings = m.optJSONObject("ratings")?.let { r -> r.keys().asSequence().associateWith { r.optDouble(it) }.filterValues { !it.isNaN() } } ?: emptyMap(),
            guide = m.optJSONObject("guide")?.let { g -> g.keys().asSequence().associateWith { g.optInt(it) } } ?: emptyMap(),
        )
    }

    // kids: kids titles only; family profiles: no titles rated 18 in their own country while browsing
    private fun kidsParam() = if (Prefs.profileKids) "&kids=1" else if (Prefs.profileFamily) "&safe=1" else ""

    suspend fun search(q: String): List<Preview> = searchAsk(q).first

    /**
     * A sentence ("فيلم يضحّك قصير للعيال") is understood as a request, not a title.
     * Returns the results and, when it was understood that way, how it was read.
     */
    suspend fun searchAsk(q: String, f: Browse = Browse(), gems: Boolean = false): Pair<List<Preview>, String?> {
        val sentence = q.trim().split(Regex("\\s+")).size >= 3
        val ask = sentence || gems
        // asking the AI is for the house only; what this profile has watched is left out
        val filters = f.query(prefix = "x", withSort = false) + (if (f.ready || ask) houseParam() else "")
        val who = if (ask) (Prefs.profileId?.takeIf { it != "guest" }?.let { "&pid=${enc(it)}" } ?: "") + (if (gems) "&gems=1" else "") else ""
        val o = Net.getObj("$B/api/search?q=${enc(q)}${kidsParam()}${if (ask) "&ask=1" else ""}$who$filters")
        return o.optJSONArray("results").mapObjects(::parsePreview) to o.str("understood")
    }

    /** "وش صار قبل؟": a short reminder of the episodes before season [s] episode [e]. */
    suspend fun recap(type: String, id: String, s: Int, e: Int): String? = try {
        Net.getObj("$B/api/detail?recap=1&type=$type&id=${enc(id)}&s=$s&e=$e${houseParam()}").optString("text").takeIf { it.isNotBlank() && it != "null" }
    } catch (_: Exception) {
        null
    }

    /** One line on why a title suits this profile ("لأنك شفت …", a gem, top rated), or null. */
    suspend fun why(type: String, id: String): String? = try {
        val pid = Prefs.profileId?.takeIf { it != "guest" }?.let { "&pid=${enc(it)}" } ?: ""
        Net.getObj("$B/api/detail?why=1&type=$type&id=${enc(id)}$pid${houseParam()}").optString("text").takeIf { it.isNotBlank() && it != "null" }
    } catch (_: Exception) {
        null
    }

    /** "دوّر بالجملة": which film or episode says this line. */
    data class Quote(val item: Preview, val season: Int?, val episode: Int?, val line: String?, val sure: Boolean)

    suspend fun quote(q: String): Quote? = try {
        val o = Net.getObj("$B/api/search?quote=1&q=${enc(q)}${kidsParam()}${houseParam()}").optJSONObject("quote")
        o?.optJSONObject("item")?.let(::parsePreview)?.let { item ->
            Quote(
                item,
                o.optInt("season", 0).takeIf { it > 0 },
                o.optInt("episode", 0).takeIf { it > 0 },
                o.optString("line").takeIf { it.isNotBlank() },
                o.optBoolean("sure"),
            )
        }
    } catch (_: Exception) {
        null
    }

    /** The next page of a home row ([more] is the row's source, from the server). */
    suspend fun more(more: String, page: Int): List<Preview> = try {
        Net.getObj("$B/api/home?more=${enc(more)}&page=$page${kidsParam()}").optJSONArray("results").mapObjects(::parsePreview)
    } catch (_: Exception) {
        emptyList()
    }

    /** One page of the library; every filter optional (see [Browse]). */
    suspend fun browse(f: Browse, page: Int): List<Preview> = try {
        val q = "$B/api/home?browse=1&page=$page" + f.query() + kidsParam() + (if (f.ready) houseParam() else "")
        Net.getObj(q).optJSONArray("results").mapObjects(::parsePreview)
    } catch (_: Exception) {
        emptyList()
    }

    /** The horror section: sub-genre rows, each with its real total, loaded only when opened. */
    suspend fun horror(): List<Row> = try {
        Net.getObj("$B/api/home?horror=1${kidsParam()}").optJSONArray("rows").mapObjects { r ->
            val items = r.optJSONArray("items").mapObjects(::parsePreview)
            if (items.isEmpty()) null else Row(r.str("title") ?: "", items, r.str("style"), r.str("more"), r.optInt("total"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun trending(): List<Preview> = try {
        Net.getObj("$B/api/search?trending=1${kidsParam()}").optJSONArray("results").mapObjects(::parsePreview)
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun genre(id: String, type: String): List<Preview> = try {
        Net.getObj("$B/api/search?genre=${enc(id)}&type=${enc(type)}${kidsParam()}").optJSONArray("results").mapObjects(::parsePreview)
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun logo(type: String, id: String): String? = try {
        Net.getObj("$B/api/detail?logo=1&type=${enc(type)}&id=${enc(id)}").str("logo")
    } catch (_: Exception) {
        null
    }

    data class Person(val name: String, val photo: String?, val bio: String?, val born: String?, val works: List<Preview>)

    suspend fun person(id: String): Person? = try {
        val o = Net.getObj("$B/api/detail?person=${enc(id)}")
        Person(o.optString("name"), o.str("photo"), o.str("bio"), o.str("born"), o.optJSONArray("works").mapObjects(::parsePreview))
    } catch (_: Exception) {
        null
    }

    private val prepared = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Ask Real-Debrid to get a title ready before it's needed (once per title while the app is open). */
    suspend fun prepare(type: String, videoId: String) {
        if (!videoId.startsWith("tt") || !prepared.add(videoId)) return
        val house = Prefs.houseToken.takeIf { it.isNotBlank() } ?: return
        runCatching {
            val body = JSONObject().put("type", if (type == "series") "series" else "movie").put("id", videoId)
            val r = Net.send("POST", "$B/api/streams?prepare=1", body.toString(), mapOf("x-house" to house))
            android.util.Log.i("5broz", "prepare $videoId: ${r.take(80)}")
        }
    }

    /**
     * The file's own address behind one of our hidden Real-Debrid links (the server walks the
     * addon's redirects now), so the player later opens the file in one step. Null if not ours.
     */
    suspend fun resolve(url: String, videoId: String? = null): Resolved? {
        if ("/api/streams?r=" !in url) return null
        // an episode ("tt..:5:7"): the server checks the file it lands on is that episode
        val ep = videoId?.split(':')?.takeIf { it.size >= 3 }?.let { "&ep=${it[it.size - 2]}:${it.last()}" } ?: ""
        return runCatching {
            val j = JSONObject(Net.get("$url&resolve=1$ep"))
            Resolved(j.optString("url").takeIf { it.startsWith("https://") }, j.optBoolean("mismatch"), j.optString("file").ifBlank { null })
        }.getOrNull()
    }

    /** Where a hidden Real-Debrid link lands: the file's own address, or a mismatch (another episode). */
    data class Resolved(val url: String?, val mismatch: Boolean, val file: String?)

    suspend fun streams(type: String, videoId: String): List<Stream> {
        val body = JSONObject().put("type", type).put("id", videoId)
            .put("addons", org.json.JSONArray(Db.addonUrls())).put("p2p", true)
        // the household token: only the house gets the shared Real-Debrid links
        val house = Prefs.houseToken.takeIf { it.isNotBlank() }?.let { mapOf("x-house" to it) } ?: emptyMap()
        return JSONObject(Net.send("POST", "$B/api/streams", body.toString(), house)).optJSONArray("streams").mapObjects { s ->
            val url = s.str("url")
            val hash = s.str("infoHash")
            if (url == null && hash == null) return@mapObjects null
            val hints = s.optJSONObject("behaviorHints")
            Stream(
                url = url,
                infoHash = hash,
                fileIdx = s.int("fileIdx"),
                trackers = s.optJSONArray("sources").strings()
                    .filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") },
                name = s.str("name") ?: "",
                title = s.str("title") ?: s.str("description") ?: "",
                source = s.str("_source") ?: "",
                filename = hints?.str("filename"),
                sizeBytes = hints?.optLong("videoSize")?.takeIf { it > 0 },
                headers = hints?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { h ->
                    h.keys().asSequence().associateWith { k -> h.optString(k) }.filterValues { it.isNotBlank() }
                } ?: emptyMap(),
            )
        }
    }

    suspend fun subtitles(
        type: String,
        videoId: String,
        videoHash: String? = null,
        videoSize: Long? = null,
        filename: String? = null,
    ): List<Subtitle> = try {
        val body = JSONObject().put("type", type).put("id", videoId).put("addons", org.json.JSONArray(Db.addonUrls()))
        if (videoHash != null) body.put("videoHash", videoHash)
        if (videoSize != null) body.put("videoSize", videoSize)
        if (filename != null) body.put("filename", filename)
        Net.postObj("$B/api/subtitles", body, houseHeaders()).optJSONArray("subtitles").mapObjects { s ->
            val url = s.str("url") ?: return@mapObjects null
            Subtitle(
                s.str("id") ?: url, url, s.str("lang") ?: "sub",
                hash = s.optBoolean("hash"),
                fps = s.optDouble("fps").takeIf { !it.isNaN() },
                file = s.str("file"),
                source = s.str("source"),
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** Subtitles are proxied through the site, which converts SRT to WebVTT. */
    fun subtitleProxy(
        url: String,
        offsetSec: Float = 0f,
        ref: String? = null, // AutoSync reference (made for this file)
        second: String? = null, // a second language shown under the first
        translate: Boolean = false, // machine-translate to Arabic
    ) = "$B/api/sub?u=${enc(url)}" +
        (if (offsetSec != 0f) "&o=$offsetSec" else "") +
        (ref?.let { "&ref=${enc(it)}" } ?: "") +
        (second?.let { "&u2=${enc(it)}" } ?: "") +
        (if (translate) "&tr=ar" else "") + houseParam() // /api/sub is house-only; the player link carries the token

    /** What has happened so far, from the subtitle lines up to the pause (nothing past it). */
    suspend fun soFar(lines: List<String>): String? = try {
        val body = JSONObject().put("lines", org.json.JSONArray(lines.takeLast(1500)))
        Net.postObj("$B/api/sub?sofar=1${houseParam()}", body).str("text")
    } catch (_: Exception) {
        null
    }

    /** The household token for links that cost money to answer (AI translation and the like). */
    private fun houseParam() = Prefs.houseToken.takeIf { it.isNotBlank() }?.let { "&h=${enc(it)}" } ?: ""

    /** The household token as a header, for the house-only endpoints (subtitles, Trakt). */
    private fun houseHeaders(): Map<String, String> =
        Prefs.houseToken.takeIf { it.isNotBlank() }?.let { mapOf("x-house" to it) } ?: emptyMap()

    /** Home rows from the household's addons' own catalogs (like Stremio / Nuvio). */
    suspend fun addonRows(): List<Row> = try {
        coroutineScope {
            Db.addons().filter { it.enabled && it.catalogs }.map { a ->
                async {
                    val m = runCatching { Net.getObj("${a.url}/manifest.json") }.getOrNull() ?: return@async emptyList<Row>()
                    val name = m.optString("name").ifBlank { a.name }
                    m.optJSONArray("catalogs").mapObjects { c ->
                        val type = c.optString("type")
                        val id = c.optString("id")
                        val extras = c.optJSONArray("extra")
                        val needsInput = (0 until (extras?.length() ?: 0)).any { extras!!.optJSONObject(it)?.optBoolean("isRequired") == true } ||
                            (c.optJSONArray("extraRequired")?.length() ?: 0) > 0
                        if ((type != "movie" && type != "series") || id.isBlank() || needsInput) null else Triple(type, id, c.optString("name"))
                    }.take(4).map { (type, id, title) ->
                        async {
                            val items = runCatching {
                                Net.getObj("${a.url}/catalog/$type/${enc(id)}.json").optJSONArray("metas").mapObjects { o ->
                                    parsePreview(o)?.takeIf { it.id.startsWith("tt") || it.id.startsWith("tmdb:") }
                                }
                            }.getOrDefault(emptyList())
                            if (items.size < 3) null else Row(listOf(title, name).filter { it.isNotBlank() }.distinct().joinToString(" — "), items.take(30))
                        }
                    }.mapNotNull { it.await() }
                }
            }.flatMap { it.await() }.take(10)
        }
    } catch (_: Exception) {
        emptyList()
    }

    // ---------- Trakt (per profile) ----------

    suspend fun trakt(action: String, extra: JSONObject = JSONObject()): JSONObject? = try {
        Net.postObj("$B/api/trakt", extra.put("action", action).put("profile", Prefs.profileId ?: ""), houseHeaders())
    } catch (_: Exception) {
        null
    }

    /** The moment of the day by this device's clock (the weekend is Friday and Saturday, and Thursday evening). */
    fun momentNow(c: java.util.Calendar = java.util.Calendar.getInstance()): String {
        val h = c.get(java.util.Calendar.HOUR_OF_DAY)
        val w = c.get(java.util.Calendar.DAY_OF_WEEK)
        return when {
            (w == java.util.Calendar.FRIDAY || w == java.util.Calendar.SATURDAY) && h in 10..20 -> "weekend"
            w == java.util.Calendar.THURSDAY && h in 17..20 -> "weekend"
            h >= 21 || h < 5 -> "night"
            h < 11 -> "morning"
            h < 17 -> "noon"
            else -> "evening"
        }
    }

    /** A row for this moment of the day ("سهرة الليلة", "بداية خفيفة لليوم"…). */
    suspend fun momentRow(kids: Boolean): Row? = try {
        val r = Net.getObj("$B/api/home?moment=${momentNow()}${if (kids) "&kids=1" else ""}").optJSONObject("row")
        val items = r?.optJSONArray("items").mapObjects(::parsePreview)
        if (r == null || items.size < 4) null else Row(r.str("title") ?: "", items, null, r.str("more"))
    } catch (_: Exception) {
        null
    }

    suspend fun traktRows(): List<Row> {
        val o = trakt("rows") ?: return emptyList()
        return o.optJSONArray("rows").mapObjects { r ->
            val items = r.optJSONArray("items").mapObjects(::parsePreview)
            if (items.isEmpty()) null else Row(r.str("title") ?: "", items)
        }
    }

    /** A timed part of an episode from IntroDB (community timestamps, no key needed). */
    data class Segment(val start: Double, val end: Double)
    data class Segments(val intro: Segment?, val recap: Segment?, val outro: Segment?, val noIntro: Boolean)

    suspend fun segments(videoId: String, isMovie: Boolean): Segments? = try {
        val p = videoId.split(":")
        val q = if (isMovie || p.size < 3) "imdb_id=${enc(p[0])}&is_movie=true" else "imdb_id=${enc(p[0])}&season=${p[1]}&episode=${p[2]}"
        val o = Net.getObj("https://api.introdb.app/segments?$q")
        fun seg(k: String) = o.optJSONObject(k)?.let { s ->
            val a = s.optDouble("start_sec"); val b = s.optDouble("end_sec")
            if (a.isNaN() || b.isNaN() || b <= a) null else Segment(a, b)
        }
        Segments(seg("intro"), seg("recap"), seg("outro"), o.optBoolean("no_intro"))
    } catch (_: Exception) {
        null
    }

    data class Health(val ok: Boolean, val catalog: Boolean, val torrents: Boolean, val debridActive: Boolean, val daysLeft: Int?, val translate: Boolean = false, val house: Boolean = false, val transcribe: Boolean = false)

    suspend fun health(): Health? = try {
        val o = Net.getObj("$B/api/health")
        val d = o.optJSONObject("debrid")
        Health(
            ok = o.optBoolean("ok", true),
            catalog = o.optBoolean("catalog", true),
            torrents = o.optBoolean("torrents", true),
            debridActive = d?.optBoolean("active", false) ?: false,
            daysLeft = d?.let { if (it.isNull("daysLeft")) null else it.optInt("daysLeft") },
            translate = o.optBoolean("translate", false),
            house = o.optBoolean("house", false),
            transcribe = o.optBoolean("transcribe", false),
        )
    } catch (_: Exception) {
        null
    }

    /** One minute of a film's sound (16 kHz mono WAV, starting at [atSec]) written down and put into Arabic. */
    class Heard(val lang: String, val cues: List<Triple<Long, Long, String>>, val retryAfterSec: Int = 0)

    suspend fun hear(wav: ByteArray, atSec: Double, lang: String?): Heard? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val url = "$B/api/sub?hear=1&at=${"%.3f".format(java.util.Locale.US, atSec)}" + (lang?.let { "&lang=$it" } ?: "")
            val req = okhttp3.Request.Builder().url(url)
                .header("x-house", Prefs.houseToken)
                .post(wav.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
                .build()
            Net.client.newBuilder().readTimeout(70, java.util.concurrent.TimeUnit.SECONDS).build().newCall(req).execute().use { r ->
                val body = r.body?.string() ?: ""
                if (r.code == 429) return@runCatching Heard("", emptyList(), org.json.JSONObject(body).optInt("retry", 20))
                if (!r.isSuccessful) throw RuntimeException("HTTP ${r.code} $body")
                val o = org.json.JSONObject(body)
                val a = o.optJSONArray("cues") ?: org.json.JSONArray()
                Heard(o.optString("lang"), (0 until a.length()).map { i ->
                    val c = a.getJSONObject(i)
                    Triple((c.getDouble("s") * 1000).toLong(), (c.getDouble("e") * 1000).toLong(), c.getString("t"))
                })
            }
        }.onFailure { android.util.Log.w("5broz", "hear failed: ${it.message}") }.getOrNull()
    }

    data class AppVersion(val code: Int, val name: String, val url: String, val notes: String?, val sha256: String? = null)

    suspend fun appVersion(): AppVersion? = try {
        val o = Net.getObj("$B/api/appversion")
        AppVersion(o.optInt("versionCode"), o.optString("versionName"), o.optString("url"), o.str("notes"), o.str("sha256"))
    } catch (_: Exception) {
        null
    }
}
