package com.fivebroz.android.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fivebroz.android.data.Api
import androidx.compose.runtime.key
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Home
import com.fivebroz.android.data.Prefs
import com.fivebroz.android.data.Preview
import com.fivebroz.android.data.ResumeItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.horizontalScroll
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import java.util.Calendar

/** Title artwork already looked up this session (null = the title has none). */
private val logoCache = HashMap<String, String?>()

internal fun greeting(): String {
    val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when {
        h < 5 -> "ليلة سعيدة"
        h < 12 -> "صباح الخير"
        h < 18 -> "مساء النور"
        else -> "مساء الخير"
    }
}

private fun top10Title(kids: Boolean, family: Boolean) = when {
    kids -> "أفضل 10 للأطفال"
    family -> "أفضل 10 للعائلة"
    else -> "أفضل 10 اليوم"
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (Preview) -> Unit, onGo: (Tab) -> Unit = {}, onProfile: () -> Unit) {
    val kids = Prefs.profileKids
    val family = kids || Prefs.profileFamily
    val tvDevice = LocalIsTv.current
    // Open instantly on what this device saw last time; the fresh page replaces it a moment later.
    // Tabs (not on family/kids profiles, whose home is already one gentle kind of thing)
    var tab by remember { mutableStateOf(if (family || Prefs.homeTab in Prefs.hiddenTabs) "" else Prefs.homeTab) }
    var home by remember { mutableStateOf<Home?>(Api.cachedHome(family, tab)) }
    var failed by remember { mutableStateOf(false) }
    // starts from the last list read (this run of the app), never blank while it's being read again
    var resume by remember { mutableStateOf(LastResume.items) }
    // derived once per «كمّل» list, not re-mapped on every recomposition / effect key
    val resumeItems = remember(resume) { resume.map { it.item } }
    val resumeHeadIds = remember(resume) { resume.map { it.item.id }.take(2) }
    var attempt by remember { mutableStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(family, attempt, tab, com.fivebroz.android.data.Connectivity.back) {
        failed = false
        try {
            home = Api.home(family, tab)
        } catch (_: Exception) {
            if (home == null) failed = true
        }
        refreshing = false
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(attempt, ItemEvents.resumeVersion, com.fivebroz.android.data.Connectivity.back) {
        // a failed or slow read keeps the row as it was (it used to empty «كمّل» until the app was reopened),
        // and tries again a little later
        var got = Db.continueWatchingOrNull()
        if (got == null) { kotlinx.coroutines.delay(4000); got = Db.continueWatchingOrNull() }
        if (got != null) { resume = got; LastResume.items = got }
        // the TV's own "Continue watching" row follows this profile's
        if (tvDevice) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.fivebroz.android.player.WatchNext.sync(ctx.applicationContext, resume) }
    }
    // Rows from the household's addons (not on kids profiles: addon catalogs aren't filtered).
    var addonRows by remember { mutableStateOf<List<com.fivebroz.android.data.Row>>(emptyList()) }
    LaunchedEffect(attempt, ItemEvents.libraryVersion) {
        if (kids || tab.isNotBlank()) return@LaunchedEffect
        // TV: secondary waves wait until the first screen has settled and the remote answers;
        // firing them all at once on a weak TV is what froze it. Phone timing unchanged.
        if (tvDevice) delay(3500)
        addonRows = Api.traktRows() + Api.addonRows()
    }
    // "Because you watched …": titles like the ones this profile is in the middle of.
    var personal by remember { mutableStateOf<List<com.fivebroz.android.data.Row>>(emptyList()) }
    LaunchedEffect(resumeHeadIds) {
        if (tab.isNotBlank()) return@LaunchedEffect
        if (tvDevice) delay(5500)
        if (kids) { personal = listOfNotNull(Api.momentRow(true)); return@LaunchedEffect }
        val (likedId, disliked) = Db.ratingTaste()
        val watched = resume.distinctBy { it.item.id }.take(2).mapNotNull { r ->
            val d = runCatching { Api.detail(r.item.type, r.item.id) }.getOrNull() ?: return@mapNotNull null
            d.related.filter { it.id !in disliked }.takeIf { it.size >= 4 }?.let { com.fivebroz.android.data.Row("لأنك شاهدت ${d.base.name}", it) }
        }
        // the newest title they rated well (after a film, «وش رايك فيه؟»): more like it
        val liked = likedId?.takeIf { id -> resume.none { it.item.id == id } }?.let { id ->
            val d = runCatching { Api.detail("movie", id) }.getOrNull() ?: runCatching { Api.detail("series", id) }.getOrNull()
            if (d == null) null
            else d.related.filter { it.id !in disliked }.takeIf { it.size >= 4 }?.let { com.fivebroz.android.data.Row("لأنه عجبك ${d.base.name}", it) }
        }
        // a row for the moment of the day, by this device's clock
        val moment = Api.momentRow(Prefs.profileFamily)
        personal = listOfNotNull(moment) + watched + listOfNotNull(liked)
    }
    // dedupe/sort of every row is real work: only when its inputs actually change,
    // not on every recomposition (focus moves, dots, …) — that churn starved the remote on TV.
    val shown = remember(home, personal, addonRows, tab, Prefs.hiddenRows, Prefs.rowOrder) { home?.let { h ->
        // The person's own row order and hidden rows (Settings → الرئيسية).
        val hidden = Prefs.hiddenRows
        val order = Prefs.rowOrder
        val rows = (if (tab.isBlank()) personal + h.rows + addonRows else h.rows).filter { it.title !in hidden }
            .sortedBy { r -> order.indexOf(r.title).let { if (it < 0) Int.MAX_VALUE else it } }
        // Less to wade through: a title shows once on the page; rows left with too little go.
        val seen = HashSet<String>().apply { h.heroes.forEach { add(it.id) }; h.top10.forEach { add(it.id) } }
        val deduped = rows.mapNotNull { r ->
            val fresh = r.items.filter { seen.add(it.id) }
            if (fresh.size >= 4) r.copy(items = fresh) else null
        }
        // The first row is landscape (backdrop + wordmark), the way Apple TV opens its pages.
        h.copy(rows = deduped.mapIndexed { i, r -> if (i == 0 && r.style != "wide") r.copy(style = "wide") else r })
    } }
    LaunchedEffect(home, addonRows) { home?.let { h -> lastRowTitles = (h.rows + addonRows).map { it.title } } }
    // «ترشيحات الأعضاء»: on each visit home, and after something is watched or recommended
    LaunchedEffect(ItemEvents.resumeVersion, MemberRecs.version) {
        if (com.fivebroz.android.data.Prefs.profileKids) { MemberRecs.items = emptyList(); return@LaunchedEffect }
        if (tvDevice) delay(2500)
        MemberRecs.items = Db.recsForMe()
    }
    // the avatar's gold dot: this week's new episodes of series this profile follows
    LaunchedEffect(home, resume, ItemEvents.libraryVersion) {
        val h = home ?: return@LaunchedEffect
        if (tab.isNotBlank()) return@LaunchedEffect
        val fresh = h.rows.firstOrNull { it.title.startsWith("حلقات جديدة") }?.items.orEmpty()
        if (fresh.isEmpty()) { NewEpisodes.items = emptyList(); return@LaunchedEffect }
        if (tvDevice) delay(7000) // just the avatar's dot: last of the secondary waves on TV
        val followed = (runCatching { Db.library() }.getOrDefault(emptyList()).filter { it.type == "series" } + resumeItems.filter { it.type == "series" })
        fun key(n: String) = n.lowercase().filter { it.isLetterOrDigit() }
        val ids = followed.map { it.id }.toSet()
        val names = followed.map { key(it.name) }.filter { it.isNotBlank() }.toSet()
        NewEpisodes.items = fresh.filter { it.id in ids || key(it.name) in names }
    }
    // Fetch the likeliest next taps ahead, so their pages open with nothing to wait for.
    LaunchedEffect(home, resume) {
        val h = home ?: return@LaunchedEffect
        // TV: ~14 detail prefetches are the heaviest secondary wave — late, and spread out,
        // so they never land together on the weak chip while the remote is moving.
        kotlinx.coroutines.delay(if (tvDevice) 9000 else 1500)
        (resumeItems.take(4) + h.heroes.take(5) + h.top10.take(5)).distinctBy { it.id }
            .forEachIndexed { i, it -> if (tvDevice && i > 0) delay(500); Api.prefetchDetail(it.type, it.id) }
    }
    // Coming back from the player: refresh continue watching.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { ItemEvents.resumeVersion++ }

    if (failed) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("تعذّر تحميل المحتوى. تأكد من الاتصال بالإنترنت.", color = C.Muted)
                VSpace(16.dp)
                GoldButton("إعادة المحاولة", { attempt++ })
            }
        }
        return
    }
    val onTab: ((String) -> Unit)? = if (family) null else { t ->
        if (t != tab) {
            tab = t
            Prefs.homeTab = t
            home = Api.cachedHome(family, t) // instant if seen before; otherwise the skeleton
        }
    }
    if (LocalIsTv.current) TvHome(shown, resume, kids, family, onOpen, tab, onTab)
    else {
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshing = true; attempt++ },
        ) { PhoneHome(shown, resume, kids, family, onOpen, onProfile, tab, onTab, onRefresh = { refreshing = true; attempt++ }, onGo = onGo) }
    }
}

