package com.nuvio.app.features.autosync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * AutoSync preference state, reduced for NCP from Nuvio's AutoSyncPreferencesRepository (GPL-3.0):
 * Nuvio's defaults, without its profiles and persistence. Whether AutoSync runs is NCP's own setting.
 */
internal object AutoSyncPreferencesRepository {
    /** Thorough search: stop only on a stronger match; the applied match is gated the same. */
    private val _aggressiveMode = MutableStateFlow(true)
    val aggressiveMode: StateFlow<Boolean> = _aggressiveMode.asStateFlow()

    /** Keep the original timing when the needed correction is at most this; 0 disables it. */
    private const val DEFAULT_SYNC_TOLERANCE_MS = 300
    private val _syncToleranceMs = MutableStateFlow(DEFAULT_SYNC_TOLERANCE_MS)
    val syncToleranceMs: StateFlow<Int> = _syncToleranceMs.asStateFlow()
}
