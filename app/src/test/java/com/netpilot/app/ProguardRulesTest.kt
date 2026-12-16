package com.netpilot.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the release R8/ProGuard keeps that runtime components rely on
 * (Room, WorkManager, receivers, VpnService, FileProvider, updater, BuildConfig).
 */
class ProguardRulesTest {

    private fun rulesText(): String {
        val candidates = listOf(
            File("proguard-rules.pro"),
            File("app/proguard-rules.pro"),
            File("../app/proguard-rules.pro"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("proguard-rules.pro not found from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun rulesKeepRuntimeComponents() {
        val rules = rulesText()
        val required = listOf(
            "androidx.room.RoomDatabase",
            "androidx.room.Entity",
            "androidx.room.Dao",
            "androidx.work.ListenableWorker",
            "com.netpilot.app.service.worker.**",
            "com.netpilot.app.service.receiver.**",
            "com.netpilot.app.service.tile.NetpilotTileService",
            "com.netpilot.app.service.widget.NetpilotWidgetProvider",
            "com.netpilot.app.service.vpn.NetpilotVpnService",
            "androidx.core.content.FileProvider",
            "com.netpilot.app.data.update.**",
            "com.netpilot.app.BuildConfig",
            "-keepattributes",
        )
        for (token in required) {
            assertTrue("Missing ProGuard keep rule for $token", rules.contains(token))
        }
    }
}
