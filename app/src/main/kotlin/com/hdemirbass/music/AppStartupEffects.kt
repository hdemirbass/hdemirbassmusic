/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music

import android.Manifest
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.hdemirbassmusic.music.R
import com.hdemirbassmusic.music.constants.EnableHighRefreshRateKey
import com.hdemirbassmusic.music.playback.PlayerConnection
import com.hdemirbassmusic.music.utils.LocalAudioScanner
import com.hdemirbassmusic.music.utils.rememberPreference
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import com.hdemirbassmusic.music.db.MusicDatabase

/** One-shot app effects: update check, refresh-rate request, and the owner-room toast. */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalFoundationApi::class,
)
@Composable
fun AppStartupEffects(activity: androidx.activity.ComponentActivity, playerConnection: PlayerConnection?) {
    val enableHighRefreshRate by rememberPreference(EnableHighRefreshRateKey, defaultValue = true)

    LaunchedEffect(enableHighRefreshRate) {
        val window = activity.window
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val layoutParams = window.attributes
            val modes = window.windowManager.defaultDisplay.supportedModes
            val currentMode = window.windowManager.defaultDisplay.mode
            if (enableHighRefreshRate) {
                // Zero means no preference. Choose the fastest mode at the current
                // resolution so refresh rate changes do not reflow the UI.
                val fastest = modes
                    .filter {
                        it.physicalWidth == currentMode.physicalWidth &&
                            it.physicalHeight == currentMode.physicalHeight
                    }
                    .maxByOrNull { it.refreshRate }
                layoutParams.preferredDisplayModeId = fastest?.modeId ?: 0
            } else {
                val mode60 = modes.firstOrNull { kotlin.math.abs(it.refreshRate - 60f) < 1f }
                    ?: modes.minByOrNull { kotlin.math.abs(it.refreshRate - 60f) }

                if (mode60 != null) {
                    layoutParams.preferredDisplayModeId = mode60.modeId
                }
            }
            window.attributes = layoutParams
        } else {
            val params = window.attributes
            params.preferredRefreshRate = if (enableHighRefreshRate) {
                // Zero means no preference, so request the fastest supported rate.
                window.windowManager.defaultDisplay.supportedRefreshRates
                    .maxOrNull()
                    ?: 0f
            } else {
                60f
            }
            window.attributes = params
        }
    }

    LaunchedEffect(playerConnection) {
        val connection = playerConnection ?: return@LaunchedEffect
        connection.playbackBlockedByRoom.collect { blocked ->
            if (!blocked) return@collect
            Toast.makeText(
                activity,
                activity.getString(R.string.listen_together_host_controls),
                Toast.LENGTH_SHORT,
            ).show()
            connection.playbackBlockedByRoom.value = false
        }
    }

    LaunchAudioPermissionRequest(activity)
}

/**
 * Requests audio (and notification on API 33+) permissions once on first launch.
 * Persists a flag so the dialog is never re-shown automatically after the user
 * has responded, while keeping the existing manual grant entry points working.
 */
@Composable
private fun LaunchAudioPermissionRequest(activity: androidx.activity.ComponentActivity) {
    val context = LocalContext.current
    val database: MusicDatabase = koinInject()

    val audioPermission = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val prefs = context.getSharedPreferences("launch_permissions", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("audio_requested", true).apply()
        val granted = results[audioPermission] == true
        if (granted) {
            activity.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        LocalAudioScanner.scanAndInsert(context.applicationContext, database)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Scan failure on first launch is non-fatal; user can retry from Library.
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val prefs = withContext(Dispatchers.IO) {
            context.getSharedPreferences("launch_permissions", Context.MODE_PRIVATE)
        }
        val alreadyAsked = prefs.getBoolean("audio_requested", false)
        val alreadyGranted = ContextCompat.checkSelfPermission(context, audioPermission) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!alreadyAsked && !alreadyGranted) {
            val permissions = buildList {
                add(audioPermission)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val notifGranted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (!notifGranted) add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            launcher.launch(permissions.toTypedArray())
        }
    }
}


