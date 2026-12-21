package com.fivebroz.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.fivebroz.android.data.Football
import com.fivebroz.android.data.Live
import com.fivebroz.android.data.LiveSetupServer
import com.fivebroz.android.data.Net
import com.fivebroz.android.player.LivePlayerActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * «مباشر»: the household's IPTV channels, arranged so the family finds things fast —
 * today's matches first, then the programme guide, favourites, recent channels and the
 * provider's own groups. A focused channel previews muted on the TV; tapping a live match
 * opens its channel at once, and a match that has not started shows its countdown,
 * commentator (when the guide names one) and a reminder.
 */
/**
 * «المباشر والكرة» — one sport home, two clear halves with no duplicated lists:
 * «شاهد الآن والقنوات» is for watching (matches on air, guide, channels), and
 * «كرة القدم والإحصائيات» is for following (my matches, tables, scorers, clubs).
 * One tab in the rail; the analyst never wonders which of two tabs to open.
 */
@Composable
fun SportHub(bottom: Dp = 0.dp) {
    val tv = LocalIsTv.current
    var half by remember { mutableStateOf("watch") }
    // Design system (anti-slop, written values): one accent (Sport.Pink neon
    // yellow) for the active choice only, solid surfaces, radius 50 for chips
    // and 22 for cards, spacing on a 4/8/12/18 scale, type roles from the
    // theme scale. No gradients, no glow, no emoji, no identical-weight rows:
    // title > switcher > chips > hero > list is the visual hierarchy.
    @Composable
    fun Switcher(modifier: Modifier = Modifier) {
        Row(
            modifier.background(Color(0xFF141416), RoundedCornerShape(50))
                .border(1.dp, Color(0xFF2B2B30), RoundedCornerShape(50))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                "watch" to "شاهد الآن",
                "football" to "كرة القدم",
            ).forEach { (id, label) ->
                val on = half == id
                Focusable(
                    { half = id }, shape = RoundedCornerShape(50), lift = if (tv) 1f else 1.03f,
                    modifier = if (tv) Modifier else Modifier.weight(1f),
                ) {
                    Text(
                        label, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .then(if (tv) Modifier else Modifier.fillMaxWidth())
                            .background(
                                if (on) Sport.Pink else Sport.SurfaceHi,
                                RoundedCornerShape(50),
                            )
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        color = if (on) Color.Black else Sport.InkText,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
    SportBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (tv) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp)
                        .padding(top = 36.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SportTitle("المباشر والكرة", "شاهد الحين · تابع فرقك وإحصائياتها")
                    Spacer(Modifier.weight(1f))
                    Switcher()
                }
            } else {
                // Phone: title on its own line, switcher full width beneath it.
                // Side by side, the switcher's far half was clipped off-screen.
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                        .padding(top = 12.dp, bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SportTitle("المباشر والكرة", "شاهد الحين · تابع فرقك وإحصائياتها")
                    Switcher(Modifier.fillMaxWidth())
                }
            }
            Box(Modifier.weight(1f)) {
                if (half == "watch") LiveScreen(bottom) else FootballScreen(bottom, onGoLive = { half = "watch" }, embedded = true)
            }
        }
    }
}

@Composable
fun LiveScreen(bottom: Dp = 0.dp) {
    var hasLogin by remember { mutableStateOf(Live.login != null) }
    if (!hasLogin) LiveSetup(bottom) { hasLogin = true } else LiveLineup(bottom) { hasLogin = false }
}

private fun clock(ms: Long): String =
    SimpleDateFormat("h:mm a", Locale("ar")).format(Date(ms))

private fun countdownText(start: Long, now: Long): String {
    val mins = ((start - now) / 60_000).coerceAtLeast(0)
    return when {
        mins < 1 -> "يبدأ الحين"
        mins < 60 -> "بعد ⁦$mins⁩ دقيقة"
        mins < 24 * 60 -> "بعد ⁦${mins / 60}⁩ ساعة و⁦${mins % 60}⁩ دقيقة"
        else -> "⁦${SimpleDateFormat("EEEE h:mm a", Locale("ar")).format(Date(start))}⁩"
    }
}

