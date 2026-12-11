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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.fivebroz.android.data.Live
import com.fivebroz.android.data.Net
import com.fivebroz.android.data.Prefs
import com.fivebroz.android.ui.C
import com.fivebroz.android.ui.FiveBrozTheme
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

/**
 * A live channel, full screen. Kept apart from the films player: no resume, no film progress —
 * just the picture, what's on, and changing channel (up/down, channel numbers, previous).
 * It reconnects on its own when the stream drops, can shrink to picture-in-picture, show a
 * second channel muted in the corner, record the channel to the device, and play catch-up
 * for a past programme when the provider advertises an archive.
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

    private var player: ExoPlayer? = null
    private var secondPlayer: ExoPlayer? = null
    private var index by mutableIntStateOf(0)
    private var secondIndex by mutableIntStateOf(-1)
    private var info by mutableStateOf(true)
    private var now by mutableStateOf<Live.Now?>(null)
    private var failed by mutableStateOf<String?>(null)
    private var reconnecting by mutableStateOf(false)
    private var loading by mutableStateOf(true)
    private var recording by mutableStateOf(false)
    private var dial by mutableStateOf("")
    private var infoJob: Job? = null
    private var retryJob: Job? = null
    private var dialJob: Job? = null
    private var recordJob: Job? = null
    private var attempts = 0
    private var previousIndex = -1
    private var catchupUrl: String? = null
    private var catchupTitle: String? = null
    private var isTv = false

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
        // opened from a reminder notification: rebuild the lineup from the cached one
        val wantedId = intent.getLongExtra("channelId", -1)
        if (lineup.isEmpty() || (wantedId > 0 && lineup.none { it.id == wantedId })) {
            lineup = Live.cached()?.channels.orEmpty()
        }
        index = if (wantedId > 0) {
            lineup.indexOfFirst { it.id == wantedId }.takeIf { it >= 0 } ?: 0
        } else {
            intent.getIntExtra("index", 0).coerceIn(0, (lineup.size - 1).coerceAtLeast(0))
        }
        if (lineup.isEmpty()) { finish(); return }

        player = buildPlayer()
        player?.playWhenReady = true
        player?.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_READY) {
                    failed = null
                    reconnecting = false
                    attempts = 0
                    Log.i("5broz", "live ready ${lineup.getOrNull(index)?.id}")
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w("5broz", "live error ${error.errorCodeName} attempt $attempts")
                scheduleRetry()
            }
        })

        setContent {
            FiveBrozTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        factory = { c ->
                            PlayerView(c).apply {
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                player = this@LivePlayerActivity.player
                                keepScreenOn = true
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                            .clickable(remember { MutableInteractionSource() }, indication = null) { showInfo() },
                    )
                    if (secondIndex >= 0) SecondView()
                    Overlay()
                }
            }
        }
        play()
    }

    private fun buildPlayer(): ExoPlayer {
        val http = OkHttpDataSource.Factory(
            Net.client.newBuilder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build(),
        )
        return ExoPlayer.Builder(this)
            // sports channels often carry AC-3 / E-AC-3 sound: the bundled decoder plays it on any device
            .setRenderersFactory(
                DefaultRenderersFactory(this)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    .setEnableDecoderFallback(true),
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            // live: start fast, keep a few seconds in hand
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4000, 30000, 1200, 2500).build())
            .build()
    }

    private fun play(hls: Boolean = false, keepAttempts: Boolean = false) {
        val ch = lineup.getOrNull(index) ?: return
        val url = catchupUrl ?: Live.url(ch, hls) ?: run { failed = "سجّل اشتراكك من «مباشر»"; return }
        if (!keepAttempts) attempts = 0
        retryJob?.cancel()
        failed = null
        loading = true
        if (catchupUrl == null) Live.noteWatched(ch.id)
        player?.apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            play()
        }
        now = null
        lifecycleScope.launch { now = Live.now(ch) }
        showInfo()
    }

    /** The stream dropped: come back on our own, alternating TS/HLS with a growing pause. */
    private fun scheduleRetry() {
        if (catchupUrl != null) {
            failed = "ما قدرنا نشغّل اللي فات الحين"
            loading = false
            return
        }
        attempts++
        if (attempts > 6) {
            failed = "القناة ما تشتغل الحين"
            reconnecting = false
            loading = false
            return
        }
        reconnecting = true
        failed = null
        loading = true
        val waitMs = minOf(1500L * attempts, 8000L)
        retryJob?.cancel()
        retryJob = lifecycleScope.launch {
            delay(waitMs)
            play(hls = attempts % 2 == 0, keepAttempts = true)
        }
        showInfo()
    }

    private fun zap(step: Int) {
        if (lineup.size < 2 || catchupUrl != null) return
        previousIndex = index
        index = (index + step + lineup.size) % lineup.size
        play()
    }

    private fun goPrevious() {
        if (previousIndex < 0 || previousIndex == index || catchupUrl != null) return
        val back = previousIndex
        previousIndex = index
        index = back
        play()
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
            if (target >= 0 && target != index) {
                previousIndex = index
                index = target
                play()
            } else if (target < 0) {
                Toast.makeText(this@LivePlayerActivity, "ما فيه قناة بهالرقم هنا", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleSecond() {
        if (secondIndex >= 0) {
            secondPlayer?.release()
            secondPlayer = null
            secondIndex = -1
            return
        }
        if (lineup.size < 2) return
        Toast.makeText(this, "شاشتين = اتصالين من اشتراكك", Toast.LENGTH_SHORT).show()
        secondIndex = (index + 1) % lineup.size
        val p = buildPlayer()
        p.volume = 0f
        p.playWhenReady = true
        secondPlayer = p
        playSecond()
        showInfo()
    }

    private fun playSecond() {
        val ch = lineup.getOrNull(secondIndex) ?: return
        val url = Live.url(ch) ?: return
        secondPlayer?.apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            play()
        }
    }

    private fun swapSecond() {
        if (secondIndex < 0) return
        val main = index
        index = secondIndex
        secondIndex = main
        play()
        playSecond()
    }

    private fun toggleRecord() {
        if (recording) {
            recordJob?.cancel()
            recording = false
            Toast.makeText(this, "وقف التسجيل وانحفظ على الجهاز", Toast.LENGTH_SHORT).show()
            return
        }
        val ch = lineup.getOrNull(index) ?: return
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
        infoJob = lifecycleScope.launch { delay(5000); info = false }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val digit = when (keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0) { dialDigit(digit); return true }
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { zap(-1); true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(1); true }
            KeyEvent.KEYCODE_LAST_CHANNEL, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { goPrevious(); true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO -> {
                if (failed != null) play() else showInfo(); true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    @Composable
    private fun SecondView() {
        Box(
            Modifier.fillMaxSize().padding(if (isTv) 40.dp else 16.dp),
            contentAlignment = Alignment.TopStart,
        ) {
            Box(
                Modifier.width(if (isTv) 420.dp else 180.dp).aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(14.dp)).background(Color.Black)
                    .clickable { swapSecond() },
            ) {
                AndroidView(
                    factory = { c ->
                        PlayerView(c).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            player = secondPlayer
                        }
                    },
                    update = { it.player = secondPlayer },
                    modifier = Modifier.fillMaxSize(),
                )
                lineup.getOrNull(secondIndex)?.let { ch ->
                    Text(
                        ch.name,
                        color = C.Paper,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        modifier = Modifier.align(Alignment.BottomStart)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun Overlay() {
        val ch = lineup.getOrNull(index) ?: return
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
            if (loading && failed == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        Modifier.size(if (isTv) 48.dp else 36.dp),
                        color = C.Paper.copy(alpha = 0.8f), strokeWidth = 2.5.dp,
                    )
                    if (reconnecting) {
                        Spacer(Modifier.height(10.dp))
                        Text("انقطع البث، نرجع لك…", color = C.Paper, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            failed?.let { f ->
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(f, color = C.Paper, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (isTv) "OK يعيد المحاولة، فوق وتحت لقناة ثانية" else "اضغط لإعادة المحاولة",
                        color = C.Muted, style = MaterialTheme.typography.bodySmall,
                    )
                    if (!isTv) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "أعد المحاولة",
                            Modifier.clip(RoundedCornerShape(50)).clickable { play() }
                                .background(C.Paper.copy(alpha = 0.14f))
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                            color = C.Paper,
                        )
                    }
                }
            }
            AnimatedVisibility(info || failed != null, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                        .navigationBarsPadding()
                        .padding(horizontal = if (isTv) 48.dp else 20.dp, vertical = if (isTv) 32.dp else 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier.size(if (isTv) 72.dp else 52.dp).clip(RoundedCornerShape(12.dp))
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
                    if (!isTv && catchupUrl == null) {
                        // phone/tablet controls: previous, zap, second screen, record, PiP
                        listOf(
                            Icons.Rewind to { goPrevious() },
                            Icons.Up to { zap(-1) },
                            Icons.Down to { zap(1) },
                            Icons.Pip to { enterPip() },
                        ).forEach { (ic, act) ->
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))
                                    .clickable { act() },
                                contentAlignment = Alignment.Center,
                            ) { Ic(ic, 20.dp) }
                        }
                    }
                    if (catchupUrl == null) {
                        Text(
                            if (secondIndex >= 0) "شاشة وحدة" else "شاشتين",
                            Modifier.clip(RoundedCornerShape(50)).clickable { toggleSecond() }
                                .background(Color.White.copy(alpha = 0.12f))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            color = C.Paper, style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            if (recording) "وقف التسجيل" else "سجّل",
                            Modifier.clip(RoundedCornerShape(50)).clickable { toggleRecord() }
                                .background(
                                    if (recording) Color(0xFFE5484D).copy(alpha = 0.8f)
                                    else Color.White.copy(alpha = 0.12f),
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            color = C.Paper, style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    if (isTv && catchupUrl == null) {
                        Text("فوق وتحت: القنوات · رقم القناة بالريموت", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isInPictureInPictureMode) {
            player?.pause()
            secondPlayer?.pause()
        }
    }

    override fun onStart() {
        super.onStart()
        // back to the live edge, not where it was paused
        if (catchupUrl == null) {
            player?.let { if (failed == null) { it.seekToDefaultPosition(); it.prepare(); it.play() } }
            secondPlayer?.let { it.seekToDefaultPosition(); it.prepare(); it.play() }
        } else {
            player?.play()
        }
    }

    override fun onDestroy() {
        retryJob?.cancel()
        recordJob?.cancel()
        player?.release()
        secondPlayer?.release()
        player = null
        secondPlayer = null
        super.onDestroy()
    }
}
