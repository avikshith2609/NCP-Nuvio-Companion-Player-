package com.nuvio.app.features.player

// From Nuvio (NuvioMedia/NuvioMobile, GPL-3.0): composeApp/src/commonMain/.../player/SubtitleAudioModels.kt,
// only the cue type AutoSync uses.

data class SubtitleSyncCue(
    val startTimeMs: Long,
    val endTimeMs: Long = startTimeMs + 5_000L,
    val text: String,
)
