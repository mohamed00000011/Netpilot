package com.netpilot.app.data.local.prefs

import com.netpilot.app.domain.model.DisplayUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPrefsCodecTest {

    @Test
    fun displayUnitFallsBackToAutoForMissingOrUnknownValues() {
        assertEquals(DisplayUnit.AUTO, SettingsPrefsCodec.displayUnit(null))
        assertEquals(DisplayUnit.AUTO, SettingsPrefsCodec.displayUnit("BYTES"))
        assertEquals(DisplayUnit.MB, SettingsPrefsCodec.displayUnit("MB"))
    }

    @Test
    fun limitKbpsKeepsZeroUnlimitedAndClampsInvalidRates() {
        assertEquals(0, SettingsPrefsCodec.limitKbps(null))
        assertEquals(0, SettingsPrefsCodec.limitKbps(-500))
        assertEquals(64, SettingsPrefsCodec.limitKbps(1))
        assertEquals(512, SettingsPrefsCodec.limitKbps(512))
        assertEquals(20_000, SettingsPrefsCodec.limitKbps(50_000))
    }
}
