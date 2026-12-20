package com.fivebroz.android.ui

import kotlinx.coroutines.launch
import com.fivebroz.android.data.Prefs
import androidx.compose.ui.graphics.Color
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.imePadding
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

// Approved phone layer: ease-in-out, slow at both ends, no bounce (simulation cubic-bezier(.45,0,.2,1)).
private val EaseInOut = androidx.compose.animation.core.CubicBezierEasing(0.45f, 0f, 0.2f, 1f)
private fun <T> easeTween() = androidx.compose.animation.core.tween<T>(280, easing = EaseInOut)

@Composable
private fun PosterGrid(
    items: List<Preview>,
    onOpen: (Preview) -> Unit,
    header: (@Composable () -> Unit)? = null,
    onNearEnd: (() -> Unit)? = null, // endless: asked for more as the end comes into view
    progress: ((Preview) -> Float?)? = null,
    loading: Boolean = false, // skeleton cells in the posters' exact geometry: no layout jump on arrival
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
        if (loading && items.isEmpty()) {
            items(12) { Skeleton(Modifier.width(w).aspectRatio(2f / 3f), RoundedCornerShape(10.dp)) }
        }
        items(items, key = { it.id }) { Poster(it, w, onClick = { onOpen(it) }, progress = progress?.invoke(it)) }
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
        PosterGrid(pages.items, onOpen, header = { PageTitle(title) }, onNearEnd = { scope.launch { pages.next() } }, loading = !pages.started)
        if (!LocalIsTv.current) BackDot(onBack)
    }
}

@Composable
private fun BackDot(onBack: () -> Unit) {
    Focusable(onBack, Modifier.statusBarsPadding().padding(12.dp), shape = CircleShape, lift = 1f, ring = false) {
        Box(Modifier.padding(8.dp)) { Ic(Icons.Back, 20.dp) }
    }
}

// ---------------------------------------------------------------- filters (search & browse)

private class Pick(val label: String, val apply: (Browse) -> Browse, val on: (Browse) -> Boolean)

private val THIS_YEAR = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

private fun years(label: String, from: Int?, to: Int?) = Pick(label, { it.copy(from = from, to = to) }, { it.from == from && it.to == to })

private fun typePicks(kids: Boolean) = buildList {
    add(Pick("أفلام", { it.copy(type = "movie") }, { it.type == "movie" }))
    add(Pick("مسلسلات", { it.copy(type = "series") }, { it.type == "series" }))
    if (!kids) {
        add(Pick("أنمي", { it.copy(type = "anime") }, { it.type == "anime" }))
        add(Pick("كرتون", { it.copy(type = "cartoon") }, { it.type == "cartoon" }))
        add(Pick("وثائقي", { it.copy(type = "doc") }, { it.type == "doc" }))
    }
}

private val YEARS = listOf(
    years("هالسنة", THIS_YEAR, THIS_YEAR),
    years("من 2020", 2020, THIS_YEAR),
    years("2010 – 2019", 2010, 2019),
    years("2000 – 2009", 2000, 2009),
    years("التسعينات", 1990, 1999),
    years("قبل 1990", null, 1989),
)

private val RATINGS = listOf(6, 7, 8).map { r -> Pick("$r وفوق", { it.copy(rating = r) }, { it.rating == r }) }

private val RUNTIMES = listOf(
    Pick("أقل من ساعة ونص", { it.copy(runtime = "short") }, { it.runtime == "short" }),
    Pick("ساعة ونص لساعتين", { it.copy(runtime = "mid") }, { it.runtime == "mid" }),
    Pick("أكثر من ساعتين", { it.copy(runtime = "long") }, { it.runtime == "long" }),
)

private fun lang(label: String, l: String) = Pick(label, { it.copy(lang = l, country = null) }, { it.lang == l && it.country == null })
private fun country(label: String, c: String, l: String? = null) = Pick(label, { it.copy(country = c, lang = l) }, { it.country == c })

