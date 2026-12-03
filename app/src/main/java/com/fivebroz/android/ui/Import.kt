package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Net
import com.fivebroz.android.data.Prefs
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bring a life from Stremio or Nuvio into this profile: what you saved, where you stopped,
 * what you finished. Stremio is asked directly from this device (the password never reaches
 * 5broz and is not kept). Nuvio keeps its history on Trakt, so it comes through Trakt.
 */
object Importer {
    data class Got(val library: JSONArray, val progress: JSONArray, val watched: JSONArray, val addons: List<Pair<String, String>> = emptyList(), val mirror: Boolean = false, val episodes: Int = 0) {
        val total get() = library.length() + progress.length() + watched.length() + addons.size
    }

    private const val STREMIO = "https://api.strem.io/api"

    /** Throws with a message the person can act on. */
    suspend fun stremio(email: String, password: String): Got {
        val login = runCatching {
            Net.postObj("$STREMIO/login", JSONObject().put("type", "Login").put("email", email.trim()).put("password", password).put("facebook", false))
        }.getOrElse { throw IllegalStateException("ما قدرنا نوصل لستريميو. تأكد من النت وجرّب مرة ثانية.") }
        val key = login.optJSONObject("result")?.optString("authKey")?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("الإيميل أو كلمة المرور غلط في ستريميو.")
        try {
            val items = Net.postObj(
                "$STREMIO/datastoreGet",
                JSONObject().put("authKey", key).put("collection", "libraryItem").put("ids", JSONArray()).put("all", true),
            ).optJSONArray("result") ?: JSONArray()
            val library = JSONArray(); val progress = JSONArray(); val watched = JSONArray()
            val seriesSeen = ArrayList<SeriesSeen>()
            for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val id = it.optString("_id")
                if (!id.startsWith("tt")) continue
                val type = if (it.optString("type") == "series") "series" else "movie"
                val name = it.optString("name")
                val poster = it.optString("poster").takeIf { p -> p.startsWith("http") }
                val st = it.optJSONObject("state") ?: JSONObject()
                // Stremio's own dates, so the order stays what it was there (what you watched last is
                // first in «كمّل», not whatever its id happens to sort as)
                fun time(s: String?) = s?.takeIf { it.isNotBlank() && !it.startsWith("1970") }?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
                val added = time(it.optString("_ctime")) ?: time(it.optString("_mtime"))
                val seen = time(st.optString("lastWatched")) ?: time(it.optString("_mtime")) ?: added
                if (!it.optBoolean("removed") && !it.optBoolean("temp")) {
                    library.put(JSONObject().put("id", id).put("type", type).put("name", name).put("poster", poster ?: JSONObject.NULL).put("at", added?.toString() ?: JSONObject.NULL))
                }
                val offset = st.optLong("timeOffset") / 1000
                val duration = st.optLong("duration") / 1000
                val video = st.optString("video_id").takeIf { v -> v.startsWith("tt") } ?: id
                val inContinue = !it.optBoolean("removed") || it.optBoolean("temp")
                if (inContinue && offset > 30 && duration > 0 && offset < duration * 0.92) {
                    progress.put(
                        JSONObject().put("metaId", id).put("videoId", video).put("type", type).put("name", name)
                            .put("poster", poster ?: JSONObject.NULL).put("position", offset).put("duration", duration).put("at", seen?.toString() ?: JSONObject.NULL),
                    )
                }
                // a film counts as seen when Stremio says so, or when it was watched (nearly) to the end
                val movieSeen = st.optInt("timesWatched") > 0 || st.optInt("flaggedWatched") == 1 ||
                    (duration > 0 && (offset >= duration * 0.92 || st.optLong("timeWatched") / 1000 >= duration * 0.85))
                if (type == "movie" && movieSeen) {
                    watched.put(JSONObject().put("metaId", id).put("videoId", id).put("type", type).put("name", name).put("poster", poster ?: JSONObject.NULL).put("at", seen?.toString() ?: JSONObject.NULL))
                }
                // a series: which of its episodes were seen, packed by Stremio into one line (opened below)
                val packed = st.optString("watched")
                if (type == "series" && packed.count { c -> c == ':' } >= 2) {
                    seriesSeen += SeriesSeen(id, name, poster, packed, seen?.toString(), st.optInt("flaggedWatched") == 1)
                }
            }
            // every episode Stremio has as seen, marked here too (the episode in progress stays in progress)
            val inProgress = (0 until progress.length()).mapNotNull { progress.optJSONObject(it)?.optString("videoId") }.toSet()
            var episodes = 0
            for ((s, eps) in StremioWatched.episodes(seriesSeen)) {
                for (ep in eps) if (ep !in inProgress) {
                    watched.put(JSONObject().put("metaId", s.id).put("videoId", ep).put("type", "series").put("name", s.name).put("poster", s.poster ?: JSONObject.NULL).put("at", s.at ?: JSONObject.NULL))
                    episodes++
                }
            }
            // the addons too, like Nuvio does (Stremio's own built-in ones are left out)
            val addons = runCatching {
                val a = Net.postObj("$STREMIO/addonCollectionGet", JSONObject().put("type", "AddonCollectionGet").put("authKey", key).put("update", true))
                    .optJSONObject("result")?.optJSONArray("addons") ?: JSONArray()
                (0 until a.length()).mapNotNull { i ->
                    val x = a.optJSONObject(i) ?: return@mapNotNull null
                    val url = x.optString("transportUrl")
                    val m = x.optJSONObject("manifest")
                    val mid = m?.optString("id").orEmpty()
                    if (!url.startsWith("http") || mid == "org.stremio.local" || mid == "com.linvo.cinemeta") null
                    else url to (m?.optString("name")?.takeIf { it.isNotBlank() } ?: url)
                }
            }.getOrDefault(emptyList())
            return Got(library, progress, watched, addons, mirror = true, episodes = episodes)
        } finally {
            runCatching { Net.postObj("$STREMIO/logout", JSONObject().put("type", "Logout").put("authKey", key)) }
        }
    }

    /** Null when this profile isn't linked to Trakt yet. */
    suspend fun trakt(): Got? {
        val st = Api.trakt("status") ?: throw IllegalStateException("ما قدرنا نوصل لـ Trakt. جرّب بعد شوي.")
        if (!st.optBoolean("configured")) throw IllegalStateException("الربط مع Trakt مو مفعّل في الموقع بعد. قل لعدنان.")
        if (!st.optBoolean("connected")) return null
        val o = Api.trakt("import") ?: throw IllegalStateException("ما قدرنا نوصل لـ Trakt. جرّب بعد شوي.")
        return Got(
            o.optJSONArray("library") ?: JSONArray(),
            o.optJSONArray("progress") ?: JSONArray(),
            o.optJSONArray("watched") ?: JSONArray(),
        )
    }

    /** Returns how many addons were new to the house. */
    suspend fun save(g: Got): Int {
        Db.importAll(g.library, g.progress, g.watched, g.mirror)
        if (g.addons.isEmpty()) return 0
        val have = Db.addonUrls().toSet()
        var n = 0
        for ((url, name) in g.addons) if (url !in have && Db.addAddon(url, name)) n++
        return n
    }
}

