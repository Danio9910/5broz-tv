package com.fivebroz.android

import android.content.Intent
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.fivebroz.android.data.Prefs
import com.fivebroz.android.ui.AppNav
import com.fivebroz.android.ui.C
import com.fivebroz.android.ui.FiveBrozTheme
import com.fivebroz.android.ui.LocalIsTablet
import com.fivebroz.android.ui.LocalIsTv

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Draw behind the status bar like native streaming apps; screens pad themselves.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.rgb(10, 10, 11)),
        )
        Prefs.init(applicationContext)
        com.fivebroz.android.data.Live.init(applicationContext)
        com.fivebroz.android.data.Football.init(applicationContext)
        // Parse the sport caches off the main thread at startup, so entering
        // «المباشر والكرة» paints instantly instead of freezing on JSON parsing.
        com.fivebroz.android.data.Sync.pull() // profile favourites + subtitle settings from other devices
        lifecycleScope.launch {
            com.fivebroz.android.data.Live.warmCaches()
            com.fivebroz.android.data.Football.warmMatches()
        }
        com.fivebroz.android.ui.Look.load()
        // Start the torrent engine's network while the person is still browsing.
        com.fivebroz.android.player.StreamPrefetch.warmEngine(this)
        // Daily check for new episodes of followed series; refresh the home-screen widget.
        // (WorkManager opens a database: done off the main thread, after the first screen.)
        val app = applicationContext
        Thread {
            Thread.sleep(3000)
            runCatching {
                NewEpisodesWorker.schedule(app); ContinueWidget.refresh(app)
                if (Prefs.footballAlerts) com.fivebroz.android.data.FootballAlerts.schedule(app)
            }
        }.start()
        // A title link (TV home screen) only opens for a device that's already set up.
        // Benchmark builds only (CI comparisons): start as the guest profile with no access-code screen.
        if (BuildConfig.BENCH && intent?.getBooleanExtra("bench", false) == true) {
            Prefs.gatePassed = true
            if (Prefs.profileId == null) { Prefs.profileId = "guest"; Prefs.profileName = "اختبار" }
        }
        takeRemoteLink(intent)
        // Passed the access code before household tokens existed: once the server issues them,
        // ask for the code one more time (the answer brings this device its token).
        if (Prefs.gatePassed && Prefs.houseToken.isBlank() && !BuildConfig.BENCH) {
            lifecycleScope.launch {
                val h = com.fivebroz.android.data.Api.health()
                if (h?.house == true && Prefs.houseToken.isBlank()) {
                    Prefs.gatePassed = false
                    recreate()
                }
            }
        }
        if (intent?.data != null && (!Prefs.gatePassed || Prefs.profileId == null)) intent = intent.setData(null)
        // Debug builds (CI): play a local test file with a given subtitle, to check automatic timing.
        val d = intent?.data
        if (BuildConfig.DEBUG && d?.scheme == "fivebroz" && d.host == "test-play") {
            startActivity(
                android.content.Intent(this, com.fivebroz.android.player.PlayerActivity::class.java)
                    .putExtra("type", "movie").putExtra("metaId", "test").putExtra("name", "Test")
                    .putExtra("videoId", "test-" + (d.getQueryParameter("id") ?: "1")).putExtra("label", "")
                    .putExtra("testUrl", d.getQueryParameter("url")).putExtra("testSub", d.getQueryParameter("sub"))
                    .putExtra("testAddSub", d.getQueryParameter("add"))
                    .putExtra("testHear", d.getQueryParameter("hear") != null),
            )
            intent = intent.setData(null)
        }
        // Phones browse upright like other streaming apps (the player rotates on its own).
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) &&
            !packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) &&
            resources.configuration.smallestScreenWidthDp < 600
        ) {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        val isTv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            !packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)

        setContent {
            // Arabic-first: the whole interface is right-to-left regardless of device language.
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalIsTv provides isTv,
                LocalIsTablet provides (!isTv && resources.configuration.smallestScreenWidthDp >= 600),
            ) {
                FiveBrozTheme {
                    Box(Modifier.fillMaxSize().background(C.Ink950)) {
                        AppNav()
                        com.fivebroz.android.ui.ToastHost(
                            Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 120.dp, start = 16.dp, end = 16.dp),
                        )
                        var intro by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(savedInstanceState == null) }
                        if (false && intro) com.fivebroz.android.ui.LaunchIntro { intro = false }
                    }
                }
            }
        }
    }

    /**
     * Remote rescue: Compose only receives keys while something is focused, so
     * one lost focus used to kill the remote across the whole platform. If an
     * arrow/OK arrives with nothing focused, plant focus (see RemoteFocus)
     * and swallow the press so it doesn't also click what it just focused.
     */
    private val rescuedKeys = mutableSetOf<Int>()
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val dir = when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_UP -> androidx.compose.ui.focus.FocusDirection.Up
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> androidx.compose.ui.focus.FocusDirection.Down
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> androidx.compose.ui.focus.FocusDirection.Left
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> androidx.compose.ui.focus.FocusDirection.Right
            android.view.KeyEvent.KEYCODE_DPAD_CENTER,
            android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> androidx.compose.ui.focus.FocusDirection.Down
            else -> null
        }
        if (dir != null) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                com.fivebroz.android.ui.RemoteFocus.focused <= 0 &&
                com.fivebroz.android.ui.RemoteFocus.rescue?.invoke(dir) == true
            ) {
                rescuedKeys += event.keyCode
                return true
            }
            if (event.action == android.view.KeyEvent.ACTION_UP && rescuedKeys.remove(event.keyCode)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeRemoteLink(intent)
    }

    /** fivebroz://remote/<tv id> (from the code on a TV screen): open that TV's remote. */
    private fun takeRemoteLink(i: Intent?) {
        val d = i?.data ?: return
        // A card in the TV's "Continue watching" row: back into the player where it was left.
        if (d.scheme == "fivebroz" && d.host == "play" && Prefs.gatePassed && Prefs.profileId != null) {
            val videoId = d.getQueryParameter("videoId") ?: return
            com.fivebroz.android.player.PlayerActivity.start(
                this,
                com.fivebroz.android.player.PlayArgs(
                    type = d.getQueryParameter("type") ?: "movie",
                    metaId = d.getQueryParameter("metaId") ?: videoId,
                    name = d.getQueryParameter("name") ?: "",
                    poster = d.getQueryParameter("poster"),
                    videoId = videoId,
                    label = d.getQueryParameter("label") ?: "",
                ),
            )
            i.data = null
            return
        }
        // test builds: fivebroz://testnotify posts the «جرّب إشعار» banner (the TV run checks whether it shows)
        if (d.scheme == "fivebroz" && d.host == "testnotify") {
            com.fivebroz.android.player.DownloadService.testNotify(this)
            i.data = null
            return
        }
        // test builds: a film that «just finished downloading», to see the ✓ on the tab and the note on screen
        if (com.fivebroz.android.BuildConfig.DEBUG && d.scheme == "fivebroz" && d.host == "testdone") {
            com.fivebroz.android.data.Offline.put(
                this,
                com.fivebroz.android.data.OfflineItem(
                    videoId = d.getQueryParameter("video") ?: "test-done", metaId = "tt0111161", type = "movie", name = "الخلاص من شاوشانك", label = "", poster = null,
                    status = "done", progress = 1f, total = 1_600_000_000L, doneAt = System.currentTimeMillis(), path = d.getQueryParameter("path"),
                ),
            )
            i.data = null
            return
        }
        if (com.fivebroz.android.BuildConfig.DEBUG && d.scheme == "fivebroz" && d.host == "testclear") {
            com.fivebroz.android.data.Offline.remove(this, d.getQueryParameter("video") ?: "test-done")
            i.data = null
            return
        }
        // test builds only: a fake IPTV server the tests run (the real login is never in a test)
        if (com.fivebroz.android.BuildConfig.DEBUG && d.scheme == "fivebroz" && d.host == "testlive") {
            com.fivebroz.android.data.Live.save(
                com.fivebroz.android.data.Live.Login(d.getQueryParameter("server") ?: "", d.getQueryParameter("user") ?: "", d.getQueryParameter("pass") ?: ""),
            )
            i.data = null
            return
        }
        if (d.scheme == "fivebroz" && d.host == "remote") {
            com.fivebroz.android.ui.PendingRemote.tv = d.pathSegments.firstOrNull()
            i.data = null
        }
    }

}
