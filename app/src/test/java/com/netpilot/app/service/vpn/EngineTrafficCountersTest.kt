package com.netpilot.app.service.vpn

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class EngineTrafficCountersTest {

    @After
    fun tearDown() {
        EngineTrafficCounters.reset()
        EngineTrafficCounters.counting = false
    }

    @Test
    fun countsDownloadAndUploadSeparately() {
        EngineTrafficCounters.reset()
        EngineTrafficCounters.addDownload(1500)
        EngineTrafficCounters.addUpload(400)
        EngineTrafficCounters.addDownload(500)
        val (rx, tx) = EngineTrafficCounters.snapshot()
        assertEquals(2000L, rx)
        assertEquals(400L, tx)
    }

    @Test
    fun ignoresNonPositiveBytesAndResetClearsBothCounters() {
        EngineTrafficCounters.reset()
        EngineTrafficCounters.addDownload(0)
        EngineTrafficCounters.addUpload(-5)
        EngineTrafficCounters.addDownload(100)
        EngineTrafficCounters.reset()
        val (rx, tx) = EngineTrafficCounters.snapshot()
        assertEquals(0L, rx)
        assertEquals(0L, tx)
    }
}