@Composable
fun ImportScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun run(source: String, block: suspend () -> Importer.Got?) {
        if (busy != null) return
        busy = source; error = null; result = null
        scope.launch {
            try {
                val g = block()
                if (g == null) {
                    error = "اربط هذا الملف بحساب Trakt أولاً (الإعدادات ← Trakt)، نفس الحساب اللي مربوط في نوفيو."
                } else if (g.total == 0) {
                    error = "ما لقينا شي في الحساب نستورده."
                } else {
                    val newAddons = Importer.save(g)
                    ItemEvents.libraryVersion++
                    ItemEvents.resumeVersion++
                    result = "تم: ${g.library.length()} في قائمتي، ${g.progress.length()} تكمّلها من وين وقفت، " +
                        (if (g.episodes > 0) "${g.watched.length() - g.episodes} فيلم و${g.episodes} حلقة شفتها قبل" else "${g.watched.length()} شفتها قبل") +
                        (if (g.addons.isNotEmpty()) "، و$newAddons إضافة جديدة للبيت." else ".")
                    pass = ""
                }
            } catch (e: Exception) {
                error = e.message ?: "صار خلل، جرّب مرة ثانية."
            }
            busy = null
        }
    }

    Box(Modifier.fillMaxSize().background(C.Ink950)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Focusable(onBack, shape = CircleShape, lift = 1f, ring = false) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Ic(Icons.Back, 22.dp) }
                }
                Text("انقل من ستريميو أو نوفيو", Modifier.padding(start = 8.dp), color = C.Paper, style = MaterialTheme.typography.headlineSmall)
            }
            VSpace(6.dp)
            Text(
                "قائمتك، ووين وقفت في كل فيلم وحلقة، واللي شفته قبل، تنتقل لملف «${Prefs.profileName}» وتطلع على كل أجهزتك.",
                color = C.Muted, style = MaterialTheme.typography.bodyMedium,
            )

            VSpace(22.dp)
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().background(C.Ink900, RoundedCornerShape(20.dp)).padding(18.dp)) {
                Text("ستريميو", style = MaterialTheme.typography.titleLarge)
                Text("بإيميل وكلمة مرور حسابك في ستريميو: القائمة، ووين وقفت، واللي شفته، والإضافات. نستخدمها مرة وحدة للنقل، وما نحفظها.", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                VSpace(12.dp)
                Field(email, { email = it }, "الإيميل", {}, plainText = true, center = false)
                VSpace(8.dp)
                Field(pass, { pass = it }, "كلمة المرور", { if (email.isNotBlank() && pass.isNotBlank()) run("stremio") { Importer.stremio(email, pass) } }, secret = true, center = false)
                VSpace(12.dp)
                GoldButton(
                    if (busy == "stremio") "ننقل…" else "انقل من ستريميو",
                    { if (email.isNotBlank() && pass.isNotBlank()) run("stremio") { Importer.stremio(email, pass) } },
                    Modifier.fillMaxWidth(), fill = true,
                )
            }

            VSpace(14.dp)
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().background(C.Ink900, RoundedCornerShape(20.dp)).padding(18.dp)) {
                Text("نوفيو", style = MaterialTheme.typography.titleLarge)
                Text("نوفيو يحفظ مشاهدتك في Trakt. اربط هذا الملف بنفس حساب Trakt من الإعدادات، وبعدها اضغط هنا.", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                VSpace(12.dp)
                GoldButton(if (busy == "trakt") "ننقل…" else "انقل من نوفيو (Trakt)", { run("trakt") { Importer.trakt() } }, Modifier.fillMaxWidth(), fill = true, filled = false)
            }

            result?.let {
                VSpace(18.dp)
                Text(it, color = C.Gold, style = MaterialTheme.typography.titleMedium)
            }
            error?.let {
                VSpace(18.dp)
                Text(it, color = C.Danger, style = MaterialTheme.typography.bodyMedium)
            }
            if (LocalIsTv.current) {
                VSpace(18.dp)
                Text("أسهل من الجوال: النقل يصير لملفك، ويطلع هنا على التلفزيون تلقائياً.", color = C.Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A series from Stremio and its packed "seen" line ("<episode>:<count>:<bits>"). */
class SeriesSeen(val id: String, val name: String, val poster: String?, val packed: String, val at: String?, val all: Boolean)

/**
 * Opens Stremio's packed "seen" line for a series. The line holds one bit per episode, in the order
 * of the series' episode list as Stremio's own catalogue (Cinemeta) gives it, zlib-packed and in
 * base64, after the id of the last episode it knew and how many episodes there were then (the
 * anchor: if episodes were added since, the bits are moved to line up again).
 */
object StremioWatched {
    private class Ep(val id: String, val season: Int, val episode: Int)

    private suspend fun episodesOf(id: String): List<Ep>? = runCatching {
        val m = com.fivebroz.android.data.Net.getObj("https://v3-cinemeta.strem.io/meta/series/$id.json").optJSONObject("meta")
        val v = m?.optJSONArray("videos") ?: return@runCatching null
        (0 until v.length()).mapNotNull { i ->
            val o = v.optJSONObject(i) ?: return@mapNotNull null
            val vid = o.optString("id").takeIf { it.startsWith("tt") } ?: return@mapNotNull null
            Ep(vid, o.optInt("season", o.optInt("number", 0)), o.optInt("episode", o.optInt("number", 0)))
        }
    }.getOrNull()

    private fun bits(b64: String): ByteArray? = runCatching {
        val raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        val inf = java.util.zip.Inflater()
        inf.setInput(raw)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!inf.finished()) {
            val n = inf.inflate(buf)
            if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
            out.write(buf, 0, n)
        }
        inf.end()
        out.toByteArray()
    }.getOrNull()

    /** The seen episodes of one series, given its episode ids in Stremio's order. */
    fun decode(packed: String, ids: List<String>): List<String> {
        val parts = packed.split(':')
        if (parts.size < 3) return emptyList()
        val data = bits(parts.last()) ?: return emptyList()
        val length = parts[parts.size - 2].toIntOrNull() ?: return emptyList()
        val anchor = parts.dropLast(2).joinToString(":")
        val at = ids.indexOf(anchor)
        // exactly as Stremio reads it: the anchor not found, or episodes taken off the front = nothing known
        if (at < 0) return emptyList()
        val offset = (length - 1) - at
        if (offset < 0) return emptyList()
        val size = if (offset > 0) length else ids.size
        fun get(i: Int) = i in 0 until size && i / 8 < data.size && (data[i / 8].toInt() shr (i % 8)) and 1 == 1
        return ids.indices.filter { get(it + offset) }.map { ids[it] }
    }

    /**
     * Each series' seen episodes. The order is checked against the anchor: Cinemeta's own list
     * first, then by season and episode (specials first, then last); the one where the anchor sits
     * where the line says it did is used.
     */
    suspend fun episodes(list: List<SeriesSeen>): List<Pair<SeriesSeen, List<String>>> = kotlinx.coroutines.coroutineScope {
        val gate = kotlinx.coroutines.sync.Semaphore(8)
        list.map { s ->
            async {
                gate.acquire()
                try {
                    val eps = episodesOf(s.id) ?: return@async s to emptyList<String>()
                    if (s.all) return@async s to eps.filter { it.season > 0 }.map { it.id } // marked seen as a whole
                    val parts = s.packed.split(':')
                    val length = parts.getOrNull(parts.size - 2)?.toIntOrNull() ?: 0
                    val anchor = parts.dropLast(2).joinToString(":")
                    val orders = listOf(
                        eps.map { it.id },
                        eps.sortedWith(compareBy({ it.season }, { it.episode })).map { it.id },
                        eps.sortedWith(compareBy({ if (it.season == 0) Int.MAX_VALUE else it.season }, { it.episode })).map { it.id },
                    )
                    val ids = orders.firstOrNull { it.indexOf(anchor) == length - 1 } ?: orders.first()
                    s to decode(s.packed, ids)
                } finally {
                    gate.release()
                }
            }
        }.awaitAll()
    }
}
