package io.zephyr.local.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxGuestTest {

    @Test
    fun bootstrapArgvUsesRecommendedBindingsAndSingleApkAdd() {
        val argv = LinuxGuest.bootstrapArgv("/app/lib/libproot.so", "/app/files/rootfs")

        assertEquals("/app/lib/libproot.so", argv.first())
        assertTrue(argv.windowed(2).contains(listOf("-r", "/app/files/rootfs")))
        assertTrue(argv.windowed(2).contains(listOf("-b", "/dev")))
        assertTrue(argv.windowed(2).contains(listOf("-b", "/proc")))
        assertTrue(argv.windowed(2).contains(listOf("-b", "/sys")))
        assertTrue(argv.windowed(2).contains(listOf("-b", "/dev/urandom:/dev/random")))
        assertTrue(argv.contains("--link2symlink"))
        assertTrue(argv.contains("--kill-on-exit"))
        assertEquals("/bin/sh", argv[argv.size - 3])
        assertEquals("-c", argv[argv.size - 2])
        val script = argv.last()
        assertTrue(script.contains("apk add --no-cache bash curl ca-certificates"))
        assertFalse(script.contains("apk update"))
        assertTrue(script.contains("/usr/bin"))
    }

    @Test
    fun environmentKeepsSeccompAccelerationAndStripsHostLoaderVars() {
        val base = mapOf(
            "LD_PRELOAD" to "/host/libpreload.so",
            "LD_LIBRARY_PATH" to "/host/lib",
            "PROOT_NO_SECCOMP" to "1",
            "PROOT_LOADER_32" to "/old/loader32",
            "ANDROID_DATA" to "/data",
            "TZ" to "Europe/Moscow"
        )

        val env = LinuxGuest.guestEnvironment(base, "/tmp/proot", "/lib/libproot-loader.so")

        assertNull(env["LD_PRELOAD"])
        assertNull(env["LD_LIBRARY_PATH"])
        assertNull(env["PROOT_NO_SECCOMP"])
        assertNull(env["PROOT_LOADER_32"])
        assertEquals("/tmp/proot", env["PROOT_TMP_DIR"])
        assertEquals("/lib/libproot-loader.so", env["PROOT_LOADER"])
        assertEquals("/root", env["HOME"])
        assertEquals("/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", env["PATH"])
        assertEquals("C.UTF-8", env["LANG"])
        assertEquals("/tmp", env["TMPDIR"])
        assertEquals("/data", env["ANDROID_DATA"])
        assertEquals("Europe/Moscow", env["TZ"])
    }

    @Test
    fun environmentWithoutLoaderDoesNotExposeStaleLoaderVariable() {
        val env = LinuxGuest.guestEnvironment(
            mapOf("PROOT_LOADER" to "/old/loader", "PROOT_TMP_DIR" to "/old/tmp"),
            "/tmp/new",
            null
        )
        assertNull(env["PROOT_LOADER"])
        assertEquals("/tmp/new", env["PROOT_TMP_DIR"])
    }

    @Test
    fun dnsNormalizationDropsAndroidScopeAndInvalidEntries() {
        val raw = listOf(
            "fe80::1%wlan0",
            "2606:4700:4700::1111",
            "1.1.1.1",
            "not-an-ip",
            "1.1.1.1",
            "8.8.8.999",
            "10.0.0.2",
            "0.0.0.0",
            "127.0.0.1",
            "228.0.0.1",
            "example.com:53",
            "[2606:4700:4700::1111%wlan0]"
        )
        assertEquals(
            listOf("2606:4700:4700::1111", "1.1.1.1", "10.0.0.2"),
            LinuxGuest.normalizeDnsServers(raw, fallback = listOf("9.9.9.9"))
        )
    }

    @Test
    fun dnsNormalizationFallsBackOnlyWhenNetworkHasNoUsableServer() {
        val servers = LinuxGuest.normalizeDnsServers(
            listOf("fe80::1%wlan0", "1.2.3", "garbage", "::1")
        )
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), servers)
    }

    @Test
    fun dnsNormalizationCapsTheListAtMuslFriendlySize() {
        val servers = LinuxGuest.normalizeDnsServers(
            listOf("1.1.1.1", "8.8.8.8", "9.9.9.9", "10.10.10.10")
        )
        assertEquals(listOf("1.1.1.1", "8.8.8.8", "9.9.9.9"), servers)
    }

    @Test
    fun resolvConfContainsOneNameserverPerLine() {
        assertEquals(
            "nameserver 1.1.1.1\nnameserver 8.8.8.8\n",
            LinuxGuest.resolvConfContent(listOf("1.1.1.1", "8.8.8.8"))
        )
    }

    @Test
    fun failureMessageExplainsTimeoutDnsAndUnknownExit() {
        val timeout = LinuxGuest.describeBootstrapFailure(-1, timedOut = true, tail = "")
        assertTrue(timeout.contains("ожидания"))
        assertTrue(timeout.contains("Alpine уже сохранён"))

        val dns = LinuxGuest.describeBootstrapFailure(
            1,
            timedOut = false,
            tail = "ERROR: temporary failure in name resolution"
        )
        assertTrue(dns.contains("DNS"))
        assertTrue(dns.contains("Alpine уже сохранён"))

        val generic = LinuxGuest.describeBootstrapFailure(
            2,
            timedOut = false,
            tail = "apk: something broke\n"
        )
        assertTrue(generic.contains("код 2"))
        assertTrue(generic.contains("something broke"))
        assertTrue(generic.contains("Alpine уже сохранён"))

        val empty = LinuxGuest.describeBootstrapFailure(126, timedOut = false, tail = "   ")
        assertTrue(empty.contains("код 126"))
        assertFalse(empty.contains(": ."))

        val noSpace = LinuxGuest.describeBootstrapFailure(
            1,
            timedOut = false,
            tail = "apk: No space left on device"
        )
        assertTrue(noSpace.contains("места"))

        val ssl = LinuxGuest.describeBootstrapFailure(
            1,
            timedOut = false,
            tail = "SSL certificate problem: unable to get local issuer certificate"
        )
        assertTrue(ssl.contains("сертификат"))

        val packages = LinuxGuest.describeBootstrapFailure(
            1,
            timedOut = false,
            tail = "ERROR: unable to select packages:\n  curl (no such package)"
        )
        assertTrue(packages.contains("не выдал пакеты"))
    }

    @Test
    fun logTailCollapsesWhitespaceAndKeepsTheEnd() {
        val text = "  line one\r\n\tline two   " + "x".repeat(100) + " FINAL  "
        val tail = LinuxGuest.logTail(text, maxChars = 12)
        assertEquals("xxxxxx FINAL".takeLast(12), tail)
        assertTrue(tail.trim() == tail)
        assertFalse(tail.contains("\n"))
        assertEquals("one two", LinuxGuest.logTail("one\n\n two", maxChars = 50))
    }
}
