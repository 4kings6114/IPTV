import unittest

from tests.helpers import channel
from tools.review_dry_run import INDIA_IDS, select


class ReviewDryRunTests(unittest.TestCase):
    def test_selection_only_seven_exact_ids_and_two_categories(self):
        rows = [channel(name=key, tvg_id=key, url=f'https://test.invalid/{i}', group='Hindi - Movies' if i%2 else 'Tamil - Music') for i,key in enumerate(sorted(INDIA_IDS))]
        rows.append(channel(name='Unrelated',tvg_id='News.in',url='https://test.invalid/news',group='Hindi - News'))
        selected=select('india', rows, [])
        self.assertEqual(len(selected),7)
        self.assertEqual({c.group for c in selected},{'فیلم هندی و بالیوود','موزیک هندی'})
        self.assertNotIn('News.in',{c.channel_id for c in selected})

    def test_mislabelled_selected_id_fails_closed(self):
        rows = [channel(name=key,tvg_id=key,url=f'https://test.invalid/{i}',group='Hindi - News') for i,key in enumerate(sorted(INDIA_IDS))]
        with self.assertRaises(ValueError):
            select('india', rows, [])

    def test_oldenburg_not_added_if_same_url(self):
        item=channel(name='oldenburg eins',tvg_id='',url='https://test.invalid/local')
        self.assertEqual(select('main',[item],[item]),[])

if __name__ == '__main__':
    unittest.main()
