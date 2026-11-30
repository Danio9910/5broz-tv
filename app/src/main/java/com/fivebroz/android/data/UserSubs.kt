package com.fivebroz.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.Charset

/**
 * Subtitle files people add themselves (from the phone's files, or sent from the phone to the TV).
 * Kept in the household database: yours on all your devices, and the family's too once shared.
 */
object UserSubs {
    data class Item(val id: String, val label: String, val byName: String?, val mine: Boolean, val shared: Boolean)

    private const val URL = Db.URL
    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")
    private val me: String get() = Prefs.profileId ?: "guest"

    /** The files added for this episode or film that this profile may use. */
    suspend fun list(videoId: String): List<Item> = runCatching {
        val a = JSONArray(
            Net.get(
                "$URL/user_subs?select=id,profile_id,by_name,label,shared&video_id=eq.${q(videoId)}" +
                    "&or=(shared.is.true,profile_id.eq.${q(me)})&order=created_at.desc&limit=12",
                Db.headers,
            ),
        )
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Item(o.getString("id"), o.optString("label"), o.str("by_name"), o.optString("profile_id") == me, o.optBoolean("shared"))
        }
    }.getOrDefault(emptyList())

    suspend fun text(id: String): String? = runCatching {
        JSONArray(Net.get("$URL/user_subs?select=vtt&id=eq.${q(id)}", Db.headers)).optJSONObject(0)?.optString("vtt")
    }.getOrNull()

    /** Saves a converted subtitle; returns its id. [videoId] may be "pending" when sent to a TV. */
    suspend fun add(videoId: String, label: String, vtt: String, shared: Boolean = false): String? = runCatching {
        val row = JSONObject()
            .put("video_id", videoId)
            .put("profile_id", me)
            .put("by_name", Prefs.profileName.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("label", label)
            .put("vtt", vtt)
            .put("shared", shared)
        val r = Net.send("POST", "$URL/user_subs", JSONArray().put(row).toString(), Db.headers + mapOf("Prefer" to "return=representation"))
        JSONArray(r).getJSONObject(0).getString("id")
    }.getOrNull()

    private suspend fun patch(id: String, body: JSONObject) = runCatching {
        Net.send("PATCH", "$URL/user_subs?id=eq.${q(id)}", body.toString(), Db.headers + mapOf("Prefer" to "return=minimal"))
        true
    }.getOrDefault(false)

    suspend fun setText(id: String, vtt: String) = patch(id, JSONObject().put("vtt", vtt))

    /** Timed lines of a WebVTT/SRT text (ms). */
    fun cues(text: String): List<Triple<Long, Long, String>> = srt(text.replace("\r\n", "\n"))

    /** WebVTT from timed lines (ms). */
    fun vtt(lines: List<Triple<Long, Long, String>>): String = buildString {
        append("WEBVTT\n\n")
        for ((a, b, t) in lines) append(ts(a)).append(" --> ").append(ts(b)).append('\n').append(t).append("\n\n")
    }

    suspend fun setShared(id: String, shared: Boolean) = patch(id, JSONObject().put("shared", shared))

    /** The TV takes a file the phone sent and files it under what it is playing. */
    suspend fun claim(id: String, videoId: String) = patch(id, JSONObject().put("video_id", videoId))

    // ---------- reading the file ----------

    /** Text from a subtitle file's bytes: UTF-8 or UTF-16 when it is, otherwise the old Arabic Windows code page. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        // UTF-16 without a mark: every other byte is zero for digits and punctuation
        val sample = bytes.take(400)
        val zeroOdd = sample.filterIndexed { i, _ -> i % 2 == 1 }.count { it == 0.toByte() }
        val zeroEven = sample.filterIndexed { i, _ -> i % 2 == 0 }.count { it == 0.toByte() }
        if (zeroOdd > sample.size / 4) return String(bytes, Charsets.UTF_16LE)
        if (zeroEven > sample.size / 4) return String(bytes, Charsets.UTF_16BE)
        return runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrElse { String(bytes, Charset.forName("windows-1256")) }
    }

    /** SRT, WebVTT or ASS/SSA text as WebVTT; null if no timed lines were found. */
    fun toVtt(text: String): String? {
        val t = text.replace("\r\n", "\n").replace('\r', '\n').trimStart('﻿')
        val cues = when {
            t.trimStart().startsWith("WEBVTT") -> return t.takeIf { it.contains("-->") }
            t.contains("[Events]", true) || t.contains("\nDialogue:") -> ass(t)
            else -> srt(t)
        }
        if (cues.isEmpty()) return null
        return buildString {
            append("WEBVTT\n\n")
            for ((a, b, s) in cues) append(ts(a)).append(" --> ").append(ts(b)).append('\n').append(s).append("\n\n")
        }
    }

    private fun ts(ms: Long): String = "%02d:%02d:%02d.%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

    private val srtTime = Regex("""(\d+):(\d{1,2}):(\d{1,2})[,.](\d{1,3})\s*-->\s*(\d+):(\d{1,2}):(\d{1,2})[,.](\d{1,3})""")

    private fun ms(h: String, m: String, s: String, f: String) =
        h.toLong() * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1000 + f.padEnd(3, '0').take(3).toLong()

    private fun srt(t: String): List<Triple<Long, Long, String>> {
        val out = ArrayList<Triple<Long, Long, String>>()
        for (block in t.split(Regex("\n\\s*\n"))) {
            val lines = block.trim('\n').lines()
            val i = lines.indexOfFirst { srtTime.containsMatchIn(it) }
            if (i < 0) continue
            val g = srtTime.find(lines[i])!!.groupValues
            val body = lines.drop(i + 1).joinToString("\n").replace(Regex("\\{\\\\[^}]*\\}"), "").trim()
            if (body.isNotEmpty()) out += Triple(ms(g[1], g[2], g[3], g[4]), ms(g[5], g[6], g[7], g[8]), body)
        }
        return out.sortedBy { it.first }
    }

    private fun ass(t: String): List<Triple<Long, Long, String>> {
        val time = Regex("""(\d+):(\d{2}):(\d{2})[.:](\d{2})""")
        fun at(s: String) = time.find(s.trim())?.groupValues?.let { g -> ms(g[1], g[2], g[3], g[4] + "0") }
        var fields = listOf("Layer", "Start", "End", "Style", "Name", "MarginL", "MarginR", "MarginV", "Effect", "Text")
        val out = ArrayList<Triple<Long, Long, String>>()
        for (line in t.lines()) {
            if (line.startsWith("Format:", true) && line.contains("Text")) {
                fields = line.substringAfter(':').split(',').map { it.trim() }
            } else if (line.startsWith("Dialogue:", true)) {
                val parts = line.substringAfter(':').split(',', limit = fields.size)
                if (parts.size < fields.size) continue
                val a = at(parts[fields.indexOf("Start")]) ?: continue
                val b = at(parts[fields.indexOf("End")]) ?: continue
                val body = parts[fields.indexOf("Text")]
                    .replace(Regex("\\{[^}]*\\}"), "")
                    .replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
                    .trim()
                if (body.isNotEmpty()) out += Triple(a, b, body)
            }
        }
        return out.sortedBy { it.first }
    }
}
