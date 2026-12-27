package com.fivebroz.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusProperties
import kotlinx.coroutines.launch
import androidx.compose.foundation.focusGroup
import com.fivebroz.android.data.Api
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.fivebroz.android.data.Prefs
import com.fivebroz.android.data.Preview
import java.net.URLDecoder
import java.net.URLEncoder

// Approved phone layer: ease-in-out, slow at both ends, no bounce (simulation cubic-bezier(.45,0,.2,1)).
private val EaseInOut = androidx.compose.animation.core.CubicBezierEasing(0.45f, 0f, 0.2f, 1f)

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")

fun NavHostController.openTitle(p: Preview) = navigate("title/${p.type}/${enc(p.id)}")

@Composable
fun AppNav() {
    val nav = rememberNavController()
    // which screen the frame counter attributes frames to
    androidx.compose.runtime.LaunchedEffect(nav) {
        nav.currentBackStackEntryFlow.collect { e ->
            val r = e.destination.route?.substringBefore('/') ?: "?"
            com.fivebroz.android.Perf.screen = if (r == "main") com.fivebroz.android.Perf.tab else r
        }
    }
    val start = when {
        !Prefs.gatePassed -> "gate"
        Prefs.profileId == null -> "profiles"
        else -> "main"
    }
    // Genre tiles on the home page open their own page.
    LocalGenreNav.value = { g -> if (g.id == "27") nav.navigate("horror") else nav.navigate("genre/${enc(g.id)}/${enc(g.name)}") }
    LocalSeeAll.value = { title, more -> nav.navigate("more/${enc(more)}/${enc(title)}") }
    // The update window: over whatever screen is open (not only the home page), once past the gate.
    if (Prefs.gatePassed) UpdateCheck()
    @OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
    androidx.compose.animation.SharedTransitionLayout {
    CompositionLocalProvider(LocalSharedScope provides this) {
    NavHost(
        nav,
        startDestination = start,
        // Pages slide in a little from the reading side and fade — like a native stack.
        enterTransition = { fadeIn(tween(240)) + slideInHorizontally(tween(280)) { -it / 10 } },
        exitTransition = { fadeOut(tween(180)) },
        popEnterTransition = { fadeIn(tween(220)) },
        popExitTransition = { fadeOut(tween(200)) + slideOutHorizontally(tween(240)) { -it / 10 } },
    ) {
        composable("gate") {
            GateScreen(onPass = {
                nav.navigate("profiles") { popUpTo("gate") { inclusive = true } }
            })
        }
        composable("profiles") {
            ProfilesScreen(onChosen = {
                nav.navigate("main") { popUpTo(0) { inclusive = true } }
            })
        }
        composable("main") {
            CompositionLocalProvider(LocalNavAnimScope provides this) {
            ItemMenuHost({ nav.openTitle(it) }) {
            MainScreen(
                onOpen = { nav.openTitle(it) },
                onSwitchProfile = {
                    Prefs.clearProfile()
                    nav.navigate("profiles") { popUpTo(0) { inclusive = true } }
                },
            )
            }
            }
        }
        composable(
            "title/{type}/{id}",
            deepLinks = listOf(androidx.navigation.navDeepLink { uriPattern = "fivebroz://title/{type}/{id}" }),
        ) { e ->
            val type = e.arguments?.getString("type") ?: "movie"
            val id = dec(e.arguments?.getString("id") ?: "")
            CompositionLocalProvider(LocalNavAnimScope provides this) {
            ItemMenuHost({ nav.openTitle(it) }) {
                DetailScreen(
                    type = type, id = id, onOpen = { nav.openTitle(it) }, onBack = { nav.popBackStack() },
                    onPerson = { nav.navigate("person/${enc(it)}") },
                )
            }
            }
        }
        composable("person/{id}") { e ->
            ItemMenuHost({ nav.openTitle(it) }) {
                PersonScreen(dec(e.arguments?.getString("id") ?: ""), onOpen = { nav.openTitle(it) }, onBack = { nav.popBackStack() })
            }
        }
        composable("more/{more}/{title}") { e ->
            CompositionLocalProvider(LocalNavAnimScope provides this) {
                ItemMenuHost({ nav.openTitle(it) }) {
                    MoreScreen(dec(e.arguments?.getString("title") ?: ""), dec(e.arguments?.getString("more") ?: ""), onOpen = { nav.openTitle(it) }, onBack = { nav.popBackStack() })
                }
            }
        }
        composable("horror") {
            CompositionLocalProvider(LocalNavAnimScope provides this) {
                ItemMenuHost({ nav.openTitle(it) }) {
                    HorrorScreen(onOpen = { nav.openTitle(it) }, onBack = { nav.popBackStack() })
                }
            }
        }
        composable("genre/{id}/{name}") { e ->
            CompositionLocalProvider(LocalNavAnimScope provides this) {
                ItemMenuHost({ nav.openTitle(it) }) {
                    GenreScreen(dec(e.arguments?.getString("id") ?: ""), dec(e.arguments?.getString("name") ?: ""), onOpen = { nav.openTitle(it) }, onBack = { nav.popBackStack() })
                }
            }
        }
    }
    }
    }
}

