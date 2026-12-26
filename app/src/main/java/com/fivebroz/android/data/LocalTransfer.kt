package com.fivebroz.android.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.BindException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * Moving a downloaded film from the phone to the TV over the home network — no internet at all.
 *
 * The TV only listens while its receiving screen is open ([startReceiver]): a small HTTP/1.1
 * server on TCP 18991 and a UDP discovery responder on 18992 that answers with the device name
 * and TCP port only, never the code. The phone broadcasts to find TVs ([discover]), then [send]
 * offers the title with the 6-digit code shown on the TV, streams the video (resuming from the
 * bytes the TV already kept in `offline/.incoming/`) and its sidecars (subtitles, backdrop,
 * logo), and finishes with a done call that files everything into [Offline] on the TV.
 *
 * Protocol (all bodies JSON except the raw file stream):
 *  - UDP 18992: phone sends "5BROZ_DISCOVER_V1", TV replies {"app":"5broz","name":…,"port":…}
 *  - POST /offer?code=123456   {videoId, metaId, type, name, label, poster, subLangs, filename,
 *                               size, files:[{kind:"sub:ara"|"bg"|"logo", size}]}
 *                              -> {ok, have, token}   (have = video bytes already kept, to resume)
 *  - PUT  /file?token=…&kind=video|sub:<lang>|bg|logo&offset=N   raw bytes, appended at offset
 *                              -> {ok, received}
 *  - POST /done?token=…        -> {ok}  (TV verifies sizes, files the title, registers Offline)
 * Errors come back as {ok:false, error:"…"} with an Arabic message the phone can show as-is.
 */
object LocalTransfer {

    data class TvFound(val name: String, val host: String, val port: Int)

    /** state: "waiting" | "sending" | "receiving" | "done" | "failed" | "cancelled" */
    data class Progress(
        val name: String,
        val sent: Long,
        val total: Long,
        val speed: Long,
        val state: String,
        val error: String? = null,
    )

    private const val TCP_PORT = 18991
    private const val UDP_PORT = 18992
    private const val MAGIC = "5BROZ_DISCOVER_V1"
    private const val MAX_VIDEO_BYTES = 128L * 1024 * 1024 * 1024
    private const val MAX_SUB_BYTES = 20L * 1024 * 1024
    private const val MAX_ART_BYTES = 20L * 1024 * 1024
    private const val MAX_OFFER_BYTES = 64 * 1024
    private const val MAX_HEADER_BYTES = 16 * 1024
    private const val FREE_MARGIN = 64L * 1024 * 1024
    private const val SESSION_IDLE_MS = 90_000L
    private const val LANG_OK = "[A-Za-z0-9_-]{1,16}"

    private val random = SecureRandom()

    // ------------------------------------------------------------------ receiver (TV)

    /** The 6-digit code on the TV screen, or null while the receiver is closed. */
    @Volatile var receiverCode: String? = null

    @Volatile var receiverProgress: Progress? = null

    /** One accepted offer: everything needed to file the title when it completes. */
    private class Session(
        val hash: String,
        val videoId: String,
        val metaId: String,
        val type: String,
        val name: String,
        val label: String,
        val poster: String?,
        val subLangs: List<String>,
        val filename: String,
        val videoSize: Long,
        /** sidecar kind ("sub:ara", "bg", "logo") to its full size */
        val sidecars: Map<String, Long>,
        val partFile: File,
        val metaFile: File,
        val incomingDir: File,
    ) {
        @Volatile var token: String = ""
        @Volatile var lastActivity: Long = System.currentTimeMillis()
        @Volatile var cancelled: Boolean = false
        @Volatile var finishing: Boolean = false
        val total: Long get() = videoSize + sidecars.values.sum()

        fun sidecarPart(kind: String): File =
            File(incomingDir, hash + "." + kind.replace(':', '-') + ".part")

        fun received(): Long {
            var n = minOf(partFile.length(), videoSize)
            for ((kind, size) in sidecars) n += minOf(sidecarPart(kind).length(), size)
            return n
        }
    }

    private val lock = Any()
    private var rxCtx: Context? = null
    private var server: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private var accepting = false
    private var stopWhenIdle = false
    private var generation = 0
    private var failedCodes = 0
    private var session: Session? = null
    private var lastHash: String? = null
    private val clientSockets = HashSet<Socket>()

    // receiver speed window
    private var rxWindowAt = 0L
    private var rxWindowBytes = 0L

