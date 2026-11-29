"""Offline mode-1 reference codec for the observed 32x8 block format.

Requires Pillow. Contains no vendor table bytes, USB I/O, or transport-trailer
generation. Color/controller compatibility is not inferred from offline roundtrips.
"""
from dataclasses import dataclass
from io import BytesIO
from struct import pack, unpack_from

from offline.headers import block_bounds, decode_header
from offline.protocol import LAST_RECORD, PADDING, parse_encoder_buffer


def _segment(marker, payload):
    return b'\xff' + bytes([marker]) + pack('>H', len(payload) + 2) + payload


def _segments(data, marker):
    offset = 0
    while offset < len(data):
        if data[offset:offset + 2] != b'\xff' + bytes([marker]) or offset + 4 > len(data):
            raise ValueError('unexpected table marker')
        length = int.from_bytes(data[offset + 2:offset + 4], 'big')
        if length < 2 or offset + 2 + length > len(data):
            raise ValueError('truncated table segment')
        yield data[offset + 4:offset + 2 + length]
        offset += 2 + length


def _definitions(data, marker):
    result = {}
    for payload in _segments(data, marker):
        while payload:
            size = 65 if marker == 0xdb else 17 + sum(payload[1:17])
            result[payload[0]] = payload[1:size]
            payload = payload[size:]
    return result


@dataclass(frozen=True)
class JpegProfile:
    quantization: bytes
    huffman: bytes

    def __post_init__(self):
        quant_ids = []
        for payload in _segments(self.quantization, 0xdb):
            while payload:
                if len(payload) < 65 or payload[0] >> 4:
                    raise ValueError('expected an 8-bit quantization table')
                quant_ids.append(payload[0] & 15)
                payload = payload[65:]
        huff_ids = []
        for payload in _segments(self.huffman, 0xc4):
            while payload:
                if len(payload) < 17:
                    raise ValueError('truncated Huffman counts')
                size = 17 + sum(payload[1:17])
                if len(payload) < size:
                    raise ValueError('truncated Huffman symbols')
                huff_ids.append(payload[0])
                payload = payload[size:]
        if sorted(quant_ids) != [0, 1] or sorted(huff_ids) != [0, 1, 16, 17]:
            raise ValueError('expected quantization 0/1 and DC/AC Huffman 0/1')

    def tile_header(self):
        sof = _segment(0xc0, b'\x08' + pack('>HH', 8, 32)
                       + b'\x03\x01\x11\x00\x02\x11\x01\x03\x11\x01')
        sos = _segment(0xda, b'\x03\x01\x00\x02\x11\x03\x11\x00\x3f\x00')
        return b'\xff\xd8' + self.quantization + self.huffman + sof + sos

    def same_tables(self, other):
        return (_definitions(self.quantization, 0xdb) == _definitions(other.quantization, 0xdb)
                and _definitions(self.huffman, 0xc4) == _definitions(other.huffman, 0xc4))


def extract_tile_jpeg(jpeg):
    """Extract profile and entropy from an original baseline 32x8 4:4:4 JPEG."""
    if not jpeg.startswith(b'\xff\xd8') or not jpeg.endswith(b'\xff\xd9'):
        raise ValueError('expected complete JPEG')
    offset, quant, huffman, shape = 2, bytearray(), bytearray(), None
    while offset + 4 <= len(jpeg):
        if jpeg[offset] != 255:
            raise ValueError('expected JPEG marker')
        marker = jpeg[offset + 1]
        length = int.from_bytes(jpeg[offset + 2:offset + 4], 'big')
        end = offset + 2 + length
        if length < 2 or end > len(jpeg):
            raise ValueError('truncated JPEG segment')
        payload = jpeg[offset + 4:end]
        if marker == 0xdb:
            quant.extend(jpeg[offset:end])
        elif marker == 0xc4:
            huffman.extend(jpeg[offset:end])
        elif marker == 0xc0:
            shape = payload
        elif marker == 0xda:
            expected_shape = b'\x08' + pack('>HH', 8, 32) + b'\x03\x01\x11\x00\x02\x11\x01\x03\x11\x01'
            if shape != expected_shape or payload != b'\x03\x01\x00\x02\x11\x03\x11\x00\x3f\x00':
                raise ValueError('unsupported JPEG geometry or scan layout')
            return JpegProfile(bytes(quant), bytes(huffman)), jpeg[end:-2]
        elif marker not in (0xe0, 0xfe):
            raise ValueError('unsupported JPEG marker')
        offset = end
    raise ValueError('missing JPEG scan')


