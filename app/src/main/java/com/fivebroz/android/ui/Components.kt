package com.fivebroz.android.ui

import androidx.compose.ui.graphics.drawOutline
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import androidx.compose.runtime.staticCompositionLocalOf
import com.fivebroz.android.data.Prefs
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.fivebroz.android.data.Preview
import com.fivebroz.android.data.Profile


/**
 * Live remote-focus bookkeeping. The platform's arrow handling lives inside
 * Compose, so it only receives keys while something is focused; if the one
 * initial focus request of a screen silently fails (node not attached yet on
 * a slow TV), every press dies and nothing ever re-plants focus — the remote
 * looks dead across the whole platform. [focused] counts elements holding
 * focus right now; MainActivity watches it and, on an arrow/OK press with
 * zero focus, calls [rescue] (registered by the TV shell) to plant focus
 * again instead of letting the press vanish.
 */
object RemoteFocus {
    @Volatile var focused = 0
    /** Plant focus and move [dir] (a FocusDirection); true if handled. Set by the TV shell. */
    @Volatile var rescue: ((androidx.compose.ui.focus.FocusDirection) -> Boolean)? = null
}

/**
 * Ask for focus, and keep asking for a few frames. A single requestFocus() in
 * a LaunchedEffect silently fails when the node is not attached yet (a lazy
 * item still composing on a weak TV) — and that one silent failure used to
 * leave the whole platform with nothing focused. Same cure the player got.
 */
suspend fun FocusRequester.focusWithRetry(times: Int = 12) {
    repeat(times) {
        if (runCatching { requestFocus() }.getOrDefault(false)) return
        kotlinx.coroutines.delay(70)
    }
}

/**
 * A page's top bar on TV: reachable with up/down, never by a side press from the rows below
 * (that would jump out of the row instead of reaching the side menu).
 */
fun Modifier.noSideEntry(): Modifier = this
    .focusProperties {
        onEnter = {
            if (requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Left ||
                requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Right
            ) cancelFocusChange()
        }
    }
    .focusGroup()

/**
 * The one interactive surface used everywhere.
 *  - TV (approved 5.08 layer): EVERY focusable gets a clear white ring — a dark
 *    hairline inside a white band, so it reads on white buttons and on posters
 *    alike — plus a calm lift (at most 1.045) and a quiet sink to 0.96 while OK
 *    is held. Motion eases in and out; no tilt, sweep, shadow or glow, so a weak
 *    TV pays only for one scale and two outline strokes on the focused item.
 *  - Touch: a press sinks slightly with a light haptic tick, as before.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    lift: Float = 1.06f,
    focusRequester: FocusRequester? = null,
    onFocus: (() -> Unit)? = null,
    ring: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    content: @Composable (focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var counted by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (counted) RemoteFocus.focused-- }
    }
    val source = remember { MutableInteractionSource() }
    val touchPressed by source.collectIsPressedAsState()
    // The remote's OK held down: tracked from the key itself, so the sink shows
    // even where clickable's own press interaction doesn't fire for a D-pad.
    var keyPressed by remember { mutableStateOf(false) }
    val pressed = touchPressed || keyPressed
    val haptic = LocalHapticFeedback.current
    val view = androidx.compose.ui.platform.LocalView.current
    val tv = LocalIsTv.current
    val target = when {
        pressed -> TvLayer.pressScale
        // TV: a small lift only — the clear white ring (below) carries the focus.
        // lift = 1 rows stay put when focused, but still sink when pressed.
        focused -> if (tv) lift.coerceAtMost(TvLayer.focusScale) else lift
        else -> 1f
    }
    // Read while drawing (graphicsLayer below), so the lift animation never recomposes the card.
    // TV: ease-in-out tween, never a spring. Phone keeps its spring.
    val s = animateFloatAsState(
        target,
        if (tv) tween(if (pressed) TvLayer.pressMs else TvLayer.focusMs, easing = TvLayer.ease)
        else spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "lift",
    )
    val fr = if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier
    // where this card sits on screen, so a player opened from it can grow out of it
    val place = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    // On TV the ring is not optional: buttons/chips that invert their colours
    // (ring = false) still need a visible edge from across the room — a white
    // button on a dark page otherwise looks identical focused or not.
    val showRing = focused && (ring || tv)
    Box(
        modifier
            .zIndex(if (focused) 1f else 0f) // the lifted card draws over its neighbours, never under
            .onGloballyPositioned { place[0] = it }
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent.keyCode
                if (k == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    k == android.view.KeyEvent.KEYCODE_ENTER ||
                    k == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
                ) {
                    keyPressed = e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown
                }
                false
            }
            .graphicsLayer {
                scaleX = s.value
                scaleY = s.value
            }
            .then(fr)
            .onFocusChanged {
                if (it.isFocused && !counted) { counted = true; RemoteFocus.focused++ }
                if (!it.isFocused && counted) { counted = false; RemoteFocus.focused-- }
                // a soft tick as the remote moves (follows the TV's own sound setting)
                if (tv && it.isFocused && !focused) view.playSoundEffect(android.view.SoundEffectConstants.NAVIGATION_DOWN)
                focused = it.isFocused
                if (!it.isFocused) keyPressed = false
                if (it.isFocused) onFocus?.invoke()
            }
            .clip(shape)
            // focus: (phone) a soft top light; (TV) the double ring — white band
            // with a dark hairline at the very edge, as simulated.
            .drawWithContent {
                drawContent()
                if (showRing) {
                    if (!tv) drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.10f), 0.5f to Color.Transparent))
                    if (tv) {
                        val outline = shape.createOutline(size, layoutDirection, this)
                        drawOutline(outline, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(6.dp.toPx()))
                        drawOutline(outline, Color(0xFF0B0C0D), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                }
            }
            .then(
                if (onLongClick == null) {
                    Modifier.clickable(source, indication = null) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (tv) view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                        LaunchFrom.mark(place[0])
                        onClick()
                    }
                } else {
                    Modifier
                        // The remote's menu key opens the same options as a long press.
                        .onPreviewKeyEvent { e ->
                            if (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_MENU) {
                                if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) onLongClick()
                                true
                            } else {
                                false
                            }
                        }
                        .combinedClickable(
                            interactionSource = source,
                            indication = null,
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongClick()
                            },
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            LaunchFrom.mark(place[0])
                            onClick()
                        }
                },
            ),
    ) { content(focused) }
}

@Composable
fun GoldButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    filled: Boolean = true,
    fill: Boolean = false, // stretch to the width the caller gave
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    // Primary actions are solid white (the way premium players do it); gold is
    // kept for accents only. Secondary actions are frosted glass.
    // TV: a pill, as simulated; the white ring now marks it when focused.
    Focusable(onClick, modifier, if (LocalIsTv.current) RoundedCornerShape(50) else RoundedCornerShape(10.dp), lift = 1.05f, focusRequester = focusRequester, ring = false) { f ->
        val bg = when {
            filled -> if (f || !LocalIsTv.current) C.Paper else C.Paper.copy(alpha = 0.88f)
            f -> C.Paper
            else -> Color.White.copy(alpha = 0.14f)
        }
        val fg = if (filled || f) C.Ink950 else C.Paper
        Row(
            (if (fill) Modifier.fillMaxWidth() else Modifier).background(bg).padding(horizontal = 24.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Ic(icon, 18.dp, fg)
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, color = fg)
        }
    }
}

/** Remote images fade in instead of popping. */
@Composable
fun Img(url: String?, modifier: Modifier = Modifier, desc: String? = null, fade: Boolean = true) {
    val ctx = LocalContext.current
    AsyncImage(
        // Posters in rows appear without a fade: many fading at once while scrolling costs frames.
        model = remember(url, fade) { ImageRequest.Builder(ctx).data(url).crossfade(if (fade) 180 else 0).build() },
        contentDescription = desc,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

/** Long-press (or the remote's menu key) on any poster opens the quick-actions menu. */
val LocalItemMenu = androidx.compose.runtime.staticCompositionLocalOf<((Preview) -> Unit)?> { null }

/** A soft breathing placeholder while content loads. */
@Composable
fun Skeleton(modifier: Modifier, shape: Shape = RoundedCornerShape(8.dp), animated: Boolean = true) {
    // TV: static placeholders (SkeletonRows included) — dozens of infinite transitions
    // redrawing while content loads is exactly when a weak TV must stay responsive.
    if (!animated || LocalIsTv.current) { Box(modifier.clip(shape).background(C.Ink800)); return }
    // A slow gold glint sweeping across, instead of a grey pulse.
    val t = rememberInfiniteTransition(label = "sk")
    val x by t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1600)), label = "x")
    Box(
        modifier.clip(shape).background(C.Ink800).background(
            Brush.linearGradient(
                0f to Color.Transparent,
                0.5f to C.Gold.copy(alpha = 0.10f),
                1f to Color.Transparent,
                start = androidx.compose.ui.geometry.Offset(x * 600f, 0f),
                end = androidx.compose.ui.geometry.Offset(x * 600f + 400f, 200f),
            ),
        ),
    )
}