    /**
     * Opens the receiver: TCP server + UDP discovery + a fresh 6-digit code in [receiverCode].
     * Safe to call again while already open (also revives a receiver that was finishing a
     * transfer after [stopReceiver]).
     */
    fun startReceiver(ctx: Context) {
        synchronized(lock) {
            rxCtx = ctx.applicationContext
            stopWhenIdle = false
            accepting = true
            if (receiverCode == null) {
                receiverCode = newCode()
                failedCodes = 0
            }
            if (server == null) {
                val s = bindServer() ?: run {
                    accepting = false
                    receiverCode = null
                    receiverProgress = Progress("", 0, 0, 0, "failed", "تعذّر فتح الاستقبال على التلفزيون")
                    return
                }
                server = s
                val gen = ++generation
                thread(isDaemon = true, name = "local-transfer-accept") { acceptLoop(s, gen) }
            }
            if (udp == null) startUdpLocked()
            if (session == null) {
                receiverProgress = Progress("", 0, 0, 0, "waiting")
            }
        }
    }

    /**
     * Closes the receiver. Discovery stops at once; if a transfer is in flight it is allowed to
     * finish (its token stays valid) and the server closes right after. Kept partial bytes stay
     * on disk either way, so a later offer for the same title resumes.
     */
    fun stopReceiver() {
        synchronized(lock) {
            accepting = false
            runCatching { udp?.close() }
            udp = null
            if (session == null) closeAllLocked() else stopWhenIdle = true
        }
    }

    /** Aborts the current incoming transfer and deletes its partial files (no resume after this). */
    fun cancelReceiving(ctx: Context) {
        val toClose: List<Socket>
        synchronized(lock) {
            val s = session
            if (s != null) {
                s.cancelled = true
                val received = s.received()
                deletePartials(s)
                session = null
                receiverProgress = Progress(s.name, received, s.total, 0, "cancelled")
            } else {
                // Nothing in flight: still drop the last title's kept partial, if any.
                lastHash?.let { h ->
                    val dir = File(Offline.dir(ctx), ".incoming")
                    dir.listFiles { f -> f.name.startsWith("$h.") }?.forEach { runCatching { it.delete() } }
                }
                receiverProgress?.let { p ->
                    if (p.state == "receiving" || p.state == "failed") {
                        receiverProgress = p.copy(speed = 0, state = "cancelled", error = null)
                    }
                }
            }
            lastHash = null
            toClose = clientSockets.toList()
            if (stopWhenIdle) closeAllLocked()
        }
        toClose.forEach { runCatching { it.close() } }
    }

