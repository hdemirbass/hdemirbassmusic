package com.hdemirbassmusic.music.jam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JamServerUrlValidatorTest {
    @Test
    fun acceptsPublicHttpsEndpointsAndStripsTrailingSlashes() {
        assertEquals(
            "https://party.hdemirbass.dev",
            JamServerUrlValidator.normalizeInviteServer("https://party.hdemirbass.dev/"),
        )
        assertEquals(
            "https://party.hdemirbass.dev:8443/jam",
            JamServerUrlValidator.normalizeInviteServer("  https://party.hdemirbass.dev:8443/jam///  "),
        )
        assertEquals(
            "https://1.1.1.1",
            JamServerUrlValidator.normalizeInviteServer("https://1.1.1.1"),
        )
        assertEquals(
            "https://[2606:4700:4700::1111]",
            JamServerUrlValidator.normalizeInviteServer("https://[2606:4700:4700::1111]/"),
        )
    }

    @Test
    fun rejectsCleartextCredentialsQueriesAndFragments() {
        listOf(
            "",
            "   ",
            "http://party.hdemirbass.dev",
            "ws://party.hdemirbass.dev",
            "wss://party.hdemirbass.dev",
            "file:///etc/passwd",
            "https://user:pass@party.hdemirbass.dev",
            "https://party.hdemirbass.dev?foo=bar",
            "https://party.hdemirbass.dev#frag",
            "https://party.hdemirbass.dev:70000",
        ).forEach { raw ->
            assertNull("Expected rejection for $raw", JamServerUrlValidator.normalizeInviteServer(raw))
        }
    }

    @Test
    fun rejectsLoopbackPrivateLinkLocalReservedAndShorthandHosts() {
        listOf(
            "https://localhost",
            "https://sub.localhost",
            "https://printer.local",
            "https://api.internal",
            "https://intranet",
            "https://127.0.0.1",
            "https://127.1",
            "https://0x7f000001",
            "https://2130706433",
            "https://0.0.0.0",
            "https://10.0.0.5",
            "https://100.64.0.1",
            "https://169.254.169.254",
            "https://172.16.0.1",
            "https://192.168.1.1",
            "https://198.18.0.1",
            "https://224.0.0.1",
            "https://[::1]",
            "https://[fe80::1]",
            "https://[fc00::1]",
            "https://[fd12:3456::1]",
            "https://[::ffff:127.0.0.1]",
            "https://[::ffff:10.0.0.1]",
            "https://[64:ff9b::192.168.1.1]",
            "https://[2001:db8::1]",
        ).forEach { raw ->
            assertNull("Expected rejection for $raw", JamServerUrlValidator.normalizeInviteServer(raw))
        }
    }
}
