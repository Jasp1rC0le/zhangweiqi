from copy import deepcopy
import unittest
from unittest.mock import patch
from official_library import review_audit


class ReviewDatesTest(unittest.TestCase):
    def setUp(self):
        # Synthetic inputs keep this test independent of ignored research packs.
        self.inputs = (
            {'sources': [{'id': 'SYNTHETIC_SOURCE', 'url': 'https://school.example/policy'}]},
            {'cards': [
                {'id': 'REVIEW_FIRST', 'question': 'Review deadline before business end',
                 'reviewAfter': '2026-11-12', 'validThrough': '2026-12-12',
                 'sourceIds': ['SYNTHETIC_SOURCE']},
                {'id': 'BUSINESS_FIRST', 'question': 'Business end before review deadline',
                 'reviewAfter': '2026-11-20', 'validThrough': '2026-11-12',
                 'sourceIds': ['SYNTHETIC_SOURCE']},
                {'id': 'NO_END', 'question': 'Policy without an explicit business end',
                 'reviewAfter': '2026-11-12', 'validThrough': None,
                 'sourceIds': ['SYNTHETIC_SOURCE']},
                {'id': 'SAME_DAY', 'question': 'Both dates land on the audit day',
                 'reviewAfter': '2026-11-13', 'validThrough': '2026-11-13',
                 'sourceIds': ['SYNTHETIC_SOURCE']},
            ]},
        )
        loader = patch('official_library.load_and_validate', return_value=self.inputs)
        self.loader = loader.start()
        self.addCleanup(loader.stop)

    def test_review_deadline_does_not_imply_business_expiry(self):
        result = review_audit('2026-11-13')
        cards = {card['id']: card for card in result['cards']}
        self.assertEqual(2, result['reviewDue'])
        self.assertEqual(1, result['businessWindowEnded'])
        self.assertTrue(cards['REVIEW_FIRST']['reviewDue'])
        self.assertEqual('2026-12-12', cards['REVIEW_FIRST']['validThrough'])
        self.assertEqual('WITHIN_STATED_WINDOW', cards['REVIEW_FIRST']['businessWindow'])
        self.assertEqual('verify_original_before_republication', cards['REVIEW_FIRST']['nextAction'])
        self.assertFalse(cards['BUSINESS_FIRST']['reviewDue'])
        self.assertEqual('ENDED', cards['BUSINESS_FIRST']['businessWindow'])
        self.assertEqual('archive_ended_window', cards['BUSINESS_FIRST']['nextAction'])
        self.assertEqual('NO_EXPLICIT_END', cards['NO_END']['businessWindow'])
        self.assertEqual('verify_original_before_republication', cards['NO_END']['nextAction'])
        self.assertFalse(result['productionVerified'])
        self.assertFalse(result['productionWritten'])
        self.assertFalse(result['autoExtendAllowed'])

    def test_deadlines_are_inclusive_until_the_following_day(self):
        for day, due, window, action in [
            ('2026-11-12', False, 'WITHIN_STATED_WINDOW', 'no_action'),
            ('2026-11-13', False, 'WITHIN_STATED_WINDOW', 'no_action'),
            ('2026-11-14', True, 'ENDED', 'archive_ended_window'),
        ]:
            with self.subTest(as_of=day):
                result = review_audit(day)
                card = next(card for card in result['cards'] if card['id'] == 'SAME_DAY')
                self.assertEqual(due, card['reviewDue'])
                self.assertEqual(window, card['businessWindow'])
                self.assertEqual(action, card['nextAction'])

    def test_audit_is_read_only_and_does_not_extend_input_dates(self):
        before = deepcopy(self.inputs)
        with patch('official_library.sqlite3.connect', side_effect=AssertionError('no database')), \
                patch('official_library.build', side_effect=AssertionError('no generated database')), \
                patch('official_library.Path.open', side_effect=AssertionError('no file access')), \
                patch('builtins.open', side_effect=AssertionError('no file access')):
            result = review_audit('2026-11-13')
        self.assertEqual(before, self.inputs)
        self.assertEqual(len(self.inputs[1]['cards']), len(result['cards']))
        self.assertFalse(result['productionWritten'])
        self.assertFalse(result['autoExtendAllowed'])
        self.loader.assert_called_once_with()


if __name__ == '__main__':
    unittest.main()
