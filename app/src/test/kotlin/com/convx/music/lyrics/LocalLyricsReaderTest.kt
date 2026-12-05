package com.hdemirbassmusic.music.lyrics

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.flac.VorbisComment
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.ID3v1Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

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

    // ---- direct tag reading (jaudiotagger) ----

    @Test
    fun readsEmbeddedFlacLyricsWithTurkishCharacters() {
        val lyrics = embeddedLyricsOf(flacFile(listOf("LYRICS=Birinci satır\nİkinci satır — şarkı sözü")))
        assertEquals("Birinci satır\nİkinci satır — şarkı sözü", lyrics)
    }

    @Test
    fun prefersLyricsKeyOverUnsyncedVariants() {
        val lyrics = embeddedLyricsOf(flacFile(listOf("UNSYNCEDLYRICS=eski sürüm", "LYRICS=güncel sözler")))
        assertEquals("güncel sözler", lyrics)
    }

    @Test
    fun fallsBackToUnsyncedLyricsKey() {
        val lyrics = embeddedLyricsOf(flacFile(listOf("TITLE=Dxd intro", "UNSYNCEDLYRICS=yedek sözler")))
        assertEquals("yedek sözler", lyrics)
    }

    @Test
    fun fallsBackToUnsyncedLyricsKeyWithSpace() {
        val lyrics = embeddedLyricsOf(flacFile(listOf("UNSYNCED LYRICS=boşluklu anahtar")))
        assertEquals("boşluklu anahtar", lyrics)
    }

    @Test
    fun fallsBackToSyncedLyricsKeyLast() {
        val lyrics = embeddedLyricsOf(flacFile(listOf("SYNCEDLYRICS=[00:12.00]eş zamanlı söz")))
        assertEquals("[00:12.00]eş zamanlı söz", lyrics)
    }

    @Test
    fun returnsNullWhenFlacHasNoLyricKey() {
        val lyrics = embeddedLyricsOf(flacFile(listOf("TITLE=Dxd intro", "ARTIST=Rias", "ALBUM=Test")))
        assertNull(lyrics)
    }

    @Test
    fun readsMp3UsltFrameThroughFieldKey() {
        val tag = ID3v23Tag()
        tag.setField(FieldKey.LYRICS, "ID3 lyrics")
        assertEquals("ID3 lyrics", LocalLyricsReader.pickLyrics(tag))
    }

    @Test
    fun readsMp4CopyrightAtomThroughFieldKey() {
        val tag = Mp4Tag()
        tag.setField(FieldKey.LYRICS, "MP4 lyrics")
        assertEquals("MP4 lyrics", LocalLyricsReader.pickLyrics(tag))
    }

    @Test
    fun readsOggVorbisTagThroughFieldKey() {
        val tag = VorbisCommentTag.createNewTag()
        tag.setField(FieldKey.LYRICS, "OGG lyrics")
        assertEquals("OGG lyrics", LocalLyricsReader.pickLyrics(tag))
    }

    @Test
    fun swallowsUnsupportedFieldKeyInsteadOfFailing() {
        // ID3v1 has no lyrics frame: getFirst(FieldKey.LYRICS) throws KeyNotFoundException
        // and every lookup must degrade to a miss, never propagate.
        assertNull(LocalLyricsReader.pickLyrics(ID3v1Tag()))
    }

    @Test
    fun keepsFlacTagImagesUntouchedWhenReadingLyrics() {
        // The FlacTag wrapper also carries picture frames; lyrics lookups go through the
        // wrapped VorbisCommentTag and must not confuse the two.
        val audioFile = AudioFileIO.read(flacFile(listOf("LYRICS=FLAC lyrics")))
        val tag = audioFile.tag
        assertEquals(FlacTag::class.java, tag?.javaClass)
        assertEquals("FLAC lyrics", LocalLyricsReader.pickLyrics(tag as Tag))
    }

    // ---- helpers ----

    private fun embeddedLyricsOf(file: File): String? {
        val tag = AudioFileIO.read(file).tag ?: return null
        return LocalLyricsReader.pickLyrics(tag)
    }

    /** Vorbis comment payload: vendor string + "KEY=value" comment list, little-endian lengths. */
    private fun vorbisCommentPayload(vendor: String, comments: List<String>): ByteArray {
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        out.write(leInt(vendorBytes.size))
        out.write(vendorBytes)
        out.write(leInt(comments.size))
        comments.forEach { comment ->
            val bytes = comment.toByteArray(Charsets.UTF_8)
            out.write(leInt(bytes.size))
            out.write(bytes)
        }
        return out.toByteArray()
    }

    /** One FLAC metadata block: [last|type] flag byte + 3-byte big-endian length + data. */
    private fun flacBlock(last: Boolean, type: Int, data: ByteArray): ByteArray =
        byteArrayOf(((if (last) 0x80 else 0) or type).toByte()) + be24(data.size) + data

    /**
     * A minimal but valid FLAC file: "fLaC" marker, a 34-byte STREAMINFO block
     * (44.1 kHz, 2 channels, 16 bits) and a final VORBIS_COMMENT block. Enough for
     * jaudiotagger to parse a real tag without audio frames. The vendor string also
     * keeps the file above jaudiotagger's 100-byte minimum for a "valid audio file".
     */
    private fun flacFile(comments: List<String>): File {
        val streamInfo = byteArrayOf(
            0x10, 0x00, // min block size 4096
            0x10, 0x00, // max block size 4096
            0x00, 0x00, 0x00, // min frame size
            0x00, 0x00, 0x00, // max frame size
            0x0A, 0xC4.toByte(), // sample rate 44100, bits 19..4
            0x42, // sample rate bits 3..0 = 4, 2 channels, 16-bit high bit
            0xF0.toByte(), // 16 bits per sample, 0 total samples (high nibble)
            0x00, 0x00, 0x00, 0x00, // total samples, low 32 bits
        ) + ByteArray(16) // MD5 signature
        val bytes = "fLaC".toByteArray(Charsets.ISO_8859_1) +
            flacBlock(last = false, type = 0, data = streamInfo) +
            flacBlock(last = true, type = 4, data = vorbisCommentPayload("hdemirbassmusic-unit-test-vendor", comments))
        return File.createTempFile("lyrics", ".flac").apply {
            writeBytes(bytes)
            deleteOnExit()
        }
    }

    private fun leInt(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte(),
    )

    private fun be24(value: Int): ByteArray = byteArrayOf(
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte(),
    )
}
