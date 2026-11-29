import tempfile
import unittest
from pathlib import Path

from offline.checkerboard import write_checkerboard
from offline.protocol import OfflineSession, Record, parse_encoder_buffer

# Original payloads and hand-derived headers from the local disassembly.
# These fixtures represent encoder buffers, with no capture or vendor bytes.
SINGLE = bytes.fromhex("00 00 00 08 11 22 33 44" + " ff d9 ff ff" * 30)
MULTIPLE = bytes.fromhex(
    "04 00 00 00 01 02 03 04 05 06 07 08"
    " 00 00 00 08 a1 a2 a3 a4" + " ff d9 ff ff" * 27
)


class EncoderBufferTest(unittest.TestCase):
    def test_golden_records(self):
        self.assertEqual(parse_encoder_buffer(b""), ())
        self.assertEqual(
            parse_encoder_buffer(SINGLE), (Record(0x08000000, b"\x11\x22\x33\x44"),)
        )
        self.assertEqual(
            parse_encoder_buffer(MULTIPLE),
            (
                Record(4, bytes(range(1, 9))),
                Record(0x08000000, b"\xa1\xa2\xa3\xa4"),
            ),
        )

    def test_aligned_records_still_require_padding(self):
        record = bytes.fromhex("78 00 00 08") + bytes(124)
        self.assertEqual(
            parse_encoder_buffer(record + bytes.fromhex("ff d9 ff ff" * 32)),
            (Record(0x08000078, bytes(124)),),
        )
        with self.assertRaisesRegex(ValueError, "padding"):
            parse_encoder_buffer(record)

    def test_malformed_buffers(self):
        for name, data in {
            "unaligned": SINGLE[:-1],
            "truncated payload": bytes.fromhex("fc 03 00 08") + bytes(124),
            "missing final": bytes(128),
            "early padding": bytes.fromhex("ff d9 ff ff" * 32),
            "corrupt padding": SINGLE[:-1] + b"\0",
            "trailing buffer": SINGLE + SINGLE,
        }.items():
            with self.subTest(name=name), self.assertRaises(ValueError):
                parse_encoder_buffer(data)

    def test_sessions_keep_interleaved_chunks_separate(self):
        first = OfflineSession(max_bytes=128)
        second = OfflineSession(max_bytes=128)
        first.append(SINGLE[:3])
        second.append(MULTIPLE[:17])
        first.append(SINGLE[3:])
        second.append(MULTIPLE[17:])
        self.assertEqual(first.finish(), parse_encoder_buffer(SINGLE))
        self.assertEqual(second.finish(), parse_encoder_buffer(MULTIPLE))

    def test_failure_and_discard_leave_no_partial_buffer(self):
        session = OfflineSession(max_bytes=128)
        session.append(SINGLE[:3])
        with self.assertRaises(ValueError):
            session.finish()
        session.append(SINGLE)
        with self.assertRaises(ValueError):
            session.append(b"\0")
        self.assertEqual(session.finish(), ())
        session.append(SINGLE[:3])
        session.discard()
        session.append(MULTIPLE)
        self.assertEqual(session.finish(), parse_encoder_buffer(MULTIPLE))

    def test_checkerboard_with_partial_tiles(self):
        white = b"\xff\xff\xff"
        black = b"\x00\x00\x00"
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "checkerboard.ppm"
            write_checkerboard(output, 3, 3, 2)
            self.assertEqual(
                output.read_bytes(),
                b"P6\n3 3\n255\n" + (white * 2 + black) * 2 + black * 2 + white,
            )
