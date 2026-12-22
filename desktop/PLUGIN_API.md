# Safe import and EPG adapter API

## Security boundary

Desktop does **not** load or execute third-party JavaScript, Node modules, Kodi add-ons, WASM, shell scripts, or code embedded in a playlist. Import adapter manifests are data only and are validated by `renderer/import-adapter-api.js`; they can select a parser already shipped with the app, but cannot add parser code or capabilities. Arbitrary executable adapters are not supported.

The built-in adapters have no plugin-granted network, filesystem, process, Electron, or stream-playback capability. Input comes from a user-selected file or the existing trusted repository-metadata path. Import parsing does not probe channel URLs or read playback headers.

## Contract v1

A data-only manifest has this shape:

```json
{
  "apiVersion": 1,
  "id": "partner.xmltv",
  "name": "Partner XMLTV",
  "kind": "epg-import",
  "parser": "xmltv",
  "extensions": ["xmltv", "xml"]
}
```

Only these fields are accepted. `parser` must be one of the fixed built-in parser IDs (`m3u` or `xmltv`) and its kind must match. Manifests are metadata/configuration; they do not implement parsers or register executable callbacks. Users can import and remove them in Settings → Sources & Backup. The profile only adds declared extensions to the M3U/XMLTV file picker; parsing still goes through the selected built-in parser. IDs are unique per registry, names/extensions have strict length and syntax limits, and unknown fields (including `script` or `entrypoint`) are rejected.

- M3U import is capped at 100 MiB and 100,000 entries.
- XMLTV input is capped at 100 MiB and 500,000 programmes.
- The API rejects unknown adapter IDs, unsupported manifest fields, incompatible kinds/parsers, duplicate manifest IDs, oversized text, and excessive record counts.
- These synchronous parser limits do not claim to interrupt parsing at a deadline. This is safe for the shipped parsers but is **not** a sandbox for arbitrary code.
- Adapter errors must leave the previously committed playlist/EPG data intact. Parsing is offline and must not fetch referenced logos, EPG sources, or streams. Network retrieval for official repository metadata remains in the main process's existing pinned-host fetch API.

## Why executable plugins remain disabled

Electron utility processes and worker threads still have operating-system permissions; moving third-party JavaScript into them is not a security boundary. A future executable-plugin design would need an OS-enforced sandbox with no network/filesystem access, signed/versioned packages, resource quotas, explicit per-plugin consent, revocation, and security testing. Do not use Node `vm` as a substitute for isolation. Kodi compatibility and arbitrary code plugins remain unsupported.
