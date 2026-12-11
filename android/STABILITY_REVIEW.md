# Android stability work — acceptance and execution status

This is a staged follow-up to the Android review, not certification of all devices.
No local Android SDK, emulator or physical phone is available in this workspace.

## Implemented in this change

- Conservative reconnect policy extracted from Activity into pure Kotlin: retry
  connection failures/timeouts and transient HTTP statuses only. Parser, decoder,
  DRM, permission and permanent HTTP failures must not enter the reconnect loop.
- Shared playback-protocol and legacy-settings-migration policies now live in focused
  data helpers with direct unit/instrumentation coverage, rather than being duplicated
  across player or preferences code. Large player/view-model decomposition remains future work.
- M3U parsing retains HTTP(S), RTSP, RTMP and UDP entries while rejecting unknown schemes.
  RTMP/UDP remain external-player-only: full-screen, MultiView and floating Media3 paths
  preflight schemes and show a clear handoff message before creating a media source; the
  external `ACTION_VIEW` allowlist permits those two schemes. Device/network validation is
  still pending.
- Manual backup export filters common credential/signed-token query keys, opaque path
  tokens and common Xtream-style credential paths for both M3U and XMLTV URLs; it
  records the omission count. This is heuristic and cannot identify every provider path.
- Ordinary legacy preferences migrate to a new allowlisted settings file. Parental PIN
  hash/salt and all WebDAV fields migrate to the Keystore-encrypted, Auto-Backup-excluded
  secrets file; if encryption fails, legacy plaintext remains in the excluded legacy file.
- Real Media3 bandwidth estimates replace content encoding bitrate in weak-network
  decisions. Discard samples after 30s and reset on stream attempt changes.
- Player Tools sheet has vertical scrolling for landscape/large fonts.
- Shared bounded UTF-8 response reader for repository metadata and release JSON.
  Enforce actual bytes, not just Content-Length; caller owns stream lifetime.
- JVM regressions for response limits, recovery policy and idempotent session close.
- Mobile resource guardrails: heap-aware ExoPlayer buffer/back-buffer limits, lower
  MultiView resolution and a two-tile ceiling on constrained phones, plus Android
  10+ thermal caps (720p at severe, 480p at critical+) that restore after recovery.
  These are conservative policies, not measured performance claims.
- DVR checks usable storage before and during writes, preserves 128 MiB, avoids
  duplicating a recording into MediaStore when the second copy would consume that
  reserve, and never auto-deletes prior recordings.
- Optional audio-only fallback remains opt-in; HLS recording refuses an external
  audio-only rendition when it cannot mux that audio with video.
- The Android APK workflow now runs connected instrumentation tests on an API 35
  emulator in addition to compiling the test APK and running JVM tests/Lint.

## Remaining acceptance matrix — NOT executed or claimed complete

1. Device lifecycle/UI: font 152%, landscape Tools reachability, TalkBack and D-pad;
   play/back, home/resume, PiP, float, rotation, lock/unlock and process death.
2. Network: bandwidth shaping with transient outages, 401/403/404, invalid content,
   unavailable decoder and DRM; verify no inappropriate repeated reconnect.
3. Performance: release build on low-memory phone and recent Samsung phone;
   30-minute 1080p playback, FFmpeg audio and MultiView separately. Record PSS,
   CPU, frame drops, thermal state and battery drain under controlled brightness.
   Compare same stream/device/network baseline. No fabricated performance scores.
4. Architecture: further extract session ownership and player tools UI; the new
   recovery policy is only the first small extraction, not a completed rewrite.
5. Backup: versioned user-settings export/import, explicit list of excluded local
   M3U files, round-trip and old-schema tests without copying permission grants,
   notification prompts or device-specific credentials.
6. Database: instrumentation migrations from each supported schema version with
   favorites, folder membership, overrides and custom sources preserved. Do not
   equate parser JVM tests with real SQLite migration tests.
7. Localization: migrate inline bilingual UI text incrementally to Android string
   resources; maintain plural, RTL and accessibility parity.

## Future local media feature (not part of this change)

Use Android Storage Access Framework (content URIs; avoid all-files permission),
a separate local-media source model, and existing Media3 playback primitives.
Start with common containers/audio formats; test actual container+codec pairs.
Resume position, subtitles, audio track selection and audio media-session controls
need separate acceptance tests. FFmpeg audio does not supply every video decoder.
Do not promise all formats, DRM bypass, or hardware-independent 4K/HDR support.

## Follow-up lifecycle regressions

- Extracted stop/recovery decisions with exhaustive 32-combination JVM matrices.
- Pending reconnect/watchdog tasks are cancelled on lifecycle pause; network
  callbacks recheck foreground/background permission on the main thread.
- Non-background playback paused by lifecycle resumes on start; a manual pause
  remains paused. Finishing clears the session even with background-audio enabled;
  floating handoff and configuration changes preserve their session.
