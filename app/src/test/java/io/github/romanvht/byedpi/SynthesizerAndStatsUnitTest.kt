package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.data.EngineStats
import io.github.romanvht.byedpi.data.GroupStats
import io.github.romanvht.byedpi.utility.BlobUtils
import io.github.romanvht.byedpi.utility.CheckStatus
import io.github.romanvht.byedpi.utility.SiteCheckUtils
import io.github.romanvht.byedpi.utility.SmartStrategySynthesizer
import io.github.romanvht.byedpi.utility.UdpCheckUtils
import io.github.romanvht.byedpi.utility.shellSplit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException

class SynthesizerAndStatsUnitTest {

    // ---- UdpCheckUtils: STUN ----

    @Test
    fun stunBindingRequestAndResponseValidation() {
        val txId = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
        val req = UdpCheckUtils.buildStunBindingRequest(txId)

        assertEquals(20, req.size)
        assertEquals(0x00.toByte(), req[0])
        assertEquals(0x01.toByte(), req[1])
        assertEquals(0x00.toByte(), req[2])
        assertEquals(0x00.toByte(), req[3])
        // Magic cookie 0x2112A442
        assertArrayEquals(byteArrayOf(0x21, 0x12, 0xA4.toByte(), 0x42), req.copyOfRange(4, 8))
        assertArrayEquals(txId, req.copyOfRange(8, 20))

        // Valid Binding Success Response (0x0101) with 12-byte XOR-MAPPED-ADDRESS attribute
        val validResp = ByteArray(32).apply {
            this[0] = 0x01
            this[1] = 0x01
            this[2] = 0x00
            this[3] = 0x0C // 12 bytes of attributes
            this[4] = 0x21
            this[5] = 0x12
            this[6] = 0xA4.toByte()
            this[7] = 0x42
            System.arraycopy(txId, 0, this, 8, 12)
        }
        assertTrue(UdpCheckUtils.isValidStunResponse(validResp, validResp.size, txId))

        // Wrong transaction ID
        val wrongTx = validResp.copyOf().apply { this[19] = 99 }
        assertFalse(UdpCheckUtils.isValidStunResponse(wrongTx, wrongTx.size, txId))

        // Wrong magic cookie
        val wrongCookie = validResp.copyOf().apply { this[5] = 0x00 }
        assertFalse(UdpCheckUtils.isValidStunResponse(wrongCookie, wrongCookie.size, txId))

        // Wrong message type (Error Response 0x0111)
        val errorResp = validResp.copyOf().apply { this[1] = 0x11 }
        assertFalse(UdpCheckUtils.isValidStunResponse(errorResp, errorResp.size, txId))

        // Truncated packet
        assertFalse(UdpCheckUtils.isValidStunResponse(validResp, 19, txId))
        assertFalse(UdpCheckUtils.isValidStunResponse(validResp, 24, txId))
    }

    // ---- UdpCheckUtils: QUIC ----

    @Test
    fun quicInitialProbeAndServerResponseRecognition() {
        val dcid = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte())
        val probe = UdpCheckUtils.buildQuicInitialProbe(dcid)

        assertEquals(1200, probe.size)
        // Header Form = 1, Fixed Bit = 1, Packet Type = Initial (00)
        assertEquals(0xC0, probe[0].toInt() and 0xF0)
        // QUIC v1 version 0x00000001
        assertArrayEquals(byteArrayOf(0x00, 0x00, 0x00, 0x01), probe.copyOfRange(1, 5))
        // DCID len and bytes
        assertEquals(8, probe[5].toInt() and 0xFF)
        assertArrayEquals(dcid, probe.copyOfRange(6, 14))
        // SCID len = 0, Token len = 0
        assertEquals(0, probe[14].toInt() and 0xFF)
        assertEquals(0, probe[15].toInt() and 0xFF)

        // QUIC v1 Initial response
        val v1Initial = ByteArray(64).apply {
            this[0] = 0xC0.toByte()
            this[4] = 0x01
            this[5] = 8
            this[14] = 8
        }
        assertTrue(UdpCheckUtils.isQuicServerResponse(v1Initial, v1Initial.size))

        // QUIC v1 Retry response (type = 3 -> 0xF0)
        val v1Retry = ByteArray(48).apply {
            this[0] = 0xF0.toByte()
            this[4] = 0x01
            this[5] = 8
            this[14] = 4
        }
        assertTrue(UdpCheckUtils.isQuicServerResponse(v1Retry, v1Retry.size))