// ---------------------------------------------------------------- phone

@Composable
private fun PhoneHome(
    home: Home?,
    resume: List<ResumeItem>,
    kids: Boolean,
    family: Boolean,
    onOpen: (Preview) -> Unit,
    onProfile: () -> Unit,
    tab: String = "",
    onTab: ((String) -> Unit)? = null,
    onRefresh: () -> Unit = {},
    onGo: (Tab) -> Unit = {},
) {
    val g = gutter()
    val list = rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val tablet = LocalIsTablet.current
    val cfg = LocalConfiguration.current
    // Phones get a tall poster; tablets a wide cinematic banner.
    val heroH = if (tablet) (cfg.screenWidthDp * 0.56f).coerceAtMost(cfg.screenHeightDp * 0.74f).dp
    // Edge to edge, and still short enough that "كمّل" peeks in below without scrolling.
    else minOf(cfg.screenWidthDp * 1.4f, cfg.screenHeightDp * 0.66f).dp
    val heroPx = with(LocalDensity.current) { heroH.toPx() }
    // how far the top (wordmark, kind, picture) has gone up with the page
    val hiddenPx by remember {
        derivedStateOf { if (list.firstVisibleItemIndex > 0) 100_000f else list.firstVisibleItemScrollOffset.toFloat() }
    }
    val solid by remember {
        derivedStateOf {
            if (list.firstVisibleItemIndex > 0) 1f
            else (list.firstVisibleItemScrollOffset / (heroPx * 0.35f)).coerceIn(0f, 1f)
        }
    }

    // Ambient glow: the page beneath the hero takes on the colour of the title showing.
    var heroItem by remember { mutableStateOf<Preview?>(null) }
    // Kids get a brighter, playful night sky; everyone else the hero's colour.
    val kidsSky = Brush.verticalGradient(0f to Color(0xFF3A2B70), 0.45f to Color(0xFF15405A), 1f to C.Ink950)
    // Phones: what you left half-way is the first thing you see.
    val resumeHero = !tablet && resume.isNotEmpty()
    val amb = rememberAmbient(
        if (resumeHero) resume.first().item.let { it.background ?: it.poster } else heroItem?.let { it.posterClean ?: it.background ?: it.poster },
    )
    Box(
        Modifier.fillMaxSize().drawBehind {
            if (kids) drawRect(kidsSky) else drawRect(amb)
        },
    ) {
        var picking by remember { mutableStateOf(false) }
        LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
            item("hero") {
                Box {
                    if (home == null) Skeleton(Modifier.fillMaxWidth().height(heroH), RectShape)
                    else if (resumeHero) ContinueHero(resume.first(), if (kids) C.Ink950 else amb, false)
                    else if (home.heroes.isNotEmpty()) PhoneHero(home.heroes, heroH, tablet, onOpen, if (kids) Color.Black else amb, kids) { heroItem = it }
                    else Spacer(Modifier.statusBarsPadding().height(110.dp))
                }
            }
            if (home == null) {
                item("sk") { SkeletonRows(g) }
            } else {
                item("health") { HealthNotice(g) }
                item("pick") { PickCard(g) { picking = true } }
                item("night") { MovieNightCard(g, onOpen) }
                if (resumeHero) { if (resume.size > 1) item("resume") { ContinueRow(resume.drop(1), g, title = "وكمّل بعدها") } }
                else if (resume.isNotEmpty()) item("resume") { ContinueRow(resume, g) }
                if (MemberRecs.items.isNotEmpty() && tab.isBlank()) item("recs") { RecsRow(g, onOpen) }
                item("recap") { YearRecapCard(g, onOpen = onOpen) }
                item("onthisday") { OnThisDayCard(g, onOpen) }
                item("more") { MoreTiles(g) { onGo(Tab.Tonight) } }
                if (home.top10.isNotEmpty()) item("top10") {
                    PosterRow(top10Title(kids, family), home.top10, onOpen, g, ranked = true)
                }
                if (home.genres.isNotEmpty()) item("genres") { GenreRow(home.genres, g) { LocalGenreNav.value?.invoke(it) } }
                home.rows.forEachIndexed { i, row ->
                    // contentType lets rows scrolled away be reused for the rows coming in
                    item("row$i", contentType = if (row.style == "wide") "wide-row" else "row") { PosterRow(row.title, row.items, onOpen, g, wide = row.style == "wide", more = row.more) }
                }
                item("end") { VSpace(if (LocalIsTablet.current) 28.dp else BottomBarSpace) }
            }
        }
        PhoneHeader(
            { hiddenPx }, onProfile,
            kind = onTab?.let { t -> { KindPicker(tab, t) } },
            onLogo = { scope.launch { list.animateScrollToItem(0) } },
            onLogoLong = { scope.launch { list.animateScrollToItem(0) }; onRefresh() },
            newDot = NewEpisodes.items.isNotEmpty() || MemberRecs.items.isNotEmpty(),
        )
        // scrolled: only a thin shade behind the clock and battery, never a bar
        val tintNow by androidx.compose.runtime.rememberUpdatedState(if (kids) Color(0xFF1E2448) else amb)
        Box(
            Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                .drawBehind { val v = solid; if (v > 0f) drawRect(Brush.verticalGradient(listOf(tintNow.copy(alpha = 0.92f * v), tintNow.copy(alpha = 0.55f * v)))) },
        )
        if (picking && home != null) WhatToWatch(home, resume, onOpen) { picking = false }
        if (home != null) OneTimeTip(
            "longpress", "اضغط مطوّلاً على البوستر لخيارات سريعة.",
            Modifier.align(Alignment.BottomCenter).padding(bottom = BottomBarSpace + 8.dp, start = 16.dp, end = 16.dp),
        )
    }
}

