"""Converte PNG RGB 8 bits em PNG RGBA 8 bits (alfa 255, 32 bits) só com a stdlib. Uso: png_rgba.py arquivo.png"""
import struct, sys, zlib

def chunk(t, c):
    return struct.pack('>I', len(c)) + t + c + struct.pack('>I', zlib.crc32(t + c) & 0xffffffff)

def main(path):
    d = open(path, 'rb').read()
    i, idat = 8, b''
    while i < len(d):
        n, t = struct.unpack('>I4s', d[i:i + 8]); c = d[i + 8:i + 8 + n]
        if t == b'IHDR': w, h, bd, ct = struct.unpack('>IIBB', c[:10])
        if t == b'IDAT': idat += c
        i += 12 + n
    if ct == 6: return
    assert ct == 2 and bd == 8
    raw = zlib.decompress(idat); bpp, st = 3, w * 3
    prev, pos, out = bytearray(st), 0, bytearray()
    for _ in range(h):
        f = raw[pos]; row = bytearray(raw[pos + 1:pos + 1 + st]); pos += 1 + st
        for x in range(st):
            a = row[x - bpp] if x >= bpp else 0; b = prev[x]; c = prev[x - bpp] if x >= bpp else 0
            if f == 1: row[x] = (row[x] + a) & 255
            elif f == 2: row[x] = (row[x] + b) & 255
            elif f == 3: row[x] = (row[x] + (a + b) // 2) & 255
            elif f == 4:
                p = a + b - c; pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                row[x] = (row[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        prev = row
        out.append(0)
        for x in range(0, st, 3): out += row[x:x + 3] + b'\xff'
    png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(bytes(out), 9)) + chunk(b'IEND', b'')
    open(path, 'wb').write(png)

main(sys.argv[1])
