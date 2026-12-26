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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import io.ktor.client.plugins.ClientRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

    val result = remember { mutableStateOf<Uri?>(null) }
    // Saveable so a configuration change / recreation while UCrop sits on top does
    // not lose the destination uri the crop result falls back to.
    var pendingCropDestUri by rememberSaveable { mutableStateOf<String?>(null) }

    // Every failure path is loud: release-visible logcat, the caller's onError,
    // and a Toast — so a missing onError or dead SnackbarHost can never swallow
    // a failed cover save silently again.
    fun failSavingCover() {
        val message = context.getString(R.string.playlist_cover_save_failed)
        Log.w("COVER_DEBUG", message)
        onError(message)
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val cropLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        Log.w("COVER_DEBUG", "Crop finished resultCode=${res.resultCode} pending=$pendingCropDestUri")
        if (res.resultCode == Activity.RESULT_OK) {
            val output = res.data?.let { UCrop.getOutput(it) }
                ?: pendingCropDestUri?.let { runCatching { it.toUri() }.getOrNull() }
            if (output != null) {
                result.value = output
            } else {
                // RESULT_OK without an output uri must never fall through silently.
                failSavingCover()
            }
        } else {
            val cropError = res.data?.let { UCrop.getError(it) }
            if (cropError != null) {
                Log.w("COVER_DEBUG", "UCrop failed: ${cropError.message}")
            }
            // Plain RESULT_CANCELED (user backed out) stays silent; a UCrop error
            // or any other failure result is surfaced.
            if (cropError != null || res.resultCode != Activity.RESULT_CANCELED) {
                failSavingCover()
            }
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

    LaunchedEffect(result.value) {
        val uri = result.value ?: return@LaunchedEffect
        Log.w("COVER_DEBUG", "Persisting cropped cover uri=$uri playlistId=$playlistId")
        withContext(Dispatchers.IO) {
            val localUri = persistPlaylistCover(context, uri, playlistId)
            if (localUri == null) {
                withContext(Dispatchers.Main) { failSavingCover() }
                return@withContext
            }
            val updated = playlistCommands.updatePlaylistThumbnail(playlistId, localUri.toString())
            Log.w("COVER_DEBUG", "DB thumbnail update result=$updated playlistId=$playlistId")
            if (!updated) {
                Timber.w("Playlist cover saved to disk but playlist $playlistId no longer exists")
                withContext(Dispatchers.Main) { failSavingCover() }
                return@withContext
            }

            withContext(Dispatchers.Main) {
                onCoverSaved(localUri.toString())
            }

            // Owned/synced playlists: also push the cover to YouTube (best-effort).
            if (browseId != null && isEditable) {
                val bytes = uriToByteArray(context, uri)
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
        }
        result.value = null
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
