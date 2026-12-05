package com.hdemirbassmusic.music.lyrics

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.exoplayer.MetadataRetriever
import androidx.media3.extractor.metadata.flac.VorbisComment
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Reads lyrics for a local song, in order:
 *
 * 1. Embedded tags, parsed directly with jaudiotagger — FLAC/Ogg VorbisComment
 *    (`LYRICS`, then `UNSYNCEDLYRICS`, `UNSYNCED LYRICS`, `SYNCEDLYRICS`), MP3 ID3v2
 *    USLT (via [FieldKey.LYRICS]) and M4A `©lyr`. This reads only the tag blocks, so
 *    the lyrics no longer depend on the extractor pipeline.
 * 2. A same-named `.lrc` sidecar file.
 * 3. The Media3 [MetadataRetriever] — a last resort for containers jaudiotagger cannot
 *    open (unknown file extension, content URIs whose real path is unavailable) and for
 *    binary ID3 frames like SYLT that the generic key lookup does not cover.
 *
 * Every layer logs what it saw under the `LocalLyrics` tag: when a file reports
 * "no lyrics", the log shows whether the tag block, the sidecar lookup or the
 * extractor came up empty.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object LocalLyricsReader {
    private const val TAG = "LocalLyrics"

    /** Vorbis spellings tried after [FieldKey.LYRICS], in the order tag editors actually write them. */
    private val VORBIS_LYRICS_FALLBACKS = listOf("UNSYNCEDLYRICS", "UNSYNCED LYRICS", "SYNCEDLYRICS")

    suspend fun read(context: Context, id: String): LyricsWithProvider? = withContext(Dispatchers.IO) {
        val uri = if (id.startsWith("/")) Uri.fromFile(File(id)) else Uri.parse(id)
        try {
            readEmbeddedTags(context, uri)?.let { return@withContext LyricsWithProvider(it, "Embedded") }
            readSidecar(context, uri)?.let { return@withContext LyricsWithProvider(it, "Local LRC") }
            readEmbedded(context, uri)?.let { return@withContext LyricsWithProvider(it, "Embedded") }
            Timber.tag(TAG).d("No lyrics found for %s", uri)
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Timber.tag(TAG).d(e, "Lyrics read crashed for %s", uri)
            null
        }
    }

    /**
     * Resolves the real file behind [uri]. jaudiotagger parses `java.io.File` objects:
     * MediaStore rows expose their path through the DATA column, which is readable for
     * audio the app can see (scoped storage maps it through FUSE). A null result here
     * simply falls through to the extractor-based reader.
     */
    private fun resolveFile(context: Context, uri: Uri): File? = try {
        when (uri.scheme) {
            "file" -> uri.path?.let(::File)?.takeIf { it.isFile }
            "content" -> context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DATA),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.let(::File)?.takeIf { it.isFile && it.canRead() }
                } else {
                    null
                }
            }
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    /** Direct tag parse; the primary embedded-lyrics path. */
    private fun readEmbeddedTags(context: Context, uri: Uri): String? {
        val file = resolveFile(context, uri)
        if (file == null) {
            Timber.tag(TAG).d("No readable file path for %s; skipping direct tag read", uri)
            return null
        }
        try {
            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tag
            if (tag == null) {
                Timber.tag(TAG).d("%s has no tag block", file.name)
                return null
            }
            val lyrics = pickLyrics(tag)
            if (lyrics == null) {
                val tagClass = tag.javaClass.simpleName.ifBlank { tag.javaClass.name }
                Timber.tag(TAG).d("No lyric key in %s (%s, %s)", file.name, audioFile.ext, tagClass)
            }
            return lyrics
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Timber.tag(TAG).d(e, "Direct tag read failed for %s; trying the extractor", file.name)
            return null
        }
    }

    /**
     * FieldKey.LYRICS first — jaudiotagger maps it to `LYRICS` on Vorbis tags, the USLT
     * frame on ID3v2 and `©lyr` on MP4 — then the raw Vorbis key variants. All lookups
     * return UTF-8 text, so Turkish and other non-ASCII characters survive unchanged.
     */
    internal fun pickLyrics(tag: Tag): String? {
        val candidates = buildList {
            runCatching { add(tag.getFirst(FieldKey.LYRICS) to FieldKey.LYRICS.name) }
            for (key in VORBIS_LYRICS_FALLBACKS) {
                runCatching { add(tag.getFirst(key) to key) }
            }
        }
        return candidates.firstOrNull { (value, _) -> !value.isNullOrBlank() }
            ?.let { (value, key) ->
                val trimmed = value.trim()
                Timber.tag(TAG).d("Lyric key %s matched: %d chars", key, trimmed.length)
                trimmed.takeIf { it.isNotEmpty() }
            }
    }

    private fun readSidecar(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") {
            val audio = File(uri.path ?: return null)
            val name = LocalLyricsCodec.sidecarName(audio.name) ?: return null
            return runCatching { File(audio.parentFile, name).inputStream().use(::readText) }.getOrNull()
        }
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) return null
        val resolver = context.contentResolver
        return runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                val path = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: return@runCatching null
                val audio = File(path)
                val name = LocalLyricsCodec.sidecarName(audio.name) ?: return@runCatching null
                File(audio.parentFile, name).inputStream().use(::readText)
            } else {
                val location = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) to it.getString(1) else null
                } ?: return@runCatching null
                val name = LocalLyricsCodec.sidecarName(location.first ?: return@runCatching null) ?: return@runCatching null
                val path = location.second ?: return@runCatching null
                val collection = MediaStore.Files.getContentUri(MediaStore.getVolumeName(uri))
                val found = resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=? COLLATE NOCASE",
                    arrayOf(path, name), null)?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: return@runCatching null
                resolver.openInputStream(ContentUris.withAppendedId(collection, found))?.use(::readText)
            }
        }.getOrNull()
    }

    fun readText(input: InputStream): String? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > LocalLyricsCodec.MAX_LYRICS_BYTES) return null
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name()).trimStart('\uFEFF').trim().takeIf { it.isNotBlank() }
    }

    private fun readEmbedded(context: Context, uri: Uri): String? {
        val future = MetadataRetriever.retrieveMetadata(context, MediaItem.fromUri(uri))
        try {
            val groups = future.get(8, TimeUnit.SECONDS)
            for (groupIndex in 0 until groups.length) {
                val group = groups[groupIndex]
                for (trackIndex in 0 until group.length) {
                    group.getFormat(trackIndex).metadata?.let { metadata ->
                        extractEmbedded(metadata)?.let { return it }
                    }
                }
            }
            Timber.tag(TAG).d("Extractor metadata has no lyric entry for %s", uri)
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            Timber.tag(TAG).d("Extractor metadata read interrupted for %s", uri)
            return null
        } catch (e: Exception) {
            Timber.tag(TAG).d(e, "Extractor metadata read failed for %s", uri)
            return null
        } finally {
            future.cancel(true)
        }
    }

    internal fun extractEmbedded(metadata: Metadata): String? {
        for (i in 0 until metadata.length()) {
            val entry = metadata[i]
            val result = when (entry) {
                is BinaryFrame -> when (entry.id) {
                    "USLT", "ULT" -> LocalLyricsCodec.decodeUslt(entry.data)
                    "SYLT", "SLT" -> LocalLyricsCodec.decodeSylt(entry.data)
                    else -> null
                }
                is TextInformationFrame -> if (entry.id == "USLT" || entry.id == "©lyr" ||
                    (entry.id == "TXXX" && entry.description?.equals("LYRICS", true) == true)) entry.values.firstOrNull() else null
                is VorbisComment -> if (entry.key.equals("LYRICS", true) || entry.key.equals("UNSYNCEDLYRICS", true) ||
                    entry.key.equals("UNSYNCED LYRICS", true) || entry.key.equals("SYNCEDLYRICS", true)) entry.value else null
                else -> null
            }
            if (!result.isNullOrBlank()) return result.trim()
        }
        return null
    }
}
