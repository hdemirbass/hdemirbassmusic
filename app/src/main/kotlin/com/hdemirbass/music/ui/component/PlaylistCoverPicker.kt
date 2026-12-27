/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.ui.component

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.hdemirbassmusic.music.R
import com.hdemirbassmusic.music.constants.DarkModeKey
import com.hdemirbassmusic.music.library.PlaylistCommands
import com.hdemirbassmusic.music.ui.ios.compat.AppTheme
import com.hdemirbassmusic.music.ui.screens.playlist.uriToByteArray
import com.hdemirbassmusic.music.ui.screens.settings.DarkMode
import com.hdemirbassmusic.music.utils.rememberEnumPreference
import com.hdemirbassmusic.music.utils.reportException
import com.music.innertube.YouTube
import com.yalantis.ucrop.UCrop
import io.ktor.client.plugins.ClientRequestException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import timber.log.Timber
import java.io.File

private const val COVER_CROP_FILE_PREFIX = "playlist_cover_crop"

/**
 * The crop that is currently being picked, kept in process scope instead of composition scope.
 *
 * UCropActivity runs in this process and writes the cropped JPEG to the destination file before
 * it returns, so the file is the durable record of a confirmed crop. Composition state is not:
 * `rememberSaveable` and `rememberCoroutineScope()` are both dropped when the composition that
 * owns the picker is disposed, and it is disposed while the cropper is in front whenever the host
 * activity is recreated or the menu that launched the picker closes. Every crop then landed in
 * `cacheDir` and was never persisted, because the result callback had no destination left to look
 * at and the save coroutine had been cancelled with its scope.
 */
internal object PlaylistCoverCropSession {
    private val lock = Any()
    private var pending: PendingCrop? = null
    private var savingPlaylistId: String? = null

    private data class PendingCrop(val playlistId: String, val destination: File)

    /** Records the file UCrop is about to write, before the cropper opens. */
    fun begin(playlistId: String, destination: File) {
        synchronized(lock) {
            pending = PendingCrop(playlistId, destination)
            savingPlaylistId = null
        }
    }

    /** The destination waiting for [playlistId], if the cropper has not reported back yet. */
    fun pendingFor(playlistId: String): File? = synchronized(lock) {
        pending?.takeIf { it.playlistId == playlistId }?.destination
    }

    /**
     * Claims [crop] for [playlistId] so exactly one caller persists it; returns false when a save
     * for that playlist is already running. A written crop is always accepted, so a result that
     * arrives after the pending destination was replaced is still persisted.
     */
    fun claim(playlistId: String, crop: File): Boolean = synchronized(lock) {
        if (savingPlaylistId == playlistId) return@synchronized false
        if (pending?.destination?.absolutePath == crop.absolutePath) pending = null
        savingPlaylistId = playlistId
        true
    }

    fun release(playlistId: String) {
        synchronized(lock) {
            if (savingPlaylistId == playlistId) savingPlaylistId = null
        }
    }

    fun clear(playlistId: String) {
        synchronized(lock) {
            if (pending?.playlistId == playlistId) pending = null
        }
    }
}

/**
 * Sets up the pick → crop → save flow for a playlist cover and returns a lambda that launches it.
 * The cover is saved to the DB thumbnail for local playlists, and uploaded to YouTube Music for
 * synced ones.
 *
 * @param onError surfaces a message (e.g. HTTP failure) to the caller.
 * @param onCoverSaved receives the stored cover uri once the playlist row points at it.
 */
