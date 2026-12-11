package com.fivebroz.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Preview
import kotlinx.coroutines.launch

/** Opens the clips page; set by the navigation host. */
object LocalClips {
    var value: (() -> Unit)? = null
}

/**
 * Clips: official scenes from random corners of the library, one per screen, tall like a phone
 * (the scene fills the height, its sides cut); swipe up for the next, and it never runs out.
 * "شوفه" opens the title, "قائمتي" keeps it for later. A tab of its own ([onBack] null) or a page.
 */
@Composable
fun ClipsScreen(onOpen: (Preview) -> Unit, onBack: (() -> Unit)?) {
    val clips = remember { androidx.compose.runtime.mutableStateListOf<Api.Clip>() }
    val seen = remember { HashSet<String>() }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun more() {
        if (loading) return
        loading = true
        scope.launch {
            // a few tries, in case a handful comes back empty
            repeat(3) {
                val got = Api.clips().filter { seen.add(it.item.id) }
                if (got.isNotEmpty()) { clips.addAll(got); loading = false; return@launch }
            }
            if (clips.isEmpty()) failed = true
            loading = false
        }
    }
    LaunchedEffect(Unit) { more() }
    var muted by remember { mutableStateOf(false) }
    val inTab = onBack == null
    val isTv = LocalIsTv.current
    // TV: up and down go from clip to clip; OK on "شوفه" opens it, right/left reach "قائمتي"
    var pagerRef by remember { mutableStateOf<androidx.compose.foundation.pager.PagerState?>(null) }
    Box(
        Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e ->
            val pg = pagerRef
            if (!isTv || pg == null || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionDown -> { scope.launch { pg.animateScrollToPage((pg.currentPage + 1).coerceAtMost(pg.pageCount - 1)) }; true }
                Key.DirectionUp -> if (pg.currentPage > 0) { scope.launch { pg.animateScrollToPage(pg.currentPage - 1) }; true } else false
                else -> false
            }
        },
    ) {
        when {
            clips.isEmpty() && failed -> Centered("ما قدرنا نجيب مقاطع. جرّب بعد شوي.")
            clips.isEmpty() -> Centered("…")
            else -> {
                val pager = rememberPagerState { clips.size + 1 }
                pagerRef = pager
                LaunchedEffect(pager.currentPage, clips.size) { if (pager.currentPage >= clips.size - 3) more() }
                VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
                    if (page >= clips.size) {
                        Centered("…")
                    } else {
                        val c = clips[page]
                        ClipPage(c.item, c.key, c.tall, page == pager.currentPage, muted, inTab, onOpen, isTv)
                    }
                }
                // sound: the one control the clip has
                Box(
                    Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).size(44.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.4f)).border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                        .clickable { muted = !muted },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (muted) Icons.Mute else Icons.Volume, if (muted) "شغّل الصوت" else "اكتم الصوت", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
        onBack?.let { back ->
            Box(
                Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).size(44.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.4f)).clickable { back() },
                contentAlignment = Alignment.Center,
            ) { Ic(Icons.Back, 20.dp) }
        }
    }
}

@Composable
private fun ClipPage(item: Preview, clip: String, tallClip: Boolean, current: Boolean, muted: Boolean, inTab: Boolean, onOpen: (Preview) -> Unit, isTv: Boolean) {
    val scope = rememberCoroutineScope()
    var saved by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) { saved = Db.inLibrary(item.id) }
    val tall = !LocalIsTablet.current && !isTv
    // Neighbour pages (pager keeps one each side) and the dimmed wide-screen surround only
    // need a thumbnail: a full w780 backdrop decoded per neighbour is wasted memory,
    // worst on a weak TV. The current page keeps the full picture under its video.
    val art = (item.background ?: item.poster)?.let { if (current) it else it.replace("/w780/", "/w342/").replace("/w1280/", "/w342/") }
    val surround = (item.background ?: item.poster)?.replace("/w780/", "/w342/")?.replace("/w1280/", "/w342/")
    val watch = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(current) { if (isTv && current) { kotlinx.coroutines.delay(250); runCatching { watch.requestFocus() } } }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        // wide screens (tablet): a tall column in the middle, the picture softly around it
        val colW = if (tall) maxWidth else (maxHeight * 9f / 16f)
        if (!tall) {
            Img(surround, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f)))
        }
        Box(Modifier.align(Alignment.Center).then(if (tall) Modifier.fillMaxSize() else Modifier.size(colW, maxHeight)).clip(RoundedCornerShape(if (tall) 0.dp else 18.dp))) {
            // the scene fills the height; its sides are cut, like a phone video
            Img(art, Modifier.fillMaxSize())
            if (current) key(clip) {
                TrailerBackground(clip, Modifier.fillMaxSize(), muted = muted, enabled = true, wait = 150, fit = false, whole = tallClip)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.92f))))
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .let { if (inTab && tall) it.padding(bottom = BottomBarSpace) else it.navigationBarsPadding() }
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TitleArt(item.name, item.logo, 64.dp, 230.dp, MaterialTheme.typography.headlineSmall, original = item.original)
                item.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                    GoldButton("شوفه", { onOpen(item) }, Modifier.weight(1f), focusRequester = if (current) watch else null, fill = true, icon = Icons.Play)
                    GoldButton(
                        if (saved) "✓ في قائمتي" else "قائمتي",
                        { val now = !saved; saved = now; scope.launch { runCatching { Db.setInLibrary(item, now) } } },
                        Modifier.weight(1f),
                        filled = false,
                        fill = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun ClipsEnd(onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("خلصت مقاطع اليوم", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text("بكرة فيه غيرها.", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp, bottom = 26.dp))
        GoldButton("رجوع", onBack, fill = true)
    }
}