        // QUIC v2 Initial response (ver = 0x6b3343cf, Initial type = 1 -> 0xD0)
        val v2Initial = ByteArray(64).apply {
            this[0] = 0xD0.toByte()
            this[1] = 0x6B
            this[2] = 0x33
            this[3] = 0x43
            this[4] = 0xCF.toByte()
            this[5] = 8
            this[14] = 8
        }
        assertTrue(UdpCheckUtils.isQuicServerResponse(v2Initial, v2Initial.size))

        // Version Negotiation (ver = 0x00000000, supported versions = [v1, v2])
        val versionNeg = ByteArray(7 + 8 + 8 + 8).apply {
            this[0] = 0x80.toByte()
            // version = 0
            this[5] = 8
            this[14] = 8
            // supported version 1
            this[26] = 0x01
            // supported version 2
            this[27] = 0x6B
            this[28] = 0x33
            this[29] = 0x43
            this[30] = 0xCF.toByte()
        }
        assertTrue(UdpCheckUtils.isQuicServerResponse(versionNeg, versionNeg.size))

        // Reject STUN packet (Long header bit 7 == 0)
        val stunPkt = UdpCheckUtils.buildStunBindingRequest(ByteArray(12))
        assertFalse(UdpCheckUtils.isQuicServerResponse(stunPkt, stunPkt.size))

        // Reject unknown version
        val badVer = ByteArray(32).apply {
            this[0] = 0xC0.toByte()
            this[1] = 0xDE.toByte()
            this[2] = 0xAD.toByte()
            this[3] = 0xBE.toByte()
            this[4] = 0xEF.toByte()
            this[5] = 4
            this[10] = 4
        }
        assertFalse(UdpCheckUtils.isQuicServerResponse(badVer, badVer.size))

