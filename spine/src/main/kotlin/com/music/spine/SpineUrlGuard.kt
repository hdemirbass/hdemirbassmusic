package com.music.spine

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.nio.charset.Charset
import java.util.Locale

/**
 * SSRF and memory-exhaustion guards for third-party JS addon `fetch()` calls.
 */
internal object SpineUrlGuard {
    const val MAX_URL_LENGTH = 4096
    const val MAX_RESPONSE_BYTES = 10L * 1024 * 1024 // 10 MiB

    private val BLOCKED_SUFFIXES = listOf(
        ".localhost",
        ".local",
        ".localdomain",
        ".internal",
        ".home.arpa",
        ".lan",
        ".invalid",
        ".example",
        ".test",
    )

    private val NUMERIC_LABEL_REGEX = Regex("^(?:\\d+|0[xX][0-9a-fA-F]+)$")

    /**
     * Validates that [rawUrl] uses `http` or `https`, has no embedded credentials, and targets
     * a public hostname or IP literal (no loopback, single-label, link-local, or private ranges).
     */
    fun requirePublicHttpUrl(rawUrl: String): URI {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= MAX_URL_LENGTH) {
            "Invalid fetch URL length"
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("Malformed fetch URL")
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        require(scheme == "https" || scheme == "http") {
            "Blocked fetch URL scheme: ${uri.scheme}"
        }
        require(uri.rawUserInfo == null) {
            "Blocked fetch URL containing credentials"
        }
        require(uri.port == -1 || uri.port in 1..65_535) {
            "Blocked fetch URL port: ${uri.port}"
        }
        val rawHost = uri.host ?: throw IllegalArgumentException("Fetch URL is missing a host")
        val isBracketedIpv6 = rawHost.startsWith("[") && rawHost.endsWith("]")
        val host = rawHost.removePrefix("[").removeSuffix("]").substringBefore('%')
        require(!isBlockedHost(host, isBracketedIpv6)) {
            "Blocked fetch request to non-public host: $host"
        }
        return uri
    }

    fun isBlockedHost(host: String, isBracketedIpv6: Boolean = false): Boolean {
        val normalized = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return true
        if (normalized == "localhost" || normalized == "ip6-localhost" || normalized == "ip6-loopback") return true
        if (BLOCKED_SUFFIXES.any { normalized.endsWith(it) }) return true

        if (isBracketedIpv6 || ':' in normalized) {
            val address = parseIpv6Literal(normalized) ?: return true
            return isNonPublicAddress(address)
        }

        parseStrictIpv4(normalized)?.let { return isNonPublicAddress(it) }

        val labels = normalized.split('.')
        if (labels.size < 2 || labels.any { it.isEmpty() }) return true
        // Reject integer/octal/hex IPv4 shorthand such as 127.1 or 0x7f000001.
        if (labels.all { NUMERIC_LABEL_REGEX.matches(it) }) return true
        return false
    }

    fun isNonPublicAddress(address: InetAddress): Boolean {
        if (
            address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        return when (address) {
            is Inet4Address -> isNonPublicIpv4(address.address)
            is Inet6Address -> isNonPublicIpv6(address.address)
            else -> true
        }
    }

    /** Reads [input] up to [maxBytes], throwing [IOException] if the stream exceeds the cap. */
    fun readBoundedString(
        input: InputStream,
        charset: Charset = Charsets.UTF_8,
        maxBytes: Long = MAX_RESPONSE_BYTES,
    ): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("fetch response exceeds $maxBytes byte limit")
            }
            out.write(buf, 0, read)
        }
        return String(out.toByteArray(), charset)
    }

    private fun parseStrictIpv4(host: String): InetAddress? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            val v = part.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            bytes[i] = v.toByte()
        }
        return runCatching { InetAddress.getByAddress(bytes) }.getOrNull()
    }

    private fun parseIpv6Literal(host: String): InetAddress? {
        if (!host.all { it in '0'..'9' || it in 'a'..'f' || it == ':' || it == '.' }) return null
        return runCatching { InetAddress.getByName("[$host]") }.getOrNull()
    }

    private fun isNonPublicIpv4(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return true
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        return b0 == 0 ||
            b0 == 10 ||
            b0 == 127 ||
            (b0 == 100 && b1 in 64..127) ||
            (b0 == 169 && b1 == 254) ||
            (b0 == 172 && b1 in 16..31) ||
            (b0 == 192 && b1 == 0 && b2 == 0) ||
            (b0 == 192 && b1 == 0 && b2 == 2) ||
            (b0 == 192 && b1 == 168) ||
            (b0 == 198 && b1 in 18..19) ||
            (b0 == 198 && b1 == 51 && b2 == 100) ||
            (b0 == 203 && b1 == 0 && b2 == 113) ||
            b0 >= 224
    }

    private fun isNonPublicIpv6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return true
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if ((b0 and 0xFE) == 0xFC) return true // fc00::/7 ULA
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true // fe80::/10 link-local
        if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return true // fec0::/10 deprecated site-local
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return true // 2001:db8::/32 doc
        val isIpv4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
            (bytes[10].toInt() and 0xFF) == 0xFF &&
            (bytes[11].toInt() and 0xFF) == 0xFF
        if (isIpv4Mapped) return isNonPublicIpv4(bytes.copyOfRange(12, 16))
        val isNat64 = b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B &&
            (4 until 12).all { bytes[it].toInt() == 0 }
        if (isNat64) return isNonPublicIpv4(bytes.copyOfRange(12, 16))
        return false
    }
}
