package com.fivebroz.android.player

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AColor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C as MC
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.fivebroz.android.R
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Net
import com.fivebroz.android.data.Stream
import com.fivebroz.android.data.Subtitle
import com.fivebroz.torrent.TorrentEngine
import com.fivebroz.android.ui.C
import com.fivebroz.android.ui.kenBurns
import com.fivebroz.android.ui.FiveBrozTheme
import com.fivebroz.android.ui.GoldButton
import com.fivebroz.android.ui.VSpace
import com.fivebroz.android.ui.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Everything the player needs to know about what to play. */
data class PlayArgs(
    val type: String,
    val metaId: String,
    val name: String,
    val poster: String?,
    val videoId: String,
    val label: String,
    val streamUrl: String? = null,
    val queueIds: ArrayList<String> = arrayListOf(),
    val queueLabels: ArrayList<String> = arrayListOf(),
    val partyId: String? = null,
    val partyHost: Boolean = false,
    /** Start here (seconds) — e.g. handed over from another device. Otherwise the saved position. */
    val startSec: Long = -1,
)

private sealed interface Overlay {
    data class Loading(val text: String) : Overlay
    data class Failed(val text: String) : Overlay
    data class Next(val label: String) : Overlay
    data object StillWatching : Overlay
    /** The film is over: what did you think? (three choices; the suggestions learn from it) */
    data class Rate(val thanks: Boolean = false) : Overlay
    data object None : Overlay
}

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity(), PlayerActions {

    companion object {
        /** A subtitle a phone sent while this TV wasn't playing anything: used by the next film. */
        @Volatile var pendingSub: String? = null
        const val HEAR_LABEL = "ترجمة آلية من الصوت"

        /** A source chosen by hand in the sources panel (handed over in-process). */
        var pendingPick: Stream? = null
        private var current: java.lang.ref.WeakReference<PlayerActivity>? = null

        fun start(ctx: Context, a: PlayArgs) {
            // the player grows out of the card or button that was pressed
            val from = com.fivebroz.android.ui.LaunchFrom.take()
            val opts = if (from != null && ctx is android.app.Activity) {
                android.app.ActivityOptions.makeScaleUpAnimation(ctx.window.decorView, from.left, from.top, from.width(), from.height()).toBundle()
            } else null
            ctx.startActivity(
                Intent(ctx, PlayerActivity::class.java)
                    .putExtra("type", a.type)
                    .putExtra("metaId", a.metaId)
                    .putExtra("name", a.name)
                    .putExtra("poster", a.poster)
                    .putExtra("videoId", a.videoId)
                    .putExtra("label", a.label)
                    .putExtra("streamUrl", a.streamUrl)
                    .putStringArrayListExtra("queueIds", a.queueIds)
                    .putStringArrayListExtra("queueLabels", a.queueLabels)
                    .putExtra("partyId", a.partyId)
                    .putExtra("partyHost", a.partyHost)
                    .putExtra("startSec", a.startSec)
                    .addFlags(if (ctx is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK),
                opts,
            )
        }
    }

    private lateinit var args: PlayArgs
    private lateinit var playerView: PlayerView
    private lateinit var composeView: ComposeView
    /** Our own subtitle layer (see SubClock): instant timing changes. */
    private lateinit var subView: SubtitleView
    private lateinit var subClock: SubClock
    private val subUrlByLabel = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var player: ExoPlayer? = null
    private var isTv = false

    private var overlay by mutableStateOf<Overlay>(Overlay.Loading("لحظات…"))
    private val ui = PlayerUi()
    private var subScale = 1.1f

    // ---- watch party ----
    private var partyId: String? = null
    private var isHost = false
    private var partyJob: Job? = null
    private var lastSeenMsg: String? = null
    private var currentUrl: String? = null
    private var subOffset by mutableStateOf(0f)

    private var candidates: List<Stream> = emptyList()
    private var torrentJob: Job? = null
    private val engine by lazy { Torrents.get(this) }
    private var startedAt = 0L
    private var saveJob: Job? = null
    private var nextJob: Job? = null
    private var session: androidx.media3.session.MediaSession? = null
    private var introSkipped = false
    private var wasInPip = false
    private var autoPipFor: Boolean? = null
    private var volumeLevel = -1f

    override fun onResume() {
        super.onResume()
        com.fivebroz.android.Perf.screen = "player"
        // The remote talks to the Compose layer; make sure it holds window focus.
        if (::composeView.isInitialized) composeView.requestFocus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only one player at a time: a title opened while another sits in picture-in-picture replaces it.
        current?.get()?.takeIf { it !== this }?.finish()
        current = java.lang.ref.WeakReference(this)
        val i = intent
        args = PlayArgs(
            type = i.getStringExtra("type") ?: "movie",
            metaId = i.getStringExtra("metaId") ?: "",
            name = i.getStringExtra("name") ?: "",
            poster = i.getStringExtra("poster"),
            videoId = i.getStringExtra("videoId") ?: "",
            label = i.getStringExtra("label") ?: "",
            streamUrl = i.getStringExtra("streamUrl"),
            queueIds = i.getStringArrayListExtra("queueIds") ?: arrayListOf(),
            queueLabels = i.getStringArrayListExtra("queueLabels") ?: arrayListOf(),
            partyId = i.getStringExtra("partyId"),
            partyHost = i.getBooleanExtra("partyHost", false),
            startSec = i.getLongExtra("startSec", -1),
        )
        partyId = args.partyId
        isHost = args.partyHost
        if (partyId != null) startPartyLoops()
        isTv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val root = FrameLayout(this).apply { setBackgroundColor(AColor.BLACK) }
        playerView = PlayerView(this).apply {
            keepScreenOn = true
            useController = false // our own controls (Controls.kt)
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            // PlayerView is focusable by default and takes the window's key focus;
            // with its controller off it then swallows every remote press that the
            // Compose controls should have received. It must never hold focus.
            isFocusable = false
            isFocusableInTouchMode = false
        }
        // Media3's own subtitle drawing stays hidden; SubClock draws them with the person's offset.
        playerView.subtitleView?.visibility = android.view.View.GONE
        subView = SubtitleView(this).apply { isFocusable = false; isFocusableInTouchMode = false }
        subClock = SubClock(subView)
        applySubStyle()
        root.addView(playerView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(subView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        lifecycleScope.launch {
            while (true) {
                delay(10_000)
                if (com.fivebroz.android.BuildConfig.DEBUG) Log.i("5broz", "NOWPLAYING chosen=${args.videoId} player=$playerVideoId file=$currentFile pos=${player?.currentPosition}")
                runCatching { autoTick() }.onFailure { Log.w("5broz", "autosync: ${it.message}") }
            }
        }
        lifecycleScope.launch {
            while (true) {
                delay(60)
                player?.let { autoSync.posMs = it.currentPosition; subClock.render(it.currentPosition, subOffset) }
                // While picking a line by ear, the list of lines takes the subtitle's place.
                // (and under the pause screen)
                val want = if (ui.syncOpen || pauseShowing) android.view.View.INVISIBLE else android.view.View.VISIBLE
                if (subView.visibility != want) subView.visibility = want
                // with the subtitle panel open: the lines move to the part of the screen it leaves
                // free, and a sample line stands in while nobody speaks, so a change shows at once
                // any window on the right: the lines move into the free part; on the TV the film
                // itself steps aside (there's room to spare), on a phone it keeps its size
                val side = ui.subsPanelPx
                val under = ui.bottomPanelPx
                if (subView.paddingRight != side || subView.paddingBottom != under) subView.setPadding(0, 0, side, under)
                // the film keeps its full size under a side window (it used to shrink and leave a black band)
                if (playerView.paddingRight != 0 || playerView.paddingBottom != under) playerView.setPadding(0, 0, 0, under)
                val sampleOn = ui.subsOpen && !ui.syncOpen
                if ((subClock.sample != null) != sampleOn) subClock.sample = if (sampleOn) "هذا شكل الترجمة\u0001This is how the subtitles look" else null
                // with the controls showing, the lines rise above them instead of sitting on the bar
                val lift = if (ui.visible && overlay is Overlay.None) maxOf(com.fivebroz.android.data.Prefs.subPos, if (isTv) 0.36f else 0.42f) else com.fivebroz.android.data.Prefs.subPos
                if (lift != subLift) { subLift = lift; subView.setBottomPaddingFraction(lift) }
            }
        }
        composeView = ComposeView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setContent { OverlayUi() }
        }
        root.addView(
            composeView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        setContentView(root)
        composeView.requestFocus()

        begin()
        // Debug builds: if loading ever stalls, write where every thread is stuck to the log.
        if (com.fivebroz.android.BuildConfig.DEBUG) {
            Thread({
                var since = 0L
                while (!isDestroyed) {
                    Thread.sleep(5000)
                    val loading = overlay is Overlay.Loading
                    since = if (loading) (if (since == 0L) System.currentTimeMillis() else since) else 0L
                    if (since > 0 && System.currentTimeMillis() - since > 40_000) {
                        since = System.currentTimeMillis() // again in 40 s
                        Thread.getAllStackTraces().forEach { (t, st) ->
                            if (t.name == "main" || t.name.startsWith("DefaultDispatcher") || t.name.contains("torrent")) {
                                Log.w("5broz", "STALL ${t.name} ${t.state}: " + st.take(14).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" })
                            }
                        }
                    }
                }
            }, "stall-watch").apply { isDaemon = true }.start()
        }
        // Keep the on-screen clock and auto-hide in step with playback.
        lifecycleScope.launch {
            while (true) {
                delay(400)
                val p = player
                if (p != null) {
                    ui.position = p.currentPosition
                    ui.duration = p.duration.takeIf { it > 0 } ?: 0L
                    ui.buffered = p.bufferedPosition
                    if (p.isPlaying && !ui.playing) ui.sceneCast = null // a new moment: look again on the next pause
                    ui.playing = p.isPlaying
                    ui.buffering = p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_IDLE
                    // No intro markers exist for torrents, so offer the skip in the opening minutes of an episode.
                    val sec = ui.position / 1000
                    val canSkip = !ui.inPip && overlay is Overlay.None && (partyId == null || isHost)
                    val t = ui.position / 1000.0
                    val seg = segments
                    val recap = seg?.recap?.takeIf { t >= it.start && t < it.end - 1 && !recapSkipped }
                    val intro = seg?.intro?.takeIf { t >= it.start && t < it.end - 1 && !introSkipped }
                    when {
                        canSkip && recap != null -> { ui.skipLabel = "تخطي الملخص"; ui.showSkipIntro = true }
                        canSkip && intro != null -> { ui.skipLabel = "تخطي المقدمة"; ui.showSkipIntro = true }
                        // No community timing for this episode: offer the old estimate in its first minutes.
                        else -> {
                            ui.skipLabel = "تخطي المقدمة"
                            ui.showSkipIntro = canSkip && seg?.intro == null && seg?.noIntro != true && args.type == "series" &&
                                !introSkipped && sec in 5..180 && ui.duration > 10 * 60_000
                        }
                    }
                    // Credits rolling with another episode queued: offer it now, like Netflix.
                    if (seg != null && ui.marks.isEmpty() && ui.duration > 0) {
                        val d = ui.duration / 1000.0
                        ui.marks = listOfNotNull(seg.recap, seg.intro, seg.outro)
                            .map { (it.start / d).toFloat().coerceIn(0f, 1f) to (it.end / d).toFloat().coerceIn(0f, 1f) }
                    }
                    val outro = seg?.outro
                    if (outro != null && !outroShown && args.queueIds.isNotEmpty() && overlay is Overlay.None && partyId == null &&
                        t >= outro.start && ui.duration > 0 && t < ui.duration / 1000.0 - 5
                    ) {
                        outroShown = true
                        showNext()
                    }
                    // Near the end: get the next episode's sources ready so it starts at once.
                    if (!nextPrefetched && args.queueIds.isNotEmpty() && ui.duration > 0 &&
                        (ui.position > ui.duration * 0.85 || (outro != null && t > outro.start - 90))
                    ) {
                        nextPrefetched = true
                        StreamPrefetch.warm(this@PlayerActivity, args.type, args.queueIds[0])
                    }
                    // a minute into an episode, the next one gets ready at Real-Debrid
                    if (!nextPrepared && args.queueIds.isNotEmpty() && ui.position > 20_000) {
                        nextPrepared = true
                        lifecycleScope.launch {
                            // this one came from a torrent (Debrid didn't have it): ask Debrid for it (its season pack, usually)
                            if (currentKey?.contains("://") == false) Api.prepare(args.type, args.videoId)
                            args.queueIds.take(2).forEach { Api.prepare(args.type, it) }
                        }
                    }
                    if (autoPipFor != ui.playing) {
                        autoPipFor = ui.playing
                        updatePipParams()
                    }
                }
                val windowOpen = ui.subsOpen || ui.syncOpen || ui.audioOpen || ui.speedOpen || ui.moreOpen || ui.episodesOpen || ui.chatOpen
                if (ui.visible && ui.playing && !windowOpen && System.currentTimeMillis() - ui.lastPoke > 4500) {
                    ui.visible = false
                }
            }
        }
    }

    // ---------- actions used by the controls ----------

    override fun poke() {
        ui.lastPoke = System.currentTimeMillis()
        autoStreak = 0 // someone is there
    }

    private fun show() {
        ui.visible = true
        poke()
        if (::composeView.isInitialized) composeView.requestFocus()
    }

    override fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        ui.playing = !ui.playing
        poke()
        beatNow()
    }

    override fun seekTo(ms: Long) {
        val p = player ?: return
        p.seekTo(ms.coerceIn(0, (p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)))
        ui.position = p.currentPosition
        ui.sceneCast = null // another moment
        poke()
        beatNow()
    }

    private var flashJob: Job? = null
    override fun seekBy(sec: Int) {
        val p = player ?: return
        seekTo(p.currentPosition + sec * 1000L)
        ui.flash = if (sec > 0) "+$sec ث" else "−${-sec} ث"
        flashJob?.cancel()
        flashJob = lifecycleScope.launch {
            delay(650)
            ui.flash = null
        }
    }

    override fun back() = finish()

    override fun finish() {
        // Expanded from picture-in-picture, the player lives in its own task: go back to the app, not the launcher.
        if (wasInPip) {
            runCatching {
                startActivity(Intent(this, com.fivebroz.android.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        }
        super.finish()
    }

    // ---------- speed, zoom, intro, gestures ----------

    override fun setSpeed(speed: Float) {
        ui.speed = speed
        player?.setPlaybackSpeed(speed)
        poke()
    }

    override fun skipIntro() {
        ui.showSkipIntro = false
        val p = player ?: return
        val t = p.currentPosition / 1000.0
        val seg = segments
        val recap = seg?.recap?.takeIf { t >= it.start && t < it.end }
        val intro = seg?.intro?.takeIf { t >= it.start && t < it.end }
        when {
            recap != null -> { recapSkipped = true; seekTo((recap.end * 1000).toLong()) }
            intro != null -> { introSkipped = true; seekTo((intro.end * 1000).toLong()) }
            else -> { introSkipped = true; seekTo(p.currentPosition + 85_000) }
        }
    }

    // ---- page data (loading screen, episode picker) ----
    private var backdrop by mutableStateOf<String?>(null)
    private var logo by mutableStateOf<String?>(null)
    private var pageDetail by mutableStateOf<com.fivebroz.android.data.Detail?>(null)
    private var allEpisodes by mutableStateOf<List<com.fivebroz.android.data.Episode>>(emptyList())

    override val episodes get() = allEpisodes
    override val currentVideoId get() = args.videoId

    override fun playEpisode(e: com.fivebroz.android.data.Episode) {
        saveNow()
        val after = allEpisodes.dropWhile { it.id != e.id }.drop(1).take(30)
        args = args.copy(
            videoId = e.id,
            label = com.fivebroz.android.ui.epLabel(e),
            streamUrl = null,
            queueIds = ArrayList(after.map { it.id }),
            queueLabels = ArrayList(after.map { com.fivebroz.android.ui.epLabel(it) }),
        )
        autoStreak = 0
        begin()
    }

    // ---- intro / recap / credits (IntroDB) and binge behaviour ----
    private var segments: Api.Segments? = null
    private var recapSkipped = false
    private var outroShown = false
    private var nextPrefetched = false
    /** Episodes started automatically in a row with nobody touching anything. */
    private var autoStreak = 0

    override fun hold2x(on: Boolean) {
        val p = player ?: return
        ui.held2x = on
        p.setPlaybackSpeed(if (on) 2f else ui.speed)
    }

    // Night mode: compress loud effects and lift dialogue (Android's dynamics processor).
    private var dynamics: android.media.audiofx.DynamicsProcessing? = null

    override fun setNightMode(on: Boolean) {
        ui.nightMode = on
        com.fivebroz.android.data.Prefs.nightMode = on
        applyNightMode()
    }

    private fun applyNightMode() {
        runCatching { dynamics?.release() }
        dynamics = null
        val p = player ?: return
        if (!ui.nightMode || android.os.Build.VERSION.SDK_INT < 28 || p.audioSessionId == 0) return
        runCatching {
            val cfg = android.media.audiofx.DynamicsProcessing.Config.Builder(
                android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                false, 0, true, 1, false, 0, true,
            ).build()
            val d = android.media.audiofx.DynamicsProcessing(0, p.audioSessionId, cfg)
            for (ch in 0 until 2) {
                val band = d.getMbcBandByChannelIndex(ch, 0)
                band.threshold = -32f
                band.ratio = 4f
                band.attackTime = 3f
                band.releaseTime = 120f
                band.postGain = 10f
                d.setMbcBandByChannelIndex(ch, 0, band)
                val lim = d.getLimiterByChannelIndex(ch)
                lim.threshold = -2f
                d.setLimiterByChannelIndex(ch, lim)
            }
            d.enabled = true
            dynamics = d
        }
    }

    private val thumbs = Thumbs()
    @Volatile private var pauseShowing = false
    private var subLift = -1f
    private val faces by lazy { Faces(applicationContext) }
    private var looking = false

    init { ui.thumbs = thumbs }

    private fun sceneStep(durationMs: Long): Long = if (durationMs > 40 * 60_000) 5 * 60_000L else 2 * 60_000L

    override fun lookInScene() {
        if (looking || ui.sceneCast != null) return
        val cast = pageDetail?.people.orEmpty()
        if (cast.isEmpty()) { ui.sceneCast = emptyList(); return }
        looking = true
        ui.sceneBusy = true
        val pos = player?.currentPosition ?: 0
        val spoken = subClock.around(pos, subOffset, before = 8, after = 2).first.joinToString(" ") { it.text }
        thumbs.grabScreen(playerView.videoSurfaceView as? android.view.SurfaceView) { frame ->
            if (frame == null) { looking = false; ui.sceneBusy = false; ui.sceneCast = emptyList(); return@grabScreen }
            lifecycleScope.launch {
                val who = withContext(Dispatchers.IO) { runCatching { faces.whoIsIn(frame, cast, spoken) }.getOrElse { Log.w("5broz", "faces failed: $it"); emptyList() } }
                looking = false
                ui.sceneBusy = false
                // only if still paused on the same moment
                if (player?.isPlaying != true) ui.sceneCast = who
                Log.i("5broz", "faces: in scene ${who.map { it.name }}")
            }
        }
    }

    override fun shareScene() {
        val p = player ?: return
        val sv = playerView.videoSurfaceView as? android.view.SurfaceView ?: return
        if (!sv.holder.surface.isValid || sv.width == 0) return
        val line = subClock.currentText.trim()
        val w = minOf(sv.width, 1600)
        val h = (w * sv.height / sv.width.toFloat()).toInt()
        val frame = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        ui.flash = "لحظة…"
        android.view.PixelCopy.request(sv, frame, { res ->
            if (res != android.view.PixelCopy.SUCCESS) {
                ui.flash = "تعذّر التقاط المشهد"
                lifecycleScope.launch { delay(1500); ui.flash = null }
                return@request
            }
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                val card = SceneCard.draw(this@PlayerActivity, frame, line, args.name, args.label)
                val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
                val f = java.io.File(dir, "scene.jpg")
                f.outputStream().use { card.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
                val uri = androidx.core.content.FileProvider.getUriForFile(this@PlayerActivity, "$packageName.files", f)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    ui.flash = null
                    val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_TEXT, "${args.name} — على 5broz")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { startActivity(Intent.createChooser(send, "شارك المشهد")) }
                }
            }
        }, android.os.Handler(android.os.Looper.getMainLooper()))
    }

    override fun continueOnTv(to: com.fivebroz.android.data.Device?) {
        lifecycleScope.launch {
            val tv = to ?: run {
                ui.flash = "نبحث عن التلفزيون…"
                val list = com.fivebroz.android.data.Household.tvs(this@PlayerActivity)
                ui.flash = null
                when (list.size) {
                    0 -> {
                        ui.flash = "افتح 5broz على التلفزيون أولاً"
                        delay(2500); ui.flash = null
                        return@launch
                    }
                    1 -> list[0]
                    else -> { ui.tvChoices = list; return@launch }
                }
            }
            val p = player
            val pos = (p?.currentPosition ?: 0) / 1000
            saveNow()
            val ok = com.fivebroz.android.data.Household.send(
                tv.id, "play",
                org.json.JSONObject()
                    .put("type", args.type).put("metaId", args.metaId).put("name", args.name)
                    .put("poster", args.poster ?: "").put("videoId", args.videoId).put("label", args.label)
                    .put("pos", pos),
            )
            if (ok) {
                p?.pause()
                ui.flash = "يكمل على ${tv.name} ✓"
                delay(1800)
                finish()
            } else {
                ui.flash = "تعذّر الإرسال — تأكد من الاتصال"
                delay(2000); ui.flash = null
            }
        }
    }

    override fun openExternal() {
        val url = currentUrl ?: return
        player?.pause()
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*")
            .putExtra("title", args.name)
            .putExtra("position", player?.currentPosition?.toInt() ?: 0)
        try {
            startActivity(Intent.createChooser(i, "افتح في"))
        } catch (_: Exception) {
            flash("لا يوجد مشغّل فيديو آخر على هذا الجهاز")
        }
    }

    /** "1080p · H.264 · 5.1" from what is actually playing. */
    private fun updateBadges(p: Player) {
        val v = (p as? ExoPlayer)?.videoFormat
        val a = (p as? ExoPlayer)?.audioFormat
        val res = v?.height?.takeIf { it > 0 }?.let { h ->
            when {
                h >= 2000 -> "4K"
                h >= 1000 -> "1080p"
                h >= 700 -> "720p"
                else -> "${h}p"
            }
        }
        val codec = when {
            v?.sampleMimeType?.contains("hevc") == true -> "HEVC"
            v?.sampleMimeType?.contains("avc") == true -> "H.264"
            v?.sampleMimeType?.contains("av01") == true -> "AV1"
            v?.sampleMimeType?.contains("vp9") == true -> "VP9"
            else -> null
        }
        val ch = when (a?.channelCount) {
            6 -> "5.1"
            8 -> "7.1"
            2 -> "ستيريو"
            else -> null
        }
        ui.badges = listOfNotNull(res, codec, ch).joinToString(" · ").ifBlank { null }
        v?.frameRate?.takeIf { it > 0 }?.let { matchFrameRate(it) }
    }

    /** TV: switch the display to a refresh rate that is a multiple of the film's (no judder). */
    private var fpsSwitched = false
    private fun matchFrameRate(fps: Float) {
        if (!isTv || fpsSwitched || !com.fivebroz.android.data.Prefs.matchFrameRate) return
        runCatching {
            @Suppress("DEPRECATION")
            val display = windowManager.defaultDisplay
            val cur = display.mode
            val best = display.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                .minByOrNull { m ->
                    val k = m.refreshRate / fps
                    val mult = Math.round(k)
                    if (mult < 1) 99f else kotlin.math.abs(k - mult) * 10 + (mult - 1) * 0.01f
                } ?: return
            val k = best.refreshRate / fps
            if (kotlin.math.abs(k - Math.round(k)) < 0.01 && best.modeId != cur.modeId) {
                window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
                fpsSwitched = true
                Log.i("5broz", "frame rate match: ${fps}fps -> ${best.refreshRate}Hz")
            }
        }
    }

    override fun setFill(fill: Boolean) {
        ui.fill = fill
        playerView.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
        ui.flash = if (fill) "ملء الشاشة" else "الحجم الأصلي"
        flashJob?.cancel()
        flashJob = lifecycleScope.launch { delay(800); ui.flash = null }
        poke()
    }

    override fun adjustBrightness(delta: Float): Float {
        val lp = window.attributes
        var cur = lp.screenBrightness
        if (cur < 0) {
            cur = runCatching {
                android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
            }.getOrDefault(0.5f)
        }
        val next = (cur + delta).coerceIn(0.01f, 1f)
        lp.screenBrightness = next
        window.attributes = lp
        return next
    }

    override fun adjustVolume(delta: Float): Float {
        val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        if (volumeLevel < 0) volumeLevel = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / max.toFloat()
        volumeLevel = (volumeLevel + delta).coerceIn(0f, 1f)
        val steps = Math.round(volumeLevel * max)
        if (steps != am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)) {
            runCatching { am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, steps, 0) }
        }
        return volumeLevel
    }

    // ---------- picture-in-picture ----------

    override val canPip: Boolean
        get() = !isTv && android.os.Build.VERSION.SDK_INT >= 26 &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    @androidx.annotation.RequiresApi(26)
    private fun pipParams(): android.app.PictureInPictureParams {
        val v = player?.videoSize
        val w = v?.width?.takeIf { it > 0 } ?: 16
        val h = v?.height?.takeIf { it > 0 } ?: 9
        // Android only accepts ratios between 1:2.39 and 2.39:1.
        val r = (w.toFloat() / h).coerceIn(1 / 2.3f, 2.3f)
        val b = android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational((r * 1000).toInt(), 1000))
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            // Swiping home while a video plays slides it into a small window, like YouTube.
            b.setAutoEnterEnabled(ui.playing).setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun updatePipParams() {
        if (!canPip) return
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    override fun enterPip() {
        if (!canPip) return
        ui.visible = false
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters on its own (auto-enter); older versions need the nudge.
        if (android.os.Build.VERSION.SDK_INT < 31 && canPip && player?.isPlaying == true && overlay is Overlay.None) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        ui.inPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            wasInPip = true
            ui.visible = false
            ui.subsOpen = false
            ui.audioOpen = false
            ui.speedOpen = false
            ui.chatOpen = false
        }
    }

    override fun subtitleOptions(): List<SubOption> {
        val p = player ?: return emptyList()
        val off = p.trackSelectionParameters.disabledTrackTypes.contains(MC.TRACK_TYPE_TEXT)
        val out = mutableListOf(
            SubOption("بدون ترجمة", off && userSubId == null) {
                leaveUserSub()
                sessionLang = "off"
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, true).build()
            },
        )
        p.currentTracks.groups.filter { it.type == MC.TRACK_TYPE_TEXT }.forEachIndexed { i, g ->
            val f = g.getTrackFormat(0)
            val label = f.label ?: f.language?.let { if (it.startsWith("ar")) "العربية" else it } ?: "ترجمة ${i + 1}"
            out += SubOption(label, !off && userSubId == null && g.isSelected && g.mediaTrackGroup != refGroup) {
                leaveUserSub()
                sessionLang = if (f.language?.startsWith("en") == true) "en" else "ar"
                if (!chooseText(p, g.mediaTrackGroup)) {
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, 0))
                        .build()
                }
            }
        }
        // Files people added themselves
        for (u in userSubs.filter { !(transcribeOk && it.label == HEAR_LABEL) }) {
            val name = if (u.mine) "ملفي: ${u.label}" else "من ${u.byName ?: "العائلة"}: ${u.label}"
            out += SubOption(name, userSubId == u.id) { useUserSub(u) }
        }
        userSubs.firstOrNull { it.id == userSubId && it.mine && !it.shared }?.let { u ->
            out += SubOption("شارك «${u.label}» مع العائلة", false) {
                lifecycleScope.launch {
                    if (com.fivebroz.android.data.UserSubs.setShared(u.id, true)) {
                        userSubs = userSubs.map { if (it.id == u.id) it.copy(shared = true) else it }
                        flash("صارت للعائلة كلها ✓")
                    } else flash("ما انحفظت — تأكد من النت")
                }
            }
        }
        if (transcribeOk) {
            out += SubOption(if (hearing != null) "$HEAR_LABEL (شغّالة)" else "$HEAR_LABEL…", userSubId == "hear") { startHearing() }
        }
        out += if (isTv) {
            SubOption("ملف ترجمة من جوالك…", false) { flash("من جوالك: الريموت ← «أرسل ملف ترجمة»") }
        } else {
            SubOption("إضافة ملف ترجمة من جهازي…", false) { runCatching { pickSub.launch(arrayOf("*/*")) } }
        }
        return out
    }

    // ---------- the subtitle panel: languages, then their files; a second one under the first ----------

    private var choiceKey: String? = null
    private var lastPlayError: String? = null
    private var secondFile: SubFile? = null
    private var primaryFile: SubFile? = null

    private fun langName(code: String): String = when (code.lowercase()) {
        "ara", "ar" -> "العربية"
        "eng", "en" -> "English"
        "pob" -> "البرتغالية (البرازيل)"
        else -> runCatching { java.util.Locale(code).getDisplayLanguage(java.util.Locale("ar")) }.getOrNull()?.takeIf { it.isNotBlank() && it != code } ?: code
    }

    private fun cleanName(f: String?): String =
        (f ?: "").substringBeforeLast('.').replace(Regex("[._]+"), " ").replace(Regex("\\s+"), " ").trim().take(46).ifBlank { "ترجمة" }

    override fun subtitleCatalog(): List<SubLang> {
        val file = currentFile?.lowercase()?.substringBeforeLast('.')
        // "made for your copy" is believable for a file or two, not for a whole list
        val trusted = subs.groupBy { it.lang.lowercase() }.filterValues { l -> l.count { it.hash } in 1..2 }.keys
        fun fileOf(s: Subtitle) = SubFile(
            key = "u:" + s.url,
            label = cleanName(s.file),
            tags = listOfNotNull(
                if (s.hash && s.lang.lowercase() in trusted) "مطابقة لنسختك ✓" else if (file != null && s.file?.lowercase()?.substringBeforeLast('.') == file) "نفس نسختك" else null,
                s.source,
                s.fps?.let { "%.3g fps".format(java.util.Locale.US, it) },
            ),
            url = s.url,
        )
        val groups = subs.groupBy { s -> s.lang.lowercase().let { if (it == "ar" || it == "arabic") "ara" else if (it == "en" || it == "english") "eng" else it } }
        val out = ArrayList<SubLang>()
        // Arabic: the files, then the family's, then the machine ones
        val ar = ArrayList<SubFile>()
        groups["ara"]?.sortedByDescending { it.hash }?.forEach { ar += fileOf(it) }
        userSubs.forEach { u ->
            ar += SubFile("user:" + u.id, u.label, listOf(if (u.mine) "ملفي" else "من ${u.byName ?: "العائلة"}"), userId = u.id)
        }
        val english = groups["eng"]?.firstOrNull { it.hash } ?: groups["eng"]?.firstOrNull()
        if (translateOk && english != null) ar += SubFile("tr:" + english.url, "ترجمة آلية من الإنجليزية", listOf("آلية"), url = english.url, translate = true)
        if (transcribeOk) ar += SubFile("hear", HEAR_LABEL, listOf(if (hearing != null) "شغّالة" else "من صوت الفيلم"))
        if (ar.isNotEmpty()) out += SubLang("ara", "العربية", ar)
        groups["eng"]?.let { l -> out += SubLang("eng", "English", l.sortedByDescending { it.hash }.map(::fileOf)) }
        groups.filterKeys { it != "ara" && it != "eng" }.entries.sortedByDescending { it.value.size }.forEach { (code, l) ->
            out += SubLang(code, langName(code), l.sortedByDescending { it.hash }.map(::fileOf))
        }
        return out
    }

    override val subChoice: String?
        get() = when {
            player?.trackSelectionParameters?.disabledTrackTypes?.contains(MC.TRACK_TYPE_TEXT) == true && userSubId == null -> null
            choiceKey != null -> choiceKey
            userSubId == "hear" -> "hear"
            userSubId != null -> "user:$userSubId"
            else -> subClock.url?.let { u -> runCatching { Uri.parse(u).getQueryParameter("u") }.getOrNull() }?.let { "u:$it" } ?: "auto"
        }

    override val secondChoice: String? get() = secondFile?.key

    override fun chooseSubtitle(f: SubFile?) {
        val p = player ?: return
        if (f != null && p.trackSelectionParameters.disabledTrackTypes.contains(MC.TRACK_TYPE_TEXT)) {
            sessionLang = "ar"
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, false).build()
        }
        if (f == null) {
            leaveUserSub()
            choiceKey = null
            primaryFile = null
            sessionLang = "off"
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, true).build()
            subClock.set(null, null)
            return
        }
        when {
            f.key == "hear" -> { choiceKey = "hear"; primaryFile = null; startHearing() }
            f.userId != null -> {
                choiceKey = f.key
                primaryFile = null
                userSubs.firstOrNull { it.id == f.userId }?.let { useUserSub(it) }
            }
            f.url != null -> {
                if (userSubId == "hear") stopHearing()
                choiceKey = f.key
                primaryFile = f
                loadChoice()
            }
        }
    }

    override fun chooseSecond(f: SubFile?) {
        secondFile = f?.takeIf { it.url != null }
        // the second line rides on the first: the server lays it under, timed to it
        if (primaryFile == null) {
            // the first one is the one the player picked: take it over as a choice
            val src = subClock.url?.let { u -> runCatching { Uri.parse(u).getQueryParameter("u") }.getOrNull() }
            val tr = subClock.url?.let { u -> runCatching { Uri.parse(u).getQueryParameter("tr") }.getOrNull() } == "ar"
            if (src == null) { flash("اختر الترجمة الأولى أول"); return }
            primaryFile = SubFile((if (tr) "tr:" else "u:") + src, currentSubLabel ?: "الترجمة", emptyList(), url = src, translate = tr)
            choiceKey = primaryFile!!.key
        }
        loadChoice()
    }

    /** Fetch the chosen file (with the second under it, if any) and draw it ourselves. */
    /**
     * [quiet]: a choice the app made by itself (automatic sync). If its file won't load, nothing is
     * said and [onFail] puts back what was showing; only a file you picked yourself gets a message.
     */
    private fun loadChoice(quiet: Boolean = false, onFail: () -> Unit = {}) {
        val f = primaryFile ?: return
        val url = f.url ?: return
        val hash = subs.firstOrNull { it.url == url }?.hash == true
        val proxied = Api.subtitleProxy(url, 0f, subRef.takeIf { !hash && !f.translate }, secondFile?.url, translate = f.translate)
        userSubId = "ext"
        lifecycleScope.launch {
            val text = runCatching { Net.get(proxied) }.getOrNull()
            if (text == null || !text.contains("-->")) {
                com.fivebroz.android.Problems.report("subtitle", args.videoId, args.name, "${f.label.take(80)} — ${runCatching { Uri.parse(url).host }.getOrNull()}${if (quiet) " (auto)" else ""}")
                if (quiet) onFail() else flash("ما قدرنا نجيب هالملف، جرّب غيره")
                return@launch
            }
            if (choiceKey != f.key) return@launch
            showSub(proxied, f.label + (secondFile?.let { " + ثانية" } ?: ""), text)
            if (quiet) quietNote("الترجمة انضبطت على هذا الملف")
        }
    }

    override fun allLines(): Pair<List<SubClock.Pick>, Int> =
        player?.let { subClock.all(it.currentPosition, subOffset) } ?: (emptyList<SubClock.Pick>() to -1)

    override fun addSubtitleFile() {
        if (isTv) flash("من جوالك: الريموت ← «أرسل ملف ترجمة»") else runCatching { pickSub.launch(arrayOf("*/*")) }
    }

    // ---------- subtitle files people add ----------

    private var userSubs by mutableStateOf<List<com.fivebroz.android.data.UserSubs.Item>>(emptyList())
    private var userSubId: String? = null

    private val pickSub = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addFromDevice(uri)
    }

    private fun loadUserSubs(thenUse: String? = null) {
        val vid = args.videoId
        lifecycleScope.launch {
            val list = com.fivebroz.android.data.UserSubs.list(vid)
            if (vid != args.videoId) return@launch
            userSubs = list
            Log.i("5broz", "usersubs ${list.size} for $vid")
            (thenUse?.let { id -> list.firstOrNull { it.id == id } })?.let { useUserSub(it) }
        }
    }

    private fun addFromDevice(uri: Uri) {
        lifecycleScope.launch {
            val (name, vtt) = withContext(Dispatchers.IO) {
                runCatching {
                    val n = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: "ترجمة"
                    val bytes = contentResolver.openInputStream(uri)!!.use { it.readNBytesCompat(4_000_000) }
                    n.substringBeforeLast('.').take(40) to com.fivebroz.android.data.UserSubs.toVtt(com.fivebroz.android.data.UserSubs.decode(bytes))
                }.getOrDefault("" to null)
            }
            if (vtt == null) { flash("الملف ما فيه ترجمة نقدر نقرأها"); return@launch }
            val id = com.fivebroz.android.data.UserSubs.add(args.videoId, name, vtt)
            if (id == null) {
                // still works now, just not saved
                showUserSub("local", name, vtt)
                flash("تشتغل الحين، بس ما انحفظت — تأكد من النت")
                return@launch
            }
            flash("انضافت ✓ تقدر تشاركها من قائمة الترجمة")
            loadUserSubs(thenUse = id)
        }
    }

    private fun useUserSub(u: com.fivebroz.android.data.UserSubs.Item) {
        lifecycleScope.launch {
            val vtt = com.fivebroz.android.data.UserSubs.text(u.id) ?: run { flash("ما قدرت أجيب الملف"); return@launch }
            showUserSub(u.id, u.label, vtt)
        }
    }

    private fun showUserSub(id: String, label: String, vtt: String) {
        userSubId = id
        choiceKey = "user:$id"
        showSub("user:$id", label, vtt)
    }

    /** Draw [vtt] as the subtitle (a file chosen by hand: the player's own picking stays out of it). */
    private fun showSub(urlKey: String, label: String, vtt: String) {
        if (userSubId == null) userSubId = "ext"
        subClock.set(urlKey, vtt)
        subClock.scale = 1.0
        currentSubLabel = label
        firstPick = null
        sharedBy = null
        autoKind = null
        Log.i("5broz", "subtitle chosen: ${label.take(40)} lines=${subClock.starts().size}")
        val id = urlKey
        // Someone already fixed this file's timing on this copy of the film: use it.
        lifecycleScope.launch {
            val key = syncKey() ?: return@launch
            val shared = withContext(Dispatchers.IO) { com.fivebroz.android.data.Db.sharedSync(key) } ?: return@launch
            if (subClock.url == id && (shared.offset != 0f || shared.scale != 1.0)) {
                subOffset = shared.offset
                subClock.scale = shared.scale
                sharedBy = shared.by
            }
        }
    }

    /** Back to the subtitles the player found (the menu's other choices). */
    private fun leaveUserSub() {
        if (userSubId == null) return
        if (userSubId == "hear") stopHearing()
        userSubId = null
        subClock.set(null, null)
        player?.let { loadChosenSubtitle(it.currentTracks) }
    }

    // ---------- subtitles by ear (films with none anywhere) ----------

    private var transcribeOk = false
    private var hearing: Hearing? = null
    private var heardLines: List<Triple<Long, Long, String>> = emptyList()
    private var hearSubId: String? = null
    private var hearSaveJob: Job? = null

    private fun startHearing() {
        val p = player ?: return
        val url = currentUrl ?: return
        if (hearing != null && userSubId == "hear") return
        val audioLang = p.currentTracks.groups.firstOrNull { it.type == MC.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)?.language?.takeIf { it != "und" }
        val saved = userSubs.firstOrNull { it.label == HEAR_LABEL }
        userSubId = "hear"
        currentSubLabel = HEAR_LABEL
        autoKind = null
        firstPick = null
        sharedBy = null
        subClock.set("hear:${args.videoId}", UserSubs_vtt(heardLines))
        subClock.scale = 1.0
        flash("نسمع الفيلم ونترجم… أول الجمل بعد ثواني")
        lifecycleScope.launch {
            if (saved != null && heardLines.isEmpty()) {
                hearSubId = saved.id
                com.fivebroz.android.data.UserSubs.text(saved.id)?.let { heardLines = com.fivebroz.android.data.UserSubs.cues(it) }
                if (userSubId != "hear") return@launch
                subClock.update(UserSubs_vtt(heardLines))
                Log.i("5broz", "hearing: ${heardLines.size} lines saved from before")
            }
            val h = Hearing(
                this@PlayerActivity, lifecycleScope, url, dataSources(currentHeaders), audioLang,
                nowMs = { autoSync.posMs },
                onLines = { all -> heardLines = all; if (userSubId == "hear") subClock.update(UserSubs_vtt(all)); saveHeard() },
                onNote = { flash(it) },
            )
            h.seed(heardLines)
            hearing = h
            h.start(p.currentPosition)
        }
    }

    private fun stopHearing() {
        hearing?.stop()
        hearing = null
    }

    /** What was heard is kept for the family, so nobody waits for it again. */
    private fun saveHeard() {
        hearSaveJob?.cancel()
        hearSaveJob = lifecycleScope.launch {
            delay(1500)
            val vtt = UserSubs_vtt(heardLines)
            val id = hearSubId
            if (id == null) hearSubId = com.fivebroz.android.data.UserSubs.add(args.videoId, HEAR_LABEL, vtt, shared = true)
            else com.fivebroz.android.data.UserSubs.setText(id, vtt)
        }
    }

    private fun UserSubs_vtt(l: List<Triple<Long, Long, String>>) = com.fivebroz.android.data.UserSubs.vtt(l)

    /** A phone sent a subtitle file to this TV. */
    fun receiveSub(id: String) {
        lifecycleScope.launch {
            com.fivebroz.android.data.UserSubs.claim(id, args.videoId)
            flash("وصلت الترجمة من الجوال ✓")
            loadUserSubs(thenUse = id)
        }
    }

    override val subtitleOffset: Float get() = subOffset

    override fun resetSubtitleDelay() {
        subClock.scale = 1.0
        firstPick = null
        shiftSubtitles(-subOffset)
    }

    /** Colour, background box, size and height of the subtitles (per profile). */
    override fun applySubStyle() {
        val color = if (com.fivebroz.android.data.Prefs.subColor == "yellow") AColor.rgb(255, 221, 87) else AColor.WHITE
        val box = com.fivebroz.android.data.Prefs.subBox
        subView.apply {
            setStyle(
                CaptionStyleCompat(
                    color, if (box) AColor.argb(170, 0, 0, 0) else AColor.TRANSPARENT, AColor.TRANSPARENT,
                    if (box) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_OUTLINE, AColor.BLACK,
                    SubFonts.now(this@PlayerActivity, com.fivebroz.android.data.Prefs.subFont) ?: ResourcesCompat.getFont(this@PlayerActivity, R.font.plex_medium),
                ),
            )
            setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * com.fivebroz.android.data.Prefs.subScale)
            setBottomPaddingFraction(com.fivebroz.android.data.Prefs.subPos)
        }
        subLift = -1f // the render loop re-applies the right height
        // a typeface not on the device yet: fetch it, then dress the lines again
        val slug = com.fivebroz.android.data.Prefs.subFont
        if (SubFonts.now(this, slug) == null) lifecycleScope.launch {
            if (SubFonts.get(this@PlayerActivity, slug) != null && com.fivebroz.android.data.Prefs.subFont == slug) applySubStyle()
            else if (com.fivebroz.android.data.Prefs.subFont == slug) flash("ما قدرنا نجيب الخط، تأكد من النت")
        }
    }

    override val subFont: String get() = com.fivebroz.android.data.Prefs.subFont

    override fun setSubFont(slug: String) {
        com.fivebroz.android.data.Prefs.subFont = slug
        applySubStyle()
    }

    override val pauseWhilePicking: Boolean get() = com.fivebroz.android.data.Prefs.subPausePicking

    private var pausedForPanel = false

    override fun setPauseWhilePicking(on: Boolean) {
        com.fivebroz.android.data.Prefs.subPausePicking = on
        panelOpened(ui.subsOpen)
    }

    /** With "stop while I choose" on, the film waits while the panel is open. */
    override fun panelOpened(open: Boolean) {
        val p = player ?: return
        if (open && com.fivebroz.android.data.Prefs.subPausePicking && p.isPlaying) { p.pause(); pausedForPanel = true }
        if ((!open || !com.fivebroz.android.data.Prefs.subPausePicking) && pausedForPanel) { pausedForPanel = false; p.play() }
    }

    override val secondLanguage: Boolean get() = com.fivebroz.android.data.Prefs.subSecond

    override fun setSecondLanguage(on: Boolean) {
        com.fivebroz.android.data.Prefs.subSecond = on
        // the second line rides on the first: redraw the words, the film keeps going
        val en = SubSync.best(subs, currentFile) { it.isEnglish }
        chooseSecond(if (on && en != null) SubFile("u:" + en.url, "English", emptyList(), url = en.url) else null)
    }

    /** Move the subtitles earlier or later: instant (SubClock draws them), the film keeps playing. */
    override fun shiftSubtitles(deltaSec: Float) {
        autoOff = true
        autoKind = null
        subOffset = (Math.round((subOffset + deltaSec) * 10) / 10f).coerceIn(-180f, 180f)
        com.fivebroz.android.data.Prefs.setSubDelay(args.videoId, subOffset)
        player?.let { subClock.render(it.currentPosition, subOffset) }
        shareSync()
        poke()
    }

    private var currentSubLabel: String? = null
    private var nextPrepared = false

    // ---------- automatic subtitle timing ----------

    private val autoSync = AutoSync()
    private var refRenderer: androidx.media3.exoplayer.Renderer? = null
    private var refGroup: androidx.media3.common.TrackGroup? = null
    private var refPicked = false
    private var hasReference = false
    /** The person set the timing by hand on this film: leave it alone. */
    private var autoOff = false
    /** "file" or "ear" while the timing on screen is the automatic one. */
    private var autoKind by mutableStateOf<String?>(null)

    private fun textRenderer(p: ExoPlayer, ours: Boolean): Int? =
        (0 until p.rendererCount).firstOrNull { p.getRendererType(it) == MC.TRACK_TYPE_TEXT && (p.getRenderer(it) === refRenderer) == ours }

    /** Shows [group] through the main subtitle reader only (the reference reader keeps its own). */
    private fun chooseText(p: ExoPlayer, group: androidx.media3.common.TrackGroup): Boolean {
        val sel = p.trackSelector as? DefaultTrackSelector ?: return false
        val main = textRenderer(p, ours = false) ?: return false
        val groups = sel.currentMappedTrackInfo?.getTrackGroups(main) ?: return false
        val gi = groups.indexOf(group)
        if (gi < 0) return false
        sel.setParameters(
            sel.buildUponParameters()
                .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(MC.TRACK_TYPE_TEXT)
                .setSelectionOverride(main, groups, DefaultTrackSelector.SelectionOverride(gi, 0)),
        )
        return true
    }

    /** The film's own subtitle track (English first), read silently as the clock to time ours by. */
    private fun pickReference(p: ExoPlayer) {
        if (refPicked) return
        val sel = p.trackSelector as? DefaultTrackSelector ?: return
        val info = sel.currentMappedTrackInfo ?: return
        val idx = textRenderer(p, ours = true) ?: return
        val groups = info.getTrackGroups(idx)
        if (groups.length == 0) return
        refPicked = true
        var best = -1
        var bestScore = 0
        for (g in 0 until groups.length) {
            val f = groups[g].getFormat(0)
            if (f.label != null && subUrlByLabel.containsKey(f.label)) continue // one of ours, not the file's
            if (f.selectionFlags and MC.SELECTION_FLAG_FORCED != 0 || f.label?.contains("forced", true) == true) continue
            if (info.getTrackSupport(idx, g, 0) != MC.FORMAT_HANDLED) continue
            val score = when {
                f.language?.startsWith("en") == true -> 3
                f.language?.startsWith("ar") == true -> 2
                else -> 1
            }
            if (score > bestScore) { best = g; bestScore = score }
        }
        if (best < 0) {
            Log.i("5broz", "autosync: the file has no subtitle track of its own; listening instead")
            return
        }
        hasReference = true
        refGroup = groups[best]
        val f = groups[best].getFormat(0)
        Log.i("5broz", "autosync: reference = the file's ${f.language} track (${f.sampleMimeType})")
        sel.setParameters(sel.buildUponParameters().setSelectionOverride(idx, groups, DefaultTrackSelector.SelectionOverride(best, 0)))
    }

    private fun onReferenceCues(g: androidx.media3.common.text.CueGroup) {
        if (g.cues.isEmpty()) return
        val now = player?.currentPosition ?: return
        val at = (g.presentationTimeUs / 1000).takeIf { g.presentationTimeUs != MC.TIME_UNSET && kotlin.math.abs(it - now) < 3000 } ?: now
        autoSync.fileCue(at)
    }

    private fun autoTick() {
        val p = player ?: return
        if (!subClock.hasLines) return
        val fit = autoSync.estimate(subClock.starts(), allowEar = !hasReference)
        Log.i("5broz", "autosync file=${autoSync.fileCount} ear=${autoSync.earCount} vote=[${autoSync.lastVote}] fit=${fit?.let { "${it.kind} ${it.offsetSec}s x${"%.4f".format(it.scale)} agree=${"%.2f".format(it.agree)}" }} now=${subOffset}s")
        fit ?: return
        val exact = currentSubLabel?.let { it.contains("مطابقة") || it.contains("✓") } == true
        if (autoOff || exact || sharedBy != null || userSubId == "hear") return
        if (autoKind == null && com.fivebroz.android.data.Prefs.subDelay(args.videoId) != 0f) return
        val off = (Math.round(fit.offsetSec * 20) / 20f).coerceIn(-600f, 600f)
        val step = if (fit.kind == "ear") 0.6f else 0.25f
        if (kotlin.math.abs(off - subOffset) < step && kotlin.math.abs(fit.scale - subClock.scale) < 0.001) {
            if (autoKind == null && kotlin.math.abs(off) < step) autoKind = fit.kind // already right: say so
            return
        }
        subOffset = off
        subClock.scale = fit.scale
        autoKind = fit.kind
        subClock.render(p.currentPosition, subOffset)
        Log.i("5broz", "AUTOSYNC applied ${fit.kind}: ${off}s x${fit.scale} (${fit.events} moments, ${"%.0f".format(fit.agree * 100)}% agree)")
    }
    private var sharedBy by mutableStateOf<String?>(null)
    /** First line picked by ear (video ms, subtitle ms): a second pick far away also fixes drift. */
    private var firstPick: Pair<Long, Long>? = null
    private var shareJob: Job? = null

    override fun syncLines(): Pair<List<SubClock.Pick>, Int> =
        player?.let { subClock.around(it.currentPosition, subOffset) } ?: (emptyList<SubClock.Pick>() to -1)

    override fun pickLine(startMs: Long) {
        val p = player ?: return
        autoOff = true
        autoKind = null
        val v = p.currentPosition - 400 // people choose a moment after they hear it
        val fp = firstPick
        if (fp != null && kotlin.math.abs(v - fp.first) > 8 * 60_000 && startMs != fp.second) {
            // Two points far apart: the subtitle runs at a different speed (25 vs 23.976 fps).
            val sc = (v - fp.first).toDouble() / (startMs - fp.second)
            if (sc in 0.94..1.06) {
                subClock.scale = sc
                subOffset = ((fp.first - fp.second * sc) / 1000.0).toFloat()
            } else {
                subOffset = ((v - startMs * subClock.scale) / 1000.0).toFloat()
            }
        } else {
            subOffset = ((v - startMs * subClock.scale) / 1000.0).toFloat()
        }
        subOffset = (Math.round(subOffset * 20) / 20f).coerceIn(-600f, 600f)
        firstPick = v to startMs
        sharedBy = null
        com.fivebroz.android.data.Prefs.setSubDelay(args.videoId, subOffset)
        subClock.render(p.currentPosition, subOffset)
        shareSync()
        flash("انضبطت ✓")
    }

    override fun subtitleStatus(): String? = when {
        currentSubLabel == null -> null
        sharedBy != null && (subOffset != 0f || subClock.scale != 1.0) -> "ضبطها $sharedBy ✓"
        autoKind == "file" -> "مضبوطة على ترجمة الملف ✓"
        autoKind == "ear" -> "مضبوطة بالسمع ✓"
        subOffset != 0f || subClock.scale != 1.0 -> "معدّلة ✓"
        currentSubLabel?.contains("مطابقة") == true -> "مطابقة لهالنسخة ✓"
        currentSubLabel?.contains("مضبوطة تلقائياً") == true -> "مضبوطة تلقائياً ✓"
        else -> null
    }

    /** This exact subtitle on this exact file, for sharing a fix with the family. */
    private fun syncKey(): String? {
        val u = subClock.url ?: return null
        val src = runCatching { Uri.parse(u).getQueryParameter("u") }.getOrNull() ?: u
        val f = currentFile ?: currentKey ?: return null
        val raw = "${args.videoId}|$src|$f"
        return java.security.MessageDigest.getInstance("SHA-1").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun shareSync() {
        val key = syncKey() ?: return
        shareJob?.cancel()
        shareJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(3000)
            com.fivebroz.android.data.Db.saveSharedSync(key, subOffset, subClock.scale)
        }
    }

    /** Whichever subtitle track is chosen, fetch its text once for SubClock. */
    private fun loadChosenSubtitle(tracks: Tracks) {
        val p = player ?: return
        val off = p.trackSelectionParameters.disabledTrackTypes.contains(MC.TRACK_TYPE_TEXT)
        if (userSubId != null) return // a file the person added is showing
        val label = if (off) null else tracks.groups.firstOrNull { it.type == MC.TRACK_TYPE_TEXT && it.isSelected && it.mediaTrackGroup != refGroup }?.getTrackFormat(0)?.label
        val url = label?.let { subUrlByLabel[it] }
        android.util.Log.i("5broz", "subclock chosen label=$label known=${subUrlByLabel.keys.size}")
        currentSubLabel = label
        if (url == subClock.url) return
        if (url == null) { subClock.set(null, null); return }
        lifecycleScope.launch {
            val text = runCatching {
                if (url.startsWith("file://")) withContext(Dispatchers.IO) { java.io.File(Uri.parse(url).path!!).readText() } else Net.get(url)
            }.getOrNull()
            if (player !== p) return@launch
            subClock.set(url, text)
            subClock.scale = 1.0
            if (autoKind != null) { subOffset = com.fivebroz.android.data.Prefs.subDelay(args.videoId); autoKind = null }
            firstPick = null
            sharedBy = null
            // Someone in the family already fixed this exact subtitle on this exact file: use it.
            if (com.fivebroz.android.data.Prefs.subDelay(args.videoId) == 0f) {
                val key = syncKey() ?: return@launch
                val shared = withContext(Dispatchers.IO) { com.fivebroz.android.data.Db.sharedSync(key) } ?: return@launch
                if (shared.offset != 0f || shared.scale != 1.0) {
                    subOffset = shared.offset
                    subClock.scale = shared.scale
                    sharedBy = shared.by
                    Log.i("5broz", "subtitle timing from the family: ${shared.offset}s x${shared.scale} by ${shared.by}")
                }
            }
        }
    }

    override fun audioOptions(): List<SubOption> {
        val p = player ?: return emptyList()
        val groups = p.currentTracks.groups.filter { it.type == MC.TRACK_TYPE_AUDIO }
        if (groups.size < 2) return emptyList()
        val ar = java.util.Locale("ar")
        return groups.mapIndexed { i, g ->
            val f = g.getTrackFormat(0)
            val lang = f.language?.takeIf { it != "und" }?.let { java.util.Locale(it).getDisplayLanguage(ar) }
            val ch = when (f.channelCount) {
                6 -> " · 5.1"
                8 -> " · 7.1"
                2 -> " · ستيريو"
                else -> ""
            }
            val label = listOfNotNull(f.label, lang).distinct().joinToString(" — ").ifBlank { "مسار ${i + 1}" } + ch
            SubOption(label, g.isSelected) {
                // Remembered for this series' next episodes.
                if (args.type == "series") com.fivebroz.android.data.Prefs.setAudioLang(args.metaId, f.language?.takeIf { it != "und" })
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, 0))
                    .build()
            }
        }
    }

    override fun setSubtitleSize(scale: Float) {
        com.fivebroz.android.data.Prefs.subScale = scale
        subScale = scale
        subView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale)
    }

    override fun otherSource() {
        ui.visible = false
        tryNext()
    }

    override val hasNextEpisode: Boolean get() = args.queueIds.isNotEmpty()

    override fun nextEpisode() {
        saveNow()
        playNext()
    }

    // ---------- watch party ----------

    override val inParty: Boolean get() = partyId != null
    override val partyIsHost: Boolean get() = isHost

    override fun startParty() {
        if (partyId != null) {
            ui.chatOpen = true
            return
        }
        lifecycleScope.launch {
            val host = com.fivebroz.android.data.Prefs.profileName.ifBlank { "مضيف" }
            val p = com.fivebroz.android.data.Parties.create(host, args.metaId, args.type, args.videoId)
            if (p == null) {
                ui.flash = "تعذّر إنشاء الغرفة"
                delay(1500)
                ui.flash = null
                return@launch
            }
            partyId = p.id
            isHost = true
            ui.partyCode = p.code
            android.util.Log.i("5broz", "party created code=${p.code}")
            ui.chatOpen = true
            startPartyLoops()
        }
    }

    override fun sendChat(text: String) {
        val id = partyId ?: return
        val t = text.trim()
        if (t.isEmpty()) return
        val me = com.fivebroz.android.data.Prefs.profileName.ifBlank { "ضيف" }
        if (t in REACTIONS) ui.floaters.add(System.nanoTime() to t)
        else ui.messages.add(com.fivebroz.android.data.PartyMessage("local-${System.nanoTime()}", me, t))
        lifecycleScope.launch { com.fivebroz.android.data.Parties.send(id, me, t) }
    }

    /** Host broadcasts position every few seconds; guests follow; both read chat. */
    private fun startPartyLoops() {
        partyJob?.cancel()
        partyJob = lifecycleScope.launch {
            var n = 0
            while (true) {
                val id = partyId ?: break
                val p = player
                if (isHost) {
                    if (p != null && n % 3 == 0) {
                        com.fivebroz.android.data.Parties.beat(id, p.currentPosition / 1000.0, p.isPlaying, args.videoId)
                    }
                } else {
                    val party = com.fivebroz.android.data.Parties.get(id)
                    if (party != null) {
                        if (ui.partyCode.isEmpty()) ui.partyCode = party.code
                        val vid = party.videoId
                        if (vid != null && vid != args.videoId) {
                            // Host moved on (e.g. next episode) — follow.
                            args = args.copy(videoId = vid, label = "", streamUrl = null, queueIds = arrayListOf(), queueLabels = arrayListOf())
                            begin()
                        } else if (p != null && overlay is Overlay.None) {
                            val drift = if (party.isPlaying && party.updatedAt > 0)
                                (System.currentTimeMillis() - party.updatedAt).coerceIn(0, 6000) / 1000.0 else 0.0
                            val target = party.positionSec + drift
                            if (kotlin.math.abs(p.currentPosition / 1000.0 - target) > 3.0) {
                                android.util.Log.i("5broz", "party sync: seek to ${target.toInt()}s (playing=${party.isPlaying})")
                                p.seekTo((target * 1000).toLong())
                            }
                            if (party.isPlaying && !p.isPlaying) p.play()
                            if (!party.isPlaying && p.isPlaying) p.pause()
                        }
                    }
                }
                if (n % 3 == 0) {
                    val msgs = com.fivebroz.android.data.Parties.messages(id)
                    if (msgs.isNotEmpty() && msgs.last().id != lastSeenMsg) {
                        val before = lastSeenMsg
                        lastSeenMsg = msgs.last().id
                        val me = com.fivebroz.android.data.Prefs.profileName.ifBlank { "ضيف" }
                        // New since last look (my own reactions already floated when I sent them).
                        val newOnes = if (before == null) emptyList() else msgs.drop(msgs.indexOfFirst { it.id == before } + 1)
                        newOnes.filter { it.body in REACTIONS && it.sender != me }.take(8).forEach { ui.floaters.add(System.nanoTime() to it.body) }
                        ui.messages.clear()
                        ui.messages.addAll(msgs.filter { it.body !in REACTIONS })
                        val text = newOnes.lastOrNull { it.body !in REACTIONS }
                        if (text != null && !ui.chatOpen) {
                            ui.bubble = "${text.sender ?: "ضيف"}: ${text.body}"
                            launch { delay(5000); ui.bubble = null }
                        }
                    }
                }
                n++
                delay(1000)
            }
        }
    }

    /** Host: push a beat right away after play/pause/seek so guests react quickly. */
    private fun beatNow() {
        val id = partyId ?: return
        if (!isHost) return
        val p = player ?: return
        lifecycleScope.launch { com.fivebroz.android.data.Parties.beat(id, p.currentPosition / 1000.0, p.isPlaying, args.videoId) }
    }

    // ---------- playback ----------

    private fun dataSources(headers: Map<String, String>): androidx.media3.datasource.DataSource.Factory =
        DefaultDataSource.Factory(
            this,
            OkHttpDataSource.Factory(Net.client.newBuilder().readTimeout(150, java.util.concurrent.TimeUnit.SECONDS).build()).setDefaultRequestProperties(headers),
        )

    private fun buildPlayer(headers: Map<String, String> = emptyMap(), local: Boolean = false): ExoPlayer {
        // Torrent pieces can take a while to arrive, so allow long reads.
        val http = OkHttpDataSource.Factory(
            Net.client.newBuilder().readTimeout(150, java.util.concurrent.TimeUnit.SECONDS).build(),
        ).setDefaultRequestProperties(headers)
        // Start with the subtitle choice this profile made last time.
        val lang = sessionLang
        val selector = DefaultTrackSelector(this).apply {
            setParameters(
                buildUponParameters()
                    .setPreferredTextLanguage(if (lang == "en") "en" else "ar")
                    .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, lang == "off")
                    .apply {
                        // kids hear Arabic when the file has it (dubbed cartoons), unless a choice was made
                        (com.fivebroz.android.data.Prefs.audioLang(args.metaId) ?: if (com.fivebroz.android.data.Prefs.profileKids) "ar" else null)?.let { setPreferredAudioLanguage(it) }
                    },
            )
        }
        return ExoPlayer.Builder(this)
            .setRenderersFactory(
                object : DefaultRenderersFactory(this) {
                    // A second, silent subtitle reader: it follows the film's own track so ours can be timed to it.
                    override fun buildTextRenderers(
                        context: android.content.Context,
                        output: androidx.media3.exoplayer.text.TextOutput,
                        outputLooper: android.os.Looper,
                        extensionRendererMode: Int,
                        out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
                    ) {
                        // Each track goes to one reader only, so split them: ours (fetched) to the main
                        // reader, the file's own tracks to the reference reader.
                        val mine = { f: androidx.media3.common.Format -> f.label != null && subUrlByLabel.containsKey(f.label) }
                        val main = ArrayList<androidx.media3.exoplayer.Renderer>()
                        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, main)
                        main.forEach { out += PickyRenderer(it, mine) }
                        val ref = PickyRenderer(androidx.media3.exoplayer.text.TextRenderer({ g -> onReferenceCues(g) }, outputLooper)) { !mine(it) }
                        refRenderer = ref
                        out += ref
                    }

                    // The sound passes through a listener that notes where speech starts.
                    override fun buildAudioSink(
                        context: android.content.Context,
                        enableFloatOutput: Boolean,
                        enableAudioTrackPlaybackParams: Boolean,
                    ): androidx.media3.exoplayer.audio.AudioSink =
                        androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                            .setEnableFloatOutput(enableFloatOutput)
                            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                            .setAudioProcessors(arrayOf(autoSync.audioTap()))
                            .build()
                }
                    .setEnableDecoderFallback(true)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER),
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setTrackSelector(selector)
            // Start as soon as one second of video is in (the default waits 2.5 s); a file on the device
            // reads at once, so a quarter of a second is plenty.
            .setLoadControl(
                androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .apply { if (local) setBufferDurationsMs(3_000, 30_000, 250, 500) else setBufferDurationsMs(15_000, 50_000, 1_000, 2_500) }
                    .build(),
            )
            .build()
            .also { p ->
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        if (p !== player) return
                        Log.w("5broz", "player error: ${error.errorCodeName} ${error.message}")
                        lastPlayError = error.errorCodeName
                        // the address resolved ahead went stale: the same source again, the usual way
                        val cur = currentUrl
                        if (cur != null && usedResolved == cur) {
                            usedResolved = null
                            StreamPrefetch.forget(cur)
                            playUrl(cur, (player?.currentPosition ?: 0L) / 1000, currentHeaders)
                            return
                        }
                        tryNext()
                    }

                    override fun onTracksChanged(tracks: Tracks) {
                        updateBadges(p)
                        pickReference(p)
                        loadChosenSubtitle(tracks)
                        if (ui.nightMode && dynamics == null) applyNightMode()
                        // A file whose audio this device can't decode plays silently — skip it.
                        val audio = tracks.groups.filter { it.type == MC.TRACK_TYPE_AUDIO }
                        val early = System.currentTimeMillis() - startedAt < 20_000
                        if (early && !skipped && audio.isNotEmpty() && audio.none { it.isSupported }) {
                            skipped = true
                            tryNext()
                        }
                    }

                    override fun onRenderedFirstFrame() {
                        if (p !== player) return
                        if (overlay is Overlay.Loading) overlay = Overlay.None
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        if (p !== player) return
                        if (state == Player.STATE_READY) {
                            Log.i("5broz", "PLAYER READY pos=${p.currentPosition} TIMING tap-to-picture ${System.currentTimeMillis() - launchedAt} ms")
                            // a direct link: note the kind of file and whether its spot was fetched ahead, to see what keeps a resume slow
                            val directNote = currentKey?.takeIf { it.contains("://") }?.let {
                                val ext = (currentFile ?: "").substringAfterLast('.', "").lowercase().take(5)
                                "direct $ext" + (if (p.currentPosition > 30_000) " resume" else "") + (if (StreamPrefetch.warmedFor(it)) " warmed" else "")
                            }
                            PlayTiming.finish(this@PlayerActivity, isTv, "ok", currentKey?.let { !it.contains("://") }, currentKey?.takeIf { !it.contains("://") }?.let { "${currentTitle.take(70)} | " + (traceNote ?: (Torrents.get(this@PlayerActivity).raceSummary + " | " + Torrents.get(this@PlayerActivity).playSummary())) } ?: directNote)
                            p.setSeekParameters(androidx.media3.exoplayer.SeekParameters.DEFAULT)
                        }
                        // the waiting screen melts into the first frame (onRenderedFirstFrame);
                        // this is only the fallback if that frame never reports
                        if (state == Player.STATE_READY && overlay is Overlay.Loading) {
                            val url = currentUrl
                            lifecycleScope.launch { delay(900); if (overlay is Overlay.Loading && url == currentUrl && player?.playbackState == Player.STATE_READY) overlay = Overlay.None }
                        }
                        if (state == Player.STATE_READY && syncedFor != currentUrl) {
                            currentKey?.let { com.fivebroz.android.data.Prefs.setLastSource(args.videoId, it) }
                            scrobble("start")
                            autoSync()
                        }
                        if (state == Player.STATE_ENDED) onEnded()
                    }
                })
            }
    }

    private var subs: List<Subtitle> = emptyList()
    /** The subtitle language for this video: the one set in Settings, until changed while watching (this video only). */
    private var sessionLang: String = com.fivebroz.android.data.Prefs.subLang
    /** Said once per video when the chosen language isn't there. */
    private var subToldFor: String? = null

    // ---- subtitle AutoSync ----
    private var subPrimary: Subtitle? = null
    private var subRef: String? = null
    private var syncedFor: String? = null
    private var currentFile: String? = null
    private var currentHeaders: Map<String, String> = emptyMap()
    /** infoHash or URL of the source now playing. */
    private var currentKey: String? = null
    private var currentTitle = ""
    private var translateOk = false

    /**
     * Once the film is playing: fingerprint the file, ask for subtitles made for it, and
     * either switch to one of those (perfect timing) or align the chosen one to it.
     * Like Nuvio's AutoSync — no AI, only the subtitle text and its timing.
     */
    private fun autoSync() {
        val url = currentUrl ?: return
        syncedFor = url
        val headers = currentHeaders
        val file = currentFile
        lifecycleScope.launch {
            val size = if (TorrServer.isOurs(url)) tsSize.takeIf { it > 0 } else if (url.startsWith("http://127.0.0.1")) engine.fileSize else SubSync.size(url, headers)
            val hash = size?.let { SubSync.hash(url, it, headers) }
            Log.i("5broz", "autosync hash=$hash size=$size file=$file")
            if (hash == null && file == null) return@launch
            val list = Api.subtitles(args.type, args.videoId, hash, size, file)
            if (list.isEmpty() || currentUrl != url) return@launch
            val matched = list.filter { it.hash }
            val merged = (list + subs).distinctBy { it.url }
            val en = sessionLang == "en"
            val primary = SubSync.best(merged, file) { if (en) it.isEnglish else it.isArabic }
            val ref = (matched.firstOrNull { it.isEnglish } ?: matched.firstOrNull())?.url
            Log.i("5broz", "autosync matched=${matched.size} primary=${primary?.url?.takeLast(12)} hashMatched=${primary?.hash} ref=${ref != null}")
            val changed = primary?.url != subPrimary?.url || (ref != subRef && primary?.hash != true)
            subs = merged
            if (!changed) return@launch
            subPrimary = primary
            subRef = ref.takeIf { primary?.hash != true }
            // Swap the words only: the picture and the sound never stop (a reload of the film here
            // used to black the screen for up to a minute on a torrent).
            val pickedByHand = choiceKey != null && primaryFile?.url != subPrimary?.url
            if (primary == null || pickedByHand || userSubId == "hear" || (userSubId != null && userSubId != "ext")) return@launch
            if (sessionLang == "off") return@launch
            val how = if (primary.hash) " — مطابقة لهذا الملف" else if (subRef != null) " — مضبوطة تلقائياً" else ""
            val before = Triple(primaryFile, choiceKey, userSubId)
            primaryFile = SubFile("u:" + primary.url, (if (en) "English" else "العربية") + how, emptyList(), url = primary.url)
            choiceKey = primaryFile!!.key
            if (!en && com.fivebroz.android.data.Prefs.subSecond && secondFile == null) {
                SubSync.best(merged, file) { it.isEnglish }?.let { secondFile = SubFile("u:" + it.url, "English", emptyList(), url = it.url) }
            }
            // the words already on screen stay until the new file is in; if it won't come, they simply stay
            loadChoice(quiet = true) {
                if (choiceKey == primaryFile?.key) { primaryFile = before.first; choiceKey = before.second; userSubId = before.third }
            }
        }
    }

    /** The language set in Settings isn't there for this video: one short notice on screen, with a way to change. */
    private fun tellSubs(list: List<Subtitle>) {
        val lang = sessionLang
        if (lang == "off" || subToldFor == args.videoId || userSubId != null || intent.getStringExtra("testSub") != null) return
        subToldFor = args.videoId
        val auto = list.filter { it.source != "SubDL" }
        val p = player
        fun inFile(code: String) = p?.currentTracks?.groups?.any { g -> g.type == MC.TRACK_TYPE_TEXT && g.getTrackFormat(0).language?.startsWith(code) == true && subUrlByLabel[g.getTrackFormat(0).label] == null } == true
        val local = com.fivebroz.android.data.Offline.fileFor(this, args.videoId)?.let { com.fivebroz.android.data.Offline.subsFor(it) }.orEmpty()
        val hasAr = auto.any { it.isArabic } || inFile("ar") || local.any { it.name.endsWith(".ara.vtt") }
        val hasEn = auto.any { it.isEnglish } || inFile("en") || local.any { it.name.endsWith(".eng.vtt") }
        val what = if (args.type == "series") "لهالحلقة" else "لهالفيلم"
        val text = when {
            lang == "ar" && hasAr -> return
            lang == "en" && hasEn -> return
            lang == "ar" && hasEn && translateOk -> "ما فيه ترجمة عربية $what، شغّلنا ترجمة آلية من الإنجليزي"
            lang == "ar" && hasEn -> "ما فيه ترجمة عربية $what، شغّلنا الإنجليزي"
            lang == "en" && hasAr -> "No English subtitles here, Arabic is on"
            else -> "ما فيه ترجمة $what"
        }
        Log.i("5broz", "subnotice lang=$lang ar=$hasAr en=$hasEn")
        ui.subNotice = text
        subNoticeJob?.cancel()
        subNoticeJob = lifecycleScope.launch { delay(if (isTv) 6000 else 4500); ui.subNotice = null }
    }
    private var subNoticeJob: Job? = null

    private var noteJob: Job? = null
    /** Says quietly, in a corner, that something was done for you. */
    private fun quietNote(text: String) {
        ui.note = text
        noteJob?.cancel()
        noteJob = lifecycleScope.launch { delay(2600); ui.note = null }
    }

    private fun flash(text: String) {
        ui.flash = text
        flashJob?.cancel()
        flashJob = lifecycleScope.launch { delay(1800); ui.flash = null }
    }
    private var skipped = false

    /** The episode the player now holds is this one (set when its file is opened). */
    private var playerVideoId: String? = null
    private var beginJob: Job? = null

    private fun begin() {
        // Another episode: the one playing stops right here, and nothing still on its way for it
        // (its sources, its torrent, a source switch) may start it again under the new name.
        beginJob?.cancel()
        torrentJob?.cancel()
        if (player != null) {
            saveNow()
            player?.release()
            player = null
            playerView.player = null
            currentUrl = null
            currentKey = null
            playerVideoId = null
            stopTorrent()
        }
        overlay = Overlay.Loading("لحظات…")
        // a new title/episode starts clean: no window or controls left over
        // from the last one holding the remote hostage
        ui.visible = false
        ui.subsOpen = false; ui.syncOpen = false; ui.audioOpen = false; ui.speedOpen = false
        ui.moreOpen = false; ui.episodesOpen = false; ui.chatOpen = false
        ui.tvChoices = emptyList()
        tried.clear()
        launchedAt = System.currentTimeMillis()
        PlayTiming.begin(args.type)
        subOffset = com.fivebroz.android.data.Prefs.subDelay(args.videoId)
        syncedFor = null
        segments = null
        ui.marks = emptyList()
        introSkipped = false
        recapSkipped = false
        outroShown = false
        nextPrefetched = false
        ui.nightMode = com.fivebroz.android.data.Prefs.nightMode
        val vid = args.videoId
        lifecycleScope.launch {
            val s = Api.segments(vid, args.type != "series")
            if (args.videoId == vid) segments = s
            Log.i("5broz", "introdb $vid intro=${s?.intro} recap=${s?.recap} outro=${s?.outro}")
        }
        lifecycleScope.launch { Api.health()?.let { translateOk = it.translate; transcribeOk = it.transcribe } }
        sessionLang = com.fivebroz.android.data.Prefs.subLang
        userSubId = null
        choiceKey = null
        primaryFile = null
        secondFile = null
        userSubs = emptyList()
        stopHearing()
        heardLines = emptyList()
        hearSubId = null
        val sent = pendingSub
        pendingSub = null
        if (sent != null) receiveSub(sent) else loadUserSubs()
        // CI: add a subtitle file the way the file picker would
        intent.getStringExtra("testAddSub")?.takeIf { com.fivebroz.android.BuildConfig.DEBUG }?.let { f ->
            lifecycleScope.launch { delay(8000); addFromDevice(Uri.parse(f)) }
        }
        if (com.fivebroz.android.BuildConfig.DEBUG && intent.getBooleanExtra("testHear", false)) {
            lifecycleScope.launch { delay(7000); transcribeOk = true; startHearing() }
        }
        val tellVid = args.videoId
        lifecycleScope.launch {
            // once the film is on screen: say if the language set in Settings isn't there
            while (subsAsync == null) delay(200)
            val list = runCatching { subsAsync?.await() }.getOrNull().orEmpty()
            var waited = 0
            while ((player?.isPlaying != true) && waited < 90_000) { delay(500); waited += 500 }
            if (args.videoId == tellVid) tellSubs(list)
        }
        beginJob = lifecycleScope.launch {
            subsAsync = async { runCatching { Api.subtitles(args.type, args.videoId) }.getOrDefault(emptyList()) }
            val resumeAsync = async { Db.resumeInfo(args.videoId) }
            // Downloaded for offline viewing: play the file on the device, no network needed.
            val offline = com.fivebroz.android.data.Offline.fileFor(this@PlayerActivity, args.videoId)
            val testUrl = intent.getStringExtra("testUrl")?.takeIf { com.fivebroz.android.BuildConfig.DEBUG }
            val ranked = if (testUrl != null) {
                Log.i("5broz", "TIMING begin test file $testUrl")
                listOf(Stream(url = testUrl, name = "test", title = "test", source = "offline", filename = testUrl.substringAfterLast('/'), sizeBytes = 1))
            } else if (offline != null) {
                Log.i("5broz", "TIMING begin offline ${offline.name}")
                // its picture and logo were kept with the file: the waiting screen shows them at once, no network
                com.fivebroz.android.data.Offline.artFor(offline).let { (bg, lg) ->
                    if (bg != null && backdrop == null) backdrop = android.net.Uri.fromFile(bg).toString()
                    if (lg != null && logo == null) logo = android.net.Uri.fromFile(lg).toString()
                    // a film downloaded before the picture was kept: keep it now, for next time
                    if (bg == null) launch(Dispatchers.IO) { DownloadService.saveArt(args.type, args.metaId, offline) }
                }
                listOf(Stream(url = android.net.Uri.fromFile(offline).toString(), name = "على الجهاز", title = offline.name, source = "offline", filename = offline.name, sizeBytes = offline.length()))
            } else try {
                // Usually already fetched while the title page was open.
                Log.i("5broz", "TIMING begin ${args.type} ${args.videoId}")
                val list = withTimeoutOrNull(6_000) { StreamPrefetch.take(args.type, args.videoId) }
                    ?: withTimeoutOrNull(20_000) { Api.streams(args.type, args.videoId) }
                    ?: withTimeoutOrNull(20_000) { Api.streams(args.type, args.videoId) } // one retry
                    ?: emptyList()
                rank(list, isTv).map { it.stream }
            } catch (_: Exception) {
                emptyList()
            }
            val picked = pendingPick.also { pendingPick = null }
            userPicked = picked != null
            // The source that worked last time for this video goes first (Nuvio's "reuse last link").
            val last = com.fivebroz.android.data.Prefs.lastSource(args.videoId)
            val ordered = ranked.sortedByDescending { (it.url ?: it.infoHash) == last }
            candidates = (listOfNotNull(picked) + ordered)
                .distinctBy { it.url ?: it.infoHash }
                .take(8)
            PlayTiming.sources(candidates.size, candidates.count { it.url == null }, offline != null)
            Log.i("5broz", "TIMING sources in ${System.currentTimeMillis() - launchedAt} ms; candidates=${candidates.size} torrents=${candidates.count { it.url == null }}")
            if (candidates.isEmpty()) {
                com.fivebroz.android.Problems.report("no_sources", args.videoId, args.name, "sources=${ranked.size}")
                overlay = Overlay.Failed("لم نجد مصدراً جاهزاً لهذا العنوان الآن.")
                return@launch
            }
            val start = args.startSec.takeIf { it >= 0 }.also { args = args.copy(startSec = -1) }
            // a downloaded film doesn't wait on the network for where you stopped: the device's own note,
            // and if the network then knows a later point, it moves there
            val info = when {
                start != null -> start to 0L
                offline != null -> withTimeoutOrNull(250) { resumeAsync.await() }
                    ?: (com.fivebroz.android.data.Prefs.localResume(args.videoId) ?: (0L to 0L)).also { local ->
                        lifecycleScope.launch {
                            val remote = runCatching { resumeAsync.await() }.getOrNull() ?: return@launch
                            val p = player ?: return@launch
                            if (remote.first > local.first + 15 && p.currentPosition < 20_000) {
                                Log.i("5broz", "resume: the network knows a later point ${remote.first}s")
                                p.seekTo(remote.first * 1000)
                            }
                        }
                    }
                else -> resumeAsync.await()
            }
            val at = info.first
            if (start != null) Log.i("5broz", "startSec=$start (asked to start there)")
            // how far into the file playback starts, so the engine fetches those pieces up front
            resumeFraction = if (at > 0 && info.second > 60) (at.toFloat() / info.second) else 0f
            if (at > 0) resumeFrame = Frames.url(this@PlayerActivity, args.metaId)
            PlayTiming.resumedAt(at)
            playNextGroup(at)
        }
        // The title's page data: backdrop + logo for the loading screen, the episode list for
        // the in-player picker, and (when started from "continue watching") the autoplay queue.
        lifecycleScope.launch {
            val d = runCatching { Api.detail(args.type, args.metaId) }.getOrNull() ?: return@launch
            // a downloaded film already shows the picture kept with it
            if (backdrop?.startsWith("file:") != true) backdrop = d.base.background
            if (logo?.startsWith("file:") != true) logo = d.base.logo
            ui.logo = d.base.logo
            ui.art = d.base.background ?: d.base.poster
            pageDetail = d
            val eps = d.episodes.filter { it.season > 0 }
            allEpisodes = eps
            if (args.type == "series" && args.queueIds.isEmpty() && partyId == null) {
                val after = eps.dropWhile { it.id != args.videoId }.drop(1).take(30)
                if (after.isNotEmpty() && args.queueIds.isEmpty()) {
                    args = args.copy(
                        queueIds = ArrayList(after.map { it.id }),
                        queueLabels = ArrayList(after.map { e -> "م${e.season} · ح${e.episode}" + if (e.title.isNotBlank()) " — ${e.title}" else "" }),
                    )
                }
            }
        }
    }

    // ---- choosing among sources ----
    private val tried = mutableSetOf<Int>()
    private var userPicked = false
    private var launchedAt = 0L
    private var resumeFraction = 0f
    private var raceNote = ""
    private var resumeFrame by androidx.compose.runtime.mutableStateOf<String?>(null)
    private var subsAsync: kotlinx.coroutines.Deferred<List<Subtitle>>? = null

    /**
     * The next sources to try: a direct link alone, or up to three torrents raced
     * together (whichever starts sending video first is played — like trying three
     * doors at once instead of waiting at each one).
     */
    private fun nextGroup(): List<Int> {
        val rest = candidates.indices.filter { it !in tried }
        if (rest.isEmpty()) return emptyList()
        val head = rest.first()
        if (candidates[head].url != null) return listOf(head)
        if (userPicked && tried.isEmpty()) return listOf(head) // the person chose this exact source
        // every remaining torrent: the engine starts with three and lets the rest join while none has started
        return rest.filter { candidates[it].url == null }
    }

    private fun playNextGroup(positionSec: Long) {
        torrentJob?.cancel()
        val group = nextGroup()
        if (group.isEmpty()) {
            com.fivebroz.android.Problems.report("playback", args.videoId, args.name, "tried=${candidates.size} last=${lastPlayError ?: "-"}")
            overlay = Overlay.Failed("تعذّر تشغيل المصادر المتاحة على هذا الجهاز.")
            player?.stop()
            return
        }
        val direct = candidates[group[0]].url
        if (direct != null) {
            tried += group[0]
            currentKey = direct
            stopTorrent()
            val hdrs = candidates[group[0]].headers
            noteQuality(candidates[group[0]])
            torrentJob = lifecycleScope.launch {
                // an episode from a Real-Debrid link: make sure the file it lands on is this
                // episode (a season pack once gave episode 5 under 7's name); checked while the
                // subtitles load, so it costs no extra wait
                val ok = if (args.type == "series" && "/api/streams?r=" in direct) {
                    async { withTimeoutOrNull(14_000) { StreamPrefetch.verify(direct, args.videoId) } ?: true }
                } else null
                // a file on the device has its subtitles next to it: no waiting on the network for them
                if (!direct.startsWith("file:")) awaitSubs(1500)
                if (ok?.await() == false) {
                    Log.w("5broz", "source lands on another episode, skipping it")
                    tryNext()
                    return@launch
                }
                playUrl(direct, positionSec, hdrs)
                // A direct link that hasn't produced a picture in 15 s is dead or too slow: next.
                delay(15_000)
                if (overlay is Overlay.Loading) {
                    Log.w("5broz", "direct link too slow, trying the next source")
                    tryNext()
                }
            }
            return
        }
        if (!torrentSupported) {
            // A processor the torrent engine wasn't built for: say so instead of crashing.
            com.fivebroz.android.Problems.report("device", args.videoId, args.name, "torrent engine not built for ${android.os.Build.SUPPORTED_ABIS.joinToString()}")
            overlay = Overlay.Failed("هذا الجهاز لا يدعم التشغيل عبر التورنت.")
            return
        }
        player?.stop()
        if (overlay !is Overlay.Loading) overlay = Overlay.Loading("لحظات…")
        // Which engine: TorrServer and libtorrent take turns on torrent plays (unless one was chosen
        // in Settings), and each play notes which it was, so the faster one can be kept on real devices.
        val useTs = !com.fivebroz.android.data.Prefs.oldEngine && TorrServer.state != false &&
            (com.fivebroz.android.data.Prefs.engineChosen || com.fivebroz.android.data.Prefs.nextEngineTurn())
        PlayTiming.engine = if (useTs) "ts" else "lt"
        if (useTs) { tsPlay(group, positionSec); return }
        torrentJob = lifecycleScope.launch {
            // Live progress while peers are found and the first pieces arrive.
            val ticker = launch {
                val started = System.currentTimeMillis()
                while (true) {
                    delay(1000)
                    val st = engine.status()
                    val secs = (System.currentTimeMillis() - started) / 1000
                    if (overlay is Overlay.Loading) {
                        // Plain words and an honest sense of time, instead of a spinner.
                        overlay = Overlay.Loading(
                            when {
                                secs < 25 || engine.racePeers > 0 -> "لحظات…"
                                else -> "المصادر بطيئة الحين، نكمل نجرّب"
                            },
                        )
                    }
                }
            }
            val items = group.map { i -> candidates[i].let { TorrentEngine.magnet(it.infoHash!!, it.trackers) to it.fileIdx } }
            val t0 = System.currentTimeMillis()
            val result = try {
                // Belt and braces: never sit on "preparing" longer than the race allows.
                // (a detached job, so a stuck native call can't hold the player on this screen)
                @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
                val race = kotlinx.coroutines.GlobalScope.async(Dispatchers.IO) {
                    engine.openFastest(items, timeoutSec = if (resumeFraction > 0f) 45 else if (group.size > 1) 110 else 45, resumeFraction = resumeFraction)
                }
                withTimeoutOrNull(if (group.size > 1) 118_000L else 53_000L) { race.await() }
                    ?: run {
                        Log.w("5broz", "race did not return in time — moving on")
                        throw java.io.IOException("race did not return")
                    }
            } catch (e: Exception) {
                Log.w("5broz", "torrent race failed: ${e.message}")
                null
            }
            ticker.cancel()
            if (result == null) {
                if (resumeFraction > 0f) {
                    // None reached the resume point in time: race again the ordinary way (header only).
                    Log.w("5broz", "resume race found nothing — retrying from the header")
                    resumeFraction = 0f
                    playNextGroup(positionSec)
                    return@launch
                }
                tried += group // none of them started
                raceNote = engine.raceSummary
                playNextGroup(positionSec)
                return@launch
            }
            val (w, local) = result
            tried += group[w]
            currentKey = candidates[group[w]].infoHash
            currentTitle = candidates[group[w]].title.replace("\n", " ")
            noteQuality(candidates[group[w]])
            PlayTiming.firstPiece(group.size)
            Log.i("5broz", "TIMING first piece in ${System.currentTimeMillis() - t0} ms (race of ${group.size}, winner #${group[w]}) total ${System.currentTimeMillis() - launchedAt} ms file=${engine.fileName}")
            awaitSubs(1200)
            overlay = Overlay.Loading("يبدأ الحين…")
            playUrl(local, positionSec)
        }
    }

    private var tsHash: String? = null
    private var tsName = ""
    private var tsSize = 0L
    private var traceNote: String? = null

    /**
     * TorrServer: ask the top three (in ranking order) for their file lists at once; the
     * best-ranked one that has its list and someone sending wins, the others are dropped.
     */
    private fun tsPlay(group: List<Int>, positionSec: Long) {
        val race = group.take(3)
        torrentJob = lifecycleScope.launch {
            if (!withContext(Dispatchers.IO) { TorrServer.start(this@PlayerActivity) }) {
                Log.w("5broz", "torrserver unavailable — old engine")
                playNextGroup(positionSec)
                return@launch
            }
            stopTorrent()
            val t0 = System.currentTimeMillis()
            val magnets = race.map { i -> candidates[i].let { TorrentEngine.magnet(it.infoHash!!, it.trackers) } }
            var winner = -1
            var file: Triple<Int, String, Long>? = null
            var last: TorrServer.Stat? = null
            val limit = if (resumeFraction > 0f) 50_000L else 60_000L
            while (winner < 0 && System.currentTimeMillis() - t0 < limit) {
                val stats = withContext(Dispatchers.IO) { magnets.map { m -> async { TorrServer.stat(m) } }.map { it.await() } }
                // The best-ranked one that is really flowing (a few peers, or data coming in);
                // after 6 s, whichever has the most peers.
                val elapsed = System.currentTimeMillis() - t0
                val ready = stats.withIndex().filter { (_, st) -> st != null && st.files.isNotEmpty() && st.peers > 0 }
                val pickIt = ready.firstOrNull { (_, st) -> st!!.peers >= 3 || st.bytesPerSec >= 256_000 }
                    ?: if (elapsed > 6_000) ready.maxByOrNull { (_, st) -> st!!.peers } else null
                if (pickIt != null) {
                    winner = pickIt.index; last = pickIt.value
                    file = candidates[race[winner]].let { c -> TorrServer.pick(last!!.files, c.fileIdx, c.filename, c.sizeBytes, args.videoId) }
                }
                if (winner < 0) {
                    val best = stats.filterNotNull().maxByOrNull { it.peers }
                    val secs = (System.currentTimeMillis() - t0) / 1000
                    if (overlay is Overlay.Loading) overlay = Overlay.Loading(
                        when {
                            secs < 25 || (best != null && best.peers > 0) -> "لحظات…"
                            else -> "المصادر بطيئة الحين، نكمل نجرّب"
                        },
                    )
                    delay(400)
                }
            }
            // drop the ones that didn't win
            for ((k, i) in race.withIndex()) if (k != winner) candidates[i].infoHash?.let { h -> launch(Dispatchers.IO) { TorrServer.remove(h) } }
            val f = file
            if (winner < 0 || f == null) {
                tried += race
                traceNote = "ts: none of ${race.size} had a peer in ${limit / 1000}s"
                raceNote = traceNote ?: ""
                playNextGroup(positionSec)
                return@launch
            }
            val c = candidates[race[winner]]
            tried += race[winner]
            currentKey = c.infoHash
            currentTitle = c.title.replace("\n", " ")
            noteQuality(c)
            tsHash = c.infoHash
            tsName = f.second.substringAfterLast('/')
            tsSize = f.third
            PlayTiming.firstPiece(race.size)
            traceNote = "ts win=$winner peers=${last?.peers} seeds=${last?.seeds} rate=${(last?.bytesPerSec ?: 0) / 1024}KB/s file=${"%.1f".format(java.util.Locale.US, f.third / 1e9)}GB"
            Log.i("5broz", "TIMING torrserver ready in ${System.currentTimeMillis() - t0} ms (#${race[winner]} of ${race.size}) total ${System.currentTimeMillis() - launchedAt} ms file=$tsName")
            awaitSubs(1200)
            overlay = Overlay.Loading("يبدأ الحين…")
            playUrl(TorrServer.playUrl(magnets[winner], f.first, tsName), positionSec)
            // No picture in 45 s: this source isn't delivering — next.
            delay(45_000)
            if (overlay is Overlay.Loading) {
                Log.w("5broz", "torrserver stream too slow, trying the next source")
                tryNext()
            }
        }
    }

    private suspend fun awaitSubs(ms: Long) {
        subs = withTimeoutOrNull(ms) { subsAsync?.await() } ?: subs
    }

    private fun stopTorrent() {
        val h = tsHash
        tsHash = null
        lifecycleScope.launch(Dispatchers.IO) {
            if (h != null) TorrServer.remove(h)
            engine.close()
        }
    }

    private val torrentSupported: Boolean by lazy {
        try {
            Class.forName("org.libtorrent4j.swig.libtorrent_jni")
            true
        } catch (t: Throwable) {
            Log.w("5broz", "torrent engine unavailable on this CPU: $t")
            false
        }
    }

    private fun buildItem(url: String): MediaItem {
        val file = currentFile
        val primary = subPrimary ?: SubSync.best(subs, file) { it.isArabic }
        val english = SubSync.best(subs, file) { it.isEnglish }
        val second = if (com.fivebroz.android.data.Prefs.subSecond) english?.url else null
        val ref = subRef
        val configs = mutableListOf<MediaItem.SubtitleConfiguration>()
        subUrlByLabel.clear()
        fun add(src: String, lang: String, label: String, default: Boolean) {
            subUrlByLabel[label] = src
            configs += MediaItem.SubtitleConfiguration.Builder(Uri.parse(src))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(lang)
                .setLabel(label)
                .setSelectionFlags(if (default) MC.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        fun release(sb: Subtitle) = sb.file?.substringBeforeLast('.')?.take(30)?.let { " · $it" } ?: ""
        // a downloaded file's own subtitles (kept with it): they work with no network, Arabic first
        val local = com.fivebroz.android.data.Offline.fileFor(this, args.videoId)?.let { com.fivebroz.android.data.Offline.subsFor(it) }.orEmpty()
            .sortedBy { if (it.name.endsWith(".ara.vtt")) 0 else 1 }
        local.forEachIndexed { i, f ->
            val code = f.name.removeSuffix(".vtt").substringAfterLast('.')
            add(Uri.fromFile(f).toString(), if (code == "ara") "ar" else code.take(2), "${com.fivebroz.android.ui.langName(code)} · على الجهاز", i == 0)
        }
        val testSub = intent.getStringExtra("testSub")?.takeIf { com.fivebroz.android.BuildConfig.DEBUG }
        if (testSub != null) {
            add(testSub, "ar", "العربية", true)
        } else if (primary != null) {
            val how = when {
                primary.hash -> " — مطابقة لهذا الملف"
                ref != null -> " — مضبوطة تلقائياً"
                else -> ""
            }
            add(Api.subtitleProxy(primary.url, 0f, ref.takeIf { !primary.hash }, second), "ar", "العربية$how", local.isEmpty())
        } else if (translateOk && english != null) {
            // No Arabic subtitle exists: translate the best English one.
            add(Api.subtitleProxy(english.url, 0f, ref.takeIf { !english.hash }, translate = true), "ar", "العربية (ترجمة آلية)", true)
        }
        subs.filter { it.isArabic && it.url != primary?.url }.take(3).forEachIndexed { i, sb ->
            // SubDL only by hand: its files often fail, so the player never picks them on its own
            val byHand = sb.source == "SubDL"
            add(Api.subtitleProxy(sb.url, 0f, ref.takeIf { !sb.hash }), if (byHand) "und" else "ar", "العربية ${i + 2}${if (byHand) " · SubDL" else if (sb.hash) " ✓" else release(sb)}", false)
        }
        subs.filter { it.isEnglish }.sortedByDescending { it.hash }.take(2).forEachIndexed { i, sb ->
            add(Api.subtitleProxy(sb.url, 0f, ref.takeIf { !sb.hash }), "en", "English${if (sb.hash) " ✓" else release(sb)}", primary == null && !translateOk && i == 0)
        }
        return MediaItem.Builder().setUri(url).setSubtitleConfigurations(configs).build()
    }

    /** The source whose ahead-resolved address is playing (one fallback to the usual way). */
    private var usedResolved: String? = null

    private fun playUrl(url: String, positionSec: Long, headers: Map<String, String> = emptyMap()) {
        PlayTiming.buffering()
        if (url != currentUrl) {
            subPrimary = null
            subRef = null
        }
        currentHeaders = headers
        currentFile = if (TorrServer.isOurs(url)) tsName.takeIf { it.isNotBlank() } else if (url.startsWith("http://127.0.0.1")) engine.fileName.takeIf { it.isNotBlank() }
            else candidates.firstOrNull { it.url == url }?.filename ?: Uri.parse(url).lastPathSegment
        player?.release()
        autoSync.reset()
        refGroup = null
        refPicked = false
        hasReference = false
        if (autoKind != null) { subOffset = com.fivebroz.android.data.Prefs.subDelay(args.videoId); autoKind = null }
        val p = buildPlayer(headers, local = url.startsWith("file:"))
        player = p
        playerView.player = p
        p.setPlaybackSpeed(ui.speed)
        if (hearing != null) {
            stopHearing()
            lifecycleScope.launch { delay(3000); if (userSubId == "hear") { userSubId = null; startHearing() } }
        }
        // Headset, Bluetooth and remote media keys, and the system media controls, drive this player.
        runCatching {
            val s = session
            if (s == null) session = androidx.media3.session.MediaSession.Builder(this, p).setId("5broz-player").build()
            else s.player = p
        }
        currentUrl = url
        playerVideoId = args.videoId
        Log.i("5broz", "PLAYURL for=${args.videoId} file=$currentFile")
        thumbs.reset(url, headers)
        ui.sceneCast = null
        // resolved ahead while the title page was open: straight to the file, no redirects on the way
        val direct = StreamPrefetch.resolvedFor(url)
        usedResolved = if (direct != null) url else null
        if (direct != null) Log.i("5broz", "TIMING opening a link resolved ahead")
        p.setMediaItem(buildItem(direct ?: url))
        // carrying on from the middle: start at the nearest frame the file can begin from just before
        // that point (a second or two earlier), instead of decoding up to the exact spot first
        if (positionSec > 30) {
            p.setSeekParameters(androidx.media3.exoplayer.SeekParameters.PREVIOUS_SYNC)
            p.seekTo(positionSec * 1000)
        }
        p.playWhenReady = true
        p.prepare()
        startedAt = System.currentTimeMillis()
        skipped = false
        if (positionSec < 5) introSkipped = false
        startSaving()
    }

    /** "4K HDR", "1080p": the version that is about to play, for the waiting screen. */
    private var loadQuality by mutableStateOf<String?>(null)
    private fun noteQuality(s: Stream) {
        val d = runCatching { describe(s, isTv) }.getOrNull() ?: return
        loadQuality = d.quality.takeIf { it != "SD" }?.let { if (d.hdr) "$it HDR" else it }
    }

    /** Subtitles from the waiting screen: Arabic, English, none, in turn; applied right away. */
    private fun cycleSubLang() {
        val next = when (sessionLang) { "ar" -> "en"; "en" -> "off"; else -> "ar" }
        sessionLang = next
        player?.let { p ->
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, next == "off")
                .setPreferredTextLanguage(if (next == "en") "en" else "ar")
                .clearOverridesOfType(MC.TRACK_TYPE_TEXT)
                .build()
            (p.trackSelector as? DefaultTrackSelector)?.let { sel -> textRenderer(p, ours = false)?.let { sel.setParameters(sel.buildUponParameters().clearSelectionOverrides(it)) } }
        }
        loadPrefs++
    }

    /** Audio from the waiting screen: the original, or Arabic when this version has it. */
    private fun cycleAudio() {
        val next = if (com.fivebroz.android.data.Prefs.audioLang(args.metaId) == "ar") null else "ar"
        com.fivebroz.android.data.Prefs.setAudioLang(args.metaId, next)
        player?.let { p ->
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(next)
                .clearOverridesOfType(MC.TRACK_TYPE_AUDIO)
                .build()
        }
        loadPrefs++
    }
    private var loadPrefs by mutableStateOf(0)

    private fun tryNext() {
        val pos = (player?.currentPosition ?: 0) / 1000
        overlay = Overlay.Loading("هذا المصدر بطيء، نجرّب غيره…")
        playNextGroup(pos)
    }

    private fun startSaving() {
        saveJob?.cancel()
        saveJob = lifecycleScope.launch {
            while (true) {
                delay(15_000)
                saveNow()
            }
        }
    }

    private fun saveNow() {
        val p = player ?: return
        val pos = p.currentPosition / 1000
        val dur = p.duration.takeIf { it > 0 }?.div(1000) ?: 0
        if (pos < 5) return
        // the progress belongs to the episode the player holds, never to one still loading
        if (playerVideoId != null && playerVideoId != args.videoId) return
        val a = args
        com.fivebroz.android.data.Prefs.setLocalResume(a.videoId, if (dur > 0 && pos > dur * 0.95) 0 else pos, dur)
        lifecycleScope.launch {
            Db.saveProgress(a.metaId, a.videoId, a.type, a.name, a.poster, pos, dur)
        }
        if (p.isPlaying) Frames.capture(this, playerView.videoSurfaceView as? android.view.SurfaceView, a.metaId)
        if (p.isPlaying) thumbs.copyScreen(playerView.videoSurfaceView as? android.view.SurfaceView, p.currentPosition)
        // the next scenes ahead, only while plenty is buffered so playback never waits for them
        if (p.isPlaying && p.totalBufferedDuration > 40_000 && p.duration > 0) {
            val step = sceneStep(p.duration)
            val next = (1..6).map { (p.currentPosition / step + it) * step }.firstOrNull { it < p.duration && thumbs.near(it, Thumbs.GRID / 2) == null }
            next?.let { thumbs.request(it) }
        }
        if (isTv) {
            val app = applicationContext
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                WatchNext.update(app, a.type, a.metaId, a.name, a.label, a.poster, pos, dur, a.videoId)
            }
        }
    }

    private fun onEnded() {
        Log.i("5broz", "ENDED at ${(player?.currentPosition ?: 0) / 1000}s of ${(player?.duration ?: 0) / 1000}s")
        saveNow()
        scrobble("stop")
        if (args.queueIds.isEmpty()) {
            // the end of a film (or of the last episode there is): ask once what they thought
            if (partyId != null || com.fivebroz.android.data.Prefs.profileId.let { it == null || it == "guest" }) return finish()
            lifecycleScope.launch {
                val r = runCatching { com.fivebroz.android.data.Db.rating(args.metaId) }.getOrDefault(0)
                if (r != 0 || isFinishing) finish() else overlay = Overlay.Rate()
            }
            return
        }
        if (overlay !is Overlay.Next) showNext()
    }

    private fun showNext() {
        // Three episodes in a row with nobody touching anything: check before carrying on.
        if (autoStreak >= 3 && partyId == null) {
            overlay = Overlay.StillWatching
            player?.pause()
            return
        }
        overlay = Overlay.Next(args.queueLabels.firstOrNull() ?: "الحلقة التالية")
        nextJob?.cancel()
        nextJob = lifecycleScope.launch {
            delay(10_000)
            autoStreak++
            playNext()
        }
    }

    /** «Delete what I've watched»: the downloaded copy of an episode or film watched to the end leaves the device. */
    private fun dropIfWatched() {
        val pl = player ?: return
        val d = pl.duration
        if (!com.fivebroz.android.data.Prefs.deleteWatched || d <= 0 || pl.currentPosition < d * 0.92) return
        val id = args.videoId
        if (com.fivebroz.android.data.Offline.all(this).any { it.videoId == id && it.status == "done" }) {
            com.fivebroz.android.data.Offline.remove(this, id)
            Log.i("5broz", "watched to the end, download removed: $id")
        }
    }

    private fun playNext() {
        dropIfWatched()
        nextJob?.cancel()
        val ids = args.queueIds
        val labels = args.queueLabels
        if (ids.isEmpty()) return finish()
        args = args.copy(
            videoId = ids[0],
            label = labels.getOrElse(0) { "" },
            streamUrl = null,
            queueIds = ArrayList(ids.drop(1)),
            queueLabels = ArrayList(labels.drop(1)),
        )
        begin()
    }

    // ---------- remote / keys ----------

    private fun closePanels() {
        ui.syncOpen = false
        ui.subsOpen = false
        ui.chatOpen = false
        ui.audioOpen = false
        ui.speedOpen = false
        ui.moreOpen = false
        ui.episodesOpen = false
    }

    private val panelOpen: Boolean
        get() = ui.subsOpen || ui.syncOpen || ui.chatOpen || ui.audioOpen || ui.speedOpen || ui.moreOpen || ui.episodesOpen

    /**
     * Every remote key has exactly one owner, in this order:
     * media/CC/MENU always work (even over a panel or while loading), BACK walks
     * out one level at a time, a panel or overlay gets the arrows/OK through
     * Compose focus, hidden controls take arrows/OK here, and visible controls
     * navigate by Compose focus. Nothing falls through to a view that swallows it.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        // test builds: F1–F4 open the episodes, chat, more and subtitle windows (for the screenshot runs)
        if (com.fivebroz.android.BuildConfig.DEBUG && event.keyCode == KeyEvent.KEYCODE_F5) {
            if (!down) {
                val i = allEpisodes.indexOfFirst { it.id == args.videoId }
                allEpisodes.getOrNull(i + 2)?.let { playEpisode(it) }
            }
            return true
        }
        if (com.fivebroz.android.BuildConfig.DEBUG && event.keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F4) {
            if (!down) when (event.keyCode) {
                KeyEvent.KEYCODE_F1 -> ui.episodesOpen = !ui.episodesOpen
                KeyEvent.KEYCODE_F2 -> ui.chatOpen = !ui.chatOpen
                KeyEvent.KEYCODE_F3 -> ui.moreOpen = !ui.moreOpen
                else -> ui.subsOpen = !ui.subsOpen
            }
            return true
        }
        // Media keys work everywhere: over panels, over the controls, while buffering.
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (down) togglePlay(); return true }
            // Dedicated play / pause keys (Bluetooth remotes, headsets) only ever do what they say.
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down && player?.isPlaying == false) togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down && player?.isPlaying == true) togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> { if (down) seekBy(30); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (down) seekBy(-30); return true }
        }
        // The remote's subtitles (CC) button toggles the subtitle panel.
        if (event.keyCode == KeyEvent.KEYCODE_CAPTIONS) {
            if (!down && overlay is Overlay.None) {
                if (ui.subsOpen) { ui.subsOpen = false; poke() }
                else { closePanels(); ui.tvChoices = emptyList(); ui.subsOpen = true }
            }
            return true
        }
        // MENU opens "المزيد" (and closes it again), from anywhere in the film.
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (!down && overlay is Overlay.None) {
                if (ui.moreOpen) { ui.moreOpen = false; poke() }
                else { closePanels(); ui.tvChoices = emptyList(); ui.moreOpen = true }
            }
            return true
        }
        // BACK walks out one level: TV picker, panel (subtitle panel steps back
        // inside itself first), next-episode card, controls, then the player.
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            when {
                ui.tvChoices.isNotEmpty() -> { if (!down) { ui.tvChoices = emptyList(); poke() }; return true }
                panelOpen -> {
                    if (!down) {
                        if (!(ui.subsOpen && ui.subsBack?.invoke() == true)) closePanels()
                        poke()
                    }
                    return true
                }
                overlay is Overlay.Next -> {
                    if (!down) { nextJob?.cancel(); overlay = Overlay.None; poke() }
                    return true
                }
                ui.visible && overlay is Overlay.None -> { if (!down) ui.visible = false; return true }
                else -> return super.dispatchKeyEvent(event)
            }
        }
        // A panel or an overlay (loading / next / failed / still-watching / rate)
        // owns the arrows and OK through Compose focus.
        if (panelOpen || ui.tvChoices.isNotEmpty() || overlay !is Overlay.None) {
            poke()
            return super.dispatchKeyEvent(event)
        }
        if (!ui.visible) {
            // Controls hidden: arrows skip (physical left = back), OK pauses — like Netflix on TV.
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) seekBy(-10); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) seekBy(10); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    // During an episode's opening, OK means "skip intro" (the button is highlighted on screen).
                    if (down) { if (ui.showSkipIntro) skipIntro() else { togglePlay(); show() } }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (down) show()
                    return true
                }
            }
        } else {
            poke()
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        super.onPause()
        if (player?.isPlaying == true || (player?.currentPosition ?: 0) > 30_000) Frames.capture(this, playerView.videoSurfaceView as? android.view.SurfaceView, args.metaId, force = true)
        saveNow()
        if (!isInPictureInPictureMode) player?.pause()
    }

    /** Tells Trakt what's playing (only does anything once the profile linked Trakt). */
    private fun scrobble(event: String) {
        val p = player ?: return
        val dur = p.duration.takeIf { it > 0 } ?: return
        val progress = p.currentPosition * 100.0 / dur
        val id = args.videoId
        if (!id.startsWith("tt") || partyId != null && !isHost) return
        kotlinx.coroutines.GlobalScope.launch {
            Api.trakt("scrobble", org.json.JSONObject().put("id", id).put("event", event).put("progress", progress))
        }
    }

    override fun onStop() {
        super.onStop()
        scrobble("pause")
        // Leaving the app, or closing the picture-in-picture window, stops the film.
        saveNow()
        val app = applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ com.fivebroz.android.ContinueWidget.refresh(app) }, 2500)
        player?.pause()
    }

    override fun onDestroy() {
        runCatching { dropIfWatched() }
        (overlay as? Overlay.Failed)?.let { PlayTiming.finish(this, isTv, "failed", currentKey?.let { !it.contains("://") }, it.text + " | " + raceNote) }
            ?: PlayTiming.finish(this, isTv, "left", currentKey?.let { !it.contains("://") }, runCatching { Torrents.get(this).raceSummary }.getOrNull())
        torrentJob?.cancel()
        partyJob?.cancel()
        stopHearing()
        val h = tsHash
        Thread { if (h != null) TorrServer.remove(h); engine.close() }.start()
        saveJob?.cancel()
        nextJob?.cancel()
        session?.release()
        session = null
        runCatching { dynamics?.release() }
        // A downloaded episode watched to the end makes room: it's removed from the device (movies stay).
        player?.let { p ->
            val d = p.duration
            if (args.type == "series" && d > 0 && p.currentPosition >= d * 0.95 && com.fivebroz.android.data.Offline.fileFor(this, args.videoId) != null) {
                com.fivebroz.android.data.Offline.remove(applicationContext, args.videoId)
                android.widget.Toast.makeText(applicationContext, "خلصت الحلقة، فانحذفت من التحميلات عشان المساحة", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        player?.release()
        player = null
        if (fpsSwitched) runCatching { window.attributes = window.attributes.apply { preferredDisplayModeId = 0 } }
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    // ---------- overlay UI ----------

    /** The episode before this one, when it has a summary worth showing while this one starts. */
    private fun previousEpisode(): com.fivebroz.android.data.Episode? {
        if (args.type != "series") return null
        val i = allEpisodes.indexOfFirst { it.id == args.videoId }
        if (i <= 0) return null
        return allEpisodes[i - 1].takeIf { !it.overview.isNullOrBlank() && it.overview!!.length > 40 }
    }

    /**
     * While the film gets ready: the title's own picture (or the frame where you stopped), its
     * logo and one quiet line. No bar. A few choices you can change meanwhile, already set.
     * It melts into the film's first frame instead of cutting.
     */
    @androidx.compose.runtime.Composable
    private fun WaitingScreen() {
        val showing = overlay is Overlay.Loading
        var text by remember { mutableStateOf("لحظات…") }
        (overlay as? Overlay.Loading)?.let { text = it.text }
        androidx.compose.animation.AnimatedVisibility(
            showing,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(250)),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(900)),
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                val art = resumeFrame ?: backdrop ?: args.poster
                if (art != null) {
                    com.fivebroz.android.ui.Img(if (art.startsWith("file:")) art else art.replace("/w780/", "/w1280/"), Modifier.fillMaxSize().kenBurns())
                    Box(Modifier.fillMaxSize().background(Brush.radialGradient(0f to Color.Black.copy(alpha = 0.35f), 1f to Color.Black.copy(alpha = 0.8f), radius = 1600f)))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f))))
                }
                Column(
                    Modifier.align(Alignment.Center).padding(horizontal = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    com.fivebroz.android.ui.TitleArt(args.name, logo, if (isTv) 120.dp else 90.dp, if (isTv) 440.dp else 300.dp, MaterialTheme.typography.headlineMedium, center = true)
                    if (args.label.isNotBlank()) {
                        VSpace(8.dp)
                        Text(args.label, color = C.Paper.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    previousEpisode()?.let { prev ->
                        VSpace(22.dp)
                        Column(Modifier.widthIn(max = 520.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("في الحلقة السابقة", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
                            VSpace(6.dp)
                            Text(
                                prev.overview.orEmpty(),
                                color = C.Paper.copy(alpha = 0.78f),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                    VSpace(20.dp)
                    androidx.compose.animation.Crossfade(text, label = "wait") { t ->
                        Text(t, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.titleSmall)
                    }
                }
                // the choices come in only if the wait is long enough to be worth them
                var choices by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { delay(1500); choices = true }
                // the remote lands on the first choice, so it answers during the wait too
                val waitFr = remember { FocusRequester() }
                LaunchedEffect(choices) { if (choices && isTv) waitFr.focusWithRetry() }
                androidx.compose.animation.AnimatedVisibility(
                    choices,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = if (isTv) 56.dp else 28.dp),
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(600)),
                ) {
                    // re-read when one changes
                    val sub = remember(loadPrefs) { when (sessionLang) { "en" -> "الإنجليزية"; "off" -> "بدون"; else -> "العربية" } }
                    val audio = remember(loadPrefs) { if (com.fivebroz.android.data.Prefs.audioLang(args.metaId) == "ar") "العربي" else "الأصلي" }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        WaitChoice("الترجمة: $sub", waitFr) { cycleSubLang() }
                        WaitChoice("الصوت: $audio") { cycleAudio() }
                        loadQuality?.let {
                            Text(it, color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 10.dp))
                        }
                    }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun WaitChoice(label: String, fr: FocusRequester? = null, onClick: () -> Unit) {
        val shape = RoundedCornerShape(50)
        com.fivebroz.android.ui.Focusable(onClick, shape = shape, lift = 1.06f, focusRequester = fr) { f ->
            Box(
                Modifier
                    .then(if (f) Modifier.background(Color.White, shape) else Modifier.glass(shape))
                    .padding(horizontal = if (isTv) 24.dp else 18.dp, vertical = if (isTv) 11.dp else 9.dp),
            ) {
                androidx.compose.animation.AnimatedContent(label, label = "choice") { l ->
                    Text(l, color = if (f) Color.Black else Color.White, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }

    /** The last "so far" summary, for this episode and this half-minute (pausing again here reuses it). */
    private var soFarCache: Pair<String, String>? = null
    private fun soFarKey(): String? = player?.let { "${args.videoId}@${it.currentPosition / 30_000}" }

    @androidx.compose.runtime.Composable
    private fun PauseScreen() {
        val d = pageDetail
        val ep = allEpisodes.firstOrNull { it.id == args.videoId }
        // a small glass card in the corner; the paused picture stays in view around it
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.align(Alignment.BottomStart).padding(if (isTv) 28.dp else 14.dp).widthIn(max = if (isTv) 460.dp else 330.dp)
                    .pane().padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Text("متوقّف مؤقتاً", color = C.Paper.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
                VSpace(8.dp)
                com.fivebroz.android.ui.TitleArt(args.name, logo, if (isTv) 64.dp else 46.dp, 260.dp, MaterialTheme.typography.titleLarge)
                if (ep != null) {
                    VSpace(10.dp)
                    Text(
                        "الموسم ${ep.season} · الحلقة ${ep.episode}" + if (ep.title.isNotBlank()) " — ${ep.title}" else "",
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else if (args.label.isNotBlank()) {
                    VSpace(10.dp)
                    Text(args.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // Not the episode's blurb (it gives away what's coming): what happened up to here,
                // written from the lines already said.
                var soFar by remember { mutableStateOf(soFarCache?.takeIf { it.first == soFarKey() }?.second) }
                var asking by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    val key = soFarKey()
                    if (soFar != null || key == null) return@LaunchedEffect
                    val said = player?.let { subClock.until(it.currentPosition, subOffset) }.orEmpty()
                    Log.i("5broz", "so far: ${said.size} lines said")
                    if (said.size < 8) return@LaunchedEffect
                    asking = true
                    val t = Api.soFar(said)
                    Log.i("5broz", "so far: ${if (t == null) "no answer" else "answered ${t.length} chars"}")
                    asking = false
                    if (t != null) { soFarCache = key to t; soFar = t }
                }
                if (soFar != null || asking) {
                    VSpace(14.dp)
                    Text("وش صار لين الحين", color = C.Gold, style = MaterialTheme.typography.labelLarge)
                    VSpace(4.dp)
                    PauseBlurb(soFar ?: "…")
                } else if (ep == null) {
                    // a film's own summary is about its start, not its end
                    d?.base?.description?.takeIf { it.isNotBlank() }?.let {
                        VSpace(12.dp)
                        PauseBlurb(it)
                    }
                }
                val cast = d?.people?.take(4)?.map { it.name }?.ifEmpty { null } ?: d?.cast?.take(4)
                if (!cast.isNullOrEmpty()) {
                    VSpace(14.dp)
                    Text("بطولة: " + cast.joinToString("، "), color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    /** Three lines, so the paused picture stays in view; the rest on a tap (phones). */
    @androidx.compose.runtime.Composable
    private fun PauseBlurb(text: String) {
        var open by remember(text) { mutableStateOf(false) }
        var more by remember(text) { mutableStateOf(false) }
        Text(
            text, color = C.Paper.copy(alpha = 0.85f),
            style = if (isTv) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
            maxLines = if (open) 12 else 3, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) more = it.hasVisualOverflow },
        )
        if (more && !open && !isTv) {
            VSpace(6.dp)
            Text(
                "اقرأ أكثر", Modifier.clip(RoundedCornerShape(50)).clickable { open = true }.padding(vertical = 4.dp),
                color = C.Gold, style = MaterialTheme.typography.labelLarge,
            )
        }
    }

    @androidx.compose.runtime.Composable
    private fun OverlayUi() {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            FiveBrozTheme {
                Box(Modifier.fillMaxSize()) {
                    val title = if (args.label.isNotBlank()) "${args.name} — ${args.label}" else args.name
                    // In picture-in-picture only the picture (and its subtitles) shows.
                    if (ui.inPip) return@Box
                    // Paused for a while with the controls gone: what you're watching, like Netflix.
                    var pausedLong by remember { mutableStateOf(false) }
                    val resting = overlay is Overlay.None && !ui.playing && !ui.buffering && ui.position > 0 && partyId == null &&
                        !ui.subsOpen && !ui.speedOpen && !ui.moreOpen && !ui.episodesOpen && !ui.chatOpen && !ui.syncOpen && !ui.audioOpen
                    LaunchedEffect(resting, ui.visible) {
                        if (!resting) { pausedLong = false; return@LaunchedEffect }
                        if (ui.visible) {
                            // controls are back: the pause screen returns only after
                            // 12 s with no remote/touch activity — never mid-navigation
                            pausedLong = false
                            while (System.currentTimeMillis() - ui.lastPoke <= 12_000) delay(1_000)
                            pausedLong = true
                            ui.visible = false
                        } else if (!pausedLong) {
                            delay(8_000)
                            pausedLong = true
                        }
                    }
                    val pauseShown = pausedLong && !ui.visible
                    LaunchedEffect(pauseShown) { pauseShowing = pauseShown }
                    androidx.compose.animation.AnimatedVisibility(
                        pauseShown,
                        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(700)),
                        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)),
                    ) { PauseScreen() }
                    if (overlay is Overlay.None) PlayerControls(ui, title, isTv, this@PlayerActivity)
                    if (overlay !is Overlay.None && overlay !is Overlay.Loading) {
                        Box(
                            Modifier.fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                                .padding(horizontal = 32.dp, vertical = 22.dp),
                        ) {
                            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    WaitingScreen()
                    when (val o = overlay) {
                        is Overlay.Loading -> Unit
                        is Overlay.Failed -> {
                            val fr = remember { FocusRequester() }
                            LaunchedEffect(Unit) { fr.focusWithRetry() }
                            Column(
                                Modifier.align(Alignment.Center).background(C.Ink900.copy(alpha = 0.92f), RoundedCornerShape(18.dp)).padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(o.text, style = MaterialTheme.typography.titleMedium)
                                VSpace(18.dp)
                                GoldButton("رجوع", { finish() }, focusRequester = fr)
                            }
                        }
                        is Overlay.Next -> {
                            // The next episode takes the screen: its still, name and a play button
                            // that counts down on its own (the credits keep playing behind).
                            val fr = remember { FocusRequester() }
                            LaunchedEffect(Unit) { fr.focusWithRetry() }
                            val nextEp = remember(args.queueIds) { allEpisodes.firstOrNull { it.id == args.queueIds.firstOrNull() } }
                            val ring = remember { androidx.compose.animation.core.Animatable(0f) }
                            LaunchedEffect(Unit) { ring.animateTo(1f, androidx.compose.animation.core.tween(10_000, easing = androidx.compose.animation.core.LinearEasing)) }
                            // a glass card in the corner; the credits keep playing in full around it
                            Box(Modifier.fillMaxSize()) {
                                Column(
                                    Modifier.align(Alignment.BottomStart).padding(if (isTv) 28.dp else 14.dp).widthIn(max = if (isTv) 460.dp else 380.dp)
                                        .pane().padding(16.dp),
                                ) {
                                    nextEp?.thumbnail?.let { th ->
                                        com.fivebroz.android.ui.Img(th, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)))
                                        VSpace(10.dp)
                                    }
                                    Text("الحلقة الجاية", color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.labelLarge)
                                    VSpace(4.dp)
                                    com.fivebroz.android.ui.TitleArt(title, logo, 40.dp, 220.dp, MaterialTheme.typography.titleLarge)
                                    VSpace(8.dp)
                                    Text(nextEp?.let { "الموسم ${it.season}، الحلقة ${it.episode}" + (it.title.takeIf { t -> t.isNotBlank() }?.let { t -> " — $t" } ?: "") } ?: o.label, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    VSpace(18.dp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        com.fivebroz.android.ui.Focusable({ autoStreak = 0; playNext() }, shape = RoundedCornerShape(14.dp), lift = 1.05f, focusRequester = fr) { f ->
                                            Row(
                                                Modifier.background(Color.White, RoundedCornerShape(14.dp)).padding(horizontal = 24.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Box(
                                                    Modifier.size(22.dp).drawBehind {
                                                        drawCircle(Color.Black.copy(alpha = 0.15f), style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                                                        drawArc(Color.Black, -90f, 360f * ring.value, false, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                                                    },
                                                )
                                                Text("شغّلها", color = Color.Black, style = MaterialTheme.typography.titleSmall)
                                            }
                                        }
                                        GoldButton("كمّل التتر", { nextJob?.cancel(); overlay = Overlay.None }, filled = false)
                                    }
                                }
                            }
                        }
                        is Overlay.Rate -> {
                            val fr = remember { FocusRequester() }
                            LaunchedEffect(Unit) { fr.focusWithRetry() }
                            val rate: (Int) -> Unit = { v ->
                                overlay = Overlay.Rate(thanks = true)
                                lifecycleScope.launch {
                                    runCatching { com.fivebroz.android.data.Db.setRating(args.metaId, v) }
                                    delay(1400)
                                    finish()
                                }
                            }
                            Column(
                                Modifier.align(Alignment.BottomCenter).padding(if (isTv) 40.dp else 18.dp).widthIn(max = 420.dp).pane().padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (o.thanks) {
                                    Text("تمام، بنقترح لك على ذوقك", style = MaterialTheme.typography.titleMedium)
                                } else {
                                    Text("وش رايك فيه؟", style = MaterialTheme.typography.titleLarge)
                                    VSpace(16.dp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        listOf(Triple(-1, "ما عجبني", com.fivebroz.android.ui.Icons.ThumbDown), Triple(1, "حلو", com.fivebroz.android.ui.Icons.ThumbUp), Triple(2, "رهيب", com.fivebroz.android.ui.Icons.Heart)).forEach { (v, label, icon) ->
                                            com.fivebroz.android.ui.Focusable({ rate(v) }, shape = RoundedCornerShape(14.dp), lift = 1.06f, focusRequester = if (v == 1) fr else null) { f ->
                                                Column(
                                                    Modifier.width(if (isTv) 112.dp else 92.dp).background(if (f) Color.White else Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp)).padding(vertical = 14.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                ) {
                                                    androidx.compose.material3.Icon(icon, null, tint = if (f) Color.Black else Color.White, modifier = Modifier.size(24.dp))
                                                    VSpace(6.dp)
                                                    Text(label, color = if (f) Color.Black else Color.White, style = MaterialTheme.typography.labelLarge)
                                                }
                                            }
                                        }
                                    }
                                    VSpace(12.dp)
                                    androidx.compose.material3.TextButton({ finish() }) { Text("بعدين", color = C.Muted) }
                                }
                            }
                        }
                        Overlay.StillWatching -> {
                            val fr = remember { FocusRequester() }
                            LaunchedEffect(Unit) { fr.focusWithRetry() }
                            Column(
                                Modifier.align(Alignment.BottomStart).padding(if (isTv) 28.dp else 14.dp).pane().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("هل ما زلت تشاهد؟", style = MaterialTheme.typography.titleLarge)
                                VSpace(18.dp)
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    GoldButton("نعم، تابع", { autoStreak = 0; playNext() }, focusRequester = fr)
                                    GoldButton("إنهاء", { finish() }, filled = false)
                                }
                            }
                        }
                        Overlay.None -> Unit
                    }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
/** A renderer that takes only the tracks [want] accepts; everything else it says it can't play. */
private class PickyRenderer(
    private val r: androidx.media3.exoplayer.Renderer,
    private val want: (androidx.media3.common.Format) -> Boolean,
) : androidx.media3.exoplayer.Renderer by r {
    private val caps = object : androidx.media3.exoplayer.RendererCapabilities by r.capabilities {
        override fun supportsFormat(format: androidx.media3.common.Format): Int =
            if (want(format)) r.capabilities.supportsFormat(format)
            else androidx.media3.exoplayer.RendererCapabilities.create(androidx.media3.common.C.FORMAT_UNSUPPORTED_SUBTYPE)
    }

    override fun getCapabilities(): androidx.media3.exoplayer.RendererCapabilities = caps
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < max) {
        val n = read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}
