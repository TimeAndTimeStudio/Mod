#!/usr/bin/env python3
"""สร้างโลโก้ Time SMP Open World เป็น SVG (ตัวพิกเซล ไม่โหลดฟอนต์จากเน็ต)"""

FONT = {
    "O": [
        "01110",
        "10001",
        "10001",
        "10001",
        "10001",
        "10001",
        "01110",
    ],
    "P": [
        "11110",
        "10001",
        "10001",
        "11110",
        "10000",
        "10000",
        "10000",
    ],
    "E": [
        "11111",
        "10000",
        "10000",
        "11110",
        "10000",
        "10000",
        "11111",
    ],
    "N": [
        "10001",
        "11001",
        "11001",
        "10101",
        "10011",
        "10011",
        "10001",
    ],
    "W": [
        "10001",
        "10001",
        "10001",
        "10101",
        "10101",
        "11011",
        "10001",
    ],
    "R": [
        "11110",
        "10001",
        "10001",
        "11110",
        "10100",
        "10010",
        "10001",
    ],
    "L": [
        "10000",
        "10000",
        "10000",
        "10000",
        "10000",
        "10000",
        "11111",
    ],
    "D": [
        "11110",
        "10001",
        "10001",
        "10001",
        "10001",
        "10001",
        "11110",
    ],
}

INK = "#f97316"
CREAM = "#f7c98b"
SALMON = "#fb8a5c"


def word(word, x, y, cell, color):
    """คืน <rect> ต่อหนึ่งแถวของพิกเซลที่ติดกัน (ไฟล์เล็กลง)"""
    out = []
    for row, line in enumerate(FONT[ch] for ch in word):
        pass
    rows = [""] * 7
    for ch in word:
        glyph = FONT[ch]
        for r in range(7):
            rows[r] += glyph[r] + "0"
    for r, line in enumerate(rows):
        run_start = None
        for i in range(len(line) + 1):
            filled = i < len(line) and line[i] == "1"
            if filled and run_start is None:
                run_start = i
            elif not filled and run_start is not None:
                out.append(
                    '<rect x="%.1f" y="%.1f" width="%.1f" height="%.1f" fill="%s"/>'
                    % (x + run_start * cell, y + r * cell, (i - run_start) * cell, cell, color)
                )
                run_start = None
    return "\n\t".join(out)


def main():
    svg = []
    svg.append(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1000 500" '
        'width="1000" height="500" role="img" aria-label="Time SMP Open World">'
    )
    svg.append("\t<title>Time SMP Open World</title>")
    # กรอบสี่เหลี่ยม + ตัว T
    svg.append(
        '\t<rect x="65" y="105" width="260" height="260" fill="none" stroke="%s" stroke-width="30"/>' % INK
    )
    svg.append('\t<rect x="120" y="170" width="150" height="40" fill="%s"/>' % INK)
    svg.append('\t<rect x="175" y="210" width="40" height="105" fill="%s"/>' % INK)
    # OPEN
    svg.append("\t" + word("OPEN", 470, 128, 15, CREAM))
    # แถบคั่น มีขั้นบันไดด้านซ้ายเหมือนต้นฉบับ
    svg.append('\t<rect x="400" y="262" width="40" height="18" fill="%s"/>' % INK)
    svg.append('\t<rect x="430" y="246" width="460" height="20" fill="%s"/>' % INK)
    # WORLD
    svg.append("\t" + word("WORLD", 420, 296, 15, SALMON))
    svg.append("</svg>")
    open("assets/logo.svg", "w", encoding="utf-8").write("\n".join(svg) + "\n")
    print("wrote assets/logo.svg")


if __name__ == "__main__":
    main()