private val PLACES = listOf(
    lang("عربي", "ar"),
    country("خليجي", "gulf"),
    country("مصري", "EG", "ar"),
    lang("تركي", "tr"),
    lang("كوري", "ko"),
    lang("ياباني", "ja"),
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

/** One section: "الكل" first; picking the chosen one again un-picks it. */
private fun section(title: String, picks: List<Pick>, f: Browse, clear: (Browse) -> Browse, set: (Browse) -> Unit, all: Boolean = true) =
    FSection(title, buildList {
        if (all) add(FOpt("الكل", picks.none { it.on(f) }) { set(clear(f)) })
        picks.forEach { p -> add(FOpt(p.label, p.on(f)) { set(if (p.on(f)) clear(f) else p.apply(f)) }) }
    })

private val clearType: (Browse) -> Browse = { it.copy(type = null) }
private val clearGenre: (Browse) -> Browse = { it.copy(genre = null, tvgenre = null) }
private val clearYears: (Browse) -> Browse = { it.copy(from = null, to = null) }
private val clearRating: (Browse) -> Browse = { it.copy(rating = null) }
private val clearPlace: (Browse) -> Browse = { it.copy(lang = null, country = null) }
private val clearRuntime: (Browse) -> Browse = { it.copy(runtime = null) }

private fun browseSections(f: Browse, kids: Boolean, sorting: Boolean, set: (Browse) -> Unit) = buildList {
    add(section("النوع", typePicks(kids), f, clearType, set))
    add(section("التصنيف", genrePicks(kids), f, clearGenre, set))
    add(section("سنة الإنتاج", YEARS, f, clearYears, set))
    add(section("التقييم", RATINGS, f, clearRating, set))
    if (!kids) add(section("البلد واللغة", PLACES, f, clearPlace, set))
    add(section("مدة الفيلم", RUNTIMES, f, clearRuntime, set))
    if (sorting) add(section("الترتيب", SORTS, f, { it.copy(sort = "popular") }, set, all = false))
}

private fun browseToggles(f: Browse, kids: Boolean, set: (Browse) -> Unit) = buildList {
    add(FToggle("يشتغل فوراً", "جاهز على حسابنا، بدون انتظار", f.ready) { set(f.copy(ready = !f.ready)) })
    add(FToggle("مدبلج عربي", "فيه نسخة بصوت عربي", f.dub) { set(f.copy(dub = !f.dub)) })
    if (!kids) add(FToggle("مناسب للعائلة", "تصنيفه العمري يناسب الكل", f.family) { set(f.copy(family = !f.family)) })
}

private fun browsePresets(kids: Boolean, set: (Browse) -> Unit) = if (kids) listOf(
    FPreset("كرتون مدبلج", "رسوم متحركة بصوت عربي") { set(Browse(dub = true, genre = "16", tvgenre = "16")) },
    FPreset("أفلام كرتون", "الأشهر الحين") { set(Browse(type = "movie", genre = "16", tvgenre = "-")) },
) else listOf(
    FPreset("سهرة عائلية", "أفلام للعائلة تقييمها 7 وفوق") { set(Browse(type = "movie", family = true, rating = 7)) },
    FPreset("كرتون مدبلج", "رسوم متحركة بصوت عربي") { set(Browse(type = "cartoon", dub = true)) },
    FPreset("عربي جديد", "أحدث الأفلام والمسلسلات العربية") { set(Browse(lang = "ar", sort = "new")) },
    FPreset("يشتغل فوراً", "جاهز بدون أي انتظار") { set(Browse(ready = true)) },
)

/** What's picked, as removable chips. */
private fun browseChips(f: Browse, kids: Boolean, sorting: Boolean, set: (Browse) -> Unit) = buildList {
    fun from(picks: List<Pick>, clear: (Browse) -> Browse) = picks.firstOrNull { it.on(f) }?.let { add(FChip(it.label) { set(clear(f)) }) }
    from(typePicks(kids), clearType)
    from(genrePicks(kids), clearGenre)
    from(YEARS, clearYears)
    f.rating?.let { add(FChip("تقييم $it وفوق") { set(clearRating(f)) }) }
    from(PLACES, clearPlace)
    from(RUNTIMES, clearRuntime)
    if (f.ready) add(FChip("يشتغل فوراً") { set(f.copy(ready = false)) })
    if (f.dub) add(FChip("مدبلج عربي") { set(f.copy(dub = false)) })
    if (f.family) add(FChip("للعائلة") { set(f.copy(family = false)) })
    if (sorting && f.sort != "popular") SORTS.firstOrNull { it.on(f) }?.let { add(FChip(it.label) { set(f.copy(sort = "popular")) }) }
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
    // "جواهر مخفية": lesser-known titles only
    var gems by rememberSaveable { mutableStateOf(false) }
    val listen = rememberVoice { said -> q = said }
    var recent by remember { mutableStateOf(Prefs.recentSearches) }
    // The whole library under the search field, filtered only by what's picked.
    var filters by remember { mutableStateOf(LibraryFilters.last) }
    val kids = Prefs.profileKids
    val pages = remember(filters) { Pages { Api.browse(filters, it) } }
    // Safety net only: exact filters first; if they truly return nothing, widen step by
    // step (rating first) and say plainly what was widened — never a dead end.
    var widened by remember(filters) { mutableStateOf<Pair<String, List<Preview>>?>(null) }
    LaunchedEffect(filters, pages.started, pages.items.size) {
        if (pages.started && pages.items.isEmpty() && filters.count > 0 && widened == null) {
            val steps = buildList {
                filters.rating?.takeIf { it > 6 }?.let { add("خففنا التقييم إلى ${it - 1} وفوق" to filters.copy(rating = it - 1)) }
                if (filters.rating != null) add("شيلنا فلتر التقييم" to filters.copy(rating = null))
                add("شيلنا التقييم والتصنيف" to filters.copy(rating = null, genre = null, tvgenre = null))
            }
            for ((label, f) in steps) {
                val got = Api.browse(f, 1)
                if (got.isNotEmpty()) { widened = label to got; break }
            }
        }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(filters) { LibraryFilters.last = filters; pages.next() }
    // Typed or spoken on a phone that's this TV's remote.
    LaunchedEffect(RemoteSearch.text) { RemoteSearch.text?.let { q = it; RemoteSearch.text = null } }
    var showFilters by remember { mutableStateOf(false) }
    var searchFocused by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // a search that didn't reach the server (or timed out) says so, with a try-again, instead of
    // looking like "nothing found"
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(0) }
    LaunchedEffect(q, filters, gems, retry) {
        failed = false
        val term = q.trim()
        if (term.length < 2) {
            results = emptyList()
            quote = null
            return@LaunchedEffect
        }
        // three words or more: a request in words ("فيلم يدمع ضحك"), asked of the AI: wait until the
        // sentence is finished, not after every word
        val sentence = term.split(Regex("\\s+")).size >= 3
        delay(if (sentence || gems) 900 else 300) // wait until typing pauses
        searching = true
        // ...and maybe a remembered line (asked alongside, not instead)
        quote = null
        if (sentence) launch { quote = Api.quote(term) }
        // one quiet second try before saying it failed (a dropped connection, a slow first call)
        val got = runCatching { Api.searchAsk(term, filters, gems) }
            .recoverCatching { e -> if (e is kotlinx.coroutines.CancellationException) throw e; delay(800); Api.searchAsk(term, filters, gems) }
        got.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        val (list, read) = got.getOrDefault(emptyList<Preview>() to null)
        failed = got.isFailure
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
    val items = if (typing) (if (quote?.sure == true) emptyList() else results) else if (pages.items.isEmpty()) widened?.second ?: pages.items else pages.items

    Box(Modifier.fillMaxSize().then(if (LocalIsTv.current) Modifier else Modifier.imePadding())) {
    PosterGrid(items, open, onNearEnd = if (typing) null else ({ scope.launch { pages.next() } }),
        loading = items.isEmpty() && (searching || (!typing && !pages.started)), header = {
        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            PageTitle("بحث")
            // Phone layer: on focus/typing the field takes the mic's room and «إلغاء» slides in.
            // TV keeps the plain row — focus alone must never raise the keyboard or add a remote stop.
            val searchOpen = !LocalIsTv.current && (searchFocused || q.isNotEmpty())
            Row(Modifier.fillMaxWidth().widthIn(max = 640.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(
                    q, { q = it }, "اسم فيلم، أو قل وش تبي: «فيلم يدمع ضحك»", {},
                    Modifier.weight(1f),
                    center = false,
                    arabic = true,
                    onFocusChanged = { searchFocused = it },
                )
                androidx.compose.animation.AnimatedVisibility(
                    visible = searchOpen,
                    enter = androidx.compose.animation.expandHorizontally(easeTween(), expandFrom = Alignment.End) + androidx.compose.animation.fadeIn(easeTween()),
                    exit = androidx.compose.animation.shrinkHorizontally(easeTween(), shrinkTowards = Alignment.End) + androidx.compose.animation.fadeOut(easeTween()),
                ) {
                    Focusable({ q = ""; focusManager.clearFocus(); keyboard?.hide() }, shape = RoundedCornerShape(50), lift = 1f, ring = false) {
                        Text(
                            "إلغاء",
                            Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                            color = C.Gold,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }
                }
                if (canListen()) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !searchOpen,
                        enter = androidx.compose.animation.expandHorizontally(easeTween(), expandFrom = Alignment.End) + androidx.compose.animation.fadeIn(easeTween()),
                        exit = androidx.compose.animation.shrinkHorizontally(easeTween(), shrinkTowards = Alignment.End) + androidx.compose.animation.fadeOut(easeTween()),
                    ) {
                        Focusable(listen, shape = CircleShape, lift = 1.08f, ring = true) { f ->
                            Box(Modifier.size(48.dp).background(if (f) C.Paper else C.Ink800, CircleShape), contentAlignment = Alignment.Center) {
                                Ic(Icons.Mic, 22.dp, if (f) C.Ink950 else C.Paper)
                            }
                        }
                    }
                }
            }
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip("جواهر مخفية", gems) { gems = !gems }
            }
            FilterBar(
                browseChips(filters, kids, sorting = !typing) { filters = it },
                onOpen = { showFilters = true },
                onClear = { filters = Browse() },
                modifier = Modifier.padding(top = 12.dp),
            )
            if (typing && failed && !searching) {
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("ما قدرنا نوصل للبحث الحين.", color = C.Paper, style = MaterialTheme.typography.bodyMedium)
                    GoldButton("حاول مرة ثانية", { retry++ }, filled = false)
                }
            }
            val msg = when {
                failed -> null
                searching -> "نبحث…"
                typing && results.isEmpty() && filters.count > 0 -> "ما فيه نتيجة لـ«${q.trim()}» بهالفلاتر. جرّب تشيل واحد منها."
                typing && results.isEmpty() -> "ما لقينا «${q.trim()}». جرّب اسم ثاني أو اوصف اللي تبيه."
                typing && understood != null -> "فهمتها: $understood"
                else -> null
            }
            if (typing && !searching && !failed && results.isEmpty() && quote == null) {
                // nothing found: the popcorn, and what to try
                EmptyArt("ما لقينا «${q.trim()}»", if (filters.count > 0) "جرّب تشيل واحد من الفلاتر." else "جرّب اسم ثاني، أو اوصف اللي تبيه بكلامك.")
            } else if (msg != null && quote == null) {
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
                SectionTitle(
                    when {
                        !pages.started -> "…"
                        pages.items.isEmpty() && widened != null -> "ما لقينا بنفس الفلاتر بالضبط، فوسّعنا البحث: ${widened!!.first}. هذه أقرب نتائج."
                        pages.items.isEmpty() -> "ما فيه شي بهالاختيار. جرّب تشيل واحد من الفلاتر."
                        filters.count == 0 && filters.sort == "popular" -> "الأشهر الحين"
                        pages.done -> "${pages.items.size} عنوان"
                        else -> "حسب الفلاتر"
                    },
                    Modifier.padding(top = 18.dp),
                )
                if (pages.started && pages.items.isEmpty() && filters.count > 0) {
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (filters.rating != null) GoldButton("شيل فلتر التقييم", { filters = filters.copy(rating = null) }, filled = false)
                        GoldButton("مسح كل الفلاتر", { filters = Browse() }, filled = false)
                    }
                }
            }
        }
    })
    }
    if (showFilters) {
        FilterPanel(
            title = "الفلاتر",
            sections = browseSections(filters, kids, sorting = !typing) { filters = it },
            toggles = browseToggles(filters, kids) { filters = it },
            presets = browsePresets(kids) { filters = it },
            active = filters.count,
            onClear = { filters = Browse() },
            onClose = { showFilters = false },
        )
    }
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

