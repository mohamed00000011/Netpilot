package com.netpilot.app.data.local.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun migration1To2SqlMatchesExportedV2Schema() {
        val v2Json = schemaFile(2).readText()
        val exportedLine = v2Json.lineSequence().first { line ->
            // The exported schema uses the `${TABLE_NAME}` placeholder, so the table is
            // identified by a column that only exists in network_speed_rules.
            line.contains("\"createSql\"") && line.contains("`networkKey`")
        }
        val exportedSql = exportedLine
            .substringAfter("\"createSql\": \"")
            .substringBeforeLast("\"")
            .replace("\${TABLE_NAME}", "network_speed_rules")
        assertEquals(
            normalizeSql(exportedSql),
            normalizeSql(NetpilotDatabase.MIGRATION_1_2_SQL),
        )
    }

    @Test
    fun version1SchemaDoesNotContainTheV2Table() {
        assertFalse(
            "network_speed_rules must only be created by the migration",
            schemaFile(1).readText().contains("\"tableName\": \"network_speed_rules\""),
        )
    }

    /** Collapses formatting differences so SQL can be compared by content. */
    private fun normalizeSql(sql: String): String = sql
        .replace(Regex("\\s+"), " ")
        .replace(Regex("\\(\\s+"), "(")
        .replace(Regex("\\s+\\)"), ")")
        .trim()
}
