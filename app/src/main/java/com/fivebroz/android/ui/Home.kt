package com.fivebroz.android.ui

import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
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
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Home
import com.fivebroz.android.data.Prefs
import com.fivebroz.android.data.Preview
import com.fivebroz.android.data.ResumeItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
fun HomeScreen(onOpen: (Preview) -> Unit, onProfile: () -> Unit) {
    val kids = Prefs.profileKids
    val family = kids || Prefs.profileFamily
    // Open instantly on what this device saw last time; the fresh page replaces it a moment later.
    // Tabs (not on family/kids profiles, whose home is already one gentle kind of thing)
    var tab by remember { mutableStateOf(if (family) "" else Prefs.homeTab) }
    var home by remember { mutableStateOf<Home?>(Api.cachedHome(family, tab)) }
    var failed by remember { mutableStateOf(false) }
    var resume by remember { mutableStateOf<List<ResumeItem>>(emptyList()) }
    var attempt by remember { mutableStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(family, attempt, tab) {
        failed = false
        try {
            home = Api.home(family, tab)
        } catch (_: Exception) {
            if (home == null) failed = true
        }
        refreshing = false
    }
    LaunchedEffect(attempt, ItemEvents.resumeVersion) { resume = Db.continueWatching() }
    // Rows from the household's addons (not on kids profiles: addon catalogs aren't filtered).
    var addonRows by remember { mutableStateOf<List<com.fivebroz.android.data.Row>>(emptyList()) }
    LaunchedEffect(attempt, ItemEvents.libraryVersion) {
        if (!kids && tab.isBlank()) addonRows = Api.traktRows() + Api.addonRows()
    }
    // "Because you watched …": titles like the ones this profile is in the middle of.
    var personal by remember { mutableStateOf<List<com.fivebroz.android.data.Row>>(emptyList()) }
    LaunchedEffect(resume.map { it.item.id }.take(2)) {
        if (kids || tab.isNotBlank()) return@LaunchedEffect
        personal = resume.distinctBy { it.item.id }.take(2).mapNotNull { r ->
            val d = runCatching { Api.detail(r.item.type, r.item.id) }.getOrNull() ?: return@mapNotNull null
            d.related.takeIf { it.size >= 4 }?.let { com.fivebroz.android.data.Row("لأنك شاهدت ${d.base.name}", it) }
        }
    }
    val shown = home?.let { h ->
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
    }
    LaunchedEffect(home, addonRows) { home?.let { h -> lastRowTitles = (h.rows + addonRows).map { it.title } } }
    // Fetch the likeliest next taps ahead, so their pages open with nothing to wait for.
    LaunchedEffect(home, resume) {
        val h = home ?: return@LaunchedEffect
        kotlinx.coroutines.delay(1500)
        (resume.map { it.item }.take(4) + h.heroes.take(5) + h.top10.take(5)).distinctBy { it.id }.forEach { Api.prefetchDetail(it.type, it.id) }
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
        ) { PhoneHome(shown, resume, kids, family, onOpen, onProfile, tab, onTab) }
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
) {
    val g = gutter()
    val list = rememberLazyListState()
    val tablet = LocalIsTablet.current
    val cfg = LocalConfiguration.current
    // Phones get a tall poster; tablets a wide cinematic banner.
    val heroH = if (tablet) (cfg.screenWidthDp * 0.56f).coerceAtMost(cfg.screenHeightDp * 0.74f).dp
    // Edge to edge, and still short enough that "كمّل" peeks in below without scrolling.
    else minOf(cfg.screenWidthDp * 1.4f, cfg.screenHeightDp * 0.66f).dp
    val heroPx = with(LocalDensity.current) { heroH.toPx() }
    val solid by remember {
        derivedStateOf {
            if (list.firstVisibleItemIndex > 0) 1f
            else (list.firstVisibleItemScrollOffset / (heroPx * 0.6f)).coerceIn(0f, 1f)
        }
    }

    // Ambient glow: the page beneath the hero takes on the colour of the title showing.
    var heroItem by remember { mutableStateOf<Preview?>(null) }
    // Kids get a brighter, playful night sky; everyone else the hero's colour.
    val kidsSky = Brush.verticalGradient(0f to Color(0xFF3A2B70), 0.45f to Color(0xFF15405A), 1f to C.Ink950)
    Box(
        Modifier.fillMaxSize().drawBehind {
            if (kids) drawRect(kidsSky) else drawRect(Color.Black)
        },
    ) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
            item("hero") {
                Box {
                    if (home == null) Skeleton(Modifier.fillMaxWidth().height(heroH), RectShape)
                    else if (home.heroes.isNotEmpty()) PhoneHero(home.heroes, heroH, tablet, onOpen) { heroItem = it }
                    else Spacer(Modifier.statusBarsPadding().height(110.dp))
                    // the kinds of home, as quiet words over the picture
                    if (onTab != null) Box(Modifier.statusBarsPadding().padding(top = 58.dp)) { HomeTabs(tab, onTab, g) }
                }
            }
            if (home == null) {
                item("sk") { SkeletonRows(g) }
            } else {
                item("health") { HealthNotice(g) }
                item("night") { MovieNightCard(g, onOpen) }
                if (resume.isNotEmpty()) item("resume") { ContinueRow(resume, g) }
                item("recap") { YearRecapCard(g, onOpen = onOpen) }
                if (home.top10.isNotEmpty()) item("top10") {
                    PosterRow(top10Title(kids, family), home.top10, onOpen, g, ranked = true)
                }
                if (home.genres.isNotEmpty()) item("genres") { GenreRow(home.genres, g) { LocalGenreNav.value?.invoke(it) } }
                home.rows.forEachIndexed { i, row ->
                    // contentType lets rows scrolled away be reused for the rows coming in
                    item("row$i", contentType = if (row.style == "wide") "wide-row" else "row") { PosterRow(row.title, row.items, onOpen, g, wide = row.style == "wide") }
                }
                item("end") { VSpace(if (LocalIsTablet.current) 28.dp else BottomBarSpace) }
            }
        }
        var picking by remember { mutableStateOf(false) }
        PhoneHeader({ solid }, onProfile, onPick = if (home != null) ({ picking = true }) else null)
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
    LaunchedEffect(Unit) {
        if (healthShown) return@LaunchedEffect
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
private fun PhoneHero(items: List<Preview>, height: Dp, wide: Boolean, onOpen: (Preview) -> Unit, onPage: (Preview?) -> Unit = {}) {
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
    LaunchedEffect(pager.currentPage) { onPage(items.getOrNull(pager.currentPage)) }
    Box(Modifier.fillMaxWidth().height(height)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
            val it = items[page]
            Box(Modifier.fillMaxSize().clipToBounds()) {
                // phones: the poster without its words (tall, fills the screen); tablets: the wide still
                val art = if (wide) it.background ?: it.poster else it.posterClean ?: it.background ?: it.poster
                Backdrop(art, Modifier.fillMaxSize().clickable { onOpen(it) }, zoom = page == pager.currentPage, sharp = if (wide) "w1280" else "w780")
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.12f to Color.Black.copy(alpha = 0.35f), 0.26f to Color.Transparent, 0.48f to Color.Transparent, 0.8f to Color.Black.copy(alpha = 0.82f), 1f to Color.Black))
                    }.grain(),
                )
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = if (items.size > 1) 26.dp else 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.clickable { onOpen(it) }) {
                        TitleArt(it.name, it.logo, if (wide) 96.dp else 78.dp, if (wide) 360.dp else 250.dp, MaterialTheme.typography.headlineMedium, center = true)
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
private fun ContinueRow(resume: List<ResumeItem>, g: Dp, onFocusItem: ((Preview) -> Unit)? = null) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val w = if (LocalIsTv.current) 260.dp else if (LocalIsTablet.current) 280.dp else 236.dp
    WarmResume(resume.firstOrNull())
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        SectionTitle("كمّل", Modifier.padding(horizontal = g, vertical = 6.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = g, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(resume, key = { i, r -> "${r.videoId}#$i" }) { _, r ->
                WideCard(
                    r.item, w, { resumePlay(ctx, r) },
                    progress = r.progress,
                    subtitle = episodeTag(r.videoId),
                    onFocus = onFocusItem?.let { f -> { f(r.item) } },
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
    return if (p.size == 3) "الموسم ${p[1]} · الحلقة ${p[2]}" else null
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
    var focused by remember { mutableStateOf(home.heroes.firstOrNull() ?: home.top10.firstOrNull()) }
    var shown by remember { mutableStateOf(focused) }
    LaunchedEffect(focused) {
        delay(260) // don't flash every card while the remote is held down
        shown = focused
        focused?.let { Api.prefetchDetail(it.type, it.id) }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    val defaultSpec = LocalBringIntoViewSpec.current
    // Rows snap so the focused row sits at the same height every time.
    val titleRoom = with(LocalDensity.current) { 72.dp.toPx() }
    val pinTop = remember(titleRoom) {
        object : BringIntoViewSpec {
            // Keep the row heading visible above the focused card.
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - titleRoom
        }
    }

    // Apple TV: the picture of whatever is under the remote fills the whole screen. It darkens toward
    // the words (right, in Arabic) and toward the rows, with a fine grain so the dark never bands.
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(shown, animationSpec = tween(450), label = "bg") { p ->
            if (p != null) Backdrop((p.background ?: p.poster), Modifier.fillMaxSize(), zoom = true, blurUp = false)
        }
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.38f to Color.Transparent, 0.72f to Color.Black.copy(alpha = 0.62f), 1f to Color.Black.copy(alpha = 0.9f)))
                drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.16f to Color.Transparent, 0.36f to Color.Transparent, 0.58f to Color.Black.copy(alpha = 0.8f), 1f to Color.Black.copy(alpha = 0.95f)))
            }.grain(),
        )

        Column(Modifier.fillMaxSize()) {
            // Info for the focused title.
            if (onTab != null) Box(Modifier.padding(top = 22.dp)) { HomeTabs(tab, onTab, g) }
            Column(
                Modifier.fillMaxWidth(0.46f).height(if (onTab != null) 214.dp else 244.dp).padding(start = g, top = if (onTab != null) 22.dp else 48.dp),
            ) {
                val p = shown
                if (p != null) {
                    var logo by remember(p.id) { mutableStateOf(p.logo ?: logoCache[p.id]) }
                    LaunchedEffect(p.id) {
                        if (logo == null && !logoCache.containsKey(p.id)) {
                            val l = Api.logo(p.type, p.id)
                            logoCache[p.id] = l
                            logo = l
                        }
                    }
                    TitleArt(p.name, logo, 104.dp, 400.dp, MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, lineHeight = 40.sp))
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
                LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 200.dp)) {
                    item("health") { HealthNotice(g) }
                    var firstDone = false
                    fun claim(): FocusRequester? = if (!firstDone) { firstDone = true; first } else null

                    if (resume.isNotEmpty()) {
                        val fr = claim()
                        item("resume") {
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                                WarmResume(resume.firstOrNull())
                                TvWideRow("كمّل", resume.map { it.item }, resume.map { it.progress }, { p -> resume.firstOrNull { it.item.id == p.id }?.let { resumePlay(ctx, it) } }, g, fr) { p ->
                                    focused = p
                                    // the card under the remote is the likely next play: get its sources ready
                                    resume.firstOrNull { it.item.id == p.id }?.let { com.fivebroz.android.player.StreamPrefetch.warm(ctx, it.item.type, it.videoId) }
                                }
                            }
                        }
                    }
                    if (home.top10.isNotEmpty()) {
                        val fr = claim()
                        item("top10") {
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                                TvPosterRow(top10Title(kids, family), home.top10, onOpen, g, fr, ranked = true) { focused = it }
                            }
                        }
                    }
                    home.rows.forEachIndexed { i, row ->
                        val fr = claim()
                        item("row$i", contentType = if (row.style == "wide") "wide-row" else "row") {
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                                if (row.style == "wide") TvWideRow(row.title, row.items, emptyList(), onOpen, g, fr) { focused = it }
                                else TvPosterRow(row.title, row.items, onOpen, g, fr) { focused = it }
                            }
                        }
                        if (i == 1 && home.genres.isNotEmpty()) item("genres") {
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                                GenreRow(home.genres, g) { LocalGenreNav.value?.invoke(it) }
                            }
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
    onFocusItem: (Preview) -> Unit,
) {
    val w = posterWidth()
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        SectionTitle(title, Modifier.padding(horizontal = g, vertical = 4.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = g, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(if (ranked) 4.dp else 18.dp),
        ) {
            itemsIndexed(items, key = { i, it -> "${it.id}#$i" }) { i, it ->
                val mod = if (i == 0 && firstFocus != null) Modifier.focusRequesterSafe(firstFocus) else Modifier
                Box(mod) {
                    if (ranked) RankedPoster(i + 1, it, w, { onOpen(it) }) { onFocusItem(it) }
                    else if (Prefs.cardStyle == "wide") WideCard(it, w * 1.9f, { onOpen(it) }, onFocus = { onFocusItem(it) })
                    else Poster(it, w, { onOpen(it) }, onFocus = { onFocusItem(it) })
                }
            }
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
    onFocusItem: (Preview) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        SectionTitle(title, Modifier.padding(horizontal = g, vertical = 4.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = g, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            itemsIndexed(items, key = { i, it -> "${it.id}#$i" }) { i, it ->
                val mod = if (i == 0 && firstFocus != null) Modifier.focusRequesterSafe(firstFocus) else Modifier
                Box(mod) {
                    WideCard(it, 264.dp, { onOpen(it) }, progress = progress.getOrNull(i), onFocus = { onFocusItem(it) })
                }
            }
        }
    }
}

/** Requesting focus on the wrapper moves it into the card inside. */
private fun Modifier.focusRequesterSafe(fr: FocusRequester): Modifier =
    this.focusRequester(fr).focusGroup()


private val TabNames = listOf("" to "الكل", "movies" to "أفلام", "series" to "مسلسلات", "anime" to "أنمي", "cartoon" to "كرتون", "arabic" to "عربي")

/** أفلام، مسلسلات، أنمي…: each one a whole home of its own. TV: a frosted pill; phone: quiet words. */
@Composable
private fun HomeTabs(tab: String, onTab: (String) -> Unit, g: Dp) {
    val tv = LocalIsTv.current
    if (tv) {
        Box(Modifier.padding(horizontal = g)) {
            Row(
                Modifier.glass(RoundedCornerShape(50)).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TabNames.forEach { (key, name) ->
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
        items(TabNames.size) { i ->
            val (key, name) = TabNames[i]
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
    LaunchedEffect(r?.videoId) {
        if (r == null) return@LaunchedEffect
        delay(3000)
        com.fivebroz.android.player.StreamPrefetch.warm(ctx, r.item.type, r.videoId)
    }
}