/** Typing in the subscription, pasting its link, or scanning the TV's QR code from a phone. */
@Composable
fun LiveSetup(bottom: Dp = 0.dp, onDone: () -> Unit) {
    val tv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(Live.login?.server ?: "") }
    var user by remember { mutableStateOf(Live.login?.user ?: "") }
    var pass by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var qrUrl by remember { mutableStateOf<String?>(null) }

    fun accept(l: Live.Login) {
        busy = true; err = null
        scope.launch {
            val e = Live.check(l)
            if (e == null) { Live.save(l); onDone() } else err = e
            busy = false
        }
    }
    fun go() {
        val pasted = link.takeIf { it.isNotBlank() }?.let { Live.parseLink(it) }
        when {
            pasted != null -> accept(pasted)
            link.isNotBlank() -> err = "الرابط ما انقرأ. الصق رابط الاشتراك كامل أو عبّ الخانات."
            server.isBlank() || user.isBlank() || pass.isBlank() -> err = "عبّ الثلاث خانات أو الصق الرابط."
            else -> accept(Live.Login(Live.normalize(server), user.trim(), pass))
        }
    }

    // QR setup: a phone on the home network sends the subscription straight to this device.
    DisposableEffect(Unit) {
        val setup = LiveSetupServer { login -> accept(login) }
        qrUrl = setup.start()
        onDispose { setup.stop() }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding()
            .padding(horizontal = if (tv) 120.dp else 24.dp)
            .padding(top = if (tv) 48.dp else 28.dp, bottom = bottom),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).background(Sport.Pink.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
            Ic(Icons.Tv, 26.dp, Sport.Pink)
        }
        VSpace(14.dp)
        Text("مباشر", style = MaterialTheme.typography.headlineSmall, color = Sport.InkText)
        VSpace(6.dp)
        Text(
            "حط بيانات اشتراك IPTV حقك. تنحفظ على هالجهاز بس، مشفّرة، وما تنرسل لأي مكان غير مزوّدك.",
            color = Sport.InkMuted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        )
        VSpace(20.dp)
        Row(
            Modifier.widthIn(max = 860.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(link, { link = it }, "الصق رابط الاشتراك كامل", onDone = { go() }, plainText = true)
                Text("أو عبّها بنفسك:", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
                Field(server, { server = it }, "رابط السيرفر (مثل https://example.com:8080)", onDone = {}, plainText = true)
                Field(user, { user = it }, "اسم المستخدم", onDone = {}, plainText = true)
                Field(pass, { pass = it }, "كلمة المرور", onDone = { go() }, secret = true)
                err?.let { Text(it, color = Color(0xFFFF8A8D), style = MaterialTheme.typography.bodySmall) }
                VSpace(4.dp)
                GoldButton(if (busy) "نتأكد…" else "اربط", { if (!busy) go() }, fill = true)
            }
            qrUrl?.let { url ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    QrImage(url, if (tv) 190.dp else 150.dp)
                    VSpace(10.dp)
                    Text(
                        "امسح بجوالك وعبّ البيانات منه،\nتوصل لهالجهاز مباشرة عبر شبكة البيت",
                        color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun QrImage(text: String, size: Dp) {
    val bitmap = remember(text) {
        runCatching {
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 512, 512)
            Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
                for (x in 0 until 512) for (y in 0 until 512) {
                    setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }
            }
        }.getOrNull()
    }
    bitmap?.let {
        Image(
            it.asImageBitmap(), null,
            Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp),
        )
    }
}

/** A muted live preview of one channel. Stops the moment it leaves the screen. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun LivePreview(ch: Live.Channel?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val tv = LocalIsTv.current
    val player = remember {
        val http = OkHttpDataSource.Factory(Net.client)
        ExoPlayer.Builder(ctx)
            .setRenderersFactory(
                DefaultRenderersFactory(ctx)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    .setEnableDecoderFallback(true),
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(3000, 20000, 1000, 2000).build())
            .build().apply { volume = 0f; playWhenReady = true }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(ch?.id) {
        if (ch == null) {
            player.stop()
            player.clearMediaItems()
        } else {
            // only preview where the remote settles, not every channel it passes;
            // on a weak TV each preview is a fresh stream+decoder, so wait longer
            delay(if (tv) 2_000 else 650)
            Live.url(ch)?.let { url ->
                player.setMediaItem(MediaItem.fromUri(url))
                player.prepare()
                player.play()
            }
        }
    }
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    this.player = player
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (ch != null) {
            Row(
                Modifier.align(Alignment.BottomStart).padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).background(Color(0xFFE5484D), CircleShape))
                Text("معاينة · ${ch.name}", color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

/** Subscription category names arrive raw ("8K| SPORT ON AIR 8K"); chips stay short and clean. */
private fun cleanChipName(raw: String): String {
    var n = raw.trim()
    n = n.replace(Regex("""(?i)^(8k|4k|fhd|uhd|hd|sd)\s*[|:\-]\s*"""), "")
    n = n.replace(Regex("""(?i)\s+(8k|4k|fhd|uhd|hd|sd|nm|ppv)$"""), "")
    n = n.replace(Regex("""\s{2,}"""), " ").trim()
    return if (n.length > 22) n.take(21).trimEnd() + "…" else n
}

@Composable
private fun LiveLineup(bottom: Dp, onLoggedOut: () -> Unit) {
    val tv = LocalIsTv.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { Football.init(ctx); true }
    var lineup by remember { mutableStateOf(Live.peekLineup()) }
    var guide by remember { mutableStateOf(Live.peekGuide()) }
    var guideLoading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var section by remember { mutableStateOf("matches-mine") }
    var query by remember { mutableStateOf("") }
    var favs by remember { mutableStateOf(Live.favourites()) }
    var hiddenCh by remember { mutableStateOf(Live.hiddenChannels) }
    var hiddenCat by remember { mutableStateOf(Live.hiddenCategories) }
    var lockedCh by remember { mutableStateOf(Live.lockedChannels) }
    var lockedCat by remember { mutableStateOf(Live.lockedCategories) }
    var unlocked by remember { mutableStateOf(false) }
    var pinFor by remember { mutableStateOf<(() -> Unit)?>(null) }
    var preview by remember { mutableStateOf<Live.Channel?>(null) }
    var selectedMatch by remember { mutableStateOf<Live.Match?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) { delay(30_000); nowMs = System.currentTimeMillis() }
    }
    LaunchedEffect(tick) {
        err = null
        if (lineup == null || guide == null) {
            Live.warmCaches() // parse kept files off the main thread; tab already painted
            if (lineup == null) lineup = Live.peekLineup()
            if (guide == null) guide = Live.peekGuide()
        }
        runCatching { Live.lineup(force = tick > 0) }
            .onSuccess { lineup = it }
            .onFailure { e -> if (lineup == null) err = com.fivebroz.android.data.ArabicErrors.describe("lineup", e.message) }
        scope.launch { Live.refreshSubscription() }
    }
    // The guide for the channels that matter only — favourites, recent, sports — deduped
    // by name (the same channel in SD/HD/4K is one schedule) and capped, so the matches
    // table fills in seconds. The kept copy is already on screen; fresh programmes merge
    // in channel by channel behind it. Never a blank spinner.
    LaunchedEffect(lineup, tick) {
        val l = lineup ?: return@LaunchedEffect
        // Selecting the 48 guide channels regex-normalises thousands of names;
        // that belongs off the main thread or the tab entry stutters.
        val wanted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val catName = l.categories.associate { it.id to it.name }
        val wanted = LinkedHashMap<String, Live.Channel>()
        fun keyOf(ch: Live.Channel) = ch.name.lowercase()
            .replace(Regex("""\b(hd|sd|fhd|uhd|4k|hevc|1080p|720p)\b"""), "")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
        for (id in favs + Live.recentChannels()) {
            l.channels.firstOrNull { it.id == id }?.let { wanted.putIfAbsent(keyOf(it), it) }
        }
        for (ch in l.channels) {
            if (wanted.size >= 48) break
            if (Live.isSportsChannel(ch, catName[ch.category])) wanted.putIfAbsent(keyOf(ch), ch)
        }
        wanted
        }
        guideLoading = true
        runCatching {
            Live.guideStreaming(wanted.values.toList(), force = tick > 0) { guide = it }
        }
        guideLoading = false
    }

    fun openChannel(list: List<Live.Channel>, ch: Live.Channel) {
        val act = {
            preview = null // free the connection before the player takes it
            LivePlayerActivity.start(ctx, list, list.indexOf(ch).coerceAtLeast(0))
        }
        if (Live.isLocked(ch) && !unlocked && Live.hasLockPin) pinFor = act else act()
    }

    androidx.activity.compose.BackHandler(
        enabled = query.isNotBlank() || section != "matches-mine",
    ) {
        if (query.isNotBlank()) query = "" else section = "matches-mine"
    }
    // Entry focus on TV: the first section chip, never the search field and
    // never nowhere (a page entered from the rail used to leave the remote
    // with no visible focus, or trapped in the search box).
    val entryFocus = remember { FocusRequester() }
    var entryDone by remember { mutableStateOf(false) }
    LaunchedEffect(lineup != null) {
        if (tv && lineup != null && !entryDone) {
            entryDone = true
            entryFocus.focusWithRetry()
        }
    }
    val l = lineup
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = if (tv) 48.dp else 18.dp, end = if (tv) 48.dp else 18.dp)
                .padding(top = if (tv) 14.dp else 12.dp, bottom = if (tv) 8.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Field(
                query, { query = it }, "دوّر قناة أو برنامج", onDone = {},
                modifier = if (tv) Modifier.width(520.dp) else Modifier.weight(1f),
                arabic = true, center = false, light = true,
            )
            Focusable({ tick++ }, shape = CircleShape, lift = 1.05f) {
                Box(Modifier.size(42.dp).background(Sport.SurfaceHi, CircleShape).border(1.dp, Color(0xFF2B2B30), CircleShape), contentAlignment = Alignment.Center) {
                    Ic(Icons.Rewind, 18.dp, Sport.InkText)
                }
            }
        }
        // subscription warning, only when it matters
        Live.subscription?.expDate?.let { exp ->
            val days = ((exp - nowMs) / 86_400_000L).toInt()
            if (days in 0..7) {
                Text(
                    if (days == 0) "اشتراكك يخلص اليوم" else "اشتراكك يخلص بعد ⁦$days⁩ يوم",
                    color = Color(0xFFF2C46B), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, top = 2.dp, bottom = 2.dp),
                )
            }
        }
        when {
            l == null && err == null -> ScheduleSkeleton(bottom)
            l == null -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text(err ?: "", color = Sport.InkText, textAlign = TextAlign.Center)
                VSpace(14.dp)
                GoldButton("حاول مرة ثانية", { tick++ })
                VSpace(8.dp)
                GoldButton("غيّر بيانات الاشتراك", { Live.forget(); onLoggedOut() }, filled = false)
            }
            else -> {
                val visible = remember(l, hiddenCh, hiddenCat) {
                    l.channels.filter { it.id !in hiddenCh && it.category !in hiddenCat }
                }
                val sections = remember(l, visible, hiddenCat) {
                    val counts = visible.groupingBy { it.category }.eachCount()
                    listOf(
                        "matches-mine" to "مبارياتي",
                        "matches-today" to "اليوم",
                        "matches-upcoming" to "القادمة",
                        "guide" to "الدليل",
                        "fav" to "المفضلة",
                        "recent" to "آخر القنوات",
                        "all" to "كل القنوات",
                    ) + l.categories
                        .filter { c -> c.id !in hiddenCat && (counts[c.id] ?: 0) > 0 }
                        .map { it.id to it.name } +
                        listOf("manage" to "رتّب القائمة")
                }
                LazyRow(
                    contentPadding = PaddingValues(start = if (tv) 48.dp else 18.dp, end = if (tv) 48.dp else 18.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = if (tv) 4.dp else 10.dp),
                ) {
                    items(sections, key = { it.first }) { (id, name) ->
                        val on = id == section && query.isBlank()
                        val locked = id in lockedCat
                        Focusable(
                            {
                                query = ""
                                if (locked && !unlocked && Live.hasLockPin) {
                                    pinFor = { section = id }
                                } else section = id
                            },
                            shape = RoundedCornerShape(50), lift = if (tv) 1f else 1.04f,
                            focusRequester = if (id == "matches-mine") entryFocus else null,
                        ) { focused ->
                            Row(
                                Modifier
                                    .background(
                                        if (on) Brush.linearGradient(listOf(Sport.Pink, Sport.Pink))
                                        else Brush.linearGradient(listOf(Sport.SurfaceHi, Sport.SurfaceHi)),
                                        RoundedCornerShape(50),
                                    )
                                    .border(1.dp, if (on) Sport.Pink else Color(0xFF2B2B30), RoundedCornerShape(50))
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (locked) Ic(Icons.Lock, 13.dp, if (on) Color.White else Sport.InkText)
                                Text(
                                    cleanChipName(name), maxLines = 1,
                                    color = if (on) Color.Black else Sport.InkText,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }

                notice?.let { msg ->
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, bottom = 8.dp)
                            .background(Sport.Surface, RoundedCornerShape(12.dp))
                            .border(1.dp, Sport.Amber, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(msg, color = Sport.InkText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Focusable({ notice = null }, shape = RoundedCornerShape(50), lift = 1.03f) {
                            Text("تمام", Modifier.background(Sport.SurfaceHi, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                                color = Sport.InkText, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    LaunchedEffect(msg) { delay(6000); if (notice == msg) notice = null }
                }
                val g = guide
                when {
                    query.isNotBlank() -> SearchResults(
                        l, g, query, bottom,
                        onOpen = { ch -> openChannel(visible, ch) },
                        onMatch = { m ->
                            if (m.programme.isLive(nowMs)) openChannel(visible, m.channel) else selectedMatch = m
                        },
                    )
                    section.startsWith("matches") -> MatchesView(
                        l, g, nowMs, bottom, guideLoading,
                        filter = section.removePrefix("matches-"),
                        onMatch = { m ->
                            if (m.programme.isLive(nowMs)) openChannel(visible, m.channel) else selectedMatch = m
                        },
                        onOpenChannel = { ch -> openChannel(visible, ch) },
                    )
                    section == "guide" -> GuideView(
                        l, g, visible, favs, nowMs, bottom, guideLoading,
                        onOpen = { ch -> openChannel(visible, ch) },
                        onProgramme = { ch, p ->
                            when {
                                p.isLive(nowMs) -> openChannel(visible, ch)
                                p.start > nowMs -> selectedMatch = Live.Match(ch, p)
                                ch.archiveDays > 0 -> {
                                    preview = null
                                    LivePlayerActivity.startCatchup(ctx, ch, p)
                                }
                            }
                        },
                    )
                    section == "manage" -> ManageView(
                        l, favs, hiddenCh, hiddenCat, lockedCh, lockedCat, bottom,
                        onFavs = { favs = it },
                        onHiddenCh = { hiddenCh = it; Live.hiddenChannels = it },
                        onHiddenCat = { hiddenCat = it; Live.hiddenCategories = it },
                        onLockedCh = { lockedCh = it; Live.lockedChannels = it },
                        onLockedCat = { lockedCat = it; Live.lockedCategories = it },
                        onChangeLogin = { Live.forget(); onLoggedOut() },
                    )
                    else -> {
                        val shown = when (section) {
                            "fav" -> favs.mapNotNull { id -> visible.firstOrNull { it.id == id } }
                            "recent" -> Live.recentChannels().mapNotNull { id -> visible.firstOrNull { it.id == id } }
                            "all" -> visible
                            else -> visible.filter { it.category == section }
                        }
                        if (tv) {
                            // Method 2 (Adnan's pick): a vertical channel list the
                            // remote zaps through with up/down alone, and a big
                            // 16:9 preview filling the rest of the screen.
                            Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(0.40f).fillMaxHeight()) {
                                    ChannelListTv(
                                        shown, g, favs, nowMs, bottom,
                                        emptyText = when (section) {
                                            "fav" -> "ما عندك مفضلة بعد. اضغط OK مطوّلاً على أي قناة فتثبت هنا."
                                            "recent" -> "ما شاهدت قنوات بعد."
                                            else -> "ما فيه قنوات بهالاختيار."
                                        },
                                        onOpen = { ch -> openChannel(shown, ch) },
                                        onFav = { ch ->
                                            val wasFav = ch.id in favs
                                            Live.toggleFavourite(ch.id); favs = Live.favourites()
                                            notice = if (wasFav) "أُزيلت «${ch.name}» من المفضلة" else "★ أُضيفت «${ch.name}» إلى المفضلة"
                                        },
                                        onFocus = { ch -> preview = ch },
                                    )
                                }
                                Column(
                                    Modifier.weight(0.60f).fillMaxHeight()
                                        .padding(start = 16.dp, end = 48.dp, top = 8.dp, bottom = 40.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    if (preview != null) {
                                        LivePreview(preview, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                                        Text(
                                            preview!!.name, color = Sport.InkText,
                                            style = MaterialTheme.typography.headlineSmall, maxLines = 2,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        )
                                        NowNext(preview!!, g, nowMs)
                                    } else {
                                        Box(
                                            Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                                .background(Color.Black, RoundedCornerShape(16.dp))
                                                .border(1.dp, Color(0xFF2B2B30), RoundedCornerShape(16.dp)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("مرّر على قناة للمعاينة", color = Sport.InkMuted, style = MaterialTheme.typography.bodyLarge)
                                        }
                                    }
                                }
                            }
                        } else {
                            ChannelGrid(
                                shown, g, favs, nowMs, bottom,
                                emptyText = when (section) {
                                    "fav" -> "ما عندك مفضلة بعد. اضغط النجمة ★ بجانب أي قناة فتثبت هنا."
                                    "recent" -> "ما شاهدت قنوات بعد."
                                    else -> "ما فيه قنوات بهالاختيار."
                                },
                                onOpen = { ch -> openChannel(shown, ch) },
                                onFav = { ch ->
                                    val wasFav = ch.id in favs
                                    Live.toggleFavourite(ch.id); favs = Live.favourites()
                                    notice = if (wasFav) "أُزيلت «${ch.name}» من المفضلة" else "★ أُضيفت «${ch.name}» إلى المفضلة · تلقاها في شريحة «المفضلة» فوق"
                                },
                                onFocus = {},
                            )
                        }
                    }
                }
            }
        }
    }

    selectedMatch?.let { m ->
        MatchSheet(
            m, nowMs,
            onDismiss = { selectedMatch = null },
            onOpenChannel = {
                selectedMatch = null
                lineup?.let { openChannel(it.channels, m.channel) }
            },
        )
    }
    pinFor?.let { act ->
        PinDialog(
            onDismiss = { pinFor = null },
            onOk = { unlocked = true; pinFor = null; act() },
        )
    }
}

@Composable
private fun PinDialog(onDismiss: () -> Unit, onOk: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val entryFr = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { entryFr.focusWithRetry() }
    fun submit() { if (Live.verifyLockPin(pin)) onOk() else wrong = true }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(Color(0xFF141416), RoundedCornerShape(22.dp)).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Ic(Icons.Lock, 26.dp, Sport.Pink)
            Text("هذي مقفلة برمز", color = Sport.InkText, style = MaterialTheme.typography.titleMedium)
            Field(pin, { pin = it.filter { c -> c.isDigit() }.take(8) }, "الرمز", onDone = { submit() }, numeric = true, secret = true, focusRequester = entryFr)
            if (wrong) Text("الرمز غلط", color = Color(0xFFFF8A8D), style = MaterialTheme.typography.bodySmall)
            GoldButton("افتح", { submit() }, fill = true)
            GoldButton("رجوع", onDismiss, filled = false, fill = true)
        }
    }
}

/** One match: teams/title, hour, channel, commentator when the guide names one. */
@Composable
private fun MatchCard(m: Live.Match, nowMs: Long, onClick: () -> Unit) {
    val tv = LocalIsTv.current
    val live = m.programme.isLive(nowMs)
    val ended = m.programme.end <= nowMs
    Focusable(onClick, shape = RoundedCornerShape(20.dp), lift = if (tv) 1f else 1.025f) { focused ->
        Column(
            Modifier.fillMaxWidth()
                .background(Sport.Surface, RoundedCornerShape(18.dp))
                .border(if (focused) 3.dp else 1.dp, if (focused) Sport.Pink else Color(0xFF2B2B30), RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Logo(m.channel, if (tv) 44.dp else 38.dp)
                Column(Modifier.weight(1f)) {
                    Text(m.programme.title, color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                    Text(m.channel.name, color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                when {
                    live -> Row(
                        Modifier.background(Color(0xFFE5484D).copy(alpha = 0.16f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(7.dp).background(Color(0xFFE5484D), CircleShape))
                        Text("مباشر الحين", color = Color(0xFFFF8A8D), style = MaterialTheme.typography.labelMedium)
                    }
                    ended -> Text("انتهت", color = Sport.InkMuted, style = MaterialTheme.typography.labelMedium)
                    else -> Text(countdownText(m.programme.start, nowMs), color = Sport.Pink, style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("الساعة ⁦${clock(m.programme.start)}⁩", color = Sport.InkText, style = MaterialTheme.typography.bodySmall)
                m.programme.commentator?.let {
                    Text(
                        "المعلق: $it",
                        color = Sport.Pink, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    )
                }
            }
            if (live) {
                Box(
                    Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.12f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(m.programme.progress(nowMs)).height(4.dp)
                            .background(Sport.Pink, RoundedCornerShape(50)),
                    )
                }
            }
        }
    }
}

/** Card-shaped placeholders while the schedule fills — never a black screen and a spinner. */
@Composable
private fun ScheduleSkeleton(bottom: Dp) {
    val tv = LocalIsTv.current
    LazyVerticalGrid(
        columns = if (tv) GridCells.Adaptive(380.dp) else GridCells.Fixed(1),
        contentPadding = PaddingValues(
            start = if (tv) 48.dp else 14.dp, end = if (tv) 16.dp else 14.dp,
            top = 8.dp, bottom = bottom + if (tv) 40.dp else 16.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("نجيب جدول المباريات…", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
        }
        items(6) { Skeleton(Modifier.fillMaxWidth().height(104.dp), RoundedCornerShape(16.dp)) }
    }
}

@Composable
private fun MatchesView(
    lineup: Live.Lineup, guide: Live.Guide?, nowMs: Long, bottom: Dp, loading: Boolean = false,
    filter: String = "mine",
    onMatch: (Live.Match) -> Unit,
    onOpenChannel: (Live.Channel) -> Unit = {},
) {
    val tv = LocalIsTv.current
    val ctx = LocalContext.current
    remember { Football.init(ctx); true }
    val leagues = remember { Football.followedLeagues() }
    val teams = remember { Football.followedTeams() }
    var football by remember { mutableStateOf(Football.peekMatches()) }
    var footballLoading by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Football.Match?>(null) }
    LaunchedEffect(Unit) {
        footballLoading = true
        Football.warmMatches(); if (football.isEmpty()) football = Football.peekMatches()
        runCatching { Football.matches(leagues, teams) { football = it } }
        footballLoading = false
    }

    // Channel + commentator for a football match, from the provider guide.
    val guideIndex by produceState(GuideIndex(null, null), lineup, guide) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { GuideIndex(lineup, guide) }
    }
    fun channelFor(m: Football.Match): Pair<Live.Channel, Live.Programme>? = guideIndex.channelFor(m)

    val leagueIds = leagues.map { it.id }.toSet()
    val teamNames = teams.map { it.name.lowercase() }.toSet()
    fun mine(m: Football.Match): Boolean =
        m.leagueId in leagueIds || m.home.lowercase() in teamNames || m.away.lowercase() in teamNames
    val shown = when (filter) {
        "today" -> football.filter { it.isToday(nowMs) }
        "upcoming" -> football.filter { it.start > nowMs && mine(it) }.sortedBy { it.start }
        else -> football.filter { mine(it) && it.start > nowMs - 130 * 60_000L }
    }.sortedWith(compareByDescending<Football.Match> { it.isLive(nowMs) }.thenBy { it.start })

    // Guide-only fallback, real match titles only (no Test Channel / End of Transmission).
    val guideMatches = remember(lineup, guide, nowMs / 60_000) {
        guide?.let { Live.matches(lineup, it, nowMs) }.orEmpty()
    }

    Column(Modifier.fillMaxSize()) {
        if (loading || footballLoading) {
            Text(
                "يحدّث…", color = Sport.InkMuted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = if (tv) 48.dp else 14.dp, vertical = 2.dp),
            )
        }
        when {
            shown.isNotEmpty() || footballLoading -> MatchList(
                shown, nowMs, bottom, footballLoading,
                channelFor = ::channelFor,
                onMatch = { m ->
                    val found = channelFor(m)
                    if (found != null && m.isLive(nowMs)) onOpenChannel(found.first)
                    else selected = m
                },
                leagues = leagues,
                channelKey = guideIndex,
                allMatches = football,
                emptyText = "تابع دوري أو نادي من قسم كرة القدم، وتطلع مبارياته هنا بنفس البطاقات والإحصائيات.",
            )
            guideMatches.isNotEmpty() -> LazyVerticalGrid(
                columns = if (tv) GridCells.Adaptive(380.dp) else GridCells.Fixed(1),
                contentPadding = PaddingValues(
                    start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "من دليل مزوّدك اليوم:",
                        color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                    )
                }
                items(guideMatches, key = { "${it.channel.id}-${it.programme.start}" }) { m ->
                    MatchCard(m, nowMs) { onMatch(m) }
                }
            }
            else -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text("ما فيه مباريات معروضة الحين.", color = Sport.InkText, textAlign = TextAlign.Center)
                VSpace(8.dp)
                Text(
                    "تابع دورياتك وأنديتك في قسم كرة القدم، وتظهر مبارياتها هنا وفي كرة القدم بنفس الشكل. القنوات الرياضية في «الكل».",
                    color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                )
            }
        }
    }

    selected?.let { m ->
        val cm = remember(m.id, guideIndex) { guideIndex.channelMatch(m) }
        MatchPage(
            m, nowMs, cm?.let { it.first to it.second },
            confidence = cm?.third ?: 0,
            channels = sportsChannels(lineup),
            onDismiss = { selected = null },
            onOpenChannel = { ch -> selected = null; onOpenChannel(ch) },
            onRemind = { ch ->
                Live.toggleReminder(Live.Reminder(ch.id, ch.name, "${m.home} × ${m.away}", m.start))
            },
        )
    }
}

/** A match that has not started: countdown, commentator, reminder and a muted preview. */
@Composable
private fun MatchSheet(m: Live.Match, nowMs: Long, onDismiss: () -> Unit, onOpenChannel: () -> Unit) {
    var reminded by remember(m.channel.id, m.programme.start) {
        mutableStateOf(Live.hasReminder(m.channel.id, m.programme.start))
    }
    val tv = LocalIsTv.current
    val entryFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (tv) entryFr.focusWithRetry() }
    val maxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.92f).dp
    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = !tv),
    ) {
        Column(
            Modifier.widthIn(max = if (tv) 760.dp else 560.dp).fillMaxWidth(if (tv) 0.9f else 1f)
                .heightIn(max = maxH)
                .background(Color(0xFF141416), RoundedCornerShape(22.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          // Content scrolls under a capped height; the actions stay pinned
          // below it, so رجوع is always on screen and reachable by remote.
          Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Logo(m.channel, 48.dp)
                Column(Modifier.weight(1f)) {
                    Text(m.programme.title, color = Sport.InkText, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                    Text(m.channel.name, color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
            Text("الساعة ⁦${clock(m.programme.start)}⁩ · ${countdownText(m.programme.start, nowMs)}", color = Sport.Pink, style = MaterialTheme.typography.bodyMedium)
            m.programme.commentator?.let {
                Text(
                    "المعلق: $it",
                    color = Sport.InkText, style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (m.programme.desc.isNotBlank()) {
                Text(m.programme.desc, color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 3)
            }
            // On TV the preview is a focus stop, so the remote can scroll the
            // capped content down to it and on to the pinned actions.
            @Composable
            fun PreviewBlock() {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LivePreview(m.channel, Modifier.fillMaxWidth().height(if (tv) 220.dp else 190.dp))
                    Text("المعاينة صامتة، وتاخذ اتصال من اشتراكك وهي شغالة.", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (tv) Focusable({}, shape = RoundedCornerShape(16.dp), lift = 1f) { PreviewBlock() } else PreviewBlock()
          }
            GoldButton(
                if (reminded) "التذكير مضبوط ✓" else "ذكّرني قبلها بخمس دقايق",
                {
                    reminded = Live.toggleReminder(
                        Live.Reminder(m.channel.id, m.channel.name, m.programme.title, m.programme.start),
                    )
                },
                fill = true,
                focusRequester = entryFr,
            )
            GoldButton("افتح القناة الحين", onOpenChannel, filled = false, fill = true)
            GoldButton("رجوع", onDismiss, filled = false, fill = true)
        }
    }
}

/** The guide: each channel with now/next/later, times and the current programme's progress. */
@Composable
private fun GuideView(
    lineup: Live.Lineup, guide: Live.Guide?, visible: List<Live.Channel>,
    favs: List<Long>, nowMs: Long, bottom: Dp, loading: Boolean = false,
    onOpen: (Live.Channel) -> Unit,
    onProgramme: (Live.Channel, Live.Programme) -> Unit,
) {
    val tv = LocalIsTv.current
    if (guide == null || (loading && guide.byChannel.values.all { it.isEmpty() })) {
        ScheduleSkeleton(bottom)
        return
    }
    val rows = remember(visible, guide, favs) {
        val favSet = favs.toSet()
        visible.filter { guide.of(it.id).isNotEmpty() }
            .sortedWith(compareByDescending<Live.Channel> { it.id in favSet }.thenBy { it.num })
    }
    if (rows.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text("مزوّدك ما يعطي دليل برامج لقنواتك.", color = Sport.InkText, textAlign = TextAlign.Center)
            VSpace(8.dp)
            Text("القنوات تشتغل عادي من «الكل» والمفضلة.", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(rows, key = { it.id }) { ch ->
            val programmes = guide.upcoming(ch.id, nowMs).take(4)
            val past = guide.of(ch.id).filter { it.end <= nowMs }.takeLast(1)
            Column(
                Modifier.fillMaxWidth().background(Color(0xFF141416), RoundedCornerShape(18.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Focusable({ onOpen(ch) }, shape = RoundedCornerShape(12.dp), lift = 1.01f) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Logo(ch, 42.dp)
                        Text(ch.name, color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.weight(1f))
                        if (ch.num > 0) Text("⁦${ch.num}⁩", color = Sport.InkMuted, style = MaterialTheme.typography.labelMedium)
                    }
                }
                (past + programmes).forEach { p ->
                    val live = p.isLive(nowMs)
                    val ended = p.end <= nowMs
                    Focusable({ onProgramme(ch, p) }, shape = RoundedCornerShape(10.dp), lift = 1.01f) {
                        Column(
                            Modifier.fillMaxWidth()
                                .background(
                                    if (live) Sport.Pink.copy(alpha = 0.12f) else Color(0xFF1C1C20),
                                    RoundedCornerShape(10.dp),
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "⁦${clock(p.start)}⁩ – ⁦${clock(p.end)}⁩",
                                    color = if (live) Sport.Pink else Sport.InkMuted,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    p.title, color = if (ended) Sport.InkMuted else Sport.InkText,
                                    style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                when {
                                    live -> Text("الحين", color = Color(0xFFFF8A8D), style = MaterialTheme.typography.labelMedium)
                                    ended && ch.archiveDays > 0 -> Text("شاهد اللي فات", color = Sport.Pink, style = MaterialTheme.typography.labelMedium)
                                    ended -> Text("انتهى", color = Sport.InkMuted, style = MaterialTheme.typography.labelMedium)
                                    else -> Text(countdownText(p.start, nowMs), color = Sport.InkMuted, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            p.commentator?.let {
                                Text("المعلق: $it", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                            if (live) {
                                Box(
                                    Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50))
                                        .background(Color.White.copy(alpha = 0.12f)),
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth(p.progress(nowMs)).height(4.dp)
                                            .background(Sport.Pink, RoundedCornerShape(50)),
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

@Composable
private fun SearchResults(
    lineup: Live.Lineup, guide: Live.Guide?, query: String, bottom: Dp,
    onOpen: (Live.Channel) -> Unit, onMatch: (Live.Match) -> Unit,
) {
    val tv = LocalIsTv.current
    val q = query.trim()
    val channels = remember(lineup, q) {
        lineup.channels.filter { it.name.contains(q, ignoreCase = true) || it.num.toString() == q }
    }
    val programmes = remember(lineup, guide, q) {
        guide?.let { Live.searchProgrammes(lineup, it, q) }.orEmpty()
    }
    val nowMs = System.currentTimeMillis()
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (programmes.isNotEmpty()) {
            item { SectionTitle("برامج ومباريات") }
            items(programmes, key = { "p-${it.channel.id}-${it.programme.start}" }) { m ->
                MatchCard(m, nowMs) { onMatch(m) }
            }
        }
        if (channels.isNotEmpty()) {
            item { SectionTitle("قنوات") }
            items(channels, key = { "c-${it.id}" }) { ch ->
                ChannelRow(ch, guide, false, nowMs, onOpen = { onOpen(ch) }, onFav = {})
            }
        }
        if (channels.isEmpty() && programmes.isEmpty()) {
            item {
                Text(
                    "ما لقينا شيء بهالاسم. جرّب اسم القناة أو المباراة أو رقم القناة.",
                    color = Sport.InkMuted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Arrange the lineup: subscription state, favourite order, hidden and locked, lock PIN. */
@Composable
private fun ManageView(
    lineup: Live.Lineup, favs: List<Long>,
    hiddenCh: Set<Long>, hiddenCat: Set<String>,
    lockedCh: Set<Long>, lockedCat: Set<String>,
    bottom: Dp,
    onFavs: (List<Long>) -> Unit,
    onHiddenCh: (Set<Long>) -> Unit,
    onHiddenCat: (Set<String>) -> Unit,
    onLockedCh: (Set<Long>) -> Unit,
    onLockedCat: (Set<String>) -> Unit,
    onChangeLogin: () -> Unit,
) {
    val tv = LocalIsTv.current
    var pin by remember { mutableStateOf("") }
    var pinMsg by remember { mutableStateOf<String?>(null) }
    var chQuery by remember { mutableStateOf("") }
    val sub = Live.subscription
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().background(Color(0xFF141416), RoundedCornerShape(18.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("اشتراكك", color = Sport.InkText, style = MaterialTheme.typography.titleSmall)
                if (sub == null) {
                    Text("حالة الاشتراك تظهر بعد أول تحديث للقنوات.", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
                } else {
                    sub.status?.let { Text("الحالة: $it", color = Sport.InkText, style = MaterialTheme.typography.bodyMedium) }
                    sub.expDate?.let {
                        Text(
                            "يخلص: ⁦${SimpleDateFormat("d MMMM yyyy", Locale("ar")).format(Date(it))}⁩",
                            color = Sport.InkText, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (sub.maxConnections != null) {
                        Text(
                            "الاتصالات: ⁦${sub.activeConnections ?: 0}⁩ من ⁦${sub.maxConnections}⁩ شغالة",
                            color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "المعاينة والشاشتين والتسجيل ياخذون اتصالات إضافية.",
                            color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (sub.trial) Text("اشتراك تجريبي", color = Sport.Pink, style = MaterialTheme.typography.bodySmall)
                }
                VSpace(6.dp)
                GoldButton("غيّر بيانات الاشتراك", onChangeLogin, filled = false)
            }
        }
        if (favs.isNotEmpty()) {
            item { SectionTitle("ترتيب المفضلة") }
            items(favs, key = { "fav-$it" }) { id ->
                val ch = lineup.channels.firstOrNull { it.id == id } ?: return@items
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF141416), RoundedCornerShape(16.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Logo(ch, 40.dp)
                    Text(ch.name, color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.weight(1f))
                    Focusable({ Live.moveFavourite(id, -1); onFavs(Live.favourites()) }, shape = CircleShape) {
                        Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { Ic(Icons.Up, 18.dp) }
                    }
                    Focusable({ Live.moveFavourite(id, 1); onFavs(Live.favourites()) }, shape = CircleShape) {
                        Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { Ic(Icons.Down, 18.dp) }
                    }
                }
            }
        }
        item { SectionTitle("التصنيفات: إخفاء وقفل") }
        items(lineup.categories, key = { "cat-${it.id}" }) { cat ->
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF141416), RoundedCornerShape(16.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(cat.name, color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.weight(1f))
                ToggleChip("مخفية", cat.id in hiddenCat) {
                    onHiddenCat(if (cat.id in hiddenCat) hiddenCat - cat.id else hiddenCat + cat.id)
                }
                ToggleChip("مقفلة", cat.id in lockedCat) {
                    onLockedCat(if (cat.id in lockedCat) lockedCat - cat.id else lockedCat + cat.id)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("قنوات: إخفاء وقفل")
                Field(chQuery, { chQuery = it }, "دوّر قناة عشان تخفيها أو تقفلها", onDone = {}, arabic = true, center = false, light = true)
            }
        }
        val found = if (chQuery.isBlank()) emptyList()
        else lineup.channels.filter { it.name.contains(chQuery.trim(), ignoreCase = true) }.take(60)
        items(found, key = { "ch-${it.id}" }) { ch ->
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF141416), RoundedCornerShape(16.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Logo(ch, 40.dp)
                Text(ch.name, color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.weight(1f))
                ToggleChip("مخفية", ch.id in hiddenCh) {
                    onHiddenCh(if (ch.id in hiddenCh) hiddenCh - ch.id else hiddenCh + ch.id)
                }
                ToggleChip("مقفلة", ch.id in lockedCh) {
                    onLockedCh(if (ch.id in lockedCh) lockedCh - ch.id else lockedCh + ch.id)
                }
            }
        }
        item {
            Column(
                Modifier.fillMaxWidth().background(Color(0xFF141416), RoundedCornerShape(18.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("رمز قفل القنوات", color = Sport.InkText, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (Live.hasLockPin) "فيه رمز مضبوط. اكتب رمز جديد عشان تغيّره."
                    else "حط رمز عشان القنوات والتصنيفات المقفلة تطلب إذنك قبل ما تفتح.",
                    color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                )
                Field(pin, { pin = it.filter { c -> c.isDigit() }.take(8) }, "رمز من ٤ أرقام أو أكثر", onDone = {}, numeric = true, secret = true)
                pinMsg?.let { Text(it, color = Sport.Pink, style = MaterialTheme.typography.bodySmall) }
                GoldButton("احفظ الرمز", {
                    if (pin.length >= 4) {
                        Live.setLockPin(pin)
                        pin = ""
                        pinMsg = "انحفظ الرمز."
                    } else pinMsg = "الرمز قصير، خلّه ٤ أرقام أو أكثر."
                })
            }
        }
    }
}

@Composable
private fun ToggleChip(text: String, on: Boolean, onClick: () -> Unit) {
    Focusable(onClick, shape = RoundedCornerShape(50), lift = 1.04f) {
        Text(
            text, maxLines = 1,
            modifier = Modifier.background(if (on) Sport.Pink else Sport.SurfaceHi, RoundedCornerShape(50))
                .padding(horizontal = 13.dp, vertical = 7.dp),
            color = if (on) Color.Black else Sport.InkText,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** TV method 2: one vertical list, up/down zapping, focus always visible. */
@Composable
private fun ChannelListTv(
    shown: List<Live.Channel>, guide: Live.Guide?, favs: List<Long>, nowMs: Long, bottom: Dp,
    emptyText: String,
    onOpen: (Live.Channel) -> Unit,
    onFav: (Live.Channel) -> Unit,
    onFocus: (Live.Channel) -> Unit,
) {
    val currentId = remember(shown) { Live.lastChannel }
    val currentIndex = shown.indexOfFirst { it.id == currentId }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = if (currentIndex > 0) currentIndex else 0,
    )
    LaunchedEffect(Unit) {
        if (currentIndex >= 0) runCatching { listState.scrollToItem(currentIndex) }
    }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 48.dp, end = 8.dp, top = 8.dp, bottom = bottom + 40.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (shown.isEmpty()) item(key = "empty") {
            Text(emptyText, color = Sport.InkMuted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center)
        }
        items(shown, key = { it.id }) { ch ->
            ChannelListRowTv(
                ch, guide, fav = ch.id in favs, nowMs, current = ch.id == currentId,
                onOpen = { onOpen(ch) }, onFav = { onFav(ch) }, onFocus = { onFocus(ch) },
            )
        }
    }
}

@Composable
private fun ChannelListRowTv(
    ch: Live.Channel, guide: Live.Guide?, fav: Boolean, nowMs: Long,
    current: Boolean = false,
    onOpen: () -> Unit, onFav: () -> Unit, onFocus: () -> Unit,
) {
    Focusable(onOpen, shape = RoundedCornerShape(14.dp), lift = 1f, onLongClick = onFav, onFocus = onFocus) { focused ->
        Row(
            // Fixed height so zapping never re-lays-out the list under the remote.
            Modifier.fillMaxWidth().height(68.dp)
                .background(if (focused) Sport.SurfaceHi else Sport.Surface, RoundedCornerShape(14.dp))
                .border(
                    if (focused || current) 3.dp else 1.dp,
                    if (focused) Sport.Pink else if (current) Sport.Amber else Color(0xFF2B2B30),
                    RoundedCornerShape(14.dp),
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Logo(ch, 44.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    ch.name, color = Sport.InkText,
                    style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                val cur = guide?.current(ch.id, nowMs)
                if (cur != null) Text(
                    cur.title, color = Sport.InkMuted,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            if (current) Text(
                "● آخر قناة", color = Color.Black,
                modifier = Modifier.background(Sport.Amber, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
            )
            if (Live.isLocked(ch)) Ic(Icons.Lock, 15.dp, Sport.InkMuted)
            Ic(Icons.Star, 18.dp, if (fav) Sport.Amber else Sport.InkMuted)
            if (ch.num > 0) Text("⁦${ch.num}⁩", color = Sport.InkMuted, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ChannelGrid(
    shown: List<Live.Channel>, guide: Live.Guide?, favs: List<Long>, nowMs: Long, bottom: Dp,
    emptyText: String,
    onOpen: (Live.Channel) -> Unit,
    onFav: (Live.Channel) -> Unit,
    onFocus: (Live.Channel) -> Unit,
) {
    val tv = LocalIsTv.current
    val currentId = remember(shown) { Live.lastChannel }
    val currentIndex = shown.indexOfFirst { it.id == currentId }
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = if (currentIndex > 0) currentIndex else 0,
    )
    // Scroll to the last-watched channel on entry only. Keying this on `shown`
    // re-ran it on every guide/lineup refresh and yanked the grid away from
    // wherever the remote had got to.
    LaunchedEffect(Unit) {
        if (currentIndex >= 0) runCatching { gridState.scrollToItem(currentIndex) }
    }
    LazyVerticalGrid(
        state = gridState,
        columns = if (tv) GridCells.Fixed(4) else GridCells.Fixed(1),
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(if (tv) 14.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(if (tv) 14.dp else 2.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (shown.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
            Text(emptyText, color = Sport.InkMuted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center)
        }
        items(shown, key = { it.id }) { ch ->
            val fav = ch.id in favs
            if (tv) {
                ChannelCard(ch, guide, fav, nowMs, current = ch.id == currentId, onOpen = { onOpen(ch) }, onFav = { onFav(ch) }, onFocus = { onFocus(ch) })
            } else {
                ChannelRow(ch, guide, fav, nowMs, current = ch.id == currentId, onOpen = { onOpen(ch) }, onFav = { onFav(ch) })
            }
        }
    }
}

@Composable
private fun Logo(ch: Live.Channel, size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(14.dp))
            .background(Sport.SurfaceHi)
            .border(1.dp, Color(0xFF2B2B30), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (ch.logo != null) AsyncImage(
            model = coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                .data(ch.logo).size(144).crossfade(false).build(),
            contentDescription = null, modifier = Modifier.fillMaxSize().padding(5.dp),
        )
        else Text(ch.name.take(2), color = Sport.InkText.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun NowNext(ch: Live.Channel, guide: Live.Guide?, nowMs: Long) {
    val cur = guide?.current(ch.id, nowMs)
    val next = guide?.upcoming(ch.id, nowMs)?.firstOrNull { it.start > nowMs }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (cur != null) {
            Text("الحين: ${cur.title}", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            Box(
                Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.12f)),
            ) {
                Box(
                    Modifier.fillMaxWidth(cur.progress(nowMs)).height(3.dp)
                        .background(Sport.Pink, RoundedCornerShape(50)),
                )
            }
        }
        if (next != null) {
            Text(
                "بعده ⁦${clock(next.start)}⁩: ${next.title}",
                color = Sport.InkMuted.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1,
            )
        }
    }
}

@Composable
private fun ChannelRow(
    ch: Live.Channel, guide: Live.Guide?, fav: Boolean, nowMs: Long,
    current: Boolean = false,
    onOpen: () -> Unit, onFav: () -> Unit,
) {
    Focusable(onOpen, shape = RoundedCornerShape(12.dp), lift = 1f, ring = false, onLongClick = onFav) {
        Row(
            Modifier.fillMaxWidth()
                .background(if (current) Sport.SurfaceHi else Color.Transparent, RoundedCornerShape(12.dp))
                .border(if (current) 2.dp else 0.dp, if (current) Sport.Pink else Color.Transparent, RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Logo(ch, 46.dp)
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.name, color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    if (ch.num > 0) Text("⁦${ch.num}⁩", color = Sport.InkMuted, style = MaterialTheme.typography.labelMedium)
                    if (Live.isLocked(ch)) Ic(Icons.Lock, 13.dp, Sport.InkMuted)
                    if (current) Text(
                        "● آخر قناة", color = Color.Black,
                        modifier = Modifier.background(Sport.Pink, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                NowNext(ch, guide, nowMs)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Focusable(onFav, shape = CircleShape, lift = 1.1f, ring = false) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Ic(Icons.Star, 20.dp, if (fav) Sport.Amber else Sport.InkMuted)
                    }
                }
                Text(if (fav) "مفضلة ✓" else "فضّلها", color = if (fav) Sport.Amber else Sport.InkMuted, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ChannelCard(
    ch: Live.Channel, guide: Live.Guide?, fav: Boolean, nowMs: Long,
    current: Boolean = false,
    onOpen: () -> Unit, onFav: () -> Unit, onFocus: () -> Unit,
) {
    Focusable(onOpen, shape = RoundedCornerShape(18.dp), lift = 1f, onLongClick = onFav, onFocus = onFocus) { focused ->
        Column(
            // Fixed height: the focus hint and the now/next lines come and go
            // with focus and guide data, and a card that grows re-lays-out the
            // whole grid under the remote on every step.
            Modifier.fillMaxWidth().height(148.dp)
                .background(
                    Brush.linearGradient(listOf(if (focused) Sport.SurfaceHi else Sport.Surface, if (focused) Sport.SurfaceHi else Sport.Surface)),
                    RoundedCornerShape(20.dp),
                )
                .border(
                    if (focused || current) 3.dp else 1.dp,
                    if (focused) Sport.Pink else if (current) Sport.Amber else Color(0xFF2B2B30),
                    RoundedCornerShape(20.dp),
                )
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(ch, 44.dp)
                Spacer(Modifier.weight(1f))
                if (ch.num > 0) Text("⁦${ch.num}⁩", color = Sport.InkMuted, style = MaterialTheme.typography.labelLarge)
                if (Live.isLocked(ch)) {
                    Spacer(Modifier.width(6.dp))
                    Ic(Icons.Lock, 15.dp, Sport.InkMuted)
                }
                Spacer(Modifier.width(6.dp))
                Ic(Icons.Star, 18.dp, if (fav) Sport.Amber else Sport.InkMuted)
                if (current) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "● آخر قناة", color = Color.Black,
                        modifier = Modifier.background(Sport.Amber, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            VSpace(10.dp)
            Text(ch.name, color = Sport.InkText, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            NowNext(ch, guide, nowMs)
            if (focused) Text(
                if (fav) "★ مفضلة" else "OK مطوّلاً للتفضيل ★",
                color = Sport.Amber, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
