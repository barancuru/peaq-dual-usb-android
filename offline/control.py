"""Offline decoders for observed display setup payload shapes; performs no USB I/O."""
from dataclasses import dataclass
from struct import Struct

RESOLUTION = Struct('<HH')
SEGMENT_SIZE = 69


@dataclass(frozen=True)
class QuantizationTable:
    identifier: int
    coefficients: tuple[int, ...]


def decode_resolution(payload: bytes) -> tuple[int, int]:
    """Decode two uint16 dimensions. (0, 0) is preserved as an observed reset value."""
    if len(payload) != RESOLUTION.size:
        raise ValueError('resolution payload must contain exactly four bytes')
    return RESOLUTION.unpack(payload)


def decode_quantization_payload(payload: bytes) -> tuple[QuantizationTable, ...]:
    """Decode the observed 138-byte pair of 8-bit DQT-shaped segments.

    Identifier nibbles and coefficient order are preserved, with no inference
    about color channels, controller selectors, or encoder quality settings.
    """
    if len(payload) != 2 * SEGMENT_SIZE:
        raise ValueError('table payload must contain exactly 138 bytes')
    tables = []
    for offset in (0, SEGMENT_SIZE):
        segment = payload[offset:offset + SEGMENT_SIZE]
        if segment[:2] != b'\xff\xdb':
            raise ValueError('unexpected quantization segment marker')
        if int.from_bytes(segment[2:4], 'big') != 67:
            raise ValueError('unexpected quantization segment length')
        info = segment[4]
        if info >> 4:
            raise ValueError('only the observed 8-bit coefficient shape is supported')
        tables.append(QuantizationTable(info & 15, tuple(segment[5:])))
    return tuple(tables)


def decode_status_prefix(payload: bytes) -> int:
    """Read the available first status byte; never invent a missing second byte."""
    if not 1 <= len(payload) <= 2:
        raise ValueError('status prefix must contain one or two returned bytes')
    return payload[0]
