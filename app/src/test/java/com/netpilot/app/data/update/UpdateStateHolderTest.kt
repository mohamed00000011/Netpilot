package com.netpilot.app.data.update

import com.netpilot.app.domain.model.UpdateInfo
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateStateHolderTest {

    private val info = UpdateInfo(
        versionCode = 10003,
        versionName = "1.0.3",
        apkUrl = "https://github.com/owner/repo/releases/download/v1.0.3/netpilot.apk",
        releaseNotes = "تحسينات",
        sha256 = null,
    )

    private var nowMs: Long = 1_000_000L

    private fun holder(
        checker: suspend (Int) -> UpdateCheckResult,
    ) = UpdateStateHolder(checker = checker, clock = { nowMs })

    @Test
    fun availableUpdateIsExposed() = runTest {
        val holder = holder { UpdateCheckResult.Available(info) }
        val result = holder.checkSilentlyIfNeeded(10002)
        assertEquals(info, result)
        assertEquals(info, holder.availableUpdate.value)
    }

    @Test
    fun upToDateAndFailuresStaySilent() = runTest {
        val upToDate = holder { UpdateCheckResult.UpToDate }
        assertNull(upToDate.checkSilentlyIfNeeded(10002))
        assertNull(upToDate.availableUpdate.value)

        val failed = holder {
            UpdateCheckResult.Failed(UpdateCheckFailure.NETWORK)
        }
        assertNull(failed.checkSilentlyIfNeeded(10002))
        assertNull(failed.availableUpdate.value)

        val crashed = holder { throw IllegalStateException("boom") }
        assertNull(crashed.checkSilentlyIfNeeded(10002))
        assertNull(crashed.availableUpdate.value)
    }

    @Test
    fun silentCheckDoesNotRepeatBeforeTheCooldownEnds() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            UpdateCheckResult.Available(info)
        }
        holder.checkSilentlyIfNeeded(10002)
        nowMs += UpdateStateHolder.CHECK_INTERVAL_MS - 1L
        holder.checkSilentlyIfNeeded(10002)
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(1, calls)
        assertEquals(info, holder.availableUpdate.value)
    }

    @Test
    fun silentCheckRunsAgainAfterTheCooldownEnds() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            if (calls == 1) UpdateCheckResult.UpToDate else UpdateCheckResult.Available(info)
        }
        assertNull(holder.checkSilentlyIfNeeded(10002))
        assertEquals(1, calls)

        nowMs += UpdateStateHolder.CHECK_INTERVAL_MS
        assertEquals(info, holder.checkSilentlyIfNeeded(10002))
        assertEquals(2, calls)
        assertEquals(info, holder.availableUpdate.value)
    }

    @Test
    fun upToDateStartsTheCooldownToo() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            UpdateCheckResult.UpToDate
        }
        holder.checkSilentlyIfNeeded(10002)
        nowMs += 10L * 60L * 1000L // 10 minutes: still inside the 15-minute cooldown
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(1, calls)

        nowMs += 5L * 60L * 1000L // 15 minutes total
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(2, calls)
    }

    @Test
    fun networkFailureIsRetriedAutomaticallyOnTheNextCall() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            if (calls == 1) {
                UpdateCheckResult.Failed(UpdateCheckFailure.NETWORK)
            } else {
                UpdateCheckResult.Available(info)
            }
        }
        // First attempt fails: no cooldown is started and the banner stays hidden.
        assertNull(holder.checkSilentlyIfNeeded(10002))
        assertNull(holder.availableUpdate.value)
        assertEquals(1, calls)

        // Returning to the Dashboard right away retries without waiting.
        nowMs += 1_000L
        assertEquals(info, holder.checkSilentlyIfNeeded(10002))
        assertEquals(2, calls)
        assertEquals(info, holder.availableUpdate.value)

        // After the successful retry the cooldown applies again.
        nowMs += 5_000L
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(2, calls)
    }

    @Test
    fun exceptionIsTreatedAsSilentFailureAndRetried() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            if (calls == 1) throw IllegalStateException("boom")
            UpdateCheckResult.UpToDate
        }
        assertNull(holder.checkSilentlyIfNeeded(10002))
        assertEquals(1, calls)
        assertNull(holder.checkSilentlyIfNeeded(10002))
        assertEquals(2, calls)
        // The second call succeeded, so the cooldown now blocks a third request.
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(2, calls)
    }

    @Test
    fun failedManualCheckDoesNotStartTheCooldown() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            UpdateCheckResult.Available(info)
        }
        holder.syncFromManualCheck(UpdateCheckResult.Failed(UpdateCheckFailure.NETWORK))
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(1, calls)
    }

    @Test
    fun syncFromManualCheckUpdatesBannerImmediately() = runTest {
        val holder = holder { UpdateCheckResult.Failed(UpdateCheckFailure.NETWORK) }

        holder.syncFromManualCheck(UpdateCheckResult.Available(info))
        assertEquals(info, holder.availableUpdate.value)

        holder.syncFromManualCheck(UpdateCheckResult.UpToDate)
        assertNull(holder.availableUpdate.value)
    }

    @Test
    fun manualCheckDoesNotConsumeTheSilentCheck() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            UpdateCheckResult.Available(info)
        }
        holder.syncFromManualCheck(UpdateCheckResult.UpToDate)
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(1, calls)
        assertEquals(info, holder.availableUpdate.value)
    }

    @Test
    fun dismissHidesBannerForSessionAndManualCheckRestoresIt() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            UpdateCheckResult.Available(info)
        }
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(info, holder.availableUpdate.value)

        holder.dismiss()
        assertNull(holder.availableUpdate.value)

        holder.checkSilentlyIfNeeded(10002)
        assertNull(holder.availableUpdate.value)
        assertEquals(1, calls)

        holder.syncFromManualCheck(UpdateCheckResult.Available(info))
        assertEquals(info, holder.availableUpdate.value)
    }

    @Test
    fun repeatedDismissKeepsTheSameVersionHidden() = runTest {
        val holder = holder { UpdateCheckResult.Available(info) }
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(info, holder.availableUpdate.value)

        // A double tap on dismiss must not forget the dismissed version.
        holder.dismiss()
        holder.dismiss()
        assertNull(holder.availableUpdate.value)

        nowMs += UpdateStateHolder.CHECK_INTERVAL_MS
        holder.checkSilentlyIfNeeded(10002)
        assertNull(holder.availableUpdate.value)
    }

    @Test
    fun clockRollbackDoesNotFreezeSilentCheckAndPendingInstallIsTracked() = runTest {
        var calls = 0
        val holder = holder {
            calls++
            UpdateCheckResult.UpToDate
        }
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(1, calls)

        nowMs -= 10_000L
        holder.checkSilentlyIfNeeded(10002)
        assertEquals(2, calls)

        holder.setPendingInstallUpdate(info)
        assertEquals(info, holder.pendingInstallUpdate.value)
        holder.setPendingInstallUpdate(null)
        assertNull(holder.pendingInstallUpdate.value)
    }
}
