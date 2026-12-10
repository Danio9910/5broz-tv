package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.fivebroz.android.data.Live
import com.fivebroz.android.player.LivePlayerActivity
import kotlinx.coroutines.launch

/** «مباشر»: the household's IPTV channels. Asks for the subscription once, then shows the lineup. */
@Composable
fun LiveScreen(bottom: Dp = 0.dp) {
    var hasLogin by remember { mutableStateOf(Live.login != null) }
    if (!hasLogin) LiveSetup(bottom) { hasLogin = true } else LiveLineup(bottom) { hasLogin = false }
}

/** Typing in the subscription: server, user name, password. Checked with the provider before it's kept. */
@Composable
fun LiveSetup(bottom: Dp = 0.dp, onDone: () -> Unit) {
    val tv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(Live.login?.server ?: "") }
    var user by remember { mutableStateOf(Live.login?.user ?: "") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    fun go() {
        if (server.isBlank() || user.isBlank() || pass.isBlank()) { err = "عبّ الثلاث خانات."; return }
        busy = true; err = null
        scope.launch {
            val l = Live.Login(Live.normalize(server), user.trim(), pass)
            val e = Live.check(l)
            if (e == null) { Live.save(l); onDone() } else err = e
            busy = false
        }
    }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = if (tv) 120.dp else 24.dp).padding(top = if (tv) 60.dp else 32.dp, bottom = bottom),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).background(C.Gold.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) { Ic(Icons.Tv, 26.dp, C.Gold) }
        VSpace(14.dp)
        Text("مباشر", style = MaterialTheme.typography.headlineSmall, color = C.Paper)
        VSpace(6.dp)
        Text(
            "حط بيانات اشتراك IPTV حقك. تنحفظ على هالجهاز بس، مشفّرة، وما تنرسل لأي مكان غير مزوّدك.",
            color = C.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        )
        VSpace(22.dp)
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(server, { server = it }, "رابط السيرفر (مثل https://example.com:8080)", onDone = {}, plainText = true)
            Field(user, { user = it }, "اسم المستخدم", onDone = {}, plainText = true)
            Field(pass, { pass = it }, "كلمة المرور", onDone = { go() }, secret = true)
            err?.let { Text(it, color = Color(0xFFFF8A8D), style = MaterialTheme.typography.bodySmall) }
            VSpace(4.dp)
            GoldButton(if (busy) "نتأكد…" else "اربط", { if (!busy) go() }, fill = true)
        }
    }
}

