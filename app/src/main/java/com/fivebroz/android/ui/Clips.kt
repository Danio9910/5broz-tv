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
 * Today's clips: one title per screen, its clip or trailer playing with sound; swipe up for the
 * next. "شوفه" opens the title, "قائمتي" keeps it for later. It ends after ~15, on purpose:
 * a way to find tonight's film, not a feed to get lost in.
 */
@Composable
fun ClipsScreen(onOpen: (Preview) -> Unit, onBack: () -> Unit) {
    var clips by remember { mutableStateOf<List<Pair<Preview, String>>?>(null) }
    LaunchedEffect(Unit) { clips = Api.clips() }
    var muted by remember { mutableStateOf(false) }
    val list = clips
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            list == null -> Centered("…")
            list.isEmpty() -> Centered("ما قدرنا نجيب مقاطع اليوم. جرّب بعد شوي.")
            else -> {
                val pager = rememberPagerState { list.size + 1 }
                VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
                    if (page == list.size) {
                        ClipsEnd(onBack)
                    } else {
                        val (item, clip) = list[page]
                        ClipPage(item, clip, page == pager.currentPage, muted, page + 1, list.size, onOpen)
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
        Box(
            Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).size(44.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.4f)).clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) { Ic(Icons.Back, 20.dp) }
    }
}

@Composable
private fun ClipPage(item: Preview, clip: String, current: Boolean, muted: Boolean, n: Int, of: Int, onOpen: (Preview) -> Unit) {
    val scope = rememberCoroutineScope()
    var saved by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) { saved = Db.inLibrary(item.id) }
    var playing by remember(item.id) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        // the title's picture, faint, fills the screen behind the clip
        Img(item.background ?: item.poster, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.75f), 0.5f to Color.Black.copy(alpha = 0.6f), 1f to Color.Black.copy(alpha = 0.95f))))
        Box(Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            Img(item.background ?: item.poster, Modifier.fillMaxSize())
            if (current) key(clip) {
                TrailerBackground(clip, Modifier.fillMaxSize(), muted = muted, enabled = true, wait = 250, fit = true) { playing = it }
            }
        }
        Text(
            "$n من $of",
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 22.dp),
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelLarge,
        )
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TitleArt(item.name, item.logo, 72.dp, 250.dp, MaterialTheme.typography.headlineSmall, original = item.original)
            listOfNotNull(item.year, if (item.type == "series") "مسلسل" else "فيلم").joinToString("   ").let {
                Text(it, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall)
            }
            item.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                GoldButton("شوفه", { onOpen(item) }, Modifier.weight(1f), fill = true, icon = Icons.Play)
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.14f))
                        .clickable { val now = !saved; saved = now; scope.launch { runCatching { Db.setInLibrary(item, now) } } }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (saved) "✓ في قائمتي" else "قائمتي", color = Color.White, style = MaterialTheme.typography.titleSmall)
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
