package com.netpilot.app.data.local.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NetpilotDatabaseMigrationTest {

    private fun schemaFile(version: Int): File {
        val relative = "schemas/com.netpilot.app.data.local.db.NetpilotDatabase/$version.json"
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../app/$relative"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Schema $version.json not found from ${File(".").absolutePath}")
    }

    @Test
    fun migration1To2HasExpectedVersionsAndTableSchema() {
        assertEquals(1, NetpilotDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, NetpilotDatabase.MIGRATION_1_2.endVersion)

        val v1Json = schemaFile(1).readText()
        val v2Json = schemaFile(2).readText()

        assertTrue(v1Json.contains("\"version\": 1"))
        assertTrue(v2Json.contains("\"version\": 2"))
        assertTrue(v2Json.contains("\"tableName\": \"network_speed_rules\""))

        val expectedColumns = listOf(
            "networkKey",
            "displayName",
            "networkType",
            "speedLimitEnabled",
            "downloadLimitKbps",
            "uploadLimitKbps",
            "configuredByUser",
            "updatedAt",
        )
        for (column in expectedColumns) {
            assertTrue("Missing column $column in 2.json", v2Json.contains("\"columnName\": \"$column\""))
        }
    }
}
