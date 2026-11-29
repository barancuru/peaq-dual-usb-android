"""tile_encode.comp'u masaüstü GLES'te (Mesa llvmpipe) çalıştırıp Java TileEncoder ile karo karo bayt karşılaştırır.

Kullanım: python3 -I verify_tile_encode.py <tablolar-klasörü> <java-sınıf-klasörü>
Java sınıfları: TileEncoder, JpegProfiles, DumpScans (tools/pattern-sender). Kareler sentetik; üretici verisi yazılmaz.
"""
import ctypes as C, os, random, struct, subprocess, sys, tempfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gles

W, H = 1920, 1080
COLS, ROWS = W // 32, H // 8
TILES = COLS * ROWS
SAME, OVERFLOW = 0xFFFFFFFE, 0xFFFFFFFF
gl = gles.gl


def huff_tables(dht):
    """TileEncoder kurucusunun aynısı: 4 tablo, code<<8|length."""
    out = [0] * 1024
    o = 0
    while o < len(dht):
        assert dht[o] == 0xFF and dht[o + 1] == 0xC4
        end = o + 2 + (dht[o + 2] << 8 | dht[o + 3]); o += 4
        while o < end:
            sel = dht[o]; o += 1
            table = {0: 0, 1: 1, 16: 2, 17: 3}[sel]
            counts = dht[o:o + 16]; o += 16
            code = 0
            for size in range(1, 17):
                for _ in range(counts[size - 1]):
                    out[table * 256 + dht[o]] = code << 8 | size; o += 1; code += 1
                code <<= 1
    return out


ZIG = [0,1,8,16,9,2,3,10,17,24,32,25,18,11,4,5,12,19,26,33,40,48,41,34,27,20,13,6,7,14,21,28,
       35,42,49,56,57,50,43,36,29,22,15,23,30,37,44,51,58,59,52,45,38,31,39,46,53,60,61,54,47,55,62,63]


def natural(dqt):
    """İki DQT segmenti (zigzag) → 128 değer, doğal sıra (luma, chroma)."""
    out = [0] * 128
    for table in range(2):
        for i in range(64):
            out[table * 64 + ZIG[i]] = dqt[table * 69 + 5 + i]
    return out


def program(src):
    gl.glCreateShader.restype = C.c_uint
    sh = gl.glCreateShader(0x91B9)
    s = C.c_char_p(src.encode())
    gl.glShaderSource(sh, 1, C.byref(s), None)
    gl.glCompileShader(sh)
    ok = C.c_int(); gl.glGetShaderiv(sh, 0x8B81, C.byref(ok))
    if not ok.value:
        log = C.create_string_buffer(8192); gl.glGetShaderInfoLog(sh, 8192, None, log)
        raise SystemExit("derleme: " + log.value.decode())
    gl.glCreateProgram.restype = C.c_uint
    p = gl.glCreateProgram(); gl.glAttachShader(p, sh); gl.glLinkProgram(p)
    gl.glGetProgramiv(p, 0x8B82, C.byref(ok))
    if not ok.value:
        log = C.create_string_buffer(8192); gl.glGetProgramInfoLog(p, 8192, None, log)
        raise SystemExit("bağlama: " + log.value.decode())
    return p


def ssbo(binding, data_or_size):
    b = C.c_uint(); gl.glGenBuffers(1, C.byref(b)); gl.glBindBuffer(0x90D2, b)
    if isinstance(data_or_size, int):
        gl.glBufferData(0x90D2, C.c_ssize_t(data_or_size), None, 0x88E8)
    else:
        gl.glBufferData(0x90D2, C.c_ssize_t(len(data_or_size)), data_or_size, 0x88E8)
    gl.glBindBufferBase(0x90D2, binding, b)
    return b


def read(buf, n):
    gl.glBindBuffer(0x90D2, buf)
    gl.glMapBufferRange.restype = C.c_void_p
    p = gl.glMapBufferRange(0x90D2, C.c_ssize_t(0), C.c_ssize_t(n), 1)
    data = C.string_at(p, n); gl.glUnmapBuffer(0x90D2)
    return data


def java_scans(tables_dir, classes, frame, coarse=False):
    with tempfile.TemporaryDirectory() as d:
        fin, fout = os.path.join(d, "f.bin"), os.path.join(d, "s.bin")
        open(fin, "wb").write(frame)
        java = os.path.expanduser("~/.local/share/rea/motor/jdk/bin/java")
        subprocess.run([java, "-cp", classes, "tr.curu.peaqsender.DumpScans", tables_dir, fin, fout] + (["coarse"] if coarse else []),
                       check=True, capture_output=True)
        raw = open(fout, "rb").read()
    scans, at = [], 0
    for _ in range(TILES):
        n = struct.unpack(">i", raw[at:at + 4])[0]; scans.append(raw[at + 4:at + 4 + n]); at += 4 + n
    return scans


def sharp(frame, t):
    """TileEncoder.sharp (0.70 kuralı): tek satırlar, komşu parlaklık farkı >= 48, 6 kenarda keskin."""
    tx, ty = t % COLS, t // COLS
    edges = 0
    for row in range(1, 8, 2):
        o = ((ty * 8 + row) * W + tx * 32) * 4
        last = -1
        for i in range(32):
            p = struct.unpack_from("<I", frame, o + i * 4)[0]
            luma = ((p & 255) + 2 * ((p >> 8) & 255) + ((p >> 16) & 255)) >> 2
            if last >= 0 and abs(luma - last) >= 48:
                edges += 1
                if edges >= 6: return True
            last = luma
    return False


