package com.hdemirbassmusic.music.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalLyricsCodecTest {
    @Test
    fun matchesTheAudioFileNameRatherThanTheSongTitle() {
        assertEquals("Song.Live.lrc", LocalLyricsCodec.sidecarName("Song.Live.FLAC"))
        assertNull(LocalLyricsCodec.sidecarName("no-extension"))
        assertNull(LocalLyricsCodec.sidecarName(".hidden"))
    }

    @Test
    fun parsesId3UnsyncedUtf8AndUtf16() {
        val utf8 = byteArrayOf(3) + "eng".toByteArray() + "desc\u0000Hello\nworld".toByteArray()
        assertEquals("Hello\nworld", LocalLyricsCodec.decodeUslt(utf8))
        val utf16 = byteArrayOf(1) + "eng".toByteArray() + byteArrayOf(0, 0) + "Merhaba".toByteArray(Charsets.UTF_16)
        assertEquals("Merhaba", LocalLyricsCodec.decodeUslt(utf16))
        assertNull(LocalLyricsCodec.decodeUslt(byteArrayOf(3, 1, 2)))
    }

    @Test
    fun parsesId3SyncedLyricsOnlyForMillisecondTimestamps() {
        val header = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(2, 1, 0)
        val payload = "Hello\u0000".toByteArray() + byteArrayOf(0, 0, 4, 0xD2.toByte()) +
            "World\u0000".toByteArray() + byteArrayOf(0, 0, 8, 0x98.toByte())
        assertEquals("[00:01.234]Hello\n[00:02.200]World", LocalLyricsCodec.decodeSylt(header + payload))
        assertNull(LocalLyricsCodec.decodeSylt(byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(1, 1, 0) + payload))
        assertNull(LocalLyricsCodec.decodeSylt(header + payload.dropLast(1).toByteArray()))
    }
}
