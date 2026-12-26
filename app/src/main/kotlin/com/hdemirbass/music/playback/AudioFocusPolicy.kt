/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.playback

/**
 * Audio-mode values mirrored from `android.media.AudioManager` so this policy stays
 * pure and unit-testable without the Android runtime. The values are part of the
 * platform API and never change.
 */
private const val MODE_IN_CALL = 2 // AudioManager.MODE_IN_CALL
private const val MODE_IN_COMMUNICATION = 3 // AudioManager.MODE_IN_COMMUNICATION
private const val AUDIOFOCUS_LOSS = -1 // AudioManager.AUDIOFOCUS_LOSS
private const val AUDIOFOCUS_LOSS_TRANSIENT = -2 // AudioManager.AUDIOFOCUS_LOSS_TRANSIENT

enum class FocusPlaybackDecision {
    /** Do not request audio focus at all; the user explicitly wants playback to continue. */
    BYPASS_FOCUS,

    /** Request audio focus as usual and obey the result. */
    REQUEST_FOCUS,
}

/**
 * The focus decision for a play request. With "Play during calls" on, requesting
 * `AUDIOFOCUS_GAIN` during a call is what killed playback within milliseconds
 * (denied/delayed focus -> immediate pause), so the request is skipped entirely
 * and playback simply mixes with call audio.
 */
fun focusPlaybackDecision(playDuringCalls: Boolean): FocusPlaybackDecision =
    if (playDuringCalls) FocusPlaybackDecision.BYPASS_FOCUS else FocusPlaybackDecision.REQUEST_FOCUS

/** With "Play during calls" on, every focus-loss event is ignored wholesale. */
fun shouldIgnoreFocusLoss(playDuringCalls: Boolean): Boolean = playDuringCalls

/** True while the device-wide audio mode belongs to a voice/VoIP call. */
fun isCallAudioMode(audioMode: Int): Boolean =
    audioMode == MODE_IN_CALL || audioMode == MODE_IN_COMMUNICATION

/**
 * Whether entering a call mode should pause playback on its own. Off by default:
 * when "Play during calls" is disabled a call pauses music (focus loss does this
 * on stock Android; this covers OEMs that only switch the audio mode).
 */
fun shouldPauseForCallMode(playDuringCalls: Boolean, playWhenReady: Boolean, audioMode: Int): Boolean =
    !playDuringCalls && playWhenReady && isCallAudioMode(audioMode)

/**
 * Whether an audio-focus change should pause playback. Duck events never pause
 * here (they only lower volume), and with "Play during calls" on, loss events —
 * including ones racing a just-bypassed request — are ignored.
 */
fun focusChangeShouldPause(focusChange: Int, playDuringCalls: Boolean): Boolean =
    if (playDuringCalls) {
        false
    } else {
        focusChange == AUDIOFOCUS_LOSS || focusChange == AUDIOFOCUS_LOSS_TRANSIENT
    }
