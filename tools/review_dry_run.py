"""Isolated trial builds for conservatively selected source-review candidates.

Never publishes, commits, updates production files or sends notifications.
Selection is experimental, not legal clearance or approval to integrate.
"""
import argparse
import base64
import hashlib
import json
import os
import shutil
from dataclasses import replace
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request

from iptv_builder.builder import BuildError, run_build
from iptv_builder.config import load_settings
from iptv_builder.m3u import base_name, parse, render_m3u
from iptv_builder.network_safety import open_public_url
from iptv_builder.privacy import exportable_channel
from iptv_builder.storage import json_text

BLOBS = {
    'main': ('jnk22/kodinerds-iptv', '3da0a5ccc66183185b8e53d9e07a733529b0aece'),
    'india': ('akumar36/freeiptv', 'cdb0dff71677ccca5a468816ce3b5326e8f89d0c'),
}
INDIA_IDS = {
    'MahaMovie.in', 'SteelbirdMusic.in', 'OrangeBanglaTV.in', 'NHTamilGold.in',
    'ThalaaTV.in', 'IsaiAruvi.in', 'TollyTV.in',
}


def github_blob(repo, sha):
    url = f'https://api.github.com/repos/{repo}/git/blobs/{sha}'
    headers = {'User-Agent': 'IPTV-candidate-review/1.0', 'Accept': 'application/vnd.github+json'}
    if token := os.environ.get('GITHUB_TOKEN'):
        headers['Authorization'] = 'Bearer ' + token
    with open_public_url(Request(url, headers=headers), timeout=30) as response:
        data = response.read(4 * 1024 * 1024 + 1)
    if len(data) > 4 * 1024 * 1024:
        raise ValueError('Source snapshot exceeds limit')
    payload = json.loads(data)
    if payload.get('sha') != sha or payload.get('encoding') != 'base64':
        raise ValueError('Source snapshot identity mismatch')
    content = base64.b64decode(payload['content'], validate=False)
    digest = hashlib.sha1(f'blob {len(content)}\0'.encode() + content).hexdigest()
    if digest != sha:
        raise ValueError('Source snapshot content hash mismatch')
    return content.decode('utf-8-sig')


def select(kind, rows, baseline):
    old_ids = {c.identity for c in baseline}
    old_names = {base_name(c.name) for c in baseline}
    old_urls = {c.request_url for c in baseline}
    if kind == 'india':
        matched = [c for c in rows if c.channel_id in INDIA_IDS and c.group.endswith((' - Movies', ' - Music')) and '|' not in c.group]
        if {c.channel_id for c in matched} != INDIA_IDS:
            raise ValueError('Missing expected Indian category or identity')
        selected = [c.with_group('فیلم هندی و بالیوود' if c.group.endswith(' - Movies') else 'موزیک هندی') for c in matched]
    else:
        selected = [c.with_attribute('tvg-country', 'de') for c in rows if c.name == 'oldenburg eins']
        if len(selected) != 1:
            raise ValueError('Expected one Oldenburg local broadcaster')
    if not all(exportable_channel(c) for c in selected):
        raise ValueError('Candidate contains potentially private data')
    return [c for c in selected if c.identity not in old_ids and base_name(c.name) not in old_names and c.request_url not in old_urls]


def trial(kind, baseline, directory):
    root = baseline / ('indian' if kind == 'india' else '')
    output = directory / kind / 'output'
    inputs = directory / kind / 'inputs'
    if inputs.exists() or output.exists():
        raise ValueError('Use a new scratch directory')
    inputs.mkdir(parents=True)
    output.mkdir(parents=True)
    names = ('config.json', 'manual.m3u', 'channels.m3u', 'exclude.txt', 'overrides.json',
             'favorites.json', 'profiles.json', 'important_channels.json', 'epg_aliases.json')
    for name in names:
        path = root / name
        if path.is_file() and not path.is_symlink():
            shutil.copyfile(path, inputs / name)
    for name in ('playlist.m3u', 'build_report.json'):
        path = root / name
        if path.is_file() and not path.is_symlink():
            shutil.copyfile(path, output / name)
    baseline_bytes = (root / 'playlist.m3u').read_bytes()
    baseline_digest = hashlib.sha256(baseline_bytes).hexdigest()
    previous = parse((output / 'playlist.m3u').read_text(encoding='utf-8'))
    if not previous:
        raise ValueError('Published baseline playlist is empty')
    repo, sha = BLOBS[kind]
    candidates = select(kind, parse(github_blob(repo, sha)), previous)
    manual = inputs / ('channels.m3u' if kind == 'india' else 'manual.m3u')
    old_manual = parse(manual.read_text(encoding='utf-8')) if manual.is_file() else []
    manual.write_text(render_m3u(old_manual + candidates), encoding='utf-8')
    settings = load_settings(inputs / 'config.json')
    # Disable positive caching: all observed statuses in this isolated trial are fresh.
    settings = replace(settings, health_cache=replace(settings.health_cache, hours=0))
    try:
        result = run_build(settings, output, inputs, dry_run=True)
    except BuildError:
        result = {'status':'blocked', 'error':'Build guard blocked trial; details withheld.'}
    if hashlib.sha256((root / 'playlist.m3u').read_bytes()).hexdigest() != baseline_digest or (output / 'playlist.m3u').read_bytes() != baseline_bytes:
        raise RuntimeError('Baseline or scratch output playlist was modified')
    summary = {
        'playlist':kind, 'status':result.get('status'), 'candidate_count':len(candidates),
        'candidate_names':[c.name for c in candidates], 'baseline_entries':len(previous),
        'result_entries':result.get('channels'), 'added':result.get('added'), 'removed':result.get('removed'),
        'retained_unverified':result.get('retained_unverified'),
        'error': result.get('error', ''), 'publication_authorized':False,
        'note':'Trial only; inclusion is not proof of redistribution rights or player compatibility.',
    }
    path = directory / kind / 'summary.json'
    path.write_text(json_text(summary), encoding='utf-8')
    print('::notice title=Candidate dry run '+kind+'::'+json.dumps(summary,ensure_ascii=False).replace('%','%25').replace('\n','%0A').replace('\r','%0D'), flush=True)
    if result.get('status') != 'dry_run':
        return 1
    return 0


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--kind', choices=('main','india'), required=True)
    parser.add_argument('--baseline', type=Path, required=True)
    parser.add_argument('--output', type=Path, default=Path('.cache/review-build'))
    args=parser.parse_args()
    try:
        return trial(args.kind, args.baseline, args.output)
    except Exception as error:
        detail = f"HTTP {error.code}" if isinstance(error, HTTPError) else type(error).__name__
        print(f"::error title=Candidate trial failed::{args.kind}: {detail}; details withheld to protect URLs.", flush=True)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