enum class Tab(val label: String, val icon: ImageVector) {
    Home("الرئيسية", Icons.Home),
    Search("بحث", Icons.Search),
    Live("المباشر والكرة", Icons.Ball),
    Football("كرة القدم", Icons.Ball),
    Library("قائمتي", Icons.Library),
    Tonight("الليلة", Icons.Tonight),
    Downloads("التنزيلات", Icons.Download);

    /** Short word for the phone/tablet bars, where the full label would clip. */
    val shortLabel: String
        get() = when (this) {
            Live -> "مباشر"
            Downloads -> "تنزيلات"
            else -> label
        }
}

/**
 * The tabs each kind of device shows, in the order that suits how it's held:
 * - phone: only what is used every day (الرئيسية، بحث، قائمتي), plus «التنزيلات» once there is something
 *   downloaded or downloading (first, with no internet); الليلة opens from the home;
 * - tablet (travel, offline): the same with «التنزيلات» always;
 * - TV (lean back, remote): what is watched most first, «التنزيلات» last.
 */
fun tabsFor(tv: Boolean, tablet: Boolean, hasDownloads: Boolean, online: Boolean): List<Tab> = when {
    // One sport home: «المباشر والكرة» holds watch-now/channels and football/stats
    // as two clear halves — two tabs for one job only confused the family.
    tv -> listOf(Tab.Home, Tab.Live, Tab.Search, Tab.Library, Tab.Tonight, Tab.Downloads)
    tablet -> listOf(Tab.Home, Tab.Search, Tab.Live, Tab.Library, Tab.Downloads)
    !online -> listOf(Tab.Downloads, Tab.Home, Tab.Search, Tab.Library)
    hasDownloads -> listOf(Tab.Home, Tab.Search, Tab.Live, Tab.Library, Tab.Downloads)
    else -> listOf(Tab.Home, Tab.Search, Tab.Live, Tab.Library)
}

/** Pages a phone or tablet opens from its home rather than from the bar. */
val HomeReached = setOf(Tab.Tonight)

/** A tab's icon; «التنزيلات» carries a small count while files are coming in. */
@Composable
fun TabIcon(t: Tab, tint: Color, size: Dp, active: Int, ready: Int = 0) {
    Box {
        Icon(t.icon, t.label, Modifier.size(size), tint = tint)
        if (t == Tab.Downloads && (active > 0 || ready > 0)) {
            // amber with a count while files come in; green when something finished since you last looked
            val bg = if (active > 0) Color(0xFFF2C46B) else Color(0xFF7BE39B)
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 7.dp, y = (-5).dp).size(16.dp).background(bg, CircleShape).border(1.5.dp, C.Ink900, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text(if (active > 0) "$active" else "✓", fontSize = 9.sp, color = C.Ink950, fontWeight = FontWeight.Bold, fontFamily = Cairo) }
        }
    }
}

/** Horizontal page margin. On TV the side rail takes the first 80dp. */
@Composable
fun gutter(): Dp = when {
    LocalIsTv.current -> 52.dp // wider margins: the room around things is part of the look
    LocalIsTablet.current -> 32.dp
    else -> 20.dp
}

private val RAIL = 80.dp

/** Room left at the bottom of phone pages for the floating bar. */
val BottomBarSpace = 96.dp

