"""Parse buffers returned by the statically inspected ARM64 get_bitstream."""
from dataclasses import dataclass
from struct import Struct

WORD = Struct("<I")
ALIGNMENT = 128
LAST_RECORD = 0x08000000
PADDING = WORD.pack(0xFFFFD9FF)


@dataclass(frozen=True)
class Record:
    header: int
    payload: bytes


def parse_encoder_buffer(data: bytes) -> tuple[Record, ...]:
    """Parse one complete encoder output. An empty output denotes no records."""
    if len(data) % ALIGNMENT:
        raise ValueError("encoder buffer length must be a multiple of 128")
    records = []
    offset = 0
    while offset < len(data):
        header = WORD.unpack_from(data, offset)[0]
        if header == 0xFFFFD9FF:
            raise ValueError("padding before the final record")
        start = offset + WORD.size
        offset = start + (header & 0x3FC) + WORD.size
        if offset > len(data):
            raise ValueError("truncated record")
        records.append(Record(header, data[start:offset]))
        if header & LAST_RECORD:
            padding_size = ALIGNMENT - offset % ALIGNMENT
            if data[offset:] != PADDING * (padding_size // WORD.size):
                raise ValueError("invalid padding or trailing encoder data")
            return tuple(records)
    if records:
        raise ValueError("missing final record")
    return ()


class OfflineSession:
    """Accumulate a single buffer per caller-owned session with explicit boundaries."""

    def __init__(self, *, max_bytes: int):
        if max_bytes < ALIGNMENT:
            raise ValueError("max_bytes must accommodate at least one aligned buffer")
        self._max_bytes = max_bytes
        self._buffer = bytearray()

    def append(self, chunk: bytes) -> None:
        if len(self._buffer) + len(chunk) > self._max_bytes:
            self.discard()
            raise ValueError("encoder buffer exceeds session limit")
        self._buffer.extend(chunk)

    def finish(self) -> tuple[Record, ...]:
        data = bytes(self._buffer)
        self.discard()
        return parse_encoder_buffer(data)

    def discard(self) -> None:
        self._buffer.clear()
