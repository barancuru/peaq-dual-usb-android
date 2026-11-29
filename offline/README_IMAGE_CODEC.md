# Offline image codec

`jpeg_codec.py` decodes the observed mode-1 32×8 blocks and assembles a complete unique-index grid. It also builds original reference encoder buffers without USB access. Pillow is optional for the other offline tools; install `requirements-image.txt` into a private virtual environment outside the checkout to run the image codec and its tests.

```sh
python -m unittest discover -s offline -p 'test_*.py'
```

The image codec requires two caller-supplied quantization definitions and four DC/AC Huffman definitions, represented as complete DQT/DHT marker segments in `JpegProfile`. It embeds no extracted vendor arrays. The private analysis constructed the profile from allowlisted control bytes and verified ELF data, then independently checked its result against this module. All raw captures, extracted arrays, images and local profile files remain outside Git.

```python
from offline.jpeg_codec import JpegProfile, decode_complete_buffer, encode_reference_frame

profile = JpegProfile(quantization_segments, huffman_segments)
decoded = decode_complete_buffer(encoder_buffer, width, height, profile)
reference_buffer, actual_profile = encode_reference_frame(original_image, requested_profile=profile)
assert actual_profile.same_tables(profile)
```

The encoder supports aligned RGB source sizes (multiples of32×8), mode1 only, and rejects blocks that would require an unvalidated raw fallback. With an explicit profile, exact quantization tables replace the quality preset, and the generated Huffman definitions must match. The default quality80 preset alone is not equivalent to the observed vendor tables. Pillow's natural coefficient ordering is used for `qtables`; passing wire-order zigzag bytes directly would permute the coefficients.

The output is an aligned encoder buffer with terminal-record flag and padding. It has NO transport trailer. `transport.parse_candidate_write` separately retains an observed opaque extra byte; that byte is not a fixed terminator and no hardware send path is implemented here.

The complete decoder rejects unknown tag/mode/flag26, missing or duplicate block indices, malformed tables and malformed encoder framing. It does not silently fill an incomplete incremental grid. JPEG rounding/padding bytes need not equal the vendor output when decoded pixels are equivalent.

Validation so far: all captured black and white-region tiles decode with no errors; full black is exactly RGBzero, and the region appears at the expected scaled/letterboxed location. A full-HD original aligned monochrome reference image survives encode/decode exactly with the observed table definitions. One controlled primary-color capture also decodes all8,100 tiles; red/green/blue band centers differ by at most one channel level from the original primaries and the operator confirmed their physical appearance. Original-color roundtrips are tested offline. There is no claim of general raw-mode, rotation, incremental-state or independent hardware-driver acceptance.
