import unittest

from offline.headers import block_bounds, decode_header


class HeaderFieldsTest(unittest.TestCase):
    def test_fields_are_independent_including_flag26(self):
        word = (0xa << 28) | (1 << 27) | (1 << 26) | (0xabcd << 10) | 16 | 2
        fields = decode_header(word)
        self.assertEqual(fields.tag, 10)
        self.assertEqual(fields.block_index, 0xabcd)
        self.assertTrue(fields.flag26)
        self.assertTrue(fields.final)
        self.assertEqual(fields.mode, 2)
        self.assertEqual(fields.payload_size, 20)
        without_flags = decode_header(word & ~0x0c000000)
        self.assertEqual(without_flags.block_index, fields.block_index)
        self.assertFalse(without_flags.flag26)
        self.assertFalse(without_flags.final)

    def test_header_bounds_and_length_extremes(self):
        self.assertEqual(decode_header(0).payload_size, 4)
        self.assertEqual(decode_header(0xffffffff).payload_size, 1024)
        for word in (-1, 1 << 32, 1.5):
            with self.assertRaises(ValueError):
                decode_header(word)

    def test_default_grid_and_clipped_edges(self):
        self.assertEqual(block_bounds(0, 1920, 1080), (0, 0, 32, 8))
        self.assertEqual(block_bounds(60, 1920, 1080), (0, 8, 32, 16))
        self.assertEqual(block_bounds(8099, 1920, 1080), (1888, 1072, 1920, 1080))
        self.assertEqual(block_bounds(3, 33, 9), (32, 8, 33, 9))

    def test_invalid_grid_or_index_is_rejected(self):
        for args in ((-1, 1920, 1080), (8100, 1920, 1080), (0, 0, 1080),
                     (0, 1920, -1), (0, 1 << 20, 1 << 20)):
            with self.subTest(args=args), self.assertRaises(ValueError):
                block_bounds(*args)


if __name__ == '__main__':
    unittest.main()
