package com.fivebroz.android.data

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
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
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.fivebroz.android.MainActivity
import com.fivebroz.android.R
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.concurrent.TimeUnit

/**
 * Strict football alerts, exactly as Adnan scoped them:
 *
 * - One reminder 15 minutes before a match ONLY when he selected that match
 *   himself on its card, or when one of his favourite teams plays.
 * - Goal alerts ONLY for his favourite teams, checked about every two
 *   minutes inside their live window (the house server caches live scores
 *   for two minutes, so faster polling would only burn the family quota).
 * - No general kickoff alerts for followed leagues or other teams. The old
 *   15-minute periodic check announced kickoffs up to ~18 minutes late;
 *   that behaviour is removed, not merely retimed.
 *
 * The 15-minute reminder is an AlarmManager alarm at kickoff-15:00 from the
 * schedule kept on the device: exact when Android allows exact alarms for
 * this app, otherwise the closest inexact window Android permits (which the
 * system may still batch/defer, especially in deep Doze or when the OEM
 * kills the app; Settings says so and offers the exact-alarm permission).
 * Simultaneous reminders are grouped into ONE notification.
 */
object FootballAlerts {

    private const val CHANNEL = "football"
    private const val WORK = "football-alerts"
    private const val GOAL_WORK = "football-goal-checks"
    const val PRE_MS = 15 * 60_000L
    private const val GROUP_ID = 5_150_015

    data class Alert(val kind: String, val match: Football.Match)

    // ---- strict scope ----

    private fun normTeam(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase().replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+(fc|cf|sc|afc|club)$"), "").trim()

    /** A favourite-team match: one side is a team this profile follows. */
    fun isFavourite(m: Football.Match, teams: List<Football.Team>): Boolean {
        if (teams.isEmpty()) return false
        val fav = teams.map { normTeam(it.name) }.toSet()
        return normTeam(m.home) in fav || normTeam(m.away) in fav
    }

    /** Pre-match reminder scope: manually selected OR favourite team. Nothing else. */
    fun preEligible(m: Football.Match, teams: List<Football.Team>, selectedIds: Set<Long>): Boolean =
        m.id in selectedIds || isFavourite(m, teams)

    /**
     * Goal decision only. Kickoff is deliberately absent: general kickoff
     * alerts were cancelled by Adnan; the only pre-match alert is the
     * 15-minute reminder for selected/favourite matches (see [preDue]).
     */
    fun diff(
        seen: Map<Long, Pair<Int, Int>>,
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
        }
        return out
    }

    /** Matches whose 15-minute reminder is due at [now] and not yet announced. */
    fun preDue(
        matches: List<Football.Match>,
        announced: Set<Long>,
        now: Long,
    ): List<Football.Match> = matches.filter {
        it.id !in announced && !it.finished &&
            now >= it.start - PRE_MS && now < it.start + 5 * 60_000L
    }.sortedBy { it.start }

    /** Is a favourite team live or about to play, per the kept schedule? (No network.) */
    fun goalWindowOpen(matches: List<Football.Match>, now: Long): Boolean =
        matches.any { !it.finished && now >= it.start - 5 * 60_000L && now <= it.start + 150 * 60_000L }

    // ---- manually selected matches (per profile, snapshot kept on device) ----

    private fun sp(ctx: Context) = ctx.getSharedPreferences("5broz.fbalerts", Context.MODE_PRIVATE)
    private fun profileKey(): String =
        runCatching { Prefs.profileId }.getOrNull()?.takeIf { it.isNotBlank() } ?: "device"

