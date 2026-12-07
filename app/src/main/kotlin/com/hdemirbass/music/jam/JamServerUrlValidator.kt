/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.jam

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * Validates external party invite server URLs before connecting.
 *
 * Accepts only public `https://` endpoints without embedded credentials, query strings,
 * fragments, loopback names, single-label intranet hostnames, or non-public IP literals.
 * Never performs DNS resolution so it is safe to call on any thread and in unit tests.
 */
internal object JamServerUrlValidator {
    private val NON_PUBLIC_SUFFIXES = listOf(
        ".localhost",
        ".local",
        ".localdomain",
        ".internal",
        ".home.arpa",
    )

    private val NUMERIC_LABEL_REGEX = Regex("^(?:\\d+|0[xX][0-9a-fA-F]+)$")
    private val IPV4_DOTTED_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    /**
     * Returns a normalized URL without trailing slashes if [raw] is a valid public `https://`
     * endpoint, or `null` if it should be rejected.
     */
    fun normalizeInviteServer(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 } ?: return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        if (uri.port != -1 && uri.port !in 1..65_535) return null

        val rawHost = uri.host ?: return null
        val normalizedHost = rawHost
            .removePrefix("[")
            .removeSuffix("]")
            .substringBefore('%')
            .trimEnd('.')
            .lowercase(Locale.ROOT)
        if (normalizedHost.isEmpty()) return null

        if (isBlockedHost(normalizedHost, isBracketedIpv6 = rawHost.startsWith("[") && rawHost.endsWith("]"))) {
            return null
        }

        val normalizedPath = uri.rawPath.orEmpty().trimEnd('/')
        val portSegment = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
        val authorityHost = if (':' in normalizedHost) "[$normalizedHost]" else normalizedHost
        return "https://$authorityHost$portSegment$normalizedPath"
    }

    /**
     * Checks whether [host] is a loopback, private, link-local, internal, or otherwise non-public
     * hostname or IP literal without performing DNS queries.
     */
    fun isBlockedHost(host: String, isBracketedIpv6: Boolean = ':' in host): Boolean {
        val clean = host.trimEnd('.').lowercase(Locale.ROOT)
        if (clean.isEmpty() || clean.any { it.isWhitespace() || it.isISOControl() }) return true
        if (clean == "localhost" || NON_PUBLIC_SUFFIXES.any { clean.endsWith(it) }) return true

        if (isBracketedIpv6 || ':' in clean) {
            val addr = parseIpv6Literal(clean) ?: return true
            return isNonPublicAddress(addr)
        }

        val ipv4Match = IPV4_DOTTED_REGEX.matchEntire(clean)
        if (ipv4Match != null) {
            val octets = (1..4).map { idx ->
                val part = ipv4Match.groupValues[idx]
                // Reject leading zeroes (octal ambiguity across parsers).
                if (part.length > 1 && part.startsWith('0')) return true
                part.toIntOrNull()?.takeIf { it in 0..255 } ?: return true
            }
            return isNonPublicIpv4(octets[0], octets[1], octets[2], octets[3])
        }

        val labels = clean.split('.')
        // Single-label hosts (intranet names) and integer/hex/octal IP shorthands (e.g. 2130706433, 0x7f000001).
        if (labels.size < 2) return true
        if (labels.all { NUMERIC_LABEL_REGEX.matches(it) }) return true
        if (labels.any { it.isEmpty() || it.startsWith('-') || it.endsWith('-') }) return true

        return false
    }

    fun isNonPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        return when (address) {
            is Inet4Address -> {
                val b = address.address
                isNonPublicIpv4(b[0].toInt() and 0xFF, b[1].toInt() and 0xFF, b[2].toInt() and 0xFF, b[3].toInt() and 0xFF)
            }
            is Inet6Address -> isNonPublicIpv6(address.address)
            else -> true
        }
    }

    private fun isNonPublicIpv4(a: Int, b: Int, c: Int, d: Int): Boolean {
        return when {
            a == 0 -> true // 0.0.0.0/8 unspecified
            a == 10 -> true // 10.0.0.0/8 private
            a == 100 && b in 64..127 -> true // 100.64.0.0/10 CGNAT
            a == 127 -> true // 127.0.0.0/8 loopback
            a == 169 && b == 254 -> true // 169.254.0.0/16 link-local & cloud metadata
            a == 172 && b in 16..31 -> true // 172.16.0.0/12 private
            a == 192 && b == 0 && c == 0 -> true // 192.0.0.0/24 IETF protocol assignments
            a == 192 && b == 0 && c == 2 -> true // 192.0.2.0/24 TEST-NET-1
            a == 192 && b == 168 -> true // 192.168.0.0/16 private
            a == 198 && (b == 18 || b == 19) -> true // 198.18.0.0/15 benchmarking
            a == 198 && b == 51 && c == 100 -> true // 198.51.100.0/24 TEST-NET-2
            a == 203 && b == 0 && c == 113 -> true // 203.0.113.0/24 TEST-NET-3
            a >= 224 -> true // multicast (224/4), reserved (240/4), broadcast (255.255.255.255)
            else -> d < 0 // unreachable guard for exhaustiveness
        }
    }

    private fun isNonPublicIpv6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return true
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF

        // Unique local addresses (fc00::/7)
        if ((b0 and 0xFE) == 0xFC) return true
        // Link-local (fe80::/10) and deprecated site-local (fec0::/10)
        if (b0 == 0xFE && (b1 and 0xC0) in setOf(0x80, 0xC0)) return true
        // Multicast (ff00::/8)
        if (b0 == 0xFF) return true
        // Discard prefix (100::/64)
        if (b0 == 0x01 && b1 == 0x00 && (2..7).all { bytes[it].toInt() == 0 }) return true
        // Documentation (2001:db8::/32)
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return true
        // IPv4-mapped (::ffff:0:0/96) or IPv4-compatible (::/96)
        val prefixZero = (0..9).all { bytes[it].toInt() == 0 }
        val isV4Mapped = prefixZero && (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF
        val isV4Compat = prefixZero && bytes[10].toInt() == 0 && bytes[11].toInt() == 0
        if (isV4Mapped || isV4Compat) {
            return isNonPublicIpv4(
                bytes[12].toInt() and 0xFF,
                bytes[13].toInt() and 0xFF,
                bytes[14].toInt() and 0xFF,
                bytes[15].toInt() and 0xFF,
            )
        }
        // NAT64 well-known prefix (64:ff9b::/96)
        val isNat64 = b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B && (4..11).all { bytes[it].toInt() == 0 }
        if (isNat64) {
            return isNonPublicIpv4(
                bytes[12].toInt() and 0xFF,
                bytes[13].toInt() and 0xFF,
                bytes[14].toInt() and 0xFF,
                bytes[15].toInt() and 0xFF,
            )
        }
        return false
    }

    private fun parseIpv6Literal(host: String): InetAddress? {
        if (!host.all { it in '0'..'9' || it in 'a'..'f' || it == ':' || it == '.' }) return null
        // Passing a strictly syntactic bracketed IPv6 literal to InetAddress.getByName never performs DNS.
        return runCatching { InetAddress.getByName("[$host]") }.getOrNull()
    }
}
