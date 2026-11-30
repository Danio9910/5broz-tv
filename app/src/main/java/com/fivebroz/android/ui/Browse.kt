package com.fivebroz.android.ui

import kotlinx.coroutines.launch
import com.fivebroz.android.data.Prefs
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Preview
import com.fivebroz.android.data.Browse
import com.fivebroz.android.data.ResumeItem
import kotlinx.coroutines.delay

@Composable
private fun PosterGrid(
    items: List<Preview>,
    onOpen: (Preview) -> Unit,
    header: (@Composable () -> Unit)? = null,
    onNearEnd: (() -> Unit)? = null, // endless: asked for more as the end comes into view
) {
    val w = posterWidth()
    val g = gutter()
    val state = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    if (onNearEnd != null) {
        val near by remember {
            androidx.compose.runtime.derivedStateOf {
                val info = state.layoutInfo
                (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 14
            }
        }
        LaunchedEffect(near, items.size) { if (near) onNearEnd() }
    }
    LazyVerticalGrid(
        state = state,
        columns = GridCells.Adaptive(w),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = g, end = g, top = if (LocalIsTv.current) 32.dp else 8.dp, bottom = if (LocalIsTv.current || LocalIsTablet.current) 40.dp else BottomBarSpace),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
        items(items, key = { it.id }) { Poster(it, w, onClick = { onOpen(it) }) }
    }
}

/** Pages of titles, fetched one after another as the grid nears its end (no repeats). */
private class Pages(private val load: suspend (Int) -> List<Preview>) {
    val items = androidx.compose.runtime.mutableStateListOf<Preview>()
    var started by mutableStateOf(false)
    var done by mutableStateOf(false)
    private var page = 0
    private var busy = false
    private val seen = HashSet<String>()

    suspend fun next() {
        if (busy || done) return
        busy = true
        val got = runCatching { load(page + 1) }.getOrDefault(emptyList())
        page++
        val add = got.filter { seen.add(it.id) }
        items.addAll(add)
        if (got.isEmpty() || page >= 60) done = true
        started = true
        busy = false
    }
}