private val RectShape = androidx.compose.ui.graphics.RectangleShape

/** A quiet one-line notice when part of the platform needs attention. */
private var healthShown = false

@Composable
fun HealthNotice(g: Dp) {
    var msg by remember { mutableStateOf<String?>(null) }
    val tv = LocalIsTv.current
    LaunchedEffect(Unit) {
        if (healthShown) return@LaunchedEffect
        if (tv) delay(8000) // a quiet notice can wait until a weak TV has settled
        val h = Api.health() ?: return@LaunchedEffect
        msg = when {
            !h.catalog -> "قائمة الأفلام لا تستجيب الآن — حاول بعد قليل."
            !h.torrents && !h.debridActive -> "مصادر التشغيل لا تستجيب الآن — حاول بعد قليل."
            h.daysLeft != null && h.daysLeft in 0..5 -> "اشتراك Real-Debrid ينتهي خلال ${h.daysLeft} أيام."
            else -> null
        }
    }
    val m = msg ?: return
    Row(
        Modifier.padding(horizontal = g, vertical = 6.dp).fillMaxWidth()
            .background(C.Paper.copy(alpha = 0.07f), androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(m, color = C.Paper.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Focusable({ healthShown = true; msg = null }, shape = CircleShape, lift = 1f, ring = false) {
            Ic(Icons.Close, 18.dp, C.Muted, Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun JoinChip(g: Dp) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = g, vertical = 6.dp)) {
        Focusable({ open = true }, shape = androidx.compose.foundation.shape.RoundedCornerShape(50), lift = 1f, ring = false) {
            Text(
                "انضمام لغرفة مشاهدة",
                Modifier.background(C.Paper.copy(alpha = 0.08f)).padding(horizontal = 14.dp, vertical = 7.dp),
                color = C.Paper.copy(alpha = 0.8f),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
    if (open) JoinPartyDialog { open = false }
}

/**
 * The hero, edge to edge: the film's picture fills the top of the screen and melts into black,
 * its own wordmark sits on it, with one white "تشغيل" and a frosted "التفاصيل". Swipe for the next.
 */
@Composable
private fun PhoneHero(items: List<Preview>, height: Dp, wide: Boolean, onOpen: (Preview) -> Unit, base: Color = Color.Black, kids: Boolean = false, onPage: (Preview?) -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var starting by remember { mutableStateOf(false) }
    val pager = rememberPagerState { items.size }
    LaunchedEffect(pager, items) {
        while (items.size > 1) {
            delay(8000)
            if (!pager.isScrollInProgress) pager.animateScrollToPage((pager.currentPage + 1) % items.size, animationSpec = tween(700))
        }
    }
    var muted by remember { mutableStateOf(true) }
    var trailerOn by remember { mutableStateOf(false) }
    LaunchedEffect(pager.currentPage) { onPage(items.getOrNull(pager.currentPage)); trailerOn = false; muted = true }
    Box(Modifier.fillMaxWidth().height(height)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
            val it = items[page]
            Box(Modifier.fillMaxSize().clipToBounds()) {
                // phones: the poster without its words (tall, fills the screen); tablets: the wide still
                val art = if (wide) it.background ?: it.poster else it.posterClean ?: it.background ?: it.poster
                Backdrop(art, Modifier.fillMaxSize().clickable { onOpen(it) }, zoom = page == pager.currentPage, sharp = if (wide) "w1280" else "w780")
                // after a moment on a title, its trailer plays behind, without sound (tap to hear)
                if (page == pager.currentPage) {
                    val tk = rememberTrailer(it)
                    key(tk) {
                        com.fivebroz.android.ui.TrailerBackground(tk, Modifier.fillMaxSize(), muted = muted, enabled = Prefs.heroTrailer && !kids, wait = 600) { p -> trailerOn = p }
                    }
                }
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.12f to Color.Black.copy(alpha = 0.35f), 0.26f to Color.Transparent, 0.48f to Color.Transparent, 0.8f to base.copy(alpha = 0.84f), 1f to base))
                    }.grain(),
                )
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = if (items.size > 1) 26.dp else 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.clickable { onOpen(it) }) {
                        TitleArt(it.name, it.logo, if (wide) 96.dp else 78.dp, if (wide) 360.dp else 250.dp, MaterialTheme.typography.headlineMedium, center = true, original = it.original)
                    }
                    VSpace(10.dp)
                    Meta(listOf(if (it.type == "series") "مسلسل" else "فيلم", it.year, it.badge))
                    VSpace(16.dp)
                    Row(Modifier.androidx_widthCap(if (wide) 420.dp else 340.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GoldButton(
                            if (starting && page == pager.currentPage) "لحظة…" else "تشغيل",
                            {
                                if (!starting) scope.launch {
                                    starting = true
                                    if (!quickPlay(ctx, it)) onOpen(it)
                                    starting = false
                                }
                            },
                            Modifier.weight(1f), fill = true, icon = Icons.Play,
                        )
                        GoldButton("التفاصيل", { onOpen(it) }, Modifier.weight(1f), filled = false, fill = true, icon = Icons.Info)
                    }
                }
            }
        }
        if (items.size > 1) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)) { Dots(items.size, pager.currentPage) }
        // the one control the trailer has: sound
        androidx.compose.animation.AnimatedVisibility(
            trailerOn,
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 104.dp, end = 18.dp),
            enter = androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.fadeOut(),
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                    .clickable { muted = !muted },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.Icon(if (muted) Icons.Mute else Icons.Volume, if (muted) "شغّل الصوت" else "اكتم الصوت", tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** Phones: the title you left half-way, as the first thing on the page, one tap from where you were. */
@Composable
private fun ContinueHero(r: ResumeItem, base: Color, tabs: Boolean) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cfg = LocalConfiguration.current
    var left by remember(r.videoId) { mutableStateOf<String?>(null) }
    // progress rows carry only the poster: the page details give the wide picture and the artwork
    var d by remember(r.item.id) { mutableStateOf(Api.detailNow(r.item.type, r.item.id)) }
    LaunchedEffect(r.item.id) { if (d == null) d = Api.detail(r.item.type, r.item.id) }
    val item = d?.base ?: r.item
    LaunchedEffect(r.videoId) {
        val (pos, dur) = com.fivebroz.android.data.Db.resumeInfo(r.videoId)
        if (dur > 0 && pos < dur) left = com.fivebroz.android.player.leftInWords((dur - pos) * 1000)
    }
    WarmResume(r)
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = if (tabs) 104.dp else 64.dp, start = 18.dp, end = 18.dp, bottom = 14.dp)) {
        val shape = RoundedCornerShape(22.dp)
        Box(
            Modifier.fillMaxWidth().height(minOf(cfg.screenHeightDp * 0.56f, cfg.screenWidthDp * 1.15f).dp)
                .shadow(24.dp, shape).clip(shape).clickable { resumePlay(ctx, r) },
        ) {
            Backdrop(item.background ?: item.poster, Modifier.fillMaxSize(), zoom = true, sharp = "w780")
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.36f to Color.Transparent, 0.68f to base.copy(alpha = 0.72f), 1f to base.copy(alpha = 0.97f))))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(20.dp)) {
                Text("كمّل من حيث وقفت", color = C.Paper.copy(alpha = 0.72f), style = MaterialTheme.typography.labelLarge)
                VSpace(6.dp)
                TitleArt(item.name.ifBlank { r.item.name }, item.logo, 64.dp, 230.dp, MaterialTheme.typography.headlineSmall, original = item.original)
                VSpace(8.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    episodeTag(r.videoId)?.let { Text(it, color = C.Paper.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall) }
                    left?.let { Text(it, color = C.Paper.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall) }
                }
                VSpace(8.dp)
                val accent = rememberAccent(item.background ?: item.poster)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))) {
                    Box(Modifier.fillMaxWidth(r.progress.coerceIn(0.02f, 1f)).height(4.dp).clip(CircleShape).background(accent))
                }
                VSpace(14.dp)
                GoldButton("كمّل", { resumePlay(ctx, r) }, Modifier.fillMaxWidth(), fill = true, icon = Icons.Play)
            }
        }
    }
}

