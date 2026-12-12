package com.fivebroz.android.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.fivebroz.android.MainActivity
import com.fivebroz.android.R
import java.util.concurrent.TimeUnit

/**
 * Goal + kickoff alerts for the clubs and leagues this profile follows, with
 * the app closed — honestly, without a paid push service.
 *
 * How it works: WorkManager wakes the app at most every 15 minutes (Android's
 * minimum periodic interval), only with a network connection and a battery
 * that is not low. Before spending any network, the worker checks the matches
 * already kept on the device: if nothing followed is live or about to start,
 * it goes straight back to sleep. Only inside a match window does it ask the
 * house server for live scores (one call, cached upstream, so the family's
 * daily API quota is shared between devices, not burned per phone).
 *
 * What this is NOT: instant push. A goal can be announced up to ~15 minutes
 * late, and Android may defer the check further in deep Doze. The Settings
 * copy says exactly that; nothing here claims otherwise.
 */
object FootballAlerts {

    private const val CHANNEL = "football"
    private const val WORK = "football-alerts"

    /** One alert worth showing, decided by [diff] (pure, unit-tested). */
    data class Alert(val kind: String, val match: Football.Match)

    /**
     * Pure decision: given the scores we last saw ([seen]: matchId -> home to
     * away) and the matches just fetched, which alerts fire? A goal fires only
     * when a score we had already recorded increases — the first sighting of a
     * match never announces goals that happened before we started watching.
     * Kickoff fires once per match (tracked by the caller in [kickedOff]).
     */
    fun diff(
        seen: Map<Long, Pair<Int, Int>>,
        kickedOff: Set<Long>,
        matches: List<Football.Match>,
        now: Long,
    ): List<Alert> {
        val out = ArrayList<Alert>()
        for (m in matches) {
            val hs = m.homeScore; val aw = m.awayScore
            val prev = seen[m.id]
            if (hs != null && aw != null && prev != null && (hs > prev.first || aw > prev.second)) {
                out += Alert("goal", m)
            }
            // Started within the last check window (or is about to): say so once.
            if (m.id !in kickedOff && now >= m.start - 15 * 60_000L && now <= m.start + 20 * 60_000L && !m.finished) {
                out += Alert("kickoff", m)
            }
        }
        return out
    }

