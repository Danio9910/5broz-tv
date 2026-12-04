package com.fivebroz.android.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.tvprovider.media.tv.PreviewChannelHelper
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import java.net.URLEncoder

/**
 * Android TV / Google TV "Continue watching" row on the home screen:
 * what a profile is in the middle of shows up there and opens straight into the title.
 */
object WatchNext {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("watchnext", Context.MODE_PRIVATE)

    fun deepLink(type: String, metaId: String): Uri =
        Uri.parse("fivebroz://title/$type/${URLEncoder.encode(metaId, "UTF-8")}")

    /** Straight back into the player at the episode and second left off (no title page on the way). */
    fun playLink(type: String, metaId: String, videoId: String, name: String, label: String, poster: String?): Uri =
        Uri.Builder().scheme("fivebroz").authority("play")
            .appendQueryParameter("type", type).appendQueryParameter("metaId", metaId)
            .appendQueryParameter("videoId", videoId).appendQueryParameter("name", name)
            .appendQueryParameter("label", label).apply { poster?.let { appendQueryParameter("poster", it) } }
            .build()

    private fun dismissed(ctx: Context) = prefs(ctx).getStringSet("dismissed", emptySet())!!

    /**
     * The row follows the profile's "كمّل" (also what was watched on the phone or the web): what is
     * there is published or refreshed, what is finished or belongs to another profile goes. A card
     * the viewer removed from the TV's row stays away until it is watched again.
     */
    fun sync(ctx: Context, items: List<com.fivebroz.android.data.ResumeItem>) {
        runCatching {
            val sp = prefs(ctx)
            // cards the viewer took off the row themselves (the system marks them not browsable)
            val gone = mutableSetOf<String>()
            ctx.contentResolver.query(TvContractCompat.WatchNextPrograms.CONTENT_URI, null, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val p = WatchNextProgram.fromCursor(c)
                    if (!p.isBrowsable) p.internalProviderId?.let(gone::add)
                }
            }
            if (gone.isNotEmpty()) sp.edit().putStringSet("dismissed", dismissed(ctx) + gone).apply()
            val keep = items.take(12).filter { it.item.id !in dismissed(ctx) }
            val wanted = keep.map { it.item.id }.toSet()
            sp.all.keys.filter { it != "dismissed" && it !in wanted }.forEach { remove(ctx, it) }
            keep.forEach { r ->
                val label = r.item.badge ?: ""
                val dur = 100_000L
                update(ctx, r.item.type, r.item.id, r.item.name, label, r.item.poster, (r.progress * dur / 1000).toLong(), dur / 1000, r.videoId, fromSync = true)
            }
        }.onFailure { Log.w("5broz", "watch next sync: ${it.message}") }
    }

    fun update(
        ctx: Context,
        type: String,
        metaId: String,
        name: String,
        episodeLabel: String,
        poster: String?,
        positionSec: Long,
        durationSec: Long,
        videoId: String = metaId,
        fromSync: Boolean = false,
    ) {
        try {
            // watched again: a card the viewer had removed may come back
            if (!fromSync && metaId in dismissed(ctx)) prefs(ctx).edit().putStringSet("dismissed", dismissed(ctx) - metaId).apply()
            val finished = durationSec > 0 && positionSec >= durationSec * 0.92
            val sp = prefs(ctx)
            val existing = sp.getLong(metaId, -1L)
            if (finished && type != "series") {
                remove(ctx, metaId)
                return
            }
            val b = WatchNextProgram.Builder()
                .setType(if (type == "series") TvContractCompat.PreviewPrograms.TYPE_TV_EPISODE else TvContractCompat.PreviewPrograms.TYPE_MOVIE)
                .setWatchNextType(
                    if (finished) TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT
                    else TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
                )
                .setLastEngagementTimeUtcMillis(System.currentTimeMillis())
                .setTitle(name)
                .setIntentUri(if (finished) deepLink(type, metaId) else playLink(type, metaId, videoId, name, episodeLabel, poster))
                .setInternalProviderId(metaId)
            if (episodeLabel.isNotBlank()) b.setEpisodeTitle(episodeLabel)
            if (!finished && durationSec > 0) {
                b.setLastPlaybackPositionMillis((positionSec * 1000).toInt())
                b.setDurationMillis((durationSec * 1000).toInt())
            }
            poster?.let {
                b.setPosterArtUri(Uri.parse(it))
                b.setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_2_3)
            }
            val helper = PreviewChannelHelper(ctx)
            val program = b.build()
            if (existing > 0) {
                helper.updateWatchNextProgram(program, existing)
                Log.i("5broz", "watch next updated id=$existing pos=$positionSec")
            } else {
                val id = helper.publishWatchNextProgram(program)
                if (id > 0) sp.edit().putLong(metaId, id).apply()
                Log.i("5broz", "watch next published id=$id pos=$positionSec")
            }
        } catch (e: Exception) {
            Log.w("5broz", "watch next: ${e.message}")
        }
    }

    fun remove(ctx: Context, metaId: String) {
        val sp = prefs(ctx)
        val id = sp.getLong(metaId, -1L)
        if (id <= 0) return
        runCatching { ctx.contentResolver.delete(TvContractCompat.buildWatchNextProgramUri(id), null, null) }
        sp.edit().remove(metaId).apply()
    }
}
