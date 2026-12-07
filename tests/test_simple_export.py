import tempfile
import unittest
from pathlib import Path

from iptv_builder.m3u import parse, render_m3u
from iptv_builder.simple_export import build_simple, export
from tests.helpers import channel


class SimpleExportTests(unittest.TestCase):
    def test_basic_streams_preserved_and_complex_entries_omitted(self):
        plain = channel(name='Plain', tvg_id='Plain.us', url='https://s.test/plain')
        header = channel(name='Header', tvg_id='Header.us', url='https://s.test/header', directives=('#EXTVLCOPT:http-user-agent=agent',))
        kodi = channel(name='Kodi', tvg_id='Kodi.us', url='https://s.test/kodi', directives=('#KODIPROP:inputstream.adaptive.license_type=drm',))
        pipe = channel(name='Pipe', tvg_id='Pipe.us', url='https://s.test/pipe|User-Agent=agent')
        sensitive = channel(name='Sensitive', tvg_id='Sensitive.us', url='https://s.test/live?token=private')
        output, report = build_simple(render_m3u([plain, header, kodi, pipe, sensitive]))
        self.assertEqual([(c.ext, c.url) for c in parse(output)], [(plain.ext, plain.url)])
        self.assertEqual(report, {'input_entries': 5, 'entries': 1, 'alternate_substitutions': 0, 'omitted': 4})
        self.assertNotIn('private', output)
        self.assertNotIn('EXTVLCOPT', output)
        self.assertIn('x-tvg-url=', output.splitlines()[0])

    def test_only_explicit_adjacent_same_id_and_group_alternate_is_substituted(self):
        primary = channel(name='Main', tvg_id='Main.us', url='https://s.test/primary', group='News', directives=('#EXTVLCOPT:http-user-agent=agent',))
        alt = channel(name='Main [جایگزین]', tvg_id='Main.us', url='https://s.test/alternate', group='News')
        output, counts = build_simple(render_m3u([primary]), render_m3u([primary, alt]))
        result = parse(output)[0]
        self.assertEqual(result.url, alt.url)
        self.assertEqual(result.ext, (primary.ext[0],))
        self.assertEqual(counts['alternate_substitutions'], 1)
        for invalid in (alt.with_group('Other'), alt.renamed('Main'), channel(name='Main [جایگزین]', tvg_id='Other.us', url=alt.url, group='News')):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                build_simple(render_m3u([primary]), render_m3u([primary, invalid]))

    def test_duplicate_id_and_other_primaries_urls_are_not_stolen(self):
        primary = channel(name='Main', tvg_id='Main.us', url='https://s.test/a', group='News', directives=('#EXTVLCOPT:http-user-agent=agent',))
        duplicate = channel(name='Main HD', tvg_id='Main.us', url='https://s.test/b', group='News')
        alternate = channel(name='Main [جایگزین]', tvg_id='Main.us', url='https://s.test/alt', group='News')
        output, report = build_simple(render_m3u([primary, duplicate]), render_m3u([primary, alternate]))
        self.assertEqual([c.url for c in parse(output)], [duplicate.url])
        self.assertEqual(report['alternate_substitutions'], 0)
        other = channel(name='Other', tvg_id='Other.us', url=alternate.url)
        output, report = build_simple(render_m3u([primary, other]), render_m3u([primary, alternate]))
        self.assertEqual([c.url for c in parse(output)], [other.url])
        self.assertEqual(report['alternate_substitutions'], 0)

    def test_never_overwrite_and_never_substitute_name_only_or_ambiguous(self):
        primary = channel(name='Main', tvg_id='', url='https://s.test/primary', directives=('#EXTVLCOPT:http-user-agent=agent',))
        alt = channel(name='Main [جایگزین]', tvg_id='', url='https://s.test/alternate')
        with self.assertRaises(ValueError):
            build_simple(render_m3u([primary]), render_m3u([primary, alt]))
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / 'source.m3u'
            source.write_text(render_m3u([channel()]), encoding='utf-8')
            before = source.read_bytes()
            with self.assertRaises(ValueError):
                export(source, source)
            destination = Path(tmp) / 'new.m3u'
            self.assertEqual(export(source, destination)['entries'], 1)
            with self.assertRaises(ValueError):
                export(source, destination)
            self.assertEqual(before, source.read_bytes())


if __name__ == '__main__':
    unittest.main()
