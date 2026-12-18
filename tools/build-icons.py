#!/usr/bin/env python3
"""สร้างไฟล์ภาพเว็บจากภาพดีไซน์ต้นฉบับใน assets/

ต้นฉบับ (อัปโหลดจากดีไซน์จริง):
  assets/logo.png  1000x500  โลโก้เต็ม (กรอบ T + OPEN / WORLD) พื้นหลังโปร่งใส
  assets/icon.png   500x500  ไอคอน T ในกรอบ สี่เหลี่ยมจัตุรัส พื้นทึบ

สคริปต์นี้ทำ 2 อย่าง (ไม่ต้องพึ่ง PIL / ImageMagick):
  1. ตัดขอบว่างของโลโก้ (logo.png -> assets/logo-crop.png) ให้เหลือแค่ตัวภาพ
  2. ย่อไอคอนเป็น favicon-32.png / apple-touch-icon.png / icon-512.png
     ที่รากเว็บ (nearest neighbour — ภาพพิกเซลคม ไม่เบลอ)

ใช้: python3 tools/build-icons.py
"""

import struct
import zlib

ROOT = "assets/"


# ---------------------------------------------------------------- decode / encode

def read_png(path):
    raw = open(path, "rb").read()
    pos, idat, meta = 8, b"", {}
    while pos < len(raw):
        size = struct.unpack(">I", raw[pos:pos + 4])[0]
        kind = raw[pos + 4:pos + 8]
        data = raw[pos + 8:pos + 8 + size]
        if kind == b"IHDR":
            w, h, depth, color, _, _, _ = struct.unpack(">IIBBBBB", data)
            meta = {"w": w, "h": h, "depth": depth, "color": color}
        elif kind == b"IDAT":
            idat += data
        pos += 12 + size

    channels = {0: 1, 2: 3, 4: 2, 6: 4}[meta["color"]]
    w, h = meta["w"], meta["h"]
    data = zlib.decompress(idat)
    stride = w * channels
    out = bytearray(w * h * 4)
    prev = bytearray(stride)
    p = 0
    for y in range(h):
        filt = data[p]
        p += 1
        line = bytearray(data[p:p + stride])
        p += stride
        if filt == 1:
            for i in range(channels, stride):
                line[i] = (line[i] + line[i - channels]) & 255
        elif filt == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 255
        elif filt == 3:
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                line[i] = (line[i] + ((a + prev[i]) >> 1)) & 255
        elif filt == 4:
            for i in range(stride):
                a = line[i - channels] if i >= channels else 0
                b = prev[i]
                c = prev[i - channels] if i >= channels else 0
                pp = a + b - c
                pa, pb, pc = abs(pp - a), abs(pp - b), abs(pp - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 255
        for x in range(w):
            s = x * channels
            d = (y * w + x) * 4
            if channels == 4:
                out[d:d + 4] = line[s:s + 4]
            elif channels == 3:
                out[d:d + 3] = line[s:s + 3]
                out[d + 3] = 255
            elif channels == 2:
                out[d] = out[d + 1] = out[d + 2] = line[s]
                out[d + 3] = line[s + 1]
            else:
                out[d] = out[d + 1] = out[d + 2] = line[s]
                out[d + 3] = 255
        prev = line
    return w, h, bytes(out)


def write_png(path, w, h, rgba):
    raw = bytearray()
    stride = w * 4
    for y in range(h):
        raw.append(0)
        raw += rgba[y * stride:(y + 1) * stride]

    def chunk(kind, data):
        return (struct.pack(">I", len(data)) + kind + data
                + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF))

    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(bytes(raw), 9))
    png += chunk(b"IEND", b"")
    open(path, "wb").write(png)


# ---------------------------------------------------------------- helpers

def ink_bbox(w, h, rgba, pad=0):
    """ขอบของพิกเซลที่ไม่ใช่พื้นหลัง (สีสัน หรือ alpha > 0)"""
    xs, ys = [], []
    for y in range(h):
        for x in range(w):
            i = (y * w + x) * 4
            r, g, b, a = rgba[i], rgba[i + 1], rgba[i + 2], rgba[i + 3]
            if a > 8 and (r < 245 or g < 245 or b < 245):
                xs.append(x)
                ys.append(y)
    if not xs:
        return 0, w - 1, 0, h - 1
    return (max(min(xs) - pad, 0), min(max(xs) + pad, w - 1),
            max(min(ys) - pad, 0), min(max(ys) + pad, h - 1))


def crop(w, rgba, x0, x1, y0, y1):
    cw, ch = x1 - x0 + 1, y1 - y0 + 1
    out = bytearray(cw * ch * 4)
    for y in range(ch):
        src = ((y + y0) * w + x0) * 4
        out[y * cw * 4:(y + 1) * cw * 4] = rgba[src:src + cw * 4]
    return cw, ch, bytes(out)


def write_ico(path, size_png):
    """ICO ที่ห่อ PNG 32x32 (รองรับทุกเบราว์เซอร์ตั้งแต่ Vista)"""
    png = open(size_png, "rb").read()
    header = struct.pack("<HHH", 0, 1, 1)
    entry = struct.pack("<BBBBHHII", 32, 32, 0, 0, 1, 32, len(png), 22)
    open(path, "wb").write(header + entry + png)


def resize_nearest(w, h, rgba, nw, nh):
    out = bytearray(nw * nh * 4)
    for y in range(nh):
        sy = min(h - 1, y * h // nh)
        for x in range(nw):
            sx = min(w - 1, x * w // nw)
            s = (sy * w + sx) * 4
            d = (y * nw + x) * 4
            out[d:d + 4] = rgba[s:s + 4]
    return bytes(out)


# ---------------------------------------------------------------- main

def main():
    w, h, logo = read_png(ROOT + "logo.png")
    x0, x1, y0, y1 = ink_bbox(w, h, logo, pad=8)
    cw, ch, cropped = crop(w, logo, x0, x1, y0, y1)
    write_png(ROOT + "logo-crop.png", cw, ch, cropped)
    print("logo.png %dx%d -> logo-crop.png %dx%d" % (w, h, cw, ch))

    iw, ih, icon = read_png(ROOT + "icon.png")
    # เขียนทับไฟล์เดิมที่รากเว็บ (ยังเป็นภาพ TS เก่า) ด้วยไอคอนจริงจากดีไซน์
    for name, size in (("favicon-32.png", 32), ("apple-touch-icon.png", 180),
                       ("icon-512.png", 512)):
        write_png(name, size, size, resize_nearest(iw, ih, icon, size, size))
        print("icon.png %dx%d -> %s %dx%d" % (iw, ih, name, size, size))

    write_ico("favicon.ico", "favicon-32.png")
    print("favicon-32.png -> favicon.ico")


if __name__ == "__main__":
    main()