def frames():
    rnd = random.Random(5)
    px = [0] * (W * H)
    for y in range(H):
        for x in range(W):
            zone = (x // 480) + 4 * (y // 540)
            if zone in (0, 5):   r, g, b = 40, 90, 200                                  # düz renk
            elif zone in (1, 6): r, g, b = x & 255, y & 255, (x + y) & 255               # gradyan
            elif zone in (2, 7): v = 255 if ((x // 3) ^ (y // 5)) & 1 else 0; r = g = b = v  # yazı/keskin kenar
            else:                r, g, b = rnd.randrange(256), rnd.randrange(256), rnd.randrange(256)  # gürültü
            px[y * W + x] = 0xFF000000 | b << 16 | g << 8 | r
    yield bytes(struct.pack("<%dI" % len(px), *px)), True
    for y in range(300, 340):
        for x in range(900, 1000):
            px[y * W + x] ^= 0x00FFFFFF
    yield bytes(struct.pack("<%dI" % len(px), *px)), False


def main():
    tables_dir, classes = sys.argv[1], sys.argv[2]
    print(gles.init())
    src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "tile_encode.comp")).read()
    prog = program(src); gl.glUseProgram(prog)
    dht = open(os.path.join(tables_dir, "video-huffman.bin"), "rb").read()
    legacy = open(os.path.join(tables_dir, "video-tables.bin"), "rb").read()
    tables = struct.pack("<256i", *([4] * 128 + natural(legacy))) + struct.pack("<1024I", *huff_tables(dht))  # ince 4, kaba üretici
    pix = ssbo(0, W * H * 4); ssbo(1, W * H * 4); ssbo(2, tables)
    scan = ssbo(3, TILES * 768); sizes = ssbo(4, TILES * 4); coarse = ssbo(5, TILES * 4)
    gl.glUniform1i(gl.glGetUniformLocation(prog, b"width"), W)
    runs = list(frames())
    runs.append((runs[0][0], True, True))       # aynı kare, tüm karolar kaba tablo
    runs.append((runs[0][0], False, 2))         # 0.71: aynı kare, değişmemiş karolar da zorla (bit 1) ince kodlanır
    for n, item in enumerate(runs):
        frame, force = item[0], item[1]
        ctl = (1 if item[2] is True else item[2]) if len(item) > 2 else 0
        use_coarse = ctl == 1
        gl.glBindBuffer(0x90D2, coarse); gl.glBufferSubData(0x90D2, C.c_ssize_t(0), C.c_ssize_t(TILES * 4), struct.pack("<%dI" % TILES, *([ctl] * TILES)))
        gl.glBindBuffer(0x90D2, pix); gl.glBufferSubData(0x90D2, C.c_ssize_t(0), C.c_ssize_t(len(frame)), frame)
        gl.glUniform1i(gl.glGetUniformLocation(prog, b"force"), 1 if force else 0)
        gl.glDispatchCompute((TILES + 63) // 64, 1, 1); gl.glMemoryBarrier(0xFFFFFFFF); gl.glFinish()
        sz = struct.unpack("<%dI" % TILES, read(sizes, TILES * 4)); words = read(scan, TILES * 768)
        ref = java_scans(tables_dir, classes, frame, use_coarse)
        same = over = diff = ok = 0
        for t in range(TILES):
            if sz[t] == SAME: same += 1; continue
            if sz[t] == OVERFLOW: over += 1; continue
            got = words[t * 768:t * 768 + sz[t]]
            got += b"\0" * ((-len(got)) % 4 if len(got) else 4)
            if got == ref[t]: ok += 1
            else:
                diff += 1
                if diff <= 3: print("FARK karo", t, "gpu", got[:24].hex(), "java", ref[t][:24].hex())
        print(f"kare {n}: eşit {ok}, farklı {diff}, değişmedi {same}, sınır aşımı {over}")
        assert diff == 0
    # 0.77: sıcak karolar (bit 2), tabloyu shader keskinliğe göre seçer ve denetimi geri yazar
    frame = runs[0][0]
    gl.glBindBuffer(0x90D2, coarse); gl.glBufferSubData(0x90D2, C.c_ssize_t(0), C.c_ssize_t(TILES * 4), struct.pack("<%dI" % TILES, *([4] * TILES)))
    gl.glBindBuffer(0x90D2, pix); gl.glBufferSubData(0x90D2, C.c_ssize_t(0), C.c_ssize_t(len(frame)), frame)
    gl.glUniform1i(gl.glGetUniformLocation(prog, b"force"), 1)
    gl.glDispatchCompute((TILES + 63) // 64, 1, 1); gl.glMemoryBarrier(0xFFFFFFFF); gl.glFinish()
    sz = struct.unpack("<%dI" % TILES, read(sizes, TILES * 4)); words = read(scan, TILES * 768)
    ctl = struct.unpack("<%dI" % TILES, read(coarse, TILES * 4))
    fine, rough = java_scans(tables_dir, classes, frame, False), java_scans(tables_dir, classes, frame, True)
    picked_coarse = wrong = diff = 0
    for t in range(TILES):
        want = 0 if sharp(frame, t) else 1
        if ctl[t] & 1 != want or ctl[t] & ~1 != 4: wrong += 1; continue
        picked_coarse += want
        if sz[t] in (SAME, OVERFLOW): continue
        got = words[t * 768:t * 768 + sz[t]]; got += b"\0" * ((-len(got)) % 4 if len(got) else 4)
        if got != (rough if want else fine)[t]: diff += 1
    print(f"sıcak karolar: kaba seçilen {picked_coarse}, ince {TILES - picked_coarse}, yanlış seçim {wrong}, bayt farkı {diff}")
    assert wrong == 0 and diff == 0 and 0 < picked_coarse < TILES
    print("PASS: GPU tile_encode.comp == Java TileEncoder (llvmpipe), GPU table choice == TileEncoder.sharp")


if __name__ == "__main__":
    main()
