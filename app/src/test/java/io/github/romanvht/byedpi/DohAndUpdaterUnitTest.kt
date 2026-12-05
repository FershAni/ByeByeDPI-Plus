package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.core.DnsPacketUtils
import io.github.romanvht.byedpi.core.DnsQuestionKey
import io.github.romanvht.byedpi.core.DohProvider
import io.github.romanvht.byedpi.core.LocalDohServer
import io.github.romanvht.byedpi.utility.FlowsealUpdater
import io.github.romanvht.byedpi.utility.PresetUtils
import io.github.romanvht.byedpi.utility.RuAppBypassUtils
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class DohAndUpdaterUnitTest {

    @Test
    fun parseQuestionKeyStandardDomainNormalized() {
        val query = buildDnsQuery(txId = 0x1234, domain = "WWW.YouTube.COM", qtype = 1, qclass = 1)
        val key = DnsPacketUtils.parseQuestionKey(query, query.size)
        assertEquals(DnsQuestionKey("www.youtube.com", 1, 1), key)
    }

    @Test
    fun parseQuestionKeyRootDomain() {
        val query = buildDnsQuery(txId = 0x0001, domain = ".", qtype = 2, qclass = 1)
        val key = DnsPacketUtils.parseQuestionKey(query, query.size)
        assertEquals(DnsQuestionKey(".", 2, 1), key)
    }

    @Test
    fun parseQuestionKeyCompressedLabels() {
        // Header (12 bytes): QDCOUNT = 1
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x33, 0x44, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        // Offset 12: "api" (4 bytes) + compression pointer to offset 22 (2 bytes) = ends at offset 18
        // QTYPE=28 (AAAA) at 18..19, QCLASS=1 (IN) at 20..21 => suffix starts at offset 22
        out.write(byteArrayOf(3, 'a'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte()))
        out.write(byteArrayOf(0xC0.toByte(), 22))
        out.write(byteArrayOf(0x00, 28, 0x00, 0x01))
        // Offset 22: "Example.COM\0"
        writeLabels(out, "Example.COM")

        val packet = out.toByteArray()
        val key = DnsPacketUtils.parseQuestionKey(packet, packet.size)
        assertEquals(DnsQuestionKey("api.example.com", 28, 1), key)
    }

    @Test
    fun parseQuestionKeyRejectsMalformedAndPointerLoops() {
        // Too short
        assertNull(DnsPacketUtils.parseQuestionKey(ByteArray(11), 11))

        // QDCOUNT = 0
        val emptyQd = ByteArray(12)
        assertNull(DnsPacketUtils.parseQuestionKey(emptyQd, emptyQd.size))

        // Self-referencing pointer loop at offset 12 -> 0xC0 0x0C
        val loopPacket = byteArrayOf(
            0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0xC0.toByte(), 0x0C, 0x00, 0x01, 0x00, 0x01,
        )
        assertNull(DnsPacketUtils.parseQuestionKey(loopPacket, loopPacket.size))

        // Reserved label type 0x40
        val badLabel = byteArrayOf(
            0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x40, 0x00, 0x00, 0x01, 0x00, 0x01,
        )
        assertNull(DnsPacketUtils.parseQuestionKey(badLabel, badLabel.size))
    }

    @Test
    fun extractMinTtlSecondsSelectsMinAndClamps() {
        // Multiple answers: TTL 300 and TTL 75 -> 75
        val multi = buildDnsResponse(
            domain = "example.com",
            answerTtls = listOf(300L, 75L),
            includeOptAdditional = true,
        )
        assertEquals(75, DnsPacketUtils.extractMinTtlSeconds(multi, multi.size))

        // Low TTL clamped to 30
        val low = buildDnsResponse(domain = "example.com", answerTtls = listOf(5L))
        assertEquals(DnsPacketUtils.MIN_TTL_SECONDS, DnsPacketUtils.extractMinTtlSeconds(low, low.size))

        // High TTL clamped to 3600
        val high = buildDnsResponse(domain = "example.com", answerTtls = listOf(86_400L))
        assertEquals(DnsPacketUtils.MAX_TTL_SECONDS, DnsPacketUtils.extractMinTtlSeconds(high, high.size))

        // NXDOMAIN with 0 answers and 1 Authority SOA RR (TTL 180)
        val nxdomain = buildDnsResponse(
            domain = "missing.example.com",
            answerTtls = emptyList(),
            authorityTtls = listOf(180L),
            rcode = 3,
        )
        assertEquals(180, DnsPacketUtils.extractMinTtlSeconds(nxdomain, nxdomain.size))

        // Malformed short buffer defaults safely to MIN_TTL_SECONDS
        assertEquals(DnsPacketUtils.MIN_TTL_SECONDS, DnsPacketUtils.extractMinTtlSeconds(ByteArray(4), 4))
    }

    @Test
    fun rewriteTxIdCopiesWithoutMutatingOriginal() {
        val original = buildDnsResponse(domain = "google.com", answerTtls = listOf(120L))
        original[0] = 0x00
        original[1] = 0x00

        val rewritten = DnsPacketUtils.rewriteTxId(original, 0xAB.toByte(), 0xCD.toByte())

        assertEquals(0x00.toByte(), original[0])
        assertEquals(0x00.toByte(), original[1])
        assertEquals(0xAB.toByte(), rewritten[0])
        assertEquals(0xCD.toByte(), rewritten[1])
        assertArrayEquals(
            original.copyOfRange(2, original.size),
            rewritten.copyOfRange(2, rewritten.size),
        )
    }

    @Test
    fun buildServFailPreservesIdRdAndQuestionSection() {
        val query = buildDnsQuery(
            txId = 0xBEEF,
            domain = "discord.com",
            qtype = 1,
            qclass = 1,
            includeEdnsOpt = true,
        )
        val servFail = DnsPacketUtils.buildServFail(query, query.size)
        assertNotNull(servFail)
        val sf = servFail!!

        // TXID preserved
        assertEquals(0xBE.toByte(), sf[0])
        assertEquals(0xEF.toByte(), sf[1])
        // QR = 1, RD = 1
        assertEquals(0x81.toByte(), sf[2])
        // RA = 1, RCODE = 2 (SERVFAIL)
        assertEquals(0x82.toByte(), sf[3])
        // QDCOUNT = 1, ANCOUNT = NSCOUNT = ARCOUNT = 0 (EDNS0 stripped)
        assertEquals(0x00.toByte(), sf[4])
        assertEquals(0x01.toByte(), sf[5])
        for (i in 6..11) {
            assertEquals(0x00.toByte(), sf[i])
        }
        // Question still parses identically
        assertEquals(DnsQuestionKey("discord.com", 1, 1), DnsPacketUtils.parseQuestionKey(sf, sf.size))

        // Too-short input returns null
        assertNull(DnsPacketUtils.buildServFail(ByteArray(8), 8))
    }

    @Test
    fun dohProviderPresetsAndServerLifecycle() {
        for (preset in listOf(DohProvider.CLOUDFLARE, DohProvider.GOOGLE, DohProvider.QUAD9, DohProvider.ADGUARD)) {
            assertTrue(preset.url.startsWith("https://"))
            assertTrue(preset.bootstrapIps.isNotEmpty())
            assertTrue(preset.sniHost.isNotEmpty())
            assertEquals(preset, DohProvider.fromId(preset.id))
            assertEquals(preset, DohProvider.fromId(preset.name))
        }
        assertEquals(DohProvider.CLOUDFLARE, DohProvider.fromId("unknown"))

        assertEquals(
            listOf(DohProvider.GOOGLE, DohProvider.QUAD9, DohProvider.ADGUARD),
            DohProvider.fallbackProvidersFor(DohProvider.CLOUDFLARE),
        )
        assertEquals(
            listOf(DohProvider.CLOUDFLARE, DohProvider.QUAD9, DohProvider.ADGUARD),
            DohProvider.fallbackProvidersFor(DohProvider.GOOGLE),
        )
        assertEquals(
            listOf(DohProvider.CLOUDFLARE, DohProvider.GOOGLE, DohProvider.QUAD9, DohProvider.ADGUARD),
            DohProvider.fallbackProvidersFor(DohProvider.CUSTOM),
        )

        val server = LocalDohServer(provider = DohProvider.CLOUDFLARE)
        val t0 = 1_000_000_000L
        assertFalse(server.isPrimaryCircuitOpen(t0))
        server.recordPrimaryFailure(t0)
        server.recordPrimaryFailure(t0)
        assertFalse(server.isPrimaryCircuitOpen(t0))
        // 3rd consecutive failure opens circuit for 60s
        server.recordPrimaryFailure(t0)
        assertTrue(server.isPrimaryCircuitOpen(t0 + 10_000_000_000L))
        // Closes after 60s window expires
        assertFalse(server.isPrimaryCircuitOpen(t0 + 61_000_000_000L))
        // Explicit success resets immediately
        server.recordPrimaryFailure(t0)
        server.recordPrimarySuccess()
        assertFalse(server.isPrimaryCircuitOpen(t0))

        assertFalse(server.isRunning)
        assertEquals(0, server.boundPort)

        val port = server.start()
        try {
            assertTrue("Expected bound ephemeral port > 0", port > 0)
            assertEquals(port, server.boundPort)
            assertTrue(server.isRunning)
            // Idempotent start returns same bound port
            assertEquals(port, server.start())
        } finally {
            server.stop()
        }
        assertFalse(server.isRunning)
        assertEquals(0, server.boundPort)
        // Idempotent stop does not throw
        server.stop()
    }

    @Test(expected = IllegalArgumentException::class)
    fun dohServerRejectsNonHttpsCustomUrl() {
        LocalDohServer(
            provider = DohProvider.CUSTOM,
            customUrl = "http://dns.example.com/dns-query",
        )
    }

    @Test
    fun dohHttpParserHandlesContentLengthAndChunkedKeepAlive() {
        val server = LocalDohServer(provider = DohProvider.CLOUDFLARE)
        val dnsPayload = buildDnsResponse(domain = "example.com", answerTtls = listOf(120L))

        // 1. Content-Length with keep-alive
        val clStream = ByteArrayOutputStream().apply {
            write(
                (
                    "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/dns-message\r\n" +
                        "Content-Length: ${dnsPayload.size}\r\n" +
                        "Connection: keep-alive\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
            )
            write(dnsPayload)
        }.toByteArray()

        val clResp = server.parseHttpResponse(ByteArrayInputStream(clStream))
        assertEquals(200, clResp.statusCode)
        assertTrue(clResp.keepAlive)
        assertArrayEquals(dnsPayload, clResp.body)

        // 2. Transfer-Encoding: chunked across two chunks with chunk extension + trailer
        val split = dnsPayload.size / 2
        val part1 = dnsPayload.copyOfRange(0, split)
        val part2 = dnsPayload.copyOfRange(split, dnsPayload.size)
        val chunkedStream = ByteArrayOutputStream().apply {
            write(
                (
                    "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/dns-message\r\n" +
                        "Transfer-Encoding: chunked\r\n\r\n" +
                        "${part1.size.toString(16)};ext=val\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
            )
            write(part1)
            write("\r\n${part2.size.toString(16)}\r\n".toByteArray(StandardCharsets.US_ASCII))
            write(part2)
            write("\r\n0\r\nX-Trailer: ok\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
        }.toByteArray()

        val chunkedResp = server.parseHttpResponse(ByteArrayInputStream(chunkedStream))
        assertEquals(200, chunkedResp.statusCode)
        assertTrue(chunkedResp.keepAlive)
        assertArrayEquals(dnsPayload, chunkedResp.body)

        // 3. Connection: close disables keep-alive
        val closeStream = (
            "HTTP/1.1 502 Bad Gateway\r\n" +
                "Content-Length: 3\r\n" +
                "Connection: close\r\n\r\n" +
                "err"
            ).toByteArray(StandardCharsets.US_ASCII)
        val closeResp = server.parseHttpResponse(ByteArrayInputStream(closeStream))
        assertEquals(502, closeResp.statusCode)
        assertFalse(closeResp.keepAlive)
        assertEquals("err", String(closeResp.body, StandardCharsets.US_ASCII))
    }

    @Test
    fun udpQueryReturnsServFailAndUpdatesCountersWhenUpstreamUnreachable() {
        // Reserve and immediately close a local port so SOCKS5 connect gets instant ECONNREFUSED.
        val deadPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val server = LocalDohServer(
            socksHost = "127.0.0.1",
            socksPort = deadPort,
            provider = DohProvider.CLOUDFLARE,
            connectTimeoutMs = 500,
            readTimeoutMs = 500,
            workerThreads = 2,
            useSocksProxy = true,
        )

        val port = server.start()
        try {
            val query = buildDnsQuery(txId = 0xCAFE, domain = "youtube.com", qtype = 1, qclass = 1)
            DatagramSocket().use { client ->
                client.soTimeout = 3_000
                val loopback = InetAddress.getByName("127.0.0.1")
                client.send(DatagramPacket(query, query.size, loopback, port))

                val buf = ByteArray(512)
                val replyPacket = DatagramPacket(buf, buf.size)
                client.receive(replyPacket)

                val reply = replyPacket.data.copyOf(replyPacket.length)
                assertTrue(reply.size >= DnsPacketUtils.HEADER_SIZE)
                assertEquals(0xCA.toByte(), reply[0])
                assertEquals(0xFE.toByte(), reply[1])
                // QR=1 and RCODE=2 (SERVFAIL)
                assertEquals(0x80, reply[2].toInt() and 0x80)
                assertEquals(2, reply[3].toInt() and 0x0F)
                assertEquals(DnsQuestionKey("youtube.com", 1, 1), DnsPacketUtils.parseQuestionKey(reply, reply.size))
            }
            assertEquals(1L, server.totalQueries)
            assertEquals(0L, server.cacheHits)
            assertEquals(1L, server.dohFailures)
        } finally {
            server.stop()
        }
    }

    @Test
    fun staleWhileRevalidateServesExpiredEntryImmediately() {
        val server = LocalDohServer(
            socksHost = "127.0.0.1",
            socksPort = 1,
            provider = DohProvider.CLOUDFLARE,
            connectTimeoutMs = 200,
            readTimeoutMs = 200,
            useSocksProxy = true,
            filterAaaa = true,
        )
        try {
            val port = server.start()
            val key = DnsQuestionKey("youtube.com", 1, 1)
            val cachedResp = buildDnsResponse(
                domain = "youtube.com",
                answerTtls = listOf(60L),
            )
            // ttlSeconds = 0 -> immediately past fresh expiry, within 5-min stale grace window
            server.putCache(key, cachedResp, ttlSeconds = 0)

            val query = buildDnsQuery(txId = 0xBEEF, domain = "youtube.com", qtype = 1, qclass = 1)
            DatagramSocket().use { client ->
                client.soTimeout = 1_500
                val loopback = InetAddress.getByName("127.0.0.1")
                client.send(DatagramPacket(query, query.size, loopback, port))

                val buf = ByteArray(512)
                val replyPacket = DatagramPacket(buf, buf.size)
                client.receive(replyPacket)

                val reply = replyPacket.data.copyOf(replyPacket.length)
                assertEquals(0xBE.toByte(), reply[0])
                assertEquals(0xEF.toByte(), reply[1])
                // RCODE = 0 (NOERROR) from stale cache, NOT SERVFAIL
                assertEquals(0, reply[3].toInt() and 0x0F)
            }
            assertEquals(1L, server.cacheHits)
            assertEquals(0L, server.dohFailures)
        } finally {
            server.stop()
        }
    }

    @Test
    fun aiSplitDomainMatcherTargetsAiOnlyAndBlocksHttpsSvcb() {
        assertTrue(LocalDohServer.isAiSplitDomain("gemini.google.com"))
        assertTrue(LocalDohServer.isAiSplitDomain("robinfrontend-pa.googleapis.com"))
        assertTrue(LocalDohServer.isAiSplitDomain("generativelanguage.googleapis.com"))
        assertTrue(LocalDohServer.isAiSplitDomain("alkalimakersuite-pa.clients6.google.com"))
        assertTrue(LocalDohServer.isAiSplitDomain("sub.chatgpt.com"))
        assertTrue(LocalDohServer.isAiSplitDomain("claude.ai"))

        // YouTube, GoogleVideo, TikTok, and general Google must stay on primary fast DoH
        assertFalse(LocalDohServer.isAiSplitDomain("youtubei.googleapis.com"))
        assertFalse(LocalDohServer.isAiSplitDomain("rr4---sn-gvnuxaxjvh-bvwz.googlevideo.com"))
        assertFalse(LocalDohServer.isAiSplitDomain("www.youtube.com"))
        assertFalse(LocalDohServer.isAiSplitDomain("www.google.com"))
        assertFalse(LocalDohServer.isAiSplitDomain("frontier-ru.tiktokv.com"))

        // Verify QTYPE 65 (HTTPS) returns immediate NOERROR NODATA when blockHttpsSvcb=true
        val server = LocalDohServer(
            socksHost = "127.0.0.1",
            socksPort = 1,
            provider = DohProvider.CLOUDFLARE,
            connectTimeoutMs = 200,
            readTimeoutMs = 200,
            useSocksProxy = true,
            filterAaaa = true,
            blockHttpsSvcb = true,
            aiSplitEnabled = true,
        )
        try {
            val port = server.start()
            val query = buildDnsQuery(txId = 0x1234, domain = "youtubei.googleapis.com", qtype = 65, qclass = 1)
            DatagramSocket().use { client ->
                client.soTimeout = 1_500
                val loopback = InetAddress.getByName("127.0.0.1")
                client.send(DatagramPacket(query, query.size, loopback, port))
                val buf = ByteArray(512)
                val replyPacket = DatagramPacket(buf, buf.size)
                client.receive(replyPacket)
                val reply = replyPacket.data.copyOf(replyPacket.length)
                assertEquals(0x12.toByte(), reply[0])
                assertEquals(0x34.toByte(), reply[1])
                // QR=1, RCODE=0 (NOERROR), ANCOUNT=0 (NODATA)
                assertEquals(0x80, reply[2].toInt() and 0x80)
                assertEquals(0, reply[3].toInt() and 0x0F)
                assertEquals(0, ((reply[6].toInt() and 0xFF) shl 8) or (reply[7].toInt() and 0xFF))
            }
            assertEquals(0L, server.dohFailures)
        } finally {
            server.stop()
        }
    }

    @Test
    fun parseFlowsealDomainListCleansAndDeduplicates() {
        val raw = "\uFEFF" + """
            # Flowseal zapret-discord-youtube list
            // C-style comment
            ; semicolon comment
            ! adblock comment

            ^dns.google
            ^cloudflare-dns.com^
              YouTube.COM.  
            youtube.com
            googlevideo.com # inline comment
            discord.gg
            ^
            bad domain with spaces.com
            http://not-a-bare-domain.com/path
            ^yt3.ggpht.com
        """.trimIndent().replace("\n", "\r\n")

        val parsed = FlowsealUpdater.parseFlowsealDomainList(raw)
        assertEquals(
            listOf(
                "dns.google",
                "cloudflare-dns.com",
                "youtube.com",
                "googlevideo.com",
                "discord.gg",
                "yt3.ggpht.com",
            ),
            parsed,
        )
    }

    @Test
    fun flowsealAtomicWriteReplacesFileWithoutTempLeftovers() {
        val tempDir = Files.createTempDirectory("flowseal-updater-test").toFile()
        try {
            val target = File(tempDir, "tls_clienthello_www_google_com.bin")
            val firstPayload = byteArrayOf(0x16, 0x03, 0x01, 0x00, 0x05)
            val secondPayload = byteArrayOf(0x16, 0x03, 0x03, 0x02, 0x10, 0x7F)

            FlowsealUpdater.writeFileAtomically(target, firstPayload)
            assertArrayEquals(firstPayload, target.readBytes())

            FlowsealUpdater.writeFileAtomically(target, secondPayload)
            assertArrayEquals(secondPayload, target.readBytes())

            val leftoverTmp = tempDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue("Expected no .tmp leftovers, found: $leftoverTmp", leftoverTmp.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun dnsSimpleAQueryAndIpv4AnswerExtraction() {
        val query = DnsPacketUtils.buildSimpleAQuery("dns.nextdns.io")
        assertNotNull(query)
        val key = DnsPacketUtils.parseQuestionKey(query!!)
        assertEquals(DnsQuestionKey("dns.nextdns.io", 1, 1), key)

        val response = buildDnsResponse("dns.nextdns.io", answerTtls = listOf(120L))
        val ips = DnsPacketUtils.extractIpv4Answers(response)
        assertEquals(listOf("1.2.3.4"), ips)

        val nxResponse = buildDnsResponse("nonexistent.invalid", answerTtls = emptyList(), rcode = 3)
        assertTrue(DnsPacketUtils.extractIpv4Answers(nxResponse).isEmpty())
    }

    @Test
    fun aiSplitRouteClassifiesGeminiAndChatGptWithoutTouchingYouTube() {
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("gemini.google.com"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("robinfrontend-pa.googleapis.com"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("assistant-s3-pa.googleapis.com"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("generativelanguage.googleapis.com"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("claude.ai"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("api.openai.com"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("chatgpt.com"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("grok.com"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("perplexity.ai"))
        assertEquals(LocalDohServer.AiRoute.MALW_DOT, LocalDohServer.aiSplitRoute("copilot.microsoft.com"))

        // Custom AI Smart-DNS (DoH or DoT) overrides default malw.link route for AI domains only
        val customDoh = "https://dns.controld.com/abc123"
        assertEquals(LocalDohServer.AiRoute.CUSTOM_AI, LocalDohServer.aiSplitRoute("gemini.google.com", customDoh))
        assertEquals(LocalDohServer.AiRoute.CUSTOM_AI, LocalDohServer.aiSplitRoute("chatgpt.com", customDoh))
        assertEquals(LocalDohServer.AiRoute.NONE, LocalDohServer.aiSplitRoute("youtube.com", customDoh))
        assertEquals(LocalDohServer.AiRoute.NONE, LocalDohServer.aiSplitRoute("rr5---sn-gvnuxaxjvh-bvw6.googlevideo.com", customDoh))

        assertEquals(LocalDohServer.AiRoute.NONE, LocalDohServer.aiSplitRoute("youtube.com"))
        assertEquals(LocalDohServer.AiRoute.NONE, LocalDohServer.aiSplitRoute("rr3---sn-gvnuxaxjvh-bvw6.googlevideo.com"))
        assertEquals(LocalDohServer.AiRoute.NONE, LocalDohServer.aiSplitRoute("youtubei.googleapis.com"))
        assertEquals(LocalDohServer.AiRoute.NONE, LocalDohServer.aiSplitRoute("www.google.com"))

        assertTrue(LocalDohServer.isAiSplitDomain("gemini.google.com"))
        assertTrue(LocalDohServer.isAiSplitDomain("chatgpt.com"))
        assertFalse(LocalDohServer.isAiSplitDomain("googlevideo.com"))
    }

    @Test
    fun parseCustomAiEndpointSupportsDohAndDotAndRejectsInvalid() {
        val doh = LocalDohServer.parseCustomAiEndpoint("https://dns.controld.com/abc123")
        assertNotNull(doh)
        assertFalse(doh!!.isDot)
        assertEquals("dns.controld.com", doh.sniHost)
        assertEquals(443, doh.port)
        assertEquals("/abc123", doh.pathAndQuery)
        assertEquals("dns.controld.com", doh.hostHeader)

        val dohCustomPort = LocalDohServer.parseCustomAiEndpoint("https://my-vps.example.com:8443")
        assertNotNull(dohCustomPort)
        assertFalse(dohCustomPort!!.isDot)
        assertEquals(8443, dohCustomPort.port)
        assertEquals("/dns-query", dohCustomPort.pathAndQuery)
        assertEquals("my-vps.example.com:8443", dohCustomPort.hostHeader)

        val dotScheme = LocalDohServer.parseCustomAiEndpoint("tls://p0.freedns.controld.com")
        assertNotNull(dotScheme)
        assertTrue(dotScheme!!.isDot)
        assertEquals("p0.freedns.controld.com", dotScheme.sniHost)
        assertEquals(853, dotScheme.port)

        val dotBare = LocalDohServer.parseCustomAiEndpoint("my-dot.example.com:8853")
        assertNotNull(dotBare)
        assertTrue(dotBare!!.isDot)
        assertEquals("my-dot.example.com", dotBare.sniHost)
        assertEquals(8853, dotBare.port)

        assertNull(LocalDohServer.parseCustomAiEndpoint(""))
        assertNull(LocalDohServer.parseCustomAiEndpoint("   "))
        assertNull(LocalDohServer.parseCustomAiEndpoint("http://insecure.example.com/dns-query"))
        assertNull(LocalDohServer.parseCustomAiEndpoint("tls://bad.example.com/with-path"))
        assertNull(LocalDohServer.parseCustomAiEndpoint("localhost"))
        assertNull(LocalDohServer.parseCustomAiEndpoint("https://bad host/dns-query"))
    }

    @Test
    fun ruAppBypassExcludesBanksAndMarketplacesSafely() {
        val selfPkg = "io.github.fershani.byebyedpi.plus"
        val disabledOn = RuAppBypassUtils.computeDisallowedPackages(
            selfPackage = selfPkg,
            appListType = "disable",
            userApps = emptyList(),
            bypassRuApps = true,
        )
        assertTrue(selfPkg in disabledOn)
        assertTrue("ru.sberbankmobile" in disabledOn)
        assertTrue("com.idamob.tinkoff.android" in disabledOn)
        assertTrue("ru.alfabank.mobile.android" in disabledOn)
        assertTrue("ru.vtb24.mobilebanking.android" in disabledOn)
        assertTrue("ru.ozon.app.android" in disabledOn)
        assertTrue("com.wildberries.ru" in disabledOn)
        assertTrue("com.avito.android" in disabledOn)
        assertTrue("ru.rostel" in disabledOn)
        assertTrue("ru.rostel.gosuslugi" in disabledOn)
        assertTrue("ru.gosuslugi.biometrics" in disabledOn)

        // Never bypass target apps that need DPI circumvention
        assertFalse("com.google.android.youtube" in disabledOn)
        assertFalse("com.discord" in disabledOn)
        assertFalse("com.zhiliaoapp.musically" in disabledOn)
        assertFalse("com.android.chrome" in disabledOn)
        assertFalse("com.google.android.apps.bard" in disabledOn)

        val disabledOff = RuAppBypassUtils.computeDisallowedPackages(
            selfPackage = selfPkg,
            appListType = "disable",
            userApps = emptyList(),
            bypassRuApps = false,
        )
        assertEquals(setOf(selfPkg), disabledOff)

        val blacklist = RuAppBypassUtils.computeDisallowedPackages(
            selfPackage = selfPkg,
            appListType = "blacklist",
            userApps = listOf("com.custom.app", "ru.sberbankmobile"),
            bypassRuApps = true,
        )
        assertTrue("com.custom.app" in blacklist)
        assertTrue("ru.sberbankmobile" in blacklist)
        assertTrue(selfPkg in blacklist)
    }

    @Test
    fun presetInstantV33UpgradesLegacyAndAvoidsRcvbufWscaleCap() {
        assertTrue(PresetUtils.INSTANT_CMD.contains("-T1.5:16384"))
        assertTrue(PresetUtils.INSTANT_CMD.contains("-W0.8:2:16384"))
        assertTrue(PresetUtils.INSTANT_CMD.contains("-Kq --drop-quic -An -Ku -V443 --rst -An"))
        assertTrue(PresetUtils.INSTANT_CMD.contains("-Kt -d1 -s3+s -At,s"))
        assertFalse(PresetUtils.INSTANT_CMD.contains("--rcvbuf"))

        val legacyV331 =
            "-T1.5:16384 -W0.8:2:16384 " +
                "-Kq --drop-quic -An " +
                "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
                "-Kh -V80 -Mh -s1+h -An " +
                "-Kt -o1 -s1+s -d3+s -r1+sl -At,s " +
                "-Kt -r1+sl -d1 -s3+s -At,s " +
                "-Kt -d1 -s3+s -At,s " +
                "-Kt -o1 -r1+sl -At,s " +
                "-Kt -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6"
        assertEquals(PresetUtils.INSTANT_CMD, PresetUtils.upgradeLegacyInstantCmd(legacyV331))

        val legacyV330 =
            "-T1.5:16384 -W0.8:2:16384 " +
                "-Kq --drop-quic -An " +
                "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
                "-Kh -V80 -Mh -s1+h -An " +
                "-Kt -o1 -s1+s -d3+s -r1+sl -At,s " +
                "-Kt -r1+sl -d1 -s3+s -At,s " +
                "-Kt -o1 -r1+sl -At,s " +
                "-Kt -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6"
        assertEquals(PresetUtils.INSTANT_CMD, PresetUtils.upgradeLegacyInstantCmd(legacyV330))

        val legacyV32 =
            "-T1.5 -W0.8:2 " +
                "-Kq --drop-quic -An " +
                "-Kd --udp-ttl 0 -l {blob:active_discord} -a6 -An " +
                "-Kh -V80 -Mh -s1+h -An " +
                "-Kt -V443 -H {listfile:flowseal_google} --rcvbuf 2048:262144 -o1 -s1+s -d3+s -r1+sl -At,s " +
                "-Kt -V443 -H {listfile:flowseal_google} --rcvbuf 2048:262144 -r1+sl -d1 -s3+s -At,s " +
                "-Kt -V443 -H {listfile:flowseal_google} -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6 -An " +
                "-Kt -o1 -s1+s -d3+s -r1+sl -At,s " +
                "-Kt -r1+sl -d1 -s3+s -At,s " +
                "-Kt -o1 -r1+sl -At,s " +
                "-Kt -n google.com -Qr,d -l {blob:tls_google} --tls-pad 1500 -r1+sl -f-1 -t6"
        assertEquals(PresetUtils.INSTANT_CMD, PresetUtils.upgradeLegacyInstantCmd(legacyV32))

        val custom = "-Kt -s1 -o1"
        assertEquals(custom, PresetUtils.upgradeLegacyInstantCmd(custom))
    }

    private fun buildDnsQuery(
        txId: Int,
        domain: String,
        qtype: Int,
        qclass: Int,
        includeEdnsOpt: Boolean = false,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((txId ushr 8) and 0xFF)
        out.write(txId and 0xFF)
        out.write(0x01) // RD=1
        out.write(0x00)
        out.write(byteArrayOf(0x00, 0x01)) // QDCOUNT = 1
        out.write(byteArrayOf(0x00, 0x00)) // ANCOUNT = 0
        out.write(byteArrayOf(0x00, 0x00)) // NSCOUNT = 0
        out.write(byteArrayOf(0x00, if (includeEdnsOpt) 0x01 else 0x00)) // ARCOUNT
        writeLabels(out, domain)
        out.write((qtype ushr 8) and 0xFF)
        out.write(qtype and 0xFF)
        out.write((qclass ushr 8) and 0xFF)
        out.write(qclass and 0xFF)
        if (includeEdnsOpt) {
            // Minimal EDNS0 OPT RR (root name, type=41, UDP payload=1232, TTL/ext-rcode=0, rdlen=0)
            out.write(0x00)
            out.write(byteArrayOf(0x00, 41, 0x04, 0xD0.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        }
        return out.toByteArray()
    }

    private fun buildDnsResponse(
        domain: String,
        answerTtls: List<Long>,
        authorityTtls: List<Long> = emptyList(),
        rcode: Int = 0,
        includeOptAdditional: Boolean = false,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x11, 0x22)) // TXID
        out.write(0x81) // QR=1, RD=1
        out.write(0x80 or (rcode and 0x0F)) // RA=1, RCODE
        out.write(byteArrayOf(0x00, 0x01)) // QDCOUNT = 1
        out.write(byteArrayOf(0x00, answerTtls.size.toByte())) // ANCOUNT
        out.write(byteArrayOf(0x00, authorityTtls.size.toByte())) // NSCOUNT
        out.write(byteArrayOf(0x00, if (includeOptAdditional) 0x01 else 0x00)) // ARCOUNT

        // Question at offset 12
        writeLabels(out, domain)
        out.write(byteArrayOf(0x00, 0x01, 0x00, 0x01)) // QTYPE=A, QCLASS=IN

        // Answer RRs (compressed name pointer 0xC0 0x0C, TYPE=A, CLASS=IN, TTL, RDLEN=4, 1.2.3.4)
        for (ttl in answerTtls) {
            out.write(byteArrayOf(0xC0.toByte(), 0x0C))
            out.write(byteArrayOf(0x00, 0x01, 0x00, 0x01))
            writeUInt32(out, ttl)
            out.write(byteArrayOf(0x00, 0x04, 1, 2, 3, 4))
        }

        // Authority RRs (compressed name pointer 0xC0 0x0C, TYPE=SOA (6), CLASS=IN, TTL, RDLEN=4)
        for (ttl in authorityTtls) {
            out.write(byteArrayOf(0xC0.toByte(), 0x0C))
            out.write(byteArrayOf(0x00, 0x06, 0x00, 0x01))
            writeUInt32(out, ttl)
            out.write(byteArrayOf(0x00, 0x04, 0, 0, 0, 0))
        }

        if (includeOptAdditional) {
            // EDNS0 OPT with TTL=0 (must NOT lower extracted TTL!)
            out.write(0x00)
            out.write(byteArrayOf(0x00, 41, 0x04, 0xD0.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        }

        return out.toByteArray()
    }

    private fun writeLabels(out: ByteArrayOutputStream, domain: String) {
        if (domain != "." && domain.isNotEmpty()) {
            for (label in domain.split('.')) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                out.write(bytes.size)
                out.write(bytes)
            }
        }
        out.write(0)
    }

    private fun writeUInt32(out: ByteArrayOutputStream, value: Long) {
        out.write(((value ushr 24) and 0xFF).toInt())
        out.write(((value ushr 16) and 0xFF).toInt())
        out.write(((value ushr 8) and 0xFF).toInt())
        out.write((value and 0xFF).toInt())
    }
}
