# Playlist update optimization and operational safety

## Build modes

`python build_playlist.py --mode normal` retains incremental health caching,
negative-cache backoff, host limits, bounded retries and last-good source fallback.
`--mode full` bypasses positive and negative link caches (not source cooldowns).
`--mode quick` performs **only** a regional-category migration of the current
published playlists and split regeneration. It does not fetch sources, discover
channels, apply arbitrary new overrides or rebuild profile membership. Use normal
mode for those changes. Quick mode preserves the last health/build timestamp and
labels runtime telemetry `health_rechecked: false`. It requires an existing valid
primary playlist and summary; it never silently falls back to unverified data.
`--dry-run` validates quick mode without changing outputs or history.

The Actions mode selector defaults to normal. Quick skips Indian, XMLTV and logo
maintenance; existing cached guide/logo artifacts remain eligible for staging.
The separate Playlist guide and logo maintenance workflow runs twice daily before
the regular update schedule (or manually). It writes only its own cached artifacts,
never Git or Pages. Updates adopt validated last-good guide/logo artifacts without
waiting for that workflow. First-time deployments may have no guide until maintenance
has succeeded; playlists still work.

## Implemented controls / correspondence to the 20-point plan

1. New quick category-only mode, explicitly bounded in scope above.
2. Existing adaptive positive cache (success streak TTL); normal retains it.
3. Existing cross-run failure threshold, retry classification and retention guards.
4. New pre-publication duplicate request/category checks alongside M3U/count guards.
5. Existing staged atomic replacement/rollback; failed guards preserve old outputs.
6. New quick/normal/full CLI and workflow selector.
7. Independent guide/logo maintenance workflow, isolated cache and validation-only
   adoption remove these jobs from the primary publication critical path.
8. Existing per-host concurrency, request spacing and bounded Retry-After handling.
9. New repeated source-failure cooldown with bounded, still-fresh last-good fallback.
   It never extends the original cache age and retries within at most an hour.
10. Existing HTTP byte/wall budgets and workflow hard limits plus new cooperative
    deadlines for source/metadata/guide/health/segment/decoder calls. Non-HTTP CPU
    work is checked at stage boundaries, not forcibly interrupted in Python.
11. Existing identity/request-aware deduplication and preserved alternative variants;
    new duplicate pair gate before publication (backup exempt).
12. Existing compatibility and historical stability ranking ahead of resolution.
13. Regional merging regression tests retained and exercised in quick mode.
14. Existing bounded optional decoder samples and selected HLS segment verification;
    full mode does not force a decoder sample of every channel.
15. New named stage seconds in last_run.json and GitHub step summary, including
    partial timings on failure; Actions also records maintenance step duration.
16. New category movement counts/routes in runtime and expandable dashboard details
    alongside existing added/removed/recovered and failure reason reporting.
17. New local content checksums and post-deployment SHA-256 verification of the
    **privacy-filtered Pages playlist**, not merely a successful build/deploy status.
18. Settings Sources shows server build timestamp separately from device sync age.
    This source change needs an APK build/release to reach installed devices.
19. Existing serialized workflow/local lock plus main-head drift checks retained;
    cancellation is intentionally off to avoid killing publication mid-write.
20. New bounded coherent release ZIPs in cached storage and validated explicit
    restore tool. Default is validation-only; use --apply to modify local outputs.
    Git commit/push and Pages redeployment are still required after local restore.

## Rollback

Snapshots: `.cache/iptv/releases/<content-revision>.zip` (latest seven).
They contain generated M3U outputs, manifest and summary/stats only; no tokens,
source cache or unrelated workspace files. Private stream URLs may be present in
M3Us: treat snapshots like the original private playlist, not public attachments.

```
python tools/restore_playlist.py .cache/iptv/releases/REVISION.zip
python tools/restore_playlist.py .cache/iptv/releases/REVISION.zip --apply
```

Validation checks bounded ZIP size, safe flat filenames, duplicate entries,
manifest hashes and nonempty primary playlist before writing anything. Restore
preserves a snapshot of current outputs first. Publish only after reviewing diff.

## Verification

Offline tests cover mode migration, no invented health freshness, Pages staging,
manifest tamper detection and explicit vs dry-run restore. Network timing gains
and live Pages checks require an actual Actions run. Do not claim an observed
speedup solely from offline tests.
