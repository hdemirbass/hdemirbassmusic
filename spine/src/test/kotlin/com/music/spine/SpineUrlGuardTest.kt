package com.music.spine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress

class SpineUrlGuardTest {
    @Test
    fun allowsPublicHttpAndHttpsUrls() {
        assertEquals("https", SpineUrlGuard.requirePublicHttpUrl("https://api.example.org/v1/search?q=test").scheme)
        assertEquals("http", SpineUrlGuard.requirePublicHttpUrl("http://1.1.1.1/track").scheme)
        assertEquals("https", SpineUrlGuard.requirePublicHttpUrl("https://[2606:4700:4700::1111]/x").scheme)
    }

    @Test
    fun rejectsPrivateLoopbackLinkLocalSchemesAndCredentials() {
        listOf(
            "",
            "file:///etc/passwd",
            "ftp://example.org/file",
            "javascript:alert(1)",
            "https://user:pass@api.example.org/v1",
            "http://localhost/admin",
            "http://foo.localhost/admin",
            "http://service.internal/secret",
            "http://router.local/",
            "http://metadata/",
            "http://127.0.0.1:8080/",
            "http://127.1/",
            "http://0x7f000001/",
            "http://10.0.0.1/",
            "http://100.64.0.1/",
            "http://169.254.169.254/latest/meta-data/",
            "http://172.16.0.1/",
            "http://192.168.0.1/",
            "http://0.0.0.0/",
            "http://[::1]/",
            "http://[fe80::1]/",
            "http://[fd00::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://[::ffff:169.254.169.254]/",
        ).forEach { url ->
            assertThrows("Expected rejection for $url", IllegalArgumentException::class.java) {
                SpineUrlGuard.requirePublicHttpUrl(url)
            }
        }
    }

    @Test
    fun classifiesResolvedInetAddresses() {
        assertTrue(SpineUrlGuard.isNonPublicAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))))
        assertTrue(SpineUrlGuard.isNonPublicAddress(InetAddress.getByAddress(byteArrayOf(10, 1, 2, 3))))
        assertTrue(SpineUrlGuard.isNonPublicAddress(InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))))
        assertTrue(SpineUrlGuard.isNonPublicAddress(InetAddress.getByAddress(byteArrayOf(100, 100, 1, 1))))
        assertTrue(!SpineUrlGuard.isNonPublicAddress(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))))
    }

    @Test
    fun readBoundedStringEnforcesByteCap() {
        assertEquals("hello", SpineUrlGuard.readBoundedString("hello".byteInputStream(), maxBytes = 5))
        assertThrows(IOException::class.java) {
            SpineUrlGuard.readBoundedString("hello!".byteInputStream(), maxBytes = 5)
        }
    }
}
