# Code from Nuvio

The Kotlin code under `com/nuvio/app/features/` is Nuvio's subtitle **AutoSync**, copied from
[NuvioMedia/NuvioMobile](https://github.com/NuvioMedia/NuvioMobile) (commit `f4ac966`, December 2026),
© the Nuvio authors, licensed under the **GNU General Public License version 3**. Because NCP includes
it, NCP as a whole is distributed under the GPL-3.0 (see `LICENSE` at the root of the repository).

## Files and changes (December 2026, for NCP)

Copied unchanged from `composeApp/src/commonMain/kotlin/com/nuvio/app/features/autosync/`:
AutoSyncAssDialogueFilter, AutoSyncDelayPreflight, AutoSyncNoFitTracker, AutoSyncReferenceConsistency,
AutoSyncRunPolicy, AutoSyncSampledReferenceAligner, AutoSyncSdhCueFilter, AutoSyncSubtitleCueParser,
AutoSyncSubtitleHttp, AutoSyncSubtitleTextRetimer, AutoSyncTimelineRetime, AutoSyncTimelineTimeMapper,
AutomaticSubtitleSync, EmbeddedSubtitleTimelineLoader, Mp4SubtitleSampleTables, SubtitleCharsetDetector.

Copied unchanged from `composeApp/src/androidMain/kotlin/com/nuvio/app/features/`:
autosync/AutoSyncExtractorsFactory, player/RewrappableExtractor.
From `composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/`: PlayerSubtitleMatching.

Changed:
- `autosync/AutoSyncPlatform.kt`: the `expect` HTTP and charset functions are implemented here for
  Android (from Nuvio's `AutoSyncPlatform.android.kt`), the HTTP one through `AutoSyncAndroid.kt`.
- `autosync/AutoSyncAndroid.kt` (new, from Nuvio's `AutoSyncPlatform.android.kt`): NCP's own OkHttp
  clients instead of Nuvio's shared ones, and local subtitle files (content://, file://) read through
  the ContentResolver, since Nuvio hands subtitles to external players as local files.
- `autosync/AutoSyncPlayerContracts.kt`: only the candidate type; the interface tied to Nuvio's player
  is left out.
- `autosync/AutoSyncPreferencesRepository.kt`: reduced to Nuvio's defaults, without profiles and
  persistence.
- `addons/RawHttpResponse.kt`, `player/SubtitleSyncCue.kt`: the two types AutoSync uses, taken from
  Nuvio's `AddonPlatform.kt` and `SubtitleAudioModels.kt`.

Not included: Nuvio's player integration (sidecar subtitles, libass, mpv), its UI and its audio-based
fallback. NCP's own integration is `com/brouken/player/autosync/SubtitleAutoSync.kt` (GPL-3.0 too).
