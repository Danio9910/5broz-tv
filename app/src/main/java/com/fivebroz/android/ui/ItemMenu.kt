package com.fivebroz.android.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Preview
import kotlinx.coroutines.launch

// Approved phone layer: ease-in-out, slow at both ends, no bounce (simulation cubic-bezier(.45,0,.2,1)).
private val EaseInOut = androidx.compose.animation.core.CubicBezierEasing(0.45f, 0f, 0.2f, 1f)

/**
 * Quiet reveal for menus: fade + a short 14dp rise, ease-in-out. Alpha/translation only,
 * read in the draw phase, so a weak TV pays nothing per frame beyond the layer itself.
 */
@Composable
private fun Modifier.reveal(): Modifier {
    val a = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, androidx.compose.animation.core.tween(280, easing = EaseInOut)) }
    return this.then(
        Modifier.graphicsLayer {
            alpha = a.value
            translationY = (1f - a.value) * 14.dp.toPx()
        },
    )
}

/** Screens re-read their data when an item menu changed it. */
object ItemEvents {
    var resumeVersion by mutableIntStateOf(0)
    var libraryVersion by mutableIntStateOf(0)
    /** A short confirmation shown at the bottom of the screen ("بدأ التنزيل"). */
    var toast by mutableStateOf<String?>(null)
    /** how long the next toast stays (a finished download stays longer than «بدأ التنزيل») */
    var toastMs = 2600L
}

