"""Observed default encoder header fields; no pixel decoder or USB writer."""
from dataclasses import dataclass


@dataclass(frozen=True)
class HeaderFields:
    tag: int
    block_index: int
    flag26: bool
    final: bool
    mode: int
    payload_size: int


def decode_header(word: int) -> HeaderFields:
    if not isinstance(word, int) or not 0 <= word <= 0xffffffff:
        raise ValueError('header must be a uint32')
    return HeaderFields(
        tag=word >> 28,
        block_index=(word >> 10) & 0xffff,
        flag26=bool(word & 0x04000000),
        final=bool(word & 0x08000000),
        mode=word & 3,
        payload_size=(word & 0x3fc) + 4,
    )


def block_bounds(index: int, width: int, height: int) -> tuple[int, int, int, int]:
    """Default-path 32x8 block grid; return a clipped source-space rectangle.

    Projection scaling/letterboxing is separate. These are encoder-grid bounds,
    not coordinates in an Android activity or evidence of decoded pixel content.
    """
    if width <= 0 or height <= 0:
        raise ValueError('positive encoder dimensions are required')
    columns, rows = (width + 31) // 32, (height + 7) // 8
    if columns * rows > 65536:
        raise ValueError('grid exceeds the observed 16-bit index field')
    if not 0 <= index < columns * rows:
        raise ValueError('block index outside grid')
    x, y = (index % columns) * 32, (index // columns) * 8
    return x, y, min(x + 32, width), min(y + 8, height)