private fun Modifier.androidx_widthCap(max: Dp) = this.widthIn(max = max).fillMaxWidth()

@Composable
private fun Dots(n: Int, current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(n) { i ->
            Box(
                Modifier.size(width = if (i == current) 16.dp else 5.dp, height = 5.dp)
                    .clip(CircleShape)
                    .background(if (i == current) C.Paper else C.Paper.copy(alpha = 0.3f)),
            )
        }
    }
}

@Composable
private fun ContinueRow(resume: List<ResumeItem>, g: Dp, onFocusItem: ((Preview) -> Unit)? = null, title: String = "كمّل") {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val w = if (LocalIsTv.current) 260.dp else if (LocalIsTablet.current) 280.dp else 236.dp
    WarmResume(resume.firstOrNull())
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        SectionTitle(title, Modifier.padding(horizontal = g, vertical = 6.dp))
        val rowState = rememberLazyListState()
        LazyRow(
            state = rowState,
            flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(rowState),
            contentPadding = PaddingValues(horizontal = g, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(resume, key = { i, r -> "${r.videoId}#$i" }) { _, r ->
                WideCard(
                    r.item.copy(badge = null), w, { resumePlay(ctx, r) }, // the episode is written under it already
                    progress = r.progress,
                    // where it was left and how much is left: "الموسم 1، الحلقة 3 · باقي 12 دقيقة"
                    subtitle = listOfNotNull(
                        episodeTag(r.videoId),
                        r.leftSec.takeIf { it >= 60 }?.let { com.fivebroz.android.player.leftInWords(it * 1000L) },
                    ).joinToString(" · ").ifBlank { null },
                    onFocus = onFocusItem?.let { f -> { f(r.item) } },
                    episodeId = r.videoId.takeIf { r.item.type == "series" },
                )
            }
        }
    }
}

