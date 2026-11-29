import unittest

from offline.protocol import Record
from offline.transport import join_complete_bulk_records, parse_candidate_write

# Original synthetic record, independent of live payloads.
ENCODER = bytes.fromhex('00000008aabbccdd' + 'ffd9ffff' * 30)


class CandidateWriteTest(unittest.TestCase):
    def test_opaque_trailing_byte_is_preserved(self):
        for trailing in (0, 9, 255):
            parsed = parse_candidate_write(ENCODER + bytes([trailing]))
            self.assertEqual(parsed.encoder_size, 128)
            self.assertEqual(parsed.trailing_byte, trailing)
            self.assertEqual(parsed.records, (Record(0x08000000, b'\xaa\xbb\xcc\xdd'),))

    def test_boundaries_and_padding_are_required(self):
        for invalid in (b'', b'\0', ENCODER, ENCODER + b'\0\0',
                        ENCODER + ENCODER + b'\0', b'\0' + ENCODER):
            with self.subTest(size=len(invalid)), self.assertRaises(ValueError):
                parse_candidate_write(invalid)

    def test_observed_chunks_join_without_interpreting_usb_packet_sizes(self):
        data = ENCODER + b'\x09'
        rows = [dict(kind='bulk', direction='out', endpoint=1, result=len(part),
                     length=len(part), hex=part.hex()) for part in (data[:17], data[17:])]
        self.assertEqual(join_complete_bulk_records(rows), data)
        self.assertEqual(parse_candidate_write(join_complete_bulk_records(rows)).trailing_byte, 9)

    def test_failed_short_wrong_source_and_truncated_payload_are_rejected(self):
        base = dict(kind='bulk', direction='out', endpoint=1, result=4, length=4, hex='00000000')
        for changes in ({'result': -1}, {'result': 2}, {'result': 0},
                        {'direction': 'in'}, {'endpoint': 2}, {'hex': '0000'}):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                join_complete_bulk_records([base | changes])
        with self.assertRaises(ValueError):
            join_complete_bulk_records([])


if __name__ == '__main__':
    unittest.main()
