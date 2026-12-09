# Verified guide mappings

Reviewed 2026-11-10. An XMLTV guide having programmes is not proof that a stream's ID matches it. Aliases are explicit, not inferred from similar names; regional/time-shift identities stay separate.

| Canonical channel | XMLTV ID | Evidence |
| --- | --- | --- |
| `IranInternational.uk` (quality variants only) | `iranintl.iitv` | `SandObserver/live-tv-guide` README identifies the single-channel feed and ID; `output/iranintl.xml` at repository commit `4501066e7c4c54115835736136edaee58e6d8eb2` contained 292 programmes and real current-window coverage on 2026-11-10. Existing production stream ID is `IranInternational.uk@SD`. |

Provider: <https://github.com/SandObserver/live-tv-guide>. This is an **unofficial**, hourly scrape of the broadcaster's published schedule, not an Iranian national multi-channel guide. It replaces the confirmed 404 `epg.pw/xmltv/epg_IR.xml`, not a promise of full Iranian EPG coverage. Future builds still validate freshness and report gaps.

The US feed is processed with disk-backed compressed spooling (1 MiB RAM threshold, 64 MiB compressed cap) and incremental XML parsing (512 MiB expanded cap, 50,000 IDs / 2,000,000 programme observations / 250,000 disjoint windows). This deliberately does **not** load a 512 MiB XML document into memory or remove size/DTD/entity checks. Invalid/oversized refreshes cannot replace a valid cache. `xmltv-v3` separates the new summary schema/cache from older parsers.

## Reviewed national German mappings

