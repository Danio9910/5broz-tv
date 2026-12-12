package com.fivebroz.android.data

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.fivebroz.android.player.LivePlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * «سعد» داخل 5broz — مباشر فقط.
 *
 * يقترن هذا الجهاز بسعد برمز قصير (من شاشة موصلات سعد)، ثم يستطلع أوامره
 * أثناء فتح التطبيق وينفّذها على قنوات «مباشر» وحدها: تشغيل قناة أو مباراة،
 * ترتيب ١–٤ شاشات حية، وتثبيت الصوت على شاشة. لا يمسّ الأفلام والمسلسلات
 * أبداً: أي أمر خارج المباشر يُرفض ويُقرّ فاشلاً بصراحة.
 *
 * بيانات اشتراك IPTV لا تغادر الجهاز: سعد يرسل اسم القناة/المباراة والتخطيط
 * والصوت فقط، والترجمة إلى قناة فعلية والتشغيل يحدثان هنا باشتراك عدنان.
 * رمز جهاز سعد محفوظ مشفّراً بمفتاح Android Keystore مثل بيانات الاشتراك.
 */
object SaadLive {
    private const val SERVER = "https://saad-agent.bogami911.workers.dev"
    private const val ALIAS = "5broz.saad"

    private lateinit var app: Context
    fun init(ctx: Context) { app = ctx.applicationContext }

    private val sp get() = app.getSharedPreferences("5broz.saad", Context.MODE_PRIVATE)

    @Volatile var lastPollAt: Long = 0L
        private set
    @Volatile var lastError: String? = null
        private set

    // ---- رمز الجهاز، مشفّراً على الجهاز (نفس أسلوب Live) ----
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

    private val token: String?
        get() = sp.getString("token", null)?.let { open(it) }?.takeIf { it.isNotBlank() }

    val paired: Boolean get() = token != null

    fun unpair() {
        sp.edit().remove("token").remove("done").apply()
        lastError = null
    }

    // ---- كلام مع سعد ----
    private val JSON = "application/json".toMediaType()

    private suspend fun http(method: String, path: String, body: JSONObject?, auth: Boolean): JSONObject =
        withContext(Dispatchers.IO) {
            val b = Request.Builder().url(SERVER + path)
            if (auth) b.header("Authorization", "Bearer ${token ?: throw IllegalStateException("جهاز 5broz غير مقترن بسعد بعد")}")
            b.method(method, body?.toString()?.toRequestBody(JSON))
            Net.client.newCall(b.build()).execute().use { r ->
                val text = r.body?.string().orEmpty()
                val data = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
                if (!r.isSuccessful) {
                    throw IllegalStateException(data.optString("error").ifBlank { "سعد رد بخطأ ${r.code}" })
                }
                data
            }
        }

    /** إقران برمز قصير من شاشة موصلات سعد (صالح ١٠ دقائق، مرة واحدة). */
    suspend fun pair(ctx: Context, code: String) {
        init(ctx)
        val clean = code.trim().uppercase()
        require(clean.replace("-", "").length == 8) { "رمز الإقران ٨ خانات مثل ABCD-EFGH" }
        val isTv = isTv()
        val data = http(
            "POST", "/api/device/pairing/claim",
            JSONObject().put("kind", "fivebroz").put("code", clean)
                .put("deviceName", if (isTv) "5broz TV" else "5broz phone"),
            auth = false,
        )
        val t = data.optString("deviceToken")
        require(t.isNotBlank()) { "سعد ما أعطى رمز جهاز" }
        sp.edit().putString("token", seal(t)).apply()
        lastError = null
    }