/** What «قائمتي» shows: which tab, and each tab's own filters (kept while the app is open). */
private data class LibFilter(val kind: String? = null, val status: String? = null, val sort: String = "added", val text: String = "") {
    val count get() = listOfNotNull(kind, status).size
}

private object LibraryView {
    var tab = "saved"
    var saved = LibFilter()
    var watching = LibFilter(sort = "recent")
}

/** Arabic letters folded so «احمد» finds «أحمد». */
private fun fold(s: String) = s.lowercase()
    .replace(Regex("[\u064B-\u0652]"), "")
    .replace(Regex("[أإآ]"), "ا").replace('ى', 'ي').replace('ة', 'ه')

private val KINDS = listOf("movie" to "أفلام", "series" to "مسلسلات")
private val STATUSES = listOf("new" to "ما بديته", "watching" to "أتابعه", "seen" to "شفته")

@Composable
fun LibraryScreen(onOpen: (Preview) -> Unit) {
    var saved by remember { mutableStateOf<List<Preview>?>(null) }
    var resume by remember { mutableStateOf<List<ResumeItem>>(emptyList()) }
    var state by remember { mutableStateOf<Map<String, Db.WatchState>>(emptyMap()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { saved = null }
    LaunchedEffect(ItemEvents.libraryVersion, ItemEvents.resumeVersion) { saved = null }
    LaunchedEffect(saved == null) {
        if (saved == null) {
            resume = Db.continueWatching()
            state = Db.watchState()
            saved = Db.library()
        }
    }

    var tab by remember { mutableStateOf(LibraryView.tab) }
    var lf by remember(tab) { mutableStateOf(if (tab == "saved") LibraryView.saved else LibraryView.watching) }
    LaunchedEffect(tab, lf) {
        LibraryView.tab = tab
        if (tab == "saved") LibraryView.saved = lf else LibraryView.watching = lf
    }
    var showFilters by remember { mutableStateOf(false) }

    val s = saved
    if (s == null) return PosterGrid(emptyList(), onOpen, header = { PageTitle("قائمتي") }, loading = true)
    if (s.isEmpty() && resume.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyArt("قائمتك فاضية", "اضغط «+ قائمتي» في صفحة أي فيلم أو مسلسل، ويطلع هنا.")
        }
        return
    }
    val prog = remember(resume) { resume.associate { it.item.id to it.progress } }
    val base = if (tab == "saved") s else resume.map { it.item }
    val shown = remember(base, lf, state) {
        val t = fold(lf.text.trim())
        var l = base.filter { p ->
            (lf.kind == null || p.type == lf.kind) &&
                (t.isEmpty() || fold(p.name).contains(t) || fold(p.original ?: "").contains(t)) &&
                when (lf.status) {
                    "new" -> state[p.id] == null
                    "watching" -> state[p.id]?.watching == true
                    "seen" -> state[p.id]?.let { it.seen && !it.watching } == true
                    else -> true
                }
        }
        val ar = java.text.Collator.getInstance(java.util.Locale("ar"))
        l = when (lf.sort) {
            "oldest" -> l.reversed()
            "az" -> l.sortedWith { a, b -> ar.compare(a.name, b.name) }
            "recent" -> if (tab == "saved") l.sortedByDescending { state[it.id]?.last ?: 0L } else l
            "almost" -> l.sortedByDescending { prog[it.id] ?: 0f }
            else -> l
        }
        l
    }
    val sorts = if (tab == "saved") {
        listOf("added" to "آخر إضافة", "oldest" to "أقدم إضافة", "recent" to "آخر مشاهدة", "az" to "أبجدي")
    } else {
        listOf("recent" to "آخر مشاهدة", "almost" to "الأقرب للنهاية", "az" to "أبجدي")
    }
    val defaultSort = sorts.first().first
    val set: (LibFilter) -> Unit = { lf = it }
    val chips = buildList {
        lf.kind?.let { k -> add(FChip(KINDS.first { it.first == k }.second) { set(lf.copy(kind = null)) }) }
        lf.status?.let { st -> add(FChip(STATUSES.first { it.first == st }.second) { set(lf.copy(status = null)) }) }
        if (lf.sort != defaultSort) sorts.firstOrNull { it.first == lf.sort }?.let { add(FChip(it.second) { set(lf.copy(sort = defaultSort)) }) }
    }

    // phones: the latest one opens the page as a wide card with its picture and name; the rest are posters
    val lead = if (!LocalIsTv.current) shown.firstOrNull() else null
    Box(Modifier.fillMaxSize().then(if (LocalIsTv.current) Modifier else Modifier.imePadding())) {
    PosterGrid(if (lead != null) shown.drop(1) else shown, onOpen, progress = if (tab == "watching") ({ p -> prog[p.id] }) else null, header = {
        Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            PageTitle("قائمتي")
            Segmented(
                listOf("saved" to "المحفوظة", "watching" to "تابع المشاهدة"),
                mapOf("saved" to s.size, "watching" to resume.size),
                tab,
            ) { tab = it }
            Row(
                Modifier.fillMaxWidth().widthIn(max = 640.dp).padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!LocalIsTv.current) {
                    Field(lf.text, { set(lf.copy(text = it)) }, "دوّر في ${if (tab == "saved") "قائمتك" else "اللي تتابعه"}", {}, Modifier.weight(1f), center = false)
                }
            }
            FilterBar(chips, onOpen = { showFilters = true }, onClear = { set(LibFilter(sort = defaultSort, text = lf.text)) }, modifier = Modifier.padding(top = 10.dp))
            Text(
                when {
                    shown.isEmpty() && base.isNotEmpty() -> "ما فيه شي بهالاختيار."
                    shown.isEmpty() -> if (tab == "saved") "ما حفظت شي بعد." else "ما تتابع شي الحين."
                    else -> "${shown.size} عنوان"
                },
                Modifier.padding(top = 12.dp),
                color = C.Muted,
                style = MaterialTheme.typography.labelLarge,
            )
            if (lead != null) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
                WideCard(
                    lead, minOf(maxWidth, 620.dp), { onOpen(lead) },
                    progress = if (tab == "watching") prog[lead.id] else null,
                    subtitle = listOfNotNull(if (lead.type == "series") "مسلسل" else "فيلم", lead.year).joinToString("  ·  "),
                )
            }
        }
    })
    }
    if (showFilters) {
        FilterPanel(
            title = if (tab == "saved") "فلترة قائمتي" else "فلترة تابع المشاهدة",
            sections = buildList {
                add(FSection("النوع", listOf(FOpt("الكل", lf.kind == null) { set(lf.copy(kind = null)) }) +
                    KINDS.map { (k, label) -> FOpt(label, lf.kind == k) { set(lf.copy(kind = if (lf.kind == k) null else k)) } }))
                if (tab == "saved") add(FSection("الحالة", listOf(FOpt("الكل", lf.status == null) { set(lf.copy(status = null)) }) +
                    STATUSES.map { (k, label) -> FOpt(label, lf.status == k) { set(lf.copy(status = if (lf.status == k) null else k)) } }))
                add(FSection("الترتيب", sorts.map { (k, label) -> FOpt(label, lf.sort == k) { set(lf.copy(sort = k)) } }))
            },
            active = lf.count + (if (lf.sort != defaultSort) 1 else 0),
            onClear = { set(LibFilter(sort = defaultSort, text = lf.text)) },
            onClose = { showFilters = false },
        )
    }
}

