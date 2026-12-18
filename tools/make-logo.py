#!/usr/bin/env python3
"""สร้างโลโก้ Time SMP Open World เป็น SVG (ตัวพิกเซล ไม่โหลดฟอนต์จากเน็ต)

รูปทรง: กรอบสี่เหลี่ยม + ตัว T ทางซ้าย, คำ OPEN / WORLD ทางขวา คั่นด้วยแถบ
ทุกคำกว้างเท่ากัน (จัดกึ่งกลาง) และกรอบสูงเท่ากับบล็อกข้อความ จึงไม่มีที่ว่างเอียง

ใช้: python3 tools/make-logo.py
"""

# ตัวอักษรพิกเซล 5x7
FONT = {
    "O": ["01110", "10001", "10001", "10001", "10001", "10001", "01110"],
    "P": ["11110", "10001", "10001", "11110", "10000", "10000", "10000"],
    "E": ["11111", "10000", "10000", "11110", "10000", "10000", "11111"],
    "N": ["10001", "11001", "11001", "10101", "10011", "10011", "10001"],
    "W": ["10001", "10001", "10001", "10101", "10101", "11011", "10001"],
    "R": ["11110", "10001", "10001", "11110", "10100", "10010", "10001"],
    "L": ["10000", "10000", "10000", "10000", "10000", "10000", "11111"],
    "D": ["11110", "10001", "10001", "10001", "10001", "10001", "11110"],
}

ACCENT = "#d2601a"
CREAM = "#f2c48b"
SALMON = "#e8834a"
PANEL = "#efe9e2"

CELL = 16          # ขนาดพิกเซล
FRAME = 180        # ด้านของกรอบสี่เหลี่ยม
GAP = 36           # ระยะระหว่างกรอบกับข้อความ
LEAD = 12          # ความหนาแถบคั่น


def word_width(text, cell):
    """ความกว้างจริงของคำ (ไม่มีช่องไฟท้ายคำ)"""
    return (len(text) * 6 - 1) * cell


def word_svg(text, x, y, cell, color):
    """คืน <rect> หนึ่งอันต่อหนึ่งช่วงพิกเซลที่ติดกัน (ไฟล์เล็กลง)"""
    rows = [""] * 7
    for ch in text:
        glyph = FONT[ch]
        for r in range(7):
            rows[r] += glyph[r] + "0"
    out = []
    for r, line in enumerate(rows):
        run = None
        for i in range(len(line) + 1):
            filled = i < len(line) and line[i] == "1"
            if filled and run is None:
                run = i
            elif not filled and run is not None:
                out.append(
                    '<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
                    % (x + run * cell, y + r * cell, (i - run) * cell, cell, color)
                )
                run = None
    return "\n\t".join(out)


def main():
    open_w = word_width("OPEN", CELL)
    world_w = word_width("WORLD", CELL)
    block_w = max(open_w, world_w)
    block_h = 7 * CELL

    text_x = FRAME + GAP

    # ระยะขอบของบล็อกข้อความ = ครึ่งพิกเซลรอบด้าน
    m = CELL // 2
    width = text_x + block_w + m
    top_y = m
    bar_y = top_y + block_h + m
    lower_y = bar_y + LEAD + m
    height = lower_y + block_h + m  # ต้องพอดี ไม่ให้คำล่างล้นออกนอก viewBox

    # จัดสองคำให้อยู่กลางบล็อกเดียวกัน และกรอบอยู่กลางความสูง
    open_x = text_x + (block_w - open_w) // 2
    frame_y = (height - FRAME) // 2

    s = []
    s.append(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 %d %d" '
        'width="%d" height="%d" role="img" aria-label="Time SMP Open World">'
        % (width, height, width, height)
    )
    s.append("\t<title>Time SMP Open World</title>")

    # กรอบ + ตัว T (กึ่งกลางกรอบพอดี)
    b = FRAME // 10  # ความหนากรอบ
    s.append(
        '\t<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
        % (0, frame_y, FRAME, FRAME, ACCENT)
    )
    s.append(
        '\t<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
        % (b / 2, frame_y + b / 2, FRAME - b, FRAME - b, PANEL)
    )
    bar_w = FRAME // 2
    bar_h = FRAME // 10
    stem_w = bar_h
    s.append(
        '\t<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
        % (FRAME / 2 - bar_w / 2, frame_y + b * 1.6, bar_w, bar_h, ACCENT)
    )
    s.append(
        '\t<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
        % (FRAME / 2 - stem_w / 2, frame_y + b * 1.6 + bar_h, stem_w,
           FRAME - b * 3.2 - bar_h, ACCENT)
    )

    # OPEN / WORLD + แถบคั่น
    s.append("\t" + word_svg("OPEN", open_x, top_y, CELL, CREAM))
    s.append(
        '\t<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
        % (text_x, bar_y, block_w, LEAD, ACCENT)
    )
    s.append("\t" + word_svg("WORLD", text_x, lower_y, CELL, SALMON))
    s.append("</svg>")

    open("assets/logo.svg", "w", encoding="utf-8").write("\n".join(s) + "\n")
    print("wrote assets/logo.svg (%dx%d)" % (width, height))


if __name__ == "__main__":
    main()