    private fun isTv(): Boolean =
        app.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            !app.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)

    /**
     * حلقة الاستطلاع: تعمل ما دام التطبيق مفتوحاً (تُطلق من FiveBrozApp مع
     * حلقة البيت، وتقف معها عند إغلاق التطبيق). كل أمر يُستلم ذرّياً من
     * الخادم فلا ينفّذه جهازان، والمنفّذ سابقاً لا يتكرر.
     */
    suspend fun pollLoop(ctx: Context) {
        init(ctx)
        while (currentCoroutineContext().isActive) {
            if (!paired) {
                delay(10_000)
                continue
            }
            try {
                pollOnce()
                lastPollAt = System.currentTimeMillis()
                lastError = null
                delay(5_000)
            } catch (e: Exception) {
                lastError = e.message
                delay(20_000)
            }
        }
    }

    private fun doneIds(): MutableSet<String> =
        (sp.getString("done", "") ?: "").split(',').filter { it.isNotBlank() }.toMutableSet()

    private fun markDone(id: String) {
        val keep = (doneIds() + id).toList().takeLast(200)
        sp.edit().putString("done", keep.joinToString(",")).apply()
    }

    private suspend fun pollOnce() {
        val commands = http("GET", "/api/device/fivebroz/commands", null, auth = true)
            .optJSONArray("commands") ?: JSONArray()
        for (i in 0 until commands.length()) {
            val cmd = commands.optJSONObject(i) ?: continue
            val id = cmd.optString("id")
            if (id.isBlank()) continue
            if (id in doneIds()) {
                ack(id, "completed", "منفّذ سابقاً على هذا الجهاز", null)
                continue
            }
            try {
                val result = handle(cmd)
                markDone(id)
                ack(id, "completed", result.optString("message", "نفّذ 5broz الأمر"), result)
            } catch (e: Exception) {
                ack(id, "failed", (e.message ?: "فشل تنفيذ أمر سعد").take(500), null)
            }
        }
    }

    private suspend fun ack(id: String, status: String, message: String, result: JSONObject?) {
        runCatching {
            http(
                "POST", "/api/device/fivebroz/commands/$id/ack",
                JSONObject().put("status", status).put("message", message)
                    .put("result", result ?: JSONObject.NULL),
                auth = true,
            )
        }
    }

    // ---- تنفيذ الأمر: قناة/مباراة + شاشات + صوت، ولا شيء غيرها ----
    private suspend fun handle(cmd: JSONObject): JSONObject {
        val payload = cmd.optJSONObject("payload") ?: JSONObject()
        fun field(name: String): String =
            payload.optString(name).ifBlank { cmd.optString(name) }.trim()

        val action = field("action").ifBlank { "play" }.lowercase()
        val forbidden = listOf("movie", "film", "series", "episode", "فيلم", "مسلسل", "حلقة", "حلقه")
        require(forbidden.none { it in action }) {
            "أوامر سعد في 5broz للمباشر فقط؛ الأفلام والمسلسلات خارجها"
        }
        val allowed = listOf("play", "open", "live", "channel", "match", "multiscreen", "multi", "audio", "شغل", "شغّل", "افتح", "مباشر")
        require(allowed.any { it in action }) { "أمر سعد غير معروف للمباشر: $action" }

        val device = field("device").lowercase()
        if (device.isNotBlank()) {
            val wantsTv = listOf("tv", "television", "تلفزيون", "شاشة").any { it in device }
            val wantsPhone = listOf("phone", "جوال", "هاتف").any { it in device }
            require(!wantsTv || isTv()) { "الأمر موجّه للتلفزيون وهذا الجهاز ليس تلفزيوناً" }
            require(!wantsPhone || !isTv()) { "الأمر موجّه للجوال وهذا الجهاز تلفزيون" }
        }

        Live.init(app)
        require(Live.login != null) { "ما ربطت اشتراك مباشر على هذا الجهاز بعد" }
        val lineup = Live.lineup()
        require(lineup.channels.isNotEmpty()) { "قائمة قنوات المباشر فارغة على هذا الجهاز" }

        // القنوات المطلوبة: payload.channels أو channel واحد (قد يحمل أكثر من اسم)
        val wanted = ArrayList<String>()
        payload.optJSONArray("channels")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).ifBlank { arr.optJSONObject(i)?.optString("name").orEmpty() }
                if (s.isNotBlank()) wanted += s.trim()
            }
        }
        if (wanted.isEmpty()) {
            field("channel").split(',', '،', '+', '|').map { it.trim() }
                .filter { it.isNotBlank() }.forEach { wanted += it }
        }
        val match = field("match")

        val chosen = ArrayList<Live.Channel>()
        for (name in wanted) {
            val ch = findChannel(lineup, name)
                ?: throw IllegalStateException("ما لقيت قناة «$name» في اشتراكك")
            if (chosen.none { it.id == ch.id }) chosen += ch
        }
        if (chosen.isEmpty() && match.isNotBlank()) {
            chosen += findMatchChannel(lineup, match)
                ?: throw IllegalStateException("ما لقيت مباراة «$match» في دليل القنوات الحين")
        }
        require(chosen.isNotEmpty()) { "أمر سعد بلا قناة ولا مباراة" }

        // عدد الشاشات: layout صريح، وإلا بعدد القنوات المطلوبة (١–٤)
        val layout = parseLayout(field("layout")) ?: chosen.size
        require(layout in 1..4) { "عدد الشاشات من ١ إلى ٤" }
        while (chosen.size > layout) chosen.removeAt(chosen.lastIndex)
        if (chosen.size < layout) {
            // إكمال الشاشات: مفضّلة عدنان أولاً ثم القنوات التالية في القائمة
            val byId = lineup.channels.associateBy { it.id }
            val fillers = Live.favourites().mapNotNull { byId[it] } +
                lineup.channels.dropWhile { it.id != chosen.first().id }.drop(1)
            for (f in fillers) {
                if (chosen.size >= layout) break
                if (chosen.none { it.id == f.id }) chosen += f
            }
            require(chosen.size == layout) { "ما فيه قنوات كافية لـ$layout شاشات" }
        }

        // الصوت: رقم شاشة، أو اسم قناة تُثبّت عليها، أو يتبع الشاشة النشطة
        var audioTile = -1
        val audio = field("audio")
        if (audio.isNotBlank()) {
            val num = audio.filter { it.isDigit() }.toIntOrNull()
            when {
                listOf("follow", "active", "يتبع", "النشطة").any { it in audio.lowercase() } -> audioTile = -1
                num != null && audio.none { it.isLetter() } -> {
                    require(num in 1..chosen.size) { "شاشة الصوت $num خارج الشاشات المفتوحة" }
                    audioTile = num - 1
                }
                else -> {
                    val ch = findChannel(lineup, audio)
                        ?: throw IllegalStateException("ما لقيت قناة الصوت «$audio»")
                    val at = chosen.indexOfFirst { it.id == ch.id }
                    audioTile = when {
                        at >= 0 -> at
                        chosen.size < 4 -> { chosen += ch; chosen.lastIndex }
                        else -> throw IllegalStateException("قناة الصوت ليست ضمن الشاشات الأربع المفتوحة")
                    }
                }
            }
        }

        val indices = chosen.map { ch -> lineup.channels.indexOfFirst { it.id == ch.id } }
        require(indices.all { it >= 0 }) { "قناة مطلوبة غير موجودة في القائمة" }
        withContext(Dispatchers.Main) {
            LivePlayerActivity.startTiles(app, lineup.channels, indices, audioTile)
        }
        val names = chosen.joinToString("، ") { it.name }
        return JSONObject()
            .put("message", "فتحت المباشر: $names (${chosen.size} شاشة" +
                (if (audioTile >= 0) "، الصوت مثبّت على الشاشة ${audioTile + 1}" else "") + ")")
            .put("channels", JSONArray(chosen.map { it.name }))
            .put("layout", chosen.size)
            .put("audioTile", if (audioTile >= 0) audioTile + 1 else JSONObject.NULL)
            // الإقرار يعني فُتح المشغّل على القنوات، لا أن البث وصل فعلاً؛
            // فشل البث يظهر على الشاشة ويعيد المشغّل المحاولة بنفسه.
            .put("opened", true)
    }

    private fun parseLayout(raw: String): Int? {
        if (raw.isBlank()) return null
        raw.filter { it.isDigit() }.toIntOrNull()?.let { return it }
        return when {
            "أربع" in raw || "اربع" in raw -> 4
            "ثلاث" in raw -> 3
            "شاشتين" in raw || "اثنتين" in raw || "ثنتين" in raw -> 2
            "واحدة" in raw || "وحده" in raw || "وحدة" in raw -> 1
            else -> null
        }
    }

    /** مطابقة اسم قناة: رقمها، أو اسمها حرفياً، أو أقرب اسم يحتوي المطلوب. */
    private fun findChannel(lineup: Live.Lineup, query: String): Live.Channel? {
        val q = norm(query)
        if (q.isBlank()) return null
        query.trim().toIntOrNull()?.let { num ->
            lineup.channels.firstOrNull { it.num == num }?.let { return it }
        }
        val scored = lineup.channels.map { ch ->
            val name = norm(ch.name)
            val score = when {
                name == q -> 100
                name.startsWith(q) -> 80
                q in name -> 60
                name in q -> 50
                else -> {
                    val words = q.split(' ').filter { it.length > 1 }
                    if (words.isEmpty()) 0 else words.count { it in name } * 40 / words.size
                }
            }
            ch to score
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        // لا تخمين عند التعادل القريب: قناة غلط أسوأ من فشل صريح
        val best = scored.firstOrNull() ?: return null
        val second = scored.getOrNull(1)
        if (second != null && best.second < 100 && second.second >= best.second) return null
        return best.first
    }

    /** مباراة من الدليل: برنامج حي/قادم يطابق الاسم على قناة رياضية. */
    private suspend fun findMatchChannel(lineup: Live.Lineup, match: String): Live.Channel? {
        val catName = lineup.categories.associate { it.id to it.name }
        val sports = lineup.channels.filter { Live.isSportsChannel(it, catName[it.category]) }
        val guide = Live.cachedGuide()?.takeIf { it.byChannel.isNotEmpty() }
            ?: Live.guide(sports.ifEmpty { lineup.channels })
        val queries = listOf(match) + match.split("ضد", " vs ", " - ", " – ")
            .map { it.trim() }.filter { it.length > 2 }
        for (q in queries) {
            val hits = Live.searchProgrammes(lineup, guide, q)
            val live = hits.firstOrNull { it.programme.isLive() } ?: hits.firstOrNull()
            if (live != null) return live.channel
        }
        return null
    }

    /** توحيد عربي خفيف للمطابقة: همزات وتاء مربوطة وتشكيل وعلامات. */
    private fun norm(s: String): String = s.lowercase()
        .replace(Regex("[ً-ٰٟـ]"), "")
        .replace('إ', 'ا').replace('أ', 'ا').replace('آ', 'ا')
        .replace('ة', 'ه').replace('ى', 'ي').replace('ؤ', 'و').replace('ئ', 'ي')
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}
