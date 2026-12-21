package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.fivebroz.android.data.ArabicErrors
import com.fivebroz.android.data.Football
import com.fivebroz.android.data.FootballAlerts
import com.fivebroz.android.data.Prefs
import com.fivebroz.android.data.Live
import com.fivebroz.android.player.LivePlayerActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * «كرة القدم»: the family's football home — followed leagues, tournaments (including
 * future ones) and clubs, fixtures with channel and commentator from the IPTV guide,
 * tables, scorers, results and a match page. Pressing a match that has started opens
 * its channel in «مباشر» at once.
 */
/** Flat near-black sport surface. No glow blobs, no decorative gradients:
 *  the colour comes from league accents and badges, like a real scores app. */
@Composable
internal fun SportBackdrop(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0D))) { content() }
}

/** Section title: one solid accent rule, quiet subtitle. */
@Composable
internal fun SportTitle(title: String, subtitle: String) {
    val tv = LocalIsTv.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.width(6.dp).height(if (tv) 44.dp else 36.dp)
                .background(Sport.Pink, RoundedCornerShape(50)),
        )
        Column {
            Text(title, color = Sport.InkText, style = if (tv) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall)
            Text(subtitle, color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
    }
}


/**
 * Channel matching for a list of matches, done once per guide version on a
 * background thread. The old path rebuilt a map of every channel in the
 * subscription for every match, on the main thread, on every guide progress
 * update — that was the multi-second freeze when opening the tab on a phone.
 * The index (channel by id + pre-lowered programme titles) is built once;
 * matching itself never touches composition.
 */
internal class GuideIndex(lineup: Live.Lineup?, guide: Live.Guide?) {
    private val byId: Map<Long, Live.Channel> = lineup?.channels?.associateBy { it.id } ?: emptyMap()
    private val programmes: List<Triple<Live.Channel, Live.Programme, String>> =
        if (guide == null) emptyList() else guide.byChannel.flatMap { (chId, progs) ->
            val ch = byId[chId] ?: return@flatMap emptyList()
            progs.filter { !Live.isJunkTitle(it.title) }
                .map { Triple(ch, it, norm(it.title)) }
        }
    private val guideRef = guide

    companion object {
        /** One normal form for Arabic + English guide titles and team names. */
        fun norm(s: String): String {
            var t = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
            t = t.replace(Regex("[ً-ٰٟ]"), "")
                .replace('إ', 'ا').replace('أ', 'ا').replace('آ', 'ا')
                .replace('ة', 'ه').replace('ى', 'ي')
                .replace(Regex("[-_./\\|()\\[\\]:]"), " ")
                .replace(Regex("\\s+"), " ").trim()
            return " $t "
        }

        private val ALIASES = mapOf(
            "kholood" to listOf("khulood", "kholoud", "alkholood"),
            "hilal" to listOf("alhilal"), "nassr" to listOf("nasr", "alnasr", "alnassr"),
            "ittihad" to listOf("ittihad", "alittihad"), "ahli" to listOf("alahli"),
            "qadsiah" to listOf("qadisiyah", "qadisiya", "alqadsiah"),
            "ettifaq" to listOf("itifaq", "alettifaq"), "taawoun" to listOf("taawon"),
            "fateh" to listOf("fatah"), "wehda" to listOf("wahda"), "raed" to listOf("raid"),
            "khaleej" to listOf("khalij"), "fayha" to listOf("faiha"),
            "hazem" to listOf("hazm"), "okhdood" to listOf("ukhdood"),
            "orobah" to listOf("uruba", "oruba"), "tai" to listOf("taee"),
            "damac" to listOf("dhamak"), "shabab" to listOf("alshabab"),
        )

        private val variantCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

        /** Every spelling a provider might use for one club, normalised (cached). */
        fun variants(team: String): List<String> = variantCache.getOrPut(team) { buildVariants(team) }

        private fun buildVariants(team: String): List<String> {
            val out = LinkedHashSet<String>()
            fun add(v: String) { val n = norm(v).trim(); if (n.length >= 3) out += n }
            add(team); add(Football.arabicTeam(team))
            val bare = norm(team).trim().removePrefix("al ").removePrefix("el ")
            add(bare); add("al$bare".replace(" ", ""))
            add(Football.arabicTeam(team).removePrefix("ال"))
            ALIASES[bare.replace(" ", "")]?.forEach { add(it) }
            ALIASES.entries.firstOrNull { bare.replace(" ", "") in it.value }?.let { add(it.key) }
            return out.toList()
        }
    }

    private fun leagueWords(m: Football.Match): List<String> {
        val t = m.leagueName.lowercase()
        return when {
            m.leagueId == 4668L || "saudi" in t -> listOf("روشن", "roshn", "الدوري السعودي", "saudi pro", "saudi league")
            m.leagueId == 4328L || "premier" in t -> listOf("premier league", "الدوري الانجليزي", "البريميرليغ")
            m.leagueId == 4480L || "champions" in t -> listOf("champions league", "دوري ابطال اوروبا", "الابطال")
            m.leagueId == 4335L || "la liga" in t -> listOf("la liga", "laliga", "الدوري الاسباني", "الليغا")
            m.leagueId == 4332L || "serie a" in t -> listOf("serie a", "الدوري الايطالي", "الكالتشيو")
            m.leagueId == 4331L || "bundesliga" in t -> listOf("bundesliga", "الدوري الالماني", "البوندسليغا")
            m.leagueId == 4334L || "ligue" in t -> listOf("ligue 1", "الدوري الفرنسي")
            else -> listOf(m.leagueName)
        }.map { norm(it).trim() }
    }

    /** Broadcaster patterns that usually carry this competition (bonus only). */
    private fun channelBonus(m: Football.Match, chName: String): Int {
        val c = norm(chName)
        val t = m.leagueName.lowercase()
        val saudi = m.leagueId == 4668L || "saudi" in t
        return when {
            saudi && ("ثمانيه" in c || "thmanyah" in c || " ssc" in c) -> 20
            !saudi && ("bein" in c || "بي ان" in c) -> 20
            "الكاس" in c || "alkass" in c || " sport" in c || "رياض" in c -> 8
            else -> 0
        }
    }

    /**
     * Layered channel match with a confidence score (0-100), instead of the old
     * exact-substring + 45-minute window that missed most matches: providers
     * write «Al-Kholood» / «الخلود» / «Alkholood», studios start an hour early,
     * and many titles are generic («دوري روشن») on a known broadcaster.
     * Learned manual link wins; then both teams, one team, then
     * league + known channel + time as a labelled candidate.
     */
    fun channelMatch(m: Football.Match): Triple<Live.Channel, Live.Programme, Int>? {
        val learned = runCatching { Football.learnedChannel(m.leagueId) }.getOrDefault(0L)
        if (learned != 0L) byId[learned]?.let { ch ->
            val prog = guideRef?.of(ch.id)?.firstOrNull { it.end > m.start - 3600_000L }
                ?: Live.Programme(ch.id, "", "", m.start, m.start + 7200_000L)
            return Triple(ch, prog, 100)
        }
        if (programmes.isEmpty()) return null
        val homeV = variants(m.home); val awayV = variants(m.away)
        val leagueV = leagueWords(m)
        var best: Triple<Live.Channel, Live.Programme, Int>? = null
        for ((ch, prog, title) in programmes) {
            // Time: programme must overlap the match window (studio build-up
            // included), not merely start within 45 minutes of kickoff.
            if (prog.end < m.start - 30 * 60_000L || prog.start > m.start + 150 * 60_000L) continue
            val homeHit = homeV.any { " $it " in title || it in title }
            val awayHit = awayV.any { " $it " in title || it in title }
            var score = when {
                homeHit && awayHit -> 80
                homeHit || awayHit -> 55
                leagueV.any { it in title } -> 30
                else -> 0
            }
            if (score == 0) continue
            score += channelBonus(m, ch.name)
            if (prog.start <= m.start && prog.end >= m.start + 45 * 60_000L) score += 10
            if (kotlin.math.abs(prog.start - m.start) <= 60 * 60_000L) score += 5
            score = score.coerceAtMost(100)
            if (best == null || score > best.third) best = Triple(ch, prog, score)
            if (score >= 95) break
        }
        // Below 55 is a guess, not a candidate: say nothing rather than mislead.
        return best?.takeIf { it.third >= 55 }
    }

    fun channelFor(m: Football.Match): Pair<Live.Channel, Live.Programme>? =
        channelMatch(m)?.let { it.first to it.second }
}

/** Sports channels for manual linking, favourites of the guide first. */
internal fun sportsChannels(lineup: Live.Lineup?): List<Live.Channel> {
    val l = lineup ?: return emptyList()
    val cat = l.categories.associate { it.id to it.name }
    return l.channels.filter { Live.isSportsChannel(it, cat[it.category]) }
        .distinctBy { it.name.lowercase() }.take(60)
}

