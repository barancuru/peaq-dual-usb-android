import unittest

from offline.control import (
    QuantizationTable, decode_quantization_payload, decode_resolution, decode_status_prefix,
)


def segment(identifier, values):
    return b'\xff\xdb\x00\x43' + bytes([identifier]) + bytes(values)


class ControlPayloadTest(unittest.TestCase):
    def test_resolution_endianness_and_reset(self):
        self.assertEqual(decode_resolution(b'\x34\x12\x78\x56'), (0x1234, 0x5678))
        self.assertEqual(decode_resolution(bytes(4)), (0, 0))
        for invalid in (b'', bytes(3), bytes(5)):
            with self.assertRaises(ValueError):
                decode_resolution(invalid)

    def test_table_order_and_identifiers_are_preserved(self):
        # Entirely synthetic coefficients, not captured vendor tables.
        first, second = tuple(range(1, 65)), tuple(range(65, 129))
        payload = segment(3, first) + segment(1, second)
        self.assertEqual(decode_quantization_payload(payload), (
            QuantizationTable(3, first), QuantizationTable(1, second),
        ))

    def test_malformed_table_payloads_are_rejected(self):
        valid = segment(0, range(64)) + segment(1, range(64))
        bad_marker = b'\x00' + valid[1:]
        bad_length = valid[:3] + b'\x42' + valid[4:]
        unsupported_precision = valid[:4] + b'\x10' + valid[5:]
        bad_second_marker = valid[:69] + b'\x00' + valid[70:]
        for invalid in (valid[:-1], valid + b'\0', bad_marker, bad_length,
                        unsupported_precision, bad_second_marker):
            with self.subTest(payload=invalid[:5]), self.assertRaises(ValueError):
                decode_quantization_payload(invalid)

    def test_status_uses_only_returned_prefix(self):
        self.assertEqual(decode_status_prefix(b'\x07'), 7)
        self.assertEqual(decode_status_prefix(b'\x07\xaa'), 7)
        for invalid in (b'', bytes(3)):
            with self.assertRaises(ValueError):
                decode_status_prefix(invalid)


if __name__ == '__main__':
    unittest.main()
