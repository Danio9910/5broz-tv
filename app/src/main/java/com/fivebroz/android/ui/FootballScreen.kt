package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.fivebroz.android.data.Football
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
@Composable
fun FootballScreen(bottom: Dp = 0.dp, onGoLive: () -> Unit) {
    val tv = LocalIsTv.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    remember { Football.init(ctx); Live.init(ctx); true }

    var leagues by remember { mutableStateOf(Football.followedLeagues()) }
    var teams by remember { mutableStateOf(Football.followedTeams()) }
    var matches by remember { mutableStateOf(Football.cachedMatches()) }
    var loading by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf("mine") }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Football.Match?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tick by remember { mutableIntStateOf(0) }

    // the IPTV guide, for channel + commentator on each match
    var lineup by remember { mutableStateOf(Live.cached()) }
    var guide by remember { mutableStateOf(Live.cachedGuide()) }

    LaunchedEffect(Unit) {
        while (true) { delay(30_000); nowMs = System.currentTimeMillis() }
    }
    // Goal alerts for followed clubs while this section is open: poll the
    // house server's live scores every two minutes (its cache window), so
    // the family's daily quota is shared, not burned per device. Background
    // alerts with the app closed would need a push server — not claimed here.
    var seenScores by remember { mutableStateOf<Map<Long, Pair<Int, Int>>>(emptyMap()) }
    LaunchedEffect(leagues, teams) {
        while (true) {
            delay(120_000)
            val live = runCatching { Football.liveScores(leagues) }.getOrDefault(emptyList())
            val teamNames = teams.map { it.name.lowercase() }.toSet()
            for (m in live) {
                val hs = m.homeScore ?: continue
                val aw = m.awayScore ?: continue
                val prev = seenScores[m.id]
                val mine = m.home.lowercase() in teamNames || m.away.lowercase() in teamNames
                if (mine && prev != null && (hs > prev.first || aw > prev.second)) {
                    notifyGoal(ctx, m)
                }
                seenScores = seenScores + (m.id to (hs to aw))
            }
            if (live.isNotEmpty()) {
                val byId = matches.associateBy { it.id }.toMutableMap()
                live.forEach { byId[it.id] = it }
                matches = byId.values.sortedByDescending { it.isLive() }
            }
        }
    }
    LaunchedEffect(leagues, teams, tick) {
        loading = true
        runCatching { Football.matches(leagues, teams) { matches = it } }
        loading = false
    }
    LaunchedEffect(tick) {
        runCatching { Live.lineup() }.onSuccess { lineup = it }
        val l = lineup ?: return@LaunchedEffect
        val catName = l.categories.associate { it.id to it.name }
        val sports = l.channels.filter { Live.isSportsChannel(it, catName[it.category]) }
            .distinctBy { it.name.lowercase() }.take(48)
        runCatching { Live.guideStreaming(sports) { guide = it } }
    }

    fun channelFor(m: Football.Match): Pair<Live.Channel, Live.Programme>? {
        val l = lineup ?: return null
        val g = guide ?: return null
        val names = listOf(m.home, m.away, Football.arabicTeam(m.home), Football.arabicTeam(m.away))
            .filter { it.isNotBlank() }.map { it.lowercase() }
        var best: Pair<Live.Channel, Live.Programme>? = null
        for (ch in l.channels) {
            for (p in g.of(ch.id)) {
                if (kotlin.math.abs(p.start - m.start) > 45 * 60_000L) continue
                val title = p.title.lowercase()
                val hits = names.count { it in title }
                if (hits > 0 && (best == null || hits > 1)) best = ch to p
            }
        }
        return best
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
        "mine" to "مبارياتي",
        "today" to "اليوم",
        "upcoming" to "القادمة",
        "results" to "نتائج",
        "leagues" to "دورياتي",
        "teams" to "أنديتي",
        "table" to "الترتيب",
        "scorers" to "الهدافون",
    )

    // Entry focus on TV lands on the first section chip, not the search field.
    val entryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (tv) runCatching { entryFocus.requestFocus() } }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = if (tv) 48.dp else 18.dp)
                .padding(top = if (tv) 28.dp else 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "كرة القدم",
                style = if (tv) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                color = C.Paper,
            )
            Field(
                query, { query = it }, "دوّر دوري أو بطولة أو نادي",
                onDone = {}, modifier = Modifier.weight(1f), arabic = true, center = false,
            )
            Focusable({ tick++ }, shape = CircleShape, lift = 1.05f) {
                Box(
                    Modifier.size(42.dp).background(C.Ink800, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Ic(Icons.Rewind, 18.dp, C.Paper.copy(alpha = 0.75f)) }
            }
        }
        if (loading && matches.isNotEmpty()) {
            Text(
                "يحدّث الجدول…",
                color = C.Muted, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = if (tv) 48.dp else 18.dp, vertical = 2.dp),
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = if (tv) 48.dp else 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 10.dp),
        ) {
            items(sections, key = { it.first }) { (id, name) ->
                val on = id == section && query.isBlank()
                Focusable({ query = ""; section = id }, shape = RoundedCornerShape(50), lift = 1.04f, focusRequester = if (id == "mine") entryFocus else null) {
                    Text(
                        name, maxLines = 1,
                        modifier = Modifier.background(if (on) C.Gold else C.Ink800, RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        color = if (on) C.Ink950 else C.Paper,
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
            section == "leagues" -> LeaguesView(
                leagues, bottom,
                onToggle = { leagues = Football.toggleLeague(it) },
                onMove = { id, step -> leagues = Football.moveLeague(id, step) },
            )
            section == "teams" -> TeamsView(
                teams, bottom,
                onToggle = { teams = Football.toggleTeam(it) },
                onMove = { id, step -> teams = Football.moveTeam(id, step) },
            )
            section == "table" -> TableView(leagues, bottom)
            section == "scorers" -> ScorersView(leagues, bottom)
            else -> {
                val shown = when (section) {
                    "today" -> matches.filter { it.isToday(nowMs) }
                    "upcoming" -> matches.filter { it.start > nowMs && mine(it) }
                        .sortedBy { it.start }
                    "results" -> matches.filter { it.finished && mine(it) }
                        .sortedByDescending { it.start }
                    else -> matches.filter { mine(it) && it.start > nowMs - 130 * 60_000L }
                }
                MatchList(
                    shown, nowMs, bottom, loading,
                    channelFor = ::channelFor,
                    onMatch = ::openMatch,
                    leagues = leagues,
                    channelKey = guide?.at,
                    emptyText = when (section) {
                        "today" -> "ما فيه مباريات اليوم من دورياتك وأنديتك."
                        "results" -> "ما فيه نتائج قريبة بعد."
                        else -> "تابع دوري أو نادي من البحث فوق، وتطلع مبارياته هنا."
                    },
                )
            }
        }
    }

    selected?.let { m ->
        MatchPage(
            m, nowMs, channelFor(m),
            onDismiss = { selected = null },
            onOpenChannel = { ch ->
                selected = null
                val visible = lineup?.channels.orEmpty()
                if (visible.isNotEmpty()) {
                    LivePlayerActivity.start(ctx, visible, visible.indexOf(ch).coerceAtLeast(0))
                } else onGoLive()
            },
            onRemind = { ch ->
                Live.toggleReminder(Live.Reminder(ch.id, ch.name, "${m.home} × ${m.away}", m.start))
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
        Modifier.size(size).clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.06f)),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize().padding(4.dp))
        else Ic(Icons.Ball, size * 0.55f, C.Paper.copy(alpha = 0.55f))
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
    val live = m.isLive(nowMs)
    val accent = leagueAccent(m)
    Focusable(onClick, shape = RoundedCornerShape(16.dp)) { focused ->
        Column(
            Modifier.fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            accent.copy(alpha = if (focused) 0.30f else 0.16f),
                            if (focused) C.Ink700 else C.Ink900,
                            if (focused) C.Ink700 else C.Ink900,
                        ),
                    ),
                    RoundedCornerShape(16.dp),
                )
                .border(1.dp, accent.copy(alpha = if (focused) 0.85f else 0.35f), RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(9.dp).background(accent, CircleShape))
                Text(
                    (Football.catalogue.firstOrNull { it.id == m.leagueId }?.label ?: m.leagueName) +
                        if (m.round.isNotBlank()) " · ${m.round}" else "",
                    color = accent, style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, modifier = Modifier.weight(1f),
                )
                when {
                    live -> Row(
                        Modifier.background(Color(0xFFE5484D).copy(alpha = 0.16f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(7.dp).background(Color(0xFFE5484D), CircleShape))
                        Text(if (m.minute >= 0) "مباشر · الدقيقة ⁦${m.minute}⁩′" else "مباشر الحين", color = Color(0xFFFF8A8D), style = MaterialTheme.typography.labelMedium)
                    }
                    m.finished -> Text("انتهت", color = C.Muted, style = MaterialTheme.typography.labelMedium)
                    else -> Text(
                        "${dayLabel(m.start)} · الساعة ⁦${clock(m.start)}⁩",
                        color = C.Gold, style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Badge(m.homeBadge, 40.dp)
                Text(
                    Football.arabicTeam(m.home).ifBlank { m.home },
                    color = C.Paper, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                )
                Text(
                    if (m.homeScore != null && m.awayScore != null) "⁦${m.homeScore} – ${m.awayScore}⁩"
                    else "×",
                    color = if (live) Color.White else C.Muted,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .background(
                            if (live) Color(0xFFE5484D).copy(alpha = 0.85f) else accent.copy(alpha = 0.16f),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                )
                Text(
                    Football.arabicTeam(m.away).ifBlank { m.away },
                    color = C.Paper, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                )
                Badge(m.awayBadge, 40.dp)
            }
            if (stats != null && (stats.first != null || stats.second != null)) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    listOf(stats.first, stats.second).forEach { r ->
                        if (r == null) {
                            Text("—", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Text(
                                    "المركز ⁦${r.rank}⁩ · ⁦${r.points}⁩ نقطة",
                                    color = C.Paper.copy(alpha = 0.9f),
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                )
                                FormDots(r.form)
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (channel != null) {
                    Text(
                        "📺 ${channel.first.name}",
                        color = C.Paper.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    )
                    channel.second.commentator?.let {
                        Text(
                            "🎙 $it",
                            color = accent, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        )
                    }
                } else if (!m.finished) {
                    Text(
                        "القناة تظهر من دليل اشتراكك قرب المباراة",
                        color = C.Muted, style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (m.venue.isNotBlank()) {
                    Text(
                        m.venue, color = C.Muted,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    )
                }
            }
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
) {
    val tv = LocalIsTv.current
    // Rank/points/form on each card, from the same table data (cached for hours
    // on the house server, so this does not burn the daily quota per device).
    var tableByTeam by remember(leagues) {
        mutableStateOf<Map<String, Football.TableRow>>(emptyMap())
    }
    // Channel matching scans the whole guide; do it once per list/guide
    // version, never per card per recomposition (weak TVs must stay smooth).
    val channelsByMatch = remember(matches, channelKey) {
        matches.associate { it.id to channelFor(it) }
    }
    LaunchedEffect(leagues, matches) {
        val out = HashMap<String, Football.TableRow>()
        val wanted = leagues.filter { l -> matches.any { it.leagueId == l.id } }.take(4)
        for (l in wanted) {
            runCatching { Football.table(l) }.getOrDefault(emptyList())
                .forEach { out[it.team.lowercase()] = it }
        }
        if (out.isNotEmpty()) tableByTeam = out
    }
    if (matches.isEmpty()) {
        if (loading) {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = if (tv) 48.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item {
                    Text("نجيب المباريات…", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                }
                items(6) { Skeleton(Modifier.fillMaxWidth().height(118.dp), RoundedCornerShape(16.dp)) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Ic(Icons.Ball, 40.dp, C.Paper.copy(alpha = 0.5f))
                VSpace(12.dp)
                Text(emptyText, color = C.Paper, textAlign = TextAlign.Center)
            }
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 48.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(matches, key = { it.id }) { m ->
            FootballMatchCard(m, nowMs, channelsByMatch[m.id], tableByTeam[m.home.lowercase()] to tableByTeam[m.away.lowercase()]) { onMatch(m) }
        }
        item {
            Text(
                if (Football.serverLive)
                    "النتائج والجداول من مفتاح العائلة في API-Football عبر خادمنا، والقناة والمعلق من دليل اشتراكك متى ذكرهما."
                else
                    "بيانات المباريات من TheSportsDB، والقناة والمعلق من دليل اشتراكك متى ذكرهما.",
                color = C.Muted, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }
}

@Composable
internal fun MatchPage(
    m: Football.Match,
    nowMs: Long,
    channel: Pair<Live.Channel, Live.Programme>?,
    onDismiss: () -> Unit,
    onOpenChannel: (Live.Channel) -> Unit,
    onRemind: (Live.Channel) -> Unit,
) {
    var detail by remember(m.id) { mutableStateOf<Football.MatchDetail?>(null) }
    var reminded by remember(m.id) { mutableStateOf(false) }
    LaunchedEffect(m.id) {
        detail = runCatching { Football.detail(m) }.getOrNull()
    }
    Dialog(onDismissRequest = onDismiss) {
        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.9f)
                .background(C.Ink900, RoundedCornerShape(20.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        Football.catalogue.firstOrNull { it.id == m.leagueId }?.label ?: m.leagueName,
                        color = C.Muted, style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Badge(m.homeBadge, 52.dp)
                        Text(
                            Football.arabicTeam(m.home).ifBlank { m.home },
                            color = C.Paper, style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                        )
                        Text(
                            if (m.homeScore != null && m.awayScore != null) "⁦${m.homeScore} – ${m.awayScore}⁩" else "×",
                            color = C.Gold, style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            Football.arabicTeam(m.away).ifBlank { m.away },
                            color = C.Paper, style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                        )
                        Badge(m.awayBadge, 52.dp)
                    }
                    Text(
                        "${dayLabel(m.start)} · الساعة ⁦${clock(m.start)}⁩" +
                            if (m.venue.isNotBlank()) " · ${m.venue}" else "",
                        color = C.Gold, style = MaterialTheme.typography.bodyMedium,
                    )
                    if (channel != null) {
                        Text(
                            "القناة: ${channel.first.name}" +
                                (channel.second.commentator?.let { " · المعلق: $it" } ?: ""),
                            color = C.Paper.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        GoldButton("افتح القناة", { onOpenChannel(channel.first) }, fill = true)
                        if (m.start > nowMs) {
                            GoldButton(
                                if (reminded) "التذكير مضبوط ✓" else "ذكّرني قبلها بخمس دقايق",
                                { onRemind(channel.first); reminded = !reminded },
                                filled = false, fill = true,
                            )
                        }
                    } else {
                        Text(
                            "ما لقينا قناتها في دليل اشتراكك بعد. تظهر عادة قرب موعدها.",
                            color = C.Muted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            val d = detail
            if (d == null) {
                item { Skeleton(Modifier.fillMaxWidth().height(90.dp), RoundedCornerShape(14.dp)) }
            } else {
                if (d.events.isNotEmpty()) {
                    item { SectionTitle("الأحداث") }
                    items(d.events) { e ->
                        Text(e, color = C.Paper.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (d.stats.isNotEmpty()) {
                    item { SectionTitle("الإحصائيات") }
                    items(d.stats) { (name, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(name, color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                            Text("⁦$value⁩", color = C.Paper, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (d.lineup.isNotEmpty()) {
                    item { SectionTitle("التشكيلة") }
                    items(d.lineup) { p ->
                        Text(p, color = C.Paper.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (d.events.isEmpty() && d.stats.isEmpty() && d.lineup.isEmpty()) {
                    item {
                        Text(
                            "التشكيلة والإحصائيات والأحداث تظهر هنا متى أعطاها المصدر، عادة قرب المباراة وبعدها.",
                            color = C.Muted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                } else {
                    if (d.partial) item {
                        Text(
                            "المصدر الاحتياطي يعطي جزءاً من التشكيلة والإحصائيات، فالمعروض قد لا يكون كاملاً.",
                            color = C.Muted, style = MaterialTheme.typography.bodySmall,
                        )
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
            start = if (tv) 48.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (searching) {
            items(4) { Skeleton(Modifier.fillMaxWidth().height(64.dp), RoundedCornerShape(14.dp)) }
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
                ) { onTeam(t) }
            }
        }
        if (!searching && foundLeagues.isEmpty() && foundTeams.isEmpty()) {
            item {
                Text(
                    "ما لقينا شيء بهالاسم. جرّب اسم النادي أو الدوري بالإنجليزية.",
                    color = C.Muted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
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
    onClick: () -> Unit,
) {
    Focusable(onClick, shape = RoundedCornerShape(14.dp), lift = 1.01f) { focused ->
        Row(
            Modifier.fillMaxWidth()
                .background(if (focused) C.Ink700 else C.Ink900, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Badge(badge, 44.dp)
            Column(Modifier.weight(1f)) {
                Text(title, color = C.Paper, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (subtitle.isNotBlank() && subtitle != title) {
                    Text(subtitle, color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
            Text(
                if (following) "تتابعها ✓" else "تابع",
                Modifier.background(
                    if (following) C.Gold.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f),
                    RoundedCornerShape(50),
                ).padding(horizontal = 14.dp, vertical = 7.dp),
                color = if (following) C.Gold else C.Paper,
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
            start = if (tv) 48.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Text(
                "دورياتك وبطولاتك بترتيبك. البطولة المستقبلية تتابعها من الحين، ومبارياتها تدخل جدولك عند صدورها.",
                color = C.Muted, style = MaterialTheme.typography.bodySmall,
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
) {
    val tv = LocalIsTv.current
    LazyColumn(
        contentPadding = PaddingValues(
            start = if (tv) 48.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (teams.isEmpty()) {
            item {
                Text(
                    "ما تتابع أندية بعد. دوّر ناديك فوق وتابعه، ومبارياته تطلع أول الجدول مع تنبيه قبلها.",
                    color = C.Paper, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
                )
            }
        }
        items(teams, key = { it.id }) { t ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FollowRow(t.label, t.name, t.badge, following = true) { onToggle(t) }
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
            color = C.Paper.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium,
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
                    modifier = Modifier.background(if (on) C.Gold else C.Ink800, RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    color = if (on) C.Ink950 else C.Paper,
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
            start = if (tv) 48.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item { LeaguePicker(leagues, league) { league = it } }
        if (loading) {
            items(6) { Skeleton(Modifier.fillMaxWidth().height(52.dp), RoundedCornerShape(12.dp)) }
        } else if (rows.isEmpty()) {
            item {
                Text(
                    "الترتيب ما وصل من المصدر لهالدوري الحين.",
                    color = C.Muted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
                )
            }
        } else {
            items(rows, key = { it.rank }) { r ->
                val zone = when {
                    r.rank == 1 -> Color(0xFFF2C46B)
                    r.rank <= 4 -> Color(0xFF3E7BFA)
                    r.rank > rows.size - 3 && rows.size >= 10 -> Color(0xFFE5484D)
                    else -> C.Muted
                }
                Focusable({}, shape = RoundedCornerShape(12.dp), lift = 1.01f) { focused ->
                Row(
                    Modifier.fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(zone.copy(alpha = if (focused) 0.34f else 0.16f), C.Ink900, C.Ink900),
                            ),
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
                    Badge(r.badge, 34.dp)
                    Text(
                        Football.arabicTeam(r.team).ifBlank { r.team },
                        color = C.Paper, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, modifier = Modifier.weight(1f),
                    )
                    Text(
                        "لعب ⁦${r.played}⁩ · فاز ⁦${r.won}⁩ · تعادل ⁦${r.drawn}⁩ · خسر ⁦${r.lost}⁩ · فارق ⁦${if (r.goalDiff > 0) "+" else ""}${r.goalDiff}⁩",
                        color = C.Muted, style = MaterialTheme.typography.bodySmall,
                    )
                    FormDots(r.form)
                    Text("⁦${r.points}⁩ نقطة", color = C.Paper, style = MaterialTheme.typography.titleSmall)
                }
                }
            }
            item {
                Text(
                    if (Football.serverLive) "الترتيب كامل من API-Football ويتحدث كل ساعات."
                        else "المصدر الاحتياطي يعطي أول صفوف الترتيب فقط، فالمعروض قد لا يكون الجدول كاملاً.",
                    color = C.Muted, style = MaterialTheme.typography.bodySmall,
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
            start = if (tv) 48.dp else 14.dp, end = if (tv) 48.dp else 14.dp, bottom = bottom + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item { LeaguePicker(leagues, league) { league = it } }
        if (loading) {
            items(6) { Skeleton(Modifier.fillMaxWidth().height(52.dp), RoundedCornerShape(12.dp)) }
        } else if (rows.isEmpty()) {
            item {
                Text(
                    "هدافو هالدوري ما وصلوا من المصدر الحين.",
                    color = C.Muted, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center,
                )
            }
        } else {
            items(rows.size) { i ->
                val s = rows[i]
                val medal = when (i) {
                    0 -> Color(0xFFF2C46B); 1 -> Color(0xFFC0C8D4); 2 -> Color(0xFFD08A4E)
                    else -> C.Muted
                }
                Focusable({}, shape = RoundedCornerShape(12.dp), lift = 1.01f) { focused ->
                Row(
                    Modifier.fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(medal.copy(alpha = if (focused) 0.32f else 0.14f), C.Ink900, C.Ink900),
                            ),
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
                        Text(s.player, color = C.Paper, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        Text(
                            Football.arabicTeam(s.team).ifBlank { s.team },
                            color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        )
                    }
                    Text("⚽ ⁦${s.goals}⁩", color = medal, style = MaterialTheme.typography.titleMedium)
                }
                }
            }
            item {
                Text(
                    if (Football.serverLive) "قائمة الهدافين الرسمية من API-Football."
                        else "الهدافون محسوبون من تفاصيل أهداف المباريات القريبة في المصدر الاحتياطي، فالقائمة تقريبية لا رسمية كاملة.",
                    color = C.Muted, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

/** A goal in a followed club's live match, as a quiet high-priority note. */
private fun notifyGoal(ctx: android.content.Context, m: Football.Match) {
    val nm = ctx.getSystemService(android.content.Context.NOTIFICATION_SERVICE)
        as android.app.NotificationManager
    nm.createNotificationChannel(
        android.app.NotificationChannel("football", "كرة القدم", android.app.NotificationManager.IMPORTANCE_HIGH),
    )
    val home = Football.arabicTeam(m.home).ifBlank { m.home }
    val away = Football.arabicTeam(m.away).ifBlank { m.away }
    val note = androidx.core.app.NotificationCompat.Builder(ctx, "football")
        .setSmallIcon(com.fivebroz.android.R.mipmap.ic_launcher)
        .setContentTitle("⚽ هدف! $home ${m.homeScore} – ${m.awayScore} $away")
        .setContentText(m.leagueName)
        .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .build()
    runCatching { nm.notify((m.id % 100_000).toInt(), note) }
}
