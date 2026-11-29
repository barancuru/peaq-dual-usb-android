import copy
import unittest

from offline.control_trace import compare_control_captures


def control(site, request, payload='11223344', result=4):
    return {'kind': 'control', 'type': 0x41, 'request': request, 'value': 0,
            'index': 0, 'length': 4, 'result': result, 'site': site, 'hex': payload}


def capture(records):
    return {'mode': 'control', 'pending': 0, 'records': records}


class ControlTraceTest(unittest.TestCase):
    def test_cross_path_interleaving_is_distinguished_from_path_order(self):
        a, b = control('direct', 0x81), control('wrapper', 0x83)
        first, second = capture([a, b]), capture([b, a])
        report = compare_control_captures(first, second)
        self.assertTrue(report['same_control_multiset'])
        self.assertTrue(report['same_per_site_control_order'])
        self.assertFalse(report['same_global_control_order'])
        a2 = control('direct', 0x82)
        report = compare_control_captures(capture([a, a2]), capture([a2, a]))
        self.assertFalse(report['same_per_site_control_order'])

    def test_payload_and_return_value_changes_are_material(self):
        first = capture([control('wrapper', 0x81)])
        for change in ({'hex': 'aabbccdd'}, {'result': -1}, {'value': 1}):
            second = copy.deepcopy(first)
            second['records'][0].update(change)
            self.assertFalse(compare_control_captures(first, second)['same_control_multiset'])

    def test_bulk_failures_short_writes_and_bytes_remain_visible(self):
        bulk = lambda result: {'kind': 'bulk', 'length': 4, 'result': result}
        report = compare_control_captures(capture([bulk(-1), bulk(2), bulk(4)]), capture([]))
        self.assertEqual(report['first']['failed_bulk_calls'], 1)
        self.assertEqual(report['first']['short_bulk_calls'], 1)
        self.assertEqual(report['first']['successful_bulk_bytes'], 6)

    def test_incomplete_or_content_captures_are_rejected(self):
        for invalid in (
            {'mode': 'control', 'pending': 1, 'records': []},
            {'mode': 'test-image', 'pending': 0, 'records': []},
            capture([{'kind': 'bulk', 'length': 4, 'result': 4, 'hex': '11223344'}]),
        ):
            with self.assertRaises(ValueError):
                compare_control_captures(invalid, capture([]))


if __name__ == '__main__':
    unittest.main()
