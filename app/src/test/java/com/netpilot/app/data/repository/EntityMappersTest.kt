package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.entities.DataPackageEntity
import com.netpilot.app.data.local.db.entities.UsageSnapshotEntity
import com.netpilot.app.domain.model.AnomalyEvent
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityMappersTest {

    @Test
    fun usageSnapshotRoundTripKeepsEveryByteCounter() {
        val record = UsageSnapshotRecord(
            bucketStart = 1_700_000_000_000L,
            packageName = "com.example.app",
            uid = 10123,
            networkType = NetworkType.MOBILE,
            networkIdentifier = "SUB_7",
            rxForegroundBytes = 11L,
            txForegroundBytes = 22L,
            rxBackgroundBytes = 33L,
            txBackgroundBytes = 44L,
        )
        val entity = record.toEntity()
        // The row id is database-generated and never part of the domain record.
        assertEquals(0L, entity.id)
        assertEquals(record, entity.toDomain())
    }

    @Test
    fun usageSnapshotWithUnknownNetworkNameFallsBackToWifi() {
        val entity = UsageSnapshotEntity(
            bucketStart = 1L,
            packageName = "com.example.app",
            uid = 1,
            networkType = "SATELLITE",
        )
        assertEquals(NetworkType.WIFI, entity.toDomain().networkType)
    }

    @Test
    fun dataPackageRoundTripKeepsThresholdsAndCycleFields() {
        val pkg = DataPackage(
            id = 5L,
            name = "باقة الشهر",
            networkType = NetworkType.MOBILE,
            networkIdentifier = "SUB_2",
            limitBytes = 20_000_000_000L,
            initialUsedBytes = 1_500L,
            cycleStartDay = 12,
            alertThresholds = listOf(50, 80, 100),
            cycleResetAt = 99L,
            trackedDeltaBytes = 12_345L,
            trackedCycleKey = "2026-12",
            isActive = false,
            createdAt = 7L,
        )
        assertEquals(pkg, pkg.toEntity().toDomain())
    }

    @Test
    fun dataPackageWithUnknownNetworkNameFallsBackToMobile() {
        val entity = DataPackageEntity(
            id = 1L,
            name = "p",
            networkType = "NOPE",
            limitBytes = 1L,
            cycleStartDay = 1,
        )
        assertEquals(NetworkType.MOBILE, entity.toDomain().networkType)
    }

    @Test
    fun thresholdsAreParsedLeniently() {
        val entity = DataPackageEntity(
            id = 1L,
            name = "p",
            networkType = "WIFI",
            limitBytes = 100L,
            cycleStartDay = 1,
            alertThresholds = " 50, 80 ,oops, 90 ",
        )
        assertEquals(listOf(50, 80, 90), entity.toDomain().alertThresholds)
        assertTrue(entity.copy(alertThresholds = "").toDomain().alertThresholds.isEmpty())
    }

    @Test
    fun firewallRuleRoundTripKeepsEveryFlag() {
        val rule = FirewallRule(
            packageName = "com.example.app",
            uid = 10123,
            allowWifi = false,
            allowMobile = true,
            blockBackground = true,
            whitelistAllowed = true,
            isSystemApp = true,
            updatedAt = 123L,
        )
        assertEquals(rule, rule.toEntity().toDomain())
    }

    @Test
    fun anomalyEventRoundTripDropsGeneratedId() {
        val event = AnomalyEvent(
            packageName = "com.example.app",
            detectedAt = 42L,
            windowBytes = 4096L,
            baselineHourlyAvgBytes = 1024.5,
            ratio = 4.0,
        )
        val entity = event.toEntity()
        assertEquals(0L, entity.id)
        assertEquals(event, entity.copy(id = 9L).toDomain())
    }
}