    fun selectedMatches(ctx: Context): List<Football.Match> {
        val raw = sp(ctx).getString("selected.${profileKey()}", "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val now = System.currentTimeMillis()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { j ->
                Football.Match(
                    id = j.optLong("id"), leagueId = j.optLong("leagueId"),
                    leagueName = j.optString("league"), home = j.optString("home"),
                    away = j.optString("away"), homeBadge = null, awayBadge = null,
                    start = j.optLong("start"), homeScore = null, awayScore = null,
                    status = "NS", venue = j.optString("venue"), round = "",
                    apiId = j.optLong("apiId"),
                )
            }
        }.filter { it.start > now - 3 * 3600_000L }
    }

    fun isSelected(ctx: Context, matchId: Long): Boolean =
        selectedMatches(ctx).any { it.id == matchId }

    /** Toggle the bell on a match card. Returns the new selected state. */
    fun toggleSelected(ctx: Context, m: Football.Match): Boolean {
        val cur = selectedMatches(ctx).toMutableList()
        val on = cur.none { it.id == m.id }
        if (on) cur += m else cur.removeAll { it.id == m.id }
        val arr = JSONArray()
        cur.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("leagueId", it.leagueId)
                    .put("league", it.leagueName).put("home", it.home).put("away", it.away)
                    .put("start", it.start).put("venue", it.venue).put("apiId", it.apiId),
            )
        }
        sp(ctx).edit().putString("selected.${profileKey()}", arr.toString()).apply()
        if (on) {
            Prefs.footballAlerts = true
            schedule(ctx)
        } else {
            rescheduleAlarms(ctx)
        }
        return on
    }

    // ---- scheduling ----

    fun exactAlarmsAllowed(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun schedule(ctx: Context) {
        // Safety net only: refresh the kept schedule and re-arm alarms.
        // It never announces a kickoff by itself.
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
        rescheduleAlarms(ctx)
        maybeStartGoalChecks(ctx, 0)
    }

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
        WorkManager.getInstance(ctx).cancelUniqueWork(GOAL_WORK)
        cancelAlarms(ctx)
    }

    /** All matches that may ever alert: selected snapshots + favourite-team fixtures kept on device. */
    private fun alertPool(ctx: Context): List<Football.Match> {
        Prefs.init(ctx); Football.init(ctx)
        val teams = Football.followedTeams()
        val selected = selectedMatches(ctx)
        val selectedIds = selected.map { it.id }.toSet()
        val kept = runCatching { Football.cachedMatches() }.getOrDefault(emptyList())
        return (selected + kept.filter { preEligible(it, teams, selectedIds) })
            .distinctBy { it.id }
    }

    private fun alarmPending(ctx: Context, code: Int, kind: String, at: Long): PendingIntent {
        val intent = Intent(ctx, FootballAlertReceiver::class.java)
            .setAction("com.fivebroz.FOOTBALL_ALERT.$kind.$at")
            .putExtra("kind", kind)
            .putExtra("at", at)
        return PendingIntent.getBroadcast(
            ctx, code, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelAlarms(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val raw = sp(ctx).getString("alarms", "") ?: ""
        raw.split(";").forEach { part ->
            val f = part.split(":")
            if (f.size == 3) {
                val code = f[0].toIntOrNull() ?: return@forEach
                runCatching { am.cancel(alarmPending(ctx, code, f[1], f[2].toLongOrNull() ?: 0L)) }
            }
        }
        sp(ctx).edit().putString("alarms", "").apply()
    }

    /**
     * Arm one alarm per distinct reminder minute (simultaneous matches share
     * it and are grouped into one notification), plus a silent kickoff alarm
     * for favourite teams that starts the two-minute goal checks on time.
     */
    fun rescheduleAlarms(ctx: Context) {
        cancelAlarms(ctx)
        if (!Prefs.footballAlerts) return
        val now = System.currentTimeMillis()
        val teams = Football.followedTeams()
        val pool = alertPool(ctx).filter { !it.finished && it.start > now - 60_000L }
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val exact = exactAlarmsAllowed(ctx)
        val armed = ArrayList<String>()
        var code = 51_000

        fun arm(kind: String, at: Long) {
            if (at <= now) return
            val pending = alarmPending(ctx, code, kind, at)
            val ok = runCatching {
                if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                else am.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000L, pending)
                true
            }.getOrDefault(false)
            if (ok) armed += "$code:$kind:$at"
            code++
        }

        // 15 minutes before selected / favourite-team matches (next 14 days).
        pool.filter { it.start - PRE_MS > now && it.start < now + 14 * 86_400_000L }
            .map { it.start - PRE_MS }.distinct().sorted().take(60)
            .forEach { arm("pre", it) }
        // Silent start of goal checks at favourite-team kickoff (no notification).
        pool.filter { isFavourite(it, teams) && it.start > now && it.start < now + 14 * 86_400_000L }
            .map { it.start }.distinct().sorted().take(60)
            .forEach { arm("goals", it) }

        sp(ctx).edit().putString("alarms", armed.joinToString(";")).apply()
    }

    /** Chain of ~2-minute goal checks, only while a favourite team is in its window. */
    fun maybeStartGoalChecks(ctx: Context, delayMs: Long) {
        if (!Prefs.footballAlerts) return
        val teams = Football.followedTeams()
        if (teams.isEmpty()) return
        val now = System.currentTimeMillis()
        val fav = alertPool(ctx).filter { isFavourite(it, teams) }
        if (!goalWindowOpen(fav, now + delayMs)) return
        val req = OneTimeWorkRequestBuilder<FootballGoalWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(ctx)
            .enqueueUniqueWork(GOAL_WORK, ExistingWorkPolicy.REPLACE, req)
    }

    // ---- persisted state ----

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

    fun preAnnounced(ctx: Context): Set<Long> =
        (sp(ctx).getString("pre", "") ?: "").split(",").mapNotNull { it.toLongOrNull() }.toSet()

    private fun save(ctx: Context, seen: Map<Long, Pair<Int, Int>>, pre: Set<Long>, now: Long) {
        val scores = seen.entries.toList().takeLast(60)
            .joinToString(";") { "${it.key}:${it.value.first}:${it.value.second}" }
        sp(ctx).edit()
            .putString("scores", scores)
            .putString("pre", pre.toList().takeLast(60).joinToString(","))
            .putLong("lastCheck", now)
            .apply()
    }

    fun lastCheck(ctx: Context): Long = sp(ctx).getLong("lastCheck", 0L)

    /** Goal check for favourite-team matches only; callers must filter, we re-filter here. */
    fun check(ctx: Context, matches: List<Football.Match>, now: Long = System.currentTimeMillis()) {
        Prefs.init(ctx); Football.init(ctx)
        val teams = Football.followedTeams()
        val fav = matches.filter { isFavourite(it, teams) }
        if (fav.isEmpty()) return
        val seen = seenScores(ctx).toMutableMap()
        val alerts = diff(seen, fav, now)
        if (alerts.isNotEmpty()) notifyGrouped(ctx, alerts)
        for (m in fav) {
            val hs = m.homeScore; val aw = m.awayScore
            if (hs != null && aw != null) seen[m.id] = hs to aw
        }
        save(ctx, seen, preAnnounced(ctx), now)
    }

    /** Fire due 15-minute reminders from the kept schedule. No network needed. */
    fun firePreReminders(ctx: Context, now: Long = System.currentTimeMillis()) {
        if (!Prefs.footballAlerts) return
        val due = preDue(alertPool(ctx), preAnnounced(ctx), now)
        if (due.isEmpty()) return
        notifyGrouped(ctx, due.map { Alert("pre", it) })
        val pre = preAnnounced(ctx) + due.map { it.id }
        save(ctx, seenScores(ctx), pre, now)
    }

    // ---- notification (simultaneous alerts = ONE grouped notification) ----

    private fun line(alert: Alert): Pair<String, String> {
        val m = alert.match
        val home = Football.shortTeam(m.home)
        val away = Football.shortTeam(m.away)
        val league = Football.leagueLabel(m.leagueId, m.leagueName)
        return when (alert.kind) {
            "goal" -> {
                val minute = if (m.minute > 0) " · الدقيقة ⁦${m.minute}⁩" else ""
                "هدف! $home ${Football.scoreText(m.homeScore ?: 0, m.awayScore ?: 0)} $away" to (league + minute)
            }
            else -> {
                val mins = ((m.start - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
                val whenText = if (mins <= 0) "تبدأ الحين" else "تبدأ بعد ⁦$mins⁩ دقيقة"
                "$whenText: $home × $away" to league
            }
        }
    }

    private fun notifyGrouped(ctx: Context, alerts: List<Alert>) {
        if (alerts.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "كرة القدم", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "تنبيه قبل مبارياتك المختارة وفريقك المفضل بـ15 دقيقة، وأهداف فريقك المفضل"
                },
            )
        }
        val lines = alerts.map { line(it) }
        val open = PendingIntent.getActivity(
            ctx, 51_500,
            Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_5)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setGroup("football-alerts")
        if (alerts.size == 1) {
            builder.setContentTitle(lines[0].first).setContentText(lines[0].second)
        } else {
            val allPre = alerts.all { it.kind == "pre" }
            val allGoal = alerts.all { it.kind == "goal" }
            builder
                .setContentTitle(
                    when {
                        allPre -> "تبدأ بعد 15 دقيقة: ⁦${alerts.size}⁩ مباريات"
                        allGoal -> "أهداف فريقك المفضل: ⁦${alerts.size}⁩"
                        else -> "تنبيهات كرة القدم: ⁦${alerts.size}⁩"
                    },
                )
                .setContentText(lines.joinToString(" · ") { it.first })
                .setStyle(
                    NotificationCompat.InboxStyle().also { style ->
                        lines.forEach { style.addLine("${it.first} — ${it.second}") }
                    },
                )
                .setGroupSummary(true)
        }
        runCatching { NotificationManagerCompat.from(ctx).notify(GROUP_ID, builder.build()) }
    }
}

