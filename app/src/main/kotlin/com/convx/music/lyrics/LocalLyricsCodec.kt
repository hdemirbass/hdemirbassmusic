package com.hdemirbassmusic.music.lyrics

import java.nio.charset.Charset
import java.util.Locale

/** Small, bounded parsers for local lyrics metadata and sidecar names. */
internal object LocalLyricsCodec {
    const val MAX_LYRICS_BYTES = 1024 * 1024

    fun sidecarName(audioName: String): String? {
        val dot = audioName.lastIndexOf('.')
        if (dot <= 0 || dot == audioName.lastIndex) return null
        return audioName.substring(0, dot) + ".lrc"
    }

    fun decodeUslt(data: ByteArray): String? {
        if (data.size < 5 || data.size > MAX_LYRICS_BYTES) return null
        val encoding = encoding(data[0]) ?: return null
        val textStart = nextString(data, 4, encoding)?.second ?: return null
        return decode(data, textStart, data.size, encoding).trim('\u0000', '\uFEFF', ' ', '\n', '\r').takeIf { it.isNotBlank() }
    }

    fun decodeSylt(data: ByteArray): String? {
        if (data.size < 7 || data.size > MAX_LYRICS_BYTES || data[4].toInt() != 2) return null
        val encoding = encoding(data[0]) ?: return null
        var offset = nextString(data, 6, encoding)?.second ?: return null
        val result = mutableListOf<String>()
        while (offset < data.size) {
            val (text, next) = nextString(data, offset, encoding) ?: return null
            if (next + 4 > data.size) return null
            val ms = (0..3).fold(0L) { value, i -> (value shl 8) or (data[next + i].toLong() and 0xff) }
            result += String.format(Locale.ROOT, "[%02d:%02d.%03d]%s", ms / 60000, ms / 1000 % 60, ms % 1000, text)
            offset = next + 4
        }
        return result.joinToString("\n").takeIf { result.any { it.substringAfter(']').isNotBlank() } }
    }

    private data class Encoding(val charset: Charset, val delimiterBytes: Int)
    private fun encoding(id: Byte): Encoding? = when (id.toInt()) {
        0 -> Encoding(Charsets.ISO_8859_1, 1)
        1 -> Encoding(Charsets.UTF_16, 2)
        2 -> Encoding(Charsets.UTF_16BE, 2)
        3 -> Encoding(Charsets.UTF_8, 1)
        else -> null
    }

    private fun nextString(bytes: ByteArray, start: Int, encoding: Encoding): Pair<String, Int>? {
        var i = start
        while (i + encoding.delimiterBytes <= bytes.size) {
            val end = if (encoding.delimiterBytes == 1) bytes[i] == 0.toByte()
            else bytes[i] == 0.toByte() && bytes[i + 1] == 0.toByte()
            if (end) return decode(bytes, start, i, encoding).trim('\uFEFF') to (i + encoding.delimiterBytes)
            i += encoding.delimiterBytes
        }
        return null
    }

    private fun decode(data: ByteArray, start: Int, end: Int, encoding: Encoding): String =
        String(data, start, end - start, encoding.charset)
}
