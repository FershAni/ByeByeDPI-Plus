package io.github.romanvht.byedpi.tgws

/**
 * Pure-Kotlin health and Cloudflare wedge-storm watchdog for [TgWsProxyService].
 *
 * Detects two real-world failure modes on mobile networks:
 * 1. Wedge storm: Cloudflare accepts WS connections and immediately closes them
 *    (`ws_close`), causing Telegram to spin up 8+ rapid reconnect attempts with
 *    0-1 surviving sessions. Restarting the native engine picks a fresh CF domain
 *    and resets 429/timeout cooldowns.
 * 2. Local port unresponsive: TCP loopback probe fails 3 times in a row.
 */
internal class TgWsWatchdog(
    private val windowSize: Int = DEFAULT_WINDOW_TICKS,
    private val minStormSessions: Long = DEFAULT_MIN_STORM_SESSIONS,
    private val maxAliveInStorm: Long = DEFAULT_MAX_ALIVE_IN_STORM,
    private val wedgeCooldownMs: Long = DEFAULT_WEDGE_COOLDOWN_MS,
    private val maxWedgeRestarts: Int = DEFAULT_MAX_WEDGE_RESTARTS,
    private val maxProbeFailures: Int = DEFAULT_MAX_PROBE_FAILURES,
    private val maxHealthRestarts: Int = DEFAULT_MAX_HEALTH_RESTARTS,
) {
    enum class Decision {
        OK,
        RESTART_WEDGE_STORM,
        RESTART_PORT_UNHEALTHY,
    }

    private data class Sample(val total: Long, val active: Long)

    private val window = ArrayDeque<Sample>(windowSize + 1)
    private var lastWedgeRestartMs: Long = Long.MIN_VALUE
    var wedgeRestarts: Int = 0
        private set
    var healthRestarts: Int = 0
        private set
    private var consecutiveProbeFailures: Int = 0

    fun resetAll() {
        window.clear()
        lastWedgeRestartMs = Long.MIN_VALUE
        wedgeRestarts = 0
        healthRestarts = 0
        consecutiveProbeFailures = 0
    }

    fun resetWindowOnly() {
        window.clear()
        consecutiveProbeFailures = 0
    }

    fun recordPortProbe(reachable: Boolean): Decision {
        if (reachable) {
            consecutiveProbeFailures = 0
            return Decision.OK
        }
        consecutiveProbeFailures++
        if (consecutiveProbeFailures >= maxProbeFailures && healthRestarts < maxHealthRestarts) {
            consecutiveProbeFailures = 0
            window.clear()
            healthRestarts++
            return Decision.RESTART_PORT_UNHEALTHY
        }
        return Decision.OK
    }

    fun recordStatsSample(stats: TgWsStats, nowMs: Long): Decision {
        // If sessions were reset (e.g. native restart), drop stale samples.
        val prev = window.lastOrNull()
        if (prev != null && stats.total < prev.total) {
            window.clear()
        }

        window.addLast(Sample(total = stats.total, active = stats.active))
        while (window.size > windowSize) {
            window.removeFirst()
        }
        if (window.size < windowSize) return Decision.OK

        val newSessions = window.last().total - window.first().total
        val maxAlive = window.maxOf { it.active }
        if (newSessions < minStormSessions || maxAlive > maxAliveInStorm) {
            return Decision.OK
        }

        val elapsedSinceLast = if (lastWedgeRestartMs == Long.MIN_VALUE) {
            Long.MAX_VALUE
        } else {
            nowMs - lastWedgeRestartMs
        }
        if (elapsedSinceLast < wedgeCooldownMs) return Decision.OK
        if (wedgeRestarts >= maxWedgeRestarts) return Decision.OK

        window.clear()
        wedgeRestarts++
        lastWedgeRestartMs = nowMs
        return Decision.RESTART_WEDGE_STORM
    }

    companion object {
        const val DEFAULT_WINDOW_TICKS = 6
        const val DEFAULT_MIN_STORM_SESSIONS = 8L
        const val DEFAULT_MAX_ALIVE_IN_STORM = 1L
        const val DEFAULT_WEDGE_COOLDOWN_MS = 90_000L
        const val DEFAULT_MAX_WEDGE_RESTARTS = 4
        const val DEFAULT_MAX_PROBE_FAILURES = 3
        const val DEFAULT_MAX_HEALTH_RESTARTS = 6
    }
}
