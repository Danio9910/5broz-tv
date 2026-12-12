package com.fivebroz.android.data

import android.content.Context

/**
 * Last known state of each outside source the app depends on (football server,
 * IPTV guide, alert checks, update check): when it last answered, whether it
 * worked, how long it took, and a short Arabic reason when it didn't. Shown in
 * Settings → «حالة المصادر» so a failure is visible and explainable inside the
 * app instead of a silent empty screen. Kept on the device only.
 */
object SourceHealth {

    data class Entry(val at: Long, val ok: Boolean, val detail: String, val ms: Long)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("5broz.health", Context.MODE_PRIVATE)

    fun record(ctx: Context, source: String, ok: Boolean, detail: String, ms: Long = -1) {
        runCatching {
            sp(ctx).edit()
                .putLong("$source.at", System.currentTimeMillis())
                .putBoolean("$source.ok", ok)
                .putString("$source.detail", detail.take(160))
                .putLong("$source.ms", ms)
                .apply()
        }
    }

    fun read(ctx: Context, source: String): Entry? {
        val at = sp(ctx).getLong("$source.at", 0L)
        if (at == 0L) return null
        return Entry(
            at = at,
            ok = sp(ctx).getBoolean("$source.ok", false),
            detail = sp(ctx).getString("$source.detail", "") ?: "",
            ms = sp(ctx).getLong("$source.ms", -1L),
        )
    }

    /** Sources in display order: key to Arabic label. */
    val sources = listOf(
        "football" to "خادم كرة القدم (النتائج والإحصائيات)",
        "football-alerts" to "فحص تنبيهات الأهداف",
        "live-guide" to "دليل قنوات المباشر",
        "update" to "فحص تحديث التطبيق",
    )
}

/**
 * One Arabic sentence for a failure: what happened (the cause) and the next
 * step worth trying. Never a raw exception, never English, never blame.
 * Pure mapping so it is unit-tested.
 */
object ArabicErrors {

    fun describe(kind: String, raw: String? = null): String {
        val r = (raw ?: "").lowercase()
        return when {
            kind == "channel" ->
                "القناة ما ردّت من مزوّدك. جرّب «أعد المحاولة»، وإذا تكرّر جرّب قناة ثانية أو شيّك على اشتراكك وعدد الاتصالات."
            kind == "lineup" && ("401" in r || "403" in r || "unauthorized" in r) ->
                "مزوّدك رفض بيانات الدخول. السبب غالباً انتهاء الاشتراك أو غلط في كلمة المرور — حدّث بياناتك من «مباشر»."
            kind == "lineup" ->
                "ما قدرنا نجيب القنوات من مزوّدك. السبب غالباً انقطاع النت أو توقف خادم المزوّد — تأكد من النت واضغط تحديث."
            kind == "football" ->
                "ما وصلت بيانات المباريات من الخادم. السبب غالباً انقطاع النت أو نفاد حصة مصدر النتائج اليوم — جرّب بعد شوي، والجدول المحفوظ يبقى ظاهر."
            kind == "guide" ->
                "دليل البرامج ما وصل من مزوّدك، فالقنوات تشتغل بدون جدول. جرّب التحديث، وإذا استمر شيّك على اشتراكك."
            kind == "update" ->
                "ما قدرنا نتحقق من التحديث. السبب غالباً انقطاع النت — جرّب مرة ثانية وانت متصل."
            "timeout" in r || "timed out" in r ->
                "الخادم تأخر في الرد. تأكد من قوة النت وجرّب مرة ثانية."
            "unknownhost" in r || "unable to resolve" in r || "network" in r ->
                "ما فيه اتصال بالنت يوصل للخادم. تأكد من الشبكة وجرّب مرة ثانية."
            else ->
                "صارت مشكلة غير متوقعة. جرّب مرة ثانية، وإذا تكرّرت أعد فتح التطبيق."
        }
    }
}
