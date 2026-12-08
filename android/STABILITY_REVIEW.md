# Android stability work — acceptance and execution status

This is a staged follow-up to the Android review, not certification of all devices.
No local Android SDK, emulator or physical phone is available in this workspace.

## Implemented in this change

- Conservative reconnect policy extracted from Activity into pure Kotlin: retry
  connection failures/timeouts and transient HTTP statuses only. Parser, decoder,
  DRM, permission and permanent HTTP failures must not enter the reconnect loop.
- Real Media3 bandwidth estimates replace content encoding bitrate in weak-network
  decisions. Discard samples after 30s and reset on stream attempt changes.
- Player Tools sheet has vertical scrolling for landscape/large fonts.
- Shared bounded UTF-8 response reader for repository metadata and release JSON.
  Enforce actual bytes, not just Content-Length; caller owns stream lifetime.
- JVM regressions for response limits, recovery policy and idempotent session close.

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
  viewport at 152% font. CI compiles its test APK; this is NOT a device test pass.
- Device run: `gradle :app:connectedStandardDebugAndroidTest` with a connected
  emulator/phone. PiP/system overlay, process death, TalkBack/D-pad, thermal and
  battery acceptance still require the manual matrix above.
