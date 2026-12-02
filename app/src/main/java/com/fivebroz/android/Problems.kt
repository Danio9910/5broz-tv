package com.fivebroz.android

import android.os.Build
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Net
import com.fivebroz.android.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Something didn't work for someone (a film that wouldn't play, no sources, a subtitle that
 * wouldn't open): noted quietly so it can be looked at and fixed before anyone has to say so.
 * The same problem with the same title is noted once in ten minutes.
 */
object Problems {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val last = HashMap<String, Long>()

    fun report(kind: String, titleId: String?, titleName: String?, detail: String?) {
        if (BuildConfig.DEBUG) return // test runs fail on purpose
        val key = "$kind|$titleId"
        val now = System.currentTimeMillis()
        synchronized(last) {
            if ((last[key] ?: 0L) > now - 10 * 60_000) return
            last[key] = now
        }
        scope.launch {
            runCatching {
                val o = JSONObject()
                    .put("kind", kind)
                    .put("title_id", titleId ?: JSONObject.NULL)
                    .put("title_name", titleName?.take(120) ?: JSONObject.NULL)
                    .put("detail", detail?.take(600) ?: JSONObject.NULL)
                    .put("device", "app ${Build.MANUFACTURER} ${Build.MODEL}".trim())
                    .put("profile_name", Prefs.profileName.ifBlank { JSONObject.NULL })
                    .put("app_version", BuildConfig.VERSION_NAME)
                Net.send("POST", "${Db.URL}/problem_reports", JSONArray().put(o).toString(), Db.headers + mapOf("Prefer" to "return=minimal"))
            }
        }
    }
}