/** Tablet side rail: the four destinations and the profile. */
@Composable
private fun TabletRail(tab: Tab, tabs: List<Tab>, active: Int, ready: Int, onTab: (Tab) -> Unit, onProfile: () -> Unit) {
    Column(
        Modifier.fillMaxHeight().width(88.dp).background(C.Ink900).statusBarsPadding().navigationBarsPadding().padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("5", fontFamily = Cormorant, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, color = C.Gold)
        Spacer(Modifier.height(16.dp))
        tabs.forEach { t ->
            val on = t == tab
            Focusable({ onTab(t) }, shape = RoundedCornerShape(16.dp), lift = 1f, ring = false) { f ->
                Column(
                    Modifier.width(72.dp).background(if (on) C.Paper.copy(alpha = 0.12f) else if (f) C.Ink700 else Color.Transparent).padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TabIcon(t, if (on) C.Paper else C.Muted, 24.dp, active, ready)
                    Text(t.shortLabel, fontSize = 11.sp, color = if (on) C.Paper else C.Muted, fontFamily = Cairo)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Focusable(onProfile, shape = CircleShape, lift = 1.05f, ring = false) { Avatar(Prefs.current(), 40.dp) }
    }
}

@Composable
private fun MainScreen(onOpen: (Preview) -> Unit, onSwitchProfile: () -> Unit) {
    val isTv = LocalIsTv.current
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    // what's downloaded or coming in, for the «التنزيلات» tab and its count
    val ctxDl = androidx.compose.ui.platform.LocalContext.current
    var dl by remember { mutableStateOf(com.fivebroz.android.data.Offline.all(ctxDl)) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) { dl = com.fivebroz.android.data.Offline.all(ctxDl); kotlinx.coroutines.delay(2500) }
    }
    val online = com.fivebroz.android.data.Connectivity.online
    val tabs = tabsFor(isTv, LocalIsTablet.current, dl.isNotEmpty(), online)
    val active = dl.count { it.status in listOf("waiting", "finding", "downloading") }
    // finished since the downloads page was last open: a green ✓ on the tab, and said once on screen when the app is in front
    if (tab == Tab.Downloads) com.fivebroz.android.data.Prefs.downloadsSeenAt = System.currentTimeMillis()
    val ready = dl.count { it.status == "done" && it.doneAt > com.fivebroz.android.data.Prefs.downloadsSeenAt }
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val lifeState by life.currentStateFlow.collectAsState()
    // runs again when the app comes back to the front, so a film finished while you were away is said then
    androidx.compose.runtime.LaunchedEffect(dl, lifeState) {
        if (!lifeState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@LaunchedEffect
        kotlinx.coroutines.delay(800)
        val told = com.fivebroz.android.data.Prefs.downloadsToldAt
        val fresh = dl.filter { it.status == "done" && it.doneAt > told && it.doneAt > com.fivebroz.android.data.Prefs.downloadsSeenAt }
        if (fresh.isEmpty()) return@LaunchedEffect
        com.fivebroz.android.data.Prefs.downloadsToldAt = fresh.maxOf { it.doneAt }
        android.util.Log.i("5broz", "downloads ready, said on screen: ${fresh.size}")
        ItemEvents.toastMs = 7000L
        ItemEvents.toast = if (fresh.size == 1) "جاهز بدون نت ✓ ${fresh[0].name}" + (if (fresh[0].label.isNotBlank()) " · ${fresh[0].label}" else "") + " — في «التنزيلات»"
            else "${fresh.size} تنزيلات جاهزة بدون نت ✓ — في «التنزيلات»"
    }
    // opened with no internet and something saved: straight to what can be watched
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1500)
        if (!com.fivebroz.android.data.Connectivity.online && dl.any { it.status == "done" }) tab = Tab.Downloads
    }
    if (tab !in tabs && !(tab in HomeReached && !isTv)) tab = Tab.Home
    var askExitCode by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var join by remember { mutableStateOf(false) }
    var addons by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var tvMenu by remember { mutableStateOf(false) }
    var railOn by remember { mutableStateOf(false) } // the rail takes focus only after a side press
    var remote by remember { mutableStateOf<String?>(null) } // "" = pick a TV
    var downloads by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var tvCode by remember { mutableStateOf(false) }
    // A scanned TV code opens that TV's remote.
    androidx.compose.runtime.LaunchedEffect(PendingRemote.tv) {
        PendingRemote.tv?.let { remote = it; PendingRemote.tv = null }
    }
    // A phone asked this TV to search or open something.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.fivebroz.android.RemoteBus.events.collect { e ->
            when (e) {
                is com.fivebroz.android.RemoteEvent.Search -> { RemoteSearch.text = e.text; tab = Tab.Search }
                is com.fivebroz.android.RemoteEvent.Open -> onOpen(Preview(id = e.id, type = e.type, name = ""))
            }
        }
    }
    // Back from another tab returns home first, like every streaming app.
    androidx.activity.compose.BackHandler(enabled = tab != Tab.Home) { tab = Tab.Home }

    val switchProfile = {
        // Leaving a kids profile needs the household code (parental lock).
        if (Prefs.profileKids) askExitCode = true else onSwitchProfile()
    }

    val pages: @Composable (Tab) -> Unit = { t ->
        androidx.compose.runtime.SideEffect {
            com.fivebroz.android.Perf.tab = t.name.lowercase()
            com.fivebroz.android.Perf.screen = t.name.lowercase()
        }
        when (t) {
            Tab.Home -> HomeScreen(onOpen, onGo = { tab = it }) { menu = true }
            Tab.Search -> SearchScreen(onOpen)
            Tab.Library -> LibraryScreen(onOpen)
            Tab.Tonight -> TonightScreen(onOpen)
            Tab.Live, Tab.Football -> SportHub(bottom = if (!isTv && !LocalIsTablet.current) BottomBarSpace else 0.dp)
            Tab.Downloads -> DownloadsScreen(bottom = if (!isTv && !LocalIsTablet.current) BottomBarSpace else 0.dp) { tab = Tab.Home }
        }
    }

    // TV screensaver after a few idle minutes (any key wakes it).
    var lastKey by remember { mutableStateOf(System.currentTimeMillis()) }
    var saving by remember { mutableStateOf(false) }
    if (isTv) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(15_000)
                if (Prefs.screensaver && !saving && System.currentTimeMillis() - lastKey > 4 * 60_000) saving = true
            }
        }
    }
    if (isTv) {
        Box(
            Modifier.fillMaxSize().onPreviewKeyEvent {
                lastKey = System.currentTimeMillis()
                if (saving) {
                    saving = false
                    true
                } else {
                    false
                }
            },
        ) {
            // The rail is entered only with the side arrow: up/down inside a page never wander into it
            // (Google TV / Netflix). Up from the first row reaches the page's top bar directly.
            val fm = androidx.compose.ui.platform.LocalFocusManager.current
            // Rescue path: if focus was lost entirely (initial request raced a
            // slow first composition, a dialog closed into nowhere, returning
            // from the player), MainActivity calls this on the next arrow/OK
            // press so the press plants focus instead of dying. moveFocus with
            // nothing focused searches from the root and lands on the first item.
            androidx.compose.runtime.SideEffect {
                RemoteFocus.rescue = { dir -> runCatching { fm.moveFocus(dir) }.getOrDefault(false) }
            }
            androidx.compose.runtime.DisposableEffect(Unit) {
                onDispose { RemoteFocus.rescue = null }
            }
            // Tab switches recompose the page instantly; if the old page held
            // focus and the new one hasn't claimed it, plant it after a beat
            // instead of waiting for a dead first press.
            androidx.compose.runtime.LaunchedEffect(tab) {
                kotlinx.coroutines.delay(400)
                if (RemoteFocus.focused <= 0) {
                    runCatching { fm.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }
                }
            }
            val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
            val railFr = remember { androidx.compose.ui.focus.FocusRequester() }
            Box(
                Modifier.fillMaxSize().padding(start = RAIL).onKeyEvent { e ->
                    if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
                    val dir = when (e.key) {
                        androidx.compose.ui.input.key.Key.DirectionUp -> androidx.compose.ui.focus.FocusDirection.Up
                        androidx.compose.ui.input.key.Key.DirectionDown -> androidx.compose.ui.focus.FocusDirection.Down
                        androidx.compose.ui.input.key.Key.DirectionLeft -> androidx.compose.ui.focus.FocusDirection.Left
                        androidx.compose.ui.input.key.Key.DirectionRight -> androidx.compose.ui.focus.FocusDirection.Right
                        else -> return@onKeyEvent false
                    }
                    if (fm.moveFocus(dir)) return@onKeyEvent true
                    val towardRail = if (rtl) e.key == androidx.compose.ui.input.key.Key.DirectionRight else e.key == androidx.compose.ui.input.key.Key.DirectionLeft
                    if (towardRail) {
                        railOn = true // the rail takes focus once it is focusable (see TvRail)
                        return@onKeyEvent true
                    }
                    // Not toward the rail: don't swallow — let Compose's own focus
                    // search try, instead of the press dying here.
                    false
                },
            ) {
                pages(tab) // instant switch: composing two heavy screens at once froze weak TVs
            }
            TvRail(
                tab, tabs, active, ready, { tab = it }, railOn, { railOn = false }, railFr,
                onSettings = { settings = true },
                onRemote = { tvCode = true },
            ) { tvMenu = true }
            if (tvMenu) {
                ActionSheet(
                    Prefs.profileName,
                    buildList {
                        add(SheetItem(Icons.Party, "تبديل الملف") { switchProfile() })
                        add(SheetItem(Icons.Edit, "الإعدادات") { settings = true })
                        if (!Prefs.profileKids) add(SheetItem(Icons.Sources, "الإضافات") { addons = true })
                        add(SheetItem(Icons.Remote, "جوالك ريموت") { tvCode = true })
                        add(SheetItem(Icons.Join, "انضمام لغرفة مشاهدة") { join = true })
                    },
                ) { tvMenu = false }
            }
            OneTimeTip(
                "tvmenu", "على أي بوستر: زر القائمة في الريموت (أو ضغطة مطوّلة على OK) يفتح خيارات سريعة.",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
            )
            if (saving) {
                val items = remember { Api.cachedHome(Prefs.profileKids || Prefs.profileFamily)?.let { it.heroes + it.top10 + it.rows.flatMap { r -> r.items } } ?: emptyList() }
                Screensaver(items)
            }
        }
    } else {
        if (LocalIsTablet.current) {
            // Tablets: a navigation rail on the side instead of a phone's bottom bar.
            Row(Modifier.fillMaxSize()) {
                TabletRail(tab, tabs, active, ready, { tab = it }) { menu = true }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    pages(tab) // instant switch: composing two heavy screens at once froze weak TVs
                }
            }
        } else {
            // Phones: content runs under a floating, frosted bar.
            Box(Modifier.fillMaxSize()) {
                pages(tab) // instant switch: composing two heavy screens at once froze weak TVs
                Box(Modifier.align(Alignment.BottomCenter)) { PhoneBottomBar(tab, tabs, active, ready) { tab = it } }
            }
        }
    }

    if (menu) {
        ProfileMenu(
            onDismiss = { menu = false },
            onSwitch = { menu = false; switchProfile() },
            onJoin = { menu = false; join = true },
            onAddons = { menu = false; addons = true },
            onSettings = { menu = false; settings = true },
            onRemote = { menu = false; remote = "" },
            onDownloads = { menu = false; if (Tab.Downloads in tabs) tab = Tab.Downloads else downloads = true },
            onImport = { menu = false; importing = true },
            onOpen = onOpen,
        )
    }
    remote?.let { pre ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { remote = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { RemoteScreen(pre.ifBlank { null }) { remote = null } }
    }
    OfflineBar(isTv) { tab = Tab.Downloads }
    if (importing) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { importing = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { ImportScreen { importing = false } }
    }
    if (downloads) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { downloads = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { DownloadsScreen { downloads = false } }
    }
    if (tvCode) TvRemoteCode { tvCode = false }
    if (join) JoinPartyDialog { join = false }
    if (addons) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { addons = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { AddonsScreen { addons = false } }
    }
    if (settings) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { settings = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { SettingsScreen(onBack = { settings = false }, onAddons = { settings = false; addons = true }) }
    }
    if (askExitCode) {
        CodeDialog(
            title = "الخروج من وضع الأطفال",
            onDismiss = { askExitCode = false },
            onOk = {
                askExitCode = false
                onSwitchProfile()
            },
        )
    }
}