@Composable
fun SkeletonRows(gutter: Dp, rows: Int = 3) {
    val w = posterWidth()
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        repeat(rows) {
            Skeleton(Modifier.padding(horizontal = gutter).size(140.dp, 16.dp))
            Row(
                Modifier.padding(start = gutter, top = 12.dp, bottom = if (LocalIsTv.current) 18.dp else 26.dp),
                horizontalArrangement = Arrangement.spacedBy(if (LocalIsTv.current) TvLayer.cardGap else 10.dp),
            ) {
                repeat(6) { Skeleton(Modifier.width(w).aspectRatio(2f / 3f)) }
            }
        }
    }
}

@Composable
fun Poster(
    item: Preview,
    width: Dp,
    onClick: () -> Unit,
    progress: Float? = null,
    onFocus: (() -> Unit)? = null,
    // TV rows: one card — the 2:3 poster and its name under it, lifting and
    // ringing together (the simulated card). Off elsewhere, so grids and the
    // phone keep the poster-only form they already have.
    titleBelow: Boolean = false,
) {
    val menu = LocalItemMenu.current
    val inst = remember { java.util.UUID.randomUUID().toString() }
    if (!titleBelow) {
        Focusable(
            { Shared.opened = inst; Shared.openedAt = System.currentTimeMillis(); onClick() },
            Modifier.width(width).aspectRatio(2f / 3f).sharedArt(inst.takeIf { Shared.opened == it }),
            RoundedCornerShape(if (Prefs.profileKids) 20.dp else 10.dp),
            onFocus = onFocus,
            onLongClick = menu?.let { m -> { m(item) } },
        ) { PosterArt(item, progress) }
        return
    }
    // Concentric corners: card 14dp, padding 6dp, poster 14 - 6 = 8dp.
    val cardShape = RoundedCornerShape(14.dp)
    Focusable(
        { Shared.opened = inst; Shared.openedAt = System.currentTimeMillis(); onClick() },
        Modifier.width(width),
        cardShape,
        onFocus = onFocus,
        onLongClick = menu?.let { m -> { m(item) } },
    ) { f ->
        Column(
            Modifier.background(if (f) C.Paper else C.Ink900).padding(6.dp),
        ) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).sharedArt(inst.takeIf { Shared.opened == it }).clip(RoundedCornerShape(TvLayer.innerRadius(14.dp, 6.dp)))) {
                PosterArt(item, progress)
            }
            VSpace(6.dp)
            // The name wraps over two lines in a fixed two-line slot: cards in a
            // row stay level, names never overlap the row below, and no letter
            // is half-cut (a longer name ends in … on the second line).
            Text(
                item.name,
                Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(horizontal = 2.dp),
                color = if (f) C.Ink950 else C.Paper,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            item.year?.takeIf { it.isNotBlank() }?.let { y ->
                Text(
                    y,
                    Modifier.padding(horizontal = 2.dp),
                    color = if (f) C.Ink950.copy(alpha = 0.66f) else C.Muted,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The poster's picture itself (2:3 crop everywhere), with its badge and progress. */
@Composable
private fun PosterArt(item: Preview, progress: Float?) {
    Box(Modifier.fillMaxSize().background(C.Ink800)) {
        if (item.poster != null) {
            Img(item.poster.replace("/w500/", "/w342/"), Modifier.fillMaxSize(), item.name, fade = false)
        } else {
            Text(
                item.name,
                modifier = Modifier.align(Alignment.Center).padding(10.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (progress != null && progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
        item.badge?.let { Badge(it, Modifier.align(Alignment.TopStart)) }
    }
}

/** A small label in a card's corner: "جديد", "حلقة جديدة", "قريباً". */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(6.dp).background(if (text == "قريباً") C.Ink950.copy(alpha = 0.8f) else C.Gold, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        color = if (text == "قريباً") C.Paper else C.Ink950,
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp),
    )
}

// ---------- poster → page motion (shared element) ----------

/** Which card was just opened, so its picture can grow into the title page. */
object Shared {
    var opened by androidx.compose.runtime.mutableStateOf<String?>(null)
    var openedAt = 0L

    /** The key for the page that's opening now (only right after a card was tapped). */
    fun fresh(): String? = opened.takeIf { System.currentTimeMillis() - openedAt < 1500 }
}

@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
val LocalSharedScope = staticCompositionLocalOf<androidx.compose.animation.SharedTransitionScope?> { null }
val LocalNavAnimScope = staticCompositionLocalOf<androidx.compose.animation.AnimatedVisibilityScope?> { null }

/** Marks a picture as the one that morphs between a card and the title page. */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedArt(key: String?): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val anim = LocalNavAnimScope.current ?: return this
    if (key == null) return this
    return with(shared) {
        this@sharedArt.sharedBounds(
            rememberSharedContentState("art-$key"),
            animatedVisibilityScope = anim,
            resizeMode = androidx.compose.animation.SharedTransitionScope.ResizeMode.RemeasureToBounds,
        )
    }
}

@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier, color: Color = Color.White) {
    Box(modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(color))
    }
}

/** The title's own bright colour (from its picture), for progress lines: lit, never dark or grey.
 *  White until the picture is read, or when it has no colour worth using. */
@Composable
fun rememberAccent(url: String?): Color {
    val ctx = LocalContext.current
    val tv = LocalIsTv.current
    var c by remember(url) { mutableStateOf(accentCache[url] ?: Color.White) }
    androidx.compose.runtime.LaunchedEffect(url) {
        if (url == null || accentCache.containsKey(url)) return@LaunchedEffect
        // TV: wait for the card to settle before fetching/reading colours at all
        if (tv) kotlinx.coroutines.delay(1200)
        val req = ImageRequest.Builder(ctx).data(url.replace("/w1280/", "/w300/").replace("/w780/", "/w300/"))
            .allowHardware(false).size(200).build()
        val bmp = (coil.Coil.imageLoader(ctx).execute(req).drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        // off the screen's thread, and a beat after the page shows (it's only a line's colour)
        if (!tv) kotlinx.coroutines.delay(400)
        val p = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { androidx.palette.graphics.Palette.from(bmp).generate() }
        val sw = p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.darkVibrantSwatch ?: p.mutedSwatch
        val out = sw?.let {
            val hsv = FloatArray(3); android.graphics.Color.colorToHSV(it.rgb, hsv)
            if (hsv[1] < 0.18f) null // a grey picture: plain white reads better than a dull grey
            else Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceIn(0.5f, 0.85f), hsv[2].coerceIn(0.88f, 1f))))
        } ?: Color.White
        accentCache[url] = out
        c = out
    }
    val animated by androidx.compose.animation.animateColorAsState(c, tween(500), label = "accent")
    return animated
}
private val accentCache = HashMap<String?, Color>()

