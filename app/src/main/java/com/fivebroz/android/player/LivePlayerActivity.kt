package com.fivebroz.android.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.fivebroz.android.data.Live
import com.fivebroz.android.data.Net
import com.fivebroz.android.data.Prefs
import com.fivebroz.android.ui.C
import com.fivebroz.android.ui.FiveBrozTheme
import com.fivebroz.android.ui.Focusable
import com.fivebroz.android.ui.Ic
import com.fivebroz.android.ui.Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import kotlin.math.abs

/**
 * Live channels, full screen — one, or two/three/four tiles filling the whole display.
 *
 * Built for watching several matches at once: **every tile keeps playing live**, none is
 * paused or frozen. Only the sound is single: the active tile (clear frame + speaker mark)
 * is heard, the rest are silent but moving. The sound can be pinned to one tile while the
 * eye moves around. Each tile is one connection from the household's subscription, and the
 * app says so before opening more tiles than the subscription allows.
 *
 * Navigation is one rule on every device: one tile is active and every command goes to it.
 * TV: arrows move the frame, OK opens the channel list for the active tile, CH +/− and
 * number keys change its channel, MENU opens its options. Phone/tablet: tap a tile to
 * activate it, swipe on it to change its channel, long-press for options, double-tap to
 * fill the screen with it.
 */
@OptIn(UnstableApi::class)
class LivePlayerActivity : ComponentActivity() {

    companion object {
        /** The list the channel was picked from, handed over in-process. */
        var lineup: List<Live.Channel> = emptyList()

        fun start(ctx: Context, list: List<Live.Channel>, index: Int) {
            lineup = list
            ctx.startActivity(Intent(ctx, LivePlayerActivity::class.java).putExtra("index", index))
        }

        /**
         * Saad (live only): open 1-4 named channels as tiles at once, with the
         * sound optionally pinned to one tile (-1 = follows the active tile).
         * Called from the application context, hence NEW_TASK.
         */
        fun startTiles(ctx: Context, list: List<Live.Channel>, indices: List<Int>, audioTile: Int) {
            lineup = list
            val tiles = indices.filter { it in list.indices }.distinct().take(4)
            require(tiles.isNotEmpty()) { "no live channel to open" }
            ctx.startActivity(
                Intent(ctx, LivePlayerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("index", tiles.first())
                    .putExtra("tileIndices", tiles.toIntArray())
                    .putExtra("audioTile", audioTile),
            )
        }

        /** Catch-up: one past programme from the provider's archive. */
        fun startCatchup(ctx: Context, ch: Live.Channel, p: Live.Programme) {
            val url = Live.catchupUrl(ch, p) ?: return
            lineup = listOf(ch)
            ctx.startActivity(
                Intent(ctx, LivePlayerActivity::class.java)
                    .putExtra("index", 0)
                    .putExtra("catchupUrl", url)
                    .putExtra("catchupTitle", p.title),
            )
        }
    }

    /** One screen of the grid: its own player, always playing. */
    private inner class Tile(var channelIndex: Int) {
        val player: ExoPlayer = buildPlayer()
        var attempts = 0
        var retryJob: Job? = null
        var failed by mutableStateOf<String?>(null)
        var loading by mutableStateOf(true)
        /** Analyst mode: this tile shows programme/match info instead of a channel. */
        var isStats by mutableStateOf(false)

        init {
            player.playWhenReady = true
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                    if (state == Player.STATE_READY) {
                        failed = null
                        attempts = 0
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.w("5broz", "live tile error ${error.errorCodeName} attempt $attempts")
                    scheduleRetry(this@Tile)
                }
            })
        }

        fun play(hls: Boolean = false, keepAttempts: Boolean = false) {
            val ch = lineup.getOrNull(channelIndex) ?: return
            val url = if (tiles.size == 1) catchupUrl ?: Live.url(ch, hls) else Live.url(ch, hls)
            if (url == null) {
                failed = "سجّل اشتراكك من «مباشر»"
                loading = false
                return
            }
            if (!keepAttempts) attempts = 0
            retryJob?.cancel()
            failed = null
            loading = true
            if (catchupUrl == null) Live.noteWatched(ch.id)
            player.apply {
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                play()
            }
        }