/** Two (or more) tabs in one rounded track; each shows how many it holds. */
@Composable
private fun Segmented(options: List<Pair<String, String>>, counts: Map<String, Int>, selected: String, onPick: (String) -> Unit) {
    Row(
        Modifier.noSideEntry().background(C.Ink800, RoundedCornerShape(50)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (k, label) ->
            val on = k == selected
            Focusable({ onPick(k) }, shape = RoundedCornerShape(50), lift = 1.03f, ring = false) { f ->
                Row(
                    Modifier.background(if (on) C.Paper else if (f) C.Ink600 else Color.Transparent, RoundedCornerShape(50))
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(label, color = if (on) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge)
                    counts[k]?.let { Text("$it", color = if (on) C.Ink950.copy(alpha = 0.55f) else C.Muted, style = MaterialTheme.typography.labelMedium) }
                }
            }
        }
    }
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PageTitle("نشاهد الليلة")
                    Text("اقترحوا وصوّتوا — الأعلى صوتاً يفوز.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                    VSpace(14.dp)
                }
                TonightArt(if (LocalIsTv.current) 96.dp else 64.dp, Modifier.padding(start = 8.dp))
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
        PosterGrid(pages.items, onOpen, header = { PageTitle(name) }, onNearEnd = { scope.launch { pages.next() } }, loading = !pages.started)
        if (!LocalIsTv.current) {
            Focusable(onBack, Modifier.statusBarsPadding().padding(12.dp), shape = androidx.compose.foundation.shape.CircleShape, lift = 1f, ring = false) {
                androidx.compose.foundation.layout.Box(Modifier.padding(8.dp)) { Ic(Icons.Back, 20.dp) }
            }
        }
    }
}