/** Landscape card: backdrop + title (continue-watching and TV rows). */
@Composable
fun WideCard(
    item: Preview,
    width: Dp,
    onClick: () -> Unit,
    progress: Float? = null,
    subtitle: String? = null,
    onFocus: (() -> Unit)? = null,
    episodeId: String? = null, // «كمّل»: the episode left half-way, its own picture on the card
    onLongPress: (() -> Unit)? = null, // in place of the item menu
) {
    val menu = LocalItemMenu.current
    val inst = remember { java.util.UUID.randomUUID().toString() }
    Column(Modifier.width(width)) {
        Focusable(
            { Shared.opened = inst; Shared.openedAt = System.currentTimeMillis(); onClick() }, Modifier.fillMaxWidth().aspectRatio(16f / 9f).sharedArt(inst.takeIf { Shared.opened == it }),
            RoundedCornerShape(12.dp), onFocus = onFocus,
            onLongClick = onLongPress ?: menu?.let { m -> { m(item) } },
        ) {
            Box(Modifier.fillMaxSize().background(C.Ink800)) {
                item.badge?.let { Badge(it, Modifier.align(Alignment.TopStart).zIndex(1f)) }
                val ctx = LocalContext.current
                // where you stopped, if we have the frame
                val frame = remember(item.id, progress) { if (progress != null) com.fivebroz.android.player.Frames.url(ctx, item.id) else null }
                // otherwise the episode's own still (Netflix-like), once the series' page is known
                var still by remember(episodeId) {
                    mutableStateOf(episodeId?.let { e -> com.fivebroz.android.data.Api.detailNow(item.type, item.id)?.episodes?.firstOrNull { it.id == e }?.thumbnail })
                }
                if (episodeId != null && frame == null && still == null) LaunchedEffect(episodeId) {
                    still = runCatching { com.fivebroz.android.data.Api.detail(item.type, item.id) }.getOrNull()?.episodes?.firstOrNull { it.id == episodeId }?.thumbnail
                }
                Img(frame ?: still ?: item.background ?: item.poster, Modifier.fillMaxSize(), item.name)
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.8f)),
                    ),
                )
                // the title's own wordmark when we have it, else its name
                Box(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 12.dp, bottom = if (progress != null && progress > 0f) 14.dp else 10.dp)) {
                    if (item.logo != null) TitleArt(item.name, item.logo, 30.dp, width * 0.55f, MaterialTheme.typography.labelLarge)
                    else Text(item.name, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, lineHeight = 18.sp), maxLines = 2, overflow = TextOverflow.Ellipsis) // two lines: long names read whole
                }
                if (progress != null && progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 7.dp).clip(RoundedCornerShape(2.dp)), rememberAccent(item.background ?: item.poster))
            }
        }
        if (subtitle != null) {
            Text(
                subtitle,
                Modifier.padding(top = 6.dp, start = 2.dp),
                color = C.Muted,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Netflix-style top-10 tile: a tall outlined numeral tucked behind the poster. */
@Composable
fun RankedPoster(rank: Int, item: Preview, width: Dp, onClick: () -> Unit, onFocus: (() -> Unit)? = null) {
    // Fixed to the poster's height so the numeral never pushes the row taller.
    // «10» has two digits: a little more room and a smaller numeral, so it shows whole beside its poster
    val two = rank >= 10
    Box(Modifier.width(width * (if (two) 1.62f else 1.48f)).height(width * 1.5f)) {
        // Hollow numerals: a fine gold outline over a faint dark fill, fading toward the bottom.
        val numStyle = TextStyle(
            fontFamily = Cairo, fontWeight = FontWeight.Black,
            fontSize = (width.value * (if (two) 0.6f else 0.78f)).sp,
            letterSpacing = if (two) (-0.04).em else 0.em,
        )
        Text(
            "$rank", Modifier.align(Alignment.BottomStart).offset(y = 8.dp),
            style = numStyle.copy(color = Color.Black.copy(alpha = 0.35f)),
        )
        Text(
            "$rank", Modifier.align(Alignment.BottomStart).offset(y = 8.dp),
            style = numStyle.copy(
                brush = Brush.verticalGradient(listOf(C.Gold, C.Gold.copy(alpha = 0.25f))),
                drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = with(LocalDensity.current) { 2.dp.toPx() }),
            ),
        )
        Box(Modifier.align(Alignment.BottomEnd)) { Poster(item, width, onClick, onFocus = onFocus) }
    }
}

/** Card width that suits the screen. */
@Composable
fun posterWidth(): Dp = when {
    LocalIsTv.current -> 128.dp
    LocalIsTablet.current -> 138.dp
    else -> 108.dp
} * (if (Prefs.profileKids) (if (LocalIsTv.current) 1.08f else 1.22f) else 1f) // kids get bigger, easier cards (on TV a whole row must still fit)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    // Quiet row names: the pictures do the talking.
    Text(
        text, modifier = modifier,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium, fontSize = if (LocalIsTv.current) 15.sp else 16.sp),
        color = C.Paper.copy(alpha = 0.74f),
    )
}