- Extracted Tools scroll container and added a connected Compose test for a short
  viewport at 152% font. The workflow now executes connected tests on an API 35
  emulator; this does not certify physical phone behavior.
- CI command: `gradle :app:connectedStandardDebugAndroidTest :app:connectedFossDebugAndroidTest`
  on the configured emulator. PiP/system overlay,
  process death, TalkBack/D-pad, codec fallback, Bluetooth/audio routing, thermal
  response and battery use still require the manual phone matrix in `TEST_GUIDE.fa.md`.
- Gradle wrapper launchers and JAR are now restored from the official Gradle `v9.9.3`
  source; the existing `distributionSha256Sum` remains enabled. The wrapper removes the
  need for a separately installed Gradle, but a local build still requires JDK 17 and the
  Android SDK. Neither is available in this workspace, so no local APK is claimed.

## Search, MultiView and backup follow-up

- Shared search normalization handles Persian/Arabic letters, diacritics, digits,
  common spoken aliases (MTV, Iran International, BBC, CNN, Manoto, PMC) and speech
  alternatives. This is not general translation or guaranteed voice recognition.
  Only channels present in the current catalog and permitted by filters can match.
- MultiView uses the active pack database catalog instead of a potentially narrowed
  playback queue; previous slot keys only seed selection. Lazy picker no longer
  caps the catalog at 150 entries. Hidden/kids/parental restrictions are retained.
- Manual backup schema 6 uses an explicit allowlist of display/playback settings.
  The parental PIN hash/salt and all WebDAV connection fields are stored in
  Keystore-encrypted `fourkings_secrets.xml`. Auto Backup allowlists only the new,
  non-secret `fourkings_settings.xml`; the old mixed `fourkings_prefs.xml` and the
  secrets file are excluded from both cloud backup and device transfer. Ordinary legacy
  settings migrate to the new file, while secret values migrate only after confirmed
  encryption; if Keystore migration fails, plaintext remains only in the excluded legacy
  file. Remote custom-source URLs with recognizable credential, signature or opaque-token
  patterns are omitted from JSON backup and an omission count is recorded; this is
  best-effort, not a complete detector for provider-specific path schemes. Legacy v1–v5
  imports remain compatible and may restore credential-looking HTTP(S) URLs that passed
  the existing source validator; the next export filters detectable patterns again. Local
  M3U blobs and device permissions remain excluded. JSON import/export and WebDAV share a 2 MiB
  UTF-8 byte cap. Library restore is transactional in SQLite; preferences are applied
  afterwards, not a cross-store atomic transaction. Future schema versions are rejected.
- Added connected SQLite tests for supported schema upgrades, preservation of
  favorites/meta, nested-transaction rollback and backup roundtrip. The Android
  workflow executes them on its API 35 emulator; this workspace has no local
  device/emulator, and the fixtures use versioned DDL builders rather than
  independently archived historical DB files.

## Search/sync performance work — device validation pending

- Voice recognizer requests en-US in main and MultiView regardless of interface
  locale; this config is not translation and recognizers may ignore language hints.
- Prepared queries, precompiled regexes and bounded thread-safe normalization cache
  avoid repeated normalization/regex compilation. Voice candidate scanning and
  MultiView matching run on Default, not the UI thread; stale filters cooperate
  with cancellation. Filters/parental restrictions remain in effect.
- Main/alternative/backup downloads overlap (maximum three tasks); small optional
  metadata downloads also overlap with shorter per-call timeouts. Channel results
  reach the UI before EPG/metadata finishes. Active-pack checks prevent late results
  replacing a newly selected pack. EPG retains validators on manual refresh and
  accepts 304 without re-downloading/reindexing unchanged content.
- Production ChannelSearch and VoiceSearchConfig compiled with Kotlin 2.5 and ran
  against a narrow JVM Channel fixture, including aliases, locale independence,
  concurrent cache access and 5,000 synthetic channels. Twenty warm catalog scans
  took about 0.2 seconds total in this sandbox; NOT an Android/device or recognizer
  latency measurement. These fixture checks are not a substitute for the release build.
- The GitHub Actions run attached to each release commit is the source of truth for
  Android compilation, JVM tests, lint and connected emulator/SQLite tests. This review
  does not claim a physical-device, real-network, thermal or battery acceptance run;
  those remain in the manual matrix above.

## Follow-up implementation status

The previously listed search/sync bottlenecks now have source changes, documented
in `TECHNICAL_REVIEW.fa.md`: local EPG staging outside SQLite write transactions,
keyed synchronization/single-flight, IO-only pack resolution, catalog derivation
cache/extraction, lifecycle-aware MultiView resume and removal of logo retry sleeps.
Standalone Kotlin fixture checks passed. The GitHub Actions run for each release
commit is authoritative for Android compilation, JVM tests, lint and connected
emulator/SQLite checks. Physical-device, network, thermal and battery validation
remain outside CI and are not claimed by this source review.
