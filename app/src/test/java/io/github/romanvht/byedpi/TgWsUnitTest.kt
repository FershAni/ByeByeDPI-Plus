package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.tgws.TgWsController
import io.github.romanvht.byedpi.tgws.TgWsStats
import io.github.romanvht.byedpi.tgws.TgWsWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TgWsUnitTest {

    @Test
    fun generateSecretProduces32LowercaseHexChars() {
        val s1 = TgWsController.generateSecretHex()
        val s2 = TgWsController.generateSecretHex()
        val hexRegex = Regex("^[0-9a-f]{32}$")
        assertTrue(hexRegex.matches(s1))
        assertTrue(hexRegex.matches(s2))
        assertTrue(s1 != s2)
    }

    @Test
    fun buildFullSecretHandlesStandardAndFakeTls() {
        val secret = "0123456789abcdef0123456789abcdef"
        assertEquals("dd$secret", TgWsController.buildFullSecret(secret, ""))
        assertEquals("dd$secret", TgWsController.buildFullSecret("  $secret  ", "   "))

        // "ya.ru" -> 79 61 2e 72 75
        assertEquals("ee${secret}79612e7275", TgWsController.buildFullSecret(secret, "ya.ru"))
    }

    @Test
    fun buildProxyUriFormatsLoopbackEndpoint() {
        val uri = TgWsController.buildProxyUri(1443, "dd0123456789abcdef0123456789abcdef")
        assertEquals("tg://proxy?server=127.0.0.1&port=1443&secret=dd0123456789abcdef0123456789abcdef", uri)
    }

    @Test
    fun tgWsStatsParsesSummaryLine() {
        val raw = "total=42 active=4 ws=38 tcp_fb=1 cf=35 front=0 bad=0 masked=0 err=2 pool=4 cf_pool=4 up=1.2MB down=8.5MB"
        val parsed = TgWsStats.parse(raw)
        assertEquals(42L, parsed.total)
        assertEquals(4L, parsed.active)
        assertEquals(38L, parsed.ws)
        assertEquals(35L, parsed.cf)
        assertEquals(2L, parsed.errors)
        assertEquals("1.2MB", parsed.upText)
        assertEquals("8.5MB", parsed.downText)

        val empty = TgWsStats.parse(null)
        assertEquals(0L, empty.total)
        assertEquals(0L, empty.active)
    }

    @Test
    fun selectCandidatePortsPrioritizesPreferredAndFallbacks() {
        val ports = TgWsController.selectCandidatePorts(1443)
        assertEquals(1443, ports.first())
        assertTrue(ports.contains(1082))
        assertTrue(ports.distinct().size == ports.size)

        val custom = TgWsController.selectCandidatePorts(2443)
        assertEquals(2443, custom.first())
        assertTrue(custom.contains(1443))
    }

    @Test
    fun watchdogDetectsWedgeStormAndEnforcesCooldown() {
        val wd = TgWsWatchdog(
            windowSize = 4,
            minStormSessions = 8,
            maxAliveInStorm = 1,
            wedgeCooldownMs = 90_000L,
            maxWedgeRestarts = 2,
        )
        // Healthy traffic (active = 3) must never trigger restart even with many sessions
        for (i in 0 until 6) {
            val d = wd.recordStatsSample(TgWsStats(total = (i * 5).toLong(), active = 3), i * 5_000L)
            assertEquals(TgWsWatchdog.Decision.OK, d)
        }

        // Wedge storm: 0..1 active sessions while total grows by 9 in 4 ticks
        wd.resetAll()
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordStatsSample(TgWsStats(total = 10, active = 0), 1_000L))
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordStatsSample(TgWsStats(total = 13, active = 1), 6_000L))
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordStatsSample(TgWsStats(total = 16, active = 0), 11_000L))
        assertEquals(
            TgWsWatchdog.Decision.RESTART_WEDGE_STORM,
            wd.recordStatsSample(TgWsStats(total = 19, active = 1), 16_000L),
        )
        assertEquals(1, wd.wedgeRestarts)

        // Cooldown suppresses immediate second restart within 90s
        for (i in 0 until 4) {
            val d = wd.recordStatsSample(TgWsStats(total = (30 + i * 4).toLong(), active = 0), 30_000L + i * 5_000L)
            assertEquals(TgWsWatchdog.Decision.OK, d)
        }

        // After cooldown (> 106s), storm triggers second restart
        wd.resetWindowOnly()
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordStatsSample(TgWsStats(total = 50, active = 0), 120_000L))
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordStatsSample(TgWsStats(total = 54, active = 0), 125_000L))
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordStatsSample(TgWsStats(total = 58, active = 1), 130_000L))
        assertEquals(
            TgWsWatchdog.Decision.RESTART_WEDGE_STORM,
            wd.recordStatsSample(TgWsStats(total = 62, active = 0), 135_000L),
        )
        assertEquals(2, wd.wedgeRestarts)
    }

    @Test
    fun watchdogDetectsUnresponsiveLocalPortAfterConsecutiveFailures() {
        val wd = TgWsWatchdog(maxProbeFailures = 3, maxHealthRestarts = 2)
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordPortProbe(false))
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordPortProbe(false))
        // Successful probe resets failure counter
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordPortProbe(true))
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordPortProbe(false))
        assertEquals(TgWsWatchdog.Decision.OK, wd.recordPortProbe(false))
        assertEquals(TgWsWatchdog.Decision.RESTART_PORT_UNHEALTHY, wd.recordPortProbe(false))
        assertEquals(1, wd.healthRestarts)
    }
}