@Composable
fun Wordmark(size: Int = 26) {
    Text(
        // the site's mark: 5 and a gold "broz"
        buildAnnotatedString {
            append("5")
            withStyle(SpanStyle(color = C.Gold)) { append("broz") }
        },
        fontFamily = Cormorant,
        fontWeight = FontWeight.SemiBold,
        fontSize = (size * 1.05f).sp,
        // a full-height 5 (the face's own figures sit low, like a letter)
        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "lnum"),
        letterSpacing = (-0.6).sp,
        color = C.Paper,
    )
}

/**
 * Google-TV-style rail: icons only, opens with labels while it holds focus. It can be focused only
 * after a side press from the page ([on]); leaving it makes it unreachable again.
 */
@Composable
private fun TvRail(
    tab: Tab,
    tabs: List<Tab>,
    active: Int,
    ready: Int,
    onTab: (Tab) -> Unit,
    on: Boolean,
    onLeave: () -> Unit,
    entry: androidx.compose.ui.focus.FocusRequester,
    onSettings: () -> Unit,
    onRemote: () -> Unit,
    onProfile: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    // after the composition that made the items focusable, not before
    androidx.compose.runtime.LaunchedEffect(on) { if (on && !open) entry.focusWithRetry() }
    val w by animateDpAsState(if (open) 230.dp else RAIL, tween(280, easing = EaseInOut), label = "rail")
    Column(
        Modifier
            .fillMaxHeight()
            .width(w)
            .background(
                if (open) Brush.horizontalGradient(0f to C.Ink950, 0.8f to C.Ink950, 1f to C.Ink950.copy(alpha = 0.0f))
                else Brush.horizontalGradient(listOf(C.Ink950.copy(alpha = 0.85f), C.Ink950.copy(alpha = 0.0f))),
            )
            .onFocusChanged {
                if (open && !it.hasFocus) onLeave()
                open = it.hasFocus
            }
            // up/down stay in the rail; only a side press leaves it
            .focusProperties {
                onExit = {
                    if (requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Up ||
                        requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Down
                    ) cancelFocusChange()
                }
            }
            .focusGroup()
            .padding(vertical = 22.dp, horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.height(40.dp).padding(start = 8.dp), contentAlignment = Alignment.CenterStart) {
            if (open) Wordmark(26) else Text("5", fontFamily = Cormorant, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, color = C.Gold)
        }
        Spacer(Modifier.height(12.dp))
        tabs.forEach { t ->
            RailItem(t.label, t == tab, open, { onTab(t) }, on, if (t == tab) entry else null) {
                TabIcon(t, it, 22.dp, active, ready)
            }
        }
        Spacer(Modifier.weight(1f))
        // One press away instead of hidden under the profile.
        RailItem("جوالك ريموت", false, open, onRemote, on) { Icon(Icons.Remote, null, Modifier.size(22.dp), tint = it) }
        RailItem("الإعدادات", false, open, onSettings, on) { Icon(Icons.Edit, null, Modifier.size(22.dp), tint = it) }
        Spacer(Modifier.height(6.dp))
        RailItem(Prefs.profileName, false, open, onProfile, on) {
            Avatar(Prefs.current(), 26.dp)
        }
    }
}