/** Opens a genre page (set by the navigation host). */
object LocalGenreNav {
    var value: ((com.fivebroz.android.data.GenreTile) -> Unit)? = null
}

/** Row titles of the last home page, for Settings → الرئيسية. */
var lastRowTitles: List<String> = emptyList()

/** Continue watching goes straight back into the film — no page in between. */
fun resumePlay(ctx: android.content.Context, r: ResumeItem) {
    val p = r.videoId.split(":")
    com.fivebroz.android.player.PlayerActivity.start(
        ctx,
        com.fivebroz.android.player.PlayArgs(
            type = r.item.type,
            metaId = r.item.id,
            name = r.item.name,
            poster = r.item.poster,
            videoId = r.videoId,
            label = if (p.size == 3) "م${p[1]} ح${p[2]}" else "",
        ),
    )
}

/** "tt123:2:5" -> "الموسم ٢ · الحلقة ٥" */
private fun episodeTag(videoId: String): String? {
    val p = videoId.split(":")
    return if (p.size == 3) "الموسم ${p[1]}، الحلقة ${p[2]}" else null
}

// ---------------------------------------------------------------- TV

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvHome(
    home: Home?,
    resume: List<ResumeItem>,
    kids: Boolean,
    family: Boolean,
    onOpen: (Preview) -> Unit,
    tab: String = "",
    onTab: ((String) -> Unit)? = null,
) {
    val g = gutter()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (home == null) {
        Column(Modifier.fillMaxSize().padding(top = 18.dp)) {
            if (onTab != null) { HomeTabs(tab, onTab, g); VSpace(14.dp) }
            Skeleton(Modifier.padding(horizontal = g).size(420.dp, 44.dp))
            VSpace(14.dp)
            Skeleton(Modifier.padding(horizontal = g).size(300.dp, 18.dp))
            VSpace(120.dp)
            SkeletonRows(g, rows = 2)
        }
        return
    }

    // The item under the remote drives the whole backdrop (Apple TV / Google TV feel).
    // Written on every card the remote passes, read only here (not in composition): moving
    // along a row doesn't redraw the whole screen, only the picture once the remote settles.
    val focusedState = remember { mutableStateOf(home.heroes.firstOrNull() ?: home.top10.firstOrNull()) }
    var shown by remember { mutableStateOf(focusedState.value) }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { focusedState.value }.collectLatest { f ->
            delay(400) // don't flash every card while the remote is held down; only the settled title pays for backdrop/palette/logo/prefetch
            shown = f
            f?.let { Api.prefetchDetail(it.type, it.id) }
        }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    val defaultSpec = LocalBringIntoViewSpec.current
    // Netflix-style: the list moves a whole row at a time, so the focused row (with its heading)
    // always sits in the same place and the row above is gone entirely, not left as a cut sliver.
    val listState = rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // The list's item keys, in order — built deterministically here, not mutated as a
    // side effect while the LazyColumn scope composes (that ran on every recomposition).
    val hasRecs = MemberRecs.items.isNotEmpty()
    val rowKeys = remember(home, resume.isEmpty(), hasRecs) {
        buildList {
            add("health")
            if (resume.isNotEmpty()) add("resume")
            if (hasRecs) add("recs")
            add("onthisday")
            if (home.top10.isNotEmpty()) add("top10")
            home.rows.forEachIndexed { i, _ ->
                add("row$i")
                if (i == 1 && home.genres.isNotEmpty()) add("genres")
            }
        }
    }
    // «كمّل» mapped once per list, not three .map{} + a linear scan on every focus step
    val resumeCards = remember(resume) { resume.map { it.item } }
    val resumeProgress = remember(resume) { resume.map { it.progress } }
    val resumeEpisodes = remember(resume) { resume.map { r -> r.videoId.takeIf { r.item.type == "series" } } }
    val resumeById = remember(resume) {
        HashMap<String, ResumeItem>().apply { resume.forEach { if (it.item.id !in this) put(it.item.id, it) } }
    }
    // pending «كمّل» warm-up, cancelled when the remote moves on (debounce below)
    val warmJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val pinTop = remember {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
        }
    }
    fun rowFocus(key: String): Modifier = Modifier.padding(top = 8.dp).onFocusChanged { st ->
        if (!st.hasFocus) return@onFocusChanged
        scrollJob?.cancel()
        scrollJob = scope.launch {
            val ease = tween<Float>(TvLayer.scrollMs, easing = TvLayer.ease)
            // the first row: back to the very top (any notice above it shows again)
            val firstKey = if (resume.isNotEmpty()) "resume" else if (home.top10.isNotEmpty()) "top10" else "row0"
            if (key == firstKey || (key == "onthisday" && resume.isEmpty())) {
                val back = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }?.offset
                if (back != null) { if (back != 0) listState.animateScrollBy(back.toFloat(), ease) } else listState.animateScrollToItem(0)
                return@launch
            }
            val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
            if (info != null) { if (info.offset != 0) listState.animateScrollBy(info.offset.toFloat(), ease) }
            else rowKeys.indexOf(key).takeIf { it >= 0 }?.let { listState.animateScrollToItem(it) } // not on screen yet
        }
    }

    // Apple TV: the picture of whatever is under the remote fills the whole screen. It darkens toward
    // the words (right, in Arabic) and toward the rows, with a fine grain so the dark never bands.
    // The page takes its colour from the picture: warm for a desert, cold for the sea.
    val amb = rememberAmbient(shown?.let { it.background ?: it.poster })
    // After a moment on a title, its trailer plays behind the words, without sound.
    val trailerKey = rememberTrailer(shown)
    Box(Modifier.fillMaxSize().drawBehind { drawRect(amb) }) {
        // No 450ms full-screen Crossfade on TV: two 1080p layers blending was a frame killer
        // on weak chips. The settled title's picture simply replaces the last (phone hero untouched).
        shown?.let { p -> Backdrop((p.background ?: p.poster), Modifier.fillMaxSize(), zoom = true, blurUp = false) }
        key(trailerKey) {
            com.fivebroz.android.ui.TrailerBackground(trailerKey, Modifier.fillMaxSize(), enabled = Prefs.heroTrailer && !kids, wait = 600)
        }
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.38f to Color.Transparent, 0.72f to amb.copy(alpha = 0.66f), 1f to amb.copy(alpha = 0.92f)))
                drawRect(Brush.verticalGradient(0f to amb.copy(alpha = 0.4f), 0.16f to Color.Transparent, 0.36f to Color.Transparent, 0.58f to amb.copy(alpha = 0.84f), 1f to amb.copy(alpha = 0.97f)))
            }, // no full-screen grain blend on TV (phone hero keeps it)
        )

        Column(Modifier.fillMaxSize()) {
            // Info for the focused title.
            if (onTab != null) Box(Modifier.padding(top = 22.dp)) { HomeTabs(tab, onTab, g) }
            Column(
                Modifier.fillMaxWidth(0.46f).height(if (onTab != null) 196.dp else 226.dp).padding(start = g, top = if (onTab != null) 16.dp else 40.dp),
            ) {
                val p = shown
                if (p != null) {
                    var logo by remember(p.id) { mutableStateOf(p.logo ?: logoCache[p.id]) }
                    LaunchedEffect(p.id) {
                        if (logo == null && !logoCache.containsKey(p.id)) {
                            delay(700) // only fetch artwork for a title the remote actually rests on
                            val l = Api.logo(p.type, p.id)
                            logoCache[p.id] = l
                            logo = l
                        }
                    }
                    TitleArt(p.name, logo, 80.dp, 380.dp, MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, lineHeight = 40.sp), original = p.original)
                    VSpace(12.dp)
                    Meta(listOf(if (p.type == "series") "مسلسل" else "فيلم", p.year, p.badge))
                    if (!p.description.isNullOrBlank()) {
                        VSpace(10.dp)
                        Text(
                            p.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = C.Paper.copy(alpha = 0.82f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides pinTop) {
                LazyColumn(
                    // No off-screen fade layer here: on TV graphics chips it cost a third of all frames.
                    Modifier.fillMaxWidth().weight(1f).clipToBounds(),
                    state = listState,
                    contentPadding = PaddingValues(bottom = 400.dp),
                ) {
                    item("health") { HealthNotice(g) }
                    var firstDone = false
                    fun claim(): FocusRequester? = if (!firstDone) { firstDone = true; first } else null

                    if (resume.isNotEmpty()) {
                        val fr = claim()
                        item("resume") {
                            Box(rowFocus("resume")) { CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                                WarmResume(resume.firstOrNull())
                                TvWideRow("كمّل", resumeCards, resumeProgress, { p -> resumeById[p.id]?.let { resumePlay(ctx, it) } }, g, fr, episodes = resumeEpisodes, subtitles = resume.map { r ->
                                    listOfNotNull(
                                        episodeTag(r.videoId),
                                        r.leftSec.takeIf { it >= 60 }?.let { com.fivebroz.android.player.leftInWords(it * 1000L) },
                                    ).joinToString(" · ").ifBlank { null }
                                }) { p ->
                                    focusedState.value = p
                                    // The card the remote rests on is the likely next play: get its sources
                                    // ready — but debounced: passing over cards warms nothing, and moving
                                    // on cancels the pending warm-up instead of queueing torrent work.
                                    warmJob[0]?.cancel()
                                    resumeById[p.id]?.let { r ->
                                        warmJob[0] = scope.launch {
                                            delay(900)
                                            com.fivebroz.android.player.StreamPrefetch.warm(ctx, r.item.type, r.videoId)
                                        }
                                    }
                                }
                            } }
                        }
                    }
                    if (MemberRecs.items.isNotEmpty()) item("recs") {
                        Box(rowFocus("recs")) { CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) { TvRecsRow(g, onOpen) { focusedState.value = it } } }
                    }
                    item("onthisday") { Box(rowFocus("onthisday")) { OnThisDayCard(g, onOpen) } }
                    if (home.top10.isNotEmpty()) {
                        val fr = claim()
                        item("top10") {
                            Box(rowFocus("top10")) { CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                                TvPosterRow(top10Title(kids, family), home.top10, onOpen, g, fr, ranked = true) { focusedState.value = it }
                            } }
                        }
                    }
                    home.rows.forEachIndexed { i, row ->
                        val fr = claim()
                        item("row$i", contentType = if (row.style == "wide") "wide-row" else "row") {
                            Box(rowFocus("row$i")) { CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                                if (row.style == "wide") TvWideRow(row.title, row.items, emptyList(), onOpen, g, fr, more = row.more) { focusedState.value = it }
                                else TvPosterRow(row.title, row.items, onOpen, g, fr, more = row.more) { focusedState.value = it }
                            } }
                        }
                        if (i == 1 && home.genres.isNotEmpty()) item("genres") {
                            Box(rowFocus("genres")) { CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                                GenreRow(home.genres, g) { LocalGenreNav.value?.invoke(it) }
                            } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvPosterRow(
    title: String,
    items: List<Preview>,
    onOpen: (Preview) -> Unit,
    g: Dp,
    firstFocus: FocusRequester?,
    ranked: Boolean = false,
    more: String? = null,
    onFocusItem: (Preview) -> Unit,
) {
    val w = posterWidth()
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val list = rememberEndless(items, more, state)
    val wideCards = Prefs.cardStyle == "wide"
    Column(Modifier.fillMaxWidth().padding(bottom = TvLayer.rowPadV)) {
        SectionTitle(title, Modifier.padding(horizontal = g, vertical = 4.dp))
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = g, vertical = TvLayer.rowPadV),
            horizontalArrangement = Arrangement.spacedBy(if (ranked) 4.dp else TvLayer.cardGap),
        ) {
            itemsIndexed(list, key = { i, it -> "${it.id}#$i" }) { i, it ->
                val mod = if (i == 0 && firstFocus != null) Modifier.focusRequesterSafe(firstFocus) else Modifier
                Box(mod) {
                    if (ranked) Column(Modifier.width(w * (if (i + 1 >= 10) 1.62f else 1.48f))) {
                        RankedPoster(i + 1, it, w, { onOpen(it) }) { onFocusItem(it) }
                        VSpace(6.dp)
                        Text(
                            it.name,
                            Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(horizontal = 2.dp),
                            color = C.Paper,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    else if (Prefs.cardStyle == "wide") WideCard(it, w * 1.9f, { onOpen(it) }, onFocus = { onFocusItem(it) })
                    else Poster(it, w, { onOpen(it) }, onFocus = { onFocusItem(it) }, titleBelow = true)
                }
            }
            if (more != null) item("all") { SeeAllCard(if (wideCards) w * 1.9f else w, wideCards) { LocalSeeAll.value?.invoke(title, more) } }
        }
    }
}

@Composable
private fun TvWideRow(
    title: String,
    items: List<Preview>,
    progress: List<Float>,
    onOpen: (Preview) -> Unit,
    g: Dp,
    firstFocus: FocusRequester?,
    more: String? = null,
    episodes: List<String?> = emptyList(),
    subtitles: List<String?> = emptyList(),
    onFocusItem: (Preview) -> Unit,
) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val list = rememberEndless(items, more, state)
    Column(Modifier.fillMaxWidth().padding(bottom = TvLayer.rowPadV)) {
        SectionTitle(title, Modifier.padding(horizontal = g, vertical = 4.dp))
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = g, vertical = TvLayer.rowPadV),
            horizontalArrangement = Arrangement.spacedBy(TvLayer.cardGap),
        ) {
            itemsIndexed(list, key = { i, it -> "${it.id}#$i" }) { i, it ->
                val mod = if (i == 0 && firstFocus != null) Modifier.focusRequesterSafe(firstFocus) else Modifier
                Box(mod) {
                    WideCard(it, 264.dp, { onOpen(it) }, progress = progress.getOrNull(i), subtitle = subtitles.getOrNull(i), onFocus = { onFocusItem(it) }, episodeId = episodes.getOrNull(i))
                }
            }
            if (more != null) item("all") { SeeAllCard(264.dp, true) { LocalSeeAll.value?.invoke(title, more) } }
        }
    }
}

/** Requesting focus on the wrapper moves it into the card inside. */
private fun Modifier.focusRequesterSafe(fr: FocusRequester): Modifier =
    this.focusRequester(fr).focusGroup()


internal val TabNames = listOf("" to "الكل", "movies" to "أفلام", "series" to "مسلسلات", "anime" to "أنمي", "cartoon" to "كرتون", "arabic" to "عربي")

/** The kinds of home this profile shows (some can be hidden in Settings). */
private fun shownTabs() = TabNames.filter { it.first.isBlank() || it.first !in Prefs.hiddenTabs }

/** New episodes of series this profile follows (its list or what it's watching): the avatar's dot. */
/** The last «كمّل» read, kept for the app's run: the home shows it at once when it comes back. */
object LastResume {
    private var owner: String? = null
    private var list: List<ResumeItem> = emptyList()
    /** this profile's only (another profile's list never shows) */
    var items: List<ResumeItem>
        get() = if (owner == com.fivebroz.android.data.Prefs.profileId) list else emptyList()
        set(v) { owner = com.fivebroz.android.data.Prefs.profileId; list = v }
}

object NewEpisodes {
    var items by mutableStateOf<List<Preview>>(emptyList())
}

/** «ترشيحات الأعضاء»: titles the others recommended to this profile. */
object MemberRecs {
    var items by mutableStateOf<List<com.fivebroz.android.data.Rec>>(emptyList())
    var version by mutableIntStateOf(0)
}

/** "من عدنان · «لازم تشوفه»" */
private fun recLine(r: com.fivebroz.android.data.Rec): String =
    listOfNotNull(r.from.takeIf { it.isNotBlank() }?.let { "من $it" }, r.note?.let { "«$it»" }).joinToString(" · ").ifBlank { "ترشيح" }

/** Phones: the recommendations, each with who sent it and their word, and a way to put it away. */
@Composable
private fun RecsRow(g: Dp, onOpen: (Preview) -> Unit) {
    val recs = MemberRecs.items
    if (recs.isEmpty()) return
    val scope = rememberCoroutineScope()
    val w = if (LocalIsTablet.current) 280.dp else 236.dp
    val dismiss: (com.fivebroz.android.data.Rec) -> Unit = { r ->
        MemberRecs.items = MemberRecs.items - r
        scope.launch { Db.dismissRec(r.id) }
        ItemEvents.toast = "شلناه من ترشيحاتك"
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        SectionTitle("ترشيحات الأعضاء", Modifier.padding(horizontal = g, vertical = 6.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = g, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(recs, key = { it.id }) { r ->
                Column(Modifier.width(w)) {
                    WideCard(r.item, w, { onOpen(r.item) }, subtitle = recLine(r), onLongPress = { dismiss(r) })
                    Text(
                        "مو مهتم", Modifier.padding(top = 2.dp).clip(RoundedCornerShape(50)).clickable { dismiss(r) }.padding(horizontal = 6.dp, vertical = 4.dp),
                        color = C.Muted, style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

/** TV: the same, on wide cards; a long OK puts one away. */
@Composable
private fun TvRecsRow(g: Dp, onOpen: (Preview) -> Unit, onFocusItem: (Preview) -> Unit) {
    val recs = MemberRecs.items
    if (recs.isEmpty()) return
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(bottom = TvLayer.rowPadV)) {
        SectionTitle("ترشيحات الأعضاء", Modifier.padding(horizontal = g, vertical = 4.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = g, vertical = TvLayer.rowPadV), horizontalArrangement = Arrangement.spacedBy(TvLayer.cardGap)) {
            items(recs, key = { it.id }) { r ->
                WideCard(r.item, 264.dp, { onOpen(r.item) }, subtitle = recLine(r), onFocus = { onFocusItem(r.item) }, onLongPress = {
                    MemberRecs.items = MemberRecs.items - r
                    scope.launch { Db.dismissRec(r.id) }
                    ItemEvents.toast = "شلناه من ترشيحاتك"
                })
            }
        }
    }
}

private fun tabIcon(key: String) = when (key) {
    "" -> Icons.Home
    "movies" -> Icons.Trailer
    "series" -> Icons.Tv
    "anime" -> Icons.Star
    "cartoon" -> Icons.Heart
    else -> Icons.Tonight
}

/**
 * The kind of home (الكل، أفلام، مسلسلات…) as one small glass pill beside the wordmark: tap it and
 * the kinds drop down. Replaces a whole row of words across the top.
 */
@Composable
private fun KindPicker(tab: String, onTab: (String) -> Unit) {
    val names = shownTabs()
    var open by remember { mutableStateOf(false) }
    val now = names.firstOrNull { it.first == tab }?.second ?: "الكل"
    Box {
        Focusable({ open = true }, shape = RoundedCornerShape(50), lift = 1f, ring = false) {
            Row(
                Modifier.background(Color.Black.copy(alpha = 0.32f), RoundedCornerShape(50))
                    .border(0.5.dp, C.Paper.copy(alpha = 0.22f), RoundedCornerShape(50))
                    .padding(start = 12.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(now, style = MaterialTheme.typography.labelLarge, color = C.Paper)
                Ic(Icons.ChevronDown, 14.dp, C.Paper.copy(alpha = 0.7f))
            }
        }
        androidx.compose.material3.DropdownMenu(
            expanded = open, onDismissRequest = { open = false },
            shape = RoundedCornerShape(16.dp), containerColor = C.Ink900,
            border = androidx.compose.foundation.BorderStroke(0.5.dp, Color.White.copy(alpha = 0.12f)),
        ) {
            names.forEach { (key, name) ->
                val on = key == tab
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(name, color = if (on) C.Gold else C.Paper, fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal) },
                    trailingIcon = if (on) ({ Ic(Icons.Check, 16.dp, C.Gold) }) else null,
                    onClick = { open = false; onTab(key) },
                )
            }
        }
    }
}

/** «وش أشوف؟» as a quiet card in the home: three picks when you don't know what to watch. */
@Composable
private fun PickCard(g: Dp, onPick: () -> Unit) {
    val label = remember {
        when (Api.momentNow()) {
            "night" -> "سهرة الليلة؟"
            "weekend" -> "وش نشوف الويكند؟"
            else -> "وش أشوف؟"
        }
    }
    Focusable(onPick, Modifier.padding(horizontal = g, vertical = 6.dp).fillMaxWidth(), shape = RoundedCornerShape(16.dp), lift = 1.02f, ring = false) {
        Row(
            Modifier.fillMaxWidth().background(C.Paper.copy(alpha = 0.06f), RoundedCornerShape(16.dp))
                .border(0.5.dp, C.Paper.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(36.dp).background(C.Gold.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) { Ic(Icons.Star, 18.dp, C.Gold) }
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall, color = C.Paper)
                Text("ثلاث اختيارات تناسبك، بدل ما تدوّر", style = MaterialTheme.typography.bodySmall, color = C.Muted)
            }
            Ic(Icons.Left, 16.dp, C.Muted)
        }
    }
}

/** الليلة: one small glass tile in the home instead of a place in the bar. */
@Composable
private fun MoreTiles(g: Dp, onTonight: () -> Unit) {
    Row(Modifier.padding(horizontal = g, vertical = 6.dp).fillMaxWidth()) {
        Focusable(onTonight, Modifier.weight(1f), shape = RoundedCornerShape(16.dp), lift = 1.02f, ring = false) {
            Column(
                Modifier.fillMaxWidth().background(C.Paper.copy(alpha = 0.06f), RoundedCornerShape(16.dp))
                    .border(0.5.dp, C.Paper.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                    .padding(14.dp),
            ) {
                Ic(Icons.Tonight, 20.dp, C.Paper.copy(alpha = 0.85f))
                VSpace(8.dp)
                Text("الليلة", style = MaterialTheme.typography.titleSmall, color = C.Paper)
                Text("اقتراحات السهرة", style = MaterialTheme.typography.bodySmall, color = C.Muted, maxLines = 1)
            }
        }
    }
}

/** أفلام، مسلسلات، أنمي…: each one a whole home of its own. TV: a frosted pill; phone: quiet words. */
@Composable
private fun HomeTabs(tab: String, onTab: (String) -> Unit, g: Dp) {
    val tv = LocalIsTv.current
    if (tv) {
        Box(Modifier.padding(horizontal = g)) {
            Row(
                Modifier.noSideEntry().background(Color.White.copy(alpha = 0.10f), RoundedCornerShape(50)).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                shownTabs().forEach { (key, name) ->
                    val on = key == tab
                    Focusable({ onTab(key) }, shape = RoundedCornerShape(50), lift = 1.04f, ring = false) { f ->
                        Text(
                            name,
                            Modifier.background(if (f) Color.White else if (on) Color.White.copy(alpha = 0.2f) else Color.Transparent, RoundedCornerShape(50))
                                .padding(horizontal = 18.dp, vertical = 7.dp),
                            color = if (f) Color.Black else if (on) Color.White else Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
        return
    }
    androidx.compose.foundation.lazy.LazyRow(
        contentPadding = PaddingValues(horizontal = g),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        val names = shownTabs()
        items(names.size) { i ->
            val (key, name) = names[i]
            val on = key == tab
            Focusable({ onTab(key) }, shape = RoundedCornerShape(6.dp), lift = 1f, ring = false) {
                Text(
                    name,
                    Modifier.padding(vertical = 6.dp),
                    color = if (on) Color.White else Color.White.copy(alpha = 0.68f),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 15.sp,
                        fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
                        shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 12f),
                    ),
                )
            }
        }
    }
}

/**
 * The first "كمّل" card is the most likely thing to be played next: a few seconds after home
 * settles, fetch its sources and look up its torrents, so pressing it starts much faster.
 */
@Composable
private fun WarmResume(r: ResumeItem?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val tv = LocalIsTv.current
    LaunchedEffect(r?.videoId) {
        if (r == null) return@LaunchedEffect
        delay(if (tv) 8000 else 3000) // TV: let the screen settle and the remote answer first
        com.fivebroz.android.player.StreamPrefetch.warm(ctx, r.item.type, r.videoId)
    }
}

/**
 * The YouTube trailer of [p], once its page details are at hand (they are fetched as the remote
 * rests on it). Null until then, or when the title has none.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
internal fun rememberTrailer(p: Preview?): String? {
    // No trailer behind the picture any more: a second video playing cost every device more than
    // it gave (the trailer stays one tap away on the title's page). Nothing is fetched for it.
    return null
}
