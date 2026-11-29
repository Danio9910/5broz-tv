package com.fivebroz.torrent

import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URLEncoder

/** Live numbers shown while a torrent is starting / buffering. */
data class TorrentStatus(val peers: Int, val bytesPerSec: Int, val progress: Float)

/**
 * Streams a single file out of a torrent, Stremio-style: the file is fetched
 * piece by piece in playback order, and a local HTTP server hands it to the
 * video player as if it were a normal web video (with seeking).
 */
class TorrentEngine(private val workDir: File) {

    companion object {
        /** Public trackers added to every magnet so peers are found quickly. */
        val DEFAULT_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://exodus.desync.com:6969/announce",
            "udp://open.demonii.com:1337/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "udp://explodie.org:6969/announce",
        )

        fun magnet(infoHash: String, trackers: List<String>): String {
            val tr = (trackers + DEFAULT_TRACKERS).distinct()
                .joinToString("") { "&tr=" + URLEncoder.encode(it, "UTF-8") }
            return "magnet:?xt=urn:btih:${infoHash.lowercase()}$tr"
        }

        /** Torrentio lists sources as "tracker:udp://…" / "dht:…". */
        fun trackersFrom(sources: List<String>): List<String> =
            sources.filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") }
    }

    /** A/B switch while measuring: streaming-tuned settings or libtorrent defaults. */
    var TUNED = true
    private var session: SessionManager? = null
    private var handle: TorrentHandle? = null
    @Volatile private var currentHash: String? = null
    private var server: StreamServer? = null

    @Volatile private var closed = false

    // Geometry of the file being streamed.
    private var fileOffset = 0L
    var fileSize = 0L
        private set
    var fileName = ""
        private set
    private var pieceLength = 1
    private var numPieces = 0
    private var file: File? = null
    @Volatile private var resumeFraction = 0f

    @Synchronized
    private fun session(): SessionManager =
        session ?: SessionManager(false).also {
            if (TUNED) it.start(org.libtorrent4j.SessionParams(streamingSettings())) else it.start()
            session = it
        }

    /**
     * libtorrent's defaults are made for background downloading: only 3 torrents active, peers
     * asked from one tracker, slow and patient connections. Streaming wants the opposite —
     * the same tuning players like Stremio's server use — so the first piece arrives in seconds.
     */
    private fun streamingSettings(): org.libtorrent4j.SettingsPack {
        val sp = org.libtorrent4j.SettingsPack()
            .activeDownloads(20) // the race needs all its candidates active, not queued behind 3
            .activeSeeds(10)
            .activeLimit(40)
            .activeDhtLimit(100)
            .activeTrackerLimit(200)
        fun bool(name: org.libtorrent4j.swig.settings_pack.bool_types, v: Boolean) { sp.setBoolean(name.swigValue(), v) }
        fun int(name: org.libtorrent4j.swig.settings_pack.int_types, v: Int) { sp.setInteger(name.swigValue(), v) }
        // ask every tracker at once, not just the first that answers
        bool(org.libtorrent4j.swig.settings_pack.bool_types.announce_to_all_trackers, true)
        bool(org.libtorrent4j.swig.settings_pack.bool_types.announce_to_all_tiers, true)
        // a little quicker to connect, without flooding home routers and TVs
        int(org.libtorrent4j.swig.settings_pack.int_types.connection_speed, 50)
        int(org.libtorrent4j.swig.settings_pack.int_types.torrent_connect_boost, 40)
        int(org.libtorrent4j.swig.settings_pack.int_types.peer_connect_timeout, 7)
        // a slow peer holding the piece we need is asked again elsewhere sooner
        int(org.libtorrent4j.swig.settings_pack.int_types.request_timeout, 12)
        int(org.libtorrent4j.swig.settings_pack.int_types.piece_timeout, 12)
        bool(org.libtorrent4j.swig.settings_pack.bool_types.strict_end_game_mode, false)
        return sp
    }

    /**
     * Starts the BitTorrent session (and its DHT) ahead of time, so the first
     * film doesn't wait for the network to warm up. Safe to call repeatedly.
     */
    fun warmUp() {
        session()
    }

    /** Torrents whose metadata is being fetched ahead of time (no video downloaded yet). */
    private val prefetched = LinkedHashSet<String>()

    /**
     * While the title page is open: look up the likely sources' file lists in
     * "upload mode" (metadata and peers only, no video data), so pressing play
     * only has to wait for the first piece. Older prefetches are dropped.
     */
    @Synchronized
    fun prefetch(magnets: List<String>) {
        try {
            val s = session()
            workDir.mkdirs()
            val want = magnets.mapNotNull { m -> hashOf(m)?.let { it to m } }.toMap()
            for (h in prefetched.toList()) {
                if (h in want) continue
                prefetched.remove(h)
                if (h == currentHash || h in downloads) continue
                s.find(Sha1Hash.parseHex(h))?.let { th -> runCatching { s.remove(th, SessionHandle.DELETE_FILES) } }
            }
            for ((h, m) in want) {
                if (h in prefetched || s.find(Sha1Hash.parseHex(h)) != null) continue
                s.download(m, workDir, TorrentFlags.UPLOAD_MODE)
                prefetched += h
            }
        } catch (_: Throwable) {
        }
    }

    private fun hashOf(magnet: String) =
        Regex("btih:([0-9a-fA-F]{40})").find(magnet)?.groupValues?.get(1)?.lowercase()

    /** One candidate torrent while several race to start. */
    private class Slot(val index: Int, val infoHash: String, val fileIdx: Int?) {
        var th: TorrentHandle? = null
        var ready = false // file chosen, first pieces requested
        var idx = 0
        var first = 0
        var last = 0
        var at = -1 // the piece where playback resumes (-1: from the start)
        val addedAt = System.currentTimeMillis()
        var dead = false
    }

    /** Live view of the race, for the loading screen: best peer count and total speed. */
    @Volatile var racePeers = 0
        private set
    @Volatile var raceRate = 0
        private set
    @Volatile var raceSummary = ""
        private set
    /** Pieces the player had to wait for after the race (cleared on each open). */
    private val waitLog = StringBuilder()
    fun playSummary(): String {
        val st = runCatching { handle?.status() }.getOrNull()
        return "now peers=${st?.numPeers() ?: -1} rate=${(st?.downloadPayloadRate() ?: 0) / 1024}KB/s waits=${synchronized(this) { waitLog.toString().trim() }}"
    }

    /**
     * Resolves the magnet, starts downloading the chosen file in order, and
     * returns a local http:// URL the player can open. Blocks (call off the UI thread).
     */
    fun open(magnet: String, fileIdx: Int?, metadataTimeoutSec: Int = 45): String =
        openFastest(listOf(magnet to fileIdx), metadataTimeoutSec).second

    /**
     * Adds every candidate at once and keeps the one whose first piece of video
     * arrives first; the others are dropped. The same connection that fetched the
     * metadata keeps downloading (no second round of peer discovery).
     * Returns (index of the winner in [items], local URL).
     */
    fun openFastest(
        items: List<Pair<String, Int?>>,
        timeoutSec: Int = 60,
        resumeFraction: Float = 0f,
        startWidth: Int = 3,
        widenEveryMs: Long = 7_000,
    ): Pair<Int, String> {
        closeCurrent()
        closed = false
        workDir.mkdirs()
        val s = session()
        this.resumeFraction = resumeFraction.coerceIn(0f, 0.97f)
        fun add(i: Int): Slot {
            val (magnet, idx) = items[i]
            val hash = hashOf(magnet) ?: throw IOException("bad magnet")
            val existing = s.find(Sha1Hash.parseHex(hash))
            if (existing != null && existing.isValid) {
                // Prefetched: it already knows its files and peers — just start downloading.
                existing.unsetFlags(TorrentFlags.UPLOAD_MODE)
                existing.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } else {
                // Not sequential: libtorrent warns it slows streaming (only peers holding the very
                // next pieces can help). What playback needs comes first through piece deadlines.
                s.download(magnet, workDir, org.libtorrent4j.swig.torrent_flags_t())
            }
            synchronized(this) { prefetched.remove(hash) }
            return Slot(i, hash, idx)
        }
        // Start with a few; while nothing has started, let the next ones join the race every few
        // seconds instead of waiting out a dead group (a resume deep into a file needs this most).
        val slots = ArrayList<Slot>()
        var nextIdx = 0
        while (nextIdx < minOf(startWidth, items.size)) { runCatching { slots += add(nextIdx) }; nextIdx++ }
        var nextWiden = System.currentTimeMillis() + widenEveryMs
        var nextStat = 0L
        racePeers = 0; raceRate = 0; raceSummary = ""
        synchronized(this) { waitLog.setLength(0) }
        windowAt = -1
        // where the time goes, for the play report: DHT size at the start, first file list, first peer
        val raceStart = System.currentTimeMillis()
        val dhtAtStart = runCatching { s.dhtNodes() }.getOrDefault(-1L)
        var metaMs = -1L
        var peerMs = -1L
        var maxSeeds = 0
        val until = System.currentTimeMillis() + timeoutSec * 1000L
        var winner: Slot? = null
        var nextLog = System.currentTimeMillis() + 8000
        try {
            while (winner == null) {
                if (closed) throw IOException("closed")
                if (System.currentTimeMillis() > until) throw IOException("no source started in ${timeoutSec}s")
                val now = System.currentTimeMillis()
                if (now > nextWiden && nextIdx < items.size) {
                    nextWiden += widenEveryMs
                    repeat(2) { if (nextIdx < items.size) { runCatching { slots += add(nextIdx) }; nextIdx++ } }
                    println("5broz-engine race widened to $nextIdx")
                }
                if (now > nextStat) {
                    nextStat = now + 1000
                    var peers = 0; var rate = 0
                    for (sl in slots) {
                        if (sl.dead) continue
                        val st = runCatching { sl.th?.status() }.getOrNull() ?: continue
                        peers = maxOf(peers, st.numPeers()); rate += st.downloadPayloadRate()
                        // A source with no peers after 25 s is dead: drop it so the live ones get the bandwidth.
                        if (now - sl.addedAt > 25_000 && st.numPeers() == 0 && slots.count { !it.dead } > 2) {
                            sl.dead = true
                            if (sl.infoHash !in downloads) runCatching { s.remove(sl.th, SessionHandle.DELETE_FILES) }
                        }
                    }
                    racePeers = peers; raceRate = rate
                    if (peers > 0 && peerMs < 0) peerMs = now - raceStart
                    for (sl in slots) runCatching { sl.th?.status()?.let { st -> maxSeeds = maxOf(maxSeeds, st.numSeeds()); if (metaMs < 0 && st.hasMetadata()) metaMs = now - raceStart } }
                    raceSummary = "dht=$dhtAtStart meta=${metaMs}ms peer1=${peerMs}ms tried=$nextIdx/${items.size} live=${slots.count { !it.dead }} peers=$peers seeds=$maxSeeds rate=${rate / 1024}KB/s"
                }
                for (sl in slots) {
                    if (sl.dead) continue
                    val th = sl.th ?: s.find(Sha1Hash.parseHex(sl.infoHash))?.also { sl.th = it } ?: continue
                    if (!th.isValid) continue
                    if (!sl.ready) {
                        if (!th.status().hasMetadata()) continue
                        val ti = th.torrentFile() ?: continue
                        prepare(sl, th, ti)
                    }
                    // the header, and (when resuming) the piece where playback picks up
                    // the header (and the resume point if any). Not the last piece: waiting for it
                    // here keeps every racer sharing the bandwidth longer — measured slower (4.19).
                    if (th.havePiece(sl.first) && (sl.at < 0 || th.havePiece(sl.at))) {
                        winner = sl
                        break
                    }
                }
                if (winner == null) Thread.sleep(80)
                if (System.currentTimeMillis() > nextLog) {
                    nextLog += 8000
                    println("5broz-engine race: " + slots.joinToString(" | ") { sl ->
                        val th = sl.th
                        if (th == null) "${sl.infoHash.take(8)} no-handle"
                        else runCatching { val st = th.status(); "${sl.infoHash.take(8)} meta=${st.hasMetadata()} peers=${st.numPeers()} ready=${sl.ready} rate=${st.downloadPayloadRate()}" }.getOrDefault("${sl.infoHash.take(8)} ?")
                    })
                }
            }
        } finally {
            for (sl in slots) if (sl !== winner && !sl.dead && sl.infoHash !in downloads) sl.th?.let { runCatching { s.remove(it, SessionHandle.DELETE_FILES) } }
        }
        val w = winner!!
        val ti = w.th!!.torrentFile()
        raceSummary += " piece=${(ti?.pieceLength() ?: 0) / 1024}KB size=${"%.1f".format(java.util.Locale.US, (ti?.totalSize() ?: 0L) / 1e9)}GB win=${w.index}"
        val fs = ti.files()
        fileOffset = fs.fileOffset(w.idx)
        fileSize = fs.fileSize(w.idx)
        fileName = fs.fileName(w.idx)
        pieceLength = ti.pieceLength()
        numPieces = ti.numPieces()
        file = File(workDir, fs.filePath(w.idx))
        handle = w.th
        currentHash = w.infoHash
        val srv = StreamServer(this)
        server = srv
        return w.index to srv.start()
    }

    /** Metadata is in: pick the video file and ask for its first and last pieces. */
    private fun prepare(sl: Slot, th: TorrentHandle, ti: TorrentInfo) {
        val fs = ti.files()
        val n = fs.numFiles()
        // Use the file the addon pointed at; otherwise the largest one.
        val idx = if (sl.fileIdx != null && sl.fileIdx in 0 until n) sl.fileIdx
        else (0 until n).maxByOrNull { fs.fileSize(it) } ?: 0
        th.prioritizeFiles(Array(n) { if (it == idx) Priority.DEFAULT else Priority.IGNORE })
        val off = fs.fileOffset(idx)
        val size = fs.fileSize(idx)
        val pl = ti.pieceLength().toLong()
        val first = (off / pl).toInt()
        val last = ((off + size - 1) / pl).toInt()
        // Video containers keep their index at the start and often at the end:
        // fetch both first so the player can start and seek immediately.
        for (i in 0 until 4) if (first + i <= last) th.setPieceDeadline(first + i, 300 * i)
        // MKV/MP4 indexes at the end are needed before the first frame: ask for them right away.
        th.setPieceDeadline(last, 0)
        if (last - 1 > first) th.setPieceDeadline(last - 1, 150)
        // Resuming: the pieces around where you stopped come right after the header (estimated
        // from the share of the file already watched), so the seek doesn't wait on the swarm.
        if (resumeFraction > 0.01f) {
            val at = ((off + (size * (resumeFraction - 0.004f).coerceAtLeast(0f)).toLong()) / pl).toInt().coerceIn(first, last)
            val span = maxOf(4, (12L * 1024 * 1024 / pl).toInt())
            for (i in 0 until span) if (at + i <= last) th.setPieceDeadline(at + i, 100 + 120 * i)
            sl.at = at
        }
        sl.idx = idx
        sl.first = first
        sl.last = last
        sl.ready = true
    }

    // ---- offline downloads (whole file kept on the device) ----

    /** Torrents being kept for offline viewing; never removed by streaming clean-up. */
    private val downloads = java.util.Collections.synchronizedSet(HashSet<String>())

    data class DownloadInfo(val hasMetadata: Boolean, val fileName: String, val size: Long, val done: Long, val bytesPerSec: Int, val peers: Int, val path: File?) {
        val finished get() = hasMetadata && size > 0 && done >= size
    }

    /** Starts (or resumes) keeping one file of a torrent in [dir]. Returns its info-hash. */
    fun startDownload(magnet: String, dir: File): String {
        val hash = hashOf(magnet) ?: throw IOException("bad magnet")
        downloads += hash
        dir.mkdirs()
        val s = session()
        val existing = s.find(Sha1Hash.parseHex(hash))
        if (existing == null || !existing.isValid) s.download(magnet, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        else existing.unsetFlags(TorrentFlags.UPLOAD_MODE)
        synchronized(this) { prefetched.remove(hash) }
        return hash
    }

    /** Progress of a kept file; picks the addon's file (or the largest) once metadata arrives. */
    fun downloadInfo(hash: String, fileIdx: Int?): DownloadInfo? {
        val th = session?.find(Sha1Hash.parseHex(hash)) ?: return null
        if (!th.isValid) return null
        val st = th.status()
        if (!st.hasMetadata()) return DownloadInfo(false, "", 0, 0, st.downloadPayloadRate(), st.numPeers(), null)
        val ti = th.torrentFile() ?: return null
        val fs = ti.files()
        val n = fs.numFiles()
        val idx = if (fileIdx != null && fileIdx in 0 until n) fileIdx else (0 until n).maxByOrNull { fs.fileSize(it) } ?: 0
        val prio = th.filePriorities()
        if (prio.size == n && (0 until n).any { (it == idx) != (prio[it] != Priority.IGNORE) }) {
            th.prioritizeFiles(Array(n) { if (it == idx) Priority.DEFAULT else Priority.IGNORE })
        }
        val done = runCatching { th.fileProgress()[idx] }.getOrDefault(0L)
        return DownloadInfo(true, fs.fileName(idx), fs.fileSize(idx), done, st.downloadPayloadRate(), st.numPeers(), File(th.savePath(), fs.filePath(idx)))
    }

    /** Stops keeping it; [deleteFiles] also removes what was saved. */
    fun stopDownload(hash: String, deleteFiles: Boolean) {
        downloads -= hash
        val th = session?.find(Sha1Hash.parseHex(hash)) ?: return
        runCatching { if (deleteFiles) session?.remove(th, SessionHandle.DELETE_FILES) else session?.remove(th) }
    }

    fun status(): TorrentStatus {
        val st = handle?.status() ?: return TorrentStatus(0, 0, 0f)
        return TorrentStatus(st.numPeers(), st.downloadPayloadRate(), st.progress())
    }

    fun contentType(): String = when (fileName.substringAfterLast('.').lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        else -> "video/x-matroska"
    }

    private fun pieceOf(pos: Long): Int = ((fileOffset + pos) / pieceLength).toInt()

    /**
     * Reads up to [len] bytes at [pos] within the file, waiting for the piece to
     * arrive and asking the swarm for the next few pieces with tight deadlines.
     */
    @Volatile private var windowAt = -1

    fun read(pos: Long, buf: ByteArray, len: Int, timeoutMs: Long = 90_000): Int {
        if (pos >= fileSize) return -1
        val th = handle ?: throw IOException("closed")
        val piece = pieceOf(pos)
        // Keep a window of deadlines ahead of wherever the player is reading (replaces
        // sequential mode): renewed each time playback moves into a new piece.
        if (piece != windowAt) {
            windowAt = piece
            val window = maxOf(6, (24L * 1024 * 1024 / pieceLength).toInt())
            for (i in 1..window) {
                val p = piece + i
                if (p >= numPieces) break
                if (!th.havePiece(p)) th.setPieceDeadline(p, 400 + 250 * i)
            }
        }
        if (!th.havePiece(piece)) {
            val waitStart = System.currentTimeMillis()
            val ahead = maxOf(4, (16L * 1024 * 1024 / pieceLength).toInt())
            for (i in 0 until ahead) {
                val p = piece + i
                if (p >= numPieces) break
                if (!th.havePiece(p)) th.setPieceDeadline(p, 200 + 150 * i)
            }
            val until = System.currentTimeMillis() + timeoutMs
            while (!th.havePiece(piece)) {
                if (closed) throw IOException("closed")
                if (System.currentTimeMillis() > until) throw IOException("piece $piece timed out")
                Thread.sleep(40)
            }
            // For the play report: which piece the player waited on, and how long (head h+N, tail t-N).
            val waited = System.currentTimeMillis() - waitStart
            if (waited > 250) synchronized(this) {
                val firstP = pieceOf(0); val lastP = pieceOf(fileSize - 1)
                val tag = if (lastP - piece < piece - firstP) "t-${lastP - piece}" else "h+${piece - firstP}"
                if (waitLog.length < 300) waitLog.append("$tag:${waited}ms ")
            }
        }
        // Read no further than the end of the piece we know we have.
        val pieceEnd = (piece.toLong() + 1) * pieceLength - fileOffset
        val n = minOf(len.toLong(), pieceEnd - pos, fileSize - pos).toInt()
        RandomAccessFile(file!!, "r").use { raf ->
            raf.seek(pos)
            return raf.read(buf, 0, n)
        }
    }

    /** Stops the download and deletes what was fetched. */
    fun close() {
        closed = true
        closeCurrent()
    }

    private fun closeCurrent() {
        val wasHash = currentHash
        currentHash = null
        server?.stop()
        server = null
        val th = handle
        handle = null
        if (th != null && wasHash !in downloads) {
            try {
                session?.remove(th, SessionHandle.DELETE_FILES)
            } catch (_: Exception) {
            }
        }
    }

    /** Ends the whole torrent session (app exit). */
    fun shutdown() {
        close()
        try {
            session?.stop()
        } catch (_: Exception) {
        }
        session = null
        workDir.deleteRecursively()
    }
}