@Composable
private fun RailItem(
    label: String,
    selected: Boolean,
    open: Boolean,
    onClick: () -> Unit,
    on: Boolean = true,
    fr: androidx.compose.ui.focus.FocusRequester? = null,
    icon: @Composable (Color) -> Unit,
) {
    Focusable(onClick, Modifier.fillMaxWidth().focusProperties { canFocus = on }, RoundedCornerShape(12.dp), lift = 1.02f, ring = false, focusRequester = fr) { f ->
        val tint = when {
            f -> C.Ink950
            selected -> C.Gold
            else -> C.Muted
        }
        Row(
            Modifier.fillMaxWidth()
                .background(if (f) C.Paper else Color.Transparent)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            icon(tint)
            if (open) Text(label, style = MaterialTheme.typography.labelLarge, color = if (f) C.Ink950 else if (selected) C.Paper else C.Muted, maxLines = 1)
        }
    }
}

/**
 * The top of a phone's home: no bar. The wordmark, the kind of home (الكل ▾) and your picture sit
 * straight on the poster and leave with it as you scroll, so the picture is the first thing you see
 * and nothing stays stuck over the page.
 */
@Composable
fun PhoneHeader(
    hidden: () -> Float,
    onProfile: () -> Unit,
    kind: (@Composable () -> Unit)? = null,
    onLogo: (() -> Unit)? = null,
    onLogoLong: (() -> Unit)? = null,
    newDot: Boolean = false,
) {
    // gone before it reaches the clock and battery: it never slides under them
    val fade = with(androidx.compose.ui.platform.LocalDensity.current) { 34.dp.toPx() }
    Box(
        Modifier
            .fillMaxWidth()
            // read while drawing, not composing: scrolling the home doesn't recompose it
            .graphicsLayer {
                val h = hidden()
                translationY = -h
                alpha = (1f - h / fade).coerceIn(0f, 1f)
            }
            // a soft shade from the top so the words read on a bright poster; it leaves with them
            .drawBehind {
                val wash = 56.dp.toPx()
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f), 0.6f to Color.Black.copy(alpha = 0.25f), 1f to Color.Transparent,
                        endY = size.height + wash,
                    ),
                    size = androidx.compose.ui.geometry.Size(size.width, size.height + wash),
                )
            }
            .statusBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // the wordmark: a tap goes back to the top; a long press also brings the page up to date
            Focusable({ onLogo?.invoke() }, shape = RoundedCornerShape(8.dp), lift = 1f, ring = false, onLongClick = onLogoLong) { Wordmark(20) }
            if (kind != null) { Spacer(Modifier.width(12.dp)); kind() }
            Spacer(Modifier.weight(1f))
            Focusable(onProfile, shape = CircleShape, lift = 1f, ring = false) {
                Box {
                    Box(Modifier.border(1.dp, C.Paper.copy(alpha = 0.35f), CircleShape).padding(2.dp)) { Avatar(Prefs.current(), 30.dp) }
                    // a new episode of something this profile follows
                    if (newDot) Box(
                        Modifier.align(Alignment.TopEnd).size(10.dp).border(2.dp, Color.Black, CircleShape).background(C.Gold, CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneBottomBar(tab: Tab, tabs: List<Tab>, active: Int, ready: Int, onTab: (Tab) -> Unit) {
    val pill = RoundedCornerShape(50)
    var barW by remember { mutableStateOf(0) }
    val n = tabs.size
    val idx = tabs.indexOf(tab) // -1 on a page reached from the home (الليلة): nothing is marked
    // a pill behind the chosen tab that slides to the next one (ease-in-out, no bounce);
    // it fades out on a page reached from the home (الليلة), where no tab is chosen
    val at by androidx.compose.animation.core.animateFloatAsState(
        idx.coerceAtLeast(0).toFloat(), tween(280, easing = EaseInOut), label = "tabPill",
    )
    val pillAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (idx >= 0) 1f else 0f, tween(280, easing = EaseInOut), label = "tabPillAlpha",
    )
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box(
        Modifier
            // the page fades out before it reaches the bar, so no words show around it
            .drawBehind { drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.5f to C.Ink950.copy(alpha = 0.85f), 1f to C.Ink950)) }
            .navigationBarsPadding()
            .padding(horizontal = 28.dp, vertical = 10.dp)
            .fillMaxWidth()
            .shadow(14.dp, pill, ambientColor = Color.Black, spotColor = Color.Black)
            .background(Color(0xF20E0F12), pill)
            .border(0.5.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.04f))), pill)
            .height(56.dp)
            .onSizeChanged { barW = it.width },
        contentAlignment = Alignment.CenterStart,
    ) {
        if (barW > 0) {
            val cell = with(density) { (barW / n).toDp() }
            Box(
                Modifier
                    .offset(x = cell * at + 4.dp)
                    .size(width = cell - 8.dp, height = 48.dp)
                    .graphicsLayer { alpha = pillAlpha }
                    .background(C.Ink700, pill),
            )
        }
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { t ->
                val on = t == tab
                Focusable(onClick = { onTab(t) }, lift = 1f, ring = false, modifier = Modifier.weight(1f)) {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        TabIcon(t, if (on) C.Gold else C.Paper.copy(alpha = 0.55f), 21.dp, active, ready)
                        Spacer(Modifier.height(2.dp))
                        Text(t.shortLabel, fontSize = 10.sp, maxLines = 1, color = if (on) C.Gold else C.Paper.copy(alpha = 0.55f), fontFamily = Cairo, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

/** Phone: tapping your avatar opens a small sheet instead of leaving straight away. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ProfileMenu(onDismiss: () -> Unit, onSwitch: () -> Unit, onJoin: () -> Unit, onAddons: () -> Unit, onSettings: () -> Unit, onRemote: () -> Unit, onDownloads: () -> Unit, onImport: () -> Unit = {}, onOpen: (Preview) -> Unit = {}) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, containerColor = C.Ink900) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Avatar(Prefs.current(), 52.dp)
                Column {
                    Text(Prefs.profileName, style = MaterialTheme.typography.titleLarge)
                    Text("الإصدار ${com.fivebroz.android.BuildConfig.VERSION_NAME}", color = C.Muted, style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.height(18.dp))
            // new episodes of what this profile follows (the gold dot on the avatar)
            NewEpisodes.items.take(3).forEach { p -> MenuRow(Icons.Tv, "حلقة جديدة: ${p.name}") { onDismiss(); onOpen(p) } }
            MenuRow(Icons.Remote, "ريموت التلفزيون", onRemote)
            MenuRow(Icons.Download, "التنزيلات", onDownloads)
            if (!Prefs.profileKids) MenuRow(Icons.Sources, "انقل من ستريميو أو نوفيو", onImport)
            MenuRow(Icons.Join, "انضمام لغرفة مشاهدة", onJoin)
            MenuRow(Icons.Party, "تبديل الملف", onSwitch)
            if (!Prefs.profileKids) MenuRow(Icons.Sources, "الإضافات", onAddons)
            MenuRow(Icons.Edit, "الإعدادات", onSettings)
        }
    }
}

@Composable
internal fun MenuRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Focusable(onClick, Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), lift = 1f, ring = false) { f ->
        Row(
            Modifier.fillMaxWidth().background(if (f) C.Ink700 else Color.Transparent).padding(horizontal = 6.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Ic(icon, 22.dp)
            Text(label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * When the internet goes: a calm bar at the top, not a broken screen. The phone offers to try
 * again or to watch what is downloaded; when the connection returns the bar says so briefly and
 * the screens reload by themselves. It never takes the remote's focus.
 */
@Composable
private fun OfflineBar(isTv: Boolean, onDownloads: () -> Unit) {
    val online = com.fivebroz.android.data.Connectivity.online
    var showBack by remember { mutableStateOf(false) }
    var wasOff by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(online) {
        if (!online) wasOff = true
        else if (wasOff) { wasOff = false; showBack = true; kotlinx.coroutines.delay(2200); showBack = false }
    }
    if (online && !showBack) return
    androidx.compose.ui.window.Popup(
        alignment = Alignment.TopCenter,
        offset = androidx.compose.ui.unit.IntOffset(0, with(androidx.compose.ui.platform.LocalDensity.current) { (if (isTv) 20.dp else 44.dp).roundToPx() }),
        properties = androidx.compose.ui.window.PopupProperties(focusable = false),
    ) {
        Row(
            Modifier.background(if (online) C.Ink800 else Color(0xFF2A1F1F), RoundedCornerShape(50))
                .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                .padding(start = 16.dp, end = if (online || isTv) 16.dp else 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(7.dp).background(if (online) C.Gold else Color(0xFFE5807A), androidx.compose.foundation.shape.CircleShape))
            Text(
                if (online) "رجع الاتصال" else "ما فيه اتصال بالإنترنت",
                color = C.Paper, style = MaterialTheme.typography.labelLarge,
            )
            if (!online && !isTv) {
                Text(
                    "حاول مرة ثانية",
                    Modifier.clip(RoundedCornerShape(50)).clickable { com.fivebroz.android.data.Connectivity.check() }
                        .background(Color.White.copy(alpha = 0.1f)).padding(horizontal = 12.dp, vertical = 6.dp),
                    color = C.Paper, style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    "التنزيلات",
                    Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onDownloads)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    color = C.Gold, style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}