        // Reject too short
        assertFalse(UdpCheckUtils.isQuicServerResponse(ByteArray(6), 6))
    }

    // ---- UdpCheckUtils: SOCKS5 UDP Wrap / Unwrap ----

    @Test
    fun socks5UdpWrapAndUnwrapIpv4Ipv6AndEdgeCases() {
        val payload = "hello-quic-stun".toByteArray()

        // IPv4 round-trip
        val ipv4 = byteArrayOf(142.toByte(), 250.toByte(), 74.toByte(), 14)
        val wrapped4 = UdpCheckUtils.wrapSocks5Udp(ipv4, 19302, payload)
        assertEquals(10 + payload.size, wrapped4.size)
        assertEquals(0x00.toByte(), wrapped4[0])
        assertEquals(0x00.toByte(), wrapped4[1])
        assertEquals(0x00.toByte(), wrapped4[2])
        assertEquals(0x01.toByte(), wrapped4[3]) // ATYP IPv4
        assertArrayEquals(ipv4, wrapped4.copyOfRange(4, 8))
        assertEquals(((19302 ushr 8) and 0xFF).toByte(), wrapped4[8])
        assertEquals((19302 and 0xFF).toByte(), wrapped4[9])
        assertArrayEquals(payload, UdpCheckUtils.unwrapSocks5Udp(wrapped4, wrapped4.size))

        // IPv6 round-trip
        val ipv6 = ByteArray(16).apply {
            this[0] = 0x20
            this[1] = 0x01
            this[15] = 0x01
        }
        val wrapped6 = UdpCheckUtils.wrapSocks5Udp(ipv6, 443, payload)
        assertEquals(22 + payload.size, wrapped6.size)
        assertEquals(0x04.toByte(), wrapped6[3]) // ATYP IPv6
        assertArrayEquals(payload, UdpCheckUtils.unwrapSocks5Udp(wrapped6, wrapped6.size))

        // Domain ATYP (0x03) unwrap
        val domain = "a.co".toByteArray()
        val domainPacket = byteArrayOf(0, 0, 0, 3, domain.size.toByte()) + domain + byteArrayOf(0x01, 0xBB.toByte()) + payload
        assertArrayEquals(payload, UdpCheckUtils.unwrapSocks5Udp(domainPacket, domainPacket.size))

        // Reject fragmented packet (FRAG != 0)
        val fragmented = wrapped4.copyOf().apply { this[2] = 0x01 }
        assertNull(UdpCheckUtils.unwrapSocks5Udp(fragmented, fragmented.size))

        // Reject non-zero RSV
        val badRsv = wrapped4.copyOf().apply { this[0] = 0x05 }
        assertNull(UdpCheckUtils.unwrapSocks5Udp(badRsv, badRsv.size))

        // Reject unknown ATYP and truncated buffers
        val badAtyp = wrapped4.copyOf().apply { this[3] = 0x09 }
        assertNull(UdpCheckUtils.unwrapSocks5Udp(badAtyp, badAtyp.size))
        assertNull(UdpCheckUtils.unwrapSocks5Udp(wrapped4, 9))
    }

    // ---- SmartStrategySynthesizer.composeStrategy ----

    @Test
    fun composeStrategyUsesAnBeforeUdpGroupsAndValidMultiGroupSyntax() {
        val youtubeTcp = "-o1 -s1+s -d3+s -r1+sl"
        val generalTcp = "-r1+sl -s0+sd -s3+sd -s-1+se"
        val fallbackTcp = "-n www.google.com -Qr,d -l {blob:tls_google} -f-1 -t6 -r1+sl -s0+sl"
        val quicGroup = SmartStrategySynthesizer.QUIC_CANDIDATES.first().second
        val discordGroup = SmartStrategySynthesizer.DISCORD_UDP_GROUP

        val cmd = SmartStrategySynthesizer.composeStrategy(
            youtubeTcp = youtubeTcp,
            generalTcp = generalTcp,
            generalFallbackTcp = fallbackTcp,
            quicGroup = quicGroup,
            discordUdpGroup = discordGroup,
        )

        val tokens = shellSplit(cmd)
        assertTrue(tokens.isNotEmpty())
        assertEquals("-T1.5:16384", tokens[0])
        assertEquals("-W0.8:2:16384", tokens[1])
        assertEquals("--host-cache", tokens[2])

        // Verify UDP groups (-Kq and -Kd) each have -An immediately before them
        val kqIndex = tokens.indexOf("-Kq")
        val kdIndex = tokens.indexOf("-Kd")
        assertTrue("Expected -Kq in composed command: $cmd", kqIndex > 0)
        assertTrue("Expected -Kd in composed command: $cmd", kdIndex > 0)
        assertEquals("Expected -An right before -Kq", "-An", tokens[kqIndex - 1])
        assertEquals("Expected -An right before -Kd", "-An", tokens[kdIndex - 1])

        // Verify HTTP group is port-80 scoped (-V80) before UDP groups
        val khIndex = tokens.indexOf("-Kh")
        assertTrue("Expected -Kh before -Kq", khIndex in 3 until kqIndex)
        assertEquals("-V80", tokens[khIndex + 1])

        // Verify YouTube host-scoped group has reachable -At,s fallback BEFORE the -An General TCP group
        assertTrue(cmd.contains("-An -Kt -H {listfile:flowseal_google}"))
        assertTrue(cmd.contains("-At,s -Kt -H {listfile:flowseal_google} $generalTcp"))
        assertTrue(cmd.contains("-An -Kt $generalTcp"))
        // Pure TCP SNI-proxy/AI group is guaranteed and precedes TTL-fake fallback
        val pureSniIdx = cmd.indexOf("-At,s -Kt ${SmartStrategySynthesizer.PURE_TCP_SNI_PROXY_GROUP}")
        val ttlFakeIdx = cmd.indexOf("-At,s -Kt $fallbackTcp")
        assertTrue("Expected AI-safe pure TCP group in: $cmd", pureSniIdx > 0)
        assertTrue("Expected TTL-fake fallback after pure TCP group in: $cmd", ttlFakeIdx > pureSniIdx)

        val ytFallbackIdx = cmd.indexOf("-At,s -Kt -H {listfile:flowseal_google}")
        val genStartIdx = cmd.indexOf("-An -Kt $generalTcp")
        assertTrue("YouTube fallback must precede General -An barrier", ytFallbackIdx in 1 until genStartIdx)

        // Verify no syntax glitches and no -Ls reordering
        assertFalse(cmd.contains("-Ls"))
        assertFalse(cmd.contains("-An -An"))
        assertFalse(cmd.contains("-Kt -Kt"))
        assertFalse(cmd.contains("  "))
    }

    @Test
    fun composeStrategyHandlesDropQuicAndIdenticalTcpWinners() {
        val sharedTcp = "-r1+sl -d1 -d0+sl"
        val cmd = SmartStrategySynthesizer.composeStrategy(
            youtubeTcp = "-Kt $sharedTcp",
            generalTcp = sharedTcp,
            generalFallbackTcp = sharedTcp,
            quicGroup = SmartStrategySynthesizer.QUIC_DROP_GROUP,
            discordUdpGroup = SmartStrategySynthesizer.DISCORD_UDP_GROUP,
        )

        val tokens = shellSplit(cmd)
        val kqIdx = tokens.indexOf("-Kq")
        val kuIdx = tokens.indexOf("-Ku")
        val kdIdx = tokens.indexOf("-Kd")
        assertTrue(kqIdx > 0 && tokens[kqIdx - 1] == "-An")
        assertTrue("Expected -Ku -V443 --rst right after --drop-quic", kuIdx > kqIdx && tokens[kuIdx - 1] == "-An")
        assertTrue(kdIdx > kuIdx && tokens[kdIdx - 1] == "-An")
        assertTrue(cmd.contains("-An -Kq --drop-quic -An -Ku -V443 --rst"))
        // Should not emit duplicate -Kt and must include AI-safe pure TCP group
        assertFalse(cmd.contains("-Kt -Kt"))
        assertTrue(cmd.contains("-At,s -Kt ${SmartStrategySynthesizer.PURE_TCP_SNI_PROXY_GROUP}"))
    }

    @Test
    fun allSynthesizerCandidatesExcludeRcvbufAndUseValidBlobs() {
        assertTrue(SmartStrategySynthesizer.YOUTUBE_CANDIDATES.none { it.contains("--rcvbuf") })
        assertTrue(SmartStrategySynthesizer.YOUTUBE_SITES.none { it.startsWith("rr1---sn-") })

        val allTemplates = SmartStrategySynthesizer.YOUTUBE_CANDIDATES +
            SmartStrategySynthesizer.GENERAL_CANDIDATES +
            SmartStrategySynthesizer.QUIC_CANDIDATES.map { it.second } +
            listOf(SmartStrategySynthesizer.DISCORD_UDP_GROUP)

        val blobRegex = Regex("""\{blob:([^}]+)\}""")
        val foundAliases = allTemplates.flatMap { cmd ->
            blobRegex.findAll(cmd).map { it.groupValues[1].trim() }.toList()
        }
        assertTrue(foundAliases.isNotEmpty())
        for (alias in foundAliases) {
            assertTrue("Unknown blob alias '$alias'", BlobUtils.aliases.containsKey(alias.lowercase()))
        }
    }

    // ---- EngineStats.fromJson ----

    @Test
    fun engineStatsFromJsonParsesCamelCaseSnakeCaseAndHandlesErrors() {
        val camelJson = """
            {
              "running": true,
              "version": "17.3-max",
              "totalTcp": 412,
              "totalUdp": 95,
              "ipCacheCount": 18,
              "hostCacheCount": 42,
              "hostCacheHits": 310,
              "autoTtlCount": 11,
              "autoTtlHits": 77,
              "groups": [
                {"id": 0, "calls": 100, "fails": 5, "pri": 10, "comment": "HTTP"},
                {"id": 1, "calls": 200, "fails": 0, "pri": 20, "comment": "YouTube TLS"}
              ]
            }
        """.trimIndent()

        val camel = EngineStats.fromJson(camelJson)
        assertNotNull(camel)
        assertEquals(true, camel!!.running)
        assertEquals("17.3-max", camel.version)
        assertEquals(412L, camel.totalTcp)
        assertEquals(95L, camel.totalUdp)
        assertEquals(18, camel.ipCacheCount)
        assertEquals(42, camel.hostCacheCount)
        assertEquals(310L, camel.hostCacheHits)
        assertEquals(11, camel.autoTtlCount)
        assertEquals(77L, camel.autoTtlHits)
        assertEquals(2, camel.groups.size)
        assertEquals(GroupStats(0, 100, 5, 10, "HTTP"), camel.groups[0])
        assertEquals(95, camel.groups[0].successRatePercent)
        assertEquals(100, camel.groups[1].successRatePercent)

        val snakeJson = """
            {
              "running": 1,
              "version": "17.3-max",
              "total_tcp": 150,
              "total_udp": 33,
              "ip_cache_count": 7,
              "host_cache_count": 19,
              "host_cache_hits": 88,
              "auto_ttl_count": 4,
              "auto_ttl_hits": 21,
              "groups": [
                {"id": 3, "call_count": 50, "fail_count": 25, "priority": 5}
              ]
            }
        """.trimIndent()

        val snake = EngineStats.fromJson(snakeJson)
        assertNotNull(snake)
        assertTrue(snake!!.running)
        assertEquals(150L, snake.totalTcp)
        assertEquals(33L, snake.totalUdp)
        assertEquals(7, snake.ipCacheCount)
        assertEquals(19, snake.hostCacheCount)
        assertEquals(88L, snake.hostCacheHits)
        assertEquals(4, snake.autoTtlCount)
        assertEquals(21L, snake.autoTtlHits)
        assertEquals(1, snake.groups.size)
        assertEquals(50, snake.groups[0].successRatePercent)
        assertEquals("", snake.groups[0].comment)

        // Partial JSON uses safe non-null defaults
        val minimal = EngineStats.fromJson("""{"running": false}""")
        assertNotNull(minimal)
        assertFalse(minimal!!.running)
        assertEquals("", minimal.version)
        assertTrue(minimal.groups.isEmpty())

        // Invalid inputs return null
        assertNull(EngineStats.fromJson(""))
        assertNull(EngineStats.fromJson("   "))
        assertNull(EngineStats.fromJson("{not valid json"))
        assertNull(EngineStats.fromJson("[1, 2, 3]"))
    }

    // ---- SiteCheckUtils: 64KB Streaming Throttle Detector ----

    @Test
    fun siteCheckThrottleClassificationDetects16KbBlock() {
        assertTrue(SiteCheckUtils.isStreamingThrottleCandidate("rr1---sn-4axm-n8vs.googlevideo.com"))
        assertTrue(SiteCheckUtils.isStreamingThrottleCandidate("youtube.com"))
        assertTrue(SiteCheckUtils.isStreamingThrottleCandidate("cloudflare-ech.com"))
        assertTrue(SiteCheckUtils.isStreamingThrottleCandidate("discord.com"))
        assertFalse(SiteCheckUtils.isStreamingThrottleCandidate("example.org"))

        // Classic TSPU 16KB block: timeout or IOException after 16384 bytes (< 65536)
        assertEquals(
            CheckStatus.THROTTLED_16KB,
            SiteCheckUtils.classifyTransferResult(
                bytesRead = 16384L,
                declaredLength = 131072L,
                targetLimit = 65536L,
                readException = SocketTimeoutException("Read timed out"),
                streamingCheck = true,
            ),
        )
        assertEquals(
            CheckStatus.THROTTLED_16KB,
            SiteCheckUtils.classifyTransferResult(
                bytesRead = 18000L,
                declaredLength = -1L,
                targetLimit = 65536L,
                readException = IOException("Connection reset by peer"),
                streamingCheck = true,
            ),
        )

        // Full 64KB transfer succeeds even if declaredLength > 64KB
        assertEquals(
            CheckStatus.OK,
            SiteCheckUtils.classifyTransferResult(
                bytesRead = 65536L,
                declaredLength = 500_000L,
                targetLimit = 65536L,
                readException = null,
                streamingCheck = true,
            ),
        )

        // Small page (< 64KB) that finishes cleanly with exact Content-Length -> OK
        assertEquals(
            CheckStatus.OK,
            SiteCheckUtils.classifyTransferResult(
                bytesRead = 1450L,
                declaredLength = 1450L,
                targetLimit = 1450L,
                readException = null,
                streamingCheck = true,
            ),
        )

        // 0 bytes + timeout -> TIMEOUT; 0 bytes + reset -> RESET
        assertEquals(
            CheckStatus.TIMEOUT,
            SiteCheckUtils.classifyTransferResult(
                bytesRead = 0L,
                declaredLength = -1L,
                targetLimit = 65536L,
                readException = SocketTimeoutException("Read timed out"),
                streamingCheck = true,
            ),
        )
        assertEquals(
            CheckStatus.RESET,
            SiteCheckUtils.classifyTransferResult(
                bytesRead = 0L,
                declaredLength = -1L,
                targetLimit = 65536L,
                readException = SocketException("Connection reset"),
                streamingCheck = true,
            ),
        )
    }
}