@Composable
fun FootballScreen(bottom: Dp = 0.dp, onGoLive: () -> Unit, embedded: Boolean = false) {
    val tv = LocalIsTv.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    remember { Football.init(ctx); Live.init(ctx); true }

    var leagues by remember { mutableStateOf(Football.followedLeagues()) }
    var teams by remember { mutableStateOf(Football.followedTeams()) }
    var matches by remember { mutableStateOf(Football.peekMatches()) }
    var loading by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf("days") }
    var dayOffset by remember { mutableIntStateOf(0) }
    var liveOnly by remember { mutableStateOf(false) }
    var dayData by remember { mutableStateOf<Map<Int, List<Football.Match>>>(emptyMap()) }
    var dayLoading by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Football.Match?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tick by remember { mutableIntStateOf(0) }

    // the IPTV guide, for channel + commentator on each match
    var lineup by remember { mutableStateOf(Live.peekLineup()) }
    var guide by remember { mutableStateOf(Live.peekGuide()) }

    LaunchedEffect(Unit) {
        while (true) { delay(60_000); nowMs = System.currentTimeMillis() }
    }
    // Goal/kickoff alerts while this section is open, through the same
    // persisted diff the background worker uses (FootballAlerts), so a goal
    // is announced once across both. Polling matches the house server's
    // two-minute cache, so the family's daily quota is shared, not burned.
    LaunchedEffect(leagues, teams) {
        while (true) {
            delay(120_000)
            val live = runCatching { Football.liveScores(leagues) }.getOrDefault(emptyList())
            // Goals are for favourite teams only — not followed leagues.
            val mineLive = live.filter { FootballAlerts.isFavourite(it, teams) }
            if (Prefs.footballAlerts) FootballAlerts.check(ctx, mineLive)
            if (live.isNotEmpty()) {
                val byId = matches.associateBy { it.id }.toMutableMap()
                live.forEach { byId[it.id] = it }
                matches = byId.values.sortedByDescending { it.isLive() }
            }
        }
    }
    LaunchedEffect(Unit) {
        // Disk caches parse off the main thread; the tab paints instantly from memory.
        Football.warmMatches(); if (matches.isEmpty()) matches = Football.peekMatches()
        Live.warmCaches()
        if (lineup == null) lineup = Live.peekLineup()
        if (guide == null) guide = Live.peekGuide()
    }
    LaunchedEffect(leagues, teams, tick) {
        loading = true
        val got = runCatching { Football.matches(leagues, teams) { matches = it } }.getOrNull()
        if (Prefs.footballAlerts) runCatching { FootballAlerts.schedule(ctx) }
        loadFailed = got.isNullOrEmpty() && matches.isEmpty()
        loading = false
    }
    LaunchedEffect(tick) {
        runCatching { Live.lineup() }.onSuccess { lineup = it }
        val l = lineup ?: return@LaunchedEffect
        val sports = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val catName = l.categories.associate { it.id to it.name }
            l.channels.filter { Live.isSportsChannel(it, catName[it.category]) }
                .distinctBy { it.name.lowercase() }.take(48)
        }
        // The 48-channel EPG fan-out must not compete with first paint /
        // remote browsing on a weak TV: let the day list settle first, then
        // take only the first (cached) and final guide, not ~1 emit/second
        // each rebuilding the index and recomposing every row.
        if (tv) delay(3_500)
        var firstGuide = true
        val finalGuide = runCatching {
            Live.guideStreaming(sports) { g -> if (firstGuide) { firstGuide = false; guide = g } }
        }.getOrNull()
        if (finalGuide != null && finalGuide.byChannel.isNotEmpty()) guide = finalGuide
    }

    // Index built once per lineup/guide version, never per match.
    val guideIndex by produceState(GuideIndex(null, null), lineup, guide) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { GuideIndex(lineup, guide) }
    }
    fun channelFor(m: Football.Match): Pair<Live.Channel, Live.Programme>? = guideIndex.channelFor(m)

    // One cached server call per day; adjacent days prefetched quietly so
    // swiping lands on painted rows, never a black screen.
    fun dateOf(offset: Int): String {
        val c = java.util.Calendar.getInstance(); c.add(java.util.Calendar.DAY_OF_YEAR, offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }
    suspend fun loadDay(offset: Int): List<Football.Match> {
        val remote = runCatching { Football.dayMatches(dateOf(offset)) }.getOrDefault(emptyList())
        val local = matches.filter { dayOffsetOf(it.start, nowMs) == offset }
        val merged = (remote + local).distinctBy { it.id }
            .filter { dayOffsetOf(it.start, nowMs) == offset }
            .sortedBy { it.start }
        if (merged.isNotEmpty() && dayData[offset]?.map { it.id } != merged.map { it.id }) {
            dayData = dayData + (offset to merged)
        }
        return merged
    }
    LaunchedEffect(dayOffset, liveOnly, tick) {
        if (liveOnly) return@LaunchedEffect
        if (dayData[dayOffset].isNullOrEmpty()) {
            dayLoading = true; loadDay(dayOffset); dayLoading = false
        } else {
            // Paint from cache instantly, refresh behind it.
            scope.launch { loadDay(dayOffset) }
        }
        // Prefetch neighbours off the critical path.
        delay(if (tv) 4_000 else 600)
        listOf(dayOffset - 1, dayOffset + 1).forEach { o ->
            if (o in -2..7 && dayData[o].isNullOrEmpty()) loadDay(o)
        }
    }

    fun openMatch(m: Football.Match) {
        val found = channelFor(m)
        if (found != null && m.isLive(nowMs)) {
            val visible = lineup?.channels.orEmpty()
            LivePlayerActivity.start(ctx, visible, visible.indexOf(found.first).coerceAtLeast(0))
        } else {
            selected = m
        }
    }

    val leagueIds = leagues.map { it.id }.toSet()
    val teamNames = teams.map { it.name.lowercase() }.toSet()
    fun mine(m: Football.Match): Boolean =
        m.leagueId in leagueIds ||
            m.home.lowercase() in teamNames || m.away.lowercase() in teamNames

    val sections = listOf(
        "live" to "مباشر الآن",
        "mine" to "مبارياتي",
        "teams" to "فريقي المفضل",
        "today" to "اليوم",
        "upcoming" to "القادمة",
        "results" to "نتائج",
        "leagues" to "دورياتي",
                "table" to "الترتيب",
        "scorers" to "الهدافون",
    )

    // Back closes one level: search first, then the open section, then home.
    androidx.activity.compose.BackHandler(enabled = query.isNotBlank() || section != "days") {
        if (query.isNotBlank()) query = "" else section = "days"
    }
    // Entry focus on TV lands on the first section chip, not the search field.
    val entryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (tv) entryFocus.focusWithRetry() }
    SportBackdrop {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp)
                .padding(top = if (tv) 10.dp else 12.dp, bottom = if (tv) 6.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!embedded) SportTitle("كرة القدم", "مبارياتك وإحصائياتك وقنواتها")
            Field(
                query, { query = it }, "ابحث عن فريقك المفضل أو دوري",
                onDone = {}, modifier = Modifier.weight(1f), arabic = true, center = false, light = true,
            )
            Focusable({ query = ""; section = if (section == "favourites") "days" else "favourites" }, shape = RoundedCornerShape(14.dp), lift = 1.02f) { focused ->
                Text(
                    "+ مفضلتي", maxLines = 1,
                    modifier = Modifier
                        .background(if (focused) Sport.Pink else Color(0xFF1C1C20), RoundedCornerShape(14.dp))
                        .border(1.dp, if (section == "favourites") Sport.Pink else Color(0xFF2B2B30), RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    color = if (focused) Color.Black else Sport.Pink,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        DayStrip(
            dayOffset = dayOffset, liveOnly = liveOnly,
            liveCount = matches.count { it.isLive(nowMs) },
            entryFocus = entryFocus,
            onLive = { query = ""; section = "days"; liveOnly = true },
            onDay = { query = ""; section = "days"; liveOnly = false; dayOffset = it },
        )
        Row(
            Modifier.fillMaxWidth().padding(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("table" to "الترتيب", "scorers" to "الهدافون").forEach { (id, name) ->
                Focusable({ query = ""; section = if (section == id) "days" else id }, shape = RoundedCornerShape(50), lift = 1f, ring = false) { focused ->
                    Text(
                        name, maxLines = 1,
                        color = when { focused -> Color.Black; section == id -> Sport.Pink; else -> Sport.InkMuted },
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .background(if (focused) Sport.Pink else Color.Transparent, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (loading || dayLoading) Text("يحدّث…", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
        }

        if (teams.isEmpty() && query.isBlank() && section == "days") {
            Focusable({ section = "favourites" }, shape = RoundedCornerShape(14.dp), lift = 1.01f) { focused ->
                Row(
                    Modifier.fillMaxWidth()
                        .padding(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, bottom = 8.dp)
                        .background(Sport.Surface, RoundedCornerShape(14.dp))
                        .border(1.dp, Sport.Pink, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("★", color = Sport.Amber, style = MaterialTheme.typography.titleMedium)
                    Column(Modifier.weight(1f)) {
                        Text("حدّد فريقك المفضل", color = Sport.InkText, style = MaterialTheme.typography.titleSmall)
                        Text("اضغط هنا ثم اختر ناديك، فيصلك تنبيه قبل مباراته بـ15 دقيقة وأهدافه فقط.", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("اختر فريقك", color = Sport.Pink, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (loadFailed && query.isBlank()) {
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, bottom = 8.dp)
                    .background(Sport.Surface, RoundedCornerShape(12.dp))
                    .border(1.dp, Sport.Hairline, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    ArabicErrors.describe("football"),
                    color = Sport.InkText, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Focusable({ tick++ }, shape = RoundedCornerShape(50), lift = 1.03f) { focused ->
                    Text(
                        "أعد المحاولة",
                        Modifier.background(if (focused) Sport.InkText else Sport.SurfaceHi, RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        color = if (focused) Color.Black else Sport.InkText,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
        when {
            query.isNotBlank() -> FootballSearch(
                query, leagues, teams, bottom,
                onLeague = { leagues = Football.toggleLeague(it) },
                onTeam = { teams = Football.toggleTeam(it) },
            )
            section == "favourites" -> FavouritesView(
                leagues, teams, bottom,
                leagueBadges = (dayData.values.flatten() + matches)
                    .mapNotNull { m -> m.leagueBadge?.let { m.leagueId to it } }.toMap(),
                onLeague = { leagues = Football.toggleLeague(it) },
                onTeam = { teams = Football.toggleTeam(it) },
                onSearch = { query = it },
            )
            section == "table" -> TableView(leagues, bottom)
            section == "scorers" -> ScorersView(leagues, bottom)
            else -> {
                val shown = if (liveOnly) {
                    (dayData[0].orEmpty() + matches).distinctBy { it.id }
                        .filter { it.isLive(nowMs) }.sortedBy { it.start }
                } else {
                    dayData[dayOffset].orEmpty()
                }
                Box(
                    Modifier.fillMaxSize().then(
                        if (tv) Modifier else Modifier.pointerInput(dayOffset, liveOnly) {
                            var total = 0f
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    when {
                                        total < -90f && !liveOnly && dayOffset < 7 -> dayOffset++
                                        total > 90f && !liveOnly && dayOffset > -2 -> dayOffset--
                                        total > 90f && liveOnly -> { liveOnly = false; dayOffset = 0 }
                                    }
                                    total = 0f
                                },
                                onHorizontalDrag = { _, drag -> total += drag },
                            )
                        },
                    ),
                ) {
                    DayMatchList(
                        shown, nowMs, bottom,
                        loading = dayLoading || (loading && shown.isEmpty()),
                        liveOnly = liveOnly,
                        favouriteTeams = teamNames,
                        followedLeagues = leagues.map { it.id },
                        channelFor = ::channelFor,
                        channelKey = guideIndex,
                        onMatch = ::openMatch,
                        onFavourites = { section = "favourites" },
                    )
                }
            }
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
            onOpenChannel = { ch ->
                selected = null
                val visible = lineup?.channels.orEmpty()
                if (visible.isNotEmpty()) {
                    LivePlayerActivity.start(ctx, visible, visible.indexOf(ch).coerceAtLeast(0))
                } else onGoLive()
            },
            onRemind = { ch ->
                Live.toggleReminder(Live.Reminder(ch.id, ch.name, "${Football.shortTeam(m.home)} × ${Football.shortTeam(m.away)}", m.start))
            },
        )
    }
}

private fun clock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
private fun dayLabel(ms: Long): String =
    SimpleDateFormat("EEEE d MMMM", Locale("ar")).format(Date(ms))

/** One accent per competition: lively and sporty, but the same everywhere it appears. */
internal fun leagueAccent(m: Football.Match): Color {
    val t = m.leagueName.lowercase()
    return when {
        "saudi" in t || "roshn" in t || " روشن" in t -> Color(0xFF2FBF71)
        "premier" in t -> Color(0xFF9B5DE5)
        "la liga" in t || "laliga" in t -> Color(0xFFFF7B54)
        "champions" in t -> Color(0xFF3E7BFA)
        "europa" in t -> Color(0xFFFF9F1C)
        "bundesliga" in t -> Color(0xFFE5484D)
        "serie a" in t -> Color(0xFF14B8A6)
        "ligue" in t -> Color(0xFF38BDF8)
        "world cup" in t -> Color(0xFFF2C46B)
        "euro" in t -> Color(0xFF60A5FA)
        "copa" in t -> Color(0xFF34D399)
        else -> Color(0xFFF2C46B)
    }
}

@Composable
internal fun FormDots(form: String) {
    if (form.isBlank()) return
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        form.takeLast(5).forEach { c ->
            val col = when (c.uppercaseChar()) {
                'W' -> Color(0xFF2FBF71)
                'L' -> Color(0xFFE5484D)
                else -> Color(0xFF8A93A6)
            }
            Box(
                Modifier.size(16.dp).background(col.copy(alpha = 0.2f), CircleShape)
                    .border(1.dp, col.copy(alpha = 0.65f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when (c.uppercaseChar()) { 'W' -> "ف"; 'L' -> "خ"; else -> "ت" },
                    color = col, style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun Badge(url: String?, size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(14.dp))
            .background(Sport.SurfaceHi)
            .border(1.dp, Color(0xFF2B2B30), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            val ctx = LocalContext.current
            val density = androidx.compose.ui.platform.LocalDensity.current.density
            // 30dp rows were decoding 144px badges (several times the pixels
            // shown) and rebuilding the request on every recomposition.
            val px = (size.value * density).toInt().coerceIn(48, 96)
            val req = remember(url, px) {
                coil.request.ImageRequest.Builder(ctx).data(url).size(px)
                    .crossfade(false).build()
            }
            AsyncImage(
            model = req,
            contentDescription = null, modifier = Modifier.fillMaxSize().padding(4.dp),
            )
        }
        else Ic(Icons.Ball, size * 0.55f, Sport.InkMuted)
    }
}

/** Badge with the full short name UNDER it — names beside the score were
 *  squeezed into «لات»/«الأ» on phones and broke vertically in the match page. */
@Composable
internal fun TeamColumn(
    name: String, badge: String?, badgeSize: Dp, nameColor: Color,
    style: TextStyle, modifier: Modifier = Modifier,
) {
    Column(
        modifier, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Badge(badge, badgeSize)
        Text(
            Football.shortTeam(name), color = nameColor, style = style,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}


/** Bell on a match card: «نبّهني قبلها بـ15 دقيقة» for THIS match only. */
@Composable
internal fun MatchAlertButton(m: Football.Match, nowMs: Long, light: Boolean = false) {
    if (m.finished || m.start <= nowMs) return
    val ctx = LocalContext.current
    var on by remember(m.id) { mutableStateOf(FootballAlerts.isSelected(ctx, m.id)) }
    Focusable(
        onClick = {
            on = FootballAlerts.toggleSelected(ctx, m)
            if (on) com.fivebroz.android.Notify.askWhenUseful(ctx)
        },
        shape = RoundedCornerShape(50), lift = 1f, ring = false,
    ) { focused ->
        Text(
            if (on) "التنبيه مضبوط قبلها بـ15 دقيقة" else "نبّهني قبلها بـ15 دقيقة",
            color = when {
                focused -> Color.Black
                on -> if (light) Color.White else Sport.Pink
                light -> Color.White
                else -> Sport.InkMuted
            },
            style = MaterialTheme.typography.labelLarge, maxLines = 1,
            modifier = Modifier
                .background(
                    when {
                        focused -> Color.White
                        on -> if (light) Color.Black.copy(alpha = 0.35f) else Sport.Pink.copy(alpha = 0.16f)
                        light -> Color.Black.copy(alpha = 0.25f)
                        else -> Sport.SurfaceHi
                    },
                    RoundedCornerShape(50),
                )
                .border(
                    1.dp,
                    if (on) (if (light) Color.White else Sport.Pink) else Color.White.copy(alpha = 0.25f),
                    RoundedCornerShape(50),
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
internal fun FootballMatchCard(
    m: Football.Match,
    nowMs: Long,
    channel: Pair<Live.Channel, Live.Programme>?,
    stats: Pair<Football.TableRow?, Football.TableRow?>? = null,
    onClick: () -> Unit,
) {
    val tv = LocalIsTv.current
    val live = m.isLive(nowMs)
    val accent = leagueAccent(m)
    Focusable(onClick, shape = RoundedCornerShape(20.dp), lift = if (tv) 1f else 1.025f) { focused ->
        Column(
            Modifier.fillMaxWidth()
                .background(Color(0xFF141416), RoundedCornerShape(22.dp))
                .border(if (focused) 3.dp else 1.dp, if (focused) Sport.Pink else Color(0xFF2B2B30), RoundedCornerShape(22.dp))
                .padding(horizontal = if (tv) 16.dp else 18.dp, vertical = if (tv) 12.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (tv) 7.dp else 9.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().height(3.dp)
                    .background(accent, RoundedCornerShape(50)),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(9.dp).background(accent, CircleShape))
                Text(
                    Football.leagueLabel(m.leagueId, m.leagueName) +
                        Football.arabicRound(m.round).let { if (it.isNotBlank()) " · $it" else "" },
                    color = accent, style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, modifier = Modifier.weight(1f),
                )
                when {
                    live -> Row(
                        Modifier.background(Sport.Red, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(8.dp).background(Color.White, CircleShape))
                        Text(if (m.minute >= 0) "مباشر · الدقيقة ⁦${m.minute}⁩′" else "مباشر الحين", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                    m.finished -> Text("انتهت", color = Sport.InkMuted, style = MaterialTheme.typography.labelMedium)
                    else -> Text(
                        "${dayLabel(m.start)} · الساعة ⁦${clock(m.start)}⁩",
                        color = Sport.Pink, style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TeamColumn(m.home, m.homeBadge, if (tv) 44.dp else 52.dp, Sport.InkText, MaterialTheme.typography.titleMedium, Modifier.weight(1f))
                Text(
                    if (m.homeScore != null && m.awayScore != null) Football.scoreText(m.homeScore, m.awayScore)
                    else "×",
                    color = if (live) Color.White else Sport.InkText,
                    style = MaterialTheme.typography.headlineMedium, maxLines = 1,
                    modifier = Modifier.padding(top = 10.dp)
                        .background(
                            if (live) Sport.Red else accent.copy(alpha = 0.14f),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                )
                TeamColumn(m.away, m.awayBadge, if (tv) 44.dp else 52.dp, Sport.InkText, MaterialTheme.typography.titleMedium, Modifier.weight(1f))
            }
            if (stats != null && (stats.first != null || stats.second != null)) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Sport.SurfaceHi, RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0xFF2B2B30), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(m.home to stats.first, m.away to stats.second).forEach { (team, r) ->
                        Row(
                            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                Football.shortTeam(team), color = Sport.InkText,
                                style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            if (r == null) {
                                Text("—", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text(
                                    "المركز ⁦${r.rank}⁩ · ⁦${r.points}⁩ نقطة",
                                    color = Sport.InkText,
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                )
                                FormDots(r.form)
                            }
                        }
                    }
                }
            }
            MatchAlertButton(m, nowMs)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (channel != null) {
                    Text(
                        channel.first.name,
                        color = Sport.InkText,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    channel.second.commentator?.let {
                        Text(
                            "المعلق: $it",
                            color = accent, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        )
                    }
                } else if (!m.finished) {
                    Text(
                        "القناة تظهر من دليل اشتراكك قرب المباراة",
                        color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (m.venue.isNotBlank()) {
                    Text(
                        Football.arabicVenue(m.venue), color = Sport.InkMuted,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }
    }
}


/**
 * البطاقة البارزة (4.91): one solid, disciplined colour per competition —
 * the user knows the tournament from its colour before its name. Only a
 * derby/summit earns a calm two-team gradient. No rainbow, no glow, no slop:
 * solid is more mature and lighter (explicit promise to Adnan). No predictions.
 */
internal fun leagueSolid(m: Football.Match): Color {
    val t = m.leagueName.lowercase()
    return when {
        m.leagueId == 4668L || "saudi" in t || "roshn" in t -> Color(0xFF0E7A3E) // روشن أخضر
        m.leagueId == 4328L || "premier" in t -> Color(0xFF3D195B) // الإنجليزي بنفسجي
        m.leagueId == 4480L || "champions" in t -> Color(0xFF0A1E5E) // الأبطال أزرق ليلي
        m.leagueId == 4335L || "la liga" in t || "laliga" in t -> Color(0xFFB33A12) // الإسباني برتقالي
        m.leagueId == 4332L || "serie a" in t -> Color(0xFF075E8C) // الإيطالي أزرق سماوي
        m.leagueId == 4331L || "bundesliga" in t -> Color(0xFF9E1B1B) // الألماني أحمر
        m.leagueId == 4334L || "ligue" in t -> Color(0xFF16296B) // الفرنسي كحلي
        m.leagueId == 4481L || "europa" in t -> Color(0xFF8A3B10)
        m.leagueId == 4429L || "world cup" in t -> Color(0xFF6E5510) // كأس العالم ذهبي داكن
        m.leagueId == 4490L || "euro" in t -> Color(0xFF1D4E9E) // اليورو
        m.leagueId == 4499L || "copa" in t -> Color(0xFF046A4A)
        else -> Color(0xFF26262B)
    }
}

/** Known club colours, for summit gradients only. Unknown club = no gradient. */
private fun teamSolid(name: String): Color? {
    val t = name.lowercase().replace(' ', '-')
    return when {
        "al-ittihad" in t -> Color(0xFF8A6D00)
        "al-ahli" in t -> Color(0xFF0B6B3A)
        "al-hilal" in t -> Color(0xFF123E8C)
        "al-nassr" in t -> Color(0xFF8A6D00)
        "al-shabab" in t -> Color(0xFF333333)
        "real madrid" in t -> Color(0xFF4A4A52)
        "barcelona" in t -> Color(0xFF6E1230)
        "liverpool" in t -> Color(0xFF8C1620)
        "manchester united" in t -> Color(0xFF8C1620)
        "manchester city" in t -> Color(0xFF2A6FA1)
        "arsenal" in t -> Color(0xFF9E1B1B)
        "chelsea" in t -> Color(0xFF123E8C)
        "bayern" in t -> Color(0xFF9E1B1B)
        "paris" in t -> Color(0xFF16296B)
        "inter" in t -> Color(0xFF123E8C)
        "milan" in t -> Color(0xFF7A1620)
        "juventus" in t -> Color(0xFF26262B)
        "atlético" in t || "atletico" in t -> Color(0xFF9E1B1B)
        "dortmund" in t -> Color(0xFF8A6D00)
        else -> null
    }
}

private val DERBIES = listOf(
    "al-ittihad" to "al-ahli", "al-hilal" to "al-nassr", "al-hilal" to "al-ittihad",
    "al-nassr" to "al-ahli", "real madrid" to "barcelona",
    "manchester united" to "liverpool", "manchester city" to "manchester united",
    "arsenal" to "chelsea", "inter" to "milan", "bayern" to "dortmund",
    "atlético" to "real madrid", "atletico" to "real madrid",
)

internal fun isDerby(m: Football.Match): Boolean {
    val h = m.home.lowercase().replace(' ', '-'); val a = m.away.lowercase().replace(' ', '-')
    return DERBIES.any { (x, y) -> (x in h && y in a) || (y in h && x in a) }
}

/** Summit = derby, both in the top four, or a late knockout round. */
internal fun isSummit(
    m: Football.Match,
    stats: Pair<Football.TableRow?, Football.TableRow?>?,
): Boolean {
    if (isDerby(m)) return true
    val r = m.round.lowercase()
    if ("final" in r || "semi" in r || "quarter" in r) return true
    val hr = stats?.first?.rank ?: 99
    val ar = stats?.second?.rank ?: 99
    return hr <= 4 && ar <= 4
}

@Composable
internal fun HeroMatchCard(
    m: Football.Match,
    nowMs: Long,
    channel: Pair<Live.Channel, Live.Programme>?,
    stats: Pair<Football.TableRow?, Football.TableRow?>?,
    allMatches: List<Football.Match>,
    onClick: () -> Unit,
) {
    val tv = LocalIsTv.current
    val live = m.isLive(nowMs)
    val summit = isSummit(m, stats)
    val solid = leagueSolid(m)
    val homeCol = teamSolid(m.home)
    val awayCol = teamSolid(m.away)
    // Live events, progressive: the card paints from cache first; the server
    // detail is cached 5 minutes upstream, so this stays inside the quota.
    var events by remember(m.id) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(m.id, live) {
        if (live) events = runCatching { Football.detail(m).events }.getOrDefault(emptyList())
    }
    // Head-to-head from fixtures already on the device — no extra request.
    val h2h = remember(m.id, allMatches) {
        allMatches.filter {
            it.finished && it.id != m.id && it.homeScore != null && it.awayScore != null &&
                ((it.home == m.home && it.away == m.away) || (it.home == m.away && it.away == m.home))
        }.sortedByDescending { it.start }.take(8)
    }
    val bg = if (summit && homeCol != null && awayCol != null) {
        Modifier.background(Brush.horizontalGradient(listOf(homeCol, awayCol)), RoundedCornerShape(24.dp))
    } else {
        Modifier.background(solid, RoundedCornerShape(24.dp))
    }
    Focusable(onClick, shape = RoundedCornerShape(24.dp), lift = if (tv) 1f else 1.015f) { focused ->
        Column(
            Modifier.fillMaxWidth().then(bg)
                .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color.White.copy(alpha = 0.18f), RoundedCornerShape(24.dp))
                .padding(horizontal = if (tv) 24.dp else 18.dp, vertical = if (tv) 16.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (tv) 8.dp else 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    Football.leagueLabel(m.leagueId, m.leagueName) +
                        Football.arabicRound(m.round).let { if (it.isNotBlank()) " · $it" else "" },
                    color = Color.White, style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, modifier = Modifier.weight(1f),
                )
                if (summit) Text(
                    if (isDerby(m)) "ديربي" else "قمة",
                    color = Color.Black, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.background(Color.White, RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
                when {
                    live -> Text(
                        if (m.minute >= 0) "مباشر · الدقيقة ⁦${m.minute}⁩′" else "مباشر الحين",
                        color = Color.White, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.background(Sport.Red, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                    m.finished -> Text("انتهت", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
                    else -> Text(
                        "${dayLabel(m.start)} · ⁦${clock(m.start)}⁩",
                        color = Color.White, style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TeamColumn(
                    m.home, m.homeBadge, if (tv) 64.dp else 64.dp, Color.White,
                    if (tv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                    Modifier.weight(1f),
                )
                Text(
                    if (m.homeScore != null && m.awayScore != null) Football.scoreText(m.homeScore, m.awayScore)
                    else "⁦${clock(m.start)}⁩",
                    color = Color.White,
                    style = if (tv) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineLarge,
                    maxLines = 1, modifier = Modifier.padding(top = if (tv) 12.dp else 12.dp),
                )
                TeamColumn(
                    m.away, m.awayBadge, if (tv) 64.dp else 64.dp, Color.White,
                    if (tv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                    Modifier.weight(1f),
                )
            }
            val meta = listOfNotNull(
                m.venue.takeIf { it.isNotBlank() }?.let { Football.arabicVenue(it) },
                channel?.first?.name,
                channel?.second?.commentator?.let { "المعلق: $it" },
            )
            if (meta.isNotEmpty()) Text(
                meta.joinToString(" · "),
                color = Color.White.copy(alpha = 0.88f),
                style = MaterialTheme.typography.bodyMedium, maxLines = 2,
            )
            MatchAlertButton(m, nowMs, light = true)
            if (stats != null && (stats.first != null || stats.second != null)) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    listOf(m.home to stats.first, m.away to stats.second).forEach { (team, r) ->
                        Row(
                            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                Football.shortTeam(team), color = Color.White,
                                style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            if (r == null) Text("—", color = Color.White.copy(alpha = 0.7f))
                            else {
                                Text(
                                    "المركز ⁦${r.rank}⁩ · ⁦${r.points}⁩ نقطة",
                                    color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                )
                                FormDots(r.form)
                            }
                        }
                    }
                    val hf = stats.first?.goalsFor ?: -1
                    val af = stats.second?.goalsFor ?: -1
                    val ha = stats.first?.goalsAgainst ?: -1
                    val aa = stats.second?.goalsAgainst ?: -1
                    if (hf >= 0 && af >= 0) HeroBar("قوة الهجوم · سجل", hf, af)
                    if (ha >= 0 && aa >= 0) HeroBar("صلابة الدفاع · استقبل", ha, aa, lowerBetter = true)
                    if (h2h.isNotEmpty()) {
                        var hw = 0; var aw = 0; var dr = 0
                        h2h.forEach { g ->
                            val hs = g.homeScore!!; val aws = g.awayScore!!
                            when {
                                hs == aws -> dr++
                                (g.home == m.home) == (hs > aws) -> hw++
                                else -> aw++
                            }
                        }
                        Text(
                            "آخر ⁦${h2h.size}⁩ مواجهات: فاز ${Football.arabicTeam(m.home).ifBlank { m.home }} ⁦$hw⁩ · تعادل ⁦$dr⁩ · فاز ${Football.arabicTeam(m.away).ifBlank { m.away }} ⁦$aw⁩",
                            color = Color.White.copy(alpha = 0.92f),
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                        )
                    }
                }
            }
            if (live && events.isNotEmpty()) {
                events.forEach { e ->
                    Text(e, color = Color.White.copy(alpha = 0.92f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun HeroBar(label: String, home: Int, away: Int, lowerBetter: Boolean = false) {
    val total = (home + away).coerceAtLeast(1).toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("⁦$home⁩", color = Color.White, style = MaterialTheme.typography.titleSmall)
            Text(label, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
            Text("⁦$away⁩", color = Color.White, style = MaterialTheme.typography.titleSmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // For defence, conceding less is the longer bar.
            val hShare = if (lowerBetter) (away / total) else (home / total)
            val aShare = if (lowerBetter) (home / total) else (away / total)
            Box(
                Modifier.weight(hShare.coerceAtLeast(0.04f)).height(7.dp)
                    .background(Color.White, RoundedCornerShape(50)),
            )
            Box(
                Modifier.weight(aShare.coerceAtLeast(0.04f)).height(7.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(50)),
            )
        }
    }
}

/** "Al-Ittihad" and "Al Ittihad FC" are the same key. */
internal fun teamKey(name: String): String =
    name.lowercase().replace(Regex("[^a-z0-9]"), "")
        .removeSuffix("fc").removeSuffix("cf").removeSuffix("sc")


/** Whole local days between a kickoff and today (negative = past). */
private var cachedMidnightDay = Long.MIN_VALUE
private var cachedMidnight = 0L

internal fun dayOffsetOf(start: Long, now: Long): Int {
    // Calendar construction per match per filter was pure waste on TV;
    // midnight changes once a day.
    val dayKey = now / 86_400_000L
    if (dayKey != cachedMidnightDay) {
        cachedMidnightDay = dayKey
        cachedMidnight = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    return Math.floorDiv(start - cachedMidnight, 86_400_000L).toInt()
}

private fun dayStripLabel(offset: Int): Pair<String, String> {
    val c = java.util.Calendar.getInstance(); c.add(java.util.Calendar.DAY_OF_YEAR, offset)
    val name = when (offset) {
        -1 -> "أمس"; 0 -> "اليوم"; 1 -> "غداً"
        else -> SimpleDateFormat("EEEE", Locale("ar")).format(c.time)
    }
    val date = SimpleDateFormat("d MMMM", Locale("ar")).format(c.time)
    return name to date
}

/**
 * Reference-spirit day strip in 5broz's own Arabic identity: a Live pill,
 * then yesterday → a week ahead, one quiet selected surface, one accent.
 */
@Composable
private fun DayStrip(
    dayOffset: Int, liveOnly: Boolean, liveCount: Int,
    entryFocus: FocusRequester,
    onLive: () -> Unit, onDay: (Int) -> Unit,
) {
    val tv = LocalIsTv.current
    val state = rememberLazyListState()
    LaunchedEffect(dayOffset, liveOnly) {
        // Keep the selected day in view without fighting the user's scroll.
        val target = (dayOffset + 3).coerceIn(0, 10)
        runCatching { if (tv) state.scrollToItem(target) else state.animateScrollToItem(target) }
    }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, top = 6.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "live") {
            Focusable(onLive, shape = RoundedCornerShape(50), lift = 1f, focusRequester = entryFocus) { focused ->
                Row(
                    Modifier.height(52.dp)
                        .background(
                            when { focused -> Sport.Pink; liveOnly -> Color(0xFFF5F5F2); else -> Color(0xFF1C1C20) },
                            RoundedCornerShape(50),
                        )
                        .border(1.dp, if (liveOnly) Color.Transparent else Color(0xFF2B2B30), RoundedCornerShape(50))
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(Modifier.size(8.dp).background(Sport.Red, CircleShape))
                    Text(
                        "مباشر" + if (liveCount > 0) " ⁦$liveCount⁩" else "",
                        color = if (focused || liveOnly) Color.Black else Sport.InkText,
                        style = MaterialTheme.typography.titleSmall, maxLines = 1,
                    )
                }
            }
        }
        items((-2..7).toList(), key = { it }) { offset ->
            val (name, date) = remember(offset) { dayStripLabel(offset) }
            val on = !liveOnly && offset == dayOffset
            Focusable({ onDay(offset) }, shape = RoundedCornerShape(16.dp), lift = 1f) { focused ->
                Column(
                    Modifier.height(52.dp).widthIn(min = 72.dp)
                        .background(
                            when { focused -> Sport.Pink; on -> Color(0xFF26262B); else -> Color.Transparent },
                            RoundedCornerShape(16.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        name, maxLines = 1,
                        color = when { focused -> Color.Black; on -> Sport.InkText; else -> Sport.InkMuted },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        date, maxLines = 1,
                        color = when { focused -> Color.Black; on -> Sport.InkMuted; else -> Sport.InkMuted.copy(alpha = 0.75f) },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

/** Calm reference-style row: badge + name, quiet centre, badge + name. */
@Composable
private fun MatchRow(
    m: Football.Match, nowMs: Long,
    channel: Pair<Live.Channel, Live.Programme>?,
    onClick: () -> Unit,
) {
    val tv = LocalIsTv.current
    val live = m.isLive(nowMs)
    // Regex/date-format work once per match, never per recomposition/frame.
    val homeName = remember(m.home) { Football.shortTeam(m.home) }
    val awayName = remember(m.away) { Football.shortTeam(m.away) }
    val centre = remember(m.id, m.homeScore, m.awayScore, m.start) {
        if (m.homeScore != null && m.awayScore != null) Football.scoreText(m.homeScore, m.awayScore)
        else "⁦${clock(m.start)}⁩"
    }
    val sub = remember(m.id, live, m.minute, m.finished, m.round) {
        when {
            live -> if (m.minute >= 0) "الدقيقة ⁦${m.minute}⁩′" else "مباشر"
            m.finished -> "انتهت"
            else -> Football.arabicRound(m.round)
        }
    }
    Focusable(onClick, shape = RoundedCornerShape(18.dp), lift = if (tv) 1f else 1.01f) { focused ->
        Column(
            Modifier.fillMaxWidth()
                .background(Color(0xFF141416), RoundedCornerShape(18.dp))
                .border(if (focused) 2.dp else 1.dp, if (focused) Sport.Pink else Color(0xFF232328), RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Badge(m.homeBadge, 30.dp)
                Text(
                    homeName, color = Sport.InkText,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(min = 74.dp)) {
                    Text(
                        centre,
                        color = if (live) Sport.Red else Sport.InkText,
                        style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    )
                    Text(
                        sub,
                        color = if (live) Sport.Red else Sport.InkMuted,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    )
                }
                Text(
                    awayName, color = Sport.InkText,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
                Badge(m.awayBadge, 30.dp)
            }
            if (channel != null && !m.finished) {
                Text(
                    channel.first.name + (channel.second.commentator?.let { " · المعلق: $it" } ?: ""),
                    color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DayMatchList(
    matches: List<Football.Match>, nowMs: Long, bottom: Dp,
    loading: Boolean, liveOnly: Boolean,
    favouriteTeams: Set<String>, followedLeagues: List<Long>,
    channelFor: (Football.Match) -> Pair<Live.Channel, Live.Programme>?,
    channelKey: Any?,
    onMatch: (Football.Match) -> Unit,
    onFavourites: () -> Unit,
) {
    val tv = LocalIsTv.current
    // Channel matching only where it can matter (live / near kickoff), off
    // the main thread: a full day must never freeze browsing.
    val channelsByMatch by produceState<Map<Long, Pair<Live.Channel, Live.Programme>?>>(
        emptyMap(), matches, channelKey,
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            matches.filter { it.isLive(nowMs) || it.start in nowMs - 3_600_000L..nowMs + 12 * 3_600_000L }
                .associate { it.id to channelFor(it) }
        }
    }
    if (matches.isEmpty()) {
        if (loading) {
            LazyColumn(
                contentPadding = PaddingValues(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, top = 8.dp, bottom = bottom + 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Skeleton(Modifier.size(40.dp), CircleShape, animated = !tv)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Skeleton(Modifier.width(150.dp).height(16.dp), RoundedCornerShape(6.dp), animated = !tv)
                            Skeleton(Modifier.width(90.dp).height(12.dp), RoundedCornerShape(6.dp), animated = !tv)
                        }
                    }
                }
                items(6) { Skeleton(Modifier.fillMaxWidth().height(64.dp), RoundedCornerShape(18.dp), animated = !tv) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Ic(Icons.Ball, 40.dp, Sport.InkMuted)
                VSpace(12.dp)
                Text(
                    if (liveOnly) "ما فيه مباراة شغالة الحين." else "ما فيه مباريات بهاليوم من دورياتنا.",
                    color = Sport.InkText, textAlign = TextAlign.Center,
                )
                if (liveOnly) {
                    VSpace(8.dp)
                    Text("جرّب «اليوم» من شريط الأيام فوق.", color = Sport.InkMuted, textAlign = TextAlign.Center)
                }
            }
        }
        return
    }
    // Grouping/sorting once per data change, not on every recomposition
    // (clock tick, guide emit, focus-driven parent updates).
    val (favourites, grouped) = remember(matches, favouriteTeams, followedLeagues) {
        val fav = matches.filter {
            it.home.lowercase() in favouriteTeams || it.away.lowercase() in favouriteTeams
        }
        val rest = matches.filter { it !in fav }
        val leagueOrder = (followedLeagues + Football.catalogue.map { it.id }).distinct()
        val grp = rest.groupBy { it.leagueId }.entries
            .sortedWith(compareBy({ leagueOrder.indexOf(it.key).let { i -> if (i < 0) 99 else i } }, { it.value.first().start }))
            .map { it.key to it.value.sortedBy { m -> m.start } }
        fav to grp
    }
    LazyVerticalGrid(
        columns = if (tv) GridCells.Adaptive(430.dp) else GridCells.Fixed(1),
        contentPadding = PaddingValues(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, top = 4.dp, bottom = bottom + 24.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (favourites.isNotEmpty()) {
            item(key = "fav-head", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("★", color = Sport.Pink, style = MaterialTheme.typography.titleMedium)
                    Text("مفضلتي", color = Sport.InkText, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Focusable(onFavourites, shape = RoundedCornerShape(50), lift = 1f, ring = false) { focused ->
                        Text(
                            "عدّلها", color = if (focused) Color.Black else Sport.Pink,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.background(if (focused) Sport.Pink else Color.Transparent, RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            gridItems(favourites, key = { "fav-${it.id}" }, contentType = { "match" }) { m ->
                MatchRow(m, nowMs, channelsByMatch[m.id]) { onMatch(m) }
            }
        }
        grouped.forEach { (leagueId, leagueMatches) ->
            item(key = "league-$leagueId", span = { GridItemSpan(maxLineSpan) }) {
                val first = leagueMatches.first()
                val cat = Football.catalogue.firstOrNull { it.id == leagueId }
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Badge(first.leagueBadge ?: cat?.badge, 40.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            cat?.label ?: Football.leagueLabel(first.leagueId, first.leagueName),
                            color = Sport.InkText, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        )
                        val country = cat?.country?.ifBlank { first.country } ?: first.country
                        if (country.isNotBlank()) {
                            Text(country, color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                    Text("⁦${leagueMatches.size}⁩", color = Sport.InkMuted, style = MaterialTheme.typography.labelLarge)
                }
            }
            gridItems(leagueMatches, key = { it.id }, contentType = { "match" }) { m ->
                MatchRow(m, nowMs, channelsByMatch[m.id]) { onMatch(m) }
            }
        }
    }
}

/** «+ مفضلتي»: teams and leagues with badges, one calm page. */
@Composable
private fun FavouritesView(
    leagues: List<Football.League>, teams: List<Football.Team>, bottom: Dp,
    leagueBadges: Map<Long, String>,
    onLeague: (Football.League) -> Unit,
    onTeam: (Football.Team) -> Unit,
    onSearch: (String) -> Unit,
) {
    val tv = LocalIsTv.current
    LazyColumn(
        contentPadding = PaddingValues(start = if (tv) 28.dp else 18.dp, end = if (tv) 48.dp else 18.dp, bottom = bottom + 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("مفضلتي", color = Sport.InkText, style = MaterialTheme.typography.titleLarge)
                Text(
                    "اختر فرقك ودورياتك. مباريات فرقك تطلع أول شيء كل يوم، ويصلك تنبيه قبل مباراتها بـ15 دقيقة وأهدافها فقط.",
                    color = Sport.InkMuted, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (teams.isNotEmpty()) {
            item { SectionTitle("فرقي المفضلة ★") }
            items(teams, key = { "t-${it.id}" }) { t ->
                FollowRow(
                    t.label, t.name, t.badge, following = true,
                    followingLabel = "مفضل ✓ · اضغط للإزالة",
                ) { onTeam(t) }
            }
        }
        item { SectionTitle("أضف فريقاً · ابحث باسمه") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("الهلال", "النصر", "الاتحاد", "الأهلي", "الشباب", "القادسية", "ريال مدريد", "برشلونة", "مانشستر سيتي", "ليفربول", "أرسنال", "بايرن ميونخ")) { name ->
                    Focusable({ onSearch(name) }, shape = RoundedCornerShape(50), lift = 1.02f) {
                        Text(
                            name, maxLines = 1,
                            modifier = Modifier.background(Color(0xFF1C1C20), RoundedCornerShape(50))
                                .border(1.dp, Color(0xFF2B2B30), RoundedCornerShape(50))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            color = Sport.InkText, style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
        item { SectionTitle("دورياتي وبطولاتي") }
        items(Football.catalogue, key = { "l-${it.id}" }) { l ->
            FollowRow(
                title = l.label, subtitle = l.country,
                badge = leagueBadges[l.id] ?: l.badge,
                following = leagues.any { it.id == l.id },
                followLabel = "فضّلها ★", followingLabel = "مفضلة ✓",
            ) { onLeague(l) }
        }
    }
}

@Composable
internal fun MatchList(
    matches: List<Football.Match>,
    nowMs: Long,
    bottom: Dp,
    loading: Boolean,
    channelFor: (Football.Match) -> Pair<Live.Channel, Live.Programme>?,
    onMatch: (Football.Match) -> Unit,
    emptyText: String,
    leagues: List<Football.League> = emptyList(),
    channelKey: Any? = null,
    allMatches: List<Football.Match> = matches,
) {
    val tv = LocalIsTv.current
    // Rank/points/form on each card, from the same table data (cached for hours
    // on the house server, so this does not burn the daily quota per device).
    var tableByTeam by remember(leagues) {
        mutableStateOf<Map<String, Football.TableRow>>(emptyMap())
    }
    // Channel matching scans the whole guide; do it once per list/guide
    // version, never per card per recomposition (weak TVs must stay smooth).
    // Matching runs off the main thread; cards paint immediately and the
    // channel/commentator line fills in when the background pass lands.
    val channelsByMatch by produceState<Map<Long, Pair<Live.Channel, Live.Programme>?>>(
        emptyMap(), matches, channelKey,
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            matches.associate { it.id to channelFor(it) }
        }
    }
    LaunchedEffect(leagues, matches) {
        val out = HashMap<String, Football.TableRow>()
        // Standings name teams "Al Ittihad", fixtures "Al-Ittihad": key both
        // the same way or rank/points/form never reach the cards (hero stats
        // were invisible for exactly this reason).
        val wanted = (leagues + Football.catalogue.filter { c -> matches.any { it.leagueId == c.id } })
            .distinctBy { it.id }.filter { l -> matches.any { it.leagueId == l.id } }.take(6)
        for (l in wanted) {
            runCatching { Football.table(l) }.getOrDefault(emptyList())
                .forEach { out[teamKey(it.team)] = it }
        }
        if (out.isNotEmpty()) tableByTeam = out
    }
    // البطاقة البارزة: tonight's summit first — live, then derby/summit
    // today, then the nearest big match. Ordinary matches stay calm below.
    val hero = remember(matches, tableByTeam, nowMs / 60_000) {
        val window = matches.filter {
            it.isLive(nowMs) || (it.start in nowMs - 3_600_000L..nowMs + 36 * 3_600_000L)
        }
        fun score(m: Football.Match): Int {
            var v = 0
            if (m.isLive(nowMs)) v += 100
            if (isDerby(m)) v += 80
            val st = tableByTeam[teamKey(m.home)] to tableByTeam[teamKey(m.away)]
            if (isSummit(m, st)) v += 40
            if (m.isToday(nowMs)) v += 20
            v -= ((m.start - nowMs).coerceAtLeast(0) / 3_600_000L).toInt().coerceAtMost(36)
            return v
        }
        window.maxByOrNull { score(it) }
            ?: matches.filter { it.start > nowMs }.minByOrNull { it.start }
    }
    if (matches.isEmpty()) {
        if (loading) {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item {
                    Text("نجيب المباريات…", color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall)
                }
                items(6) { Skeleton(Modifier.fillMaxWidth().height(118.dp), RoundedCornerShape(16.dp), animated = !tv) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Ic(Icons.Ball, 40.dp, Sport.InkMuted)
                VSpace(12.dp)
                Text(emptyText, color = Sport.InkText, textAlign = TextAlign.Center)
            }
        }
        return
    }
    LazyVerticalGrid(
        columns = if (tv) GridCells.Adaptive(380.dp) else GridCells.Fixed(1),
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp,
            top = 6.dp, bottom = bottom + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (hero != null) {
            item(key = "hero-${hero.id}", span = { GridItemSpan(maxLineSpan) }) {
                HeroMatchCard(
                    hero, nowMs, channelsByMatch[hero.id],
                    tableByTeam[teamKey(hero.home)] to tableByTeam[teamKey(hero.away)],
                    allMatches,
                ) { onMatch(hero) }
            }
        }
        val grouped = matches.filter { it.id != hero?.id }.groupBy { it.leagueId }
        grouped.forEach { (leagueId, leagueMatches) ->
            item(key = "league-$leagueId", span = { GridItemSpan(maxLineSpan) }) {
                val first = leagueMatches.first()
                val cat = Football.catalogue.firstOrNull { it.id == leagueId }
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(34.dp).background(leagueAccent(first).copy(alpha = 0.22f), CircleShape)
                            .border(1.dp, leagueAccent(first), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Ic(Icons.Ball, 18.dp, leagueAccent(first)) }
                    Column(Modifier.weight(1f)) {
                        Text(cat?.label ?: Football.leagueLabel(first.leagueId, first.leagueName), color = Sport.InkText, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        if (!cat?.country.isNullOrBlank()) {
                            Text(cat!!.country, color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                    Text("⁦${leagueMatches.size}⁩ مباراة", color = Sport.Pink, style = MaterialTheme.typography.labelLarge)
                }
            }
            gridItems(leagueMatches, key = { it.id }) { m ->
                FootballMatchCard(m, nowMs, channelsByMatch[m.id], tableByTeam[teamKey(m.home)] to tableByTeam[teamKey(m.away)]) { onMatch(m) }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                if (Football.serverLive)
                    "النتائج والجداول من مفتاح العائلة في API-Football عبر خادمنا، والقناة والمعلق من دليل اشتراكك متى ذكرهما."
                else
                    "بيانات المباريات من TheSportsDB، والقناة والمعلق من دليل اشتراكك متى ذكرهما.",
                color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }
}


/** Shirt colour from the data (API-Football hex), else a known club colour. */
private fun shirtColor(t: Football.TeamLineup, fallback: Color): Color {
    val hex = t.color.trim().removePrefix("#")
    val parsed = hex.toLongOrNull(16)?.let { if (hex.length == 6) Color(0xFF000000 or it) else null }
    return parsed ?: teamSolid(t.team) ?: fallback
}

private fun onShirt(c: Color): Color {
    val lum = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
    return if (lum > 0.62f) Color.Black else Color.White
}

/** (x, y) fractions on the pitch for one team; home defends the bottom goal. */
internal fun pitchSpots(t: Football.TeamLineup, home: Boolean): List<Triple<Football.PlayerLine, Float, Float>> {
    val start = t.start.take(11)
    val gridded = start.mapNotNull { pl ->
        val g = pl.grid.split(":").mapNotNull { it.trim().toIntOrNull() }
        if (g.size == 2) Triple(pl, g[0], g[1]) else null
    }
    val rows: List<List<Football.PlayerLine>>
    val byGrid: Map<Football.PlayerLine, Pair<Int, Int>>
    if (gridded.size >= 8) {
        byGrid = gridded.associate { it.first to (it.second to it.third) }
        rows = gridded.groupBy { it.second }.toSortedMap().values.map { r -> r.sortedBy { it.third }.map { it.first } }
    } else {
        // No grid: lines by position (حارس، دفاع، وسط، هجوم), formation order kept.
        byGrid = emptyMap()
        fun line(vararg keys: String) = start.filter { pl ->
            pl.pos.trim().lowercase() in keys
        }
        val gk = line("g", "goalkeeper")
        val df = line("d", "defender")
        val mf = line("m", "midfielder")
        val fw = line("f", "forward", "attacker", "striker")
        val rest = start.filter { it !in gk && it !in df && it !in mf && it !in fw }
        rows = listOf(gk, df, mf + rest, fw).filter { it.isNotEmpty() }
    }
    val maxRow = (rows.size - 1).coerceAtLeast(1)
    return rows.flatMapIndexed { ri, row ->
        row.mapIndexed { ci, pl ->
            val col = byGrid[pl]?.second ?: (ci + 1)
            val cols = row.size
            var x = col.toFloat() / (cols + 1)
            // Grid columns are from the team's own left; mirror the away side
            // so both teams face each other as on TV.
            if (!home) x = 1f - x
            val depth = ri.toFloat() / maxRow // 0 = own goal, 1 = halfway
            val y = if (home) 0.95f - depth * 0.385f else 0.05f + depth * 0.385f
            Triple(pl, x.coerceIn(0.07f, 0.93f), y)
        }
    }
}

/**
 * One pitch, two teams facing each other — home in the bottom half, away in
 * the top, each in its own shirt colour with squad numbers, on drawn pitch
 * lines. Positions from API-Football grid/formation, else position lines.
 */
@Composable
internal fun PitchLineup(m: Football.Match, teams: List<Football.TeamLineup>) {
    val tv = LocalIsTv.current
    fun isHome(t: Football.TeamLineup): Boolean {
        val a = GuideIndex.norm(t.team); val h = GuideIndex.norm(m.home)
        return a.trim() == h.trim() || Football.arabicTeam(t.team) == Football.arabicTeam(m.home) &&
            Football.arabicTeam(m.home).isNotBlank()
    }
    val home = teams.firstOrNull { isHome(it) } ?: teams.getOrNull(0) ?: return
    val away = teams.firstOrNull { it !== home } ?: return
    val homeColor = shirtColor(home, Sport.Pink)
    var awayColor = shirtColor(away, Color(0xFF2A6FA1))
    if (awayColor == homeColor) awayColor = Color.White
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(14.dp).background(homeColor, CircleShape).border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape))
                Text(
                    Football.shortTeam(home.team) + if (home.formation.isNotBlank()) " ⁦${home.formation}⁩" else "",
                    color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    Football.shortTeam(away.team) + if (away.formation.isNotBlank()) " ⁦${away.formation}⁩" else "",
                    color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                )
                Box(Modifier.size(14.dp).background(awayColor, CircleShape).border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape))
            }
        }
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(if (tv) 460.dp else 580.dp)
                .background(Color(0xFF0C4A2E), RoundedCornerShape(18.dp))
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp)),
        ) {
            val w = maxWidth; val h = maxHeight
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val line = Color.White.copy(alpha = 0.55f)
                val sw = 2f
                val inset = size.width * 0.035f
                drawRect(line, androidx.compose.ui.geometry.Offset(inset, inset),
                    androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
                drawLine(line, androidx.compose.ui.geometry.Offset(inset, size.height / 2),
                    androidx.compose.ui.geometry.Offset(size.width - inset, size.height / 2), sw)
                drawCircle(line, size.width * 0.13f, center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
                drawCircle(line, 4f, center)
                // Penalty + six-yard boxes, both ends
                for (top in listOf(true, false)) {
                    val boxH = size.height * 0.13f; val boxW = size.width * 0.56f
                    val y0 = if (top) inset else size.height - inset - boxH
                    drawRect(line, androidx.compose.ui.geometry.Offset((size.width - boxW) / 2, y0),
                        androidx.compose.ui.geometry.Size(boxW, boxH),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
                    val sixH = size.height * 0.05f; val sixW = size.width * 0.26f
                    val y1 = if (top) inset else size.height - inset - sixH
                    drawRect(line, androidx.compose.ui.geometry.Offset((size.width - sixW) / 2, y1),
                        androidx.compose.ui.geometry.Size(sixW, sixH),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
                    val spotY = if (top) inset + size.height * 0.095f else size.height - inset - size.height * 0.095f
                    drawCircle(line, 4f, androidx.compose.ui.geometry.Offset(size.width / 2, spotY))
                }
            }
            listOf(home to true, away to false).forEach { (team, isHomeSide) ->
                val color = if (isHomeSide) homeColor else awayColor
                pitchSpots(team, isHomeSide).forEach { (pl, x, y) ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(if (tv) 68.dp else 76.dp)
                            .offset(x = w * x - if (tv) 34.dp else 38.dp, y = h * y - 24.dp),
                    ) {
                        Box(
                            Modifier.size(34.dp).background(color, CircleShape)
                                .border(2.dp, Color.White, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (pl.number > 0) "⁦${pl.number}⁩" else Football.shortPlayer(pl.name).take(1),
                                color = onShirt(color), style = MaterialTheme.typography.labelLarge, maxLines = 1,
                            )
                        }
                        Text(
                            Football.shortPlayer(pl.name), color = Color.White,
                            style = MaterialTheme.typography.labelSmall, maxLines = 1,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

/**
 * One remote stop inside the match page. The page is a LazyColumn whose stats,
 * events and lineup rows are plain text: with nothing focusable between the
 * tabs at the top and «رجوع» at the very bottom, the remote could not scroll
 * down to them at all (uncomposed items are invisible to focus search). On TV
 * each row is a focus stop with the plain white ring, so ↓ walks the page to
 * the last stat/player and on to «رجوع». Phones keep the plain rows.
 */
@Composable
private fun MatchStop(tv: Boolean, content: @Composable () -> Unit) {
    if (tv) Focusable({}, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), lift = 1f) { content() }
    else content()
}

@Composable
internal fun MatchPage(
    m: Football.Match,
    nowMs: Long,
    channel: Pair<Live.Channel, Live.Programme>?,
    confidence: Int = 100,
    channels: List<Live.Channel> = emptyList(),
    onDismiss: () -> Unit,
    onOpenChannel: (Live.Channel) -> Unit,
    onRemind: (Live.Channel) -> Unit,
) {
    var detail by remember(m.id) { mutableStateOf<Football.MatchDetail?>(null) }
    var pageTab by remember(m.id) { mutableStateOf("overview") }
    var reminded by remember(m.id) { mutableStateOf(false) }
    var picking by remember(m.id) { mutableStateOf(false) }
    var linked by remember(m.id) { mutableStateOf<Live.Channel?>(null) }
    LaunchedEffect(m.id) {
        detail = runCatching { Football.detail(m) }.getOrNull()
    }
    val tv = LocalIsTv.current
    val entryFr = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (tv) entryFr.focusWithRetry() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = !tv),
    ) {
        LazyColumn(
            Modifier.widthIn(max = if (tv) 920.dp else 680.dp)
                .fillMaxWidth(if (tv) 0.94f else 1f).fillMaxHeight(if (tv) 0.94f else 0.92f)
                .background(
                    Brush.verticalGradient(listOf(Color(0xFF17171A), Color(0xFF101012))),
                    RoundedCornerShape(24.dp),
                )
                .border(1.dp, leagueAccent(m).copy(alpha = 0.6f), RoundedCornerShape(24.dp))
                .padding(if (tv) 20.dp else 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        Football.leagueLabel(m.leagueId, m.leagueName),
                        color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                    )
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TeamColumn(m.home, m.homeBadge, 64.dp, Sport.InkText, MaterialTheme.typography.titleMedium, Modifier.weight(1f))
                        Text(
                            if (m.homeScore != null && m.awayScore != null) Football.scoreText(m.homeScore, m.awayScore) else "×",
                            color = Sport.InkText, style = MaterialTheme.typography.displaySmall,
                            maxLines = 1, modifier = Modifier.padding(top = 14.dp),
                        )
                        TeamColumn(m.away, m.awayBadge, 64.dp, Sport.InkText, MaterialTheme.typography.titleMedium, Modifier.weight(1f))
                    }
                    Text(
                        "${dayLabel(m.start)} · الساعة ⁦${clock(m.start)}⁩" +
                            if (m.venue.isNotBlank()) " · ${Football.arabicVenue(m.venue)}" else "",
                        color = Sport.Pink, style = MaterialTheme.typography.bodyMedium,
                    )
                    val shown = linked?.let { it to (channel?.second ?: Live.Programme(it.id, "", "", m.start, m.start + 7200_000L)) } ?: channel
                    if (shown != null) {
                        Text(
                            (if (linked != null || confidence >= 90) "القناة: " else "القناة المرشحة: ") + shown.first.name +
                                (shown.second.commentator?.let { " · المعلق: $it" } ?: "") +
                                if (linked == null && confidence in 55..89) " · ثقة ⁦$confidence%⁩" else "",
                            color = Sport.InkText,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        GoldButton("افتح القناة", { onOpenChannel(shown.first) }, fill = true, focusRequester = entryFr)
                        if (m.start > nowMs) {
                            GoldButton(
                                if (reminded) "التذكير مضبوط ✓" else "ذكّرني قبلها بخمس دقايق",
                                { onRemind(shown.first); reminded = !reminded },
                                filled = false, fill = true,
                            )
                        }
                    } else {
                        Text(
                            "لسا ما ظهرت قناتها في دليل اشتراكك. اخترها بنفسك مرة واحدة ويتذكرها التطبيق لهذه البطولة.",
                            color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (channels.isNotEmpty()) {
                        GoldButton(
                            if (picking) "إخفاء القنوات" else "اختر القناة يدوياً",
                            { picking = !picking }, filled = false, fill = true,
                            focusRequester = if (shown == null) entryFr else null,
                        )
                        if (picking) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(channels.take(40), key = { it.id }) { ch ->
                                    Focusable({
                                        Football.learnChannel(m.leagueId, ch.id)
                                        linked = ch; picking = false
                                    }, shape = RoundedCornerShape(50), lift = 1.04f) {
                                        Text(
                                            ch.name, maxLines = 1,
                                            modifier = Modifier.background(Color(0xFF23232B), RoundedCornerShape(50))
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            color = Sport.InkText, style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(
                        "overview" to "نظرة عامة", "events" to "الأحداث",
                        "stats" to "الإحصائيات", "lineups" to "التشكيلات",
                    ), key = { it.first }) { (id, label) ->
                        val on = pageTab == id
                        Focusable({ pageTab = id }, shape = RoundedCornerShape(50), lift = 1.04f) {
                            Text(
                                label, maxLines = 1,
                                modifier = Modifier
                                    .background(if (on) Sport.Pink else Color(0xFF23232B), RoundedCornerShape(50))
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                color = if (on) Color.Black else Sport.InkText,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
            val d = detail
            if (d == null) {
                item { Skeleton(Modifier.fillMaxWidth().height(90.dp), RoundedCornerShape(14.dp), animated = !tv) }
            } else {
                if ((pageTab == "overview" || pageTab == "events") && d.events.isNotEmpty()) {
                    item { SectionTitle("الأحداث") }
                    items(d.events) { e ->
                      MatchStop(tv) {
                        Row(
                            Modifier.fillMaxWidth()
                                .background(Color(0xFF141A2E), RoundedCornerShape(14.dp))
                                .border(1.dp, Color(0xFF2B2B30), RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(Modifier.size(10.dp).background(Sport.Pink, CircleShape))
                            Text(e, color = Sport.InkText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                      }
                    }
                }
                if ((pageTab == "overview" || pageTab == "stats") && d.stats.isNotEmpty()) {
                    item { SectionTitle("الإحصائيات") }
                    items(d.stats) { (name, value) ->
                        val nums = Regex("[0-9]+(?:\\.[0-9]+)?").findAll(value).map { it.value.toFloat() }.toList()
                        val home = nums.getOrNull(0) ?: 0f
                        val away = nums.getOrNull(1) ?: 0f
                        val total = (home + away).takeIf { it > 0f } ?: 1f
                      MatchStop(tv) {
                        Column(
                            Modifier.fillMaxWidth().background(Color(0xFF1C1C20), RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("⁦${value.substringBefore('–').trim()}⁩", color = Sport.VioletDeep, style = MaterialTheme.typography.titleSmall)
                                Text(name, color = Sport.InkMuted, style = MaterialTheme.typography.bodyMedium)
                                Text("⁦${value.substringAfter('–', "").trim()}⁩", color = Sport.Pink, style = MaterialTheme.typography.titleSmall)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(
                                    Modifier.weight((home / total).coerceAtLeast(0.03f)).height(7.dp)
                                        .background(Sport.VioletDeep, RoundedCornerShape(50)),
                                )
                                Box(
                                    Modifier.weight((away / total).coerceAtLeast(0.03f)).height(7.dp)
                                        .background(Sport.Pink, RoundedCornerShape(50)),
                                )
                            }
                        }
                      }
                    }
                }
                if ((pageTab == "lineups" || (pageTab == "overview" && !tv)) && (d.teams.isNotEmpty() || d.lineup.isNotEmpty())) {
                    item { SectionTitle("التشكيلات") }
                    if (d.teams.size >= 2) {
                        item { MatchStop(tv) { PitchLineup(m, d.teams) } }
                    }
                    if (pageTab == "lineups") {
                        d.teams.forEach { team ->
                            item {
                              MatchStop(tv) {
                                Text(
                                    Football.shortTeam(team.team) +
                                        if (team.formation.isNotBlank()) " · ⁦${team.formation}⁩" else "" +
                                        if (team.coach.isNotBlank()) " · المدرب: ${team.coach}" else "",
                                    color = Sport.Pink, style = MaterialTheme.typography.titleMedium,
                                    modifier = if (tv) Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp) else Modifier,
                                )
                              }
                            }
                            items(team.start) { pl ->
                              MatchStop(tv) {
                                Text(
                                    (if (pl.number > 0) "⁦${pl.number}⁩ · " else "") +
                                        "${Football.arabicPlayer(pl.name)} · ${Football.arabicPos(pl.pos)}",
                                    color = Sport.InkText, style = MaterialTheme.typography.bodyMedium,
                                    modifier = if (tv) Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp) else Modifier,
                                )
                              }
                            }
                            if (team.subs.isNotEmpty()) {
                                item { MatchStop(tv) { Text("البدلاء", color = Sport.InkMuted, style = MaterialTheme.typography.titleSmall, modifier = if (tv) Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp) else Modifier) } }
                                items(team.subs) { pl ->
                                  MatchStop(tv) {
                                    Text(
                                        (if (pl.number > 0) "⁦${pl.number}⁩ · " else "") +
                                            "${Football.arabicPlayer(pl.name)} · ${Football.arabicPos(pl.pos)}",
                                        color = Sport.InkMuted, style = MaterialTheme.typography.bodyMedium,
                                        modifier = if (tv) Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp) else Modifier,
                                    )
                                  }
                                }
                            }
                        }
                        if (d.teams.isEmpty()) items(d.lineup) { p ->
                            MatchStop(tv) {
                                Text(p, color = Sport.InkText, style = MaterialTheme.typography.bodyMedium,
                                    modifier = if (tv) Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp) else Modifier)
                            }
                        }
                    }
                }
                if (d.events.isEmpty() && d.stats.isEmpty() && d.lineup.isEmpty()) {
                    item {
                      MatchStop(tv) {
                        Text(
                            "التشكيلة والإحصائيات والأحداث تظهر هنا متى أعطاها المصدر، عادة قرب المباراة وبعدها.",
                            color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                            modifier = if (tv) Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp) else Modifier,
                        )
                      }
                    }
                } else {
                    if (d.partial) item {
                      MatchStop(tv) {
                        Text(
                            "المصدر الاحتياطي يعطي جزءاً من التشكيلة والإحصائيات، فالمعروض قد لا يكون كاملاً.",
                            color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                            modifier = if (tv) Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp) else Modifier,
                        )
                      }
                    }
                }
            }
            item { GoldButton("رجوع", onDismiss, filled = false, fill = true) }
        }
    }
}

@Composable
private fun FootballSearch(
    query: String,
    leagues: List<Football.League>,
    teams: List<Football.Team>,
    bottom: Dp,
    onLeague: (Football.League) -> Unit,
    onTeam: (Football.Team) -> Unit,
) {
    val tv = LocalIsTv.current
    var foundLeagues by remember(query) { mutableStateOf<List<Football.League>>(emptyList()) }
    var foundTeams by remember(query) { mutableStateOf<List<Football.Team>>(emptyList()) }
    var searching by remember(query) { mutableStateOf(true) }
    LaunchedEffect(query) {
        delay(350)
        searching = true
        foundLeagues = runCatching { Football.searchLeagues(query) }.getOrDefault(emptyList())
        foundTeams = runCatching { Football.searchTeams(query) }.getOrDefault(emptyList())
        searching = false
    }
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (searching) {
            items(4) { Skeleton(Modifier.fillMaxWidth().height(64.dp), RoundedCornerShape(14.dp), animated = !tv) }
        }
        if (foundLeagues.isNotEmpty()) {
            item { SectionTitle("دوريات وبطولات") }
            items(foundLeagues, key = { "l-${it.id}" }) { l ->
                FollowRow(
                    title = l.label, subtitle = l.country, badge = l.badge,
                    following = leagues.any { it.id == l.id },
                ) { onLeague(l) }
            }
        }
        if (foundTeams.isNotEmpty()) {
            item { SectionTitle("أندية") }
            items(foundTeams, key = { "t-${it.id}" }) { t ->
                FollowRow(
                    title = t.label, subtitle = t.name, badge = t.badge,
                    following = teams.any { it.id == t.id },
                    followLabel = "اجعله فريقي المفضل ★",
                    followingLabel = "فريقي المفضل ✓ · اضغط للإزالة",
                ) { onTeam(t) }
            }
        }
        if (!searching && foundLeagues.isEmpty() && foundTeams.isEmpty()) {
            item {
                Text(
                    "ما لقينا شيء بهالاسم. جرّب اسم النادي أو الدوري بالإنجليزية.",
                    color = Sport.InkMuted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun FollowRow(
    title: String,
    subtitle: String,
    badge: String?,
    following: Boolean,
    followLabel: String = "تابع",
    followingLabel: String = "تتابعها ✓",
    onClick: () -> Unit,
) {
    Focusable(onClick, shape = RoundedCornerShape(14.dp), lift = 1.01f) { focused ->
        Row(
            Modifier.fillMaxWidth()
                .background(Color(0xFF141416), RoundedCornerShape(16.dp)).border(1.dp, Color(0xFF2B2B30), RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Badge(badge, 44.dp)
            Column(Modifier.weight(1f)) {
                Text(title, color = Sport.InkText, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (subtitle.isNotBlank() && subtitle != title) {
                    Text(subtitle, color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
            Text(
                if (following) followingLabel else followLabel,
                Modifier.background(
                    if (following) Sport.Pink.copy(alpha = 0.14f) else Color(0xFF1C1C20),
                    RoundedCornerShape(50),
                ).padding(horizontal = 14.dp, vertical = 7.dp),
                color = if (following) Sport.Pink else Sport.InkText,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun LeaguesView(
    leagues: List<Football.League>,
    bottom: Dp,
    onToggle: (Football.League) -> Unit,
    onMove: (Long, Int) -> Unit,
) {
    val tv = LocalIsTv.current
    val now = System.currentTimeMillis()
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Text(
                "دورياتك وبطولاتك بترتيبك. البطولة المستقبلية تتابعها من الحين، ومبارياتها تدخل جدولك عند صدورها.",
                color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
            )
        }
        items(leagues, key = { it.id }) { l ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FollowRow(
                    title = l.label,
                    subtitle = when {
                        l.startsAt > now -> "تبدأ ${dayLabel(l.startsAt)} · بعد ⁦${(l.startsAt - now) / 86_400_000}⁩ يوم"
                        else -> l.country
                    },
                    badge = l.badge, following = true,
                ) { onToggle(l) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallAction("قدّمها") { onMove(l.id, -1) }
                    SmallAction("أخّرها") { onMove(l.id, 1) }
                }
            }
        }
        item { SectionTitle("أضف من الرف") }
        items(Football.catalogue.filter { c -> leagues.none { it.id == c.id } }, key = { "c-${it.id}" }) { l ->
            FollowRow(l.label, l.country, l.badge, following = false) { onToggle(l) }
        }
    }
}

@Composable
private fun TeamsView(
    teams: List<Football.Team>,
    bottom: Dp,
    onToggle: (Football.Team) -> Unit,
    onMove: (Long, Int) -> Unit,
    onSearch: (String) -> Unit,
) {
    val tv = LocalIsTv.current
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("فريقك المفضل", color = Sport.InkText, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (teams.isEmpty())
                        "لسا ما حددت فريقك. اختر من الأندية الشائعة تحت أو ابحث باسم ناديك في خانة البحث فوق، ثم اضغط «اجعله فريقي المفضل ★». بعدها يصلك تنبيه قبل مباراته بـ15 دقيقة وأهدافه فقط."
                    else
                        "هذه فرقك المفضلة. التنبيه قبل مبارياتها بـ15 دقيقة، وأهدافها فقط. اضغط الفريق لإزالته، أو ابحث فوق لإضافة غيره.",
                    color = Sport.InkMuted, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item { SectionTitle("أندية شائعة · اضغط للبحث عنها") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("الهلال", "النصر", "الاتحاد", "الأهلي", "الشباب", "القادسية", "ريال مدريد", "برشلونة", "مانشستر سيتي", "ليفربول", "أرسنال", "بايرن ميونخ")) { name ->
                    Focusable({ onSearch(name) }, shape = RoundedCornerShape(50), lift = 1.03f) {
                        Text(
                            name, maxLines = 1,
                            modifier = Modifier.background(Sport.SurfaceHi, RoundedCornerShape(50))
                                .border(1.dp, Sport.Hairline, RoundedCornerShape(50))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            color = Sport.InkText, style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
        if (teams.isNotEmpty()) item { SectionTitle("فرقي المفضلة ✓") }
        items(teams, key = { it.id }) { t ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FollowRow(
                    t.label, t.name, t.badge, following = true,
                    followingLabel = "فريقي المفضل ✓ · اضغط للإزالة",
                ) { onToggle(t) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallAction("قدّمه") { onMove(t.id, -1) }
                    SmallAction("أخّره") { onMove(t.id, 1) }
                }
            }
        }
    }
}

@Composable
private fun SmallAction(label: String, act: () -> Unit) {
    Focusable(act, shape = RoundedCornerShape(50), lift = 1.03f, ring = false) {
        Text(
            label,
            Modifier.background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            color = Sport.InkText, style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun LeaguePicker(
    leagues: List<Football.League>,
    selected: Football.League?,
    onPick: (Football.League) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(leagues, key = { it.id }) { l ->
            val on = l.id == selected?.id
            Focusable({ onPick(l) }, shape = RoundedCornerShape(50), lift = 1.03f) {
                Text(
                    l.label, maxLines = 1,
                    modifier = Modifier.background(if (on) Sport.Pink else Color(0xFF1E1E22), RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    color = if (on) Color.Black else Sport.InkText,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun TableView(leagues: List<Football.League>, bottom: Dp) {
    val tv = LocalIsTv.current
    var league by remember(leagues) { mutableStateOf(leagues.firstOrNull()) }
    var rows by remember(league) { mutableStateOf<List<Football.TableRow>>(emptyList()) }
    var loading by remember(league) { mutableStateOf(true) }
    LaunchedEffect(league) {
        val l = league ?: return@LaunchedEffect
        loading = true
        rows = runCatching { Football.table(l) }.getOrDefault(emptyList())
        loading = false
    }
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item { LeaguePicker(leagues, league) { league = it } }
        if (loading) {
            items(6) { Skeleton(Modifier.fillMaxWidth().height(52.dp), RoundedCornerShape(12.dp), animated = !tv) }
        } else if (rows.isEmpty()) {
            item {
                Text(
                    "الترتيب ما وصل من المصدر لهالدوري الحين.",
                    color = Sport.InkMuted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
                )
            }
        } else {
            items(rows, key = { it.rank }) { r ->
                val zone = when {
                    r.rank == 1 -> Color(0xFFF2C46B)
                    r.rank <= 4 -> Color(0xFF3E7BFA)
                    r.rank > rows.size - 3 && rows.size >= 10 -> Color(0xFFE5484D)
                    else -> Sport.InkMuted
                }
                Focusable({}, shape = RoundedCornerShape(12.dp), lift = 1.01f) { focused ->
                Row(
                    Modifier.fillMaxWidth()
                        .background(
                            Brush.linearGradient(listOf(if (focused) Sport.SurfaceHi else Sport.Surface, if (focused) Sport.SurfaceHi else Sport.Surface)),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(30.dp).background(zone.copy(alpha = 0.2f), CircleShape)
                            .border(1.dp, zone.copy(alpha = 0.7f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("⁦${r.rank}⁩", color = zone, style = MaterialTheme.typography.titleSmall)
                    }
                    Badge(r.badge, 42.dp)
                    Text(
                        Football.arabicTeam(r.team).ifBlank { r.team },
                        color = Sport.InkText, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, modifier = Modifier.weight(1f),
                    )
                    Text(
                        "لعب ⁦${r.played}⁩ · فاز ⁦${r.won}⁩ · تعادل ⁦${r.drawn}⁩ · خسر ⁦${r.lost}⁩ · فارق ⁦${if (r.goalDiff > 0) "+" else ""}${r.goalDiff}⁩",
                        color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                    )
                    FormDots(r.form)
                    Text("⁦${r.points}⁩ نقطة", color = Sport.InkText, style = MaterialTheme.typography.titleSmall)
                }
                }
            }
            item {
                Text(
                    if (Football.serverLive) "الترتيب كامل من API-Football ويتحدث كل ساعات."
                        else "المصدر الاحتياطي يعطي أول صفوف الترتيب فقط، فالمعروض قد لا يكون الجدول كاملاً.",
                    color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun ScorersView(leagues: List<Football.League>, bottom: Dp) {
    val tv = LocalIsTv.current
    var league by remember(leagues) { mutableStateOf(leagues.firstOrNull()) }
    var rows by remember(league) { mutableStateOf<List<Football.Scorer>>(emptyList()) }
    var loading by remember(league) { mutableStateOf(true) }
    LaunchedEffect(league) {
        val l = league ?: return@LaunchedEffect
        loading = true
        rows = runCatching { Football.scorers(l) }.getOrDefault(emptyList())
        loading = false
    }
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 28.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item { LeaguePicker(leagues, league) { league = it } }
        if (loading) {
            items(6) { Skeleton(Modifier.fillMaxWidth().height(52.dp), RoundedCornerShape(12.dp), animated = !tv) }
        } else if (rows.isEmpty()) {
            item {
                Text(
                    "هدافو هالدوري ما وصلوا من المصدر الحين.",
                    color = Sport.InkMuted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
                )
            }
        } else {
            items(rows.size) { i ->
                val s = rows[i]
                val medal = when (i) {
                    0 -> Color(0xFFF2C46B); 1 -> Color(0xFFC0C8D4); 2 -> Color(0xFFD08A4E)
                    else -> Sport.InkMuted
                }
                Focusable({}, shape = RoundedCornerShape(12.dp), lift = 1.01f) { focused ->
                Row(
                    Modifier.fillMaxWidth()
                        .background(
                            Brush.linearGradient(listOf(if (focused) Sport.SurfaceHi else Sport.Surface, if (focused) Sport.SurfaceHi else Sport.Surface)),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(30.dp).background(medal.copy(alpha = 0.2f), CircleShape)
                            .border(1.dp, medal.copy(alpha = 0.7f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("⁦${i + 1}⁩", color = medal, style = MaterialTheme.typography.titleSmall)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(s.player, color = Sport.InkText, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        Text(
                            Football.arabicTeam(s.team).ifBlank { s.team },
                            color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        )
                    }
                    Text("⁦${s.goals}⁩ هدف", color = medal, style = MaterialTheme.typography.titleMedium)
                }
                }
            }
            item {
                Text(
                    if (Football.serverLive) "قائمة الهدافين الرسمية من API-Football."
                        else "الهدافون محسوبون من تفاصيل أهداف المباريات القريبة في المصدر الاحتياطي، فالقائمة تقريبية لا رسمية كاملة.",
                    color = Sport.InkMuted, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}
