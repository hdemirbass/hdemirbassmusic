package com.hdemirbassmusic.music.lyrics

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.flac.VorbisComment
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class LocalLyricsReaderTest {
    @Test
    fun findsId3VorbisAndMp4LyricsWithoutConfusingOtherTags() {
        val uslt = byteArrayOf(3) + "eng\u0000ID3 lyrics".toByteArray()
        assertEquals("ID3 lyrics", LocalLyricsReader.extractEmbedded(Metadata(BinaryFrame("USLT", uslt))))
        assertEquals("FLAC lyrics", LocalLyricsReader.extractEmbedded(Metadata(VorbisComment("LYRICS", "FLAC lyrics"))))
        assertEquals("MP4 lyrics", LocalLyricsReader.extractEmbedded(Metadata(TextInformationFrame("USLT", null, listOf("MP4 lyrics")))))
        assertNull(LocalLyricsReader.extractEmbedded(Metadata(VorbisComment("TITLE", "not lyrics"))))
    }

    @Test
    fun rejectsEmptyOrOversizedSidecars() {
        assertNull(LocalLyricsReader.readText(ByteArrayInputStream("  ".toByteArray())))
        assertNull(LocalLyricsReader.readText(ByteArrayInputStream(ByteArray(LocalLyricsCodec.MAX_LYRICS_BYTES + 1))))
        assertEquals("[00:01.00]Hello", LocalLyricsReader.readText(ByteArrayInputStream("\uFEFF[00:01.00]Hello".toByteArray())))
    }
}
