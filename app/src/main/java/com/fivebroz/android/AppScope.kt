package com.fivebroz.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Work started from a menu or sheet that must finish after it closes (remove from «كمّل», add to
 * my list, mark watched). A screen's own scope is cancelled the moment the menu goes away, which
 * dropped the request or reported a success as a failure.
 */
object AppScope : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
