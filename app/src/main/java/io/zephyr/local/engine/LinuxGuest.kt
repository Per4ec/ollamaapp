package io.zephyr.local.engine

import java.net.Inet6Address
import java.net.InetAddress

/**
 * Pure (host-testable) pieces of the embedded Linux bootstrap: PRoot argv and
 * environment, guest DNS selection and diagnostics for apk failures.
 *
 * They deliberately have no Android imports, so JUnit can cover them directly.
 */
internal object LinuxGuest {

    const val GUEST_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    /**
     * `apk add --no-cache` fetches the repository indexes itself; a separate
     * `apk update` only adds another network round-trip to the critical path.
     */
    const val BOOTSTRAP_COMMAND =
        "export PATH=$GUEST_PATH; apk add --no-cache bash curl ca-certificates"

    val FALLBACK_DNS = listOf("1.1.1.1", "8.8.8.8")

    const val MAX_DNS_SERVERS = 3
    const val BOOTSTRAP_TIMEOUT_SEC = 300L

    /**
     * PRoot invocation used to install the base packages into the Alpine rootfs.
     * /sys and /dev/urandom are the bindings recommended for Android guests:
     * some apk/OpenSSL paths read them, and /dev/random must never block the
     * package setup.
     */
    fun bootstrapArgv(
        prootPath: String,
        rootfsPath: String,
        command: String = BOOTSTRAP_COMMAND
    ): List<String> = listOf(
        prootPath,
        "-r", rootfsPath,
        "-0",
        "-w", "/root",
        "-b", "/dev",
        "-b", "/proc",
        "-b", "/sys",
        "-b", "/dev/urandom:/dev/random",
        "--link2symlink",
        "--kill-on-exit",
        "/bin/sh", "-c", command
    )

    /**
     * Builds the guest environment from the app's environment.
     *
     * Host `LD_*` variables must not reach Alpine's dynamic loader, and
     * `PROOT_NO_SECCOMP` is removed: the bundled Termux PRoot build handles
     * Android's inherited zygote seccomp policy (including outer SIGSYS) with
     * its seccomp accelerator enabled. Disabling it makes every syscall take a
     * ptrace stop and turns package setup into a multi-minute crawl.
     */
    fun guestEnvironment(
        base: Map<String, String>,
        prootTmp: String,
        loaderPath: String?
    ): Map<String, String> {
        val env = LinkedHashMap(base)
        env.keys.removeAll {
            it.startsWith("LD_") ||
                it == "PROOT_NO_SECCOMP" ||
                it == "PROOT_LOADER" ||
                it == "PROOT_LOADER_32"
        }
        env["PROOT_TMP_DIR"] = prootTmp
        if (loaderPath != null) env["PROOT_LOADER"] = loaderPath
        env["HOME"] = "/root"
        env["PATH"] = GUEST_PATH
        env["TERM"] = "dumb"
        env["LANG"] = "C.UTF-8"
        env["TMPDIR"] = "/tmp"
        return env
    }

    /**
     * Filters Android's DNS servers down to addresses usable in a plain
     * `/etc/resolv.conf` (musl parses nameserver lines with inet_pton and does
     * not understand Android's `%wlan0` scope suffixes or link-local IPv6).
     * Falls back to public resolvers only when the network gave none usable.
     */
    fun normalizeDnsServers(
        raw: List<String>,
        fallback: List<String> = FALLBACK_DNS
    ): List<String> {
        val result = LinkedHashSet<String>()
        for (entry in raw) {
            val clean = usableDnsAddress(entry) ?: continue
            result += clean
            if (result.size >= MAX_DNS_SERVERS) break
        }
        if (result.isEmpty()) {
            for (entry in fallback) {
                val clean = usableDnsAddress(entry) ?: continue
                result += clean
                if (result.size >= MAX_DNS_SERVERS) break
            }
        }
        return result.toList()
    }

    fun resolvConfContent(servers: List<String>): String =
        servers.joinToString("") { "nameserver $it\n" }

    /** Single-line, bounded tail suitable for AppLog and failure messages. */
    fun logTail(text: String, maxChars: Int = 1600): String {
        if (maxChars <= 0) return ""
        val compact = text.replace(Regex("\\s+"), " ").trim()
        return if (compact.length <= maxChars) compact else compact.takeLast(maxChars)
    }

    fun describeBootstrapFailure(
        exit: Int,
        timedOut: Boolean,
        tail: String,
        timeoutSec: Long = BOOTSTRAP_TIMEOUT_SEC
    ): String {
        if (timedOut) {
            return "Не удалось настроить пакеты Linux: превышено время ожидания ($timeoutSec с). " +
                "Проверьте интернет и повторите — Alpine уже сохранён"
        }
        val compact = logTail(tail, 600)
        val lower = compact.lowercase()
        val reason = when {
            lower.contains("could not resolve") ||
                lower.contains("temporary failure in name resolution") ||
                lower.contains("name does not resolve") ||
                Regex("\\bdns\\b").containsMatchIn(lower) ->
                "DNS не разрешил адрес репозитория"

            lower.contains("unable to select packages") ||
                lower.contains("unsatisfiable constraints") ->
                "репозиторий Alpine не выдал пакеты"

            lower.contains("certificate") || lower.contains("ssl") ->
                "ошибка HTTPS-сертификата"

            lower.contains("no space left") ->
                "не хватило свободного места"

            else -> null
        }
        val detail = when {
            reason != null -> reason
            compact.isNotBlank() -> compact.takeLast(200)
            else -> null
        }
        val code = if (exit >= 0) "код $exit" else "процесс завершился без кода"
        val what = if (detail != null) "$code: $detail" else code
        return "Не удалось настроить пакеты Linux ($what). " +
            "Проверьте интернет и повторите — Alpine уже сохранён"
    }

    private fun usableDnsAddress(raw: String): String? {
        var value = raw.trim()
        if (value.length >= 2 && value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length - 1)
        }
        val zone = value.indexOf('%')
        if (zone >= 0) value = value.substring(0, zone)
        if (value.isEmpty()) return null
        if (isIpv4(value)) {
            val octets = value.split('.').map { it.toInt() }
            if (octets.all { it == 0 } || octets[0] == 127 || octets[0] >= 224) return null
            return value
        }
        if (!value.contains(':')) return null
        // Only parse numeric IPv6 literals here: getByName() would otherwise
        // attempt a host lookup for arbitrary strings containing ':'.
        val literal = value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        if (!literal) return null
        val address = runCatching { InetAddress.getByName(value) }.getOrNull() as? Inet6Address ?: return null
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isMulticastAddress || address.isLinkLocalAddress
        ) {
            return null
        }
        return value.lowercase()
    }

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 &&
                part.all { it in '0'..'9' } && part.toInt() in 0..255
        }
    }
}