        fun release() {
            retryJob?.cancel()
            player.release()
        }
    }

    private val tiles = mutableStateListOf<Tile>()
    private var active by mutableIntStateOf(0)
    /** Tile whose sound is pinned; -1 = sound follows the active tile. */
    private var audioPin by mutableIntStateOf(-1)
    private var expanded by mutableIntStateOf(-1)
    private var pickerFor by mutableIntStateOf(-1)
    private var optionsFor by mutableIntStateOf(-1)
    private var info by mutableStateOf(true)
    /** TV: overlay buttons (+شاشة/سجّل) hold remote focus; arrows move between them. */
    private var controlsOn by mutableStateOf(false)
    private var now by mutableStateOf<Live.Now?>(null)
    private var recording by mutableStateOf(false)
    private var dial by mutableStateOf("")
    private var landscape by mutableStateOf(true)
    private var inPip by mutableStateOf(false)
    private var infoJob: Job? = null
    private var dialJob: Job? = null
    private var recordJob: Job? = null
    private var previousIndex = -1
    private var catchupUrl: String? = null
    private var catchupTitle: String? = null
    private var isTv = false

    private val activeTile: Tile? get() = tiles.getOrNull(active)
    private val activeChannel: Live.Channel? get() = activeTile?.let { lineup.getOrNull(it.channelIndex) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        Live.init(applicationContext)
        isTv = packageManager.hasSystemFeature("android.software.leanback")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        catchupUrl = intent.getStringExtra("catchupUrl")
        catchupTitle = intent.getStringExtra("catchupTitle")
        val wantedId = intent.getLongExtra("channelId", -1)
        // Tile indices only mean something against the lineup they were picked
        // from; if the process died and the lineup is reloaded from cache,
        // fall back to the single start index instead of opening wrong tiles.
        var lineupReloaded = false
        if (lineup.isEmpty() || (wantedId > 0 && lineup.none { it.id == wantedId })) {
            lineup = Live.cached()?.channels.orEmpty()
            lineupReloaded = true
        }
        val startIndex = if (wantedId > 0) {
            lineup.indexOfFirst { it.id == wantedId }.takeIf { it >= 0 } ?: 0
        } else {
            intent.getIntExtra("index", 0).coerceIn(0, (lineup.size - 1).coerceAtLeast(0))
        }
        if (lineup.isEmpty()) { finish(); return }

        val tileIndices = if (lineupReloaded) emptyList() else
            intent.getIntArrayExtra("tileIndices")?.filter { it in lineup.indices }
                ?.distinct()?.take(4).orEmpty()
        if (tileIndices.isNotEmpty()) {
            tileIndices.forEach { tiles += Tile(it) }
            audioPin = intent.getIntExtra("audioTile", -1).takeIf { it in tiles.indices } ?: -1
            if (tiles.size > 1) applyQuality()
        } else {
            tiles += Tile(startIndex)
        }
        applyAudio()
        setContent {
            FiveBrozTheme {
                BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
                    landscape = maxWidth > maxHeight
                    TileGrid()
                    if (pickerFor >= 0) ChannelPicker()
                    if (optionsFor >= 0) TileOptions()
                    Overlay()
                }
            }
        }
        tiles.forEach { it.play() }
        refreshNow()
        showInfo()
    }

    private fun buildPlayer(): ExoPlayer {
        val http = OkHttpDataSource.Factory(
            Net.client.newBuilder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build(),
        )
        return ExoPlayer.Builder(this)
            .setRenderersFactory(
                DefaultRenderersFactory(this)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    .setEnableDecoderFallback(true),
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setTrackSelector(DefaultTrackSelector(this))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4000, 30000, 1200, 2500).build())
            .build()
    }

    /** Smaller tiles get a smaller picture: four full-HD streams help nobody. */
    private fun applyQuality() {
        val (w, h) = when (tiles.size) {
            1 -> 3840 to 2160
            2 -> 1920 to 1080
            else -> 1280 to 720
        }
        tiles.forEach { t ->
            t.player.trackSelectionParameters = t.player.trackSelectionParameters
                .buildUpon().setMaxVideoSize(w, h).build()
        }
    }

    /** One sound only: the pinned tile, or the active one. Every picture keeps playing. */
    private fun applyAudio() {
        val heard = if (audioPin in tiles.indices) audioPin else active
        tiles.forEachIndexed { i, t -> t.player.volume = if (i == heard) 1f else 0f }
    }

    private fun activate(i: Int) {
        if (i !in tiles.indices) return
        active = i
        applyAudio()
        refreshNow()
        showInfo()
    }

    private fun refreshNow() {
        val ch = activeChannel ?: return
        now = null
        lifecycleScope.launch { now = Live.now(ch) }
    }

    private fun scheduleRetry(tile: Tile) {
        if (catchupUrl != null && tiles.size == 1) {
            tile.failed = "ما قدرنا نشغّل اللي فات الحين"
            tile.loading = false
            return
        }
        tile.attempts++
        if (tile.attempts > 6) {
            tile.failed = "القناة ما تشتغل الحين"
            tile.loading = false
            return
        }
        tile.loading = true
        val waitMs = minOf(1500L * tile.attempts, 8000L)
        tile.retryJob?.cancel()
        tile.retryJob = lifecycleScope.launch {
            delay(waitMs)
            tile.play(hls = tile.attempts % 2 == 0, keepAttempts = true)
        }
    }

    private fun zap(step: Int) {
        val tile = activeTile ?: return
        if (lineup.size < 2 || catchupUrl != null) return
        previousIndex = tile.channelIndex
        tile.channelIndex = (tile.channelIndex + step + lineup.size) % lineup.size
        tile.play()
        refreshNow()
        showInfo()
    }

    private fun goPrevious() {
        val tile = activeTile ?: return
        if (previousIndex < 0 || previousIndex == tile.channelIndex || catchupUrl != null) return
        val back = previousIndex
        previousIndex = tile.channelIndex
        tile.channelIndex = back
        tile.play()
        refreshNow()
        showInfo()
    }

    private fun dialDigit(d: Int) {
        if (catchupUrl != null) return
        dial = (dial + d).takeLast(5)
        showInfo()
        dialJob?.cancel()
        dialJob = lifecycleScope.launch {
            delay(1300)
            val num = dial.toIntOrNull()
            dial = ""
            val target = lineup.indexOfFirst { it.num == num }
            val tile = activeTile ?: return@launch
            if (target >= 0 && target != tile.channelIndex) {
                previousIndex = tile.channelIndex
                tile.channelIndex = target
                tile.play()
                refreshNow()
            } else if (target < 0) {
                Toast.makeText(this@LivePlayerActivity, "ما فيه قناة بهالرقم هنا", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Add a screen (up to four), warning first when it passes the subscription's limit. */
    private fun addTile() {
        if (tiles.size >= 4 || lineup.size < 2 || catchupUrl != null) return
        val max = Live.subscription?.maxConnections
        if (max != null && tiles.size + 1 > max) {
            Toast.makeText(
                this,
                "اشتراكك يسمح بـ⁦$max⁩ اتصال، وكل شاشة اتصال. الشاشة الجديدة قد ما تشتغل.",
                Toast.LENGTH_LONG,
            ).show()
        } else {
            Toast.makeText(this, "كل شاشة اتصال من اشتراكك، وكلها شغالة", Toast.LENGTH_SHORT).show()
        }
        val used = tiles.map { it.channelIndex }.toSet()
        val next = lineup.indices.firstOrNull { it !in used } ?: 0
        val tile = Tile(next)
        tiles += tile
        applyQuality()
        tile.play()
        activate(tiles.lastIndex)
    }

    private fun closeTile(i: Int) {
        if (tiles.size <= 1 || i !in tiles.indices) return
        tiles.removeAt(i).release()
        if (audioPin == i) audioPin = -1 else if (audioPin > i) audioPin--
        if (expanded == i) expanded = -1 else if (expanded > i) expanded--
        active = active.coerceIn(0, tiles.lastIndex)
        applyQuality()
        applyAudio()
        showInfo()
    }

    private fun swapTiles(a: Int, b: Int) {
        if (a !in tiles.indices || b !in tiles.indices || a == b) return
        val tmp = tiles[a].channelIndex
        tiles[a].channelIndex = tiles[b].channelIndex
        tiles[b].channelIndex = tmp
        tiles[a].play()
        tiles[b].play()
        activate(b)
    }

    private fun toggleRecord() {
        if (recording) {
            recordJob?.cancel()
            recording = false
            Toast.makeText(this, "وقف التسجيل وانحفظ على الجهاز", Toast.LENGTH_SHORT).show()
            return
        }
        val ch = activeChannel ?: return
        val url = Live.url(ch) ?: return
        Toast.makeText(this, "يسجّل الحين — التسجيل ياخذ اتصال ثاني من اشتراكك", Toast.LENGTH_LONG).show()
        recording = true
        recordJob = lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val dir = File(getExternalFilesDir(null), "تسجيلات مباشر").apply { mkdirs() }
                val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
                val file = File(dir, "${ch.name.replace(Regex("[^\\p{L}\\p{N} ]"), "")}-$stamp.ts")
                Net.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val body = r.body ?: return@use
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        val input = body.byteStream()
                        while (isActive) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
            withContext(Dispatchers.Main) { recording = false }
        }
        showInfo()
    }

    private fun enterPip() {
        runCatching {
            enterPictureInPictureMode(
                PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build(),
            )
        }
    }

    private fun showInfo() {
        info = true
        infoJob?.cancel()
        if (!controlsOn) infoJob = lifecycleScope.launch { delay(5000); info = false }
    }

    /** Hand the remote to the overlay buttons; Back hands it back. */
    private fun enterControls() {
        if (catchupUrl != null) return
        controlsOn = true
        info = true
        infoJob?.cancel()
    }

    private fun exitControls() {
        controlsOn = false
        info = false
    }

    /** Move the active frame spatially, the way the tiles sit on screen. */
    private fun moveActive(dx: Int, dy: Int) {
        val n = tiles.size
        if (n <= 1) return
        val cols = when {
            expanded >= 0 -> 1
            n == 2 -> if (landscape) 2 else 1
            n == 3 -> if (landscape) 2 else 1
            else -> 2
        }
        val rows = (n + cols - 1) / cols
        var col = active % cols
        var row = active / cols
        col = (col + dx).coerceIn(0, cols - 1)
        row = (row + dy).coerceIn(0, rows - 1)
        val target = (row * cols + col).coerceAtMost(n - 1)
        if (target != active) activate(target)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val digit = when (keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0 && pickerFor < 0 && !controlsOn) { dialDigit(digit); return true }
        if (controlsOn) {
            return when (keyCode) {
                KeyEvent.KEYCODE_BACK -> { exitControls(); true }
                // arrows + OK belong to Compose focus now: move between
                // +شاشة / شاشة وحدة / سجّل and press the focused one
                else -> super.onKeyDown(keyCode, event)
            }
        }
        if (pickerFor >= 0 || optionsFor >= 0) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                pickerFor = -1
                optionsFor = -1
                return true
            }
            return super.onKeyDown(keyCode, event)
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (isTv && info && tiles.size == 1) enterControls() else moveActive(-1, 0); true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (isTv && info && tiles.size == 1) enterControls() else moveActive(1, 0); true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (tiles.size > 1 && expanded < 0) moveActive(0, -1) else zap(-1); true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                when {
                    isTv && info && catchupUrl == null -> enterControls()
                    tiles.size > 1 && expanded < 0 -> moveActive(0, 1)
                    else -> zap(1)
                }
                true
            }
            KeyEvent.KEYCODE_CHANNEL_UP -> { zap(-1); true }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(1); true }
            KeyEvent.KEYCODE_LAST_CHANNEL, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { goPrevious(); true }
            KeyEvent.KEYCODE_MENU -> { optionsFor = active; true }
            KeyEvent.KEYCODE_BACK -> {
                if (expanded >= 0) { expanded = -1; true } else super.onKeyDown(keyCode, event)
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                val tile = activeTile
                when {
                    tile?.failed != null -> tile.play()
                    catchupUrl == null -> pickerFor = active
                    else -> showInfo()
                }
                true
            }
            KeyEvent.KEYCODE_INFO -> { if (isTv) enterControls() else showInfo(); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    // ---- the grid: every layout fills the whole display, no black waste ----

    @Composable
    private fun TileGrid() {
        val heard = if (audioPin in tiles.indices) audioPin else active
        val shown = when {
            inPip -> listOf(heard.coerceIn(0, tiles.lastIndex))
            expanded in tiles.indices -> listOf(expanded)
            else -> tiles.indices.toList()
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            when {
                shown.size == 1 -> TileView(shown[0], Modifier.fillMaxSize())
                shown.size == 2 && wide -> Row(Modifier.fillMaxSize()) {
                    shown.forEach { i -> TileView(i, Modifier.weight(1f).fillMaxHeight()) }
                }
                shown.size == 2 -> Column(Modifier.fillMaxSize()) {
                    shown.forEach { i -> TileView(i, Modifier.weight(1f).fillMaxWidth()) }
                }
                shown.size == 3 && wide -> Row(Modifier.fillMaxSize()) {
                    TileView(shown[0], Modifier.weight(2f).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        TileView(shown[1], Modifier.weight(1f).fillMaxWidth())
                        TileView(shown[2], Modifier.weight(1f).fillMaxWidth())
                    }
                }
                shown.size == 3 -> Column(Modifier.fillMaxSize()) {
                    shown.forEach { i -> TileView(i, Modifier.weight(1f).fillMaxWidth()) }
                }
                else -> Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        TileView(shown[0], Modifier.weight(1f).fillMaxHeight())
                        TileView(shown[1], Modifier.weight(1f).fillMaxHeight())
                    }
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        TileView(shown[2], Modifier.weight(1f).fillMaxHeight())
                        TileView(shown[3], Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }

    @Composable
    private fun TileView(i: Int, modifier: Modifier) {
        val tile = tiles.getOrNull(i) ?: return
        val ch = lineup.getOrNull(tile.channelIndex)
        val isActive = i == active && tiles.size > 1
        val heard = (if (audioPin in tiles.indices) audioPin else active) == i
        var dragX by remember(i) { mutableFloatStateOf(0f) }
        Box(
            modifier
                .background(Color.Black)
                .then(
                    if (isActive) Modifier.border(3.dp, C.Gold) else Modifier.border(1.dp, Color.White.copy(alpha = 0.14f)),
                )
                .pointerInput(i) {
                    detectTapGestures(
                        onTap = {
                            if (tiles.size > 1) activate(i) else showInfo()
                        },
                        onDoubleTap = {
                            if (tiles.size > 1) {
                                expanded = if (expanded == i) -1 else i
                                activate(i)
                            }
                        },
                        onLongPress = { if (catchupUrl == null) optionsFor = i },
                    )
                }
                .pointerInput(i, tiles.size) {
                    detectDragGestures(
                        onDragEnd = {
                            if (abs(dragX) > 120f && catchupUrl == null) {
                                activate(i)
                                zap(if (dragX < 0) 1 else -1)
                            }
                            dragX = 0f
                        },
                        onDragCancel = { dragX = 0f },
                    ) { _, drag -> dragX += drag.x }
                },
        ) {
            if (tile.isStats) {
                StatsTile(ch, Modifier.fillMaxSize())
            } else {
                AndroidView(
                    factory = { c ->
                        PlayerView(c).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            player = tile.player
                            keepScreenOn = true
                        }
                    },
                    update = { it.player = tile.player },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (tile.loading && tile.failed == null && tiles.size > 1) {
                CircularProgressIndicator(
                    Modifier.align(Alignment.Center).size(30.dp),
                    color = C.Paper.copy(alpha = 0.8f), strokeWidth = 2.5.dp,
                )
            }
            tile.failed?.let { f ->
                Column(
                    Modifier.align(Alignment.Center).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(f, color = C.Paper, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    PillButton("أعد المحاولة") { tile.play() }
                }
            }
            if (tiles.size > 1 && ch != null) {
                Row(
                    Modifier.align(Alignment.BottomStart).padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Ic(if (heard) Icons.Sound else Icons.Mute, 14.dp, if (heard) C.Gold else C.Paper.copy(alpha = 0.6f))
                    Text(ch.name, color = C.Paper, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    if (audioPin == i) Text("الصوت مثبّت هنا", color = C.Gold, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }


    /** Analyst tile: what's on this channel now and next, from the kept guide. */
    @Composable
    private fun StatsTile(ch: Live.Channel?, modifier: Modifier) {
        val guide = remember(ch?.id) { Live.cachedGuide() }
        val programmes = ch?.let { guide?.upcoming(it.id)?.take(4) }.orEmpty()
        Column(
            modifier.background(C.Ink900).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("إحصائيات ومعلومات", color = C.Gold, style = MaterialTheme.typography.labelLarge)
            Text(
                ch?.name ?: "",
                color = C.Paper, style = MaterialTheme.typography.titleMedium, maxLines = 1,
            )
            if (programmes.isEmpty()) {
                Text(
                    "دليل هالقناة ما وصل بعد. افتح «كرة القدم» لتشكيلة وإحصائيات المباراة.",
                    color = C.Muted, style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                programmes.forEach { p ->
                    val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                    Text(
                        "⁦${fmt.format(java.util.Date(p.start))}⁩ ${p.title}",
                        color = if (p.isLive()) C.Paper else C.Muted,
                        style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                    )
                    p.commentator?.let {
                        Text("المعلق: $it", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    /** Channel list for one tile: OK on the TV, or the options menu on touch. */
    @Composable
    private fun ChannelPicker() {
        val tile = tiles.getOrNull(pickerFor) ?: return
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
                .focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, indication = null) { pickerFor = -1 },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth(if (isTv) 0.55f else 0.92f)
                    .fillMaxHeight(0.86f)
                    .background(C.Ink900, RoundedCornerShape(20.dp)).padding(18.dp),
            ) {
                Text(
                    "اختر قناة الشاشة ${pickerFor + 1}",
                    color = C.Paper, style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(10.dp))
                val entry = remember { FocusRequester() }
                LaunchedEffect(Unit) { if (isTv) runCatching { entry.requestFocus() } }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(lineup, key = { _, ch -> ch.id }) { idx, ch ->
                        Focusable(
                            {
                                previousIndex = tile.channelIndex
                                tile.channelIndex = idx
                                tile.play()
                                pickerFor = -1
                                activate(active)
                            },
                            shape = RoundedCornerShape(10.dp), lift = if (isTv) 1f else 1.01f,
                            focusRequester = if (idx == tile.channelIndex) entry else null,
                        ) { focused ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(
                                        when {
                                            idx == tile.channelIndex -> C.Gold.copy(alpha = 0.16f)
                                            focused -> C.Ink700
                                            else -> Color.Transparent
                                        },
                                        RoundedCornerShape(10.dp),
                                    )
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (ch.logo != null) {
                                    AsyncImage(ch.logo, null, Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)))
                                }
                                Text(
                                    ch.name, color = C.Paper,
                                    style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                if (ch.num > 0) {
                                    Text("⁦${ch.num}⁩", color = C.Muted, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun TileOptions() {
        val i = optionsFor
        if (i !in tiles.indices) return
        val ch = lineup.getOrNull(tiles[i].channelIndex)
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
                .focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, indication = null) { optionsFor = -1 },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth(if (isTv) 0.45f else 0.9f)
                    .background(C.Ink900, RoundedCornerShape(20.dp)).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    ch?.name ?: "الشاشة ${i + 1}",
                    color = C.Paper, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                )
                Text(
                    "كل الشاشات شغالة، والصوت لوحدة بس",
                    color = C.Muted, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(4.dp))
                OptionRow("غيّر القناة", first = true) { optionsFor = -1; activate(i); pickerFor = i }
                OptionRow(if (recording) "وقف التسجيل" else "سجّل") {
                    optionsFor = -1; activate(i); toggleRecord()
                }
                if (tiles.size > 1) {
                    OptionRow("شاشة وحدة") {
                        optionsFor = -1
                        while (tiles.size > 1) closeTile(tiles.lastIndex)
                        expanded = -1
                        audioPin = -1
                        applyAudio()
                        showInfo()
                    }
                }
                if (tiles.size > 1) {
                    OptionRow(if (expanded == i) "ارجع للتوزيع" else "كبّر هذي الشاشة") {
                        expanded = if (expanded == i) -1 else i
                        optionsFor = -1
                        activate(i)
                    }
                    OptionRow(if (audioPin == i) "خلّ الصوت يتبع الشاشة النشطة" else "ثبّت الصوت على هذي الشاشة") {
                        audioPin = if (audioPin == i) -1 else i
                        applyAudio()
                        optionsFor = -1
                        showInfo()
                    }
                    if (i != active) {
                        OptionRow("بدّل مكانها مع الشاشة النشطة") {
                            optionsFor = -1
                            swapTiles(i, active)
                        }
                    }
                    OptionRow(
                        if (tiles[i].isStats) "ارجعها قناة شغالة" else "خلّها شاشة إحصائيات ومعلومات",
                    ) {
                        tiles[i].isStats = !tiles[i].isStats
                        if (!tiles[i].isStats) tiles[i].play()
                        optionsFor = -1
                        showInfo()
                    }
                    OptionRow("أغلق هذي الشاشة") { optionsFor = -1; closeTile(i) }
                }
                if (tiles.size < 4) {
                    OptionRow("أضف شاشة (${tiles.size + 1} شاشات)") { optionsFor = -1; addTile() }
                }
                OptionRow("رجوع") { optionsFor = -1 }
            }
        }
    }

    @Composable
    private fun OptionRow(label: String, first: Boolean = false, act: () -> Unit) {
        val entry = remember { FocusRequester() }
        LaunchedEffect(Unit) { if (first && isTv) runCatching { entry.requestFocus() } }
        Focusable(
            act, shape = RoundedCornerShape(10.dp), lift = if (isTv) 1f else 1.02f,
            focusRequester = if (first) entry else null,
        ) { focused ->
            Text(
                label,
                Modifier.fillMaxWidth()
                    .background(if (focused) C.Paper else Color.White.copy(alpha = 0.05f), RoundedCornerShape(10.dp))
                    .border(if (focused) 2.dp else 0.dp, C.Gold, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                color = if (focused) C.Ink950 else C.Paper, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    @Composable
    private fun Overlay() {
        val ch = activeChannel ?: return
        val tile = activeTile
        Box(Modifier.fillMaxSize()) {
            if (dial.isNotEmpty()) {
                Text(
                    "⁦$dial⁩",
                    color = C.Paper,
                    style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.align(Alignment.TopEnd)
                        .padding(if (isTv) 48.dp else 20.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                )
            }
            if (recording) {
                Row(
                    Modifier.align(Alignment.TopStart).padding(if (isTv) 48.dp else 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).background(Color(0xFFE5484D), CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("يسجّل", color = Color(0xFFFF8A8D), style = MaterialTheme.typography.labelLarge)
                }
            }
            if (tiles.size == 1 && tile?.loading == true && tile.failed == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        Modifier.size(if (isTv) 48.dp else 36.dp),
                        color = C.Paper.copy(alpha = 0.8f), strokeWidth = 2.5.dp,
                    )
                    if (tile.attempts > 0) {
                        Spacer(Modifier.height(10.dp))
                        Text("انقطع البث، نرجع لك…", color = C.Paper, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            AnimatedVisibility(
                (info || tile?.failed != null) && pickerFor < 0 && optionsFor < 0,
                Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut(),
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))))
                        .navigationBarsPadding()
                        .padding(horizontal = if (isTv) 48.dp else 20.dp, vertical = if (isTv) 28.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(if (isTv) 64.dp else 48.dp).clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (ch.logo != null) AsyncImage(ch.logo, null, Modifier.fillMaxSize().padding(6.dp))
                        else Ic(Icons.Tv, 22.dp, C.Paper.copy(alpha = 0.6f))
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(Color(0xFFE5484D), CircleShape))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (catchupUrl != null) "اللي فات" else "مباشر",
                                color = Color(0xFFFF8A8D), style = MaterialTheme.typography.labelMedium,
                            )
                            if (ch.num > 0) {
                                Spacer(Modifier.width(10.dp))
                                Text("⁦${ch.num}⁩", color = C.Muted, style = MaterialTheme.typography.labelMedium)
                            }
                            if (tiles.size > 1) {
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    "الشاشة ${active + 1} من ${tiles.size} · كلها شغالة",
                                    color = C.Gold, style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                        Text(
                            ch.name, color = C.Paper,
                            style = if (isTv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                        )
                        val title = catchupTitle ?: now?.now
                        title?.let {
                            Text(
                                if (catchupUrl != null) it else "الحين: $it",
                                color = C.Paper.copy(alpha = 0.8f),
                                style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                            )
                        }
                        if (catchupUrl == null) {
                            now?.next?.let {
                                Text("بعده: $it", color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                        }
                    }
                    if (catchupUrl == null) {
                        val firstButton = remember { FocusRequester() }
                        LaunchedEffect(controlsOn) {
                            if (controlsOn && isTv) runCatching { firstButton.requestFocus() }
                        }
                        if (tiles.size < 4) {
                            PillButton("+ شاشة", focusRequester = firstButton) { addTile(); showInfo() }
                        }
                        if (tiles.size > 1) {
                            PillButton("شاشة وحدة") {
                                while (tiles.size > 1) closeTile(tiles.lastIndex)
                                expanded = -1
                                audioPin = -1
                                applyAudio()
                            }
                        }
                        PillButton(
                            if (recording) "وقف التسجيل" else "سجّل", recording,
                            focusRequester = if (tiles.size >= 4) firstButton else null,
                        ) { toggleRecord(); showInfo() }
                        if (!isTv) {
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))
                                    .clickable { enterPip() },
                                contentAlignment = Alignment.Center,
                            ) { Ic(Icons.Pip, 20.dp) }
                        }
                    }
                    if (isTv && catchupUrl == null) {
                        Text(
                            when {
                                controlsOn -> "الأسهم بين الأزرار · OK للتنفيذ · رجوع للخروج"
                                tiles.size > 1 -> "الأسهم: الشاشة النشطة · تحت: الأزرار · OK: القنوات · القائمة: خيارات"
                                else -> "فوق وتحت: القنوات · تحت مرة ثانية: الأزرار · OK: كل القنوات"
                            },
                            color = C.Muted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun PillButton(
        label: String, danger: Boolean = false,
        focusRequester: FocusRequester? = null, act: () -> Unit,
    ) {
        Focusable(
            act, shape = RoundedCornerShape(50), lift = if (isTv) 1f else 1.04f,
            ring = false, focusRequester = focusRequester,
        ) { focused ->
            Text(
                label,
                Modifier
                    .background(
                        when {
                            danger && focused -> C.Paper
                            danger -> Color(0xFFE5484D).copy(alpha = 0.85f)
                            focused -> C.Paper
                            else -> Color.White.copy(alpha = 0.12f)
                        },
                        RoundedCornerShape(50),
                    )
                    .border(if (focused) 2.dp else 0.dp, C.Gold, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                color = if (focused) C.Ink950 else C.Paper,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        inPip = isInPictureInPictureMode
    }

    override fun onStop() {
        super.onStop()
        if (!isInPictureInPictureMode) tiles.forEach { it.player.pause() }
    }

    override fun onStart() {
        super.onStart()
        // back to the live edge on every tile, not where it was paused
        tiles.forEach { t ->
            if (catchupUrl == null) {
                if (t.failed == null) {
                    t.player.seekToDefaultPosition()
                    t.player.prepare()
                }
            }
            t.player.play()
        }
        applyAudio()
    }

    override fun onDestroy() {
        recordJob?.cancel()
        tiles.forEach { it.release() }
        tiles.clear()
        super.onDestroy()
    }
}
