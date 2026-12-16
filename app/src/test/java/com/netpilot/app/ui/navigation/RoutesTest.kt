package com.netpilot.app.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutesTest {

    @Test
    fun allRoutesAreUniqueAndContainFiveDestinations() {
        assertEquals(5, Routes.ALL.size)
        assertEquals(Routes.ALL.size, Routes.ALL.toSet().size)
    }
}
