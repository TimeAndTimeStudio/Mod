#!/usr/bin/env python3
"""สร้างโลโก้ Time SMP Open World เป็น SVG

อ้างอิงภาพดีไซน์ต้นฉบับ (ดีไซน์ที่ยังไม่ได้ตั้งชื่อ.png):
  - กรอบสี่เหลี่ยมสีส้ม + ตัว T อยู่ทางซ้าย (พื้นในกรอบโปร่งใส)
  - คำ OPEN สีครีม ด้านบน
  - แถบคั่นสีส้ม มีขั้นบันไดด้านซ้าย
  - คำ WORLD สีส้มแซลมอน ด้านล่าง
ตัวอักษรเป็นพิกเซล 5x7 วาดเอง — ไม่โหลดฟอนต์จากเน็ต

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

ACCENT = "#f26522"   # กรอบ, T, แถบคั่น
CREAM = "#f8c68b"    # OPEN
SALMON = "#f5823f"   # WORLD

CELL = 15            # ขนาดพิกเซลของตัวอักษร


def word_width(text, cell):
    """ความกว้างจริงของคำ (ไม่นับช่องไฟท้ายคำ)"""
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


def frame_svg(x, y, size, stroke):
    """กรอบสี่เหลี่ยม + ตัว T (พื้นในกรอบโปร่งใส)"""
    out = [
        '<rect x="%g" y="%g" width="%g" height="%g" fill="none" stroke="%s" '
        'stroke-width="%g"/>' % (x + stroke / 2, y + stroke / 2, size - stroke,
                                 size - stroke, ACCENT, stroke)
    ]
    # T: คานนอน + เส้นตั้ง (กึ่งกลางคาน)
    bar_w = size * 0.60
    bar_h = size * 0.12
    stem_w = bar_h
    bar_x = x + (size - bar_w) / 2
    bar_y = y + size * 0.26
    out.append('<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
               % (bar_x, bar_y, bar_w, bar_h, ACCENT))
    out.append('<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
               % (bar_x + (bar_w - stem_w) / 2, bar_y + bar_h, stem_w,
                  size * 0.38, ACCENT))
    return "\n\t".join(out)


def main():
    # ----- โลโก้เต็ม: กรอบ + T + OPEN / WORLD -----
    # ระยะต่าง ๆ คิดจาก "บล็อกข้อความ" แล้วจัดกรอบให้สูงเท่ากัน (เหมือนภาพต้นฉบับ)
    block_h = 7 * CELL                      # ความสูงของคำหนึ่งคำ
    gap_word = 18                            # ระยะคำบน -> แถบคั่น
    gap_bar = 16                             # ระยะแถบคั่น -> คำล่าง
    divider_h = 14

    frame_size = 300
    frame_stroke = 30
    height = frame_size
    open_y = 21
    divider_y = open_y + block_h + gap_word
    world_y = divider_y + divider_h + gap_bar

    # แถบคั่นกว้างกว่าคำ WORLD เล็กน้อย (ตามภาพต้นฉบับ) และมีขั้นบันไดซ้าย
    open_w = word_width("OPEN", CELL)
    world_w = word_width("WORLD", CELL)
    divider_x = 382
    divider_w = world_w + 16
    step_w = 25
    step_y = divider_y + divider_h - 6

    # สองคำจัดกึ่งกลางร่วมกัน เหนือ/ใต้แถบคั่น
    center = divider_x + divider_w / 2
    open_x = center - open_w / 2
    world_x = center - world_w / 2

    width = divider_x + divider_w + 10

    assert world_y + block_h <= height, (world_y + block_h, height)
    assert max(open_x + open_w, world_x + world_w) <= width

    s = [
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 %d %d" '
        'width="%d" height="%d" role="img" aria-label="Time SMP Open World">'
        % (width, height, width, height),
        "\t<title>Time SMP Open World</title>",
        # พื้นหลังโปร่งใส: ภาพต้นฉบับพื้นดำเพราะเป็น PNG ทึบ ไม่ต้องคัดลอกมาด้วย
        "\t" + frame_svg(0, 0, frame_size, frame_stroke),
        "\t" + word_svg("OPEN", open_x, open_y, CELL, CREAM),
        '<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
        % (divider_x, divider_y, divider_w, divider_h, ACCENT),
        '<rect x="%g" y="%g" width="%g" height="%g" fill="%s"/>'
        % (divider_x, step_y, step_w, divider_h, ACCENT),
        "\t" + word_svg("WORLD", world_x, world_y, CELL, SALMON),
        "</svg>",
    ]
    open("assets/logo.svg", "w", encoding="utf-8").write("\n".join(s) + "\n")
    print("wrote assets/logo.svg (%dx%d)" % (width, height))

    # ----- ไอคอน: กรอบ + T อย่างเดียว (สี่เหลี่ยมจัตุรัส) -----
    icon = [
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100" '
        'width="100" height="100" role="img" aria-label="Time SMP">',
        "\t<title>Time SMP</title>",
        "\t" + frame_svg(0, 0, 100, 10),
        "</svg>",
    ]
    open("assets/icon.svg", "w", encoding="utf-8").write("\n".join(icon) + "\n")
    print("wrote assets/icon.svg (100x100)")


if __name__ == "__main__":
    main()
