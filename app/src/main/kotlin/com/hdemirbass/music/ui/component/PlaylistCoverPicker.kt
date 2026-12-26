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
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import com.hdemirbassmusic.music.ui.ios.compat.AppTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.music.innertube.YouTube
import com.hdemirbassmusic.music.R
import com.hdemirbassmusic.music.constants.DarkModeKey
import com.hdemirbassmusic.music.library.PlaylistCommands
import com.hdemirbassmusic.music.ui.screens.settings.DarkMode
import com.hdemirbassmusic.music.ui.screens.playlist.uriToByteArray
import com.hdemirbassmusic.music.utils.rememberEnumPreference
import com.hdemirbassmusic.music.utils.reportException
import com.yalantis.ucrop.UCrop
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.ktor.client.plugins.ClientRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import timber.log.Timber
import java.io.File

/**
 * Sets up the pick → crop → save flow for a playlist cover and returns a lambda that
 * launches it. Saves to the DB thumbnail for local playlists; uploads to YouTube Music
 * for synced ones. Shared by the playlist header and the playlist menu.
 *
 * @param onError surfaces a message (e.g. HTTP failure) to the caller.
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
    val (darkMode) = rememberEnumPreference(DarkModeKey, DarkMode.AUTO)
    val darkTheme = darkMode == DarkMode.ON || (darkMode == DarkMode.AUTO && isSystemInDarkTheme())
    val cropColor = AppTheme.colorScheme
    val scope = rememberCoroutineScope()

    // Saveable so a configuration change / recreation while UCrop sits on top does
    // not lose the destination uri: the crop callback falls back to it, and the
    // ON_RESUME recovery below salvages the crop from it if the callback is lost.
    var pendingCropDestUri by rememberSaveable { mutableStateOf<String?>(null) }

    // Every failure path is loud: the caller's onError plus a Toast -- so a
    // missing onError or dead SnackbarHost can never swallow a failed cover
    // save silently again. (Log.w is kept for devices that allow logcat;
    // Samsung suppresses app logcat entirely, hence the Toast.)
    fun failSavingCover() {
        val message = context.getString(R.string.playlist_cover_save_failed)
        Log.w("COVER_DEBUG", message)
        onError(message)
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    // Persists a finished crop and updates the DB, launched directly in this
    // composable's scope from the crop callback (and from the ON_RESUME
    // recovery). This used to bounce through a mutableStateOf<Uri?> read by a
    // LaunchedEffect(result.value): a lost/cancelled effect silently dropped
    // the save -- on-device, cache/playlist_cover_crop_*.jpg files were
    // written by UCropActivity on every attempt but, after the first success,
    // never reached files/playlist_covers/ and no error was shown.
    fun handleCroppedCover(output: Uri, confirmedOk: Boolean, hasCropError: Boolean) {
        // Consume the pending destination first (main thread) so the callback
        // and the recovery path cannot handle the same crop twice.
        pendingCropDestUri = null
        scope.launch {
            withContext(Dispatchers.IO) {
                val destFile = output.takeIf { it.scheme == "file" }?.path?.let { File(it) }
                val written = destFile?.let { it.exists() && it.length() > 0L } ?: false
                // UCropActivity writes the cropped JPEG to the dest file before
                // returning, so a written, non-empty dest means the user
                // confirmed -- persist even if the result code came back
                // CANCELED. No file + CANCELED + no error is a plain user
                // back-out of the cropper: stay silent.
                val canPersist = !hasCropError && (written || destFile == null)
                if (!canPersist) {
                    destFile?.delete()
                    if (hasCropError || confirmedOk) {
                        withContext(Dispatchers.Main) { failSavingCover() }
                    }
                    return@withContext
                }
                val localUri = persistPlaylistCover(context, output, playlistId)
                if (localUri == null) {
                    destFile?.delete()
                    withContext(Dispatchers.Main) { failSavingCover() }
                    return@withContext
                }
                val updated = playlistCommands.updatePlaylistThumbnail(playlistId, localUri.toString())
                Log.w("COVER_DEBUG", "DB thumbnail update result=$updated playlistId=$playlistId")
                if (!updated) {
                    Timber.w("Playlist cover saved to disk but playlist $playlistId no longer exists")
                    destFile?.delete()
                    withContext(Dispatchers.Main) { failSavingCover() }
                    return@withContext
                }
                withContext(Dispatchers.Main) {
                    onCoverSaved(localUri.toString())
                }
                // Owned/synced playlists: also push the cover to YouTube (best-effort).
                // Reads the cropped cache file, so it must run before cleanup below.
                if (browseId != null && isEditable) {
                    val bytes = uriToByteArray(context, output)
                    if (bytes != null) {
                        YouTube.uploadCustomThumbnailLink(browseId, bytes)
                            .onFailure {
                                if (it is ClientRequestException) {
                                    onError("${it.response.status.value} ${it.response.status.description}")
                                }
                                reportException(it)
                            }
                    }
                }
                // The crop temp in cacheDir is consumed now; delete it (and any
                // orphans from earlier dropped results) so cacheDir cannot leak.
                destFile?.delete()
                context.cacheDir.listFiles { it.name.startsWith("playlist_cover_crop_") }
                    ?.forEach { it.delete() }
            }
        }
    }

    val cropLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val pendingUri = pendingCropDestUri?.let { runCatching { it.toUri() }.getOrNull() }
        val cropError = res.data?.let { runCatching { UCrop.getError(it) }.getOrNull() }
        val output = res.data?.let { runCatching { UCrop.getOutput(it) }.getOrNull() } ?: pendingUri
        // TEMP diagnostic: show the raw UCrop result on-device (some OEMs
        // suppress app logcat entirely, so Log.w alone is invisible there).
        Toast.makeText(
            context,
            "Crop result: code=${res.resultCode} output=${output != null} error=${cropError != null}",
            Toast.LENGTH_SHORT,
        ).show()
        when {
            cropError != null -> {
                Log.w("COVER_DEBUG", "UCrop failed: ${cropError.message}")
                pendingUri?.takeIf { it.scheme == "file" }?.path?.let { File(it) }?.delete()
                pendingCropDestUri = null
                failSavingCover()
            }
            output != null -> handleCroppedCover(
                output,
                confirmedOk = res.resultCode == Activity.RESULT_OK,
                hasCropError = false,
            )
            res.resultCode == Activity.RESULT_CANCELED -> {
                // User backed out of the cropper: clear the pending dest so the
                // recovery path cannot resurrect it, and stay silent.
                pendingUri?.takeIf { it.scheme == "file" }?.path?.let { File(it) }?.delete()
                pendingCropDestUri = null
            }
            else -> {
                pendingCropDestUri = null
                failSavingCover()
            }
        }
    }

    // Recovery for a lost crop callback: if the host activity was recreated
    // while UCropActivity was in front (the pending activity result is then
    // dropped for a launcher whose registration did not survive), the callback
    // above never fires -- but the saveable pending destination and UCrop's
    // written file are both still there on resume. Persist from them. If the
    // file is not written yet (resume right after the photo picker, crop still
    // in flight), do nothing and keep waiting for the real callback.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val pending = pendingCropDestUri ?: return@LifecycleEventEffect
        val uri = runCatching { pending.toUri() }.getOrNull() ?: return@LifecycleEventEffect
        val file = uri.takeIf { it.scheme == "file" }?.path?.let { File(it) }
        if (file != null && file.exists() && file.length() > 0L) {
            handleCroppedCover(uri, confirmedOk = false, hasCropError = false)
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        Log.w("COVER_DEBUG", "Photo picker returned uri=$uri")
        uri?.let { sourceUri ->
            val destFile = File(context.cacheDir, "playlist_cover_crop_${System.currentTimeMillis()}.jpg")
            // App-private cacheDir: UCropActivity runs in this process, so a plain
            // file:// destination skips FileProvider write/grant behavior entirely.
            val destUri = destFile.toUri()
            pendingCropDestUri = destUri.toString()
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
            val intent = UCrop.of(sourceUri, destUri)
                .withAspectRatio(1f, 1f)
                .withOptions(options)
                .getIntent(context)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            Log.w("COVER_DEBUG", "Launching UCrop dest=$destUri")
            cropLauncher.launch(intent)
        }
    }

    return {
        Log.w("COVER_DEBUG", "Cover picker tapped playlistId=$playlistId")
        pickLauncher.launch(
            PickVisualMediaRequest(mediaType = ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }
}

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
            Log.w("COVER_DEBUG", "Persist playlist cover: no data copied from $src")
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
        Timber.e(e, "Failed to persist playlist cover for $playlistId")
        return null
    }
}