/** A row's whole list ("عرض الكل"), endless. */
@Composable
fun MoreScreen(title: String, more: String, onOpen: (Preview) -> Unit, onBack: () -> Unit) {
    val pages = remember(more) { Pages { Api.more(more, it) } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(more) { pages.next() }
    Box(Modifier.fillMaxSize().background(C.Ink950)) {
        if (!pages.started) Centered("…")
        else PosterGrid(pages.items, onOpen, header = { PageTitle(title) }, onNearEnd = { scope.launch { pages.next() } })
        if (!LocalIsTv.current) BackDot(onBack)
    }
}

@Composable
private fun BackDot(onBack: () -> Unit) {
    Focusable(onBack, Modifier.statusBarsPadding().padding(12.dp), shape = CircleShape, lift = 1f, ring = false) {
        Box(Modifier.padding(8.dp)) { Ic(Icons.Back, 20.dp) }
    }
}

// ---------------------------------------------------------------- the library's filters

private class Pick(val label: String, val apply: (Browse) -> Browse, val on: (Browse) -> Boolean)

private val THIS_YEAR = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

private fun decade(label: String, from: Int, to: Int) = Pick(label, { it.copy(from = from, to = to) }, { it.from == from && it.to == to })

private val TYPES = listOf(
    Pick("أفلام", { it.copy(type = "movie") }, { it.type == "movie" }),
    Pick("مسلسلات", { it.copy(type = "series") }, { it.type == "series" }),
    Pick("أنمي", { it.copy(type = "anime") }, { it.type == "anime" }),
)

private val YEARS = listOf(
    decade("هالسنة", THIS_YEAR, THIS_YEAR),
    decade("من 2020", 2020, THIS_YEAR),
    decade("عقد 2010", 2010, 2019),
    decade("عقد 2000", 2000, 2009),
    decade("التسعينات", 1990, 1999),
    decade("الثمانينات", 1980, 1989),
    decade("السبعينات", 1970, 1979),
    decade("الستينات", 1960, 1969),
    decade("الخمسينات", 1950, 1959),
    decade("الأربعينات", 1940, 1949),
    decade("الثلاثينات", 1930, 1939),
    decade("العشرينات (1920)", 1920, 1929),
)

private fun lang(label: String, l: String) = Pick(label, { it.copy(lang = l, country = null) }, { it.lang == l && it.country == null })
private fun country(label: String, c: String, l: String? = null) = Pick(label, { it.copy(country = c, lang = l) }, { it.country == c })

private val PLACES = listOf(
    lang("عربي", "ar"),
    country("خليجي", "gulf"),
    country("مصري", "EG", "ar"),
    lang("كوري", "ko"),
    lang("ياباني", "ja"),
    lang("تركي", "tr"),
    lang("هندي", "hi"),
    lang("صيني", "zh"),
    lang("إسباني", "es"),
    lang("فرنسي", "fr"),
    lang("إنجليزي", "en"),
)

private val SORTS = listOf(
    Pick("الأشهر", { it.copy(sort = "popular") }, { it.sort == "popular" }),
    Pick("الأحدث", { it.copy(sort = "new") }, { it.sort == "new" }),
    Pick("الأعلى تقييماً", { it.copy(sort = "top") }, { it.sort == "top" }),
)

private fun genrePicks(kids: Boolean) = (if (kids) KIDS_GENRES else GENRES).map { gn ->
    Pick(gn.label, { it.copy(genre = gn.movie ?: "-", tvgenre = gn.tv ?: "-") }, { it.genre == (gn.movie ?: "-") && it.tvgenre == (gn.tv ?: "-") })
}

/** The words for what's picked: "أفلام، كوري، التسعينات". */
private fun describe(f: Browse, kids: Boolean): String {
    val parts = listOfNotNull(
        TYPES.firstOrNull { it.on(f) }?.label,
        genrePicks(kids).firstOrNull { it.on(f) }?.label,
        PLACES.firstOrNull { it.on(f) }?.label,
        YEARS.firstOrNull { it.on(f) }?.label,
        SORTS.firstOrNull { it.on(f) && f.sort != "popular" }?.label,
    )
    return if (parts.isEmpty()) "كل شي، الأشهر أول" else parts.joinToString("، ")
}

/**
 * Optional filters over the whole library: five quiet buttons; one opens its choices under
 * it. Nothing picked = everything, most popular first.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Filters(f: Browse, kids: Boolean, onChange: (Browse) -> Unit) {
    var open by remember { mutableStateOf<String?>(null) }
    val groups = listOf(
        Triple("النوع", TYPES, { b: Browse -> b.copy(type = null) }),
        Triple("التصنيف", genrePicks(kids), { b: Browse -> b.copy(genre = null, tvgenre = null) }),
        Triple("البلد واللغة", PLACES, { b: Browse -> b.copy(lang = null, country = null) }),
        Triple("الفترة", YEARS, { b: Browse -> b.copy(from = null, to = null) }),
        Triple("الترتيب", SORTS, { b: Browse -> b.copy(sort = "popular") }),
    )
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        groups.forEach { (name, picks, _) ->
            val chosen = picks.firstOrNull { it.on(f) }?.takeIf { name != "الترتيب" || f.sort != "popular" }
            Chip(chosen?.label ?: name, chosen != null || open == name) { open = if (open == name) null else name }
        }
        if (f != Browse()) Chip("مسح", false) { onChange(Browse()); open = null }
    }
    val g = groups.firstOrNull { it.first == open } ?: return
    androidx.compose.foundation.layout.FlowRow(
        Modifier.padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (g.first != "الترتيب") Chip("الكل", g.second.none { it.on(f) }) { onChange(g.third(f)); open = null }
        g.second.forEach { p ->
            Chip(p.label, p.on(f)) { onChange(if (p.on(f)) g.third(f) else p.apply(f)); open = null }
        }
    }
}

private data class Genre(val label: String, val movie: String?, val tv: String?)

private val GENRES = listOf(
    Genre("أكشن", "28", "10759"),
    Genre("كوميديا", "35", "35"),
    Genre("دراما", "18", "18"),
    Genre("جريمة", "80", "80"),
    Genre("خيال علمي", "878", "10765"),
    Genre("إثارة", "53", null),
    Genre("رعب", "27", null),
    Genre("غموض", "9648", "9648"),
    Genre("رومانسي", "10749", null),
    Genre("رسوم متحركة", "16", "16"),
    Genre("عائلي", "10751", "10751"),
    Genre("وثائقي", "99", "99"),
    Genre("حرب", "10752", "10768"),
)

private val KIDS_GENRES = listOf(
    Genre("رسوم متحركة", "16", "16"),
    Genre("عائلي", "10751", "10751"),
    Genre("مغامرة", "12", "10759"),
    Genre("كوميديا", "35", "35"),
)

/** The library's last filters, kept while the app is open. */
object LibraryFilters {
    var last = Browse()
}

object RemoteSearch {
    var text by androidx.compose.runtime.mutableStateOf<String?>(null)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(onOpen: (Preview) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Preview>>(emptyList()) }
    // a sentence (not a title) may be a line from a film: which one says it
    var quote by remember { mutableStateOf<Api.Quote?>(null) }
    var searching by remember { mutableStateOf(false) }
    var understood by remember { mutableStateOf<String?>(null) }
    val listen = rememberVoice { said -> q = said }
    var recent by remember { mutableStateOf(Prefs.recentSearches) }
    // The whole library under the search field, filtered only by what's picked.
    var filters by remember { mutableStateOf(LibraryFilters.last) }
    val kids = Prefs.profileKids
    val pages = remember(filters) { Pages { Api.browse(filters, it) } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(filters) { LibraryFilters.last = filters; pages.next() }
    // Typed or spoken on a phone that's this TV's remote.
    LaunchedEffect(RemoteSearch.text) { RemoteSearch.text?.let { q = it; RemoteSearch.text = null } }
    LaunchedEffect(q) {
        val term = q.trim()
        if (term.length < 2) {
            results = emptyList()
            quote = null
            return@LaunchedEffect
        }
        delay(300) // wait until typing pauses
        searching = true
        // three words or more: maybe a remembered line (asked alongside, not instead)
        quote = null
        if (term.split(Regex("\\s+")).size >= 3) launch { quote = Api.quote(term) }
        val (list, read) = try {
            Api.searchAsk(term)
        } catch (_: Exception) {
            emptyList<Preview>() to null
        }
        results = list
        understood = read
        searching = false
    }

    val typing = q.trim().length >= 2
    val open: (Preview) -> Unit = { p ->
        if (typing) {
            Prefs.rememberSearch(q)
            recent = Prefs.recentSearches
        }
        onOpen(p)
    }
    // a line it's sure about: the card alone, not a grid of guesses under it
    val items = if (typing) (if (quote?.sure == true) emptyList() else results) else pages.items

    PosterGrid(items, open, onNearEnd = if (typing) null else ({ scope.launch { pages.next() } }), header = {
        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            PageTitle("بحث")
            Row(Modifier.fillMaxWidth().widthIn(max = 640.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(
                    q, { q = it }, "اسم فيلم، أو قل وش تبي: «فيلم يضحّك قصير»", {},
                    Modifier.weight(1f),
                    center = false,
                )
                if (canListen()) {
                    Focusable(listen, shape = CircleShape, lift = 1.08f, ring = true) { f ->
                        Box(Modifier.size(48.dp).background(if (f) C.Paper else C.Ink800, CircleShape), contentAlignment = Alignment.Center) {
                            Ic(Icons.Mic, 22.dp, if (f) C.Ink950 else C.Paper)
                        }
                    }
                }
            }
            val msg = when {
                searching -> "نبحث…"
                typing && results.isEmpty() -> "ما لقينا «${q.trim()}». جرّب اسم ثاني أو اوصف اللي تبيه."
                typing && understood != null -> "فهمنا: $understood"
                else -> null
            }
            if (msg != null && quote == null) {
                Text(msg, color = C.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
            }
            if (typing) quote?.let { QuoteCard(it, 0.dp, open) }
            if (!typing) {
                if (recent.isNotEmpty()) {
                    SectionTitle("عمليات بحث سابقة", Modifier.padding(top = 18.dp, bottom = 8.dp))
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        recent.forEach { r ->
                            Chip(r, false, onRemove = { Prefs.forgetSearch(r); recent = Prefs.recentSearches }) { q = r }
                        }
                    }
                }
                SectionTitle("تصفّح كل شي", Modifier.padding(top = 18.dp, bottom = 8.dp))
                Filters(filters, kids) { filters = it }
                SectionTitle(
                    when {
                        !pages.started -> "…"
                        pages.items.isEmpty() -> "ما فيه شي بهالاختيار. جرّب تشيل واحد من الفلاتر."
                        else -> describe(filters, kids)
                    },
                    Modifier.padding(top = 22.dp),
                )
            }
        }
    })
}

@Composable
private fun Chip(label: String, selected: Boolean, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    // Long-press (or the remote's menu key) removes a recent search.
    Focusable(onClick, shape = RoundedCornerShape(50), lift = 1.05f, ring = false, onLongClick = onRemove) { f ->
        androidx.compose.foundation.layout.Row(
            Modifier.background(if (f || selected) C.Paper else C.Ink800).padding(start = 14.dp, end = if (onRemove != null) 8.dp else 14.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(label, color = if (f || selected) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge)
            if (onRemove != null) {
                Focusable(onRemove, shape = androidx.compose.foundation.shape.CircleShape, lift = 1f, ring = false) {
                    Ic(Icons.Close, 14.dp, if (f || selected) C.Ink950 else C.Muted, Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
fun LibraryScreen(onOpen: (Preview) -> Unit) {
    var saved by remember { mutableStateOf<List<Preview>?>(null) }
    var resume by remember { mutableStateOf<List<ResumeItem>>(emptyList()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { saved = null }
    LaunchedEffect(ItemEvents.libraryVersion, ItemEvents.resumeVersion) { saved = null }
    LaunchedEffect(saved == null) {
        if (saved == null) {
            resume = Db.continueWatching()
            saved = Db.library()
        }
    }

    val s = saved
    if (s == null) return Centered("…")
    if (s.isEmpty() && resume.isEmpty()) {
        return Centered("قائمتك فارغة. اضغط «+ قائمتي» في صفحة أي عنوان ليظهر هنا.")
    }
    PosterGrid(s, onOpen, header = {
        Column {
            PageTitle("قائمتي")
            if (resume.isNotEmpty()) {
                PosterRow("متابعة المشاهدة", resume.map { it.item }, onOpen, 0.dp, progress = { i -> resume.getOrNull(i)?.progress })
            }
            if (s.isNotEmpty() && resume.isNotEmpty()) SectionTitle("المحفوظة", Modifier.padding(vertical = 6.dp))
        }
    })
}

/** Large page heading, clear of the status bar on phones. */
@Composable
fun PageTitle(text: String) {
    Text(
        text,
        modifier = Modifier.then(if (LocalIsTv.current) Modifier else Modifier.statusBarsPadding()).padding(top = 14.dp, bottom = 14.dp),
        style = MaterialTheme.typography.headlineMedium,
    )
}

/** "What shall we watch tonight?" — household suggestions, most votes first. */
@Composable
fun TonightScreen(onOpen: (Preview) -> Unit) {
    var list by remember { mutableStateOf<List<com.fivebroz.android.data.Suggestion>?>(null) }
    var tick by remember { mutableStateOf(0) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val g = gutter()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    LaunchedEffect(tick) { list = Db.suggestions() }

    androidx.compose.foundation.lazy.LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = g, end = g, top = if (LocalIsTv.current) 32.dp else 0.dp, bottom = if (LocalIsTv.current || LocalIsTablet.current) 40.dp else BottomBarSpace),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item("title") {
            Column {
                PageTitle("نشاهد الليلة")
                Text("اقترحوا وصوّتوا — الأعلى صوتاً يفوز.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                VSpace(14.dp)
            }
        }
        val l = list
        when {
            l == null -> items(3) { Skeleton(Modifier.fillMaxWidth().height(96.dp)) }
            // Empty: offer three popular picks to suggest with one tap.
            l.isEmpty() -> item("empty") {
                var picks by remember { mutableStateOf<List<Preview>>(emptyList()) }
                LaunchedEffect(Unit) { picks = Api.trending().take(3) }
                Column(Modifier.padding(top = 18.dp)) {
                    Text("لا اقتراحات بعد. ابدأوا بواحد من هذه:", color = C.Muted, style = MaterialTheme.typography.bodyLarge)
                    VSpace(12.dp)
                    picks.forEach { p ->
                        androidx.compose.foundation.layout.Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp)
                                .background(C.Ink900, androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).padding(10.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Img(p.poster, Modifier.width(54.dp).height(80.dp).background(C.Ink800))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                p.year?.let { Text(it, color = C.Muted, style = MaterialTheme.typography.labelMedium) }
                            }
                            GoldButton("اقترح", { scope.launch { Db.suggest(p); tick++ } }, filled = false, icon = Icons.Tonight)
                        }
                    }
                }
            }
            else -> items(l.size, key = { l[it].id }) { i ->
                val s = l[i]
                val leader = i == 0 && s.votes > 0
                androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth()
                        .background(if (leader) C.Gold.copy(alpha = 0.12f) else C.Ink900, androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                        .padding(10.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Poster(s.item, 54.dp, { onOpen(s.item) })
                    Column(Modifier.weight(1f)) {
                        if (leader) Text("الأعلى تصويتاً", color = C.Gold, style = MaterialTheme.typography.labelMedium)
                        Text(s.item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        s.addedBy?.let { Text("اقترحه $it", color = C.Muted, style = MaterialTheme.typography.labelMedium) }
                    }
                    Focusable(
                        {
                            val voted = s.votedByMe
                            list = l.map { if (it.id == s.id) it.copy(votedByMe = !voted, votes = it.votes + if (voted) -1 else 1) else it }
                                .sortedByDescending { it.votes }
                            scope.launch { Db.toggleVote(s.id, voted) }
                        },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                        lift = 1.06f,
                    ) { f ->
                        val fg = if (f || s.votedByMe) C.Ink950 else C.Paper
                        androidx.compose.foundation.layout.Row(
                            Modifier.background(if (f) C.Paper else if (s.votedByMe) C.Gold else C.Ink700).padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Ic(Icons.Vote, 16.dp, fg)
                            Text("${s.votes}", color = fg, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (s.addedBy != null && s.addedBy == Prefs.profileName) {
                        Focusable({
                            list = l.filter { it.id != s.id }
                            scope.launch { Db.removeSuggestion(s.id) }
                        }, shape = androidx.compose.foundation.shape.CircleShape, lift = 1.06f, ring = false) {
                            Ic(Icons.Close, 18.dp, C.Muted, Modifier.padding(10.dp))
                        }
                    }
                }
            }
        }
    }
}

/** All the films of one genre (from a home-page genre tile). */
@Composable
fun GenreScreen(id: String, name: String, onOpen: (Preview) -> Unit, onBack: () -> Unit) {
    // films and series of the genre (series have their own ids), endless
    val tv = GENRES.firstOrNull { it.movie == id }?.tv ?: when (id) { "28" -> "10759"; "878" -> "10765"; else -> null }
    val pages = remember(id) { Pages { Api.browse(Browse(genre = id, tvgenre = tv ?: "-"), it) } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(id) { pages.next() }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(C.Ink950)) {
        if (!pages.started) Centered("…") else PosterGrid(pages.items, onOpen, header = { PageTitle(name) }, onNearEnd = { scope.launch { pages.next() } })
        if (!LocalIsTv.current) {
            Focusable(onBack, Modifier.statusBarsPadding().padding(12.dp), shape = androidx.compose.foundation.shape.CircleShape, lift = 1f, ring = false) {
                androidx.compose.foundation.layout.Box(Modifier.padding(8.dp)) { Ic(Icons.Back, 20.dp) }
            }
        }
    }
}
