# Third-party notices

## Independent JPEG Group (libjpeg), forward integer DCT

`TileEncoder.fdctIslow` (`tools/pattern-sender/src/tr/curu/peaqsender/TileEncoder.java`) and `fdct()` in `tools/gpu/tile_encode.comp` are translations of the "slow-but-accurate" integer forward DCT in libjpeg's `jfdctint.c` (Loeffler, Ligtenberg and Moschytz algorithm, `CONST_BITS` 13, `PASS1_BITS` 2) into Java and GLSL. The fixed-point constants and the two-pass structure follow that file. The code was rewritten for 32×8 tiles, ABGR input and a single compute-shader thread per tile; no libjpeg source file is included in this repository.

This software is based in part on the work of the Independent JPEG Group.

libjpeg is Copyright (C) 1991-2016, Thomas G. Lane, Guido Vollbeding, and distributed under the IJG license (the "Legal issues" section of the libjpeg README): <https://ijg.org/>. That license permits use, copying, modification and distribution, requires this acknowledgement when the software is distributed, and states that the IJG software is provided "as is" without warranty.

The other baseline JPEG elements used here (colour conversion, quantisation, Huffman coding, marker stuffing) follow ITU-T T.81 / ISO/IEC 10918-1.
