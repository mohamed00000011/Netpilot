package com.netpilot.app.domain.repository

import com.netpilot.app.domain.model.SpeedPreset
import kotlinx.coroutines.flow.Flow

interface SpeedRepository {
    fun observePresets(): Flow<List<SpeedPreset>>
    suspend fun getPresets(): List<SpeedPreset>
}
