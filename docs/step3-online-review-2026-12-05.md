# Step 3 — Read-only online review (2026-12-05 UTC)

> Historical snapshot only. Branch, source-file, and playlist counts below describe the read-only review before the local fast-forward and privacy cleanup. For the later sanitized workspace state and validation, see [the security review](security-review-2026-12.md). No candidate source was added, and this note still does not establish live playback or redistribution rights.

## Outcome and scope

**Status: limited online metadata review completed; live feed/stream validation remains unverified.** This artifact records only read-only GitHub API metadata and one GitHub-hosted README snapshot. No IPTV stream, XMLTV endpoint, or non-GitHub host was contacted.

The review stayed on the active branch `arena/299bced5-iptv`. It did not trigger GitHub Actions, commit or push, modify `main`, publish Pages, send notifications, or alter generated playlists. The working tree already contained extensive uncommitted changes, so a remote workflow would not have represented this exact workspace snapshot.

The sandbox's outbound allowlist permits `github.com`, `codeload.github.com`, and `api.github.com`, but not the configured feed hosts such as `raw.githubusercontent.com`, `epg.lat`, `epgshare01.online`, `epg.pw`, or `www.open-epg.com`. Accordingly, the live-fetch tools were not run. Their results must not be inferred from this report.

## GitHub API metadata observed

Read-only requests to `api.github.com/repos/{owner}/{repo}` returned the following fields. All six responses reported `archived: false` and `disabled: false` at the time of the API calls.

| Repository | Default branch | License metadata | API `pushed_at` response |
| --- | --- | --- | --- |
| [BuddyChewChew/app-m3u-generator](https://github.com/BuddyChewChew/app-m3u-generator) | `main` | None reported | `2026-12-10T17:29:32Z` |
| [acidjesuz/EPGTalk](https://github.com/acidjesuz/EPGTalk) | `master` | None reported | `2026-12-11T05:57:59Z` |
| [acidjesuz/epg-pl-pjm4h](https://github.com/acidjesuz/epg-pl-pjm4h) | `main` | None reported | `2026-12-10T13:45:50Z` |
| [iptv-org/iptv](https://github.com/iptv-org/iptv) | `master` | `Unlicense` in repository metadata | `2026-12-11T00:13:53Z` |
| [Free-TV/IPTV](https://github.com/Free-TV/IPTV) | `master` | None reported | `2026-12-11T06:19:27Z` |
| [dearbulut/iptv](https://github.com/dearbulut/iptv) | `main` | `Unlicense` in repository metadata | `2026-12-10T22:57:52Z` |

**Timestamp anomaly:** every returned `pushed_at` value is later than the trusted current date, 2026-12-05. The EPGTalk README snapshot also contained guide statistics dated 2026-12-10. These are contradictory external timestamps; this report treats them as anomalous and does not use them to claim current freshness or repository state. The metadata observations are not a point-in-time confirmation of the source feeds.

## GitHub-hosted candidate M3U snapshots

Three candidate files referenced by `tools/source_validation.py` were retrieved through GitHub's read-only Blob API, not through their raw-feed URLs. Each blob's Git SHA-1 was recomputed locally and matched the API SHA; each file was under the tool's 2 MiB ceiling and passed the local M3U structural check. These are static source snapshots, not successful HTTP checks of the raw URLs.

| Candidate | Blob size | Parsed entries | Selected by current filters | Exportable by heuristic | Existing identities / new identities | Existing URLs |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Persian (`Vidarco/IPTV`, `output/iran-persian.m3u`) | 16,345 B | 94 | 80 | 80 | 74 / 6 | 71 |
| German (`jnk22/kodinerds-iptv`, `iptv/clean/clean_tv.m3u`) | 80,555 B | 315 | 304 | 304 | 36 / 268 | 60 |
| India (`akumar36/freeiptv`, `india.m3u`) | 263,191 B | 1,048 | 83 (Movies/Music only) | 81 | 30 / 51 | 49 |

Counts are playlist-entry counts, not unique stream identities. Identity/name/URL overlap was compared against the **current working-tree** `playlist.m3u` and `indian/playlist.m3u`, not a freshly fetched `main` baseline. Two selected Indian entries were rejected by the conservative exportability heuristic; that flag is not proof of an active credential. No stream URLs, names, or headers are included in this report.

The static overlap supports keeping broad feeds out of canonical selection: the German snapshot has 268 selected entries with identities absent from the working-tree baseline, and the Indian snapshot has 51 exportable selected entries with new identities. The candidate-only filter can prevent those identities from expanding the primary playlist, but no alternate is approved until its stream is checked and usage rights reviewed.

## Rights and publication cautions

- The retrieved EPGTalk README snapshot says personal use is free, but commercial use or republication requires written permission, and some data comes from third parties with separate terms ([README](https://github.com/acidjesuz/EPGTalk/blob/master/README.md#disclaimer--terms-of-use)). Because that snapshot contains post-2026-12-05 data, treat it as a warning signal, not fresh legal clearance. Keep EPGTalk out of public outputs unless current terms and third-party rights are confirmed.
- GitHub repository metadata for the three candidate M3U repositories also reported no license. Missing repository-level license metadata is **not** permission to reuse. Conversely, `Unlicense` metadata for a repository does not by itself establish rights to redistribute every included EPG record, channel listing, or stream.
- This review did not verify ownership, authorization, territorial restrictions, URL credentials, stream health, XMLTV freshness, programme coverage, or playback quality.

## Why no remote live-check workflow was dispatched

A read-only GitHub API lookup returned remote branch `arena/299bced5-iptv` at commit `041ebf50e5962783e45b98456323e7b033c7c440`, with author date `2026-12-10T17:04:28Z`. This is later than the trusted current date. The local checkout is at `13de85c` and has 159 working-tree changes. Given that timestamp/worktree mismatch, a remote Actions run would not be a trustworthy test of the current workspace; none was dispatched.

## Candidate-only input and safety state

`alternative_sources` is currently empty in both `config.json` and `indian/config.json`; therefore, no candidate-only feed was available for online review. The new input path remains opt-in and does not add unrelated channels to the primary playlist.

At the time of this online review, no production or public artifacts were changed. This note does not authorize publication. A full health/coverage pass requires an execution environment explicitly permitted to contact the relevant feed and stream hosts; it should remain isolated, use scratch output, and produce reports only. The later local cleanup is documented separately and likewise makes no live-health or rights claim.
