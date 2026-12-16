package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.dao.SpeedPresetDao
import com.netpilot.app.data.local.db.entities.SpeedPresetEntity
import com.netpilot.app.domain.model.SpeedPreset
import com.netpilot.app.domain.repository.SpeedRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Room-backed implementation of [SpeedRepository] (docs/07-database-privacy.md §1).
 */
class SpeedRepositoryImpl(
    private val dao: SpeedPresetDao,
) : SpeedRepository {

    override fun observePresets(): Flow<List<SpeedPreset>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun getPresets(): List<SpeedPreset> =
        dao.getAll().map { it.toDomain() }
}

private fun SpeedPresetEntity.toDomain(): SpeedPreset = SpeedPreset(
    id = id,
    label = label,
    downloadKbps = downloadKbps,
    uploadKbps = uploadKbps,
    isDefault = isDefault,
)