@Composable
fun PosterRow(
    title: String,
    items: List<Preview>,
    onOpen: (Preview) -> Unit,
    gutter: Dp,
    ranked: Boolean = false,
    progress: ((Int) -> Float?)? = null,
    onFocusItem: ((Preview) -> Unit)? = null,
    wide: Boolean = false, // landscape cards (e.g. new episodes)
    more: String? = null, // the row's source: it keeps going, and ends on "عرض الكل"
) {
    if (items.isEmpty()) return
    val w = posterWidth()
    val tv = LocalIsTv.current
    Column(Modifier.fillMaxWidth().padding(bottom = if (tv) TvLayer.rowPadV else 22.dp)) {
        if (more != null && !LocalIsTv.current) {
            // phones: the whole row is a tap away from its title line
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(end = gutter), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(title, Modifier.weight(1f).padding(start = gutter, top = 6.dp, bottom = 6.dp))
                Text(
                    "عرض الكل",
                    Modifier.clip(RoundedCornerShape(50)).clickable { LocalSeeAll.value?.invoke(title, more) }.padding(horizontal = 8.dp, vertical = 6.dp),
                    color = C.Paper.copy(alpha = 0.6f),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        } else SectionTitle(title, Modifier.padding(horizontal = gutter, vertical = 6.dp))
        // When the page scrolls a new row into view, its first cards are already built in the
        // gaps between frames (nested prefetch) instead of all at once on arrival — that "all at
        // once" was the occasional 35–45 ms frame measured on a Huawei Y9.
        @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
        val rowState = androidx.compose.foundation.lazy.rememberLazyListState(
            prefetchStrategy = androidx.compose.foundation.lazy.LazyListPrefetchStrategy(nestedPrefetchItemCount = 5),
        )
        val list = rememberEndless(items, more, rowState)
        LazyRow(
            state = rowState,
            // a swipe lands on a whole card, like Netflix (no half-cut card at the edge)
            flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(rowState),
            contentPadding = PaddingValues(horizontal = gutter, vertical = if (tv) TvLayer.rowPadV else 10.dp),
            horizontalArrangement = Arrangement.spacedBy(if (ranked) 4.dp else if (tv) TvLayer.cardGap else 10.dp),
        ) {
            itemsIndexed(list, key = { i, it -> "${it.id}#$i" }, contentType = { _, _ -> "poster" }) { i, it ->
                val focus = onFocusItem?.let { f -> { f(it) } }
                if (ranked) RankedPoster(i + 1, it, w, { onOpen(it) }, focus)
                else if (wide || com.fivebroz.android.data.Prefs.cardStyle == "wide") WideCard(it, w * 1.9f, { onOpen(it) }, progress = progress?.invoke(i), onFocus = focus)
                else Poster(it, w, onClick = { onOpen(it) }, progress = progress?.invoke(i), onFocus = focus, titleBelow = tv)
            }
            if (more != null) item("all") {
                SeeAllCard(if (wide || com.fivebroz.android.data.Prefs.cardStyle == "wide") w * 1.9f else w, wide || com.fivebroz.android.data.Prefs.cardStyle == "wide") { LocalSeeAll.value?.invoke(title, more) }
            }
        }
    }
}

/** Opens a row as a full page ("عرض الكل"); set by the navigation host. */
object LocalSeeAll {
    var value: ((title: String, more: String) -> Unit)? = null
}

/**
 * A row that goes on a little: when its end comes into view the next page of its source is
 * added (about 40 in all), then "عرض الكل" opens the whole of it.
 */
@Composable
fun rememberEndless(items: List<Preview>, more: String?, state: androidx.compose.foundation.lazy.LazyListState): List<Preview> {
    var all by remember(items) { mutableStateOf(items) }
    var page by remember(items) { mutableStateOf(1) }
    var done by remember(items) { mutableStateOf(more == null) }
    val near by remember(items) {
        androidx.compose.runtime.derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= all.size - 6 }
    }
    androidx.compose.runtime.LaunchedEffect(near, page, done) {
        if (!near || done || more == null) return@LaunchedEffect
        val next = com.fivebroz.android.data.Api.more(more, page + 1)
        val seen = all.mapTo(HashSet()) { it.id }
        val add = next.filter { it.id !in seen }
        // a row stays a row (~40); the rest is one press away in "عرض الكل"
        if (next.isEmpty() || page >= 1) done = true
        all = all + add
        page += 1
    }
    return all
}

