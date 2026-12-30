package com.hdemirbassmusic.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DockedPlayerVisibilityTest {
    @Test
    fun accessoryFollowsMediaAvailability() {
        assertFalse(shouldShowDockedPlayerAccessory(false, true, false))
        assertTrue(shouldShowDockedPlayerAccessory(true, true, false))
        assertFalse(shouldShowDockedPlayerAccessory(false, true, false))
    }

    @Test
    fun accessoryReturnsWhenSearchKeyboardCloses() {
        assertTrue(shouldShowDockedPlayerAccessory(true, true, false))
        assertFalse(shouldShowDockedPlayerAccessory(true, true, true))
        assertTrue(shouldShowDockedPlayerAccessory(true, true, false))
    }

    @Test
    fun accessoryRequiresVisibleNavigation() {
        assertFalse(shouldShowDockedPlayerAccessory(true, false, false))
        assertTrue(shouldShowDockedPlayerAccessory(true, true, false))
    }
}
