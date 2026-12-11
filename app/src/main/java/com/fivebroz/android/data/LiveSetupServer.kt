package com.fivebroz.android.data

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Setting up «مباشر» without typing on the TV remote: the TV shows a QR code, a phone on the
 * same home network opens it and sends the subscription straight to the TV over the LAN.
 * The credentials never touch a 5broz server; the link carries a one-time token and the
 * little server lives only while the setup screen is open.
 */
class LiveSetupServer(private val onLogin: (Live.Login) -> Unit) {
    private var socket: ServerSocket? = null
    @Volatile private var alive = false
    val token: String = UUID.randomUUID().toString().replace("-", "").take(16)

    /** The address the QR code carries, or null when the device has no home-network address. */
    fun start(): String? {
        val ip = localIp() ?: return null
        val s = runCatching { ServerSocket(0) }.getOrNull() ?: return null
        socket = s
        alive = true
        thread(isDaemon = true, name = "live-setup") { serve(s) }
        return "http://$ip:${s.localPort}/$token"
    }

    fun stop() {
        alive = false
        runCatching { socket?.close() }
        socket = null
    }

    private fun localIp(): String? = runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces()
        while (ifaces.hasMoreElements()) {
            val ni = ifaces.nextElement()
            if (!ni.isUp || ni.isLoopback) continue
            val addrs = ni.inetAddresses
            while (addrs.hasMoreElements()) {
                val a = addrs.nextElement()
                if (a is Inet4Address && a.isSiteLocalAddress) return a.hostAddress
            }
        }
        null
    }.getOrNull()

    private fun serve(s: ServerSocket) {
        while (alive) {
            val client = runCatching { s.accept() }.getOrNull() ?: break
            thread(isDaemon = true) {
                runCatching { handle(client) }
                runCatching { client.close() }
            }
        }
    }

    private fun handle(client: java.net.Socket) {
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), "UTF-8"))
        val requestLine = reader.readLine() ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0]
        val path = parts[1]
        var length = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                length = line.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        if (!path.startsWith("/$token")) {
            respond(client, "الرابط منتهي. ارجع للتلفزيون وجرّب من جديد.")
            return
        }
        if (method == "POST" && length in 1..8192) {
            val buf = CharArray(length)
            var read = 0
            while (read < length) {
                val n = reader.read(buf, read, length - read)
                if (n <= 0) break
                read += n
            }
            val form = String(buf, 0, read).split('&').mapNotNull { pair ->
                val kv = pair.split('=', limit = 2)
                if (kv.size == 2) {
                    URLDecoder.decode(kv[0], "UTF-8") to URLDecoder.decode(kv[1].replace('+', ' '), "UTF-8")
                } else null
            }.toMap()
            val pasted = form["link"]?.takeIf { it.isNotBlank() }?.let { Live.parseLink(it) }
            val login = pasted ?: run {
                val server = form["server"]?.trim().orEmpty()
                val user = form["user"]?.trim().orEmpty()
                val pass = form["pass"].orEmpty()
                if (server.isNotBlank() && user.isNotBlank() && pass.isNotBlank()) {
                    Live.Login(Live.normalize(server), user, pass)
                } else null
            }
            if (login != null) {
                respond(client, "تمام، وصلت بياناتك للتلفزيون. ارجع للشاشة.")
                onLogin(login)
                return
            }
            respond(client, "عبّ الخانات أو الصق رابط الاشتراك كامل.", form = true)
            return
        }
        respond(client, null, form = true)
    }

    private fun respond(client: java.net.Socket, message: String?, form: Boolean = false) {
        val body = buildString {
            append("<!doctype html><html lang=\"ar\" dir=\"rtl\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<title>مباشر — 5broz</title><style>")
            append("body{font-family:system-ui;background:#0a0a0b;color:#f4f1ea;margin:0;padding:28px 20px}")
            append("h1{font-size:22px} p{color:#a9a9b2;line-height:1.7}")
            append("input{width:100%;box-sizing:border-box;margin:8px 0;padding:14px;border-radius:12px;border:1px solid #333;background:#1a1a1d;color:#f4f1ea;font-size:16px}")
            append("button{width:100%;padding:15px;border:0;border-radius:12px;background:#f4f1ea;color:#0a0a0b;font-size:17px;font-weight:700}")
            append("</style></head><body><h1>ربط اشتراك مباشر</h1>")
            if (message != null) append("<p>").append(message).append("</p>")
            if (form) {
                append("<p>بياناتك تروح للتلفزيون مباشرة عبر شبكة البيت، وما تنحفظ إلا عليه مشفّرة.</p>")
                append("<form method=\"post\">")
                append("<input name=\"link\" placeholder=\"الصق رابط الاشتراك كامل (اختياري)\">")
                append("<input name=\"server\" placeholder=\"رابط السيرفر\">")
                append("<input name=\"user\" placeholder=\"اسم المستخدم\">")
                append("<input name=\"pass\" type=\"password\" placeholder=\"كلمة المرور\">")
                append("<button>اربط</button></form>")
            }
            append("</body></html>")
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        val out = client.getOutputStream()
        out.write(
            ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray(),
        )
        out.write(bytes)
        out.flush()
    }
}