/** The last card of a row: the whole of it, as a page. */
@Composable
fun SeeAllCard(w: Dp, wide: Boolean, onClick: () -> Unit) {
    Focusable(onClick, Modifier.width(w).aspectRatio(if (wide) 16f / 9f else 2f / 3f), RoundedCornerShape(if (Prefs.profileKids) 20.dp else if (LocalIsTv.current && !wide) 14.dp else 10.dp)) { f ->
        Box(
            Modifier.fillMaxSize().background(if (f) C.Paper else Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("عرض الكل", color = if (f) C.Ink950 else C.Paper, style = MaterialTheme.typography.titleSmall)
        }
    }
}

// ---------- profile avatars ----------

private val HEX = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})\\b")

private fun parseHex(h: String): Color {
    val s = h.removePrefix("#")
    val full = if (s.length == 3) s.map { "$it$it" }.joinToString("") else s
    return Color(0xFF000000 or full.toLong(16))
}

@Composable
fun Avatar(p: Profile, size: Dp) {
    val av = p.avatar ?: ""
    val bmp = remember(av) {
        if (av.startsWith("data:image")) {
            try {
                val bytes = Base64.decode(av.substringAfter(","), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
        } else null
    }
    val shape = RoundedCornerShape(size * 0.22f)
    Box(Modifier.size(size).clip(shape), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(bmp, p.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val colors = HEX.findAll(av).map { parseHex(it.value) }.toList()
                .ifEmpty { listOf(C.Ink600, C.Ink800) }
            val brush = if (colors.size == 1) Brush.linearGradient(listOf(colors[0], colors[0]))
            else Brush.linearGradient(colors)
            Box(Modifier.fillMaxSize().background(brush))
            Text(
                p.symbol?.takeIf { it.isNotBlank() } ?: p.name.take(1),
                fontSize = (size.value * 0.38f).sp,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun Centered(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = C.Muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

@Composable
fun Meta(parts: List<String?>) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        parts.filterNotNull().filter { it.isNotBlank() }.forEach {
            Text(it, color = C.Paper.copy(alpha = 0.72f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

/** Scroll only as much as needed to reveal the focused item (no TV "pivot" jump). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
val MinimalScroll = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = offset + size
        return when {
            offset >= 0f && end <= containerSize -> 0f
            offset < 0f || size > containerSize -> offset
            else -> end - containerSize
        }
    }
}


/** The film's own title artwork when it exists — text otherwise. */
@Composable
fun TitleArt(
    name: String,
    logo: String?,
    maxHeight: Dp,
    maxWidth: Dp,
    style: androidx.compose.ui.text.TextStyle,
    center: Boolean = false,
    modifier: Modifier = Modifier,
    mono: Boolean = false, // the wordmark in plain white (some logos are too dark on a coloured page)
    original: String? = null, // the original title, small under the Arabic one
) {
    if (original.isNullOrBlank() || original == name) return TitleArtOnly(name, logo, maxHeight, maxWidth, style, center, modifier, mono)
    Column(modifier, horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
        TitleArtOnly(name, logo, maxHeight, maxWidth, style, center, Modifier, mono)
        Spacer(Modifier.height(6.dp))
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
            Text(
                original,
                color = C.Paper.copy(alpha = 0.6f),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Logos so dark they vanish on the page (black lettering) are drawn white; measured once each. */
private val darkLogo = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

@Composable
private fun TitleArtOnly(
    name: String,
    logo: String?,
    maxHeight: Dp,
    maxWidth: Dp,
    style: androidx.compose.ui.text.TextStyle,
    center: Boolean,
    modifier: Modifier,
    mono: Boolean,
) {
    if (logo != null) {
        val ctx = LocalContext.current
        var dark by remember(logo) { mutableStateOf(darkLogo[logo] ?: false) }
        val req = remember(logo) {
            ImageRequest.Builder(ctx).data(logo).allowHardware(false)
                .listener(onSuccess = { _, r ->
                    if (darkLogo[logo] == null) {
                        val bmp = (r.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                        val d = bmp != null && logoIsDark(bmp)
                        darkLogo[logo] = d
                        dark = d
                    }
                }).build()
        }
        AsyncImage(
            model = req,
            contentDescription = name,
            contentScale = ContentScale.Fit,
            colorFilter = if (mono || dark) androidx.compose.ui.graphics.ColorFilter.tint(Color.White) else null,
            alignment = if (center) Alignment.Center else Alignment.CenterStart,
            modifier = modifier.height(maxHeight).androidxWidthIn(maxWidth),
        )
    } else {
        // No artwork: set the name in Amiri (Arabic) / Cormorant (Latin), like a film's title card.
        val arabic = name.any { it in '\u0600'..'\u06FF' }
        Text(
            name,
            modifier = modifier,
            style = style.copy(
                fontFamily = if (arabic) Amiri else Cormorant,
                fontWeight = if (arabic) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = style.fontSize * (if (arabic) 1.08f else 1.15f),
                lineHeight = style.fontSize * (if (arabic) 1.5f else 1.2f),
                shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 18f),
            ),
            textAlign = if (center) TextAlign.Center else TextAlign.Start,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Modifier.androidxWidthIn(max: Dp) = this.then(Modifier.widthIn(max = max).fillMaxWidth())

/**
 * A slow push-in on artwork when it appears — once, then still. (It used to breathe forever,
 * which redrew a full-screen picture every frame and made scrolling heavy on modest devices.)
 * Off entirely on low-memory devices.
 */
@Composable
fun Modifier.kenBurns(): Modifier {
    if (LocalIsTv.current) return this // a 20s full-screen scale redraws every frame on a weak TV
    val ctx = LocalContext.current
    val light = remember {
        val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        am.isLowRamDevice || mi.totalMem < 3_500_000_000L
    }
    if (light) return this
    val s = remember { androidx.compose.animation.core.Animatable(1f) }
    androidx.compose.runtime.LaunchedEffect(Unit) { s.animateTo(1.06f, tween(20000, easing = androidx.compose.animation.core.LinearEasing)) }
    return this.graphicsLayer {
        scaleX = s.value
        scaleY = s.value
    }
}

/** A deep tint taken from the artwork, used to colour the page around it. */
@Composable
fun rememberAmbient(url: String?): Color {
    val ctx = LocalContext.current
    val tv = LocalIsTv.current
    var c by remember(url) { mutableStateOf(C.Ink950) }
    androidx.compose.runtime.LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        // TV: the palette is fetched/read only for a title the remote rests on —
        // rapid focus moves cancel this before any bitmap or Palette work happens.
        if (tv) kotlinx.coroutines.delay(900)
        val req = ImageRequest.Builder(ctx).data(url.replace("/w1280/", "/w300/").replace("/w780/", "/w300/"))
            .allowHardware(false).size(200).build()
        val r = coil.Coil.imageLoader(ctx).execute(req)
        val bmp = (r.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        // (reading the picture's colours is real work: off the screen's thread)
        val p = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { androidx.palette.graphics.Palette.from(bmp).generate() }
        val sw = p.darkMutedSwatch ?: p.mutedSwatch ?: p.darkVibrantSwatch ?: return@LaunchedEffect
        // Keep it dark and quiet: mix the colour heavily with ink.
        val base = Color(sw.rgb)
        c = Color(
            red = base.red * 0.35f + C.Ink950.red * 0.65f,
            green = base.green * 0.35f + C.Ink950.green * 0.65f,
            blue = base.blue * 0.35f + C.Ink950.blue * 0.65f,
        )
    }
    val animated by androidx.compose.animation.animateColorAsState(c, tween(if (tv) 250 else 700), label = "amb")
    return animated
}

/** "Browse by genre": picture tiles, one per mood. */
@Composable
fun GenreRow(genres: List<com.fivebroz.android.data.GenreTile>, gutter: Dp, onGenre: (com.fivebroz.android.data.GenreTile) -> Unit) {
    if (genres.isEmpty()) return
    val tv = LocalIsTv.current
    if (Prefs.profileKids) return KidsGenreRow(genres, gutter, onGenre)
    val w = if (tv) 230.dp else 168.dp
    Column(Modifier.fillMaxWidth().padding(bottom = if (tv) TvLayer.rowPadV else 22.dp)) {
        SectionTitle("تصفّح حسب النوع", Modifier.padding(horizontal = gutter, vertical = 6.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = gutter, vertical = if (tv) TvLayer.rowPadV else 10.dp), horizontalArrangement = Arrangement.spacedBy(if (tv) TvLayer.cardGap else 10.dp)) {
            items(genres.size) { i ->
                val g = genres[i]
                Focusable({ onGenre(g) }, Modifier.width(w).aspectRatio(16f / 9f), RoundedCornerShape(12.dp)) {
                    Box(Modifier.fillMaxSize().background(C.Ink800)) {
                        Img(g.image, Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.15f), 1f to Color.Black.copy(alpha = 0.75f))))
                        Text(g.name, Modifier.align(Alignment.BottomStart).padding(12.dp), style = MaterialTheme.typography.titleMedium, color = C.Paper)
                    }
                }
            }
        }
    }
}

private val KidColors = listOf(
    listOf(Color(0xFFFF8A65), Color(0xFFFF5E8A)),
    listOf(Color(0xFF4FC3F7), Color(0xFF7C4DFF)),
    listOf(Color(0xFFFFD54F), Color(0xFFFF9800)),
    listOf(Color(0xFF81C784), Color(0xFF26A69A)),
    listOf(Color(0xFFBA68C8), Color(0xFFF06292)),
)

/** Kids' world: big, round, bright tiles with the picture in a bubble. */
@Composable
private fun KidsGenreRow(genres: List<com.fivebroz.android.data.GenreTile>, gutter: Dp, onGenre: (com.fivebroz.android.data.GenreTile) -> Unit) {
    val tv = LocalIsTv.current
    val w = if (tv) 190.dp else 136.dp
    Column(Modifier.fillMaxWidth().padding(bottom = if (tv) TvLayer.rowPadV else 22.dp)) {
        Text("عالم الصغار ✨", Modifier.padding(horizontal = gutter, vertical = 6.dp), fontFamily = Amiri, fontSize = 24.sp, color = C.Paper)
        LazyRow(contentPadding = PaddingValues(horizontal = gutter, vertical = if (tv) TvLayer.rowPadV else 10.dp), horizontalArrangement = Arrangement.spacedBy(if (tv) TvLayer.cardGap else 12.dp)) {
            items(genres.size) { i ->
                val g = genres[i]
                Focusable({ onGenre(g) }, Modifier.width(w).aspectRatio(1f), RoundedCornerShape(28.dp), lift = 1.1f) {
                    Box(Modifier.fillMaxSize().background(Brush.linearGradient(KidColors[i % KidColors.size])), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Img(g.image, Modifier.size(w * 0.5f).clip(androidx.compose.foundation.shape.CircleShape).border(3.dp, Color.White, androidx.compose.foundation.shape.CircleShape))
                            VSpace(8.dp)
                            Text(g.name, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** A hint shown once ("hold for 2×"), dismissed with a tap. */
@Composable
fun OneTimeTip(key: String, text: String, modifier: Modifier = Modifier) {
    var show by remember { mutableStateOf(!Prefs.tipSeen(key)) }
    if (!show) return
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(9000)
        Prefs.setTipSeen(key)
        show = false
    }
    Focusable(
        { Prefs.setTipSeen(key); show = false },
        // A hint that hides itself must never hold remote focus.
        modifier.then(if (LocalIsTv.current) Modifier.focusProperties { canFocus = false } else Modifier),
        RoundedCornerShape(14.dp), lift = 1f, ring = false,
    ) {
        Row(
            Modifier.background(C.Paper).padding(horizontal = 14.dp, vertical = 10.dp).widthIn(max = 340.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Ic(Icons.Info, 18.dp, C.Ink950)
            Text(text, color = C.Ink950, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
            Text("حسناً", color = C.Ink950, style = MaterialTheme.typography.labelLarge)
        }
    }
}


// ---------- the premium layer: grain, blur-up artwork, glass ----------

/** A fine film grain. Drawn over gradients it also breaks up the colour steps (banding) TVs show. */
private val grainBitmap: androidx.compose.ui.graphics.ImageBitmap by lazy {
    val n = 96
    val r = java.util.Random(7)
    val px = IntArray(n * n) { val v = 96 + r.nextInt(128); (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
    android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}
private val grainBrush by lazy {
    androidx.compose.ui.graphics.ShaderBrush(
        androidx.compose.ui.graphics.ImageShader(grainBitmap, androidx.compose.ui.graphics.TileMode.Repeated, androidx.compose.ui.graphics.TileMode.Repeated),
    )
}
fun Modifier.grain(alpha: Float = 0.045f): Modifier = this.drawWithContent {
    drawContent()
    drawRect(grainBrush, alpha = alpha, blendMode = androidx.compose.ui.graphics.BlendMode.Overlay)
}

private val sizeRx = Regex("/t/p/(w\\d+|original)/")

/**
 * Big artwork that never pops in from grey: a tiny copy shows at once (soft, like a blur), the
 * sharp one fades over it. `zoom` adds the slow 20-second push-in.
 */
@Composable
fun Backdrop(url: String?, modifier: Modifier = Modifier, zoom: Boolean = false, blurUp: Boolean = true, sharp: String = "w1280") {
    if (url == null) { Box(modifier.background(C.Ink800)); return }
    val big = url.replace(sizeRx, "/t/p/$sharp/")
    Box(modifier.then(if (zoom) Modifier.kenBurns() else Modifier)) {
        if (blurUp) Img(url.replace(sizeRx, "/t/p/w300/"), Modifier.fillMaxSize(), fade = false)
        // TV: no full-screen image crossfade either; the sharp picture just lands
        Img(big, Modifier.fillMaxSize(), fade = !LocalIsTv.current)
    }
}

/** Frosted surface for menus, chips and secondary buttons. */
fun Modifier.glass(shape: Shape, strength: Float = 1f): Modifier = this
    .background(Color(0xFF2A2A2E).copy(alpha = 0.55f * strength), shape)
    .background(Color.White.copy(alpha = 0.07f * strength), shape)
    .border(0.6.dp, Color.White.copy(alpha = 0.12f * strength), shape)

/** "يخلص الساعة 11:42 م": when the film ends if it starts (or resumes) now. */
fun endsAtText(runtime: String?, progress: Float = 0f, series: Boolean = false): String? {
    val mins = runtime?.filter { it.isDigit() }?.toIntOrNull()?.takeIf { it in 5..400 } ?: return null
    val left = (mins * (1f - progress.coerceIn(0f, 0.98f))).toLong()
    val t = java.time.LocalTime.now().plusMinutes(left)
    val h = (t.hour % 12).let { if (it == 0) 12 else it }
    val ampm = if (t.hour < 12) "ص" else "م"
    return (if (series) "الحلقة تخلص" else "يخلص") + " الساعة " + "%d:%02d %s".format(java.util.Locale.US, h, t.minute, ampm)
}

/**
 * A time the way a person says it: «الآن»، «قبل ساعة»، «أمس»، «قبل يومين»،
 * «الأسبوع الماضي» — never a bare clock or date where a relative word reads better.
 */
fun humanWhen(atMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val mins = ((nowMs - atMs) / 60_000L).coerceAtLeast(0)
    if (mins < 1) return "الآن"
    if (mins < 60) return "قبل " + when (mins) {
        1L -> "دقيقة"; 2L -> "دقيقتين"; in 3L..10L -> "$mins دقائق"; else -> "$mins دقيقة"
    }
    val dayMs = 86_400_000L
    fun startOfDay(t: Long): Long {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = t }
        c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0)
        c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }
    val days = ((startOfDay(nowMs) - startOfDay(atMs)) / dayMs).toInt()
    if (days <= 0) {
        val h = mins / 60
        return "اليوم، قبل " + when (h) {
            1L -> "ساعة"; 2L -> "ساعتين"; in 3L..10L -> "$h ساعات"; else -> "$h ساعة"
        }
    }
    return when {
        days == 1 -> "أمس"
        days == 2 -> "قبل يومين"
        days in 3..6 -> "قبل $days أيام"
        days in 7..13 -> "الأسبوع الماضي"
        days in 14..20 -> "قبل أسبوعين"
        days in 21..29 -> "قبل ${days / 7} أسابيع"
        days in 30..59 -> "الشهر الماضي"
        else -> {
            val fmt = java.text.SimpleDateFormat("d MMMM", java.util.Locale("ar"))
            fmt.format(java.util.Date(atMs))
        }
    }
}

/** The card or button pressed last, on screen: the player grows out of it when it opens. */
object LaunchFrom {
    @Volatile private var rect: android.graphics.Rect? = null
    @Volatile private var at = 0L

    fun mark(c: androidx.compose.ui.layout.LayoutCoordinates?) {
        val b = runCatching { if (c != null && c.isAttached) c.boundsInWindow() else null }.getOrNull() ?: return
        rect = android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
        at = System.currentTimeMillis()
    }

    /** The pressed rect if the press was just now (a player opened straight from it), once. */
    fun take(): android.graphics.Rect? {
        val r = rect.takeIf { System.currentTimeMillis() - at < 3000 }
        rect = null
        return r?.takeIf { it.width() > 0 && it.height() > 0 }
    }
}

/**
 * Would the logo sink into a dark page? Very dark lettering, or one flat mid-dark colour (a
 * slate-blue wordmark). Logos with highlights and shading (chrome, fire) stay as they are.
 */
private fun logoIsDark(b: android.graphics.Bitmap): Boolean {
    val step = maxOf(1, maxOf(b.width, b.height) / 120)
    var sum = 0.0
    var sq = 0.0
    var n = 0
    var y = 0
    while (y < b.height) {
        var x = 0
        while (x < b.width) {
            val c = b.getPixel(x, y)
            if ((c ushr 24) > 160) {
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val bl = c and 255
                val l = (0.2126 * r + 0.7152 * g + 0.0722 * bl) / 255.0
                sum += l
                sq += l * l
                n++
            }
            x += step
        }
        y += step
    }
    if (n <= 20) return false
    val mean = sum / n
    val sd = kotlin.math.sqrt((sq / n - mean * mean).coerceAtLeast(0.0))
    return mean < 0.3 || (mean < 0.6 && sd < 0.05)
}

/** A soft edge on a sideways-scrolling row wherever there is more to see (so a cut-off chip reads as "more"). */
fun Modifier.scrollFade(scroll: androidx.compose.foundation.ScrollState, fade: androidx.compose.ui.unit.Dp = 36.dp): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val f = fade.toPx()
        // RTL: the row starts on the right, so "forward" is to the left
        if (scroll.canScrollForward) drawRect(
            Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = f),
            size = androidx.compose.ui.geometry.Size(f, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
        if (scroll.canScrollBackward) drawRect(
            Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = size.width - f, endX = size.width),
            topLeft = androidx.compose.ui.geometry.Offset(size.width - f, 0f),
            size = androidx.compose.ui.geometry.Size(f, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }

/**
 * For a menu that a held OK opens: that same press (its auto-repeats while still held, and its
 * release) must not pick anything in it — only a fresh press does. Without this the menu's first
 * line («عرض التفاصيل») was chosen by the long press itself.
 */
@Composable
fun Modifier.freshOkOnly(): Modifier {
    val fresh = remember { booleanArrayOf(false) }
    return this.onPreviewKeyEvent { e ->
        val k = e.nativeKeyEvent.keyCode
        val ok = k == android.view.KeyEvent.KEYCODE_DPAD_CENTER || k == android.view.KeyEvent.KEYCODE_ENTER || k == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
        when {
            !ok -> false
            e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 -> { fresh[0] = true; false }
            e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown -> !fresh[0] // a held key's repeats: ignored until a fresh press
            else -> !fresh[0] // a release with no fresh press in here: the long press that opened the menu
        }
    }
}

/** A subtitle language's name, as people say it (the common ones), else its code. */
fun langName(code: String): String = when (code.lowercase()) {
    "ara", "ar" -> "العربية"; "eng", "en" -> "الإنجليزية"; "fre", "fra", "fr" -> "الفرنسية"; "spa", "es" -> "الإسبانية"
    "ger", "deu", "de" -> "الألمانية"; "ita", "it" -> "الإيطالية"; "por", "pt" -> "البرتغالية"; "pob" -> "البرتغالية (البرازيل)"
    "tur", "tr" -> "التركية"; "rus", "ru" -> "الروسية"; "per", "fas", "fa" -> "الفارسية"; "urd", "ur" -> "الأردية"
    "hin", "hi" -> "الهندية"; "jpn", "ja" -> "اليابانية"; "kor", "ko" -> "الكورية"; "chi", "zho", "zh" -> "الصينية"
    "ind", "id" -> "الإندونيسية"; "may", "msa", "ms" -> "الماليزية"; "dut", "nld", "nl" -> "الهولندية"
    "ell", "gre", "el" -> "اليونانية"; "slv", "sl" -> "السلوفينية"; "nor", "no", "nb" -> "النرويجية"; "fin", "fi" -> "الفنلندية"
    "dan", "da" -> "الدنماركية"; "swe", "sv" -> "السويدية"; "pol", "pl" -> "البولندية"; "heb", "he" -> "العبرية"
    "cze", "ces", "cs" -> "التشيكية"; "hun", "hu" -> "المجرية"; "rum", "ron", "ro" -> "الرومانية"; "bul", "bg" -> "البلغارية"
    "hrv", "hr" -> "الكرواتية"; "srp", "sr" -> "الصربية"; "vie", "vi" -> "الفيتنامية"; "tha", "th" -> "التايلاندية"; "ukr", "uk" -> "الأوكرانية"
    else -> code.uppercase()
}
