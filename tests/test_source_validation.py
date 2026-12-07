import unittest

from iptv_builder.health import ProbeResult
from tests.helpers import channel
from tools.source_validation import indian_films_music, summarize


class SourceReviewTests(unittest.TestCase):
    def test_india_only_film_and_music_no_international(self):
        rows = [channel(name=str(i), tvg_id=f'Channel{i}.in', group=g) for i, g in enumerate((
            'Hindi - Movies', 'Tamil - Music', 'Hindi - News', 'International | Movies', 'Hindi - Entertainment'))]
        self.assertEqual([c.group for c in indian_films_music(rows)], ['Hindi - Movies', 'Tamil - Music'])

    def test_report_contains_no_urls_and_distinguishes_duplicate_and_healthy(self):
        a = channel(name='Existing', tvg_id='Existing.in', url='https://example.test/one')
        b = channel(name='New', tvg_id='New.in', url='https://example.test/two')
        report = summarize([a,b], [a], {a.probe_key: ProbeResult('healthy','ok'),b.probe_key: ProbeResult('timeout','late')})
        self.assertEqual(report['existing_identity'],1)
        self.assertEqual(report['existing_url'],1)
        self.assertEqual(report['healthy_entries'],1)
        self.assertNotIn('example.test',str(report))

if __name__ == '__main__':
    unittest.main()
