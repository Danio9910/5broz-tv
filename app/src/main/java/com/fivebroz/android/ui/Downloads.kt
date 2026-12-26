package com.fivebroz.android.ui

import androidx.compose.foundation.background
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fivebroz.android.data.LocalTransfer
import com.fivebroz.android.data.Offline
import com.fivebroz.android.data.OfflineItem
import com.fivebroz.android.data.leftText
import com.fivebroz.android.data.speedText
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fivebroz.android.player.DownloadService
import com.fivebroz.android.player.PlayArgs
import com.fivebroz.android.player.PlayerActivity
import kotlinx.coroutines.delay

// Approved phone layer: ease-in-out, slow at both ends, no bounce (simulation cubic-bezier(.45,0,.2,1)).
private val EaseInOut = androidx.compose.animation.core.CubicBezierEasing(0.45f, 0f, 0.2f, 1f)

/** What's kept on this device for watching without internet. */
/** Season of a series episode id ("tt…:2:5" → 2), or null for a film. */
private fun seasonOf(videoId: String): Int? = videoId.split(":").takeIf { it.size >= 3 }?.get(1)?.toIntOrNull()

/** Bytes still to come for each unfinished download; unknown sizes take the average of the known ones. */
private fun leftBytes(list: List<OfflineItem>): Long {
    val known = list.filter { it.total > 0 }.map { it.total }
    val avg = if (known.isEmpty()) 0L else known.sum() / known.size
    return list.filter { it.status != "done" }.sumOf { x -> if (x.total > 0) (x.total - x.bytes).coerceAtLeast(0) else avg }
}

@Composable
fun DownloadsScreen(bottom: androidx.compose.ui.unit.Dp = 0.dp, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val isTv = LocalIsTv.current
    var items by remember { mutableStateOf(Offline.all(ctx)) }
    var wifiOnly by remember { mutableStateOf(com.fivebroz.android.data.Prefs.downloadWifiOnly) }
    var delWatched by remember { mutableStateOf(com.fivebroz.android.data.Prefs.deleteWatched) }
    var travel by remember { mutableStateOf(false) }
    var sendItem by remember { mutableStateOf<OfflineItem?>(null) }
    var receiving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            items = Offline.all(ctx)
            delay(1500)
        }
    }
    // the speed now (or the last one seen), for every «باقي»
    val speed = items.firstOrNull { it.status == "downloading" && it.speed > 0 }?.speed ?: com.fivebroz.android.data.Prefs.lastDownloadSpeed
    val open = items.filter { it.status != "done" }
    Box(Modifier.fillMaxSize().background(C.Ink950)) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + bottom)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Focusable(onBack, shape = CircleShape, lift = 1f, ring = false) {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Ic(Icons.Back, 22.dp) }
                    }
                    Text("التنزيلات", Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.headlineMedium)
                    if (isTv) {
                        GoldButton("استقبال من الجوال", { receiving = true }, filled = false, icon = Icons.Tv)
                        Box(Modifier.width(8.dp))
                    }
                    GoldButton("جهّزني للسفر", { travel = true }, filled = false, icon = Icons.Download)
                }
                // the how-to line only once there's something here: an empty page says it once, under the popcorn
                if (items.isNotEmpty()) {
                    VSpace(6.dp)
                    Text("تشوفها بدون نت — في الطيارة أو السفر. من صفحة أي فيلم: «المزيد» ← «تنزيل»، ومن المسلسل تقدر تنزّل الموسم كامل.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                }
                VSpace(14.dp)
                StorageBar(modifier = Modifier.padding(bottom = 14.dp))
                // everything still to come: how long, at today's speed
                if (open.isNotEmpty()) {
                    val left = leftBytes(open)
                    Row(
                        Modifier.fillMaxWidth().background(C.Ink800, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${open.size} بالطابور · ${gbText(left)} باقية", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (speed > 0) "${leftText(left / speed)} للكل · ${speedText(speed)}" else "نحسب الوقت لما يبدأ التنزيل",
                                color = C.Muted, style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        val anyMoving = open.any { it.status in listOf("waiting", "finding", "downloading") }
                        GoldButton(if (anyMoving) "وقّف الكل" else "كمّل الكل", { if (anyMoving) DownloadService.pauseAll(ctx) else DownloadService.resumeAll(ctx); items = Offline.all(ctx) }, filled = false, icon = if (anyMoving) Icons.Pause else Icons.Play)
                    }
                    VSpace(10.dp)
                }
                DlToggle("نزّل على الواي فاي بس", "على بيانات الجوال يوقف، ويكمّل لحاله لما ترجع على الواي فاي", wifiOnly) {
                    wifiOnly = it; com.fivebroz.android.data.Prefs.downloadWifiOnly = it
                    if (!it) DownloadService.resumeAll(ctx) else DownloadService.kick(ctx)
                }
                VSpace(8.dp)
                DlToggle("احذف اللي خلصت مشاهدته", "الحلقة أو الفيلم ينمسح من الجهاز لما تشوفه للآخر", delWatched) {
                    delWatched = it; com.fivebroz.android.data.Prefs.deleteWatched = it
                }
                VSpace(16.dp)
            }
            if (items.isEmpty()) item {
                EmptyArt("ما فيه تنزيلات بعد", "نزّل فيلم أو حلقة أو موسم كامل من صفحته، وشوفه بدون نت.", Modifier.padding(top = 8.dp))
            }
            // a season downloaded together reads as one: how many are in, and how long the rest takes
            val groups = items.groupBy { x -> seasonOf(x.videoId)?.let { "${x.metaId}:$it" } ?: x.videoId }
            groups.forEach { (key, list) ->
                val sn = seasonOf(list.first().videoId)
                if (sn != null && list.size >= 2) item("g-$key") {
                    val done = list.count { it.status == "done" }
                    val left = leftBytes(list)
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp)) {
                        Text("${list.first().name} · الموسم $sn", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "$done من ${list.size} حلقة جاهزة" + if (done < list.size && speed > 0) " · ${leftText(left / speed)}" else "",
                            color = if (done == list.size) C.Gold else C.Muted, style = MaterialTheme.typography.labelLarge,
                        )
                        VSpace(6.dp)
                        ProgressLine(list.sumOf { if (it.status == "done") 1.0 else it.progress.toDouble() }.toFloat() / list.size, Modifier.fillMaxWidth(), C.Gold)
                    }
                }
                items(list, key = { it.videoId }) { d ->
                    // when this one should be ready: everything before it in the queue, then itself
                    val before = open.takeWhile { it.videoId != d.videoId }
                    val eta = if (speed > 0 && d.status != "done") (leftBytes(before + d)) / speed else 0L
                    DownloadRow(d, eta, isTv, first = open.firstOrNull()?.videoId == d.videoId, last = open.lastOrNull()?.videoId == d.videoId, onSend = { sendItem = d }) { items = Offline.all(ctx) }
                }
            }
        }
    }
    if (travel) TravelSheet(isTv) { travel = false; items = Offline.all(ctx) }
    sendItem?.let { item -> SendToTvSheet(item) { sendItem = null } }
    if (receiving) ReceiveFromPhoneSheet(onClose = { receiving = false; items = Offline.all(ctx) }) { items = Offline.all(ctx) }
}