/** The one place short confirmations appear: bottom centre, gone after a moment. */
@Composable
fun ToastHost(modifier: Modifier = Modifier) {
    val msg = ItemEvents.toast
    androidx.compose.runtime.LaunchedEffect(msg) {
        if (msg != null) { kotlinx.coroutines.delay(ItemEvents.toastMs); ItemEvents.toast = null; ItemEvents.toastMs = 2600L }
    }
    androidx.compose.animation.AnimatedVisibility(
        msg != null, modifier,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(280, easing = EaseInOut)) +
            androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(280, easing = EaseInOut)) { it / 2 },
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(280, easing = EaseInOut)),
    ) {
        Text(
            msg ?: "",
            Modifier.background(C.Paper, androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
            color = C.Ink950,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/** Gives every poster under it a long-press menu. */
@Composable
fun ItemMenuHost(onOpen: (Preview) -> Unit, content: @Composable () -> Unit) {
    var target by remember { mutableStateOf<Preview?>(null) }
    CompositionLocalProvider(LocalItemMenu provides { p: Preview -> target = p }) { content() }
    target?.let { ItemMenu(it, onOpen) { target = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemMenu(item: Preview, onOpen: (Preview) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    // the menu closes right after a choice: the work runs on past it
    val scope = com.fivebroz.android.AppScope
    var saved by remember { mutableStateOf<Boolean?>(null) }
    var resume by remember { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        resume = Db.hasResume(item.id)
        saved = Db.inLibrary(item.id)
    }
    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()

    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().reveal().freshOkOnly().padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.width(54.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(C.Ink800)) {
                    Img(item.poster, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                }
                Column {
                    Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    item.year?.let { Text(it, color = C.Muted, style = MaterialTheme.typography.labelMedium) }
                }
            }
            Spacer(Modifier.height(14.dp))
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            Box(Modifier.fillMaxWidth()) {
                Focusable({ onDismiss(); onOpen(item) }, Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), lift = 1f, ring = false, focusRequester = first) { f ->
                    MenuLine(Icons.Info, "عرض التفاصيل", f)
                }
            }
            saved?.let { s ->
                MenuRow(if (s) Icons.Check else Icons.Plus, if (s) "إزالة من قائمتي" else "إضافة إلى قائمتي") {
                    scope.launch {
                        Db.setInLibrary(item, !s)
                        ItemEvents.libraryVersion++
                        toast(if (s) "أُزيل من قائمتك" else "أُضيف إلى قائمتك")
                    }
                    onDismiss()
                }
            }
            MenuRow(Icons.Tonight, "اقترح لليلة") {
                scope.launch { toast(if (Db.suggest(item)) "أُضيف إلى اقتراحات الليلة" else "تعذّر الاقتراح — حاول مجدداً") }
                onDismiss()
            }
            MenuRow(Icons.Check, "شاهدته") {
                scope.launch {
                    if (Db.markWatched(item)) {
                        ItemEvents.resumeVersion++
                        toast("تم — «${item.name}» صار مُشاهَداً")
                    }
                }
                onDismiss()
            }
            if (resume) {
                MenuRow(Icons.Close, "إزالة من متابعة المشاهدة") {
                    scope.launch {
                        if (Db.clearResume(item.id)) {
                            ItemEvents.resumeVersion++
                            val app = ctx.applicationContext
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.fivebroz.android.player.WatchNext.remove(app, item.id)
                            }
                            toast("أُزيل من متابعة المشاهدة")
                        } else {
                            toast("تعذّرت الإزالة — حاول مجدداً")
                        }
                    }
                    onDismiss()
                }
            }
        }
    }

    if (LocalIsTv.current) {
        Dialog(onDismissRequest = onDismiss) {
            Box(Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(18.dp)).glass(RoundedCornerShape(18.dp), 1.7f).padding(top = 20.dp)) { body() }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = C.Ink900,
        ) { Box(Modifier.navigationBarsPadding()) { body() } }
    }
}

@Composable
private fun MenuLine(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, f: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(if (f) C.Ink700 else androidx.compose.ui.graphics.Color.Transparent).padding(horizontal = 6.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Ic(icon, 22.dp)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** One entry in an action sheet. */
data class SheetItem(val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: String, val on: Boolean = false, val action: () -> Unit)

/** A short list of actions: a bottom sheet on touch screens, a centred panel on TV. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(title: String, items: List<SheetItem>, onDismiss: () -> Unit) {
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().reveal().freshOkOnly().padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            items.forEachIndexed { i, it ->
                Focusable({ onDismiss(); it.action() }, Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), lift = 1f, ring = false, focusRequester = if (i == 0) first else null) { f ->
                    Row(
                        Modifier.fillMaxWidth().background(if (f) C.Ink700 else androidx.compose.ui.graphics.Color.Transparent).padding(horizontal = 6.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Ic(it.icon, 22.dp, if (it.on) C.Gold else C.Paper)
                        Text(it.label, style = MaterialTheme.typography.bodyLarge, color = if (it.on) C.Gold else C.Paper)
                    }
                }
            }
        }
    }
    if (LocalIsTv.current) {
        Dialog(onDismissRequest = onDismiss) {
            Box(Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(18.dp)).glass(RoundedCornerShape(18.dp), 1.7f).padding(top = 20.dp)) { body() }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = C.Ink900) { Box(Modifier.navigationBarsPadding()) { body() } }
    }
}

/**
 * One episode's choices (a normal tap on a card): play it, pick its source, download it, mark it
 * watched. The blurb shows on demand, so an unwatched episode isn't spoiled just by opening this.
 * A bottom sheet on touch, a centred glass panel on TV — same shape as [ActionSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeSheet(title: String, overview: String?, watched: Boolean, items: List<SheetItem>, onDismiss: () -> Unit) {
    var showDesc by remember { mutableStateOf(watched) }
    val body: @Composable () -> Unit = {
        androidx.compose.foundation.layout.Column(
            Modifier.fillMaxWidth().reveal().freshOkOnly().padding(horizontal = 20.dp).padding(bottom = 18.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!overview.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                if (showDesc) {
                    Text(overview, color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
                } else {
                    Focusable({ showDesc = true }, shape = RoundedCornerShape(50), lift = 1f, ring = false) {
                        Text(
                            "اعرض الوصف",
                            Modifier.background(C.Ink800, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                            color = C.Paper.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            items.forEachIndexed { i, it ->
                Focusable({ onDismiss(); it.action() }, Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), lift = 1f, ring = false, focusRequester = if (i == 0) first else null) { f ->
                    Row(
                        Modifier.fillMaxWidth().background(if (f) C.Ink700 else androidx.compose.ui.graphics.Color.Transparent).padding(horizontal = 6.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Ic(it.icon, 22.dp, if (it.on) C.Gold else C.Paper)
                        Text(it.label, style = MaterialTheme.typography.bodyLarge, color = if (it.on) C.Gold else C.Paper)
                    }
                }
            }
        }
    }
    if (LocalIsTv.current) {
        androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
            Box(Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(18.dp)).glass(RoundedCornerShape(18.dp), 1.7f).padding(top = 20.dp)) { body() }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = C.Ink900) { Box(Modifier.navigationBarsPadding()) { body() } }
    }
}
