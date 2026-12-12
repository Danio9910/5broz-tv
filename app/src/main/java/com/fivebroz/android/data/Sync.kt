package com.fivebroz.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Per-profile sync between the family's devices: live favourites (ordered)
 * and subtitle settings. Profiles themselves and watch progress already sync
 * through their own tables; this covers what used to live only on one device.
 *
 * The blob travels through /api/profiles (action sync-get/sync-put, house
 * token required) into the profile_sync table. Until that table exists the
 * server answers "unavailable" and everything here is a quiet no-op — the
 * device keeps working locally exactly as before.
 *
 * Conflict rule: last write wins by the time of the change on the device
 * that made it. A device syncing for the first time never loses favourites:
 * if it has some and the server has some, they merge (union) once.
 */
object Sync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var applying = false
    private var pushJob: Job? = null

    private fun pid(): String? = Prefs.profileId?.takeIf { it.isNotBlank() && it != "guest" }

    /** A synced setting changed on this device: stamp it and push soon (debounced). */
    fun dirty() {
        if (applying) return
        val p = pid() ?: return
        Prefs.syncTs = System.currentTimeMillis()
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(2_000)
            runCatching { Db.syncPut(p, blob()) }
        }
    }

    /** Pull at startup / profile choice, merge, and push if this device is newer. */
    fun pull() {
        val p = pid() ?: return
        scope.launch {
            runCatching {
                val (remote, unavailable) = Db.syncGet(p)
                if (unavailable) return@runCatching
                val localTs = Prefs.syncTs
                if (remote == null) {
                    // First device to sync seeds the server — only if it has
                    // something worth keeping, so an empty phone cannot claim
                    // the profile before the TV with the real favourites.
                    if (Live.favourites().isNotEmpty()) {
                        if (localTs == 0L) Prefs.syncTs = System.currentTimeMillis()
                        Db.syncPut(p, blob())
                    }
                    return@runCatching
                }
                val remoteTs = remote.optLong("_ts", 0)
                when {
                    localTs == 0L && Live.favourites().isNotEmpty() -> {
                        // First sync on a device that already has favourites:
                        // merge once (union, this device's order first), take
                        // the server's subtitle settings, then push the merge.
                        val merged = (Live.favourites() + favOf(remote)).distinct()
                        apply(remote, keepFav = merged)
                        Prefs.syncTs = System.currentTimeMillis()
                        Db.syncPut(p, blob())
                    }
                    remoteTs > localTs -> apply(remote)
                    localTs > remoteTs -> Db.syncPut(p, blob())
                }
            }
        }
    }

    private fun favOf(data: JSONObject): List<Long> {
        val arr = data.optJSONArray("liveFav") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optLong(it).takeIf { n -> n > 0 } }
    }

    private fun blob(): JSONObject = JSONObject()
        .put("liveFav", JSONArray(Live.favourites()))
        .put(
            "sub",
            JSONObject()
                .put("lang", Prefs.subLang)
                .put("scale", Prefs.subScale.toDouble())
                .put("font", Prefs.subFont)
                .put("color", Prefs.subColor)
                .put("box", Prefs.subBox)
                .put("pos", Prefs.subPos.toDouble())
                .put("second", Prefs.subSecond)
                .put("pausePicking", Prefs.subPausePicking),
        )
        .put("_ts", Prefs.syncTs)

    private fun apply(data: JSONObject, keepFav: List<Long>? = null) {
        applying = true
        try {
            Live.setFavourites(keepFav ?: favOf(data))
            data.optJSONObject("sub")?.let { s ->
                s.str("lang")?.let { Prefs.subLang = it }
                if (s.has("scale")) Prefs.subScale = s.optDouble("scale", 1.1).toFloat()
                s.str("font")?.let { Prefs.subFont = it }
                s.str("color")?.let { Prefs.subColor = it }
                if (s.has("box")) Prefs.subBox = s.optBoolean("box")
                if (s.has("pos")) Prefs.subPos = s.optDouble("pos", 0.08).toFloat()
                if (s.has("second")) Prefs.subSecond = s.optBoolean("second")
                if (s.has("pausePicking")) Prefs.subPausePicking = s.optBoolean("pausePicking")
            }
            Prefs.syncTs = data.optLong("_ts", System.currentTimeMillis())
        } finally {
            applying = false
        }
    }
}