The full isolated audit [42830171372](https://github.com/4kings6114/IPTV/actions/runs/42830171372), check-run `129877826428`, retrieved the actual DE XMLTV declarations on 2026-11-10 and emitted bounded identity evidence:

| Canonical channel | Provider ID in `https://epg.pw/xmltv/epg_DE.xml` | Declared display name |
| --- | --- | --- |
| `DasErste.de` | `76674` | `Das Erste` |
| `ZDF.de` | `76627` | `ZDF` |

Reviewed against the official iptv-org database's `data/channels.csv` (latest relevant commit `c838bc5b8b884d2f77f701d1215db26467104cb7`, 2026-11-10): exact national names/country DE and broadcaster websites `daserste.de` / `zdf.de`. Only unqualified/quality variants get these aliases; e.g. a future regional or time-shift variant will **not** inherit one. Every subsequent build must still find the declared ID and real current programmes in the guide; an alias never bypasses validation.

The same audit found provider `465021` named `CNN International` in the US guide, and DE `76650` / `76771` named `BBC News` / `BBC World News`. These are **not adopted**: existing CNN feeds have explicit Europe/Latin America/North America/South Asia variants, and the BBC regional-feed context is insufficient. A name-only cross-region guess would be worse than explicitly missing EPG.

Full-audit evidence at this initial phase-3 checkpoint: 37/37 fresh sources, 7,930 distinct URL/header requests checked, 5,179 structurally valid responses, 4,589 selected channels (330 temporarily retained unverified under the existing grace policy), +433 / −127 semantic identities, 213 URL/header changes. All production count/drop/source guards passed; the real production playlist and health/playback history were unchanged. This was a dry-run, not publication authorization and not all-channel decoding. EPG guide-level coverage: US 5,541/5,546, GB 752/755, DE 249/250, single-channel Iran International 1/1; selected-stream matched coverage at this checkpoint was only 1/4,589, before the two reviewed DE aliases were added.

The follow-up full audit [42834844207](https://github.com/4kings6114/IPTV/actions/runs/42834844207) independently confirmed current programmes for all three adopted aliases (Iran International 292, Das Erste 121, ZDF 102). Selected-stream coverage became **3/4,576**, not full-catalog coverage. The final implementation-head live sample decoded both Cinecanal and Das Erste and matched all three deliberately prioritized national aliases; see [complete validation results](phase3-validation.md).

## Reviewed Persiana & IRIB mappings

Inspected directly in `Samhouston010/persiana-tv-epg` (`persiana.xml.gz`) and `Samhouston010/sepehr-irib-epg` (`sepehr.xml.gz`) on 2026-12-05:

- `IRIB5.ir` → `TehranTV.ir` (`شبکه پنج (تهران)` in `sepehr.xml.gz`).
- Persiana channels declared in `persiana.xml.gz` with live programmes: `PersianaCinema.fr` (`cinema`), `PersianaComedy.fr` (`comedy`), `PersianaDocs.fr` (`docs`), `PersianaFamily.fr` (`family`), `PersianaFight.fr` (`fight`), `PersianaJunior.fr` (`junior`), `PersianaKorea.fr` (`korea`), `PersianaMedical.fr` (`medical`), `PersianaPlus.fr` (`plus`), `PersianaPodcast.fr` (`Podcast`), `PersianaSeries.fr` (`series`), `PersianaTurkiye.fr` (`turkey`), `PersianaVoyage.fr` (`Voyage`).
- Additional exact Persiana declarations in `persiana.xml.gz` present in `persian.m3u`: `PersianaFolk.fr` (`folk`, `سنتی`), `PersianaIranian.fr` (`iranian`, `Iranian`), `PersianaNostalgia.fr` (`nostalgia`, `Nostalgia`), `PersianaRap.fr` (`Rap`, `Rap`), `PersianaSetMix.fr` (`setmix`, `SetMix`). On 2026-12-05 these five had `0` programmes; `epg.py` does **not** count them as `covered` until upstream publishes current-window programmes.

### Expanded IRIB provincial/thematic & Persiana mappings (2026-12-07)

Inspected directly in `kgkaku/IRIB-Live-Channels-Playlist` (`epg.xml` at commit `5893d9fdf24357670e9e9482c7a3c425c9825169`) and `Samhouston010/persiana-tv-epg` (`persiana.xml.gz` at commit `d91e6e3f148d9e28ade7b3adecf6a52ea78dcadb`), both already registered in `iptv_builder/project_epg.py`. Each IRIB alias was cross-checked directly against its canonical Telewebion path slug (`/ek/<slug>/live/...` or `/<slug>/live/...`) in `persian.m3u`, and none of these channels are present in `sepehr.xml.gz`:

- **With active programmes on 2026-12-07:** `QuranTV.ir` → `quran` (17 programmes), `KhozestanTV.ir` → `khoozestan` (5 programmes), `NoorTV.ir` → `noor` (3 programmes).
- **Exact Telewebion/IRIB declarations in `kgkaku/epg.xml` (ready as soon as upstream publishes current-window programmes; not counted as `covered` while 0):** `AflakTV.ir` → `aflak`, `BoushehrTV.ir` → `bushehr`, `GolkhaneTv.ir` → `golkhane`, `IRIB1Plus.ir` → `tv1plus`, `KaroonTV.ir` → `karoon`, `KermanTV.ir` → `kerman`, `KhavaranTV.ir` → `khavaran`, `KishTV.ir` → `kish`, `LabbaykTV.ir` → `labbayk`, `MakranTV.ir` → `makran`, `PressTV.ir` → `presstv`, `RazaviTV.ir` → `razavi`, `SabzTV.ir` → `sabz`, `TabarestanTV.ir` → `tabarestan`, `Tamasha.ir` → `hdtest` (`Tamasha`), `WestAzerbaijanTV.ir` → `azarbayjangharbi`.
- **Exact Persiana declaration in `persiana.xml.gz`:** `PersianaTravel.fr` → `travel` (`Travel`).
- **Additional Telewebion/IRIB declarations in `playlist.m3u` matching `kgkaku/epg.xml` (`5893d9fd`):** `AlKawtharTV.ir` → `kawthar` (`/na/kawthar/live/`), `HabibTV.ir` → `habib`, `TelewebionSport1.ir` → `sport1`, `TelewebionSport2.ir` → `sport2`, `TelewebionSport3.ir` → `sport3`. `kgkaku/epg.xml` is also listed directly in `config.json["epg_urls"]` so same-run validation does not lag behind the previous Pages deployment.
- **Intentionally NOT aliased:** US regional feeds such as `MBC1USA.us@SD`, `MBC3USA.us@SD`, `MBCDramaUSA.us@SD`, `MBCMasrUSA.us@SD`, `VelayatTVNetwork.us@SD`, and unrelated cross-country names (`Bigtime.pl` vs Arabic `shahid-951783`) remain separate per cross-region evidence policy.


