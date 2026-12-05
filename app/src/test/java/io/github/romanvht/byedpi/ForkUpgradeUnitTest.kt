package io.github.romanvht.byedpi

import io.github.romanvht.byedpi.utility.BlobUtils
import io.github.romanvht.byedpi.utility.PresetUtils
import io.github.romanvht.byedpi.utility.checkIpAndPortInArgs
import io.github.romanvht.byedpi.utility.shellSplit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForkUpgradeUnitTest {

    @Test
    fun checkIpAndPortHandlesNewForkFlags() {
        val cmd = "-T3 -W2:2 --host-cache --host-cache-file /tmp/hc.txt -Kq --drop-quic --quic-upgrade --quic-rand --rst -0 " +
            "--autottl 2:3-12 --tls-pad 1500 --udp-redirect 10.10.10.2:53=127.0.0.1:5353 " +
            "--disorder-ttl 2 --rcvbuf 2048:262144 --udp-pad 32:1200:1300 " +
            "--udp-ttl 0 --fake-data2 /tmp/b.bin --udp-fake2 3 --ip 127.0.0.2 --port 1099"
        val (host, port) = shellSplit(cmd).checkIpAndPortInArgs()
        assertEquals("127.0.0.2", host)
        assertEquals("1099", port)
    }

    @Test
    fun checkIpAndPortDoesNotEatNextFlagAfterBooleanFlag() {
        val cmd = "--host-cache --drop-quic -i 127.0.0.5 --quic-rand --quic-upgrade -p 2080 -0"
        val (host, port) = shellSplit(cmd).checkIpAndPortInArgs()
        assertEquals("127.0.0.5", host)
        assertEquals("2080", port)
    }

    @Test
    fun blobAliasResolutionAndTraversalGuard() {
        assertEquals("tls_clienthello_www_google_com.bin", BlobUtils.resolveBlobFileName("tls_google"))
        assertEquals("quic_initial_www_google_com_2.bin", BlobUtils.resolveBlobFileName("QUIC_GOOGLE2"))
        assertEquals("ACTIVE_DISCORD_UDP.bin", BlobUtils.resolveBlobFileName("active_discord"))
        assertEquals("tls_clienthello_max_ru.bin", BlobUtils.resolveBlobFileName("tls_max"))
        assertEquals("custom.bin", BlobUtils.resolveBlobFileName("custom"))
        assertNull(BlobUtils.resolveBlobFileName("../etc/passwd"))
        assertNull(BlobUtils.resolveBlobFileName("foo/bar.bin"))
        assertNull(BlobUtils.resolveBlobFileName("   "))
    }

    @Test
    fun defaultUniversalPresetUsesValidBlobAliases() {
        val blobRefs = Regex("""\{blob:([^}]+)\}""")
            .findAll(PresetUtils.DEFAULT_UNIVERSAL_CMD)
            .map { it.groupValues[1].trim() }
            .toList()
        assertTrue(blobRefs.isNotEmpty())
        for (ref in blobRefs) {
            assertTrue("Unknown blob alias: $ref", BlobUtils.aliases.containsKey(ref.lowercase()))
        }
    }

    @Test
    fun instantPresetIsValidAndTtlFakeLast() {
        val cmd = PresetUtils.INSTANT_CMD
        Regex("""\{blob:([^}]+)\}""").findAll(cmd).forEach {
            val ref = it.groupValues[1].trim().lowercase()
            assertTrue("Unknown blob alias: $ref", BlobUtils.aliases.containsKey(ref))
        }
        assertTrue(!cmd.contains("-At -Ar") && !cmd.contains("--autottl"))
        assertTrue(cmd.contains("-T1.5:16384") && cmd.contains("-W0.8:2:16384"))
        assertTrue(!cmd.contains("--rcvbuf"))
        val sections = cmd.split(" -An ").filter { it.contains("-Kt ") }
        assertTrue(sections.isNotEmpty())
        for (section in sections) {
            val groups = section.split("-Kt ").drop(1)
            assertTrue(groups.size >= 5)
            assertTrue(groups.any { it.contains("-d1 -s3+s") && !it.contains("-r") && !it.contains("-o") })
            assertTrue(groups.last().contains("-f-1"))
            assertTrue(groups.dropLast(1).none { it.contains("-f-1") || it.contains(" -t") })
        }
    }
}
