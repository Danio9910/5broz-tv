package com.fivebroz.android.player

import com.fivebroz.android.ui.glass
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.fivebroz.android.ui.C
import com.fivebroz.android.ui.Focusable
import com.fivebroz.android.ui.VSpace

/** Observable state of the player screen, owned by PlayerActivity. */
class PlayerUi {
    /** Steps the subtitle panel back one level; false when it's already at the top. */
    var subsBack: (() -> Boolean)? = null
    /** How much of the screen's right side the subtitle panel takes (0 when it's along the bottom). */
    var subsPanelPx = 0
    /** How much of the bottom a window takes on a phone held upright (the film moves up above it). */
    var bottomPanelPx = 0
    var visible by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var buffering by mutableStateOf(true)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    var buffered by mutableLongStateOf(0L)
    var flash by mutableStateOf<String?>(null)
    /** A small, quiet line in the corner (things done for you, not asking anything). */
    var note by mutableStateOf<String?>(null)
    /** The subtitle language set in Settings isn't there for this video (a few seconds, with «غيّر»). */
    var subNotice by mutableStateOf<String?>(null)
    var subsOpen by mutableStateOf(false)
    /** Picking the line being said, to fix the subtitle timing by ear. */
    var syncOpen by mutableStateOf(false)
    var audioOpen by mutableStateOf(false)
    var speedOpen by mutableStateOf(false)
    var speed by mutableFloatStateOf(1f)
    var inPip by mutableStateOf(false)
    /** Zoomed to fill the screen (pinch out) instead of letterboxed. */
    var fill by mutableStateOf(false)
    var showSkipIntro by mutableStateOf(false)
    var skipLabel by mutableStateOf("تخطي المقدمة")
    /** "1080p · H.264 · 5.1" for what's playing. */
    var badges by mutableStateOf<String?>(null)
    var nightMode by mutableStateOf(false)
    var held2x by mutableStateOf(false)
    var moreOpen by mutableStateOf(false)
    var episodesOpen by mutableStateOf(false)
    /** Intro / credits stretches on the timeline, as fractions of the film. */
    var marks by mutableStateOf<List<Pair<Float, Float>>>(emptyList())
    /** Brightness / volume swipe feedback: which one, and level 0..1. */
    var gesture by mutableStateOf<Pair<androidx.compose.ui.graphics.vector.ImageVector, Float>?>(null)
    var chatOpen by mutableStateOf(false)
    var partyCode by mutableStateOf("")
    var bubble by mutableStateOf<String?>(null)
    val messages = androidx.compose.runtime.mutableStateListOf<com.fivebroz.android.data.PartyMessage>()
    /** Emoji reactions floating up the screen in a watch party (id to emoji). */
    val floaters = androidx.compose.runtime.mutableStateListOf<Pair<Long, String>>()
    /** TVs to choose from when more than one is on. */
    var tvChoices by mutableStateOf<List<com.fivebroz.android.data.Device>>(emptyList())
    /** The title's own wordmark, shown above the timeline like Apple TV. */
    var logo by mutableStateOf<String?>(null)
    /** the title's picture, for the progress line's colour */
    var art by mutableStateOf<String?>(null)
    /** The sheet under the controls: 0 scenes, 1 in this scene, 2 about; null closed. */
    var tabsOpen by mutableStateOf<Int?>(null)
    /** Who is in the paused frame (null: not looked yet). */
    var sceneCast by mutableStateOf<List<SceneActor>?>(null)
    var sceneBusy by mutableStateOf(false)
    var overview by mutableStateOf<String?>(null)
    var info by mutableStateOf<List<String>>(emptyList())
    var thumbs: Thumbs? = null
    var lastPoke = 0L
}

data class SubOption(val label: String, val selected: Boolean, val select: () -> Unit)

/** One subtitle file to choose: what it is, and the little facts shown beside it. */
data class SubFile(
    val key: String,
    val label: String,
    val tags: List<String>,
    val url: String? = null,
    val userId: String? = null,
    val translate: Boolean = false,
)

/** A language and its files, best first. */
data class SubLang(val code: String, val name: String, val files: List<SubFile>)

interface PlayerActions {
    fun togglePlay()
    fun seekTo(ms: Long)
    fun seekBy(sec: Int)
    fun back()
    fun poke()
    fun subtitleOptions(): List<SubOption>
    fun subtitleCatalog(): List<SubLang> = emptyList()
    val subFont: String get() = "plex"
    fun setSubFont(slug: String) {}
    val pauseWhilePicking: Boolean get() = false
    fun setPauseWhilePicking(on: Boolean) {}
    fun panelOpened(open: Boolean) {}
    val subChoice: String? get() = null
    val secondChoice: String? get() = null
    fun chooseSubtitle(f: SubFile?) {}
    fun chooseSecond(f: SubFile?) {}
    fun addSubtitleFile() {}
    fun allLines(): Pair<List<SubClock.Pick>, Int> = emptyList<SubClock.Pick>() to -1
    fun audioOptions(): List<SubOption>
    fun setSubtitleSize(scale: Float)
    val subtitleOffset: Float
    fun shiftSubtitles(deltaSec: Float)
    fun resetSubtitleDelay()
    /** Lines around now (and which is current), for picking by ear. */
    fun syncLines(): Pair<List<SubClock.Pick>, Int>
    /** "This is the line being said now": line the subtitles up with it. */
    fun pickLine(startMs: Long)
    /** "ضبطها عدنان ✓", "مطابقة لهالنسخة ✓"… or null. */
    fun subtitleStatus(): String?
    fun applySubStyle()
    val secondLanguage: Boolean
    fun setSecondLanguage(on: Boolean)
    fun otherSource()
    val hasNextEpisode: Boolean
    fun nextEpisode()
    val inParty: Boolean
    val partyIsHost: Boolean
    fun startParty()
    fun sendChat(text: String)
    fun setSpeed(speed: Float)
    fun skipIntro()
    fun setFill(fill: Boolean)
    val canPip: Boolean
    fun enterPip()
    /** Swipe on the left/right half: brightness / volume. Returns the new level 0..1. */
    fun adjustBrightness(delta: Float): Float
    fun adjustVolume(delta: Float): Float
    fun hold2x(on: Boolean)
    fun setNightMode(on: Boolean)
    fun openExternal()
    /** Episodes of this series (empty for films), for the in-player picker. */
    val episodes: List<com.fivebroz.android.data.Episode>
    val currentVideoId: String
    fun playEpisode(e: com.fivebroz.android.data.Episode)
    /** A still of this moment with the subtitle line on it, to send to the family. */
    fun shareScene()
    /** Hand the film over to a TV in the house, at this second. */
    fun continueOnTv(to: com.fivebroz.android.data.Device? = null)
    /** Find the cast in the paused frame (fills ui.sceneCast). */
    fun lookInScene()
    /** Spacing of the scenes strip for a film this long. */
    fun sceneStep(durationMs: Long): Long
}

private fun fmt(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0)
    val h = t / 3600
    val m = (t % 3600) / 60
    val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * Custom transport: big centre play/pause with ±10s, a gold scrubber,
 * subtitle and source shortcuts. Tap / double-tap on touch, D-pad on TV.
 */
