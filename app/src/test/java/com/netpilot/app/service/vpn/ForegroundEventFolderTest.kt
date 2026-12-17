package com.netpilot.app.service.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundEventFolderTest {

    private val ignored = setOf("com.android.systemui", "com.android.permissioncontroller")
    private val graceMs = 2500L

    private fun fold(
        state: ForegroundTrackState,
        packageName: String,
        atMs: Long,
    ): ForegroundTrackState = ForegroundEventFolder.onForegroundEvent(state, packageName, atMs, ignored)

    @Test
    fun foldsResumedEventsIgnoringSystemOverlays() {
        var state = ForegroundEventFolder.initial(screenOn = true)
        state = fold(state, "com.android.systemui", 100L)
        assertNull(state.currentPackage)

        state = fold(state, "com.example.a", 200L)
        assertEquals("com.example.a", state.currentPackage)

        state = fold(state, "com.android.permissioncontroller", 300L)
        assertEquals("com.example.a", state.currentPackage)

        state = fold(state, "com.example.b", 1000L)
        assertEquals("com.example.b", state.currentPackage)
        assertEquals("com.example.a", state.lastLeftPackage)
        assertEquals(1000L, state.lastLeftAtMs)

        // Duplicate resume event for the same app is a no-op.
        val unchanged = fold(state, "com.example.b", 1500L)
        assertEquals(state, unchanged)
    }

    @Test
    fun gracePeriodAppliesAfterLeavingForeground() {
        var state = ForegroundEventFolder.initial(true)
        state = fold(state, "com.example.a", 100L)
        state = fold(state, "com.example.b", 1000L)

        assertTrue(ForegroundEventFolder.isPackageForeground(state, "com.example.b", 1200L, graceMs))
        assertTrue(ForegroundEventFolder.isPackageForeground(state, "com.example.a", 3500L, graceMs))
        assertFalse(ForegroundEventFolder.isPackageForeground(state, "com.example.a", 3501L, graceMs))
        assertFalse(ForegroundEventFolder.isPackageForeground(state, "com.unknown", 1200L, graceMs))
    }

    @Test
    fun screenOffClearsForegroundImmediatelyAndIgnoresEvents() {
        var state = ForegroundEventFolder.initial(true)
        state = fold(state, "com.example.a", 100L)
        assertTrue(ForegroundEventFolder.isPackageForeground(state, "com.example.a", 200L, graceMs))

        state = ForegroundEventFolder.onScreenOff(state)
        assertFalse(state.screenOn)
        assertNull(state.currentPackage)
        assertNull(state.lastLeftPackage)
        assertFalse(ForegroundEventFolder.isPackageForeground(state, "com.example.a", 200L, graceMs))

        val whileOff = fold(state, "com.example.b", 300L)
        assertNull(whileOff.currentPackage)

        state = ForegroundEventFolder.onScreenOn(state)
        assertTrue(state.screenOn)
        assertNull(state.currentPackage)
        state = fold(state, "com.example.c", 400L)
        assertEquals("com.example.c", state.currentPackage)
        assertTrue(ForegroundEventFolder.isPackageForeground(state, "com.example.c", 500L, graceMs))
    }

    @Test
    fun openingBackgroundBlockedAppRestoresForegroundImmediately() {
        var state = ForegroundEventFolder.initial(true)
        state = fold(state, "com.example.blocked", 100L)
        state = fold(state, "com.example.other", 1000L)
        assertFalse(ForegroundEventFolder.isPackageForeground(state, "com.example.blocked", 4000L, graceMs))

        state = fold(state, "com.example.blocked", 4100L)
        assertEquals("com.example.blocked", state.currentPackage)
        assertTrue(ForegroundEventFolder.isPackageForeground(state, "com.example.blocked", 4150L, graceMs))
    }

    @Test
    fun secondaryProfileUidsAreRecognizedAsUnobservable() {
        // Current user apps (including isolated UIDs below 100_000) stay observable.
        assertFalse(ForegroundEventFolder.isUnobservableProfileUid(10_123))
        assertFalse(ForegroundEventFolder.isUnobservableProfileUid(99_999))
        // Work profile / cloned apps live at userId * 100_000 + appId.
        assertTrue(ForegroundEventFolder.isUnobservableProfileUid(100_123))
        assertTrue(ForegroundEventFolder.isUnobservableProfileUid(1_010_123))
    }
}
