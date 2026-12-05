"""Conservative, optional M3U variant for clients without per-stream directives.

Only existing streams with no extra per-entry lines or pipe options are included.
For a complex primary, an explicitly paired, simple and same-ID/group alternate
may be used instead. No request headers or DRM properties are stripped.
"""
import argparse
from collections import Counter
from dataclasses import replace
from pathlib import Path

from .compatibility_export import single_guide_playlist
from .m3u import parse, render_m3u, validate_output
from .privacy import exportable_channel
from .storage import atomic_write


def simple(channel):
    return len(channel.ext) == 1 and '|' not in channel.url and exportable_channel(channel)


def build_simple(text, alternatives_text=''):
    originals = parse(text)
    if not originals:
        raise ValueError('Input playlist has no valid channels')
    validate_output(text, len(originals))
    alternatives = parse(alternatives_text) if alternatives_text else []
    if alternatives_text:
        validate_output(alternatives_text, len(alternatives))
    # The generated alternatives playlist always places a marked alternate
    # directly after its primary. Require a unique ID and an exact primary URL;
    # name-only matches and ambiguous identities must never be substituted.
    id_counts = Counter(c.identity for c in originals)
    pairs = {}
    for primary, alternate in zip(alternatives, alternatives[1:]):
        if (primary.channel_id and primary.identity == alternate.identity
                and primary.group and primary.group == alternate.group
                and alternate.name.endswith(' [جایگزین]') and simple(alternate)):
            pairs.setdefault((primary.identity, primary.url, primary.group), []).append(alternate)
    reserved = {c.url for c in originals}
    used = set()
    result = []
    replacements = 0
    for primary in originals:
        if simple(primary):
            result.append(primary)
            used.add(primary.url)
            continue
        candidates = pairs.get((primary.identity, primary.url, primary.group), [])
        candidates = [c for c in candidates if c.url not in reserved and c.url not in used]
        if primary.channel_id and id_counts[primary.identity] == 1 and len(candidates) == 1:
            alternate = candidates[0]
            # Retain primary metadata/EPG identity; use only a self-contained URL.
            replacement = replace(primary, ext=(primary.ext[0],), url=alternate.url)
            if not exportable_channel(replacement):
                continue
            result.append(replacement)
            used.add(alternate.url)
            replacements += 1
    if not result:
        raise ValueError('No simple streams available')
    output = single_guide_playlist(render_m3u(result))
    validate_output(output, len(result))
    return output, {
        'input_entries': len(originals), 'entries': len(result),
        'alternate_substitutions': replacements, 'omitted': len(originals) - len(result),
    }


def export(source: Path, destination: Path, alternatives: Path | None = None):
    if source.resolve() == destination.resolve() or destination.exists() or destination.is_symlink():
        raise ValueError('Output must be a new path distinct from the input')
    text = source.read_text(encoding='utf-8-sig')
    alternate_text = alternatives.read_text(encoding='utf-8-sig') if alternatives else ''
    output, report = build_simple(text, alternate_text)
    atomic_write(destination, output)
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('destination', type=Path)
    parser.add_argument('--alternatives', type=Path)
    args = parser.parse_args(argv)
    try:
        report = export(args.source, args.destination, args.alternatives)
        print(f"Created {report['entries']} entries; {report['omitted']} omitted; {report['alternate_substitutions']} substituted.")
        print('Structural simplification only; playback is not guaranteed.')
        return 0
    except (OSError, UnicodeError, ValueError) as error:
        print(f'Simple export failed: {type(error).__name__}')
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
