package com.smokianlord.skinclubgwfinder.background

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The saved list has one writer at a time: the open app, which keeps the list in memory, or a background check
 * while the app is closed. A check that is still running when the app is opened saves nothing, so it can never
 * undo what you do in the app.
 */
class ListGuard {
    private val gate = Mutex()
    private var open = 0
    private var timesOpened = 0L

    @Synchronized fun appOpened() { open++; timesOpened++ }

    /** Only after the app's last change was saved. */
    @Synchronized fun appClosed() { open-- }

    /** Starts a background check: a number to pass to [background], or null while the app is open. */
    @Synchronized fun startCheck(): Long? = if (open > 0) null else timesOpened

    @Synchronized private fun closedSince(check: Long) = open == 0 && timesOpened == check

    /** The app reads the list, after a save that a background check is making right now. */
    suspend fun <T> appLoads(load: suspend () -> T): T = gate.withLock { load() }

    /** Reads or saves the list for a background check. Null, without doing it, when the app was opened meanwhile. */
    suspend fun <T : Any> background(check: Long, work: suspend () -> T): T? = gate.withLock { if (closedSince(check)) work() else null }
}
