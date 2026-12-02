# Third-party notices

## Independent JPEG Group (libjpeg), forward integer DCT

`TileEncoder.fdctIslow` (`tools/pattern-sender/src/tr/curu/peaqsender/TileEncoder.java`) and `fdct()` in `tools/gpu/tile_encode.comp` are translations of the "slow-but-accurate" integer forward DCT in libjpeg's `jfdctint.c` (Loeffler, Ligtenberg and Moschytz algorithm, `CONST_BITS` 13, `PASS1_BITS` 2) into Java and GLSL. The fixed-point constants and the two-pass structure follow that file. The code was rewritten for 32×8 tiles, ABGR input and a single compute-shader thread per tile; no libjpeg source file is included in this repository.

This software is based in part on the work of the Independent JPEG Group.

libjpeg is Copyright (C) 1991-2016, Thomas G. Lane, Guido Vollbeding, and distributed under the IJG license (the "Legal issues" section of the libjpeg README): <https://ijg.org/>. That license permits use, copying, modification and distribution, requires this acknowledgement when the software is distributed, and states that the IJG software is provided "as is" without warranty.

The other baseline JPEG elements used here (colour conversion, quantisation, Huffman coding, marker stuffing) follow ITU-T T.81 / ISO/IEC 10918-1.

## Shizuku API

`tools/pattern-sender/libs/shizuku-{api,provider,aidl,shared}-13.1.5.jar` are the `classes.jar` files of the `dev.rikka.shizuku` 13.1.5 artifacts from Maven Central (<https://github.com/RikkaApps/Shizuku-API>), linked into the display driver app to start the shell helper through Shizuku.

MIT License, Copyright (c) 2021 RikkaW. Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions: The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software. THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
