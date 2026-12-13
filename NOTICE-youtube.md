# Third-Party Notice — YouTube Music Engine

The files under `core/data/src/jvmSharedMain/kotlin/com/mocharealm/bell/data/youtube/`
(except Bell-original glue files bearing `LicenseRef-Mocha-1.0`) are ported from
BitChord (`kushagrasinghx/BitChord`, commit `06b658585891248bb7dafa117000b22540a96673`)
and remain licensed under **GPL-3.0-or-later**.

## Ported Files & BitChord Provenance

| Bell path (`core/data/src/jvmSharedMain/kotlin/com/mocharealm/bell/data/youtube/...`) | BitChord origin (`BitChord/shared/src/...`) |
|---|---|
| `Innertube.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/Innertube.kt` |
| `InnertubeParser.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/InnertubeParser.kt` |
| `StreamResolver.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/StreamResolver.kt` |
| `InnerTubeXResolver.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/InnerTubeXResolver.kt` |
| `PlayerClient.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/PlayerClient.kt` |
| `UploadedTracks.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/UploadedTracks.kt` |
| `potoken/JavaScriptUtil.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/potoken/JavaScriptUtil.kt` |
| `potoken/PoTokenException.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/potoken/PoTokenException.kt` |
| `potoken/PoTokenGenerator.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/potoken/PoTokenGenerator.kt` |
| `potoken/PoTokenPage.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/potoken/PoTokenPage.kt` |
| `potoken/PoTokenResult.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/innertube/potoken/PoTokenResult.kt` |
| `model/Models.kt` | `commonMain/kotlin/com/music/bitchord/data/model/Models.kt` |
| `model/PlaylistOrder.kt` | `commonMain/kotlin/com/music/bitchord/data/model/PlaylistOrder.kt` |
| `model/WatchTarget.kt` | `commonMain/kotlin/com/music/bitchord/data/model/TopPicks.kt` (`WatchTarget`) |
| `model/VersionTimeMap.kt` | `commonMain/kotlin/com/music/bitchord/data/model/VersionTimeMap.kt` |
| `model/ArtistCredits.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/model/ArtistCredits.kt` |
| `DataSyncId.kt` | `jvmSharedMain/kotlin/com/music/bitchord/auth/DataSyncId.kt` |
| `LocaleTags.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/LocaleTags.kt` |
| `MonotonicClock.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/MonotonicClock.kt` |
| `DebugLog.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/DebugLog.kt` |
| `Http.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/Http.kt` (WebDAV interceptor omitted) |
| `NerdStats.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/NerdStats.kt` (minimal stub) |
| `TrackLog.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/TrackLog.kt` (minimal stub) |
| `YouTubeCreditsParser.kt` | `jvmSharedMain/kotlin/com/music/bitchord/data/SongInfoRepository.kt` (`findCreditsEndpoint`, `parseCreditsPage`) |
| `androidMain/.../youtube/potoken/QuietWebChromeClient.kt` | `app/src/main/java/com/music/bitchord/data/web/QuietWebChromeClient.kt` |
| `androidMain/.../youtube/potoken/PoTokenWebView.kt` | `app/src/main/java/com/music/bitchord/data/innertube/potoken/PoTokenWebView.kt` |
| `androidMain/.../youtube/YouTubeAndroidHooks.kt` | `app/src/main/java/com/music/bitchord/data/innertube/AndroidStreamHooks.kt` |
| `androidMain/.../youtube/YouTubeWebAuth.android.kt` | `app/src/main/java/com/music/bitchord/auth/WebSession.kt` & `YtMusicLoginScreen.kt` |
| `androidMain/.../youtube/YouTubeLoginActivity.kt` | `app/src/main/java/com/music/bitchord/auth/YtMusicLoginScreen.kt` |
| `YouTubeLyricsParser.kt` | `shared/src/jvmSharedMain/kotlin/com/music/bitchord/data/lyrics/YouTubeLyrics.kt` |
| `YouTubePlaybackTracker.kt` | `app/src/main/java/com/music/bitchord/data/innertube/PlaybackTracker.kt` |