    /** Is anything followed live or starting soon, per the kept schedule? (No network.) */
    fun windowOpen(matches: List<Football.Match>, now: Long): Boolean =
        matches.any { !it.finished && now >= it.start - 20 * 60_000L && now <= it.start + 150 * 60_000L }

    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<FootballAlertsWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .build()
        WorkManager.getInstance(ctx)
            .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }

    // ---- persisted state: last scores seen + kickoffs already announced ----
    private fun sp(ctx: Context) = ctx.getSharedPreferences("5broz.fbalerts", Context.MODE_PRIVATE)

    fun seenScores(ctx: Context): Map<Long, Pair<Int, Int>> {
        val raw = sp(ctx).getString("scores", "") ?: ""
        return raw.split(";").mapNotNull { part ->
            val f = part.split(":")
            if (f.size != 3) null else {
                val id = f[0].toLongOrNull(); val h = f[1].toIntOrNull(); val a = f[2].toIntOrNull()
                if (id == null || h == null || a == null) null else id to (h to a)
            }
        }.toMap()
    }

    fun kickedOff(ctx: Context): Set<Long> =
        (sp(ctx).getString("kickoff", "") ?: "").split(",").mapNotNull { it.toLongOrNull() }.toSet()

    private fun save(ctx: Context, seen: Map<Long, Pair<Int, Int>>, kicked: Set<Long>, now: Long) {
        // Keep the state small: only matches from the last day stay remembered.
        val scores = seen.entries.toList().takeLast(60).joinToString(";") { "${it.key}:${it.value.first}:${it.value.second}" }
        sp(ctx).edit()
            .putString("scores", scores)
            .putString("kickoff", kicked.toList().takeLast(60).joinToString(","))
            .putLong("lastCheck", now)
            .apply()
    }

    fun lastCheck(ctx: Context): Long = sp(ctx).getLong("lastCheck", 0L)

    /**
     * Compare [matches] (already filtered to followed clubs/leagues) with what
     * we last saw, announce the differences, and remember the new state.
     * Shared by the background worker and the open football section, so a goal
     * is announced once, not once per surface.
     */
    fun check(ctx: Context, matches: List<Football.Match>, now: Long = System.currentTimeMillis()) {
        if (matches.isEmpty()) return
        val seen = seenScores(ctx).toMutableMap()
        val kicked = kickedOff(ctx).toMutableSet()
        for (alert in diff(seen, kicked, matches, now)) {
            notify(ctx, alert)
            if (alert.kind == "kickoff") kicked += alert.match.id
        }
        for (m in matches) {
            val hs = m.homeScore; val aw = m.awayScore
            if (hs != null && aw != null) seen[m.id] = hs to aw
        }
        save(ctx, seen, kicked, now)
    }

    private fun notify(ctx: Context, alert: Alert) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "كرة القدم", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "أهداف وبداية مباريات أنديتك وبطولاتك"
                },
            )
        }
        val m = alert.match
        val home = Football.shortTeam(m.home)
        val away = Football.shortTeam(m.away)
        val league = Football.leagueLabel(m.leagueId, m.leagueName)
        val minute = if (m.minute > 0) " · الدقيقة ⁦${m.minute}⁩" else ""
        val title: String
        val text: String
        if (alert.kind == "goal") {
            title = "هدف! $home ⁦${m.homeScore ?: 0} – ${m.awayScore ?: 0}⁩ $away"
            text = league + minute
        } else {
            title = if (System.currentTimeMillis() >= m.start) "بدأت المباراة: $home × $away"
            else "تبدأ قريباً: $home × $away"
            text = league
        }
        val open = PendingIntent.getActivity(
            ctx, (m.id % 100_000).toInt(),
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val note = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_5)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        // One notification slot per match+kind: a second goal replaces the first.
        runCatching {
            NotificationManagerCompat.from(ctx)
                .notify(((m.id % 100_000) * 2 + if (alert.kind == "goal") 1 else 0).toInt(), note)
        }
    }
}

/** The 15-minute local check. Sleeps unless a followed match is in its window. */
class FootballAlertsWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val t0 = System.currentTimeMillis()
        Prefs.init(ctx)
        Football.init(ctx)
        if (!Prefs.footballAlerts || Prefs.profileId == null) return Result.success()
        val leagues = Football.followedLeagues()
        val teams = Football.followedTeams()
        if (leagues.isEmpty() && teams.isEmpty()) return Result.success()

        val now = System.currentTimeMillis()
        val leagueIds = leagues.map { it.id }.toSet()
        val teamNames = teams.map { it.name.lowercase() }.toSet()
        fun mine(m: Football.Match): Boolean =
            m.leagueId in leagueIds || m.home.lowercase() in teamNames || m.away.lowercase() in teamNames

        // Battery guard: nothing followed in the window -> no network at all.
        val kept = Football.cachedMatches().filter(::mine)
        if (!FootballAlerts.windowOpen(kept, now)) {
            SourceHealth.record(ctx, "football-alerts", true, "لا مباراة قريبة، ما استهلكنا شبكة", System.currentTimeMillis() - t0)
            return Result.success()
        }
        val live = runCatching { Football.liveScores(leagues) }.getOrDefault(emptyList()).filter(::mine)
        // Kickoff alerts can come from the kept schedule even if live scores lag.
        val pool = (live + kept.filter { now >= it.start - 15 * 60_000L && now <= it.start + 20 * 60_000L })
            .distinctBy { it.id }
        FootballAlerts.check(ctx, pool, now)
        SourceHealth.record(
            ctx, "football-alerts", live.isNotEmpty(),
            if (live.isNotEmpty()) "فحصنا ${live.size} مباراة مباشرة" else "ما وصلت نتائج مباشرة من الخادم",
            System.currentTimeMillis() - t0,
        )
        return Result.success()
    }
}