    private fun bindServer(): ServerSocket? {
        for (port in intArrayOf(TCP_PORT, 0)) {
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(port))
                s.soTimeout = 1000
                return s
            } catch (e: BindException) {
                if (port == 0) return null
            } catch (e: Exception) {
                return null
            }
        }
        return null
    }

    private fun startUdpLocked() {
        val ctx = rxCtx ?: return
        val sock = try {
            val d = DatagramSocket(null)
            d.reuseAddress = true
            d.broadcast = true
            d.bind(InetSocketAddress(UDP_PORT))
            d
        } catch (e: Exception) {
            return // discovery unavailable; the TCP server still works
        }
        udp = sock
        thread(isDaemon = true, name = "local-transfer-udp") {
            val buf = ByteArray(256)
            while (true) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(packet)
                } catch (e: Exception) {
                    break
                }
                val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8).trim()
                if (text != MAGIC) continue
                val reply = synchronized(lock) {
                    val srv = server
                    if (!accepting || srv == null) null
                    else JSONObject()
                        .put("app", "5broz")
                        .put("name", Household.myName(ctx, true).take(64))
                        .put("port", srv.localPort)
                        .toString().toByteArray(Charsets.UTF_8)
                } ?: continue
                runCatching { sock.send(DatagramPacket(reply, reply.size, packet.address, packet.port)) }
            }
        }
    }

    private fun acceptLoop(srv: ServerSocket, gen: Int) {
        while (true) {
            val client = try {
                srv.accept()
            } catch (e: SocketTimeoutException) {
                if (!housekeeping(gen)) break
                continue
            } catch (e: Exception) {
                break
            }
            val admitted = synchronized(lock) {
                if (gen != generation) false
                else if (clientSockets.size >= 4) false
                else { clientSockets.add(client); true }
            }
            if (!admitted) {
                runCatching { client.close() }
                if (synchronized(lock) { gen != generation }) break
                continue
            }
            thread(isDaemon = true, name = "local-transfer-client") {
                try {
                    handleClient(client)
                } catch (e: Exception) {
                    // A dropped phone is normal: the partial stays for resume.
                } finally {
                    synchronized(lock) { clientSockets.remove(client) }
                    runCatching { client.close() }
                    afterSessionMaybeEnded()
                }
            }
        }
    }

    /** Runs once a second from the accept loop. Returns false when this loop should die. */
    private fun housekeeping(gen: Int): Boolean {
        synchronized(lock) {
            if (gen != generation) return false
            val s = session
            if (s != null && System.currentTimeMillis() - s.lastActivity > SESSION_IDLE_MS) {
                // The phone vanished mid-transfer: keep the partial, free the slot.
                session = null
                if (receiverProgress?.state == "receiving") {
                    receiverProgress = Progress(s.name, s.received(), s.total, 0, "failed", "انقطع الاتصال بالجوال")
                }
            }
            if (stopWhenIdle && session == null) {
                closeAllLocked()
                return false
            }
            return server != null
        }
    }

    private fun afterSessionMaybeEnded() {
        synchronized(lock) {
            if (stopWhenIdle && session == null && server != null) closeAllLocked()
        }
    }

    /** Caller holds [lock]. */
    private fun closeAllLocked() {
        generation++
        runCatching { server?.close() }
        runCatching { udp?.close() }
        server = null
        udp = null
        accepting = false
        stopWhenIdle = false
        session = null
        receiverCode = null
        if (receiverProgress?.state == "waiting") receiverProgress = null
    }

    private fun deletePartials(s: Session) {
        runCatching { s.partFile.delete() }
        runCatching { s.metaFile.delete() }
        for (kind in s.sidecars.keys) runCatching { s.sidecarPart(kind).delete() }
        // Sidecars from an earlier offer of the same title may not be in this session's list.
        s.incomingDir.listFiles { f -> f.name.startsWith(s.hash + ".") }?.forEach { runCatching { it.delete() } }
    }

    // ---- receiver HTTP ----

    private class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>)

    private fun handleClient(client: Socket) {
        client.soTimeout = 15_000
        val input = BufferedInputStream(client.getInputStream(), 64 * 1024)
        val output = BufferedOutputStream(client.getOutputStream())
        val req = readRequest(input) ?: return
        if (req.headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
            output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
            output.flush()
        }
        val length = req.headers["content-length"]?.toLongOrNull() ?: -1L
        when {
            req.method == "POST" && req.path == "/offer" -> handleOffer(req, input, output, length)
            req.method == "PUT" && req.path == "/file" -> handleFile(client, req, input, output, length)
            req.method == "POST" && req.path == "/done" -> handleDone(req, input, output, length)
            else -> respondJson(output, 404, errJson("طلب غير معروف"))
        }
    }

    private fun readRequest(input: InputStream): Request? {
        val head = readHead(input) ?: return null
        val lines = head.split("\r\n")
        val parts = lines.firstOrNull()?.split(' ') ?: return null
        if (parts.size < 2) return null
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = HashMap<String, String>()
        target.substringAfter('?', "").split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val k = URLDecoder.decode(pair.substringBefore('='), "UTF-8")
            val v = URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
            query[k] = v
        }
        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        return Request(parts[0], path, query, headers)
    }

    /** Reads up to the blank line ending the headers; null on EOF/oversize. */
    private fun readHead(input: InputStream): String? {
        val buf = StringBuilder()
        var matched = 0 // progress through "\r\n\r\n"
        while (buf.length < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return null
            buf.append(b.toChar())
            matched = when {
                b == '\r'.code && (matched == 0 || matched == 2) -> matched + 1
                b == '\n'.code && (matched == 1 || matched == 3) -> matched + 1
                else -> 0
            }
            if (matched == 4) return buf.substring(0, buf.length - 4)
        }
        return null
    }

    private fun readBody(input: InputStream, length: Long, cap: Int): ByteArray? {
        if (length < 0 || length > cap) return null
        val out = ByteArray(length.toInt())
        var off = 0
        while (off < out.size) {
            val n = input.read(out, off, out.size - off)
            if (n < 0) return null
            off += n
        }
        return out
    }

    private fun handleOffer(req: Request, input: InputStream, output: OutputStream, length: Long) {
        val body = readBody(input, length, MAX_OFFER_BYTES)
            ?: return respondJson(output, 400, errJson("طلب غير صالح"))
        val offer = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull()
            ?: return respondJson(output, 400, errJson("طلب غير صالح"))
        val ctx = synchronized(lock) { rxCtx }
            ?: return respondJson(output, 403, errJson("الاستقبال مغلق على التلفزيون"))

        val videoId = offer.str("videoId")?.take(256)
            ?: return respondJson(output, 400, errJson("طلب غير صالح"))
        val videoSize = offer.optLong("size", -1)
        if (videoSize <= 0 || videoSize > MAX_VIDEO_BYTES) {
            return respondJson(output, 413, errJson("حجم الملف غير مقبول"))
        }
        val sidecars = LinkedHashMap<String, Long>()
        val files = offer.optJSONArray("files")
        if (files != null) {
            if (files.length() > 20) return respondJson(output, 400, errJson("طلب غير صالح"))
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val kind = f.str("kind") ?: continue
                val size = f.optLong("size", -1)
                val cap = when {
                    kind == "bg" || kind == "logo" -> MAX_ART_BYTES
                    kind.startsWith("sub:") && kind.substring(4).matches(Regex(LANG_OK)) -> MAX_SUB_BYTES
                    else -> return respondJson(output, 400, errJson("طلب غير صالح"))
                }
                if (size <= 0 || size > cap) return respondJson(output, 413, errJson("حجم ملف مرفق غير مقبول"))
                sidecars[kind] = size
            }
        }

        synchronized(lock) {
            val code = receiverCode
            val sameTitleResume = session?.videoId == videoId
            if (code == null || (!accepting && !sameTitleResume)) {
                return respondJson(output, 403, errJson("الاستقبال مغلق على التلفزيون"))
            }
            if (!constantTimeEquals(req.query["code"].orEmpty(), code)) {
                failedCodes++
                if (failedCodes >= 5) {
                    receiverCode = newCode()
                    failedCodes = 0
                    return respondJson(output, 401, errJson("رمز خاطئ. تغيّر الرمز على التلفزيون، أدخل الرمز الجديد"))
                }
                return respondJson(output, 401, errJson("رمز خاطئ"))
            }
            failedCodes = 0
            val active = session
            if (active != null && active.videoId != videoId) {
                return respondJson(output, 409, errJson("التلفزيون يستقبل ملفاً آخر الآن"))
            }

            val incoming = File(Offline.dir(ctx), ".incoming").apply { mkdirs() }
            val hash = hashOf(videoId)
            val part = File(incoming, "$hash.part")
            val meta = File(incoming, "$hash.json")

            // Resume only a partial that provably belongs to this exact title and size.
            var have = 0L
            val keptMeta = runCatching { JSONObject(meta.readText(Charsets.UTF_8)) }.getOrNull()
            if (keptMeta != null && keptMeta.str("videoId") == videoId && keptMeta.optLong("size", -1) == videoSize) {
                have = minOf(part.length(), videoSize)
                if (part.length() > videoSize) runCatching { RandomAccessFile(part, "rw").use { it.setLength(videoSize) } }
            } else {
                runCatching { part.delete() }
                runCatching { meta.delete() }
                incoming.listFiles { f -> f.name.startsWith("$hash.") }?.forEach { runCatching { it.delete() } }
            }

            val needed = (videoSize - have) + sidecars.values.sum() + FREE_MARGIN
            if (Offline.dir(ctx).usableSpace < needed) {
                return respondJson(output, 507, errJson("لا توجد مساحة كافية على التلفزيون"))
            }

            val name = (offer.str("name") ?: "").take(300)
            val s = Session(
                hash = hash,
                videoId = videoId,
                metaId = (offer.str("metaId") ?: "").take(256),
                type = if (offer.str("type") == "series") "series" else "movie",
                name = name,
                label = (offer.str("label") ?: "").take(300),
                poster = offer.str("poster")?.take(2048),
                subLangs = offer.optJSONArray("subLangs")?.let { a ->
                    (0 until minOf(a.length(), 16)).mapNotNull { a.optString(it).takeIf { l -> l.matches(Regex(LANG_OK)) } }
                } ?: listOf("ara"),
                filename = sanitizeFileName(offer.str("filename"), name, hash),
                videoSize = videoSize,
                sidecars = sidecars,
                partFile = part,
                metaFile = meta,
                incomingDir = incoming,
            )
            s.token = newToken()
            session = s
            lastHash = hash
            rxWindowAt = System.currentTimeMillis()
            rxWindowBytes = s.received()
            runCatching {
                meta.writeText(
                    JSONObject(offer.toString()).put("filename", s.filename).toString(),
                    Charsets.UTF_8,
                )
            }
            receiverProgress = Progress(s.name, s.received(), s.total, 0, "receiving")
            respondJson(output, 200, JSONObject().put("ok", true).put("have", have).put("token", s.token))
        }
    }

    private fun handleFile(client: Socket, req: Request, input: InputStream, output: OutputStream, length: Long) {
        val s = sessionForToken(req.query["token"])
            ?: return respondJson(output, 403, errJson("انتهت جلسة النقل، أعد المحاولة من الجوال"))
        val kind = req.query["kind"].orEmpty()
        val declared = if (kind == "video") s.videoSize else s.sidecars[kind]
            ?: return respondJson(output, 400, errJson("طلب غير صالح"))
        val offset = req.query["offset"]?.toLongOrNull()
        if (offset == null || offset < 0 || offset > declared || length < 0 || offset + length > declared) {
            return respondJson(output, 400, errJson("طلب غير صالح"))
        }
        if (s.cancelled || s.finishing) return respondJson(output, 409, errJson("أُلغي الاستقبال"))
        val target = if (kind == "video") s.partFile else s.sidecarPart(kind)

        client.soTimeout = 60_000
        var written = 0L
        var failed = false
        try {
            RandomAccessFile(target, "rw").use { raf ->
                if (raf.length() > offset) raf.setLength(offset)
                raf.seek(offset)
                val buf = ByteArray(128 * 1024)
                var remaining = length
                while (remaining > 0) {
                    if (s.cancelled) { failed = true; break }
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) { failed = true; break }
                    raf.write(buf, 0, n)
                    written += n
                    remaining -= n
                    s.lastActivity = System.currentTimeMillis()
                    publishReceiverProgress(s, force = false)
                }
            }
        } catch (e: Exception) {
            failed = true
        }
        publishReceiverProgress(s, force = true)
        if (s.cancelled) return
        if (failed) {
            // Whatever arrived stays on disk; the phone resumes from it next offer.
            if (receiverProgress?.state == "receiving") {
                receiverProgress = Progress(s.name, s.received(), s.total, 0, "failed", "انقطع الاتصال بالجوال")
            }
            return
        }
        respondJson(output, 200, JSONObject().put("ok", true).put("received", offset + written))
    }

    private fun handleDone(req: Request, input: InputStream, output: OutputStream, length: Long) {
        readBody(input, if (length < 0) 0 else length, MAX_OFFER_BYTES)
        val s = sessionForToken(req.query["token"])
            ?: return respondJson(output, 403, errJson("انتهت جلسة النقل، أعد المحاولة من الجوال"))
        val ctx = synchronized(lock) { rxCtx }
            ?: return respondJson(output, 403, errJson("الاستقبال مغلق على التلفزيون"))
        if (s.partFile.length() != s.videoSize || s.sidecars.any { (kind, size) -> s.sidecarPart(kind).length() != size }) {
            return respondJson(output, 409, errJson("لم يكتمل وصول الملف، أعد الإرسال ليستأنف"))
        }
        s.finishing = true
        try {
            val dir = Offline.dir(ctx)
            val finalFile = claimFinalFile(ctx, dir, s)
            moveInto(s.partFile, finalFile)
            for ((kind, _) in s.sidecars) {
                val suffix = when {
                    kind == "bg" -> ".bg.jpg"
                    kind == "logo" -> ".logo.png"
                    else -> "." + kind.substring(4) + ".vtt"
                }
                moveInto(s.sidecarPart(kind), File(dir, finalFile.name + suffix))
            }
            runCatching { s.metaFile.delete() }
            Offline.put(
                ctx,
                OfflineItem(
                    videoId = s.videoId,
                    metaId = s.metaId,
                    type = s.type,
                    name = s.name,
                    label = s.label,
                    poster = s.poster,
                    status = "done",
                    progress = 1f,
                    bytes = s.videoSize,
                    total = s.videoSize,
                    path = finalFile.absolutePath,
                    subLangs = s.subLangs,
                    filename = finalFile.name,
                    speed = 0,
                    doneAt = System.currentTimeMillis(),
                ),
            )
            synchronized(lock) {
                if (session === s) session = null
                lastHash = null
            }
            receiverProgress = Progress(s.name, s.total, s.total, 0, "done")
            respondJson(output, 200, JSONObject().put("ok", true))
        } catch (e: Exception) {
            s.finishing = false
            receiverProgress = Progress(s.name, s.received(), s.total, 0, "failed", "تعذّر حفظ الملف على التلفزيون")
            respondJson(output, 500, errJson("تعذّر حفظ الملف على التلفزيون"))
        }
    }

    /** Picks the final name inside the offline dir, replacing this title's old copy if it has one. */
    private fun claimFinalFile(ctx: Context, dir: File, s: Session): File {
        val old = Offline.all(ctx).firstOrNull { it.videoId == s.videoId }?.path?.let { File(it) }
        if (old != null) {
            runCatching { old.delete() }
            Offline.subsFor(old).forEach { runCatching { it.delete() } }
            Offline.artFor(old).toList().filterNotNull().forEach { runCatching { it.delete() } }
        }
        var candidate = File(dir, s.filename)
        if (!candidate.exists()) return candidate
        val dot = s.filename.lastIndexOf('.')
        val base = if (dot > 0) s.filename.substring(0, dot) else s.filename
        val ext = if (dot > 0) s.filename.substring(dot) else ""
        var i = 2
        while (candidate.exists()) {
            candidate = File(dir, "$base ($i)$ext")
            i++
        }
        return candidate
    }

    private fun moveInto(from: File, to: File) {
        runCatching { to.delete() }
        if (from.renameTo(to)) return
        from.inputStream().use { input -> to.outputStream().use { input.copyTo(it, 256 * 1024) } }
        runCatching { from.delete() }
    }

    private fun sessionForToken(token: String?): Session? {
        val s = synchronized(lock) { session } ?: return null
        if (token.isNullOrEmpty() || !constantTimeEquals(token, s.token)) return null
        s.lastActivity = System.currentTimeMillis()
        return s
    }

    private fun publishReceiverProgress(s: Session, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - rxWindowAt < 500) return
        val received = s.received()
        val dt = now - rxWindowAt
        val speed = if (dt > 0) maxOf(0L, (received - rxWindowBytes) * 1000 / dt) else 0L
        rxWindowAt = now
        rxWindowBytes = received
        if (!s.cancelled && receiverProgress?.state != "done") {
            receiverProgress = Progress(s.name, received, s.total, if (force) 0 else speed, "receiving")
        }
    }

    private fun errJson(message: String): JSONObject = JSONObject().put("ok", false).put("error", message)

    private fun respondJson(output: OutputStream, status: Int, body: JSONObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"
            404 -> "Not Found"; 409 -> "Conflict"; 413 -> "Payload Too Large"
            500 -> "Internal Server Error"; 507 -> "Insufficient Storage"; else -> "Error"
        }
        val head = "HTTP/1.1 $status $reason\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        runCatching {
            output.write(head.toByteArray(Charsets.US_ASCII))
            output.write(bytes)
            output.flush()
        }
    }

    // ------------------------------------------------------------------ sender (phone)

    @Volatile var sendProgress: Progress? = null

    @Volatile private var sendSocket: Socket? = null
    @Volatile private var sendCancelled = false

    /** Broadcasts on the home network and collects the TVs whose receiving screen is open. */
    suspend fun discover(timeoutMs: Long = 3500): List<TvFound> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, TvFound>()
        val sock = try {
            DatagramSocket().apply { broadcast = true }
        } catch (e: Exception) {
            return@withContext emptyList()
        }
        try {
            val targets = broadcastTargets()
            val payload = MAGIC.toByteArray(Charsets.UTF_8)
            val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0)
            var nextSend = 0L
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                val now = System.currentTimeMillis()
                if (now >= nextSend) {
                    for (target in targets) {
                        runCatching { sock.send(DatagramPacket(payload, payload.size, target, UDP_PORT)) }
                    }
                    nextSend = now + 1200
                }
                sock.soTimeout = minOf(250L, maxOf(1L, deadline - now)).toInt()
                val packet = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(packet)
                } catch (e: SocketTimeoutException) {
                    continue
                } catch (e: Exception) {
                    break
                }
                val reply = runCatching {
                    JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
                }.getOrNull() ?: continue
                if (reply.optString("app") != "5broz") continue
                val port = reply.optInt("port", -1)
                if (port !in 1..65535) continue
                val host = packet.address?.hostAddress ?: continue
                val name = reply.str("name")?.take(64) ?: "تلفزيون"
                found["$host:$port"] = TvFound(name, host, port)
            }
        } finally {
            runCatching { sock.close() }
        }
        found.values.sortedBy { it.name }
    }

    private fun broadcastTargets(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()?.let { out.add(it) }
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.interfaceAddresses) addr.broadcast?.let { out.add(it) }
            }
        }
        return out.toList()
    }

    /**
     * Sends [item]'s file and sidecars to [tv] using the code shown on its screen. Resumes from
     * whatever the TV already kept. Progress lands in [sendProgress] about twice a second.
     */
    suspend fun send(ctx: Context, tv: TvFound, code: String, item: OfflineItem): Result<Unit> {
        sendCancelled = false
        sendProgress = Progress(item.name, 0, 0, 0, "waiting")
        return try {
            withContext(Dispatchers.IO) { doSend(tv, code, item) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            cancelSend()
            sendProgress = Progress(item.name, sendProgress?.sent ?: 0, sendProgress?.total ?: 0, 0, "cancelled")
            throw e
        } catch (e: Exception) {
            val message = when {
                sendCancelled -> "أُلغي الإرسال"
                e is TransferException -> e.message ?: "فشل الإرسال"
                else -> "انقطع الاتصال بالتلفزيون"
            }
            sendProgress = Progress(
                item.name,
                sendProgress?.sent ?: 0,
                sendProgress?.total ?: 0,
                0,
                if (sendCancelled) "cancelled" else "failed",
                if (sendCancelled) null else message,
            )
            Result.failure(Exception(message))
        } finally {
            sendSocket = null
        }
    }

    /** Stops the in-flight [send] at once by closing its socket. */
    fun cancelSend() {
        sendCancelled = true
        runCatching { sendSocket?.close() }
    }

    private class TransferException(message: String) : Exception(message)

    private fun doSend(tv: TvFound, code: String, item: OfflineItem) {
        val file = item.path?.let { File(it) }?.takeIf { it.exists() && it.length() > 0 }
            ?: throw TransferException("الملف غير موجود على الجوال")
        val sidecars = ArrayList<Pair<String, File>>()
        for (sub in Offline.subsFor(file)) {
            val lang = sub.name.removePrefix(file.name + ".").removeSuffix(".vtt")
            if (lang.matches(Regex(LANG_OK)) && sub.length() > 0) sidecars.add("sub:$lang" to sub)
        }
        val (bg, logo) = Offline.artFor(file)
        bg?.let { sidecars.add("bg" to it) }
        logo?.let { sidecars.add("logo" to it) }

        val total = file.length() + sidecars.sumOf { it.second.length() }
        val offer = JSONObject()
            .put("v", 1)
            .put("videoId", item.videoId)
            .put("metaId", item.metaId)
            .put("type", item.type)
            .put("name", item.name)
            .put("label", item.label)
            .put("poster", item.poster ?: JSONObject.NULL)
            .put("subLangs", JSONArray(item.subLangs))
            .put("filename", file.name)
            .put("size", file.length())
            .put("files", JSONArray().apply {
                for ((kind, f) in sidecars) put(JSONObject().put("kind", kind).put("size", f.length()))
            })

        val cleanCode = code.trim().map { c -> if (c in '٠'..'٩') '0' + (c - '٠') else c }.joinToString("")
        val offerReply = postJson(tv, "/offer?code=" + enc(cleanCode), offer)
        val token = offerReply.str("token") ?: throw TransferException("رد غير مفهوم من التلفزيون")
        val have = offerReply.optLong("have", 0).coerceIn(0, file.length())

        var sent = have
        var windowAt = System.currentTimeMillis()
        var windowSent = sent
        fun publish(force: Boolean) {
            val now = System.currentTimeMillis()
            if (!force && now - windowAt < 500) return
            val dt = now - windowAt
            val speed = if (dt > 0) maxOf(0L, (sent - windowSent) * 1000 / dt) else 0L
            windowAt = now
            windowSent = sent
            sendProgress = Progress(item.name, sent, total, if (force) 0 else speed, "sending")
        }
        publish(force = true)

        // The video first (from where the TV left off), then each sidecar in full.
        putFile(tv, token, "video", file, have) { n -> sent += n; publish(force = false) }
        sent = have + (file.length() - have)
        publish(force = true)
        for ((kind, f) in sidecars) {
            val before = sent
            putFile(tv, token, kind, f, 0) { n -> sent += n; publish(force = false) }
            sent = before + f.length()
            publish(force = true)
        }

        postJson(tv, "/done?token=" + enc(token), JSONObject())
        sendProgress = Progress(item.name, total, total, 0, "done")
    }

    private fun postJson(tv: TvFound, path: String, body: JSONObject): JSONObject {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val socket = connect(tv)
        try {
            val output = BufferedOutputStream(socket.getOutputStream())
            val head = "POST $path HTTP/1.1\r\nHost: ${tv.host}:${tv.port}\r\n" +
                "Content-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            output.write(head.toByteArray(Charsets.US_ASCII))
            output.write(bytes)
            output.flush()
            return readReply(socket)
        } finally {
            runCatching { socket.close() }
            if (sendSocket === socket) sendSocket = null
        }
    }

    private fun putFile(
        tv: TvFound,
        token: String,
        kind: String,
        file: File,
        offset: Long,
        onBytes: (Long) -> Unit,
    ) {
        val length = file.length() - offset
        val socket = connect(tv)
        try {
            val output = BufferedOutputStream(socket.getOutputStream(), 128 * 1024)
            val path = "/file?token=" + enc(token) + "&kind=" + enc(kind) + "&offset=" + offset
            val head = "PUT $path HTTP/1.1\r\nHost: ${tv.host}:${tv.port}\r\n" +
                "Content-Type: application/octet-stream\r\nContent-Length: $length\r\n" +
                "Connection: close\r\n\r\n"
            output.write(head.toByteArray(Charsets.US_ASCII))
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                val buf = ByteArray(128 * 1024)
                var remaining = length
                while (remaining > 0) {
                    if (sendCancelled) throw TransferException("أُلغي الإرسال")
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) throw TransferException("الملف غير موجود على الجوال")
                    output.write(buf, 0, n)
                    remaining -= n
                    onBytes(n.toLong())
                }
            }
            output.flush()
            socket.soTimeout = 60_000
            val reply = readReply(socket)
            val received = reply.optLong("received", -1)
            if (received != offset + length) throw TransferException("انقطع الاتصال بالتلفزيون")
        } finally {
            runCatching { socket.close() }
            if (sendSocket === socket) sendSocket = null
        }
    }

    private fun connect(tv: TvFound): Socket {
        if (sendCancelled) throw TransferException("أُلغي الإرسال")
        val socket = Socket()
        sendSocket = socket
        try {
            socket.connect(InetSocketAddress(tv.host, tv.port), 5_000)
        } catch (e: Exception) {
            runCatching { socket.close() }
            if (sendSocket === socket) sendSocket = null
            throw TransferException("تعذّر الوصول إلى التلفزيون. تأكد أن شاشة الاستقبال مفتوحة وأن الجهازين على نفس الشبكة")
        }
        socket.soTimeout = 30_000
        socket.tcpNoDelay = true
        return socket
    }

    /** Reads one JSON reply; throws [TransferException] with the TV's Arabic error when not ok. */
    private fun readReply(socket: Socket): JSONObject {
        val input = BufferedInputStream(socket.getInputStream())
        val head = readHead(input) ?: throw TransferException("انقطع الاتصال بالتلفزيون")
        val lines = head.split("\r\n")
        val status = lines.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull()
            ?: throw TransferException("انقطع الاتصال بالتلفزيون")
        var length = -1L
        for (i in 1 until lines.size) {
            val colon = lines[i].indexOf(':')
            if (colon > 0 && lines[i].substring(0, colon).trim().equals("Content-Length", ignoreCase = true)) {
                length = lines[i].substring(colon + 1).trim().toLongOrNull() ?: -1L
            }
        }
        val body = readBody(input, length, MAX_OFFER_BYTES)
            ?: throw TransferException("انقطع الاتصال بالتلفزيون")
        val json = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull()
            ?: throw TransferException("انقطع الاتصال بالتلفزيون")
        if (status != 200 || !json.optBoolean("ok", false)) {
            throw TransferException(json.str("error") ?: when (status) {
                401 -> "رمز خاطئ"
                403 -> "الاستقبال مغلق على التلفزيون"
                409 -> "التلفزيون مشغول باستقبال ملف آخر"
                507 -> "لا توجد مساحة كافية على التلفزيون"
                else -> "فشل الإرسال"
            })
        }
        return json
    }

    // ------------------------------------------------------------------ helpers

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun newCode(): String = String.format(java.util.Locale.US, "%06d", random.nextInt(1_000_000))

    private fun newToken(): String {
        val bytes = ByteArray(16) // 128-bit, one per session
        random.nextBytes(bytes)
        return bytes.joinToString("") { String.format(java.util.Locale.US, "%02x", it.toInt() and 0xFF) }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    private fun hashOf(videoId: String): String =
        MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.UTF_8))
            .joinToString("") { String.format(java.util.Locale.US, "%02x", it.toInt() and 0xFF) }
            .take(32)

    /** Basename only, no separators or control characters, bounded length, always an extension. */
    private fun sanitizeFileName(raw: String?, title: String, hash: String): String {
        fun clean(s: String): String = s
            .substringAfterLast('/').substringAfterLast('\\')
            .filter { it.code >= 32 && it !in "/\\:*?\"<>|" }
            .trim().trim('.', ' ')
        var name = clean(raw.orEmpty())
        if (name.isBlank()) name = clean(title).take(80).ifBlank { "video-$hash" } + ".mkv"
        if (!name.contains('.')) name += ".mkv"
        if (name.length > 180) {
            val dot = name.lastIndexOf('.')
            val ext = if (dot > 0) name.substring(dot).take(12) else ".mkv"
            name = name.substring(0, 180 - ext.length).trim('.', ' ') + ext
        }
        return name.ifBlank { "video-$hash.mkv" }
    }
}