def decode_mode1_tile(payload, profile):
    from PIL import Image
    try:
        image = Image.open(BytesIO(profile.tile_header() + payload + b'\xff\xd9')).convert('RGB')
        image.load()
    except OSError as error:
        raise ValueError('invalid mode-1 JPEG tile') from error
    return image


def decode_complete_buffer(data, width, height, profile):
    """Decode only a complete unique-index mode-1 grid; reject unknown flags."""
    from PIL import Image
    block_bounds(0, width, height)
    records = parse_encoder_buffer(data)
    columns, rows = (width + 31) // 32, (height + 7) // 8
    if len(records) != columns * rows:
        raise ValueError('incomplete grid')
    fields = [decode_header(r.header) for r in records]
    if {f.block_index for f in fields} != set(range(columns * rows)):
        raise ValueError('duplicate or missing block index')
    image = Image.new('RGB', (width, height))
    for record, field in zip(records, fields):
        if field.tag != 0xd or field.mode != 1 or field.flag26:
            raise ValueError('unsupported record tag, mode or flag26')
        tile = decode_mode1_tile(record.payload, profile)
        x, y, right, bottom = block_bounds(field.block_index, width, height)
        image.paste(tile.crop((0, 0, right - x, bottom - y)), (x, y))
    return image


def encode_reference_frame(image, *, quality=80, requested_profile=None):
    """Create an original offline encoder buffer and profile; no device transport.

    Supports whole aligned RGB images, mode1 only, and rejects blocks requiring
    an unvalidated raw fallback. With requested_profile, its exact quantization
    tables replace the quality preset; its Huffman definitions must also match
    the generated standard tables. This is not a hardware-approved encoder.
    """
    from PIL import Image
    image = image.convert('RGB')
    width, height = image.size
    block_bounds(0, width, height)
    if width % 32 or height % 8 or not 1 <= quality <= 95:
        raise ValueError('aligned 32x8 geometry and quality 1..95 required')
    columns, rows = width // 32, height // 8
    quantization = None
    if requested_profile is not None:
        # Pillow exposes natural coefficient order here. Passing the on-wire
        # zigzag bytes directly to qtables would silently permute coefficients.
        with Image.open(BytesIO(requested_profile.tile_header() + b'\xff\xd9')) as metadata:
            quantization = metadata.quantization
    output, profile, last_offset, cache = bytearray(), None, None, {}
    for x in range(columns):
        for y in range(rows):
            tile = image.crop((x * 32, y * 8, (x + 1) * 32, (y + 1) * 8))
            key = tile.tobytes()
            if key not in cache:
                jpeg = BytesIO()
                options = {'subsampling': 0, 'optimize': False, 'progressive': False}
                if quantization is None:
                    options['quality'] = quality
                else:
                    options['qtables'] = quantization
                tile.save(jpeg, format='JPEG', **options)
                cache[key] = extract_tile_jpeg(jpeg.getvalue())
            tile_profile, scan = cache[key]
            if requested_profile is not None and not requested_profile.same_tables(tile_profile):
                raise ValueError('requested table definitions cannot be reproduced')
            if profile is None:
                profile = tile_profile
            elif profile != tile_profile:
                raise ValueError('inconsistent tile profiles')
            payload_size = max(4, (len(scan) + 3) & ~3)
            if payload_size > 768:
                raise ValueError('raw fallback required but not validated')
            header = 0xd0000001 | ((y * columns + x) << 10) | (payload_size - 4)
            last_offset = len(output)
            output.extend(pack('<I', header) + scan + bytes(payload_size - len(scan)))
    header = unpack_from('<I', output, last_offset)[0] | LAST_RECORD
    output[last_offset:last_offset + 4] = pack('<I', header)
    output.extend(PADDING * ((128 - len(output) % 128) // 4))
    return bytes(output), profile
