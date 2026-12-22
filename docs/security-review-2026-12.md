# Security review — sanitized local snapshot (2026-12)

## Scope and status

This records the local pre-publication review after the working branch was fast-forwarded to `366449d2769df07f623baea862db3ce174ce9177`. It is not a claim that live streams work, that source URLs are authorized for redistribution, or that a production/CI build has completed. No stream, EPG-feed, or non-GitHub host was contacted during the cleanup or validation described here.

The local branch is `arena/299bced5-iptv`. Its base snapshot matched `origin/main` at the commit above. The earlier remote topic tip was an ancestor of that base, so publishing the new work can be a normal fast-forward; no force-push is needed or intended. The pre-fast-forward safety stash remains preserved. This review itself did not commit, push, or deploy Pages.

## Privacy cleanup and publication integrity

- A one-time offline pass inspected 27 existing M3U files: 33,521 channel entries were considered, 24 files were rewritten, 1,133 entries rejected by the conservative privacy policy, and 220 URL-valued metadata attributes removed. The separate Indian source now has 178 entries; the two EPG aliases for removed entries were also deleted.
- `public_channel` now gates builder and alternative outputs, removes signed URL-valued metadata, and rejects sensitive stream URLs/headers. `sanitize_playlist` also drops unsafe guide URLs and handles quoted and unquoted metadata. The publication verifier checks guide URLs, channel metadata, legacy groups, duplicates, and M3U round trips.
- Offline quick refresh synchronized the checked-in counts without running health probes. `playlist.m3u` and `build_summary.json` both report 4,915 channels; the summary catalog and group totals also equal 4,915. The independent Indian playlist and generated summary both report 101 channels, with matching catalog and group totals.
- Health/EPG values in the stats and summary are retained from their previous full builds, not recalculated. They are explicitly marked stale and keep their original denominators (4,949 main / 104 Indian) so the dashboard does not present them as a fresh result. Quick mode records `health_rechecked: false`.
- Current root and Indian manifests verify against 23 and 7 M3U files respectively. `verify_files` passed for all 30 current workspace M3Us.

The conservative filter is a known-pattern defense, not a general secret scanner. A matching pattern does not prove that a URL is an active credential. Conversely, removing an entry from the current tree cannot revoke it or erase earlier public Git blobs. The pre-cleanup base history contains signed URL forms; if any are still valid, treat them as exposed and coordinate revocation/replacement with the source owner. No history rewrite or force-push was performed.

## Other changes included in this worktree

- Network-safety helpers and regressions enforce redirect-origin revalidation and strip credential headers case-insensitively on cross-origin redirects.
- Workflow and build changes validate modes, scope bounded playback checks, verify both main and Indian publication manifests, and gate Pages deployment on checksums for both playlists.
- Source-inventory tooling provides an offline inventory with duplicate detection; this does not establish source health or rights.
- Quick refresh now synchronizes published counts/catalogues, protects arbitrary non-playlist files, redacts cached report URLs, and labels retained health/EPG metrics as historical.
- Historical category, profile, EPG, reporting, diagnostics, Android, and generated-playlist updates from the existing worktree were retained and tested; no candidate-only feed was added.

## Validation performed

- `PYTHONUTF8=1 python3 -m unittest discover -v`: **514 tests passed, 1 skipped**.
- `PYTHONPATH=. python3 tools/source_inventory.py --fail-on-duplicates`: passed; 215 source entries, 169 unique URLs, 12 hosts, and no duplicates within a pipeline.
- `verify_files` passed for all 30 workspace M3Us; root and Indian `verify_manifest` passed.
- The local-bot delivery archive checksum and its internal member manifest both verified.
- `git diff --check` passed.
- Main and Indian quick builds completed offline. They do not verify playback, reachability, EPG freshness, or redistribution rights. No Actions run or Pages deployment was triggered by this local validation.

## Remaining cautions

- The candidate-source review in `step3-online-review-2026-12-05.md` is historical metadata-only work. None of its candidate playlists was added, and their stream health or publication rights remain unverified.
- `main` continues to serve its existing committed files until the reviewed branch changes are merged. Older Git history is unchanged and can still contain the removed signed URLs.
- A full network health run should only be done from an explicitly permitted environment, with isolated scratch output and a separate review of authorization and redistribution terms.
