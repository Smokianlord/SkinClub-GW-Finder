package com.smokianlord.skinclubgwfinder.scanner

import kotlinx.coroutines.CompletableDeferred
import java.net.Inet4Address
import java.net.InetAddress

/**
 * How many requests one server gets at once (same rules as the desktop app). The limit halves when the server
 * struggles (a timeout, 429/5xx or an empty page) and grows back by one after a run of good answers.
 */
class ServerLimiter {
    private val lock = Any()
    private val waiting = ArrayDeque<CompletableDeferred<Unit>>()
    private var running = 0
    private var currentLimit = MAX_AT_ONCE
    private var goodAnswers = 0
    private var lastSlowDown = Long.MIN_VALUE / 2

    val limit: Int get() = synchronized(lock) { currentLimit }
    val active: Int get() = synchronized(lock) { running }

    /** Every enter needs exactly one [exit], unless it was cancelled while waiting. */
    suspend fun enter() {
        val turn = synchronized(lock) {
            if (running < currentLimit) {
                running++
                return
            }
            CompletableDeferred<Unit>().also { waiting.addLast(it) }
        }
        try {
            turn.await()
        } catch (e: Throwable) {
            // Cancelled: leave the queue, or hand back the place that was just given.
            val stillWaiting = synchronized(lock) { waiting.remove(turn) }
            if (!stillWaiting) release()
            throw e
        }
    }

    /** True when this answer lowered the limit. */
    fun exit(struggled: Boolean, nowMs: Long = System.nanoTime() / 1_000_000): Boolean {
        var lowered = false
        synchronized(lock) {
            if (struggled) {
                goodAnswers = 0
                // Requests sent together fail together; they count as one sign of trouble.
                if (currentLimit > MIN_AT_ONCE && nowMs - lastSlowDown >= SLOW_DOWN_PAUSE_MS) {
                    currentLimit = maxOf(MIN_AT_ONCE, currentLimit / 2)
                    lastSlowDown = nowMs
                    lowered = true
                }
            } else if (currentLimit < MAX_AT_ONCE && ++goodAnswers >= ANSWERS_TO_GROW) {
                goodAnswers = 0
                currentLimit++
            }
        }
        release()
        return lowered
    }

    /** Gives the place back without judging the server (the request was cancelled). */
    fun release() {
        val next = ArrayList<CompletableDeferred<Unit>>()
        synchronized(lock) {
            running--
            while (running < currentLimit && waiting.isNotEmpty()) {
                running++
                next.add(waiting.removeFirst())
            }
        }
        next.forEach { it.complete(Unit) }
    }

    companion object {
        const val MAX_AT_ONCE = 8
        const val MIN_AT_ONCE = 2
        private const val ANSWERS_TO_GROW = 12
        private const val SLOW_DOWN_PAUSE_MS = 3000L

        private val addresses = HashMap<String, String>()
        private val servers = HashMap<String, ServerLimiter>()

        /**
         * Nearly all creator sites (<name>.club) share one server, so they are counted together by address.
         * Other sites (YouTube, Telegram, Steam, ...) only have the per-site limit: null. Blocking (DNS).
         */
        fun forUrl(url: String): ServerLimiter? {
            val host = GiveawayInfo.hostKey(url)
            if (!host.endsWith(".club", ignoreCase = true)) return null
            val known = synchronized(addresses) { addresses[host] }
            // A failed lookup is tried again next time; until then the site counts as its own server.
            val address = known ?: lookUp(host)?.also { synchronized(addresses) { addresses[host] = it } }
            return forServer(address ?: host)
        }

        fun forServer(address: String): ServerLimiter =
            synchronized(servers) { servers.getOrPut(address) { ServerLimiter() } }

        private fun lookUp(host: String): String? = try {
            InetAddress.getAllByName(host).filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.minOrNull()
        } catch (_: Exception) {
            null
        }
    }
}
