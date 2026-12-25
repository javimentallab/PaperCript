package com.javimetallab.shop

import android.os.SystemClock
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private const val POLL_MS = 250L

/** Longest wait for an ad that was told to show and does not. */
private const val APPEAR_MS = 3_000L

/** Lets the ad's closing animation end before the app is drawn. */
private const val SETTLE_MS = 100L

/**
 * Waits for a full-screen ad to be over. Not only through the network's callback: leaving
 * during the ad and coming back from the icon destroys its screen without it. Having our
 * window in front again means it is over. An ad that never gets to cover it is given up too.
 */
suspend fun untilClosed(activity: ComponentActivity, closed: CompletableDeferred<Unit>) {
    val shownAt = SystemClock.elapsedRealtime()
    var covered = false
    while (!closed.isCompleted && !activity.isDestroyed) {
        withTimeoutOrNull(POLL_MS) { closed.await() }
        if (!activity.hasWindowFocus()) covered = true
        else if (covered || SystemClock.elapsedRealtime() - shownAt > APPEAR_MS) break
    }
    delay(SETTLE_MS)
}
