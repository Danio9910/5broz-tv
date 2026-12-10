package com.fivebroz.android.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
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
import com.fivebroz.android.ui.C
import com.fivebroz.android.ui.FiveBrozTheme
import com.fivebroz.android.ui.Ic
import com.fivebroz.android.ui.Icons
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A live channel, full screen. Kept apart from the films player: no resume, no progress, no
 * "still watching", just the picture, the channel's name and what's on, and changing channel
 * (up/down on the remote; the arrows on a phone).
 */
@OptIn(UnstableApi::class)
class LivePlayerActivity : ComponentActivity() {

    companion object {
        /** The list the channel was picked from (the current category or the favourites), handed over in-process. */
        var lineup: List<Live.Channel> = emptyList()

        fun start(ctx: Context, list: List<Live.Channel>, index: Int) {
            lineup = list
            ctx.startActivity(Intent(ctx, LivePlayerActivity::class.java).putExtra("index", index))
        }
    }

    private var player: ExoPlayer? = null
    private var index by mutableIntStateOf(0)
    private var info by mutableStateOf(true)
    private var now by mutableStateOf<Live.Now?>(null)
    private var failed by mutableStateOf<String?>(null)
    private var loading by mutableStateOf(true)
    private var triedHls = false
    private var infoJob: Job? = null
    private var isTv = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isTv = packageManager.hasSystemFeature("android.software.leanback")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        index = intent.getIntExtra("index", 0).coerceIn(0, (lineup.size - 1).coerceAtLeast(0))
        if (lineup.isEmpty()) { finish(); return }

        val http = OkHttpDataSource.Factory(Net.client.newBuilder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build())
        val p = ExoPlayer.Builder(this)
            // sports channels often carry AC-3 / E-AC-3 sound: the bundled decoder plays it on any device
            .setRenderersFactory(DefaultRenderersFactory(this).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER).setEnableDecoderFallback(true))
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            // live: start fast, keep a few seconds in hand
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4000, 30000, 1200, 2500).build())
            .build()
        player = p
        p.playWhenReady = true
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_READY) {
                    failed = null
                    Log.i("5broz", "live ready ${lineup.getOrNull(index)?.id}")
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w("5broz", "live error ${error.errorCodeName}")
                // some providers only give HLS for a channel: try it once before saying so
                if (!triedHls) {
                    triedHls = true
                    play(hls = true)
                    return
                }
                failed = "القناة ما تشتغل الحين"
                loading = false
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
                        modifier = Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) { showInfo() },
                    )
                    Overlay()
                }
            }
        }
        play()
    }

    private fun play(hls: Boolean = false) {
        val ch = lineup.getOrNull(index) ?: return
        val url = Live.url(ch, hls) ?: run { failed = "سجّل اشتراكك من «مباشر»"; return }
        if (!hls) triedHls = false
        failed = null
        loading = true
        Live.lastChannel = ch.id
        player?.apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            play()
        }
        now = null
        lifecycleScope.launch { now = Live.now(ch) }
        showInfo()
    }

    private fun zap(step: Int) {
        if (lineup.size < 2) return
        index = (index + step + lineup.size) % lineup.size
        play()
    }

    private fun showInfo() {
        info = true
        infoJob?.cancel()
        infoJob = lifecycleScope.launch { delay(4500); info = false }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { zap(-1); true }
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(1); true }
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO -> {
            if (failed != null) play() else showInfo(); true
        }
        else -> super.onKeyDown(keyCode, event)
    }

    @Composable
    private fun Overlay() {
        val ch = lineup.getOrNull(index) ?: return
        Box(Modifier.fillMaxSize()) {
            if (loading && failed == null) {
                androidx.compose.material3.CircularProgressIndicator(
                    Modifier.align(Alignment.Center).size(if (isTv) 48.dp else 36.dp), color = C.Paper.copy(alpha = 0.8f), strokeWidth = 2.5.dp,
                )
            }
            failed?.let { f ->
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(f, color = C.Paper, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(if (isTv) "OK يعيد المحاولة، فوق وتحت لقناة ثانية" else "اضغط لإعادة المحاولة", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                    if (!isTv) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "أعد المحاولة",
                            Modifier.clip(RoundedCornerShape(50)).clickable { play() }.background(C.Paper.copy(alpha = 0.14f)).padding(horizontal = 18.dp, vertical = 8.dp),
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
                    Box(Modifier.size(if (isTv) 72.dp else 52.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                        if (ch.logo != null) AsyncImage(ch.logo, null, Modifier.fillMaxSize().padding(6.dp))
                        else Ic(Icons.Tv, 22.dp, C.Paper.copy(alpha = 0.6f))
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(Color(0xFFE5484D), CircleShape))
                            Spacer(Modifier.width(6.dp))
                            Text("مباشر", color = Color(0xFFFF8A8D), style = MaterialTheme.typography.labelMedium)
                        }
                        Text(ch.name, color = C.Paper, style = if (isTv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium, maxLines = 1)
                        now?.now?.let { Text("الحين: $it", color = C.Paper.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium, maxLines = 1) }
                        now?.next?.let { Text("بعده: $it", color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                    }
                    if (isTv) {
                        Text("فوق وتحت: القنوات", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                    } else if (lineup.size > 1) {
                        listOf(Icons.Up to -1, Icons.Down to 1).forEach { (ic, step) ->
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable { zap(step) },
                                contentAlignment = Alignment.Center,
                            ) { Ic(ic, 20.dp) }
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onStart() {
        super.onStart()
        // back to the live edge, not where it was paused
        player?.let { if (failed == null) { it.seekToDefaultPosition(); it.prepare(); it.play() } }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}
