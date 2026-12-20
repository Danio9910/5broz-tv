package com.fivebroz.android.ui

import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Detail
import com.fivebroz.android.data.Episode
import com.fivebroz.android.data.Preview
import com.fivebroz.android.data.Stream
import com.fivebroz.android.player.PlayArgs
import com.fivebroz.android.player.PlayerActivity
import com.fivebroz.android.player.StreamInfo
import com.fivebroz.android.player.rank
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.onFocusChanged

/** Age gate: kids see only kids-rated titles, family profiles skip adult ratings. */
fun blockedForProfile(d: Detail): Boolean {
    val cert = (d.certification ?: "").uppercase()
    val kidsGenres = d.genres.any { it.contains("رسوم") || it.contains("عائل") || it.contains("أطفال") || it.contains("Animation") || it.contains("Family") || it.contains("Kids") }
    val kidsOk = cert in setOf("G", "PG", "TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG", "0", "6", "7") || (cert.isEmpty() && kidsGenres)
    val adult = cert in setOf("R", "NC-17", "TV-MA", "18", "18+", "R18", "X")
    val g = d.guide
    // The content guide tightens it: kids never get sexual content or strong violence/fear;
    // the family profile skips strong sexual content.
    val kidsGuideBad = (g["sex"] ?: 0) >= 1 || (g["violence"] ?: 0) >= 2 || (g["scary"] ?: 0) >= 2 || (g["drugs"] ?: 0) >= 2
    val familyGuideBad = (g["sex"] ?: 0) >= 2
    return (com.fivebroz.android.data.Prefs.profileKids && (!kidsOk || kidsGuideBad)) ||
        (com.fivebroz.android.data.Prefs.profileFamily && (adult || familyGuideBad))
}

/** "مشاهد غير لائقة: كثير · عنف: متوسط" — only what's present. */
fun guideLine(g: Map<String, Int>): String? {
    val names = listOf("sex" to "مشاهد غير لائقة", "violence" to "عنف", "drugs" to "مخدرات وكحول", "scary" to "مخيف")
    val parts = names.mapNotNull { (k, label) ->
        when (g[k] ?: 0) {
            1 -> "$label: خفيف"
            2 -> "$label: كثير"
            else -> null
        }
    }
    if (g.isEmpty()) return null
    return if (parts.isEmpty()) "دليل المحتوى: مناسب للعائلة" else "دليل المحتوى — " + parts.joinToString(" · ")
}

fun epLabel(e: Episode) = "م${e.season} · ح${e.episode}" + if (e.title.isNotBlank()) " — ${e.title}" else ""

private fun unavailableText(m: DetailModel): String = when {
    m.d.base.id.startsWith("tt") && com.fivebroz.android.data.Prefs.profileKids -> "هذا العنوان غير متاح في ملف الأطفال."
    m.d.base.id.startsWith("tt") && com.fivebroz.android.data.Prefs.profileFamily -> "هذا العنوان غير متاح في الملف العائلي."
    else -> "لا توجد مصادر لهذا العنوان حالياً — غالباً لم يُعرض بعد."
}

/** Personal touches on a title: thumbs rating and "suggest for tonight". */
private class Extras(
    val rating: Int,
    val onRate: (Int) -> Unit,
    val suggested: Boolean,
    val onSuggest: () -> Unit,
    val onPerson: (com.fivebroz.android.data.CastMember) -> Unit,
    /** "rate" or "more" — the small action sheets. */
    val openSheet: (String) -> Unit,
    /** Opens the trailer on YouTube; null when the title has none. */
    val onTrailer: (() -> Unit)?,
    /** Why it suits this profile, one line ("لأنك شفت …"), or null. */
    val why: String? = null,
)

