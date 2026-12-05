"""Decode eight reviewed streams briefly; do not save media or publish playlists."""
import json
import os
import shutil
from concurrent.futures import ThreadPoolExecutor
from dataclasses import replace
from datetime import datetime, timezone
from pathlib import Path

from iptv_builder.config import load_settings
from iptv_builder.m3u import parse
from iptv_builder.playback import sample
from tools.review_dry_run import BLOBS, github_blob, select


def candidates():
    items = []
    for kind in ('main', 'india'):
        items.extend(select(kind, parse(github_blob(*BLOBS[kind])), []))
    if len(items) != 8:
        raise ValueError('Unexpected candidate count')
    return items


def main():
    try:
        if not shutil.which('ffmpeg') or not shutil.which('ffprobe'):
            raise RuntimeError('Decoder tools unavailable')
        items = candidates()
        # Media decoders do not need the read-only GitHub token.
        os.environ.pop('GITHUB_TOKEN', None)
        settings = load_settings(Path('config.json'))
        settings = replace(settings, timeout=10, playback=replace(settings.playback, seconds=4, timeout=40, ffprobe='ffprobe'))
        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(lambda c: sample(c, settings), items))
        report = {'checked_at': datetime.now(timezone.utc).isoformat(), 'sample_seconds': 4,
                  'note': 'Brief decode only; not a visual content review, geographic or rights clearance.',
                  'entries': [{'name': c.name, **r} for c, r in zip(items, results)]}
        for entry in report['entries']:
            message = json.dumps(entry, ensure_ascii=False).replace('%', '%25').replace('\n', '%0A').replace('\r', '%0D')
            print('::notice title=Candidate short decode::' + message, flush=True)
        output = Path('.cache/candidate-playback/report.json')
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        return 0
    except Exception as error:
        print(f'::error title=Candidate decode diagnostic::{type(error).__name__}; details withheld', flush=True)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
