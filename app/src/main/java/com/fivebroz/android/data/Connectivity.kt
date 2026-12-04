package com.fivebroz.android.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Is there internet? Watched once for the whole app: a quiet bar says so when it goes, and when
 * it comes back the screens that failed load again by themselves ([back] ticks).
 */
object Connectivity {
    var online by mutableStateOf(true)
        private set
    /** Ticks each time the connection comes back: screens key their loading on it. */
    var back by mutableIntStateOf(0)
        private set

    private var cm: ConnectivityManager? = null

    fun start(ctx: Context) {
        val m = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        cm = m
        online = now()
        runCatching {
            m.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = set(c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                override fun onAvailable(n: Network) = set(now())
                override fun onLost(n: Network) = set(now())
            })
        }
    }

    /** "Try again": look again right now (and reload if it is back). */
    fun check() = set(now(), force = true)

    private fun now(): Boolean {
        val m = cm ?: return true
        val c = m.getNetworkCapabilities(m.activeNetwork) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun set(v: Boolean, force: Boolean = false) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (v && (!online || force)) back++
            online = v
        }
    }
}