@Composable
fun rememberPlaylistCoverPicker(
    playlistId: String,
    browseId: String?,
    isEditable: Boolean,
    onError: (String) -> Unit = {},
    onCoverSaved: (String) -> Unit = {},
): () -> Unit {
    val context = LocalContext.current
    val playlistCommands: PlaylistCommands = koinInject()
    // App scope, not the composition scope: copying the crop out of cacheDir and writing the
    // playlist row must finish even when this screen's composition goes away mid-save.
    val appScope: CoroutineScope = koinInject()
    val (darkMode) = rememberEnumPreference(DarkModeKey, DarkMode.AUTO)
    val darkTheme = darkMode == DarkMode.ON || (darkMode == DarkMode.AUTO && isSystemInDarkTheme())
    val cropColor = AppTheme.colorScheme

    fun failSavingCover() {
        val message = context.getString(R.string.playlist_cover_save_failed)
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        onError(message)
    }

    /** Best effort: the local cover is already stored when this runs. */
    suspend fun uploadCoverToYouTube(cropped: Uri) {
        if (browseId == null || !isEditable) return
        val bytes = withContext(Dispatchers.IO) { uriToByteArray(context, cropped) } ?: return
        val result = withContext(Dispatchers.IO) { YouTube.uploadCustomThumbnailLink(browseId, bytes) }
        result.onFailure { error ->
            if (error is ClientRequestException) {
                withContext(Dispatchers.Main) {
                    onError("${error.response.status.value} ${error.response.status.description}")
                }
            }
            reportException(error)
        }
    }

    /**
     * Persists a confirmed crop and points the playlist at it. Returns nothing; failures are
     * reported through [failSavingCover] exactly once.
     */
    fun persistCover(cropped: File) {
        if (playlistId.isEmpty() || !PlaylistCoverCropSession.claim(playlistId, cropped)) return
        val croppedUri = cropped.toUri()
        appScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    saveCroppedPlaylistCover(context, playlistCommands, playlistId, croppedUri)
                }
                if (saved == null) {
                    withContext(Dispatchers.Main) { failSavingCover() }
                    return@launch
                }
                withContext(Dispatchers.Main) { onCoverSaved(saved) }
                // Reads the cropped cache file, so it has to run before the cleanup below.
                uploadCoverToYouTube(croppedUri)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    // Keep the destination of a crop the user already started meanwhile.
                    deleteCoverCrops(
                        context = context,
                        playlistId = playlistId,
                        keep = PlaylistCoverCropSession.pendingFor(playlistId),
                    )
                }
                PlaylistCoverCropSession.release(playlistId)
            }
        }
    }

    /**
     * Saves a crop that UCrop finished writing but whose activity result never reached this
     * composition: the pending destination, or a crop file left in cacheDir by an earlier
     * process. A written file is always a user-confirmed crop — UCrop only writes on crop.
     */
    fun recoverWrittenCover() {
        if (playlistId.isEmpty()) return
        val pending = PlaylistCoverCropSession.pendingFor(playlistId)
        if (pending != null) {
            // A crop is in flight for this playlist, so only its own destination may be saved:
            // a leftover file here would be an older pick, not the one the user is cropping.
            if (isWrittenCoverCrop(pending)) persistCover(pending)
            return
        }
        findWrittenCoverCrop(context, playlistId)?.let(::persistCover)
    }

    val cropLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val cropError = data?.let { runCatching { UCrop.getError(it) }.getOrNull() }
        val output = data?.let { runCatching { UCrop.getOutput(it) }.getOrNull() }
        // The pending destination is the file UCrop writes, so it is also the fallback when the
        // result carries no data (an activity recreation drops the extras but not the file).
        val cropped = output?.takeIf { it.scheme == "file" }?.path?.let(::File)
            ?: PlaylistCoverCropSession.pendingFor(playlistId)

        when {
            cropError != null -> {
                Timber.w(cropError, "Cropping the playlist cover for %s failed", playlistId)
                cropped?.delete()
                PlaylistCoverCropSession.clear(playlistId)
                failSavingCover()
            }
            // Persist whenever the cropper actually wrote a file, including when the result came
            // back as CANCELED: a written crop means the user confirmed it.
            cropped != null && isWrittenCoverCrop(cropped) -> persistCover(cropped)
            result.resultCode == Activity.RESULT_CANCELED -> {
                // Backed out of the cropper: nothing was written, so stay silent.
                PlaylistCoverCropSession.clear(playlistId)
            }
            else -> {
                PlaylistCoverCropSession.clear(playlistId)
                failSavingCover()
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        recoverWrittenCover()
    }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { pickedUri ->
        if (pickedUri == null) return@rememberLauncherForActivityResult
        val destination = File(context.cacheDir, coverCropFileName(playlistId, System.currentTimeMillis()))
        PlaylistCoverCropSession.begin(playlistId, destination)
        // Drop crops this playlist left behind; this one is written by the cropper next.
        appScope.launch(Dispatchers.IO) {
            deleteCoverCrops(context, playlistId, keep = destination)
        }
        val options = UCrop.Options().apply {
            setCompressionFormat(Bitmap.CompressFormat.JPEG)
            setCompressionQuality(90)
            setHideBottomControls(true)
            setToolbarTitle(context.getString(R.string.edit_playlist_cover))
            setStatusBarLight(!darkTheme)
            setToolbarColor(cropColor.surface.toArgb())
            setToolbarWidgetColor(cropColor.inverseSurface.toArgb())
            setRootViewBackgroundColor(cropColor.surface.toArgb())
            setLogoColor(cropColor.surface.toArgb())
        }
        // 1:1 is enforced by UCrop's target aspect ratio (freestyle cropping stays disabled).
        // App-private cacheDir as the destination: UCropActivity runs in this process, so a plain
        // file:// uri skips FileProvider grants entirely.
        val intent = UCrop.of(pickedUri, destination.toUri())
            .withAspectRatio(1f, 1f)
            .withOptions(options)
            .getIntent(context)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        cropLauncher.launch(intent)
    }

    return remember(pickLauncher, playlistId) {
        {
            if (playlistId.isNotEmpty()) {
                pickLauncher.launch(
                    PickVisualMediaRequest(mediaType = ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        }
    }
}

/**
 * Persists [cropped] into filesDir and points the playlist row at it.
 *
 * Cancellation is the caller's business: the crop stays on disk until the caller deletes it.
 * Returns the stored cover uri, or null when the copy or the DB write failed.
 */
internal suspend fun saveCroppedPlaylistCover(
    context: Context,
    playlistCommands: PlaylistCommands,
    playlistId: String,
    cropped: Uri,
): String? {
    val stored = persistPlaylistCover(context, cropped, playlistId) ?: return null
    if (!playlistCommands.updatePlaylistThumbnail(playlistId, stored.toString())) {
        // The playlist row is gone; do not leave a cover nothing can reference.
        stored.path?.let { runCatching { File(it).delete() } }
        return null
    }
    return stored.toString()
}

/** True for a cropped file UCrop has finished writing. UCrop writes the file only on crop. */
internal fun isWrittenCoverCrop(file: File): Boolean = file.isFile && file.length() > 0L

/** Crop files cached for [playlistId], newest first. */
internal fun coverCropFiles(context: Context, playlistId: String): List<File> {
    val safeId = safePlaylistCoverId(playlistId)
    return context.cacheDir.listFiles { file -> isCoverCropFileFor(file.name, safeId) }
        ?.sortedByDescending { it.lastModified() }
        .orEmpty()
}

/** The newest written crop cached for [playlistId], if any. */
internal fun findWrittenCoverCrop(context: Context, playlistId: String): File? =
    coverCropFiles(context, playlistId).firstOrNull { isWrittenCoverCrop(it) }

/** Deletes every cached crop for [playlistId], except [keep]. Never touches filesDir covers. */
internal fun deleteCoverCrops(context: Context, playlistId: String, keep: File? = null) {
    coverCropFiles(context, playlistId).forEach { file ->
        if (file != keep) runCatching { file.delete() }
    }
}

/** Timestamped crop filename, attributed to its playlist so it survives a process restart. */
internal fun coverCropFileName(playlistId: String, timestampMillis: Long): String =
    "${COVER_CROP_FILE_PREFIX}_${safePlaylistCoverId(playlistId)}_$timestampMillis.jpg"

/** True for a cached crop of [safeId] (see [safePlaylistCoverId]). */
internal fun isCoverCropFileFor(fileName: String, safeId: String): Boolean =
    fileName.startsWith("${COVER_CROP_FILE_PREFIX}_${safeId}_") && fileName.endsWith(".jpg")

/** Filesystem-safe playlist id for cover filenames: every unsafe char becomes `_`. */
internal fun safePlaylistCoverId(playlistId: String): String =
    playlistId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "playlist" }

/**
 * Timestamped cover filename. The fresh timestamp is deliberate: the stored
 * `thumbnailUrl` changes on every pick, so Coil's uri-keyed memory/disk cache
 * can never serve the previous cover for the new one.
 */
internal fun playlistCoverFileName(playlistId: String, timestampMillis: Long): String =
    "${safePlaylistCoverId(playlistId)}_$timestampMillis.jpg"

/** True for cover files previously persisted for [safeId] (see [safePlaylistCoverId]). */
internal fun isPlaylistCoverFileFor(fileName: String, safeId: String): Boolean =
    fileName.startsWith("${safeId}_") && fileName.endsWith(".jpg")

/**
 * Copies the cropped cover out of the volatile cache dir into filesDir so it survives cache
 * eviction, using a fresh timestamped filename (which also busts Coil's uri-keyed cache) and
 * deleting any prior cover for this playlist. The copy lands in a temp file first and is
 * renamed into place, so a failed/interrupted copy never leaves a truncated cover behind.
 * Returns the persisted file uri, or null on failure (logged, never swallowed silently);
 * [CancellationException] always propagates.
 */
internal fun persistPlaylistCover(
    context: Context,
    src: Uri,
    playlistId: String,
    timestampMillis: Long = System.currentTimeMillis(),
): Uri? {
    val safeId = safePlaylistCoverId(playlistId)
    val dir = File(context.filesDir, "playlist_covers").apply { mkdirs() }
    val dest = File(dir, playlistCoverFileName(playlistId, timestampMillis))
    val tmp = File(dir, ".${dest.name}.tmp")
    try {
        val copied = context.contentResolver.openInputStream(src)?.use { input ->
            tmp.outputStream().use { out -> input.copyTo(out) }
            true
        } ?: false
        if (!copied || tmp.length() == 0L) {
            Timber.w("Playlist cover %s could not be read from %s", playlistId, src)
            tmp.delete()
            return null
        }
        if (!tmp.renameTo(dest)) {
            tmp.inputStream().use { input -> dest.outputStream().use { out -> input.copyTo(out) } }
            tmp.delete()
            if (dest.length() == 0L) {
                dest.delete()
                return null
            }
        }
        dir.listFiles { f -> f != dest && isPlaylistCoverFileFor(f.name, safeId) }?.forEach { it.delete() }
        return dest.toUri()
    } catch (e: CancellationException) {
        tmp.delete()
        throw e
    } catch (e: Exception) {
        tmp.delete()
        Timber.e(e, "Failed to persist playlist cover for %s", playlistId)
        return null
    }
}