/** Alarm entry point: 15-minute reminder, or silent start of goal checks. */
class FootballAlertReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx); Football.init(ctx)
        if (!Prefs.footballAlerts) return
        when (intent.getStringExtra("kind")) {
            "pre" -> FootballAlerts.firePreReminders(ctx)
            "goals" -> FootballAlerts.maybeStartGoalChecks(ctx, 0)
        }
        FootballAlerts.rescheduleAlarms(ctx)
    }
}

/** Re-arm alarms after reboot / app update / clock change (alarms do not survive reboot). */
class FootballBootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx); Football.init(ctx)
        if (Prefs.footballAlerts) FootballAlerts.schedule(ctx)
    }
}

/** Two-minute goal checks while a favourite team plays. Battery/network constrained. */
class FootballGoalWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Prefs.init(ctx); Football.init(ctx)
        if (!Prefs.footballAlerts || Prefs.profileId == null) return Result.success()
        val teams = Football.followedTeams()
        if (teams.isEmpty()) return Result.success()
        val now = System.currentTimeMillis()
        val keptFav = Football.cachedMatches().filter { FootballAlerts.isFavourite(it, teams) }
        if (!FootballAlerts.goalWindowOpen(keptFav, now)) return Result.success()

        val live = runCatching { Football.liveScores(Football.followedLeagues()) }
            .getOrDefault(emptyList())
            .filter { FootballAlerts.isFavourite(it, teams) }
        if (live.isNotEmpty()) FootballAlerts.check(ctx, live, now)
        SourceHealth.record(
            ctx, "football-alerts", live.isNotEmpty(),
            if (live.isNotEmpty()) "فحص أهداف فريقك المفضل: ${live.size} مباراة"
            else "ما وصلت نتائج مباشرة من الخادم",
            0,
        )
        // Next check in about two minutes while the window stays open.
        if (FootballAlerts.goalWindowOpen(keptFav, now + 120_000L)) {
            FootballAlerts.maybeStartGoalChecks(ctx, 120_000L)
        }
        return Result.success()
    }
}

/**
 * Safety net every 15 minutes: refresh the kept schedule at most every six
 * hours, re-arm the exact 15-minute alarms, and catch a due reminder if an
 * alarm was deferred. It never announces general kickoffs.
 */
class FootballAlertsWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Prefs.init(ctx); Football.init(ctx)
        if (!Prefs.footballAlerts || Prefs.profileId == null) return Result.success()
        val now = System.currentTimeMillis()
        val sp = ctx.getSharedPreferences("5broz.fbalerts", Context.MODE_PRIVATE)
        if (now - sp.getLong("fixturesAt", 0L) > 6 * 3600_000L) {
            runCatching { Football.matches(Football.followedLeagues(), Football.followedTeams()) {} }
            sp.edit().putLong("fixturesAt", now).apply()
        }
        FootballAlerts.firePreReminders(ctx, now)
        FootballAlerts.rescheduleAlarms(ctx)
        FootballAlerts.maybeStartGoalChecks(ctx, 0)
        return Result.success()
    }
}
