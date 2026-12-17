package com.netpilot.app.data.update

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TemporaryInstallerBypassTest {

    private fun TestScope.createBypass(
        vpnRunning: () -> Boolean,
        timeoutMs: Long = 180_000L,
        applyWaitTimeoutMs: Long = 2_500L,
    ): TemporaryInstallerBypass = TemporaryInstallerBypass(
        scope = this,
        isVpnRunning = vpnRunning,
        clock = { testScheduler.currentTime },
        timeoutMs = timeoutMs,
        applyWaitTimeoutMs = applyWaitTimeoutMs,
    )

    @Test
    fun activateStoresGenerationAndPackagesWithoutVpn() = runTest {
        val bypass = createBypass(vpnRunning = { false })
        val generation = bypass.activateAndAwaitApplied(setOf("com.example.installer"))
        assertEquals(1L, generation)
        assertEquals(1L, bypass.state.value.generation)
        assertEquals(setOf("com.example.installer"), bypass.state.value.packages)
        bypass.clear()
    }

    @Test
    fun waiterUnblocksWhenGenerationIsApplied() = runTest {
        val bypass = createBypass(vpnRunning = { true })
        val job = launch { bypass.activateAndAwaitApplied(setOf("com.example.installer")) }
        runCurrent()
        assertEquals(1L, bypass.state.value.generation)

        bypass.markApplied(1L)
        job.join()
        assertEquals(setOf("com.example.installer"), bypass.state.value.packages)
        bypass.clear()
    }

    @Test
    fun applyWaitTimeoutDoesNotClearTheActiveBypass() = runTest {
        val bypass = createBypass(vpnRunning = { true }, timeoutMs = 5_000L, applyWaitTimeoutMs = 1_000L)
        val job = launch { bypass.activateAndAwaitApplied(setOf("com.example.installer")) }
        runCurrent()

        advanceTimeBy(1_000L)
        runCurrent()
        job.join()
        // Only the safety timeout owns the bypass lifetime, not the apply wait.
        assertEquals(setOf("com.example.installer"), bypass.state.value.packages)

        advanceTimeBy(5_000L)
        runCurrent()
        assertTrue(bypass.state.value.packages.isEmpty())
    }

    @Test
    fun vpnStopClearsTheBypassAndUnblocksTheWaiter() = runTest {
        val bypass = createBypass(vpnRunning = { true })
        val job = launch { bypass.activateAndAwaitApplied(setOf("com.example.installer")) }
        runCurrent()

        bypass.onVpnStopped()
        job.join()
        assertTrue(bypass.state.value.packages.isEmpty())
    }

    @Test
    fun staleGenerationIsNotClearedByThePreviousTimeout() = runTest {
        val bypass = createBypass(vpnRunning = { false })
        val first = bypass.activateAndAwaitApplied(setOf("com.example.first"))
        val second = bypass.activateAndAwaitApplied(setOf("com.example.second"))
        assertEquals(first + 1L, second)

        bypass.clearIfGeneration(first)
        assertEquals(setOf("com.example.second"), bypass.state.value.packages)

        bypass.clearIfGeneration(second)
        assertTrue(bypass.state.value.packages.isEmpty())
    }

    @Test
    fun hostResumeClearsOnlyWithoutPendingInstallAndAfterPause() = runTest {
        val bypass = createBypass(vpnRunning = { false })
        val generation = bypass.activateAndAwaitApplied(setOf("com.example.installer"))
        bypass.markInstallerLaunched(generation)

        // Resume without a preceding pause keeps the bypass.
        bypass.onHostResumed(hasPendingInstall = false)
        assertEquals(setOf("com.example.installer"), bypass.state.value.packages)

        bypass.onHostPaused()
        // Still waiting on the unknown-app-sources permission screen: keep it.
        bypass.onHostResumed(hasPendingInstall = true)
        assertEquals(setOf("com.example.installer"), bypass.state.value.packages)

        bypass.onHostResumed(hasPendingInstall = false)
        assertTrue(bypass.state.value.packages.isEmpty())
    }
}
