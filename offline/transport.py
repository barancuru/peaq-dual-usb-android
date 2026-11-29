"""Experimental offline boundary check for one caller-delimited native write.

This does not discover frame boundaries or decode pixels. The extra byte's
meaning is unknown; it is retained, never assumed constant or discarded silently.
"""
from dataclasses import dataclass

from offline.protocol import ALIGNMENT, Record, parse_encoder_buffer


@dataclass(frozen=True)
class CandidateWrite:
    records: tuple[Record, ...]
    encoder_size: int
    trailing_byte: int


def parse_candidate_write(data: bytes) -> CandidateWrite:
    """Require one aligned encoder buffer followed by exactly one opaque byte."""
    if len(data) < ALIGNMENT + 1 or (len(data) - 1) % ALIGNMENT:
        raise ValueError('candidate write must be an aligned encoder buffer plus one byte')
    records = parse_encoder_buffer(data[:-1])
    return CandidateWrite(records, len(data) - 1, data[-1])


def join_complete_bulk_records(rows) -> bytes:
    """Join reviewed positive OUT submissions; reject partial/failed observations.

    The caller must establish that these records belong to one native write.
    Consecutive records alone do not prove a native write or complete frame.
    """
    output = bytearray()
    for row in rows:
        if row['kind'] != 'bulk' or row['direction'] != 'out' or row['endpoint'] != 1:
            raise ValueError('unexpected transfer source')
        if row['result'] <= 0 or row['result'] != row['length']:
            raise ValueError('failed, empty, or short submission')
        payload = bytes.fromhex(row['hex'])
        if len(payload) != row['result']:
            raise ValueError('missing or truncated submitted bytes')
        output.extend(payload)
    if not output:
        raise ValueError('no submitted bytes')
    return bytes(output)
