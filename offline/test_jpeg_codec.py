from io import BytesIO
import unittest

try:
    from PIL import Image, ImageChops, ImageStat
except ImportError:
    Image = None

from offline.jpeg_codec import (
    JpegProfile, decode_complete_buffer, encode_reference_frame, extract_tile_jpeg,
)
from offline.protocol import Record, PADDING, parse_encoder_buffer


def serialize(records):
    from struct import pack
    data = b''.join(pack('<I', r.header) + r.payload for r in records)
    return data + PADDING * ((128 - len(data) % 128) // 4)


@unittest.skipIf(Image is None, 'optional Pillow image codec dependency not installed')
class Mode1CodecTest(unittest.TestCase):
    def setUp(self):
        self.original = Image.new('RGB', (64, 16), 'black')
        self.original.paste('white', (0, 0, 32, 8))
        self.data, self.profile = encode_reference_frame(self.original)

    def test_original_monochrome_roundtrip_and_column_major_indices(self):
        result = decode_complete_buffer(self.data, 64, 16, self.profile)
        self.assertEqual(result.tobytes(), self.original.tobytes())
        self.assertEqual([(r.header >> 10) & 0xffff for r in parse_encoder_buffer(self.data)], [0, 2, 1, 3])

    def test_original_color_roundtrip_is_offline_only(self):
        image = Image.new('RGB', (32, 8), (200, 40, 80))
        data, profile = encode_reference_frame(image)
        decoded = decode_complete_buffer(data, 32, 8, profile)
        self.assertLessEqual(max(ImageStat.Stat(ImageChops.difference(image, decoded)).mean), 3)

    def test_explicit_profile_overrides_default_quality_without_double_scaling(self):
        _, requested = encode_reference_frame(self.original, quality=37)
        data, actual = encode_reference_frame(self.original, requested_profile=requested)
        self.assertTrue(actual.same_tables(requested))
        self.assertFalse(actual.same_tables(self.profile))
        self.assertEqual(decode_complete_buffer(data, 64, 16, requested).tobytes(), self.original.tobytes())

    def test_unknown_flag_mode_and_tag_are_rejected(self):
        records = list(parse_encoder_buffer(self.data))
        for bits, mask in ((0x04000000, 0), (2, 3), (0xb0000000, 0xf0000000)):
            bad = records.copy()
            bad[0] = Record((bad[0].header & ~mask) | bits, bad[0].payload)
            with self.assertRaisesRegex(ValueError, 'unsupported'):
                decode_complete_buffer(serialize(bad), 64, 16, self.profile)

    def test_duplicate_or_incomplete_grid_is_rejected(self):
        with self.assertRaisesRegex(ValueError, 'incomplete grid'):
            decode_complete_buffer(self.data, 96, 16, self.profile)
        records = list(parse_encoder_buffer(self.data))
        records[0] = Record((records[0].header & ~0x03fffc00) | (2 << 10), records[0].payload)
        with self.assertRaisesRegex(ValueError, 'duplicate'):
            decode_complete_buffer(serialize(records), 64, 16, self.profile)

    def test_malformed_profile_or_jpeg_is_rejected(self):
        for jpeg in (b'', b'\xff\xd8\xff\xd9', b'\xff\xd8\xff\xdb\x00\x01\xff\xd9'):
            with self.assertRaises(ValueError):
                extract_tile_jpeg(jpeg)
        with self.assertRaises(ValueError):
            JpegProfile(self.profile.quantization[:-1], self.profile.huffman)
        with self.assertRaises(ValueError):
            JpegProfile(self.profile.quantization, b'')

    def test_unaligned_geometry_and_quality_are_rejected(self):
        for size, quality in (((33, 8), 80), ((32, 9), 80), ((32, 8), 0), ((32, 8), 96)):
            with self.assertRaises(ValueError):
                encode_reference_frame(Image.new('RGB', size), quality=quality)


if __name__ == '__main__':
    unittest.main()
