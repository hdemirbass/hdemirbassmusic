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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Best-effort reads; scoped storage may require the user to import an LRC explicitly. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object LocalLyricsReader {
    suspend fun read(context: Context, id: String): LyricsWithProvider? = withContext(Dispatchers.IO) {
        val uri = if (id.startsWith("/")) Uri.fromFile(File(id)) else Uri.parse(id)
        try {
            readSidecar(context, uri)?.let { return@withContext LyricsWithProvider(it, "Local LRC") }
            readEmbedded(context, uri)?.let { return@withContext LyricsWithProvider(it, "Embedded") }
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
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
                is TextInformationFrame -> if (entry.id == "USLT" ||
                    (entry.id == "TXXX" && entry.description?.equals("LYRICS", true) == true)) entry.values.firstOrNull() else null
                is VorbisComment -> if (entry.key.equals("LYRICS", true) || entry.key.equals("UNSYNCEDLYRICS", true) ||
                    entry.key.equals("SYNCEDLYRICS", true)) entry.value else null
                else -> null
            }
            if (!result.isNullOrBlank()) return result.trim()
        }
        return null
    }
}