@Composable
private fun WhyLine(text: String?, modifier: Modifier = Modifier, center: Boolean = false) {
    androidx.compose.animation.AnimatedVisibility(text != null, modifier, enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(400))) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, if (center) Alignment.CenterHorizontally else Alignment.Start)) {
            Text("★", color = C.Gold, style = MaterialTheme.typography.labelMedium)
            Text(text ?: "", color = C.Gold.copy(alpha = 0.92f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun openTrailer(ctx: android.content.Context, key: String) {
    val app = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:$key"))
    val web = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=$key"))
    try {
        ctx.startActivity(app)
    } catch (_: Exception) {
        try {
            ctx.startActivity(web)
        } catch (_: Exception) {
            android.widget.Toast.makeText(ctx, "ثبّت تطبيق يوتيوب لمشاهدة الإعلان.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

/** Everything both layouts need, computed once. */
private class DetailModel(
    val d: Detail,
    val episodes: List<Episode>,
    val seasons: List<Int>,
    val mainVideo: String?,
    val mainLabel: String,
    val mainText: String?,
    val canPlay: Boolean,
)

@Composable
fun DetailScreen(type: String, id: String, onOpen: (Preview) -> Unit, onBack: () -> Unit, onPerson: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val isTv = LocalIsTv.current
    val scope = rememberCoroutineScope()

    // Often already fetched ahead (focused, or on the home screen): draw it straight away.
    var detail by remember { mutableStateOf<Detail?>(Api.detailNow(type, id)) }
    var failed by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf<Set<String>>(emptySet()) }
    var resumeVideo by remember { mutableStateOf<String?>(null) }
    var resumeProgress by remember { mutableStateOf(0f) }
    var season by remember { mutableIntStateOf(1) }
    var sourcesFor by remember { mutableStateOf<Pair<String, String>?>(null) } // videoId to label
    var downloadFor by remember { mutableStateOf<Pair<String, String>?>(null) } // videoId to label: the download sheet
    var seasonDownload by remember { mutableStateOf<Int?>(null) } // a whole season to download
    var episodeMenu by remember { mutableStateOf<Episode?>(null) } // a tapped episode: its choices
    var rating by remember { mutableIntStateOf(0) }
    var suggested by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    // The TV play button's focus, hoisted so the sources/download panels can
    // hand focus back to it when they close instead of leaving it nowhere.
    val playFr = remember { FocusRequester() }
    fun restorePlayFocus() {
        if (isTv) scope.launch {
            kotlinx.coroutines.delay(60) // let the panel leave composition first
            runCatching { playFr.requestFocus() }
        }
    }

    LaunchedEffect(type, id) {
        try {
            val d = Api.detail(type, id)
            if (d == null) failed = true else {
                detail = d
                season = d.episodes.firstOrNull { it.season > 0 }?.season ?: 1
            }
        } catch (_: Exception) {
            failed = true
        }
    }

    // Refresh "my list" / progress each time the screen comes back (e.g. after watching).
    fun refresh(d: Detail) {
        scope.launch {
            saved = Db.inLibrary(d.base.id)
            rating = Db.rating(d.base.id)
            finished = Db.finishedIds(d.base.id)
            val r = Db.continueWatching().firstOrNull { it.item.id == d.base.id }
            resumeVideo = r?.videoId
            resumeProgress = r?.progress ?: 0f
            // where you stopped (from any device): the player's file is fetched there ahead
            r?.videoId?.let { v -> com.fivebroz.android.player.StreamPrefetch.hint(v, r.progress) }
        }
    }
    LaunchedEffect(detail) { detail?.let { refresh(it) } }
    var why by remember { mutableStateOf<String?>(null) }
    // an actor tapped on this page: their card over it
    var personCard by remember { mutableStateOf<com.fivebroz.android.data.CastMember?>(null) }
    LaunchedEffect(detail?.base?.id) { why = null; detail?.let { why = Api.why(it.base.type, it.base.id) } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { detail?.let { refresh(it) } }

    BackHandler(enabled = sourcesFor != null) { sourcesFor = null; restorePlayFocus() }

    val d = detail
    if (failed) return Centered("تعذّر تحميل هذا العنوان.")
    if (d == null) return DetailSkeleton()

    val isSeries = d.base.type == "series"
    val episodes = d.episodes.filter { it.season > 0 }
    val blockedByProfile = blockedForProfile(d)
    val canPlay = d.base.id.startsWith("tt") && !blockedByProfile

    // Which episode the main button plays: the one in progress, else the first unwatched.
    val target: Episode? = if (!isSeries) null else
        episodes.firstOrNull { it.id == resumeVideo }
            ?: episodes.firstOrNull { it.id !in finished }
            ?: episodes.firstOrNull()

    val mainVideo = if (isSeries) target?.id else d.base.id
    val mainLabel = if (isSeries) target?.let(::epLabel) ?: "" else ""
    val mainText = when {
        !canPlay -> null
        isSeries && target == null -> null
        resumeVideo != null && resumeVideo == mainVideo -> "متابعة" + if (isSeries) " م${target!!.season} ح${target.episode}" else ""
        isSeries -> "تشغيل م${target!!.season} ح${target.episode}"
        else -> "تشغيل"
    }

    // Check up front whether anything is playable, so we never offer a dead "play".
    var available by remember(mainVideo) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(mainVideo) {
        if (mainVideo != null && canPlay) {
            // The same request doubles as the prefetch the player uses when play is pressed.
            com.fivebroz.android.player.StreamPrefetch.warm(ctx, d.base.type, mainVideo)
            available = try {
                com.fivebroz.android.player.StreamPrefetch.result(d.base.type, mainVideo)?.isNotEmpty()
            } catch (_: Exception) {
                null
            }
        }
    }

    // Staying on a title for a while: get what you'd play ready at Real-Debrid.
    LaunchedEffect(mainVideo) {
        if (mainVideo != null && canPlay) {
            kotlinx.coroutines.delay(12_000)
            Api.prepare(d.base.type, mainVideo)
        }
    }

    fun play(videoId: String, label: String, pick: Stream? = null) {
        // "Always let me choose" (Settings): show the sources instead of starting the fastest.
        if (pick == null && com.fivebroz.android.data.Prefs.streamMode == "manual") {
            sourcesFor = videoId to label
            return
        }
        PlayerActivity.pendingPick = pick
        val after = if (isSeries) episodes.dropWhile { it.id != videoId }.drop(1).take(30) else emptyList()
        PlayerActivity.start(
            ctx,
            PlayArgs(
                type = d.base.type,
                metaId = d.base.id,
                name = d.base.name,
                poster = d.base.poster,
                videoId = videoId,
                label = label,
                queueIds = ArrayList(after.map { it.id }),
                queueLabels = ArrayList(after.map(::epLabel)),
            ),
        )
    }

    val m = DetailModel(
        d, episodes, episodes.map { it.season }.distinct().sorted(),
        mainVideo, mainLabel, if (available == false) null else mainText, canPlay,
    )
    val toggleSaved = {
        val now = !saved
        saved = now
        scope.launch { Db.setInLibrary(d.base, now) }
        // Following a series: that's when new-episode notices become worth asking for.
        if (now && d.base.type == "series") com.fivebroz.android.Notify.askWhenUseful(ctx)
        Unit
    }
    val openSources = { if (mainVideo != null) sourcesFor = mainVideo to mainLabel }
    val extras = Extras(
        rating = rating,
        onRate = { v ->
            val nv = if (rating == v) 0 else v
            rating = nv
            scope.launch { Db.setRating(d.base.id, nv) }
        },
        suggested = suggested,
        onSuggest = {
            if (!suggested) {
                suggested = true
                scope.launch { Db.suggest(d.base) }
            }
        },
        onPerson = { personCard = it },
        openSheet = { sheet = it },
        onTrailer = d.trailer?.let { key -> { openTrailer(ctx, key) } },
        why = why,
    )

    personCard?.let { p -> PersonCard(p, onOpen, { onPerson(p.id) }) { personCard = null } }
    when (sheet) {
        "rate" -> ActionSheet(
            "قيّم «${d.base.name}»",
            listOf(
                SheetItem(Icons.Heart, "رهيب", extras.rating == 2) { extras.onRate(2) },
                SheetItem(Icons.ThumbUp, "أعجبني", extras.rating == 1) { extras.onRate(1) },
                SheetItem(Icons.ThumbDown, "ليس لي", extras.rating == -1) { extras.onRate(-1) },
            ),
        ) { sheet = null }
        "recommend" -> RecommendSheet(d.base) { sheet = null }
        "more" -> {
            val aired = episodes.filter { e -> e.released?.let { it <= java.time.LocalDate.now().toString() } ?: true }
            ActionSheet(
                d.base.name,
                buildList {
                    if (mainVideo != null && canPlay && available != false) add(SheetItem(Icons.Sources, "اختيار المصدر") { openSources() })
                    val kids = com.fivebroz.android.data.Prefs.profileKids
                    if (!kids && mainVideo != null && canPlay && available != false) {
                        add(SheetItem(Icons.Download, if (d.base.type == "series") "تنزيل الحلقة ($mainLabel)" else "تنزيل للمشاهدة بدون نت") { downloadFor = mainVideo to mainLabel })
                    }
                    if (!kids && d.base.type == "series" && canPlay && available != false && aired.isNotEmpty()) {
                        add(SheetItem(Icons.Download, "تنزيل الموسم $season كامل") { seasonDownload = season })
                    }
                    if (!isTv && mainVideo != null && canPlay && available != false) {
                        add(SheetItem(Icons.Tv, "افتحه على التلفزيون") {
                            scope.launch {
                                val tvs = com.fivebroz.android.data.Household.tvs(ctx)
                                val ok = tvs.firstOrNull()?.let { t -> com.fivebroz.android.data.Household.send(t.id, "open", org.json.JSONObject().put("type", d.base.type).put("id", d.base.id)) } ?: false
                                ItemEvents.toast = if (ok) "انفتح على ${tvs.first().name}" else "افتح 5broz على التلفزيون أولاً"
                            }
                        })
                    }
                    if (!com.fivebroz.android.data.Prefs.profileKids && com.fivebroz.android.data.Prefs.profileId != "guest") add(SheetItem(Icons.Share, "رشّحه للأعضاء") { sheet = "recommend" })
                    add(SheetItem(if (suggested) Icons.Check else Icons.Tonight, if (suggested) "مقترح لليلة" else "اقترح لليلة", suggested) { extras.onSuggest() })
                    if (canPlay && aired.size > 3) add(SheetItem(Icons.Next, "حلقة عشوائية") { aired.random().let { e -> play(e.id, epLabel(e), null) } })
                    add(SheetItem(Icons.Check, "شاهدته") {
                        scope.launch { if (Db.markWatched(d.base)) { ItemEvents.resumeVersion++; refresh(d) } }
                    })
                },
            ) { sheet = null }
        }
    }

    if (isTv) {
        TvDetail(m, saved, finished, resumeVideo, season, { season = it }, available, ::play, toggleSaved, openSources, onOpen, { episodeMenu = it; com.fivebroz.android.player.StreamPrefetch.warmList(m.d.base.type, it.id) }, extras, playFr)
        sourcesFor?.let { (vid, label) ->
            SourcesSidePanel(d.base.type, vid, onClose = { sourcesFor = null; restorePlayFocus() }) { s ->
                sourcesFor = null
                play(vid, label, s)
            }
        }
    } else {
        PhoneDetail(
            m, saved, finished, resumeVideo, resumeProgress, season, { season = it }, available,
            ::play, toggleSaved, openSources, onOpen, onBack, { episodeMenu = it; com.fivebroz.android.player.StreamPrefetch.warmList(m.d.base.type, it.id) }, extras,
        )
        sourcesFor?.let { (vid, label) ->
            SourcesSheet(d.base.type, vid, onClose = { sourcesFor = null }) { s ->
                sourcesFor = null
                play(vid, label, s)
            }
        }
    }
    // drawn last, so they sit over the page on the TV too
    downloadFor?.let { (vid, label) ->
        DownloadSheet(isTv, d.base.type, vid, if (d.base.type == "series") "تنزيل · $label" else "تنزيل «${d.base.name}»", onClose = { downloadFor = null; restorePlayFocus() }) { s, langs ->
            downloadFor = null; restorePlayFocus()
            downloadForOffline(ctx, d.base.type, d.base.id, d.base.name, d.base.poster, vid, label, s, langs)
            scope.launch { ItemEvents.toast = "بدأ التنزيل — تلقاه في «التنزيلات»" }
        }
    }
    seasonDownload?.let { sn ->
        val today = java.time.LocalDate.now().toString()
        val eps = episodes.filter { e -> e.season == sn && (e.released?.let { it <= today } ?: true) }
        SeasonDownloadSheet(isTv, sn, eps.map { e -> e.id to epLabel(e) }, onClose = { seasonDownload = null; restorePlayFocus() }) { q, langs ->
            seasonDownload = null; restorePlayFocus()
            eps.forEach { e -> downloadForOffline(ctx, d.base.type, d.base.id, d.base.name, d.base.poster, e.id, epLabel(e), null, langs, q) }
            scope.launch { ItemEvents.toast = "بدأ تنزيل ${eps.size} حلقة — تتنزل وحدة بعد وحدة في «التنزيلات»" }
        }
    }

    episodeMenu?.let { e ->
        val watched = e.id in finished
        val label = "م${e.season} ح${e.episode}" + if (e.title.isNotBlank()) " — ${e.title}" else ""
        EpisodeSheet(
            title = label,
            overview = e.overview,
            watched = watched,
            items = buildList {
                if (canPlay && available != false) {
                    add(SheetItem(Icons.Play, "تشغيل") { play(e.id, epLabel(e), null) })
                    add(SheetItem(Icons.Sources, "اختيار المصدر") { sourcesFor = e.id to epLabel(e) })
                    if (!com.fivebroz.android.data.Prefs.profileKids) {
                        add(SheetItem(Icons.Download, "تنزيل الحلقة") { downloadFor = e.id to epLabel(e) })
                        add(SheetItem(Icons.Download, "تنزيل الموسم ${e.season} كامل") { seasonDownload = e.season })
                    }
                }
                if (!watched) add(SheetItem(Icons.Check, "علّمها مشاهدة") {
                    scope.launch { Db.saveProgress(d.base.id, e.id, "series", d.base.name, d.base.poster, 1L, 1L); finished = finished + e.id; ItemEvents.resumeVersion++ }
                })
            },
            onDismiss = { episodeMenu = null },
        )
    }
}

@Composable
private fun DetailSkeleton() {
    val g = gutter()
    Column(Modifier.fillMaxSize()) {
        Skeleton(Modifier.fillMaxWidth().aspectRatio(16f / 10f), androidx.compose.ui.graphics.RectangleShape)
        VSpace(18.dp)
        Skeleton(Modifier.padding(horizontal = g).size(220.dp, 28.dp))
        VSpace(12.dp)
        Skeleton(Modifier.padding(horizontal = g).size(160.dp, 14.dp))
        VSpace(22.dp)
        Skeleton(Modifier.padding(horizontal = g).fillMaxWidth().height(46.dp), RoundedCornerShape(50))
    }
}

// ---------------------------------------------------------------- phone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneDetail(
    m: DetailModel,
    saved: Boolean,
    finished: Set<String>,
    resumeVideo: String?,
    resumeProgress: Float,
    season: Int,
    onSeason: (Int) -> Unit,
    available: Boolean?,
    play: (String, String, Stream?) -> Unit,
    toggleSaved: () -> Unit,
    openSources: () -> Unit,
    onOpen: (Preview) -> Unit,
    onBack: () -> Unit,
    onEpisode: (Episode) -> Unit,
    x: Extras,
) {
    val d = m.d
    val g = gutter()
    var pickSeason by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val tablet = LocalIsTablet.current
    val cfgW = LocalConfiguration.current.screenWidthDp.toFloat()
    // the picture, edge to edge (a tablet keeps the whole wide still)
    val headH = if (tablet) (cfgW * 0.5f).coerceAtMost(520f).dp else (cfgW * 1.16f).dp
    val nextEp = m.episodes.firstOrNull { it.id == m.mainVideo }
    val recap = rememberRecap(d, nextEp)

    // the page takes its colour from the title's picture, as the home does
    val amb = rememberAmbient(d.base.background ?: d.base.poster)
    Box(Modifier.fillMaxSize().drawBehind { drawRect(amb) }) {
        val list = androidx.compose.foundation.lazy.rememberLazyListState()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val headPx = with(density) { headH.toPx() }
        // 0 at the top, 1 once the header has scrolled away
        val past by androidx.compose.runtime.remember {
            androidx.compose.runtime.derivedStateOf {
                if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / headPx).coerceIn(0f, 1f)
            }
        }
        val accent = rememberAccent(d.base.background ?: d.base.poster)
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 28.dp)) {
            item("head") {
                val artKey = remember { Shared.fresh() }
                val resuming = resumeVideo == m.mainVideo && resumeProgress > 0f
                Box(Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().height(headH).clipToBounds()) {
                        // depth: the picture moves at about half the page's speed as you scroll
                        Backdrop(
                            d.base.background ?: d.base.poster,
                            Modifier.fillMaxSize().graphicsLayer {
                                if (list.firstVisibleItemIndex == 0) translationY = list.firstVisibleItemScrollOffset * 0.45f
                            }.sharedArt(artKey),
                            zoom = true,
                        )
                        Box(
                            Modifier.fillMaxSize().drawBehind {
                                drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.18f to Color.Transparent, 0.45f to Color.Transparent, 0.82f to amb.copy(alpha = 0.88f), 1f to amb))
                            }.grain(),
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(top = headH - (if (tablet) 120.dp else 150.dp)).padding(horizontal = g),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                    TitleArt(d.base.name, d.base.logo, 84.dp, 260.dp, MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp, lineHeight = 34.sp), center = true, modifier = Modifier.padding(horizontal = 20.dp), original = d.base.original)
                    VSpace(10.dp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Meta(listOf(d.base.year, d.genres.firstOrNull(), d.runtime, if (m.seasons.size > 1) "${m.seasons.size} مواسم" else null))
                        d.certification?.let { CertBadge(it) }
                    }
                    guideLine(d.guide)?.let { Text(it, Modifier.padding(top = 6.dp, start = 20.dp, end = 20.dp), color = C.Muted, style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    WhyLine(x.why, Modifier.padding(top = 8.dp, start = 20.dp, end = 20.dp), center = true)
                    if (m.mainText == null && (available == false || !m.canPlay)) {
                        Text(unavailableText(m), Modifier.padding(top = 10.dp, start = 20.dp, end = 20.dp), color = C.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    VSpace(16.dp)
                    if (m.mainText != null && m.mainVideo != null) {
                        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
                            GoldButton(m.mainText, { play(m.mainVideo, m.mainLabel, null) }, fill = true, icon = Icons.Play)
                            if (resuming) { VSpace(10.dp); ProgressLine(resumeProgress, Modifier.clip(RoundedCornerShape(2.dp)), accent) }
                        }
                        (endsAtText(d.runtime, if (resuming) resumeProgress else 0f, m.episodes.isNotEmpty()) ?: if (resuming) remainingText(d, resumeProgress) else null)?.let {
                            Text(it, Modifier.padding(top = 10.dp), color = C.Paper.copy(alpha = 0.62f), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    VSpace(12.dp)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        val w = Modifier.weight(1f)
                        // Four clear actions; the rest live under "more".
                        ActionIcon(if (saved) Icons.Check else Icons.Plus, "قائمتي", toggleSaved, on = saved, modifier = w, fly = d.base.poster)
                        ActionIcon(
                            when { x.rating == 2 -> Icons.Heart; x.rating == 1 -> Icons.ThumbUp; x.rating == -1 -> Icons.ThumbDown; else -> Icons.Star },
                            when (x.rating) { 2 -> "رهيب"; 1 -> "أعجبني"; -1 -> "ليس لي"; else -> "تقييم" },
                            { x.openSheet("rate") }, on = x.rating != 0, modifier = w, cheer = x.rating.takeIf { it >= 1 },
                        )
                        // the sources, in sight (as Stremio and Nuvio): every addon's files to pick from
                        if (d.base.type == "movie" && m.mainText != null) ActionIcon(Icons.Sources, "المصادر", openSources, modifier = w)
                        x.onTrailer?.let { ActionIcon(Icons.Trailer, "الإعلان", it, modifier = w) }
                        ActionIcon(Icons.More, "المزيد", { x.openSheet("more") }, modifier = w)
                    }
                    }
                }
            }
            recap?.let { r -> item("recap") { RecapCard(r, nextEp, g) } }
            item("info") {
                Column(Modifier.padding(horizontal = g + 4.dp).widthIn(max = 760.dp)) {
                    ratingsLine(d.ratings)?.let { Text(it, Modifier.padding(top = 14.dp), color = C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (!d.base.description.isNullOrBlank()) {
                        VSpace(16.dp)
                        Focusable({ expanded = !expanded }, ring = false, lift = 1f, shape = RoundedCornerShape(4.dp)) {
                            Text(
                                d.base.description,
                                modifier = Modifier.animateContentSize(),
                                style = MaterialTheme.typography.bodyLarge,
                                color = C.Paper.copy(alpha = 0.86f),
                                maxLines = if (expanded) 40 else 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (d.cast.isNotEmpty() && d.people.isEmpty()) {
                        VSpace(10.dp)
                        Text("بطولة: " + d.cast.take(4).joinToString("، "), color = C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (d.director.isNotEmpty()) {
                        Text("إخراج: " + d.director.joinToString("، "), color = C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    VSpace(10.dp)
                }
            }

            if (m.episodes.isNotEmpty()) {
                item("season") {
                    Row(Modifier.padding(horizontal = g, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (m.seasons.size > 1) {
                            Focusable({ pickSeason = true }, shape = RoundedCornerShape(8.dp), lift = 1f, ring = false) {
                                Row(
                                    Modifier.background(C.Ink800).padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("الموسم $season", style = MaterialTheme.typography.labelLarge)
                                    Ic(Icons.ChevronDown, 16.dp)
                                }
                            }
                        } else {
                            SectionTitle("الحلقات")
                        }
                    }
                }
                episodeItems(m.episodes.filter { it.season == season }, finished, resumeVideo, resumeProgress, accent, g) { e -> onEpisode(e) }
            }
            if (d.people.isNotEmpty() && !com.fivebroz.android.data.Prefs.profileKids) item("cast") {
                VSpace(14.dp)
                CastRow(d.people, g, x.onPerson)
            }
            if (d.collection.size > 1) item("collection") {
                VSpace(14.dp)
                CollectionShelf(d.collectionName ?: "السلسلة", d.collection, onOpen, g)
            }
            if (d.related.isNotEmpty() && !com.fivebroz.android.data.Prefs.profileKids) item("related") {
                VSpace(14.dp)
                PosterRow("قد يعجبك أيضاً", d.related, onOpen, g)
            }
        }

        // compact title bar: the logo settles small at the top once the header is gone
        // Only "is the bar there" is read while composing; how faded it is is read while drawing,
        // so scrolling doesn't rebuild the page every frame.
        val barOn by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { past > 0.75f } }
        if (barOn) {
            Box(
                Modifier.fillMaxWidth().graphicsLayer { alpha = ((past - 0.75f) * 4f).coerceIn(0f, 1f) }
                    .background(Brush.verticalGradient(0f to amb, 1f to amb.copy(alpha = 0.86f)))
                    .statusBarsPadding().height(62.dp).padding(start = 62.dp, end = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.graphicsLayer { translationY = (1f - ((past - 0.75f) * 4f).coerceIn(0f, 1f)) * 18f }) {
                    TitleArt(d.base.name, d.base.logo, 34.dp, 150.dp, MaterialTheme.typography.titleMedium)
                }
            }
        }
        Focusable(onBack, Modifier.statusBarsPadding().padding(12.dp), shape = CircleShape, lift = 1f, ring = false) {
            Box(Modifier.size(38.dp).background(C.Ink950.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                Ic(Icons.Back, 20.dp)
            }
        }
    }

    if (pickSeason) {
        ModalBottomSheet(
            onDismissRequest = { pickSeason = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = C.Ink900,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
                m.seasons.forEach { s ->
                    Focusable({ onSeason(s); pickSeason = false }, Modifier.fillMaxWidth(), RoundedCornerShape(0.dp), lift = 1f, ring = false) {
                        Text(
                            "الموسم $s",
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (s == season) C.Gold else C.Paper,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CertBadge(text: String) {
    Text(
        text,
        Modifier.border(1.dp, C.Paper.copy(alpha = 0.35f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelMedium,
        color = C.Paper.copy(alpha = 0.8f),
    )
}

@Composable
private fun ActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    on: Boolean = false,
    modifier: Modifier = Modifier,
    fly: String? = null, // a poster that flies up and away when this turns on ("added to my list")
    cheer: Any? = null, // celebrate when this changes to a non-null value (e.g. a like chosen from a sheet)
) {
    // Turning something on (my list, a like) gets a small celebration: a pop, a gold sparkle and a tap.
    var armed by remember { mutableStateOf(false) }
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    val burst = remember { androidx.compose.animation.core.Animatable(1f) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var firstCheer by remember { mutableStateOf(true) }
    var go by remember { mutableIntStateOf(0) }
    LaunchedEffect(on) { if (on && armed) { armed = false; go++ } }
    LaunchedEffect(cheer) { if (firstCheer) firstCheer = false else if (cheer != null) go++ }
    LaunchedEffect(go) {
        if (go == 0) return@LaunchedEffect
        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        burst.snapTo(0f)
        launch { burst.animateTo(1f, androidx.compose.animation.core.tween(650)) }
        pop.animateTo(1.35f, androidx.compose.animation.core.tween(120))
        pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.4f, stiffness = 400f))
    }
    Focusable({ armed = !on; onClick() }, modifier, shape = RoundedCornerShape(10.dp), lift = 1f, ring = false) {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(contentAlignment = Alignment.Center) {
                if (burst.value < 1f) {
                    androidx.compose.foundation.Canvas(Modifier.size(64.dp)) {
                        val t = burst.value
                        val c = center
                        for (k in 0 until 10) {
                            val ang = Math.toRadians(k * 36.0 + 18 * (k % 2))
                            val r = size.minDimension * (0.18f + 0.34f * t) * if (k % 2 == 0) 1f else 0.75f
                            val p = androidx.compose.ui.geometry.Offset(c.x + (Math.cos(ang) * r).toFloat(), c.y + (Math.sin(ang) * r).toFloat())
                            drawCircle(C.Gold.copy(alpha = (1f - t).coerceIn(0f, 1f)), (if (k % 2 == 0) 3.2f else 2.2f) * density * (1f - t * 0.5f), p)
                        }
                    }
                    if (fly != null) {
                        Img(
                            fly,
                            Modifier.size(34.dp, 50.dp).graphicsLayer {
                                val t = burst.value
                                translationY = -t * 260f * density
                                scaleX = 1f - t * 0.6f
                                scaleY = 1f - t * 0.6f
                                alpha = 1f - t
                                rotationZ = -t * 12f
                            }.clipRounded(4.dp),
                        )
                    }
                }
                // a glass circle, like the TV's: the actions hold their own next to the big play button
                Box(
                    Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }.size(48.dp)
                        .background(if (on) C.Gold.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f), CircleShape)
                        .border(1.dp, if (on) C.Gold.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Ic(icon, 22.dp, if (on) C.Gold else C.Paper) }
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Episode cards — a wide still with its number, name and progress on it, the date and synopsis under. */
private fun LazyListScope.episodeItems(
    list: List<Episode>,
    finished: Set<String>,
    resumeVideo: String?,
    resumeProgress: Float,
    accent: Color,
    g: Dp,
    onPlay: (Episode) -> Unit,
) {
    items(list, key = { it.id }) { e ->
        val seen = e.id in finished
        val now = e.id == resumeVideo && !seen
        Column(Modifier.fillMaxWidth().padding(horizontal = g, vertical = 9.dp).widthIn(max = 620.dp)) {
            Focusable({ onPlay(e) }, Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), lift = 1f) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clipRounded(14.dp).background(C.Ink800)) {
                    if (e.thumbnail != null) Img(e.thumbnail, Modifier.fillMaxSize().then(if (com.fivebroz.android.data.Prefs.spoilerBlur && !seen && !now) Modifier.blur(14.dp) else Modifier))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.42f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.86f))))
                    RatingBadge(e.rating, Modifier.align(Alignment.TopStart))
                    if (seen) Text(
                        "✓ شوهدت", Modifier.align(Alignment.TopEnd).padding(10.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium, color = C.Paper.copy(alpha = 0.9f),
                    )
                    Row(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = if (seen || now) 16.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(38.dp).background(Color.White.copy(alpha = if (now) 0.95f else 0.16f), CircleShape)
                                .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Ic(Icons.Play, 15.dp, if (now) Color.Black else C.Paper) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (now) "الحلقة ${e.episode} · تكمّلها" else "الحلقة ${e.episode}",
                                color = if (now) accent else C.Paper.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                e.title, style = MaterialTheme.typography.titleMedium.copy(shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 8f)),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (seen) ProgressLine(1f, Modifier.align(Alignment.BottomCenter), accent)
                    else if (now) ProgressLine(resumeProgress.coerceAtLeast(0.04f), Modifier.align(Alignment.BottomCenter), accent)
                }
            }
            val meta = e.released.orEmpty()
            if (meta.isNotBlank() || !e.overview.isNullOrBlank()) VSpace(8.dp)
            if (!e.overview.isNullOrBlank()) {
                // an episode not yet watched keeps its blurb to itself until asked (it gives things away)
                var open by remember(e.id) { mutableStateOf(seen) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (meta.isNotBlank()) Text(meta, Modifier.weight(1f), color = C.Muted, style = MaterialTheme.typography.labelMedium)
                    else Spacer(Modifier.weight(1f))
                    if (!open) Text(
                        "اعرض الوصف",
                        Modifier.clip(RoundedCornerShape(50)).clickable { open = true }.background(C.Ink800, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
                        color = C.Paper.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (open) {
                    VSpace(6.dp)
                    Text(e.overview, color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            } else if (meta.isNotBlank()) Text(meta, color = C.Muted, style = MaterialTheme.typography.labelMedium)
        }
    }
}

private fun Modifier.clipRounded(r: Dp) = this.then(Modifier.clip(RoundedCornerShape(r)))

// ---------------------------------------------------------------- TV

@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TvDetail(
    m: DetailModel,
    saved: Boolean,
    finished: Set<String>,
    resumeVideo: String?,
    season: Int,
    onSeason: (Int) -> Unit,
    available: Boolean?,
    play: (String, String, Stream?) -> Unit,
    toggleSaved: () -> Unit,
    openSources: () -> Unit,
    onOpen: (Preview) -> Unit,
    onEpisode: (Episode) -> Unit,
    x: Extras,
    playFr: FocusRequester,
) {
    val d = m.d
    val g = 56.dp
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { runCatching { playFr.requestFocus() } }

    val artKey = remember { Shared.fresh() }
    // The film's picture fills the screen (Apple TV), darkening toward the words and the rows.
    val amb = rememberAmbient(d.base.background ?: d.base.poster)
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // once you go down past the title, the picture steps back behind a deep veil of its own colour,
    // so the rows (cast names, posters) read on any artwork, however bright
    val down by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 160 } }
    val veil by androidx.compose.animation.core.animateFloatAsState(if (down) 0.86f else 0f, androidx.compose.animation.core.tween(320), label = "veil")
    // a row that takes the remote's focus comes fully into view with its title (not just the card)
    // (a beat later than the focus system's own small scroll, which would otherwise cancel this one)
    val showRow: (Int) -> Unit = { i -> scope.launch { kotlinx.coroutines.delay(60); list.animateScrollToItem(i, scrollOffset = if (i == 0) 0 else -24) } }
    val rowAt: (String) -> Int = { key -> list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.index ?: -1 }
    var warmJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(amb) }) {
        Backdrop(d.base.background ?: d.base.poster, Modifier.fillMaxSize().sharedArt(artKey), zoom = true)
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.35f to Color.Transparent, 0.7f to amb.copy(alpha = 0.7f), 1f to amb.copy(alpha = 0.94f)))
                drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color.Transparent, 0.78f to amb.copy(alpha = 0.88f), 1f to amb))
                drawRect(amb.copy(alpha = veil))
            }.grain(),
        )

        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides MinimalScroll) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 60.dp)) {
            item("head") {
                Row(
                    Modifier.fillMaxWidth().padding(start = g, end = g, top = 64.dp, bottom = 18.dp)
                        .onFocusChanged { if (it.hasFocus) showRow(0) },
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(Modifier.fillMaxWidth(0.5f).padding(bottom = 20.dp)) {
                        TitleArt(d.base.name, d.base.logo, 120.dp, 400.dp, MaterialTheme.typography.headlineMedium.copy(fontSize = 32.sp, lineHeight = 44.sp), original = d.base.original)
                        VSpace(14.dp)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Meta(listOf(d.base.year, d.runtime, d.genres.take(2).joinToString("، ").takeIf { it.isNotBlank() }))
                            d.certification?.let { CertBadge(it) }
                        }
                        ratingsLine(d.ratings)?.let { Text(it, Modifier.padding(top = 4.dp), color = C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        guideLine(d.guide)?.let { Text(it, Modifier.padding(top = 4.dp), color = if (d.guide.values.any { v -> v >= 2 }) C.Gold else C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        WhyLine(x.why, Modifier.padding(top = 8.dp))
                        // back after a while: what happened before, in place of the story line
                        val nextEp = m.episodes.firstOrNull { it.id == m.mainVideo }
                        val recap = rememberRecap(d, nextEp)
                        if (recap != null) {
                            VSpace(12.dp)
                            Text("وش صار قبل؟", style = MaterialTheme.typography.titleSmall, color = C.Paper.copy(alpha = 0.7f))
                            Text(recap, style = MaterialTheme.typography.bodyLarge, color = C.Paper.copy(alpha = 0.9f), maxLines = 5, overflow = TextOverflow.Ellipsis)
                        } else if (!d.base.description.isNullOrBlank()) {
                            VSpace(12.dp)
                            Text(d.base.description, style = MaterialTheme.typography.bodyLarge, color = C.Paper.copy(alpha = 0.86f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        VSpace(22.dp)
                        // One quiet row: play is the only button with words; the rest are small
                        // glass circles whose name shows under them while the remote is on them.
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (m.mainText != null && m.mainVideo != null) {
                                PlayPill(m.mainText, { play(m.mainVideo, m.mainLabel, null) }, playFr)
                            }
                            CircleAction(
                                if (saved) Icons.Check else Icons.Plus, if (saved) "في قائمتي" else "قائمتي", toggleSaved,
                                on = saved, focusRequester = if (m.mainText == null) playFr else null,
                            )
                            if (m.d.base.type == "movie" && m.mainText != null) CircleAction(Icons.Sources, "المصادر", openSources)
                            x.onTrailer?.let { CircleAction(Icons.Trailer, "الإعلان", it) }
                            CircleAction(
                                when { x.rating == 2 -> Icons.Heart; x.rating == 1 -> Icons.ThumbUp; x.rating == -1 -> Icons.ThumbDown; else -> Icons.Star },
                                when (x.rating) { 2 -> "رهيب"; 1 -> "أعجبني"; -1 -> "ليس لي"; else -> "تقييم" }, { x.openSheet("rate") }, on = x.rating != 0,
                            )
                            CircleAction(Icons.More, "المزيد", { x.openSheet("more") })
                        }
                        if (m.mainText != null) endsAtText(d.runtime, 0f, m.episodes.isNotEmpty())?.let {
                            VSpace(14.dp)
                            Text(it, color = C.Paper.copy(alpha = 0.62f), style = MaterialTheme.typography.labelMedium)
                        }
                        if (available == false || !m.canPlay) {
                            VSpace(12.dp)
                            Text(unavailableText(m), color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            if (m.episodes.isNotEmpty()) {
                item("seasons") {
                    LazyRow(Modifier.onFocusChanged { if (it.hasFocus) rowAt("seasons").takeIf { i -> i >= 0 }?.let(showRow) }, contentPadding = PaddingValues(horizontal = g, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(m.seasons) { s ->
                            Focusable({ onSeason(s) }, shape = RoundedCornerShape(50), lift = 1.05f, ring = false) { f ->
                                Text(
                                    "الموسم $s",
                                    Modifier.background(if (f) C.Paper else if (s == season) C.Paper.copy(alpha = 0.18f) else Color.Transparent)
                                        .padding(horizontal = 16.dp, vertical = 7.dp),
                                    color = if (f) C.Ink950 else if (s == season) C.Paper else C.Muted,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
                item("episodes") {
                    LazyRow(Modifier.onFocusChanged { if (it.hasFocus) rowAt("episodes").takeIf { i -> i >= 0 }?.let(showRow) }, contentPadding = PaddingValues(horizontal = g, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(m.episodes.filter { it.season == season }, key = { it.id }) { e ->
                            TvEpisodeCard(e, e.id in finished, e.id == resumeVideo, onFocus = {
                                // Rest longer before warming on a weak TV: passing
                                // over episodes must not start source fetches (and
                                // warmListSoon's own 700ms follows this 900ms).
                                warmJob?.cancel()
                                warmJob = scope.launch {
                                    kotlinx.coroutines.delay(900)
                                    com.fivebroz.android.player.StreamPrefetch.warmListSoon(m.d.base.type, e.id, ctx)
                                }
                            }) { onEpisode(e) }
                        }
                    }
                }
            }
            // each row, once the remote is on it, scrolls up whole (its title too) — and the way back up
            // to the title is always open
            fun Modifier.followRow(key: String) = this.onFocusChanged { f -> if (f.hasFocus) rowAt(key).takeIf { it >= 0 }?.let(showRow) }
            if (d.people.isNotEmpty() && !com.fivebroz.android.data.Prefs.profileKids) item("cast") { Box(Modifier.followRow("cast")) { CastRow(d.people, g, x.onPerson) } }
            if (d.collection.size > 1) item("collection") { Box(Modifier.followRow("collection")) { CollectionShelf(d.collectionName ?: "السلسلة", d.collection, onOpen, g) } }
            if (d.related.isNotEmpty() && !com.fivebroz.android.data.Prefs.profileKids) item("related") { Box(Modifier.followRow("related").padding(top = 12.dp)) { PosterRow("قد يعجبك أيضاً", d.related, onOpen, g) } }
        }
        }
    }
}

/** "Rotten Tomatoes 91% · Metacritic 80 · Letterboxd 4.2" when MDBList is set up. */
private fun ratingsLine(r: Map<String, Double>): String? {
    if (r.isEmpty()) return null
    val names = linkedMapOf("tomatoes" to "Rotten Tomatoes", "popcorn" to "الجمهور", "metacritic" to "Metacritic", "letterboxd" to "Letterboxd", "trakt" to "Trakt")
    val parts = names.mapNotNull { (k, label) ->
        r[k]?.let { v ->
            val shown = when (k) {
                "tomatoes", "popcorn", "trakt" -> "${v.toInt()}%"
                "letterboxd" -> "%.1f".format(java.util.Locale.US, v)
                else -> v.toInt().toString()
            }
            "$label $shown"
        }
    }
    return parts.joinToString(" · ").ifBlank { null }
}

/** "بقي 47 د" for a film in progress. */
private fun remainingText(d: Detail, progress: Float): String? {
    if (d.base.type == "series") return null
    val mins = d.runtime?.filter { it.isDigit() }?.toIntOrNull() ?: return null
    val left = (mins * (1 - progress)).toInt()
    return if (left > 0) "بقي $left د" else null
}

/** Highlights the episodes people rated highest (9+ on TMDB). */
@Composable
private fun RatingBadge(r: Double?, modifier: Modifier) {
    if (r == null || r < 9.0) return
    Text(
        "★ %.1f".format(java.util.Locale.US, r),
        modifier.padding(5.dp).background(C.Gold, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        color = C.Ink950,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun TvEpisodeCard(e: Episode, watched: Boolean, current: Boolean, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    Column(Modifier.width(250.dp)) {
        // not yet watched: the blurb stays hidden; a long press on OK shows it
        var open by remember(e.id) { mutableStateOf(watched) }
        Focusable(onClick, Modifier.fillMaxWidth().aspectRatio(16f / 9f), RoundedCornerShape(8.dp), onLongClick = { open = true }, onFocus = onFocus) {
            Box(Modifier.fillMaxSize().background(C.Ink800)) {
                if (e.thumbnail != null) Img(e.thumbnail, Modifier.fillMaxSize().then(if (com.fivebroz.android.data.Prefs.spoilerBlur && !watched && !current) Modifier.blur(14.dp) else Modifier))
                RatingBadge(e.rating, Modifier.align(Alignment.TopStart))
                if (watched) ProgressLine(1f, Modifier.align(Alignment.BottomCenter))
                else if (current) ProgressLine(0.5f, Modifier.align(Alignment.BottomCenter))
            }
        }
        VSpace(8.dp)
        Text("الحلقة ${e.episode}" + if (watched) " — شوهدت" else "", color = C.Muted, style = MaterialTheme.typography.labelMedium)
        Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!e.overview.isNullOrBlank()) {
            if (open) Text(e.overview, color = C.Muted, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            else Text("اضغط مطوّلاً لعرض الوصف", color = C.Muted.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------- sources

private class SourcesState(val list: List<StreamInfo>?, val failed: Boolean, val retry: () -> Unit)

@Composable
private fun rememberSources(type: String, videoId: String): SourcesState {
    val isTv = LocalIsTv.current
    var list by remember { mutableStateOf<List<StreamInfo>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(videoId, attempt) {
        failed = false
        list = null
        // Reuse what the title page already fetched; otherwise ask, but never wait forever.
        val got = (if (attempt == 0) kotlinx.coroutines.withTimeoutOrNull(6_000) { com.fivebroz.android.player.StreamPrefetch.result(type, videoId) } else null)
            ?: kotlinx.coroutines.withTimeoutOrNull(20_000) { runCatching { Api.streams(type, videoId) }.getOrNull() }
        if (got == null) failed = true else list = rank(got, isTv)
    }
    return SourcesState(list, failed) { attempt++ }
}

/** Download: pick the file and the subtitle languages; the button says the size (phones). */
/** Phone: a bottom sheet. TV: a panel at the side, like the sources one, that the remote can move in. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun DownloadFrame(isTv: Boolean, title: String, onClose: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val closeFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (isTv) runCatching { closeFr.requestFocus() } }
    if (isTv) {
        Box(Modifier.fillMaxSize().background(C.Ink950.copy(alpha = 0.6f))) {
            // Focus is trapped in the panel: the page behind it must not take
            // the remote while the panel is open.
            Column(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(520.dp).background(C.Ink900).padding(vertical = 28.dp)
                    .focusProperties { exit = { FocusRequester.Cancel } }.focusGroup(),
            ) {
                Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    GoldButton("إغلاق", onClose, focusRequester = closeFr, filled = false)
                }
                VSpace(14.dp)
                content()
            }
        }
        androidx.activity.compose.BackHandler(onBack = onClose)
    } else {
        ModalBottomSheet(onDismissRequest = onClose, containerColor = C.Ink900) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                VSpace(12.dp)
                content()
            }
        }
    }
}

/** The languages there are subtitles in for this video, Arabic and English first, then by how many. */
@Composable
private fun rememberSubLangs(type: String, videoId: String?): List<String> {
    var langs by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(videoId) {
        if (videoId == null) return@LaunchedEffect
        val subs = runCatching { Api.subtitles(type, videoId) }.getOrDefault(emptyList())
        val norm = subs.map { s -> if (s.isArabic) "ara" else if (s.isEnglish) "eng" else s.lang.lowercase() }
        langs = norm.groupingBy { it }.eachCount().entries
            .sortedWith(compareBy<Map.Entry<String, Int>>({ if (it.key == "ara") 0 else if (it.key == "eng") 1 else 2 }, { -it.value }))
            .map { it.key }
    }
    return langs
}

@Composable
private fun DownloadSheet(isTv: Boolean, type: String, videoId: String, title: String, onClose: () -> Unit, onDownload: (Stream, List<String>) -> Unit) {
    val src = rememberSources(type, videoId)
    val list = src.list
    val langs = rememberSubLangs(type, videoId)
    val fr = remember { FocusRequester() }
    LaunchedEffect(list) { if (isTv && !list.isNullOrEmpty()) runCatching { fr.requestFocus() } }
    DownloadFrame(isTv, title, onClose) {
        when {
            src.failed -> Column(Modifier.padding(horizontal = if (isTv) 24.dp else 0.dp)) {
                Text("ما قدرنا نجيب المصادر. تأكد من الاتصال.", color = C.Muted)
                VSpace(12.dp)
                GoldButton("حاول مرة ثانية", src.retry)
            }
            list == null -> repeat(4) { Skeleton(Modifier.fillMaxWidth().height(64.dp).padding(bottom = 8.dp, start = if (isTv) 24.dp else 0.dp, end = if (isTv) 24.dp else 0.dp)) }
            list.isEmpty() -> Text("ما فيه مصادر الحين.", color = C.Muted, modifier = Modifier.padding(horizontal = if (isTv) 24.dp else 0.dp))
            else -> SourcePicker(list, tv = isTv, fr = if (isTv) fr else null, onPlay = null, subLangs = langs, onDownload = onDownload)
        }
    }
}

/**
 * A whole season in one go: pick a quality and the subtitle languages once; each episode then gets its best
 * file in that quality. The size is estimated from the first episode's files, against the free storage.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeasonDownloadSheet(isTv: Boolean, season: Int, eps: List<Pair<String, String>>, onClose: () -> Unit, onDownload: (String, List<String>) -> Unit) {
    val first = eps.firstOrNull()?.first
    val src = rememberSources("series", first ?: "")
    val list = src.list
    val subLangs = rememberSubLangs("series", first)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // a typical file of each quality: the middle size of the first episode's files
    val perEp = remember(list) {
        (list ?: emptyList()).groupBy { com.fivebroz.android.player.bucketOf(it.quality) }
            .mapValues { (_, v) -> v.mapNotNull { sizeBytesOf(it.size) }.sorted().let { b -> if (b.isEmpty()) null else b[b.size / 2] } }
    }
    val qualities = listOf("4K", "1080p", "720p", "SD").filter { perEp.containsKey(it) }
    var q by remember(qualities) { mutableStateOf(if ("1080p" in qualities) "1080p" else qualities.firstOrNull()) }
    var langs by remember(subLangs) { mutableStateOf(if ("ara" in subLangs) setOf("ara") else subLangs.take(1).toSet()) }
    val need = q?.let { perEp[it] }?.let { it * eps.size }
    val fits = need == null || need <= storageOf(ctx).first
    val pad = if (isTv) 24.dp else 0.dp
    val fr = remember { FocusRequester() }
    LaunchedEffect(qualities) { if (isTv && qualities.isNotEmpty()) runCatching { fr.requestFocus() } }
    DownloadFrame(isTv, "تنزيل الموسم $season كامل", onClose) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = pad)) {
            Text("${eps.size} حلقة، تتنزل وحدة بعد وحدة. كل حلقة نختار لها أفضل ملف بالجودة اللي تختارها.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
            VSpace(16.dp)
            when {
                src.failed -> GoldButton("ما قدرنا نجيب المصادر · حاول مرة ثانية", src.retry)
                list == null -> repeat(2) { Skeleton(Modifier.fillMaxWidth().height(56.dp).padding(bottom = 8.dp)) }
                qualities.isEmpty() -> Text("ما فيه مصادر لهالموسم الحين.", color = C.Muted)
                else -> {
                    Text("الجودة", style = MaterialTheme.typography.labelLarge, color = C.Paper.copy(alpha = 0.85f))
                    VSpace(8.dp)
                    qualities.forEachIndexed { i, x ->
                        val on = q == x
                        val each = perEp[x]
                        Focusable({ q = x }, Modifier.fillMaxWidth().padding(bottom = 8.dp), RoundedCornerShape(16.dp), lift = 1.02f, focusRequester = if (i == 0) fr else null) {
                            Row(
                                Modifier.fillMaxWidth().background(if (on) Color.White.copy(alpha = 0.1f) else C.Ink800, RoundedCornerShape(16.dp))
                                    .border(1.dp, if (on) C.Paper else Color.White.copy(alpha = 0.07f), RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(20.dp).border(2.dp, if (on) C.Paper else Color.White.copy(alpha = 0.25f), CircleShape), contentAlignment = Alignment.Center) {
                                    if (on) Box(Modifier.size(10.dp).background(C.Paper, CircleShape))
                                }
                                Text(if (x == "SD") "جودة أقل" else x, Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.titleMedium)
                                if (each != null) Text("الحلقة ${gbText(each).replace("\u2066", "\u2066~")} · الموسم ${gbText(each * eps.size).replace("\u2066", "\u2066~")}", color = C.Muted, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    if (subLangs.isNotEmpty()) {
                        VSpace(10.dp)
                        Text("الترجمة اللي تنزل مع كل حلقة", style = MaterialTheme.typography.labelLarge, color = C.Paper.copy(alpha = 0.85f))
                        VSpace(8.dp)
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            subLangs.take(6).forEach { l ->
                                val on = l in langs
                                Focusable({ langs = if (on) langs - l else langs + l }, Modifier, RoundedCornerShape(50), lift = 1.03f) {
                                    Text(
                                        (if (on) "✓ " else "") + langName(l),
                                        Modifier.background(if (on) C.Paper else C.Ink800, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 8.dp),
                                        color = if (on) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = pad).padding(top = 10.dp)) {
            TimeHint(need, Modifier.padding(bottom = 8.dp))
            StorageBar(need)
            VSpace(12.dp)
            GoldButton(
                when {
                    q == null -> "تنزيل"
                    !fits -> "المساحة ما تكفي"
                    need != null -> "تنزيل ${eps.size} حلقة · ${gbText(need).replace("\u2066", "\u2066~")}"
                    else -> "تنزيل ${eps.size} حلقة"
                },
                { if (fits) q?.let { onDownload(it, langs.toList()) } },
                Modifier.fillMaxWidth().alpha(if (fits) 1f else 0.45f), fill = true,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SourcesSheet(type: String, videoId: String, onClose: () -> Unit, onPick: (Stream) -> Unit) {
    val src = rememberSources(type, videoId)
    val list = src.list
    ModalBottomSheet(onDismissRequest = onClose, containerColor = C.Ink900) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.75f).navigationBarsPadding().padding(horizontal = 16.dp)) {
            Text("اختر المصدر", style = MaterialTheme.typography.titleLarge)
            VSpace(12.dp)
            when {
                src.failed -> Column {
                    Text("تعذّر جلب المصادر. تأكد من الاتصال.", color = C.Muted)
                    VSpace(12.dp)
                    GoldButton("إعادة المحاولة", src.retry)
                }
                list == null -> repeat(4) { Skeleton(Modifier.fillMaxWidth().height(58.dp).padding(bottom = 8.dp)) }
                list.isEmpty() -> Text("لا توجد مصادر الآن.", color = C.Muted)
                else -> SourcePicker(list, tv = false, fr = null, onPlay = onPick)
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SourcesSidePanel(type: String, videoId: String, onClose: () -> Unit, onPick: (Stream) -> Unit) {
    val src = rememberSources(type, videoId)
    val list = src.list
    val fr = remember { FocusRequester() }
    val closeFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { closeFr.requestFocus() } }
    LaunchedEffect(list) { if (!list.isNullOrEmpty()) runCatching { fr.requestFocus() } }
    Box(Modifier.fillMaxSize().background(C.Ink950.copy(alpha = 0.6f))) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(460.dp).background(C.Ink900).padding(vertical = 28.dp)
                .focusProperties { exit = { FocusRequester.Cancel } }.focusGroup(),
        ) {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("اختر المصدر", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                GoldButton("إغلاق", onClose, focusRequester = closeFr, filled = false)
            }
            VSpace(14.dp)
            when {
                src.failed -> Column(Modifier.padding(24.dp)) {
                    Text("تعذّر جلب المصادر. تأكد من الاتصال.", color = C.Muted)
                    VSpace(12.dp)
                    GoldButton("إعادة المحاولة", src.retry)
                }
                list == null -> Text("جارٍ البحث…", color = C.Muted, modifier = Modifier.padding(24.dp))
                list.isEmpty() -> Text("لا توجد مصادر الآن.", color = C.Muted, modifier = Modifier.padding(24.dp))
                else -> SourcePicker(list, tv = true, fr = fr, onPlay = onPick)
            }
        }
    }
}

/** The title page's play button on TV: a compact white pill, the one action with words. */
@Composable
private fun PlayPill(text: String, onClick: () -> Unit, fr: androidx.compose.ui.focus.FocusRequester?) {
    Focusable(onClick, shape = RoundedCornerShape(50), lift = 1.05f, focusRequester = fr, ring = false) { f ->
        Row(
            Modifier.height(44.dp).background(if (f) C.Paper else C.Paper.copy(alpha = 0.9f)).padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Ic(Icons.Play, 16.dp, C.Ink950)
            Text(text, style = MaterialTheme.typography.labelLarge, color = C.Ink950, maxLines = 1)
        }
    }
}

/** A secondary action on TV: a small glass circle; its name appears under it while focused. */
@Composable
private fun CircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    on: Boolean = false,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Focusable(onClick, shape = CircleShape, lift = 1.1f, focusRequester = focusRequester, ring = false, onFocus = { focused = true }) { f ->
            if (!f && focused) androidx.compose.runtime.SideEffect { focused = false }
            Box(
                Modifier.size(44.dp)
                    .background(if (f) C.Paper else Color.White.copy(alpha = 0.12f), CircleShape)
                    .border(0.8.dp, if (f) Color.Transparent else Color.White.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Ic(icon, 18.dp, if (f) C.Ink950 else if (on) C.Gold else C.Paper) }
        }
        // the name is always there (you shouldn't have to land on a button to know what it does); brighter on it
        val a by androidx.compose.animation.core.animateFloatAsState(if (focused) 1f else 0.62f, androidx.compose.animation.core.tween(160), label = "label")
        Text(
            label, Modifier.graphicsLayer { alpha = a },
            style = MaterialTheme.typography.labelSmall.copy(shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 8f)),
            color = C.Paper, maxLines = 1,
        )
    }
}