@Composable
fun PlayerControls(ui: PlayerUi, title: String, isTv: Boolean, a: PlayerActions) {
    Box(
        Modifier
            .fillMaxSize()
            .then(
                if (isTv) Modifier else Modifier.playerGestures(ui, a).pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            ui.visible = !ui.visible
                            a.poke()
                        },
                        onDoubleTap = { o ->
                            // Physical sides: left goes back, right goes forward.
                            if (o.x < size.width / 2f) a.seekBy(-10) else a.seekBy(10)
                        },
                        // Hold anywhere: 2× while the finger stays down (like Nuvio / YouTube).
                        onLongPress = { a.hold2x(true) },
                        onPress = {
                            tryAwaitRelease()
                            if (ui.held2x) a.hold2x(false)
                        },
                    )
                },
            ),
    ) {
        // Buffering spinner even while controls are hidden.
        // only for a real wait: a short hiccup doesn't put a wheel over the film
        var longWait by remember { mutableStateOf(false) }
        LaunchedEffect(ui.buffering) { longWait = false; if (ui.buffering) { kotlinx.coroutines.delay(700); longWait = true } }
        if (ui.buffering && longWait && !ui.visible) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(40.dp), color = C.Paper.copy(alpha = 0.85f), strokeWidth = 2.dp)
        }
        AnimatedVisibility(
            ui.note != null,
            Modifier.align(Alignment.TopEnd).padding(top = 22.dp, end = 26.dp),
            enter = fadeIn(tween(220)), exit = fadeOut(tween(400)),
        ) {
            Row(
                Modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.fivebroz.android.ui.Ic(com.fivebroz.android.ui.Icons.Check, 14.dp, C.Gold)
                Text(ui.note ?: "", color = C.Paper.copy(alpha = 0.9f), style = MaterialTheme.typography.labelMedium)
            }
        }
        AnimatedVisibility(
            ui.subNotice != null,
            Modifier.align(Alignment.TopCenter).padding(top = if (isTv) 40.dp else 24.dp, start = 16.dp, end = 16.dp),
            enter = fadeIn(tween(220)), exit = fadeOut(tween(400)),
        ) {
            val tv = isTv
            Row(
                Modifier.background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(50))
                    .padding(start = 18.dp, end = if (tv) 18.dp else 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                com.fivebroz.android.ui.Ic(com.fivebroz.android.ui.Icons.Subtitles, if (tv) 22.dp else 16.dp, C.Paper.copy(alpha = 0.85f))
                Text(ui.subNotice ?: "", color = C.Paper, style = if (tv) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge)
                if (!tv) Text(
                    "غيّر",
                    Modifier.clip(RoundedCornerShape(50)).clickable { ui.subNotice = null; ui.subsOpen = true }
                        .background(C.Paper.copy(alpha = 0.14f)).padding(horizontal = 14.dp, vertical = 7.dp),
                    color = C.Paper, style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        ui.flash?.let { f ->
            Text(
                f,
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50)).padding(horizontal = 22.dp, vertical = 10.dp),
                color = C.Paper,
                style = MaterialTheme.typography.titleLarge,
            )
        }

        ui.gesture?.let { (icon, level) -> GestureHud(icon, level) }
        if (!isTv && ui.visible) {
            com.fivebroz.android.ui.OneTimeTip("hold2x", "اضغط مطوّلاً على الفيديو لتسريعه 2×، واسحب يميناً أو يساراً للصوت والإضاءة.", Modifier.align(Alignment.TopCenter).padding(top = 76.dp))
        }
        if (ui.held2x) {
            Text(
                "2× ▶▶",
                Modifier.align(Alignment.TopCenter).padding(top = 36.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 8.dp),
                color = C.Paper,
                style = MaterialTheme.typography.labelLarge,
            )
        }

        AnimatedVisibility(ui.visible, enter = fadeIn(tween(160)), exit = fadeOut(tween(220))) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.75f),
                            0.25f to Color.Transparent,
                            0.6f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.85f),
                        ),
                    ),
                )
                // Top: back (and on phones, fill / picture-in-picture). The title lives at the bottom.
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = if (isTv) 48.dp else 28.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isTv) {
                        Focusable(a::back, shape = CircleShape, lift = 1.08f, ring = false) { f ->
                            Box(Modifier.size(42.dp).background(if (f) C.Paper else Color(0x99282830), CircleShape), contentAlignment = Alignment.Center) {
                                com.fivebroz.android.ui.Ic(com.fivebroz.android.ui.Icons.Back, 22.dp, if (f) C.Ink950 else C.Paper)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (isTv) {
                        Text(clockNow(), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.titleMedium)
                    } else {
                        TopIcon(com.fivebroz.android.ui.Icons.Expand, ui.fill) { a.setFill(!ui.fill) }
                        if (a.canPip) {
                            Spacer(Modifier.width(6.dp))
                            TopIcon(com.fivebroz.android.ui.Icons.Pip, false) { a.enterPip() }
                        }
                    }
                }

                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    val scrubFr = remember { FocusRequester() }
                    LaunchedEffect(Unit) { if (isTv) runCatching { scrubFr.requestFocus() } }
                    // Touch screens keep big centre buttons; on TV the remote's OK and arrows do it.
                    if (!isTv) {
                        Row(
                            Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy(56.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RoundButton(com.fivebroz.android.ui.Icons.Rewind, "10", 56.dp) { a.seekBy(-10) }
                            if (ui.buffering) {
                                Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(52.dp), color = C.Paper, strokeWidth = 2.dp)
                                }
                            } else {
                                RoundButton(if (ui.playing) com.fivebroz.android.ui.Icons.Pause else com.fivebroz.android.ui.Icons.Play, null, 76.dp, big = true) { a.togglePlay() }
                            }
                            RoundButton(com.fivebroz.android.ui.Icons.Forward, "10", 56.dp) { a.seekBy(10) }
                        }
                    } else if (ui.buffering) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center).size(52.dp), color = C.Paper, strokeWidth = 2.dp)
                    }

                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = if (isTv) 48.dp else 28.dp, vertical = if (isTv) 30.dp else 16.dp)) {
                        // The title's wordmark and the time in plain words (Apple TV: title above the timeline).
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Column(Modifier.fillMaxWidth()) {
                                com.fivebroz.android.ui.TitleArt(title, ui.logo, if (isTv) 70.dp else 40.dp, if (isTv) 320.dp else 190.dp, MaterialTheme.typography.titleLarge)
                                VSpace(if (isTv) 10.dp else 6.dp)
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(leftInWords(ui.duration - ui.position), color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.labelLarge)
                                    endsAt(ui.duration - ui.position)?.let { Text(it, color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelLarge) }
                                    ui.badges?.let { Text(it, color = Color.White.copy(alpha = 0.4f), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
                                }
                            }
                        }
                        VSpace(if (isTv) 12.dp else 8.dp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Subtitles and audio: two quiet circles at the end of the timeline.
                            CircleIcon(com.fivebroz.android.ui.Icons.Subtitles, "الترجمة") { ui.subsOpen = true }
                            Spacer(Modifier.width(10.dp))
                            CircleIcon(com.fivebroz.android.ui.Icons.Audio, "الصوت") { ui.audioOpen = true }
                            Spacer(Modifier.width(16.dp))
                            Box(Modifier.weight(1f)) { Scrubber(ui, a, scrubFr, isTv) }
                        }
                        VSpace(if (isTv) 12.dp else 8.dp)
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (a.episodes.isNotEmpty() && !a.inParty) Pill("الحلقات") { ui.episodesOpen = true }
                                if (a.hasNextEpisode && (!a.inParty || a.partyIsHost)) Pill("الحلقة التالية") { a.nextEpisode() }
                                if (!a.inParty) Pill(if (ui.speed == 1f) "السرعة" else speedLabel(ui.speed)) { ui.speedOpen = true }
                                if (!isTv) Pill("المشاهد") { ui.tabsOpen = 0 }
                                Pill("المزيد") { ui.moreOpen = true }
                            }
                        }
                        // TV: the tabs peek under everything; down on the remote reaches them
                        if (isTv) {
                            VSpace(6.dp)
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                    TABS.forEachIndexed { i, t ->
                                        Focusable({ ui.tabsOpen = i }, shape = RoundedCornerShape(50), lift = 1.04f, ring = false) { f ->
                                            Text(
                                                t,
                                                Modifier.background(if (f) Color.White else Color.Transparent, RoundedCornerShape(50)).padding(horizontal = 18.dp, vertical = 6.dp),
                                                color = if (f) Color.Black else Color.White.copy(alpha = 0.5f),
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        ui.bubble?.let { b ->
            if (!ui.chatOpen) {
                Text(
                    b,
                    Modifier.align(Alignment.BottomStart).padding(24.dp).widthIn(max = 420.dp)
                        .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                    color = C.Paper,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                )
            }
        }
        // Paused: who is in this frame, quietly at the side (Prime's X-Ray, from the faces).
        val calm = ui.visible && !ui.playing && !ui.buffering && ui.tabsOpen == null && !ui.subsOpen && !ui.audioOpen &&
            !ui.speedOpen && !ui.moreOpen && !ui.episodesOpen && !ui.chatOpen && !ui.syncOpen
        LaunchedEffect(calm) { if (calm) { kotlinx.coroutines.delay(1200); a.lookInScene() } }
        AnimatedVisibility(
            calm && !ui.sceneCast.isNullOrEmpty(),
            Modifier.align(Alignment.TopEnd).padding(top = if (isTv) 84.dp else 76.dp, end = if (isTv) 52.dp else 28.dp),
            enter = fadeIn(tween(500)),
            exit = fadeOut(tween(200)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("في هالمشهد", color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.labelLarge)
                ui.sceneCast.orEmpty().take(4).forEach { p -> ActorRow(p, if (isTv) 52.dp else 40.dp) }
            }
        }
        if (ui.tabsOpen != null) TabsSheet(ui, a, isTv)
        PanelType {
            Box(Modifier.fillMaxSize()) {
                if (ui.subsOpen) SubtitlePanel(ui, a, isTv)
                if (ui.syncOpen) SyncByEar(ui, a, isTv)
                if (ui.audioOpen) AudioPanel(ui, a)
                if (ui.speedOpen) SpeedPanel(ui, a)
                if (ui.moreOpen) MorePanel(ui, a, isTv)
                if (ui.episodesOpen) EpisodesPanel(ui, a)
            }
        }
        // Above the controls so it stays reachable; on TV the OK key takes it while controls are hidden.
        if (ui.showSkipIntro && !ui.subsOpen && !ui.audioOpen && !ui.speedOpen && !ui.chatOpen) {
            Box(Modifier.align(Alignment.BottomStart).padding(start = 28.dp, bottom = if (ui.visible) 118.dp else 40.dp)) {
                Focusable({ a.skipIntro() }, shape = RoundedCornerShape(10.dp), lift = 1.05f, ring = false) { f ->
                    Row(
                        Modifier.background(if (f || isTv) C.Paper else Color.Black.copy(alpha = 0.6f))
                            .border(1.dp, C.Paper.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val fg = if (f || isTv) C.Ink950 else C.Paper
                        Text(ui.skipLabel, color = fg, style = MaterialTheme.typography.labelLarge)
                        com.fivebroz.android.ui.Ic(com.fivebroz.android.ui.Icons.SkipIntro, 16.dp, fg)
                    }
                }
            }
        }
        // Watch party: tap an emoji, everyone in the room sees it float up.
        if (ui.partyCode.isNotEmpty() && ui.visible && !ui.chatOpen && !ui.subsOpen && !ui.moreOpen) {
            Row(
                Modifier.align(Alignment.CenterEnd).padding(end = 14.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(50)).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                androidx.compose.foundation.layout.Column {
                    REACTIONS.forEach { e ->
                        Focusable({ a.sendChat(e) }, shape = androidx.compose.foundation.shape.CircleShape, lift = 1.2f, ring = false) {
                            Text(e, Modifier.padding(7.dp), fontSize = 22.sp)
                        }
                    }
                }
            }
        }
        ui.floaters.forEach { (id, e) -> androidx.compose.runtime.key(id) { Floater(id, e) { ui.floaters.removeAll { it.first == id } } } }
        if (ui.chatOpen) PanelType { Box(Modifier.fillMaxSize()) { ChatPanel(ui, a) } }
        if (ui.tvChoices.isNotEmpty()) TvChoicePanel(ui, a)
    }
}

/**
 * The glass every player window is made of: dark enough that its words read over a bright
 * scene, see-through enough that the film is still there behind it.
 */
fun Modifier.pane(shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(20.dp)): Modifier = this
    .clip(shape)
    .background(Color(0xFF141519).copy(alpha = 0.74f), shape)
    .background(Color.White.copy(alpha = 0.04f), shape)
    .border(0.6.dp, Color.White.copy(alpha = 0.2f), shape)

/**
 * Where a window with a list sits: a narrow column on the right (TV, tablet, a phone held
 * sideways) or the lower part of the screen (a phone held upright). The film stays in view; on
 * the TV it steps aside to make room, on a phone the lines move beside the column.
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.sideSlot(ui: PlayerUi, wide: Boolean = false): Modifier {
    val isTv = com.fivebroz.android.ui.LocalIsTv.current
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    // (landscape detection is done inline below; [wide] is the caller's panel-kind flag)
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.roundToPx() }
    // the controls step back while a window is open (their words would show through the glass),
    // and come back as they were when it closes
    androidx.compose.runtime.DisposableEffect(Unit) {
        val wasShowing = ui.visible
        ui.visible = false
        onDispose { ui.subsPanelPx = 0; ui.bottomPanelPx = 0; if (wasShowing) ui.visible = true }
    }
    return if (isTv || cfg.screenWidthDp > cfg.screenHeightDp) {
        // One size for every window (subtitles, episodes, more, chat): a compact card floating over
        // the film, inside the TV's safe area, as tall as what it holds. The film keeps its size.
        val w = if (isTv) PANEL_TV else (cfg.screenWidthDp * 0.27f).dp.coerceIn(230.dp, 268.dp)
        val edge = if (isTv) 36.dp else 12.dp
        val edgePx = with(androidx.compose.ui.platform.LocalDensity.current) { edge.roundToPx() }
        Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterRight)
            // physical right (an Arabic layout's "end" is the left)
            .absolutePadding(right = edge, top = if (isTv) 26.dp else 10.dp, bottom = if (isTv) 26.dp else 10.dp)
            .width(w)
            .heightIn(max = (cfg.screenHeightDp * if (isTv) 0.88f else 0.9f).dp)
            .onGloballyPositioned { ui.subsPanelPx = it.size.width + gap + edgePx }
            .pane()
            .pointerInput(Unit) { detectTapGestures { } }
    } else {
        // upright: the film goes to the top and the window takes the room under it, covering none of it
        val under = (cfg.screenHeightDp - cfg.screenWidthDp * 9f / 16f - 24f).coerceAtLeast(cfg.screenHeightDp * 0.3f).dp
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(under).padding(8.dp)
            .onGloballyPositioned { ui.subsPanelPx = 0; ui.bottomPanelPx = it.size.height + gap }
            .pane()
            .pointerInput(Unit) { detectTapGestures { } }
    }
}

/** Width of every player window on a TV (the film stays the point). */
val PANEL_TV = 270.dp

/**
 * The player's windows read a size smaller than the rest of the app: the window shrinks and
 * everything in it shrinks with it, so nothing is squeezed.
 */
@Composable
fun PanelType(content: @Composable () -> Unit) {
    val t = MaterialTheme.typography
    fun androidx.compose.ui.text.TextStyle.k(f: Float) = copy(fontSize = fontSize * f, lineHeight = if (lineHeight.isSp) lineHeight * f else lineHeight)
    val small = remember(t) {
        t.copy(
            titleLarge = t.titleLarge.k(0.82f), titleMedium = t.titleMedium.k(0.86f), titleSmall = t.titleSmall.k(0.88f),
            bodyLarge = t.bodyLarge.k(0.86f), bodyMedium = t.bodyMedium.k(0.88f), bodySmall = t.bodySmall.k(0.9f),
            labelLarge = t.labelLarge.k(0.88f), labelMedium = t.labelMedium.k(0.9f), labelSmall = t.labelSmall.k(0.92f),
        )
    }
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, typography = small, shapes = MaterialTheme.shapes, content = content)
}

/** A small floating card by the buttons, for a handful of choices (speed, sound). */
fun androidx.compose.foundation.layout.BoxScope.floatCard(): Modifier =
    Modifier.align(androidx.compose.ui.AbsoluteAlignment.BottomLeft).absolutePadding(left = 36.dp, bottom = 96.dp).widthIn(max = PANEL_TV)
        .heightIn(max = 240.dp).pane().pointerInput(Unit) { detectTapGestures { } }

@Composable
private fun TvChoicePanel(ui: PlayerUi, a: PlayerActions) {
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { ui.tvChoices = emptyList() } },
    ) {
        Column(
            Modifier.align(Alignment.Center).width(340.dp).pane().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("أي تلفزيون؟", style = MaterialTheme.typography.titleLarge)
            ui.tvChoices.forEach { d ->
                Focusable({ ui.tvChoices = emptyList(); a.continueOnTv(d) }, Modifier.fillMaxWidth(), RoundedCornerShape(10.dp), lift = 1.02f, ring = false) { f ->
                    Row(
                        Modifier.fillMaxWidth().background(if (f) C.Paper else C.Ink800).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        com.fivebroz.android.ui.Ic(com.fivebroz.android.ui.Icons.Tv, 20.dp, if (f) C.Ink950 else C.Paper)
                        Column {
                            Text(d.name, color = if (f) C.Ink950 else C.Paper, style = MaterialTheme.typography.bodyLarge)
                            d.profileName?.let { Text("مفتوح على ملف $it", color = if (f) C.Ink950 else C.Muted, style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
            }
        }
    }
}

val REACTIONS = listOf("❤️", "😂", "😮", "👏", "🔥", "😢")

@Composable
private fun androidx.compose.foundation.layout.BoxScope.Floater(id: Long, emoji: String, onDone: () -> Unit) {
    val t = remember { androidx.compose.animation.core.Animatable(0f) }
    val lane = remember { ((id % 5) - 2) * 18f }
    LaunchedEffect(Unit) {
        t.animateTo(1f, androidx.compose.animation.core.tween(2600, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
        onDone()
    }
    Text(
        emoji,
        Modifier.align(Alignment.BottomEnd).padding(end = 70.dp, bottom = 90.dp).graphicsLayer {
            val v = t.value
            translationY = -v * 520f * density / 2.6f
            translationX = (lane + kotlin.math.sin(v * 9f) * 14f) * density
            val sc = if (v < 0.15f) v / 0.15f * 1.3f else 1.3f - (v - 0.15f) * 0.35f
            scaleX = sc
            scaleY = sc
            alpha = if (v > 0.7f) (1f - v) / 0.3f else 1f
        },
        fontSize = 34.sp,
    )
}

@Composable
private fun TopIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, onClick: () -> Unit) {
    Focusable(onClick, shape = CircleShape, lift = 1.08f, ring = false) { f ->
        Box(
            Modifier.size(40.dp).background(if (f) C.Paper else if (on) Color.White.copy(alpha = 0.18f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { com.fivebroz.android.ui.Ic(icon, 20.dp, if (f) C.Ink950 else C.Paper) }
    }
}

fun speedLabel(s: Float): String =
    if (s == 1f) "عادية" else (if (s % 1f == 0f) "%.0f".format(java.util.Locale.US, s) else "%s".format(java.util.Locale.US, s.toString().trimEnd('0'))) + "×"

/**
 * Touch gestures beyond tap: vertical swipe on the left half = brightness,
 * right half = volume (physical sides), pinch = fill/fit.
 */
private fun Modifier.playerGestures(ui: PlayerUi, a: PlayerActions): Modifier = this
    .pointerInput(Unit) {
        // Pinch: two fingers apart = fill the screen, together = fit.
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var zoom = 1f
            do {
                val e = awaitPointerEvent()
                if (e.changes.count { it.pressed } >= 2) {
                    zoom *= e.calculateZoom()
                    if (zoom > 1.15f && !ui.fill) { a.setFill(true); zoom = 1f }
                    if (zoom < 0.87f && ui.fill) { a.setFill(false); zoom = 1f }
                    e.changes.forEach { it.consume() }
                }
            } while (e.changes.any { it.pressed })
        }
    }
    .pointerInput(Unit) {
        var left = false
        var hideJob: kotlinx.coroutines.Job? = null
        coroutineScope {
            detectVerticalDragGestures(
                onDragStart = { o ->
                    left = o.x < size.width / 2f
                    hideJob?.cancel()
                },
                onDragEnd = {
                    hideJob = launch { kotlinx.coroutines.delay(700); ui.gesture = null }
                },
                onDragCancel = { ui.gesture = null },
            ) { change, dy ->
                if (ui.subsOpen || ui.audioOpen || ui.speedOpen || ui.chatOpen || ui.moreOpen || ui.episodesOpen) return@detectVerticalDragGestures
                change.consume()
                // A full-height swipe moves the level by ~120%.
                val delta = -dy / size.height * 1.2f
                ui.gesture = if (left) {
                    com.fivebroz.android.ui.Icons.Brightness to a.adjustBrightness(delta)
                } else {
                    com.fivebroz.android.ui.Icons.Volume to a.adjustVolume(delta)
                }
            }
        }
    }

@Composable
private fun androidx.compose.foundation.layout.BoxScope.GestureHud(icon: androidx.compose.ui.graphics.vector.ImageVector, level: Float) {
    Row(
        Modifier.align(Alignment.TopCenter).padding(top = 36.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        com.fivebroz.android.ui.Ic(icon, 20.dp, C.Paper)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.width(140.dp).height(4.dp).background(Color.White.copy(alpha = 0.25f), RoundedCornerShape(2.dp))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(level.coerceIn(0f, 1f)).background(C.Paper, RoundedCornerShape(2.dp)))
            }
        }
        Text("${(level.coerceIn(0f, 1f) * 100).toInt()}%", color = C.Paper, style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 40.dp))
    }
}

/** Playback speed, 0.5× – 2×. */
@Composable
private fun SpeedPanel(ui: PlayerUi, a: PlayerActions) {
    val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { ui.speedOpen = false } },
    ) {
        // one short row by the buttons: the film carries on in full around it
        Column(floatCard().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("سرعة التشغيل", Modifier.padding(start = 6.dp, bottom = 6.dp), color = C.Paper.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                speeds.forEach { sp ->
                    val on = ui.speed == sp
                    Focusable(
                        { a.setSpeed(sp); ui.speedOpen = false },
                        shape = RoundedCornerShape(50),
                        lift = 1.06f,
                        focusRequester = if (on) first else null,
                        ring = false,
                    ) { f ->
                        Text(
                            speedLabel(sp),
                            Modifier.background(if (f) C.Paper else if (on) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f), RoundedCornerShape(50))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            color = if (f) C.Ink950 else C.Paper,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badge: String?,
    size: androidx.compose.ui.unit.Dp,
    big: Boolean = false,
    fr: FocusRequester? = null,
    onClick: () -> Unit,
) {
    Focusable(onClick, shape = CircleShape, lift = 1.1f, focusRequester = fr, ring = false) { f ->
        val tint = if (f) C.Ink950 else C.Paper
        Box(
            Modifier.size(size).background(if (f) C.Paper else if (big) Color.White.copy(alpha = 0.14f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            com.fivebroz.android.ui.Ic(icon, if (big) 34.dp else 36.dp, tint)
            if (badge != null) {
                Text(
                    badge,
                    fontSize = 10.sp,
                    color = tint,
                    style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun Pill(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    Focusable(onClick, shape = RoundedCornerShape(50), lift = 1.05f, ring = false) { f ->
        val fg = if (f) C.Ink950 else C.Paper
        Row(
            Modifier.background(if (f) C.Paper else Color.Transparent).padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (icon != null) com.fivebroz.android.ui.Ic(icon, 17.dp, fg)
            Text(label, color = if (f) fg else fg.copy(alpha = 0.62f), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun CircleIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Focusable(onClick, shape = CircleShape, lift = 1.1f, ring = false) { f ->
        Box(
            Modifier.size(44.dp).background(if (f) C.Paper else Color(0x9E28282C), CircleShape)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { com.fivebroz.android.ui.Ic(icon, 21.dp, if (f) C.Ink950 else C.Paper) }
    }
}

private fun clockNow(): String {
    val t = java.time.LocalTime.now()
    val h = (t.hour % 12).let { if (it == 0) 12 else it }
    return "%d:%02d %s".format(java.util.Locale.US, h, t.minute, if (t.hour < 12) "ص" else "م")
}

/** "باقي ساعة و٥٨ دقيقة" */
internal fun leftInWords(ms: Long): String {
    val m = (ms.coerceAtLeast(0) / 60_000).toInt()
    val h = m / 60
    val mm = m % 60
    val hours = when (h) { 1 -> "ساعة"; 2 -> "ساعتين"; in 3..10 -> "$h ساعات"; else -> "$h ساعة" }
    val mins = when (mm) { 1 -> "دقيقة"; 2 -> "دقيقتين"; in 3..10 -> "$mm دقائق"; else -> "$mm دقيقة" }
    return when {
        m < 1 -> "أقل من دقيقة"
        h == 0 -> "باقي $mins"
        mm == 0 -> "باقي $hours"
        else -> "باقي $hours و$mins"
    }
}

private fun endsAt(leftMs: Long): String? {
    if (leftMs <= 0) return null
    val t = java.time.LocalTime.now().plusSeconds(leftMs / 1000)
    val h = (t.hour % 12).let { if (it == 0) 12 else it }
    return "يخلص %d:%02d %s".format(java.util.Locale.US, h, t.minute, if (t.hour < 12) "ص" else "م")
}

/** Gold timeline. Drag/tap on touch; on TV focus it and use ◀ ▶. */
@Composable
private fun Scrubber(ui: PlayerUi, a: PlayerActions, fr: FocusRequester? = null, isTv: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    // TV: arrows move a target with a picture of it; the jump happens once you stop pressing
    var pending by remember { mutableStateOf<Long?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var commit by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    val dur = ui.duration.coerceAtLeast(1L)
    val frac = dragFrac ?: pending?.let { (it.toFloat() / dur).coerceIn(0f, 1f) } ?: (ui.position.toFloat() / dur).coerceIn(0f, 1f)
    val target = dragFrac?.let { (it * dur).toLong() } ?: pending
    // ask for a picture of where the finger / target rests
    LaunchedEffect(target?.let { Thumbs.snap(it) }) {
        if (target != null) { kotlinx.coroutines.delay(300); ui.thumbs?.request(target, first = true) }
    }
    val bufFrac = (ui.buffered.toFloat() / dur).coerceIn(0f, 1f)

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(fmt(target ?: ui.position), color = C.Paper, style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 54.dp))
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .height(28.dp)
                .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key) {
                        Key.DirectionLeft, Key.DirectionRight -> {
                            // held down: bigger steps
                            val r = e.nativeKeyEvent.repeatCount
                            val stepSec = when { r > 12 -> 120; r > 4 -> 30; else -> 10 }
                            val dir = if (e.key == Key.DirectionRight) 1 else -1
                            pending = ((pending ?: ui.position) + dir * stepSec * 1000L).coerceIn(0L, dur)
                            a.poke()
                            commit?.cancel()
                            commit = scope.launch {
                                kotlinx.coroutines.delay(1100)
                                pending?.let { a.seekTo(it) }
                                kotlinx.coroutines.delay(400)
                                pending = null
                            }
                            true
                        }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { a.togglePlay(); a.poke(); true }
                        else -> false
                    }
                }
                .focusable()
                .pointerInput(dur) {
                    detectTapGestures { o -> a.seekTo((o.x / size.width * dur).toLong()) }
                }
                .pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> dragFrac = (o.x / size.width).coerceIn(0f, 1f); a.poke() },
                        onDragEnd = { dragFrac?.let { a.seekTo((it * dur).toLong()) }; dragFrac = null },
                        onDragCancel = { dragFrac = null },
                        onHorizontalDrag = { ch, _ -> dragFrac = (ch.position.x / size.width).coerceIn(0f, 1f); a.poke() },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            val h = if (focused || dragFrac != null) 6.dp else 4.dp
            widthPx = with(LocalDensity.current) { maxWidth.toPx() }
            Box(Modifier.fillMaxWidth().height(h).background(Color.White.copy(alpha = 0.22f), RoundedCornerShape(50)))
            Box(Modifier.fillMaxWidth(bufFrac).height(h).background(Color.White.copy(alpha = 0.4f), RoundedCornerShape(50)))
            // Intro and credits, from IntroDB: a brighter stretch on the line.
            ui.marks.forEach { (s, e) ->
                Box(Modifier.offset(x = maxWidth * s).width(maxWidth * (e - s).coerceAtLeast(0.004f)).height(h).background(C.Paper.copy(alpha = 0.55f)))
            }
            val accent = com.fivebroz.android.ui.rememberAccent(ui.art)
            Box(Modifier.fillMaxWidth(frac).height(h).background(accent, RoundedCornerShape(50)))
            val thumb = if (focused || dragFrac != null) 18.dp else 12.dp
            Box(
                Modifier.offset(x = maxWidth * frac - thumb / 2).size(thumb).background(Color.White, CircleShape),
            )
            // the picture of where you are heading, over the line
            if (target != null) {
                val pw = if (isTv) 256.dp else 160.dp
                val ph = pw * 9 / 16
                val img = ui.thumbs?.near(target, 45_000)
                Box(
                    Modifier
                        .offset(x = (maxWidth * frac - pw / 2).coerceIn(0.dp, maxWidth - pw), y = -(ph / 2 + 30.dp))
                        .requiredSize(pw, ph)
                        .background(Color(0xFF1C1D22), RoundedCornerShape(12.dp))
                        .border(2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(12.dp))
                        .clip(RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (img != null) androidx.compose.foundation.Image(img, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    Text(
                        fmt(target),
                        Modifier.padding(bottom = 6.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
        Text(
            "-" + fmt(dur - (target ?: ui.position)),
            color = C.Muted,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 10.dp).widthIn(min = 60.dp),
        )
    }
}

/**
 * A small card above the subtitle button: the languages, "both together", then one line for the
 * timing (opens picking by ear) and one for the look. Nothing else until it's asked for.
 */
@Composable
private fun SubtitlePanel(ui: PlayerUi, a: PlayerActions, isTv: Boolean) {
    val langs = remember { a.subtitleCatalog() }
    // null: the languages; a code: that language's files. second: picking the line shown underneath.
    var lang by remember { mutableStateOf<String?>(null) }
    var second by remember { mutableStateOf(false) }
    var lookOpen by remember { mutableStateOf(false) }
    var fonts by remember { mutableStateOf(false) }
    var font by remember { mutableStateOf(a.subFont) }
    var pausePick by remember { mutableStateOf(a.pauseWhilePicking) }
    var chosen by remember { mutableStateOf(a.subChoice) }
    var chosen2 by remember { mutableStateOf(a.secondChoice) }
    val first = remember { FocusRequester() }
    LaunchedEffect(lang, second) { runCatching { first.requestFocus() } }
    androidx.compose.runtime.DisposableEffect(Unit) {
        ui.subsBack = { if (lang != null) { lang = null; true } else if (second) { second = false; true } else false }
        a.panelOpened(true)
        onDispose { ui.subsBack = null; ui.subsPanelPx = 0; a.panelOpened(false) }
    }
    fun langOf(key: String?) = langs.firstOrNull { l -> l.files.any { it.key == key } }
    Box(
        // no veil: the film and its lines stay in view (and the controls under it still answer);
        // it stays open until closed on purpose
        Modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // opening on the list: start from the top, so the heading is never half-hidden
            val scroll = rememberScrollState()
            LaunchedEffect(lang) { kotlinx.coroutines.delay(90); scroll.scrollTo(0) }
            Column(
                sideSlot(ui)
                    .verticalScroll(scroll)
                    .padding(horizontal = 10.dp, vertical = if (isTv) 18.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val l = langs.firstOrNull { it.code == lang }
                // ---- heading (the way back) and the one way out ----
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (l != null || second) {
                            PanelRow(
                                "‹  " + (l?.name ?: "الترجمة الثانية"),
                                sub = if (l == null) "تطلع أصغر تحت الأولى — لمن يتعلم لغة" else if (second) "الترجمة الثانية" else "رجوع للغات",
                                fr = null,
                                dim = true,
                            ) { if (l != null) lang = null else second = false }
                        } else {
                            Text("الترجمة", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = C.Paper, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    Focusable({ ui.subsOpen = false }, Modifier.size(44.dp), RoundedCornerShape(50), lift = 1.05f, ring = false) { fo ->
                        Box(Modifier.fillMaxSize().background(if (fo) C.Paper else Color.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                            Text("✕", color = if (fo) C.Ink950 else C.Paper, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                // two tabs: which subtitle, and how it looks
                if (l == null && !second) {
                    Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(false to "الترجمات", true to "الشكل").forEach { (look, label) ->
                            Focusable({ fonts = look }, Modifier, RoundedCornerShape(50), lift = 1.04f, ring = false) { fo ->
                                Text(
                                    label,
                                    Modifier.background(if (fo) C.Paper else if (fonts == look) Color.White.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(50))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    color = if (fo) C.Ink950 else if (fonts == look) C.Paper else C.Paper.copy(alpha = 0.6f),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                        }
                    }
                }
                Line()
                if (fonts && l == null && !second) {
                    PanelRow(
                        "وقّف الفيلم وأنا أختار",
                        sub = if (pausePick) "الفيلم يوقف لين تقفل الشاشة" else "الفيلم يكمل وأنت تختار",
                        picked = pausePick,
                        fr = first,
                    ) { pausePick = !pausePick; a.setPauseWhilePicking(pausePick) }
                    Text("الحجم واللون", Modifier.padding(start = 16.dp, top = 8.dp), color = C.Paper.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
                    LookPills(ui, a)
                    Text("الخط", Modifier.padding(start = 16.dp, top = 8.dp), color = C.Paper.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
                    SubFonts.all.forEach { f ->
                        FontRow(f, picked = font == f.slug, fr = null) { a.setSubFont(f.slug); font = f.slug }
                    }
                } else if (l == null) {
                    if (!second) {
                        PanelRow("التوقيت", sub = a.subtitleStatus() ?: "مو مضبوطة؟ اضبطها على كلام الممثل", fr = null) { ui.subsOpen = false; ui.syncOpen = true }
                        PanelRow("بدون ترجمة", picked = chosen == null, fr = first) { a.chooseSubtitle(null); chosen = null }
                        val s2 = langOf(chosen2)?.files?.firstOrNull { it.key == chosen2 }
                        PanelRow("ترجمة ثانية تحتها", sub = s2?.let { langOf(chosen2)!!.name } ?: "لغتين مع بعض", picked = s2 != null, fr = null, more = true) { second = true }
                        PanelRow("أضف ملف ترجمة", sub = if (isTv) "من جوالك عبر الريموت" else "SRT أو VTT أو ASS من جهازك", fr = null) { a.addSubtitleFile(); ui.subsOpen = false }
                        Line()
                    } else {
                        PanelRow("بدون ترجمة ثانية", picked = chosen2 == null, fr = first) { a.chooseSecond(null); chosen2 = null; second = false }
                    }
                    langs.forEach { g ->
                        val on = langOf(if (second) chosen2 else chosen)?.code == g.code
                        PanelRow(
                            g.name,
                            sub = if (g.files.size == 1) "ملف واحد" else "${g.files.size} ملفات",
                            picked = on,
                            fr = null,
                            more = true,
                        ) { lang = g.code }
                    }
                    if (langs.isEmpty()) Text("ما لقينا ترجمات لهذا", Modifier.padding(16.dp), color = C.Muted)
                } else {
                    l.files.forEachIndexed { i, f ->
                        val on = (if (second) chosen2 else chosen) == f.key
                        Focusable(
                            {
                                if (second) { a.chooseSecond(f); chosen2 = f.key; second = false; lang = null }
                                else { a.chooseSubtitle(f); chosen = f.key }
                            },
                            Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), lift = 1.02f, ring = false,
                            focusRequester = if (i == 0) first else null,
                        ) { fo ->
                            Column(Modifier.fillMaxWidth().background(if (fo) C.Paper else Color.Transparent).padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        f.label, Modifier.weight(1f),
                                        color = if (fo) C.Ink950 else C.Paper,
                                        style = MaterialTheme.typography.titleSmall, maxLines = 2,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
                                    if (on) Text("✓", color = if (fo) C.Ink950 else C.Gold, style = MaterialTheme.typography.titleMedium)
                                }
                                if (f.tags.isNotEmpty()) {
                                    Row(Modifier.padding(top = 5.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        f.tags.forEach { t ->
                                            val good = t.contains("✓") || t.contains("نسختك")
                                            Text(
                                                t,
                                                Modifier.background(
                                                    if (good) C.Gold.copy(alpha = if (fo) 0.9f else 0.22f) else (if (fo) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.1f)),
                                                    RoundedCornerShape(50),
                                                ).padding(horizontal = 8.dp, vertical = 2.dp),
                                                color = if (fo) C.Ink950 else if (good) C.Gold else C.Paper.copy(alpha = 0.75f),
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A typeface, its name written in its own letters once it's on the device. */
@Composable
private fun FontRow(f: SubFonts.Face, picked: Boolean, fr: FocusRequester?, onClick: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var family by remember(f.slug) { mutableStateOf<androidx.compose.ui.text.font.FontFamily?>(null) }
    LaunchedEffect(f.slug) {
        if (f.slug == "plex") return@LaunchedEffect
        SubFonts.get(ctx, f.slug)
        SubFonts.fileIfHere(ctx, f.slug)?.let { family = androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(it)) }
    }
    Focusable(onClick, Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), lift = 1.02f, ring = false, focusRequester = fr) { fo ->
        Row(
            Modifier.fillMaxWidth().background(if (fo) C.Paper else Color.Transparent).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(f.name, color = if (fo) C.Ink950 else C.Paper, style = MaterialTheme.typography.titleMedium.let { st -> family?.let { st.copy(fontFamily = it) } ?: st })
                Text(
                    if (family == null && f.slug != "plex") "يتحمّل…" else "وش صار يا رفيق؟",
                    color = (if (fo) C.Ink950 else C.Paper).copy(alpha = 0.6f),
                    style = MaterialTheme.typography.bodyMedium.let { st -> family?.let { st.copy(fontFamily = it) } ?: st },
                )
            }
            if (picked) Text("✓", Modifier.padding(start = 8.dp), color = if (fo) C.Ink950 else C.Gold, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).height(1.dp).background(Color.White.copy(alpha = 0.12f)))

@Composable
private fun PanelRow(
    title: String,
    sub: String? = null,
    picked: Boolean = false,
    fr: FocusRequester?,
    more: Boolean = false,
    dim: Boolean = false,
    onClick: () -> Unit,
) {
    Focusable(onClick, Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), lift = 1.02f, ring = false, focusRequester = fr) { f ->
        Row(
            Modifier.fillMaxWidth().background(if (f) C.Paper else Color.Transparent).padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = (if (f) C.Ink950 else C.Paper).copy(alpha = if (dim && !f) 0.75f else 1f), style = MaterialTheme.typography.titleSmall)
                if (sub != null) Text(sub, color = (if (f) C.Ink950 else C.Paper).copy(alpha = 0.55f), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            if (picked) Text("✓", Modifier.padding(start = 8.dp), color = if (f) C.Ink950 else C.Gold, style = MaterialTheme.typography.titleMedium)
            if (more) Text("›", Modifier.padding(start = 8.dp), color = (if (f) C.Ink950 else C.Paper).copy(alpha = 0.5f), style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun LookPills(ui: PlayerUi, a: PlayerActions) {
    var color by remember { mutableStateOf(com.fivebroz.android.data.Prefs.subColor) }
    var box by remember { mutableStateOf(com.fivebroz.android.data.Prefs.subBox) }
    var pos by remember { mutableFloatStateOf(com.fivebroz.android.data.Prefs.subPos) }
    Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("صغير" to 0.85f, "متوسط" to 1.1f, "كبير" to 1.4f).forEach { (l, sz) -> Pill(l) { a.setSubtitleSize(sz) } }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pill(if (color == "white") "✓ أبيض" else "أبيض") { color = "white"; com.fivebroz.android.data.Prefs.subColor = color; a.applySubStyle() }
            Pill(if (color == "yellow") "✓ أصفر" else "أصفر") { color = "yellow"; com.fivebroz.android.data.Prefs.subColor = color; a.applySubStyle() }
            Pill(if (box) "✓ خلفية" else "خلفية") { box = !box; com.fivebroz.android.data.Prefs.subBox = box; a.applySubStyle() }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("أسفل" to 0.08f, "أعلى شوي" to 0.18f, "أعلى" to 0.3f).forEach { (l, v) ->
                Pill(if (pos == v) "✓ $l" else l) { pos = v; com.fivebroz.android.data.Prefs.subPos = v; a.applySubStyle() }
            }
        }
        Pill(if (ui.nightMode) "✓ الوضع الليلي" else "الوضع الليلي") { a.setNightMode(!ui.nightMode) }
    }
}

/**
 * Fixing the timing by ear: the whole subtitle as a list beside the film, the line due now in
 * the middle. Choose the line being said and everything lines up. TV: up/down, OK to apply,
 * left/right to nudge half a second. Phone: tap a line, search a word, or drag sideways.
 */
@Composable
private fun SyncByEar(ui: PlayerUi, a: PlayerActions, isTv: Boolean) {
    var data by remember { mutableStateOf(a.allLines()) }
    var sel by remember { mutableStateOf(data.second.coerceAtLeast(0)) }
    var heldUntil by remember { mutableLongStateOf(0L) }
    var query by remember { mutableStateOf("") }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val fr = remember { FocusRequester() }
    val (lines, now) = data
    fun hold() { heldUntil = System.currentTimeMillis() + 8000 }
    LaunchedEffect(Unit) {
        ui.visible = false // only the film and its lines
        runCatching { fr.requestFocus() }
        while (true) {
            kotlinx.coroutines.delay(400)
            val d = a.allLines()
            data = d
            // the list follows the film, except while someone is choosing or searching
            if (System.currentTimeMillis() > heldUntil && query.isBlank()) sel = d.second.coerceAtLeast(0)
        }
    }
    val shown = remember(lines, query) {
        if (query.isBlank()) lines.indices.toList() else lines.indices.filter { lines[it].text.contains(query.trim(), ignoreCase = true) }
    }
    LaunchedEffect(sel, query.isBlank()) {
        if (query.isNotBlank() || lines.isEmpty()) return@LaunchedEffect
        val h = list.layoutInfo.viewportSize.height
        runCatching { list.animateScrollToItem(sel, -(h / 2) + 60) }
    }
    fun close() { ui.syncOpen = false; a.poke() }
    Box(
        Modifier.fillMaxSize()
            .focusRequester(fr)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val fast = e.nativeKeyEvent.repeatCount > 4
                when (e.key) {
                    Key.DirectionUp -> { sel = (sel - if (fast) 3 else 1).coerceAtLeast(0); hold(); true }
                    Key.DirectionDown -> { sel = (sel + if (fast) 3 else 1).coerceAtMost(lines.lastIndex.coerceAtLeast(0)); hold(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { lines.getOrNull(sel)?.let { a.pickLine(it.startMs) }; close(); true }
                    Key.DirectionLeft -> { a.shiftSubtitles(if (fast) -1f else -0.5f); true }
                    Key.DirectionRight -> { a.shiftSubtitles(if (fast) 1f else 0.5f); true }
                    Key.MediaRewind -> { a.seekBy(-5); true }
                    Key.Back, Key.Escape -> { close(); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        Column(
            sideSlot(ui).padding(start = 14.dp, end = 12.dp, top = if (isTv) 16.dp else 10.dp, bottom = 8.dp),
        ) {
            Text(
                if (isTv) "وقّف على الجملة اللي تسمعها الحين واضغط موافق · يمين ويسار نص ثانية" else "اضغط الجملة اللي تسمعها الحين",
                color = C.Paper.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge,
            )
            Row(Modifier.padding(vertical = if (isTv) 8.dp else 4.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill("عيد آخر ٥ ثواني") { a.seekBy(-5) }
                Pill("−½ ث") { a.shiftSubtitles(-0.5f) }
                Pill("+½ ث") { a.shiftSubtitles(0.5f) }
                if (!isTv) Pill("تم") { close() }
                Text(a.subtitleStatus() ?: "", color = C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            if (!isTv) {
                com.fivebroz.android.ui.Field(query, { query = it.take(60) }, "دوّر على كلمة سمعتها…", {}, Modifier.fillMaxWidth().padding(vertical = 2.dp), plainText = true, center = false)
            }
            if (lines.isEmpty()) {
                Text("ما فيه ترجمة شغّالة الحين", Modifier.padding(top = 24.dp), color = C.Paper)
            } else if (shown.isEmpty()) {
                Text("ما لقينا «${query.trim()}»", Modifier.padding(top = 24.dp), color = C.Muted)
            }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
                items(shown.size, key = { shown[it] }) { k ->
                    val i = shown[k]
                    val l = lines[i]
                    val on = i == sel
                    val playing = i == now
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (on) Color.White.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(12.dp))
                            .pointerInput(l.startMs) { detectTapGestures { a.pickLine(l.startMs); close() } }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            fmt(l.startMs), Modifier.width(56.dp).padding(top = 2.dp),
                            color = if (playing) C.Gold else C.Muted, style = MaterialTheme.typography.labelSmall,
                        )
                        Text(
                            l.text, Modifier.weight(1f),
                            color = Color.White.copy(alpha = if (on || playing) 1f else 0.62f),
                            style = (if (on) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium).copy(
                                fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatPanel(ui: PlayerUi, a: PlayerActions) {
    var text by remember { mutableStateOf("") }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { ui.chatOpen = false } },
    ) {
        Column(
            sideSlot(ui)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("غرفة المشاهدة", style = MaterialTheme.typography.titleLarge)
            if (ui.partyCode.isNotEmpty()) {
                Text("الرمز", color = C.Muted, style = MaterialTheme.typography.labelMedium)
                Text(
                    ui.partyCode,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        letterSpacing = 6.sp,
                        textDirection = androidx.compose.ui.text.style.TextDirection.Ltr,
                    ),
                    color = C.Gold,
                )
                Text(
                    if (a.partyIsHost) "شارك الرمز — من يدخل به يشاهد معك بنفس اللحظة." else "أنت تشاهد مع المضيف.",
                    color = C.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (ui.messages.isEmpty()) Text("لا رسائل بعد.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                ui.messages.forEach { m ->
                    Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(m.sender ?: "ضيف", color = C.Gold, style = MaterialTheme.typography.labelMedium)
                        Text(m.body, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                REACTIONS.forEach { e ->
                    Focusable({ a.sendChat(e) }, shape = androidx.compose.foundation.shape.CircleShape, lift = 1.2f, ring = false) {
                        Text(e, Modifier.padding(6.dp), fontSize = 22.sp)
                    }
                }
            }
            com.fivebroz.android.ui.Field(
                text, { text = it.take(300) }, "اكتب رسالة…",
                { a.sendChat(text); text = "" },
                Modifier.fillMaxWidth(), plainText = true, center = false,
            )
            Pill("إرسال") { a.sendChat(text); text = "" }
        }
    }
}

@Composable
private fun OptionRow(o: SubOption, f: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(if (f) C.Paper else Color.Transparent).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(18.dp)) {
            if (o.selected) com.fivebroz.android.ui.Ic(com.fivebroz.android.ui.Icons.Check, 18.dp, if (f) C.Ink950 else C.Paper)
        }
        Text(o.label, color = if (f) C.Ink950 else C.Paper, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Choose the soundtrack — dubbed Arabic, original, commentary… */
@Composable
private fun AudioPanel(ui: PlayerUi, a: PlayerActions) {
    val options = remember { a.audioOptions() }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { ui.audioOpen = false } },
    ) {
        Column(
            floatCard()
                .verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("الصوت", style = MaterialTheme.typography.titleLarge)
            VSpace(6.dp)
            Pill(if (ui.nightMode) "✓ الوضع الليلي (يرفع الكلام ويخفّض الانفجارات)" else "الوضع الليلي (يرفع الكلام ويخفّض الانفجارات)") {
                a.setNightMode(!ui.nightMode)
            }
            VSpace(6.dp)
            if (options.isEmpty()) Text("هذا الملف فيه مسار صوت واحد.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
            options.forEachIndexed { i, o ->
                Focusable(
                    { o.select(); ui.audioOpen = false },
                    Modifier.fillMaxWidth(),
                    RoundedCornerShape(10.dp),
                    lift = 1.02f,
                    focusRequester = if (i == 0) first else null,
                    ring = false,
                ) { f -> OptionRow(o, f) }
            }
        }
    }
}

/** Everything that isn't needed every minute: another source, an external player, a watch party. */
@Composable
private fun MorePanel(ui: PlayerUi, a: PlayerActions, isTv: Boolean) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { ui.moreOpen = false } },
    ) {
        Column(
            sideSlot(ui).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("المزيد", style = MaterialTheme.typography.titleLarge)
            VSpace(6.dp)
            val I = com.fivebroz.android.ui.Icons
            val rows = buildList {
                if (!isTv) add(Triple(I.Tv, "كمّل على التلفزيون") { a.continueOnTv() })
                add(Triple(I.Share, "شارك المشهد") { a.shareScene() })
                add(Triple(I.Sources, "مصدر آخر") { a.otherSource() })
                if (!isTv) add(Triple(I.Expand, "فتح في مشغّل آخر") { a.openExternal() })
                add(Triple(I.Party, if (a.inParty) "الغرفة ${ui.partyCode}" else "غرفة مشاهدة") { a.startParty() })
            }
            rows.forEachIndexed { i, (icon, label, go) ->
                Focusable({ ui.moreOpen = false; go() }, Modifier.fillMaxWidth(), RoundedCornerShape(10.dp), lift = 1.02f, focusRequester = if (i == 0) first else null, ring = false) { f ->
                    Row(
                        Modifier.fillMaxWidth().background(if (f) C.Paper else Color.White.copy(alpha = 0.07f)).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        com.fivebroz.android.ui.Ic(icon, 20.dp, if (f) C.Ink950 else C.Paper)
                        Text(label, color = if (f) C.Ink950 else C.Paper, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

/** Pick another episode without leaving the film. */
@Composable
private fun EpisodesPanel(ui: PlayerUi, a: PlayerActions) {
    val eps = a.episodes
    val current = eps.firstOrNull { it.id == a.currentVideoId }
    var season by remember { mutableStateOf(current?.season ?: eps.firstOrNull()?.season ?: 1) }
    val seasons = remember(eps) { eps.map { it.season }.distinct().sorted() }
    val list = eps.filter { it.season == season }
    val first = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // Where the remote lands: the episode being watched, or the season's
    // first episode when browsing another season.
    val entryIndex = list.indexOfFirst { it.id == a.currentVideoId }.takeIf { it >= 0 } ?: 0
    LaunchedEffect(season) {
        if (list.isEmpty()) return@LaunchedEffect
        // Scroll first, then ask for focus once the item is composed; asking
        // while the current episode was still off-screen silently failed.
        runCatching { listState.scrollToItem(entryIndex) }
        repeat(4) {
            if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            delay(60)
        }
    }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { ui.episodesOpen = false } },
    ) {
        Column(sideSlot(ui, wide = true).padding(horizontal = 12.dp, vertical = 14.dp)) {
            Text("الحلقات", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 4.dp))
            VSpace(8.dp)
            if (seasons.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    seasons.forEach { s -> SeasonChip("الموسم $s", s == season) { season = s } }
                }
                VSpace(10.dp)
            }
            androidx.compose.foundation.lazy.LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list.size) { i ->
                    val e = list[i]
                    val now = e.id == a.currentVideoId
                    Focusable(
                        { ui.episodesOpen = false; if (!now) a.playEpisode(e) },
                        Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), lift = 1.02f,
                        focusRequester = if (i == entryIndex) first else null, ring = false,
                    ) { f ->
                        val ink = if (f) C.Ink950 else C.Paper
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (f) C.Paper else if (now) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(Modifier.width(92.dp).height(52.dp).clip(RoundedCornerShape(8.dp)).background(C.Ink700)) {
                                e.thumbnail?.let { com.fivebroz.android.ui.Img(it, Modifier.fillMaxSize()) }
                                if (now) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(C.Gold))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                // the number on its own line, so Arabic and digits never swap places
                                Text(
                                    if (now) "حلقة ${e.episode} · تشاهدها الآن" else "حلقة ${e.episode}",
                                    color = if (f) C.Ink950.copy(alpha = 0.7f) else if (now) C.Gold else C.Muted,
                                    style = MaterialTheme.typography.labelMedium, maxLines = 1,
                                )
                                val name = e.title.takeIf { it.isNotBlank() && !it.matches(Regex("""(?i)(episode|حلقة)\s*\d+""")) }
                                if (name != null) Text(name, color = ink, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeasonChip(label: String, on: Boolean, onClick: () -> Unit) {
    Focusable(onClick, shape = RoundedCornerShape(50), lift = 1.04f, ring = false) { f ->
        Text(
            label,
            Modifier.background(if (f) C.Paper else if (on) Color.White.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            color = if (f) C.Ink950 else if (on) C.Paper else C.Muted,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

private val TABS = listOf("المشاهد", "في المشهد", "معلومات")

@Composable
private fun ActorRow(p: SceneActor, size: androidx.compose.ui.unit.Dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(size).background(Color(0xFF2A2C33), CircleShape).border(1.5.dp, Color.White.copy(alpha = 0.25f), CircleShape).clip(CircleShape)) {
            p.photo?.let { com.fivebroz.android.ui.Img(it, Modifier.fillMaxSize()) }
        }
        Column {
            Text(p.name, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            p.character?.let { Text(it, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}


/** Minutes as people say them: "الدقيقة 42". */
private fun minuteLabel(ms: Long) = "الدقيقة ${ms / 60_000}"

/**
 * The sheet under the controls (Apple TV's tabs): the film's scenes as a strip you can jump
 * into, who is in the paused frame, and a few lines about the title.
 */
@Composable
private fun TabsSheet(ui: PlayerUi, a: PlayerActions, isTv: Boolean) {
    val tab = ui.tabsOpen ?: return
    // the sheet takes the place of the controls, not on top of them
    LaunchedEffect(Unit) { ui.visible = false }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { ui.tabsOpen = null } },
    ) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(if (isTv) 20.dp else 8.dp).pane()
                .padding(horizontal = if (isTv) 24.dp else 14.dp, vertical = if (isTv) 14.dp else 10.dp)
                .pointerInput(Unit) { detectTapGestures { } },
            verticalArrangement = Arrangement.spacedBy(if (isTv) 14.dp else 12.dp),
        ) {
            // where we are in the film
            val dur = ui.duration.coerceAtLeast(1L)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))) {
                    Box(Modifier.fillMaxWidth((ui.position.toFloat() / dur).coerceIn(0f, 1f)).height(4.dp).background(Color.White, RoundedCornerShape(50)))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TABS.forEachIndexed { i, t ->
                    val on = i == tab
                    Focusable({ ui.tabsOpen = i }, shape = RoundedCornerShape(50), lift = 1.04f, ring = false) { f ->
                        Text(
                            t,
                            Modifier.background(if (on || f) Color.White.copy(alpha = if (on) 1f else 0.25f) else Color.Transparent, RoundedCornerShape(50))
                                .padding(horizontal = if (isTv) 24.dp else 16.dp, vertical = if (isTv) 9.dp else 7.dp),
                            color = if (on) Color.Black else Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = if (isTv) 140.dp else 120.dp)) {
                when (tab) {
                    0 -> ScenesStrip(ui, a, isTv)
                    1 -> InSceneTab(ui, a, isTv)
                    else -> AboutTab(ui)
                }
            }
        }
    }
}

@Composable
private fun ScenesStrip(ui: PlayerUi, a: PlayerActions, isTv: Boolean) {
    val dur = ui.duration
    if (dur <= 0) return
    val step = remember(dur) { a.sceneStep(dur) }
    val now = remember { ui.position }
    // the scenes every few minutes, with "now" in its place among them
    val times = remember(dur, now) { ((step until dur step step).toList() + now).sorted().distinct() }
    val nowIdx = times.indexOf(now)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (nowIdx - 2).coerceAtLeast(0))
    val nowFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(120); runCatching { nowFr.requestFocus() } }
    val w = if (isTv) 184.dp else 150.dp
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        androidx.compose.foundation.lazy.LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(if (isTv) 18.dp else 10.dp)) {
            items(times.size) { i ->
                val t = times[i]
                val isNow = i == nowIdx
                LaunchedEffect(t) { if (!isNow) ui.thumbs?.request(t) }
                val img = ui.thumbs?.let { th -> if (isNow) th.near(t, 30_000) else th.near(t, step / 2) }
                Column(Modifier.width(w), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Focusable({ a.seekTo(t); ui.tabsOpen = null }, shape = RoundedCornerShape(12.dp), lift = 1.1f, focusRequester = if (isNow) nowFr else null) { f ->
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF1C1D22), RoundedCornerShape(12.dp))
                                .then(if (f || isNow) Modifier.border(if (f) 3.dp else 1.5.dp, Color.White.copy(alpha = if (f) 1f else 0.5f), RoundedCornerShape(12.dp)) else Modifier),
                        ) {
                            if (img != null) {
                                androidx.compose.foundation.Image(img, null, Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            }
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Text(
                            if (isNow) "الحين" else minuteLabel(t),
                            Modifier.fillMaxWidth(),
                            color = Color.White.copy(alpha = if (isNow) 0.95f else 0.7f),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun InSceneTab(ui: PlayerUi, a: PlayerActions, isTv: Boolean) {
    LaunchedEffect(Unit) { a.lookInScene() }
    val cast = ui.sceneCast
    when {
        cast == null || ui.sceneBusy -> Text("نشوف مين في اللقطة…", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.titleSmall)
        cast.isEmpty() -> Text(
            if (ui.playing) "وقّف الفيلم على اللقطة اللي تبي تعرف مين فيها" else "ما عرفنا أحد في هاللقطة",
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.titleSmall,
        )
        else -> Row(horizontalArrangement = Arrangement.spacedBy(if (isTv) 40.dp else 22.dp)) {
            cast.forEach { p -> ActorRow(p, if (isTv) 72.dp else 52.dp) }
        }
    }
}

@Composable
private fun AboutTab(ui: PlayerUi) {
    Column(Modifier.widthIn(max = 900.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val line = (ui.info + listOfNotNull(ui.badges)).joinToString("   ")
        if (line.isNotBlank()) Text(line, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
        ui.overview?.let { Text(it, color = Color.White.copy(alpha = 0.88f), style = MaterialTheme.typography.bodyLarge, maxLines = 5, overflow = TextOverflow.Ellipsis) }
    }
}