@Composable
private fun LiveLineup(bottom: Dp, onLoggedOut: () -> Unit) {
    val tv = LocalIsTv.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var lineup by remember { mutableStateOf(Live.cached()) }
    var err by remember { mutableStateOf<String?>(null) }
    var cat by remember { mutableStateOf("fav") }
    var query by remember { mutableStateOf("") }
    var favs by remember { mutableStateOf(Live.favourites) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        err = null
        runCatching { Live.lineup(force = tick > 0) }
            .onSuccess { lineup = it }
            .onFailure { if (lineup == null) err = "ما قدرنا نجيب القنوات من مزوّدك. تأكد من النت أو من الاشتراك." }
    }
    // first visit: the favourites are empty, so open on everything
    LaunchedEffect(lineup != null) { if (cat == "fav" && favs.isEmpty()) cat = "all" }

    val l = lineup
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // title + search
        Row(
            Modifier.fillMaxWidth().padding(horizontal = if (tv) 48.dp else 18.dp).padding(top = if (tv) 28.dp else 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("مباشر", style = if (tv) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall, color = C.Paper)
            Field(query, { query = it }, "دوّر قناة", onDone = {}, modifier = Modifier.weight(1f), arabic = true, center = false)
            Focusable({ tick++ }, shape = CircleShape, lift = 1.05f) {
                Box(Modifier.size(42.dp).background(C.Ink800, CircleShape), contentAlignment = Alignment.Center) { Ic(Icons.Rewind, 18.dp, C.Paper.copy(alpha = 0.75f)) }
            }
        }
        when {
            l == null && err == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = C.Paper.copy(alpha = 0.7f), strokeWidth = 2.dp) }
            l == null -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(err ?: "", color = C.Paper, textAlign = TextAlign.Center)
                VSpace(14.dp)
                GoldButton("حاول مرة ثانية", { tick++ })
                VSpace(8.dp)
                GoldButton("غيّر بيانات الاشتراك", { Live.forget(); onLoggedOut() }, filled = false)
            }
            else -> {
                // the provider's own groups, after «المفضلة» and «الكل»
                val chips = remember(l) { listOf("fav" to "⭐ المفضلة", "all" to "الكل") + l.categories.filter { c -> l.channels.any { it.category == c.id } }.map { it.id to it.name } }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = if (tv) 48.dp else 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    items(chips, key = { it.first }) { (id, name) ->
                        val on = id == cat
                        Focusable({ cat = id }, shape = RoundedCornerShape(50), lift = 1.04f) {
                            Text(
                                name, maxLines = 1,
                                modifier = Modifier.background(if (on) C.Gold else C.Ink800, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 7.dp),
                                color = if (on) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                val shown = remember(l, cat, query, favs) {
                    val base = when (cat) {
                        "fav" -> l.channels.filter { it.id in favs }
                        "all" -> l.channels
                        else -> l.channels.filter { it.category == cat }
                    }
                    val q = query.trim()
                    if (q.isEmpty()) base else l.channels.filter { it.name.contains(q, ignoreCase = true) }
                }
                val last = remember(l) { l.channels.firstOrNull { it.id == Live.lastChannel } }
                LazyVerticalGrid(
                    columns = if (tv) GridCells.Adaptive(220.dp) else GridCells.Fixed(1),
                    contentPadding = PaddingValues(start = if (tv) 48.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (tv) 14.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(if (tv) 14.dp else 2.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (last != null && query.isBlank()) item(key = "last", span = { GridItemSpan(maxLineSpan) }) {
                        Focusable({ LivePlayerActivity.start(ctx, listOf(last), 0) }, Modifier.padding(bottom = 8.dp), shape = RoundedCornerShape(14.dp), lift = 1.02f) {
                            Row(
                                Modifier.fillMaxWidth().background(C.Paper.copy(alpha = 0.06f), RoundedCornerShape(14.dp)).border(0.5.dp, C.Paper.copy(alpha = 0.1f), RoundedCornerShape(14.dp)).padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Ic(Icons.Play, 18.dp, C.Gold)
                                Text("كمّل على ${last.name}", color = C.Paper, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            }
                        }
                    }
                    if (shown.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            if (cat == "fav" && query.isBlank()) "ما عندك مفضلة بعد. اضغط ضغطة مطوّلة على أي قناة عشان تثبّتها هنا." else "ما فيه قنوات بهالاختيار.",
                            color = C.Muted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
                        )
                    }
                    items(shown, key = { it.id }) { ch ->
                        val fav = ch.id in favs
                        val open = { LivePlayerActivity.start(ctx, shown, shown.indexOf(ch)) }
                        val toggle = { Live.toggleFavourite(ch.id); favs = Live.favourites }
                        if (tv) ChannelCard(ch, fav, open, toggle) else ChannelRow(ch, fav, open, toggle)
                    }
                }
            }
        }
    }
}

@Composable
private fun Logo(ch: Live.Channel, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
        if (ch.logo != null) AsyncImage(ch.logo, null, Modifier.fillMaxSize().padding(5.dp))
        else Text(ch.name.take(2), color = C.Paper.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun NowLine(ch: Live.Channel) {
    var now by remember(ch.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(ch.id) { now = Live.now(ch)?.now }
    now?.let { Text(it, color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
}

@Composable
private fun ChannelRow(ch: Live.Channel, fav: Boolean, onOpen: () -> Unit, onFav: () -> Unit) {
    Focusable(onOpen, shape = RoundedCornerShape(12.dp), lift = 1f, ring = false, onLongClick = onFav) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Logo(ch, 46.dp)
            Column(Modifier.weight(1f)) {
                Text(ch.name, color = C.Paper, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                NowLine(ch)
            }
            Box(Modifier.size(40.dp).clip(CircleShape).then(Modifier), contentAlignment = Alignment.Center) {
                Focusable(onFav, shape = CircleShape, lift = 1.1f, ring = false) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Ic(Icons.Star, 18.dp, if (fav) C.Gold else C.Paper.copy(alpha = 0.3f)) }
                }
            }
        }
    }
}

@Composable
private fun ChannelCard(ch: Live.Channel, fav: Boolean, onOpen: () -> Unit, onFav: () -> Unit) {
    Focusable(onOpen, shape = RoundedCornerShape(16.dp), onLongClick = onFav) { focused ->
        Column(
            Modifier.fillMaxWidth().background(if (focused) C.Ink700 else C.Ink900, RoundedCornerShape(16.dp)).padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(ch, 52.dp)
                Spacer(Modifier.weight(1f))
                if (fav) Ic(Icons.Star, 18.dp, C.Gold)
            }
            VSpace(10.dp)
            Text(ch.name, color = C.Paper, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            NowLine(ch)
        }
    }
}
