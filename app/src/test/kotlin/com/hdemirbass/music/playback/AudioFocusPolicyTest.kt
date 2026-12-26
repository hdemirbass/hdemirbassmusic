package com.hdemirbassmusic.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Play during calls" policy. With it on (the built-in default), requesting
 * AUDIOFOCUS_GAIN mid-call is denied/delayed immediately and MusicService
 * pauses — playback died within ~10ms of pressing Play during a WhatsApp/phone
 * call, so the request is bypassed and playback mixes with call audio. Turning
 * the setting off restores the classic pause-on-call behavior.
 */
class AudioFocusPolicyTest {

    // AudioManager mode constants (stable platform values).
    private val modeNormal = 0
    private val modeRingtone = 1
    private val modeInCall = 2
    private val modeInCommunication = 3

    // AudioManager focus-change constants.
    private val focusLoss = -1
    private val focusLossTransient = -2
    private val focusLossTransientCanDuck = -3
    private val focusGain = 1

    @Test
    fun `play during calls bypasses the focus request entirely`() {
        assertTrue(
            focusPlaybackDecision(playDuringCalls = true) == FocusPlaybackDecision.BYPASS_FOCUS
        )
        assertTrue(shouldIgnoreFocusLoss(playDuringCalls = true))
    }

    @Test
    fun `setting off requests focus and obeys loss`() {
        assertTrue(
            focusPlaybackDecision(playDuringCalls = false) == FocusPlaybackDecision.REQUEST_FOCUS
        )
        assertFalse(shouldIgnoreFocusLoss(playDuringCalls = false))
        assertTrue(focusChangeShouldPause(focusLoss, playDuringCalls = false))
        assertTrue(focusChangeShouldPause(focusLossTransient, playDuringCalls = false))
    }

    @Test
    fun `focus loss never pauses while playing during calls is on`() {
        assertFalse(focusChangeShouldPause(focusLoss, playDuringCalls = true))
        assertFalse(focusChangeShouldPause(focusLossTransient, playDuringCalls = true))
        assertFalse(focusChangeShouldPause(focusLossTransientCanDuck, playDuringCalls = true))
    }

    @Test
    fun `duck and gain never pause`() {
        assertFalse(focusChangeShouldPause(focusLossTransientCanDuck, playDuringCalls = false))
        assertFalse(focusChangeShouldPause(focusGain, playDuringCalls = false))
        assertFalse(focusChangeShouldPause(focusGain, playDuringCalls = true))
    }

    @Test
    fun `call modes are in-call and in-communication only`() {
        assertTrue(isCallAudioMode(modeInCall))
        assertTrue(isCallAudioMode(modeInCommunication))
        assertFalse(isCallAudioMode(modeNormal))
        assertFalse(isCallAudioMode(modeRingtone))
    }

    @Test
    fun `entering a call pauses only when the setting is off and music is playing`() {
        assertTrue(shouldPauseForCallMode(playDuringCalls = false, playWhenReady = true, audioMode = modeInCommunication))
        assertTrue(shouldPauseForCallMode(playDuringCalls = false, playWhenReady = true, audioMode = modeInCall))
        assertFalse(shouldPauseForCallMode(playDuringCalls = true, playWhenReady = true, audioMode = modeInCommunication))
        assertFalse(shouldPauseForCallMode(playDuringCalls = false, playWhenReady = false, audioMode = modeInCommunication))
        assertFalse(shouldPauseForCallMode(playDuringCalls = false, playWhenReady = true, audioMode = modeNormal))
    }
}