@Composable
private fun DlToggle(label: String, hint: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Focusable({ onChange(!on) }, Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), lift = 1.02f) {
        Row(
            Modifier.fillMaxWidth().background(C.Ink800, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Text(hint, color = C.Muted, style = MaterialTheme.typography.labelSmall)
            }
            Box(
                Modifier.size(width = 40.dp, height = 24.dp).background(if (on) C.Paper else C.Ink600, RoundedCornerShape(50)),
                contentAlignment = if (on) Alignment.CenterStart else Alignment.CenterEnd,
            ) { Box(Modifier.padding(3.dp).size(18.dp).background(if (on) C.Ink950 else C.Paper, CircleShape)) }
        }
    }
}

@Composable
private fun DownloadRow(d: OfflineItem, eta: Long, isTv: Boolean, first: Boolean, last: Boolean, onSend: () -> Unit, changed: () -> Unit) {
    val ctx = LocalContext.current
    val done = d.status == "done"
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Focusable(
            {
                if (done) PlayerActivity.start(ctx, PlayArgs(d.type, d.metaId, d.name, d.poster, d.videoId, d.label))
                else if (d.status in listOf("failed", "paused", "nospace", "nowifi")) { DownloadService.resume(ctx, d.videoId); changed() }
            },
            shape = RoundedCornerShape(8.dp), lift = 1.03f, ring = false,
        ) {
            Img(d.poster, Modifier.width(64.dp).height(96.dp).clip(RoundedCornerShape(8.dp)))
        }
        Column(Modifier.weight(1f).padding(horizontal = if (done && !isTv) 8.dp else 12.dp)) {
            Text(d.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (d.label.isNotBlank()) Text(d.label, color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            VSpace(6.dp)
            val red = Color(0xFFFF8A8D)
            val amber = Color(0xFFF2C46B)
            when (d.status) {
                "done" -> Text("جاهز بدون نت · ${size(d.total)}", color = C.Gold, style = MaterialTheme.typography.labelLarge)
                "failed" -> Text("تعذّر — اضغط الصورة لإعادة المحاولة", color = C.Muted, style = MaterialTheme.typography.labelLarge)
                "paused" -> Text("موقّف" + (if (d.progress > 0) " · ${(d.progress * 100).toInt()}٪" else "") + " — اضغط ▶ يكمّل", color = amber, style = MaterialTheme.typography.labelLarge)
                "nowifi" -> Text("ينتظر الواي فاي", color = amber, style = MaterialTheme.typography.labelLarge)
                "nospace" -> Text(d.error ?: "المساحة خلصت", color = red, style = MaterialTheme.typography.labelLarge)
                "waiting" -> Text("بالدور" + if (eta > 0) " · يخلص تقريباً بعد ${leftText(eta).removePrefix("باقي ")}" else "", color = C.Muted, style = MaterialTheme.typography.labelLarge)
                "finding" -> Text("نختار أفضل نسخة…", color = C.Muted, style = MaterialTheme.typography.labelLarge)
                else -> {
                    Text("${size(d.bytes)} من ${size(d.total)}", color = C.Muted, style = MaterialTheme.typography.labelMedium)
                    if (d.speed > 0 && d.total > 0) Text(
                        "${speedText(d.speed)} · ${leftText((d.total - d.bytes).coerceAtLeast(0) / d.speed)}",
                        color = C.Paper.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        if (!done) {
            // order in the queue: earlier or later
            Column {
                if (!first) RowIcon(Icons.Up, "قدّمه") { Offline.move(ctx, d.videoId, up = true); changed() }
                if (!last) RowIcon(Icons.Down, "أخّره") { Offline.move(ctx, d.videoId, up = false); changed() }
            }
        }
        DownloadButton(d) {
            val moving = d.status in listOf("waiting", "finding", "downloading")
            when {
                done -> PlayerActivity.start(ctx, PlayArgs(d.type, d.metaId, d.name, d.poster, d.videoId, d.label))
                moving -> { DownloadService.pause(ctx, d.videoId); changed() }
                else -> { DownloadService.resume(ctx, d.videoId); changed() }
            }
        }
        if (done && !isTv) RowIcon(Icons.Tv, "أرسل للتلفزيون") { onSend() }
        RowIcon(Icons.Trash, "احذف") { DownloadService.cancel(ctx, d.videoId); changed() }
    }
}

/**
 * The download/play button becomes its own progress: a fill inside the pill plus the percent,
 * easing between the 1.5s polls. Done turns it into «شغّل»; tapping while moving pauses,
 * tapping while paused/failed resumes — the same actions the old icon had.
 */
@Composable
private fun DownloadButton(d: OfflineItem, onClick: () -> Unit) {
    val done = d.status == "done"
    val moving = d.status in listOf("waiting", "finding", "downloading")
    val frac by androidx.compose.animation.core.animateFloatAsState(
        if (done) 1f else d.progress.coerceIn(0f, 1f),
        androidx.compose.animation.core.tween(280, easing = EaseInOut),
        label = "dlFill",
    )
    val pct = (d.progress * 100).toInt()
    val (icon, text, desc) = when {
        done -> Triple(Icons.Play, "شغّل", "شغّل")
        d.status == "downloading" -> Triple(Icons.Pause, "$pct٪", "وقّف — نزل $pct٪")
        d.status == "waiting" -> Triple(Icons.Pause, "بالدور", "وقّف — بالدور")
        d.status == "finding" -> Triple(Icons.Pause, "يجهّز", "وقّف — نختار أفضل نسخة")
        d.status == "paused" -> Triple(Icons.Play, if (pct > 0) "$pct٪" else "كمّل", "كمّل التنزيل")
        d.status == "failed" -> Triple(Icons.Play, "إعادة", "حاول مرة ثانية")
        d.status == "nowifi" -> Triple(Icons.Play, "واي فاي", "ينتظر الواي فاي — كمّل")
        d.status == "nospace" -> Triple(Icons.Play, "مساحة", "المساحة خلصت — حاول مرة ثانية")
        else -> Triple(Icons.Play, "$pct٪", "كمّل التنزيل")
    }
    Focusable(onClick, shape = RoundedCornerShape(50), lift = 1.03f, ring = false) { f ->
        Box(
            Modifier
                .size(width = 88.dp, height = 40.dp)
                .clip(RoundedCornerShape(50))
                .background(if (done || f) C.Paper else C.Ink800)
                .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center,
        ) {
            if (!done && frac > 0f) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(frac)
                        .fillMaxHeight()
                        .background(C.Gold.copy(alpha = 0.38f)),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Ic(icon, 16.dp, if (done || f) C.Ink950 else C.Paper)
                Text(text, color = if (done || f) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
private fun RowIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Focusable(onClick, shape = CircleShape, lift = 1.08f, ring = true) {
        Box(Modifier.size(40.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) { Ic(icon, 20.dp, C.Paper.copy(alpha = 0.8f)) }
    }
}

/** The sheet shell the transfer sheets share: a side panel on TV, a bottom sheet on the phone. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TransferSheet(
    title: String,
    isTv: Boolean,
    onClose: () -> Unit,
    body: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val closeFr = remember { FocusRequester() }
    // the remote lands on «إغلاق» first; everything else is a D-pad press away
    LaunchedEffect(isTv) { if (isTv) closeFr.focusWithRetry() }
    if (isTv) {
        androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(C.Ink950.copy(alpha = 0.6f))) {
                Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(560.dp).background(C.Ink900).padding(28.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        GoldButton("إغلاق", onClose, filled = false, focusRequester = closeFr)
                    }
                    VSpace(14.dp)
                    body()
                }
            }
        }
    } else {
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, containerColor = C.Ink900) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    GoldButton("إغلاق", onClose, filled = false)
                }
                VSpace(12.dp)
                body()
            }
        }
    }
}

/** An error worth showing as-is only when the core already wrote it in Arabic. */
private fun transferError(raw: String?, fallback: String): String =
    raw?.takeIf { msg -> msg.any { it in '\u0600'..'\u06FF' } } ?: fallback

/** Percent, bar, sizes, speed and time left for one transfer, either direction. */
@Composable
private fun TransferProgress(p: LocalTransfer.Progress) {
    val frac = if (p.total > 0) (p.sent.toFloat() / p.total).coerceIn(0f, 1f) else 0f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${(frac * 100).toInt()}٪", color = C.Gold, style = MaterialTheme.typography.titleMedium)
    }
    VSpace(8.dp)
    ProgressLine(frac, Modifier.fillMaxWidth(), C.Gold)
    VSpace(8.dp)
    Text("${size(p.sent)} من ${size(p.total)}", color = C.Muted, style = MaterialTheme.typography.labelMedium)
    if (p.speed > 0 && p.total > p.sent) {
        Text(
            "${speedText(p.speed)} · ${leftText((p.total - p.sent) / p.speed)}",
            color = C.Paper.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium,
        )
    }
}

/**
 * «أرسل للتلفزيون» (phone): find TVs on this network, pick one, type the code it
 * shows, and watch the file go over — no internet involved.
 */
@Composable
private fun SendToTvSheet(item: OfflineItem, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var searching by remember { mutableStateOf(true) }
    var searchTick by remember { mutableStateOf(0) }
    var tvs by remember { mutableStateOf<List<LocalTransfer.TvFound>>(emptyList()) }
    var chosen by remember { mutableStateOf<LocalTransfer.TvFound?>(null) }
    var code by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf<LocalTransfer.Progress?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(searchTick) {
        searching = true
        tvs = runCatching { LocalTransfer.discover() }.getOrDefault(emptyList())
        searching = false
        // one TV around is the TV: spare the tap, it stays highlighted to change
        if (tvs.size == 1) chosen = tvs.first()
        else if (chosen != null && tvs.none { it.host == chosen?.host && it.port == chosen?.port }) chosen = null
    }
    LaunchedEffect(sending) {
        if (!sending) return@LaunchedEffect
        while (true) {
            prog = LocalTransfer.sendProgress
            delay(500)
        }
    }

    fun startSend() {
        val tv = chosen ?: return
        if (sending || code.length != 6) return
        sending = true
        cancelling = false
        result = null
        prog = null
        scope.launch {
            val r = try {
                LocalTransfer.send(ctx, tv, code, item)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            prog = LocalTransfer.sendProgress
            sending = false
            cancelling = false
            when {
                r.isSuccess -> {
                    failed = false
                    result = "وصل «${item.name}» للتلفزيون — جاهز في تنزيلاته."
                }
                prog?.state == "cancelled" -> {
                    failed = true
                    result = "وقّفنا الإرسال، ما وصل شي للتلفزيون."
                }
                else -> {
                    failed = true
                    result = transferError(
                        r.exceptionOrNull()?.message ?: prog?.error,
                        "ما وصل — تأكد من الرمز وإن الجهازين على نفس الشبكة، وحاول مرة ثانية.",
                    )
                }
            }
        }
    }

    // leaving mid-send stops it: nothing keeps going behind a closed sheet
    fun close() {
        if (sending) LocalTransfer.cancelSend()
        onClose()
    }

    TransferSheet("أرسل للتلفزيون", isTv = false, onClose = ::close) {
        Column(Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.label.isNotBlank()) Text(item.label, color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("بينرسل من جوالك للتلفزيون مباشرة، بدون نت · ${size(item.total)}", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
            VSpace(18.dp)
            val msg = result
            val p = prog
            when {
                msg != null -> {
                    Text(
                        msg,
                        color = if (failed) Color(0xFFFF8A8D) else Color(0xFF7BE39B),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    VSpace(16.dp)
                    if (failed) {
                        GoldButton("حاول مرة ثانية", { result = null; searchTick++ }, Modifier.fillMaxWidth(), fill = true)
                        VSpace(10.dp)
                    }
                    GoldButton("تم", ::close, Modifier.fillMaxWidth(), filled = !failed, fill = true)
                }
                sending -> {
                    if (p == null || p.state == "waiting") {
                        Text("نتصل بالتلفزيون…", color = C.Muted, style = MaterialTheme.typography.titleSmall)
                    } else {
                        TransferProgress(p)
                    }
                    VSpace(18.dp)
                    GoldButton(
                        if (cancelling) "نوقف الإرسال…" else "إلغاء الإرسال",
                        { if (!cancelling) { cancelling = true; LocalTransfer.cancelSend() } },
                        Modifier.fillMaxWidth().alpha(if (cancelling) 0.45f else 1f),
                        filled = false, fill = true,
                    )
                }
                searching -> {
                    Text("ندور على تلفزيونات حولك…", color = C.Muted, style = MaterialTheme.typography.titleSmall)
                    VSpace(12.dp)
                    repeat(2) { Skeleton(Modifier.fillMaxWidth().height(56.dp).padding(bottom = 8.dp)) }
                }
                tvs.isEmpty() -> {
                    Text(
                        "افتح التنزيلات على التلفزيون واضغط استقبال من الجوال، وخلّي الجهازين على نفس الواي فاي — أو فعّل نقطة اتصال جوالك واشبك التلفزيون عليها. ما يحتاج إنترنت",
                        color = C.Muted, style = MaterialTheme.typography.bodyMedium,
                    )
                    VSpace(16.dp)
                    GoldButton("إعادة بحث", { searchTick++ }, Modifier.fillMaxWidth(), fill = true, icon = Icons.Search)
                }
                else -> {
                    Text("اختر التلفزيون", style = MaterialTheme.typography.labelLarge)
                    VSpace(8.dp)
                    tvs.forEach { tv ->
                        val on = chosen?.host == tv.host && chosen?.port == tv.port
                        Focusable({ chosen = tv }, Modifier.fillMaxWidth().padding(bottom = 8.dp), RoundedCornerShape(14.dp), lift = 1.02f) { f ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(if (on) C.Paper else C.Ink800, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Ic(Icons.Tv, 22.dp, if (on) C.Ink950 else C.Paper)
                                Text(
                                    tv.name,
                                    Modifier.weight(1f).padding(horizontal = 10.dp),
                                    color = if (on) C.Ink950 else C.Paper,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (on) Ic(Icons.Check, 20.dp, C.Ink950)
                            }
                        }
                    }
                    if (chosen != null) {
                        VSpace(8.dp)
                        Text("اكتب الرمز اللي طالع على التلفزيون", style = MaterialTheme.typography.labelLarge)
                        VSpace(8.dp)
                        Field(
                            code,
                            { raw ->
                                // Arabic-Indic digits from the keyboard count too, stored as plain digits
                                code = raw.map { ch ->
                                    when (ch) {
                                        in '\u0660'..'\u0669' -> '0' + (ch - '\u0660')
                                        in '\u06F0'..'\u06F9' -> '0' + (ch - '\u06F0')
                                        else -> ch
                                    }
                                }.filter { it.isDigit() }.take(6)
                            },
                            "الرمز · 6 أرقام",
                            ::startSend,
                            Modifier.fillMaxWidth(),
                            numeric = true,
                        )
                        VSpace(14.dp)
                        GoldButton(
                            "أرسل",
                            ::startSend,
                            Modifier.fillMaxWidth().alpha(if (code.length == 6) 1f else 0.45f),
                            fill = true, icon = Icons.Tv,
                        )
                    }
                    VSpace(10.dp)
                    GoldButton("إعادة بحث", { searchTick++ }, filled = false, icon = Icons.Search)
                }
            }
        }
    }
}

/** This TV's name as the phone should see it in its list. */
private fun tvName(ctx: android.content.Context): String =
    runCatching {
        android.provider.Settings.Global.getString(ctx.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: android.os.Build.MODEL?.takeIf { it.isNotBlank() }
        ?: "تلفزيونك"

/**
 * «استقبال من الجوال» (TV): the code to type on the phone, and the file arriving.
 * Receiving runs only while this sheet is open.
 */
@Composable
private fun ReceiveFromPhoneSheet(onClose: () -> Unit, changed: () -> Unit) {
    val ctx = LocalContext.current
    var code by remember { mutableStateOf<String?>(null) }
    var prog by remember { mutableStateOf<LocalTransfer.Progress?>(null) }
    val name = remember { tvName(ctx) }

    DisposableEffect(Unit) {
        LocalTransfer.startReceiver(ctx)
        onDispose { LocalTransfer.stopReceiver() }
    }
    LaunchedEffect(Unit) {
        var announced: String? = null
        while (true) {
            code = LocalTransfer.receiverCode
            val p = LocalTransfer.receiverProgress
            prog = p
            // a finished arrival joins the list behind the sheet, once per file
            if (p?.state == "done" && announced != p.name + p.total) {
                announced = p.name + p.total
                changed()
            }
            delay(500)
        }
    }

    TransferSheet("استقبال من الجوال", isTv = true, onClose = onClose) {
        Column(Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            VSpace(6.dp)
            Text(
                "من جوالك: افتح التنزيلات، واضغط زر التلفزيون جنب الفيلم، واختر هالتلفزيون واكتب هالرمز. خلّي الجهازين على نفس الواي فاي — أو فعّل نقطة اتصال جوالك واشبك التلفزيون عليها. ما يحتاج إنترنت.",
                color = C.Muted, style = MaterialTheme.typography.bodyMedium,
            )
            VSpace(18.dp)
            Box(
                Modifier.fillMaxWidth().background(C.Ink800, RoundedCornerShape(20.dp)).padding(vertical = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                val shown = code
                Text(
                    if (shown.isNullOrBlank()) "……" else "⁦" + shown.toCharArray().joinToString("  ") + "⁩",
                    color = C.Gold, style = MaterialTheme.typography.displayLarge, maxLines = 1,
                )
            }
            VSpace(18.dp)
            val p = prog
            when (p?.state) {
                null, "waiting" -> Text("ننتظر جوالك…", color = C.Muted, style = MaterialTheme.typography.titleSmall)
                "receiving", "sending" -> {
                    if (p != null) TransferProgress(p)
                    VSpace(18.dp)
                    GoldButton(
                        "إلغاء الاستقبال",
                        { LocalTransfer.cancelReceiving(ctx) },
                        Modifier.fillMaxWidth(), filled = false, fill = true,
                    )
                }
                "done" -> {
                    Text("وصل «${p?.name ?: ""}» — جاهز في التنزيلات", color = Color(0xFF7BE39B), style = MaterialTheme.typography.titleSmall)
                    VSpace(6.dp)
                    Text("تقدر تستقبل واحد ثاني، أو سكّر الورقة.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                }
                "cancelled" -> Text("وقّفنا الاستقبال، ما وصل شي.", color = C.Muted, style = MaterialTheme.typography.titleSmall)
                else -> Text(
                    transferError(p?.error, "ما وصل — حاول مرة ثانية من الجوال."),
                    color = Color(0xFFFF8A8D), style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}

private fun size(b: Long): String = when {
    b <= 0 -> "—"
    else -> gbText(b)
}

/** Starts keeping a film or episode on the device (asks nothing: picks a phone-sized copy). */
fun downloadForOffline(ctx: android.content.Context, type: String, metaId: String, name: String, poster: String?, videoId: String, label: String, pick: com.fivebroz.android.data.Stream? = null, subLangs: List<String> = listOf("ara"), quality: String? = null) {
    com.fivebroz.android.Notify.askWhenUseful(ctx)
    DownloadService.enqueue(
        ctx,
        OfflineItem(
            videoId = videoId, metaId = metaId, type = type, name = name, label = label, poster = poster, status = "waiting",
            // a file picked by hand (the download sheet), else the service picks the best
            url = pick?.url, infoHash = pick?.takeIf { it.url == null }?.infoHash, fileIdx = pick?.fileIdx,
            subLangs = subLangs, filename = pick?.filename, quality = quality,
        ),
    )
}

/** Free and total bytes where downloads are kept (this device's storage). */
fun storageOf(ctx: android.content.Context): Pair<Long, Long> = runCatching {
    val f = android.os.StatFs(Offline.dir(ctx).path)
    f.availableBytes to f.totalBytes
}.getOrDefault(0L to 0L)

/** Bytes already taken by finished and running downloads. */
fun usedByDownloads(ctx: android.content.Context): Long =
    runCatching { Offline.dir(ctx).walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)

fun gbText(b: Long): String = when {
    b >= 1_000_000_000L -> "⁦" + String.format(java.util.Locale.US, "%.1f GB", b / 1e9) + "⁩"
    else -> "⁦" + "${b / 1_000_000L} MB" + "⁩"
}

/** "2.52 GB" / "870 MB" as shown on a source, in bytes. */
fun sizeBytesOf(size: String?): Long? {
    val m = Regex("""(\d+(?:\.\d+)?)\s*(GB|MB)""", RegexOption.IGNORE_CASE).find(size ?: return null) ?: return null
    val v = m.groupValues[1].toDoubleOrNull() ?: return null
    return (v * if (m.groupValues[2].equals("GB", true)) 1e9 else 1e6).toLong()
}

/**
 * The device's storage as one bar: what downloads take, what else is used, and what is free;
 * with [need] (the download about to start) the part it would take is shown in gold, and red when it doesn't fit.
 */
@Composable
fun StorageBar(need: Long? = null, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var st by remember { mutableStateOf(0L to 0L) }
    var mine by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            st = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { storageOf(ctx) }
            mine = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { usedByDownloads(ctx) }
            delay(4000)
        }
    }
    val (free, total) = st
    if (total <= 0) return
    val fits = need == null || need <= free
    // under 5 GB free the device is nearly full: say so before anyone tries
    val low = free < 5_000_000_000L
    val other = (total - free - mine).coerceAtLeast(0)
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("التخزين", style = MaterialTheme.typography.labelLarge, color = C.Paper.copy(alpha = 0.85f), modifier = Modifier.weight(1f))
            Text("فاضي ${gbText(free)} من ${gbText(total)}", style = MaterialTheme.typography.labelMedium, color = if (low) Color(0xFFF2C46B) else C.Muted)
        }
        VSpace(6.dp)
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f))) {
            val n = if (need != null && need > 0) minOf(need, free) else 0L
            val parts = listOf(
                other to (if (low) Color(0xFFF2C46B).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.28f)),
                mine to C.Paper,
                n to (if (fits) Color(0xFFF2C46B) else Color(0xFFE5484D)),
                (free - n).coerceAtLeast(0) to Color.Transparent,
            )
            parts.forEach { (b, c) -> if (b > 0) Box(Modifier.weight(b.toFloat().coerceAtLeast(total / 250f)).fillMaxHeight().background(c)) }
        }
        VSpace(6.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (mine > 0) Legend(C.Paper, "تنزيلاتك ${gbText(mine)}")
            if (need != null && need > 0) Legend(if (fits) Color(0xFFF2C46B) else Color(0xFFE5484D), "هذا التنزيل ${gbText(need)}")
        }
        if (fits && low) {
            VSpace(6.dp)
            Text("جهازك قرب يمتلي، الباقي يكفي حلقة أو حلقتين بالكثير. فضّي مساحة قبل تنزّل موسم.", color = Color(0xFFF2C46B), style = MaterialTheme.typography.labelMedium)
        }
        // full or nearly: straight to the device's own storage screen to make room
        if (low || !fits) {
            VSpace(8.dp)
            GoldButton("فضّي مساحة", { openStorage(ctx) }, filled = false, icon = Icons.Trash)
        }
        if (!fits) {
            VSpace(6.dp)
            Text("المساحة ما تكفي. احذف شي من «التنزيلات» أو اختر جودة أقل.", color = Color(0xFFFF8A8D), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(text, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelSmall, color = C.Muted)
    }
}

/** One thing the travel plan would download. */
private data class TripPick(val item: com.fivebroz.android.data.Preview, val videoId: String, val label: String, val minutes: Int, val bytes: Long?)

/** "45 min" / "1h 50min" / "110" → minutes */
private fun minutesOf(runtime: String?, fallback: Int): Int {
    if (runtime.isNullOrBlank()) return fallback
    val h = Regex("""(\d+)\s*h""").find(runtime)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val m = Regex("""(\d+)\s*m""").find(runtime)?.groupValues?.get(1)?.toIntOrNull()
        ?: runtime.trim().toIntOrNull()?.takeIf { h == 0 } ?: 0
    return (h * 60 + m).takeIf { it in 10..400 } ?: fallback
}

/**
 * «جهّزني للسفر»: when you leave and how many hours you want to watch; it picks what you're in the middle of
 * (the next episodes, the film you started), then films from «قائمتي», in one quality; says what it weighs,
 * whether it will be down before you leave at this speed, and if it fits on the device.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TravelSheet(isTv: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var leaveIn by remember { mutableStateOf(3) } // hours
    var watchHours by remember { mutableStateOf(4) }
    var quality by remember { mutableStateOf("720p") }
    var plan by remember { mutableStateOf<List<TripPick>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(com.fivebroz.android.data.Prefs.lastDownloadSpeed) }

    // the plan is worked out again whenever an answer changes
    LaunchedEffect(watchHours, quality) {
        busy = true
        plan = null
        plan = runCatching { tripPlan(ctx, watchHours * 60, quality) }.getOrDefault(emptyList())
        if (speed <= 0) speed = runCatching { measureSpeed(plan.orEmpty()) }.getOrDefault(0L)
        busy = false
    }
    val p = plan
    val total = p?.sumOf { it.bytes ?: (it.minutes * 60L * qualityRate(quality)) } ?: 0L
    val secs = if (speed > 0) total / speed else 0L
    val inTime = speed > 0 && secs <= leaveIn * 3600L
    val fits = total <= storageOf(ctx).first

    val body: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        Column(Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text("نختار لك من اللي تتابعه (الحلقات الجاية، والفيلم اللي بديته)، وبعدها أفلام من «قائمتي».", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
            VSpace(14.dp)
            Text("متى طالع؟", style = MaterialTheme.typography.labelLarge)
            VSpace(8.dp)
            Chips(listOf(1 to "بعد ساعة", 2 to "بعد ساعتين", 3 to "بعد 3 ساعات", 6 to "بعد 6 ساعات", 12 to "بكرة الصبح"), leaveIn) { leaveIn = it }
            VSpace(14.dp)
            Text("كم ساعة تبي تشاهد؟", style = MaterialTheme.typography.labelLarge)
            VSpace(8.dp)
            Chips(listOf(2 to "ساعتين", 4 to "4 ساعات", 6 to "6 ساعات", 10 to "10 ساعات"), watchHours) { watchHours = it }
            VSpace(14.dp)
            Text("الجودة", style = MaterialTheme.typography.labelLarge)
            VSpace(8.dp)
            Chips(listOf("1080p" to "1080p", "720p" to "720p · أخف", "SD" to "أقل · الأخف"), quality) { quality = it }
            VSpace(16.dp)
            when {
                busy || p == null -> repeat(3) { Skeleton(Modifier.fillMaxWidth().height(48.dp).padding(bottom = 8.dp)) }
                p.isEmpty() -> Text("ما لقينا شي تتابعه أو في «قائمتي» ينفع ننزّله. نزّل من صفحة أي فيلم أو مسلسل.", color = C.Muted)
                else -> {
                    Text("${p.size} · قرابة ${p.sumOf { it.minutes } / 60} ساعات مشاهدة · ${gbText(total)}", style = MaterialTheme.typography.titleSmall)
                    VSpace(8.dp)
                    p.forEach { t ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Img(t.item.poster, Modifier.width(36.dp).height(54.dp).clip(RoundedCornerShape(6.dp)))
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(t.item.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (t.label.isNotBlank()) Text(t.label, color = C.Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                            Text(t.bytes?.let { gbText(it) } ?: "~${gbText(t.minutes * 60L * qualityRate(quality))}", color = C.Muted, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
        if (!p.isNullOrEmpty()) {
            VSpace(10.dp)
            val good = Color(0xFF7BE39B)
            val amber = Color(0xFFF2C46B)
            Text(
                when {
                    speed <= 0 -> "ما قدرنا نقيس سرعة النت الحين."
                    inTime -> "يلحق ينزل قبل موعدك: ${leftText(secs).removePrefix("باقي ")} تقريباً بسرعة ${speedText(speed)}."
                    else -> "ما يلحق كله قبل موعدك: يبي ${leftText(secs).removePrefix("باقي ")} بسرعة ${speedText(speed)}. اختر جودة أقل أو ساعات أقل."
                },
                color = if (speed > 0 && inTime) good else amber, style = MaterialTheme.typography.labelLarge,
            )
            VSpace(10.dp)
            StorageBar(total)
            VSpace(12.dp)
            GoldButton(
                if (!fits) "المساحة ما تكفي" else "نزّلها كلها · ${gbText(total)}",
                {
                    if (fits) scope.launch {
                        com.fivebroz.android.data.Prefs.travelDeadline = System.currentTimeMillis() + leaveIn * 3_600_000L
                        p.forEach { t -> downloadForOffline(ctx, t.item.type, t.item.id, t.item.name, t.item.poster, t.videoId, t.label, null, listOf("ara"), quality) }
                        onClose()
                    }
                },
                Modifier.fillMaxWidth().alpha(if (fits) 1f else 0.45f), fill = true,
            )
        }
    }
    if (isTv) {
        androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(C.Ink950.copy(alpha = 0.6f))) {
                Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(560.dp).background(C.Ink900).padding(28.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("جهّزني للسفر", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        GoldButton("إغلاق", onClose, filled = false)
                    }
                    VSpace(14.dp)
                    body()
                }
            }
        }
    } else {
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, containerColor = C.Ink900) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                Text("جهّزني للسفر", style = MaterialTheme.typography.titleLarge)
                VSpace(12.dp)
                body()
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(options: List<Pair<T, String>>, chosen: T, onPick: (T) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) ->
            val on = v == chosen
            Focusable({ onPick(v) }, Modifier, RoundedCornerShape(50), lift = 1.04f) {
                Text(
                    label,
                    Modifier.background(if (on) C.Paper else C.Ink800, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 8.dp),
                    color = if (on) C.Ink950 else C.Paper, style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/** Bytes a second of video, roughly, when a file's size isn't known. */
private fun qualityRate(q: String): Long = when (q) { "4K" -> 2_000_000L; "1080p" -> 450_000L; "720p" -> 220_000L; else -> 120_000L }

private suspend fun tripPlan(ctx: android.content.Context, minutes: Int, quality: String): List<TripPick> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val have = Offline.all(ctx).map { it.videoId }.toSet()
    val out = mutableListOf<TripPick>()
    var sum = 0
    // what's being watched: the next episodes of a series, a film started
    for (r in com.fivebroz.android.data.Db.continueWatching()) {
        if (sum >= minutes) break
        if (r.item.type == "series") {
            val d = com.fivebroz.android.data.Api.detail("series", r.item.id) ?: continue
            val today = java.time.LocalDate.now().toString()
            val eps = d.episodes.filter { it.season > 0 && (it.released?.let { x -> x <= today } ?: true) }.sortedWith(compareBy({ it.season }, { it.episode }))
            var i = eps.indexOfFirst { it.id == r.videoId }.coerceAtLeast(0)
            if (r.progress > 0.9f) i++
            val each = minutesOf(d.runtime, 40)
            while (i < eps.size && sum < minutes) {
                val e = eps[i++]
                if (e.id in have) continue
                out += TripPick(d.base, e.id, "م${e.season} ح${e.episode}" + if (e.title.isNotBlank()) " — ${e.title}" else "", each, null)
                sum += each
            }
        } else if (r.videoId !in have) {
            val d = com.fivebroz.android.data.Api.detail("movie", r.item.id)
            val m = minutesOf(d?.runtime, 110)
            out += TripPick(d?.base ?: r.item, r.videoId, "", m, null); sum += m
        }
    }
    // then films kept for later
    if (sum < minutes) for (f in com.fivebroz.android.data.Db.library().filter { it.type == "movie" }) {
        if (sum >= minutes) break
        if (f.id in have || out.any { it.videoId == f.id }) continue
        val d = com.fivebroz.android.data.Api.detail("movie", f.id)
        val m = minutesOf(d?.runtime, 110)
        out += TripPick(d?.base ?: f, f.id, "", m, null); sum += m
    }
    // each one's real size in that quality, where the sources tell it
    kotlinx.coroutines.coroutineScope {
        out.map { t ->
            async {
                val ranked = runCatching { com.fivebroz.android.player.rank(com.fivebroz.android.data.Api.streams(t.item.type, t.videoId), isTv = false) }.getOrDefault(emptyList())
                val pick = ranked.firstOrNull { com.fivebroz.android.player.bucketOf(it.quality) == quality } ?: ranked.firstOrNull()
                t.copy(bytes = sizeBytesOf(pick?.size))
            }
        }.map { it.await() }
    }
}

/** A few seconds of one real file, to know this network's speed before promising a time. */
private suspend fun measureSpeed(plan: List<TripPick>): Long = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val t = plan.firstOrNull() ?: return@withContext 0L
    val url = com.fivebroz.android.player.rank(com.fivebroz.android.data.Api.streams(t.item.type, t.videoId), isTv = false).firstOrNull { it.stream.url != null }?.stream?.url
        ?: return@withContext 0L
    val req = okhttp3.Request.Builder().url(url).header("Range", "bytes=0-40000000").build()
    com.fivebroz.android.data.Net.client.newCall(req).execute().use { r ->
        val inp = r.body?.byteStream() ?: return@withContext 0L
        val buf = ByteArray(256 * 1024)
        val start = System.currentTimeMillis()
        var got = 0L
        while (System.currentTimeMillis() - start < 4000) {
            val n = inp.read(buf); if (n < 0) break; got += n
        }
        val ms = (System.currentTimeMillis() - start).coerceAtLeast(1)
        (got * 1000 / ms).also { if (it > 0) com.fivebroz.android.data.Prefs.lastDownloadSpeed = it }
    }
}

/** Before a download starts: how long it should take at this device's last speed (with what's already queued). */
@Composable
fun TimeHint(need: Long?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val speed = com.fivebroz.android.data.Prefs.lastDownloadSpeed
    if (need == null || need <= 0 || speed <= 0) return
    val queued = remember { Offline.all(ctx).filter { it.status != "done" }.sumOf { x -> if (x.total > 0) (x.total - x.bytes).coerceAtLeast(0) else 0L } }
    Text(
        "يخلص تقريباً بعد ${leftText((need + queued) / speed).removePrefix("باقي ")} بسرعة نتك (${speedText(speed)})" + if (queued > 0) "، بعد اللي بالطابور" else "",
        modifier, color = C.Muted, style = MaterialTheme.typography.labelMedium,
    )
}

/**
 * The device's own place to make room: the «free up space» screen where the phone has one (Files by
 * Google, a Samsung's storage care), else the storage settings, else the settings.
 */
fun openStorage(ctx: android.content.Context) {
    val tries = listOf(
        android.content.Intent("android.os.storage.action.MANAGE_STORAGE"),
        android.content.Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        android.content.Intent(android.provider.Settings.ACTION_SETTINGS),
    )
    for (i in tries) {
        val ok = runCatching { ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (ok) return
    }
}
