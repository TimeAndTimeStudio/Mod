#!/usr/bin/env python3
"""สร้างไอคอนเว็บ + ภาพแชร์ลิงก์

    python3 tools/icons.py

ต้องมี Pillow ที่ build มาพร้อม raqm (HarfBuzz) — ถ้าไม่มี สระและวรรณยุกต์ไทย
จะถูกวางผิดตำแหน่ง เพราะ Java 2D ไม่ทำ complex text shaping

    python3 -m pip install pillow

ตรวจว่าพร้อมใช้:  python3 -c "from PIL import features; print(features.check('raqm'))"
"""

from __future__ import annotations

import json
import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / "site.json"
FONTS = ROOT / "assets" / "fonts"

LATIN_CANDIDATES = [
    "/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf",
    "/usr/share/fonts/google-noto-vf/NotoSans[wght].ttf",
]


def need_pillow():
    try:
        from PIL import Image, ImageDraw, ImageFont, features
    except ImportError:
        raise SystemExit(
            "ไม่พบ Pillow — ติดตั้งก่อน:  python3 -m pip install pillow\n"
            "จำเป็นต้องมี raqm (HarfBuzz) ไม่งั้นตัวอักษรไทยจะเรียงผิด"
        )

    if not features.check("raqm"):
        raise SystemExit(
            "Pillow นี้ไม่มี raqm — ตัวอักษรไทยจะถูกวางผิดตำแหน่ง\n"
            "ติดตั้ง Pillow เวอร์ชันที่ build มาพร้อม raqm/libraqm"
        )

    return Image, ImageDraw, ImageFont


def find_latin() -> Path:
    for path in LATIN_CANDIDATES:
        if Path(path).exists():
            return Path(path)
    return FONTS / "NotoSansThai-Bold.ttf"  # ฟอนต์ไทยมีอักษรละตินอยู่ด้วย


def write_ico(png32: Path, target: Path) -> None:
    """ห่อ PNG เข้าเป็น .ico (ICO รองรับ PNG ฝังได้ตั้งแต่ Vista)"""
    data = png32.read_bytes()
    header = struct.pack("<HHH", 0, 1, 1)
    entry = struct.pack("<BBBBHHII", 32, 32, 0, 0, 1, 32, len(data), 22)
    target.write_bytes(header + entry + data)


def main() -> int:
    Image, ImageDraw, ImageFont = need_pillow()

    cfg = json.loads(CONFIG.read_text(encoding="utf-8"))
    site, brand = cfg["site"], cfg["brand"]
    colors = site.get("colors", {})

    bg = colors.get("icon_bg", "#d2601a")
    ink = colors.get("icon_ink", "#2b2724")
    og_bg = colors.get("og_bg", "#f7f4f0")
    og_ink = colors.get("og_ink", "#2b2724")
    accent = colors.get("accent", "#d2601a")

    thai_bold = FONTS / "NotoSansThai-Bold.ttf"
    thai_reg = FONTS / "NotoSansThai-Regular.ttf"
    for f in (thai_bold, thai_reg):
        if not f.exists():
            raise SystemExit(f"ไม่พบฟอนต์ {f} — ต้องมีไฟล์นี้ใน assets/fonts/")

    glyph = site.get("icon_glyph", "TS")
    label = site.get("icon_label", brand["name"])
    subtitle = site.get("icon_subtitle", site["og_alt"])
    latin = find_latin()

    # ---------- ไอคอนสี่เหลี่ยม ----------
    for size in (32, 180, 512):
        img = Image.new("RGBA", (size, size), bg)
        draw = ImageDraw.Draw(img)
        font = ImageFont.truetype(str(thai_bold), int(size * 0.42))
        left, top, right, bottom = draw.textbbox((0, 0), glyph, font=font)
        x = (size - (right - left)) / 2 - left
        y = (size - (bottom - top)) / 2 - top
        draw.text((x, y), glyph, font=font, fill=ink)

        name = {
            32: "favicon-32.png",
            180: "apple-touch-icon.png",
            512: "icon-512.png",
        }[size]
        img.save(ROOT / name)

    # ---------- ภาพแชร์ลิงก์ 1200x630 ----------
    w, h = 1200, 630
    img = Image.new("RGB", (w, h), og_bg)
    draw = ImageDraw.Draw(img)

    draw.rectangle([0, 0, 13, h], fill=accent)
    draw.line([(80, 168), (w - 80, 168)], fill="#d8d1c9", width=2)

    brand_font = ImageFont.truetype(str(latin), 72)
    draw.text((80, 96), "TIME SMP", font=brand_font, fill="#8a8179")

    head_font = ImageFont.truetype(str(thai_bold), 70)
    draw.text((80, 250), "โลกเดียว", font=head_font, fill=og_ink)
    draw.text((80, 340), "ไม่มีที่ดิน", font=head_font, fill=og_ink)
    draw.text((80, 430), "ไม่มีโซนปลอดภัย", font=head_font, fill=og_ink)

    sub_font = ImageFont.truetype(str(thai_reg), 27)
    draw.text(
        (82, 546),
        "Minecraft Java Edition  ·  " + site["author"],
        font=sub_font,
        fill="#5c5550",
    )

    img.save(ROOT / "og.png")

    write_ico(ROOT / "favicon-32.png", ROOT / "favicon.ico")
    print("สร้างแล้ว: favicon.ico, favicon-32.png, apple-touch-icon.png, icon-512.png, og.png")
    return 0


if __name__ == "__main__":
    sys.exit(main())
