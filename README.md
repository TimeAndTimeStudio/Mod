# Time SMP Open World — เว็บไซต์

หน้าเว็บสาธารณะของเซิร์ฟ **Time SMP Open World** (แบรนด์ open world เท่านั้น)
HTML/CSS ล้วน — ไม่มี JavaScript ที่รันบนหน้าเว็บ (มีเฉพาะ JSON-LD), ไม่มีฟอนต์จากภายนอก
หน้าเว็บถูก **สร้างจาก config** ด้วย `tools/build.py` จึงแก้เนื้อหาได้โดยไม่ต้องแตะ HTML

## แก้เนื้อหา

| อยากเปลี่ยน | แก้ที่ |
|---|---|
| ข้อความหน้าใดหน้าหนึ่ง | `site.json` → `pages` (หา `slug` ของหน้านั้น) |
| เมนูด้านบน / ชื่อแบรนด์ / footer | `site.json` → `nav`, `brand`, `footer` |
| ที่อยู่เซิร์ฟเวอร์ / protocol ที่ยิงเช็ค | `monitor.json` |
| บทความ | `blog.json` → เพิ่มรายการใน `posts` |
| สี / หน้าตา | `style.css` |

แก้แล้วรัน:

```bash
python3 tools/build.py          # สร้างทุกหน้าใหม่
python3 tools/build.py --check  # ตรวจอย่างเดียว ไม่เขียนไฟล์
```

**ไฟล์ที่ build สร้างขึ้นห้ามแก้ด้วยมือ** — รอบถัดไปจะถูกเขียนทับ

## หน้าที่มี

| path | ไฟล์ | เนื้อหา |
|---|---|---|
| `/` | `index.html` | หน้าเข้าเกม: ที่อยู่ + สถานะ + วิธีเข้า + ความหมายของค่า + เรื่องชื่อผู้เล่น |
| `/rules/` | `rules/index.html` | กติกา |
| `/about/` | `about/index.html` | ที่มา, สิ่งที่เอาจาก 2b2t/SMP, คำสั่ง |
| `/donate/` | `donate/index.html` | สนับสนุน, สิ่งที่สัญญา |
| `/blog/` | `blog/index.html` | รายการบทความ |
| `/blog/<slug>/` | `blog/<slug>/index.html` | บทความหนึ่งชิ้น |

ทุกหน้าอยู่ใน `site.json` → `pages` ยกเว้นบทความซึ่งมาจาก `blog.json`

## เพิ่มบทความ

เปิด `blog.json` แล้วเพิ่มหนึ่งรายการ:

```json
{
  "slug": "ชื่อไฟล์-hook",
  "title": "หัวข้อบทความ",
  "date": "2026-12-18",
  "tag": "ประกาศ",
  "lede": "ประโยคเปิดที่ใช้เป็น description ด้วย",
  "blocks": [
    { "type": "prose", "text": "ย่อหน้าปกติ รองรับ <code>code</code>" },
    { "type": "heading", "text": "หัวข้อย่อย" },
    { "type": "list", "items": ["ข้อหนึ่ง", "ข้อสอง"] },
    { "type": "code", "text": "/main" },
    { "type": "quote", "text": "คำพูดที่ยกมา" }
  ]
}
```

- `slug` ต้องเป็น `a-z` `0-9` และขีดกลาง (ใช้เป็นชื่อโฟลเดอร์)
- รายการเรียงจาก `date` ใหม่ไปเก่าเอง ไม่ต้องเรียงในไฟล์
- `lede` ถูกใช้เป็น `<meta name="description">` และ OG description
- รองรับ `prose`, `heading`, `list`, `code`, `quote`, `table`

## ลบบทความ

ลบออกจาก `blog.json` แล้วรัน `python3 tools/build.py`

```bash
python3 tools/build.py
```

`build.py` จะลบ `blog/<slug>/` ที่ไม่ได้อยู่ใน config แล้วเอง
พร้อมเอาออกจาก `sitemap.xml` — ไม่ต้องลบโฟลเดอร์เอง และห้ามลบเองเพราะจะกลับมาใหม่รอบหน้าที่ build

## บล็อกที่ใช้ในหน้า (`site.json` → `pages[].blocks`)

| type | ใช้ทำอะไร |
|---|---|
| `join` | กล่องที่อยู่ + กล่องสถานะ (script ยิง API เอง) |
| `section` | หัวข้อ + lede + บล็อกซ้อนข้างใน |
| `steps` | ลำดับขั้นแบบมีเลข |
| `table` | ตารางสองคอลัมน์ (`gap: true` = เว้นระยะบน) |
| `links` | ลิสต์ลิงก์ไปหน้าอื่นพร้อมคำอธิบาย |
| `posts` | บทความล่าสุด (`limit`) |
| `notice` | กล่องเตือนสีส้ม |
| `prose` | ย่อหน้าอ่านยาว |
| `pill` | ป้ายสถานะ + คำอธิบาย |
| `promises` | กล่องรายการสัญญา |
| `credit` / `repo_credit` / `back` | เครดิตท้ายหน้า / เครดิตที่มีลิงก์ repo / ลิงก์กลับสารบัญ |

ข้อความทุกค่าถูก escape ก่อน แล้วค่อยเปิด `code` `strong` `em` `b` `i` กลับ
จึงแทรก `<script>` ผ่าน config ไม่ได้

## ระบบเช็คสถานะผู้เล่น

หน้าเว็บยิง API ของ mcsrvstat.us เองตอนผู้ชมเปิดหน้า — ไม่มีสคริปต์รันบนเครื่อง

กล่องสถานะเป็น HTML นิ่งที่ `build.py` สร้างไว้ พอเปิดหน้า script ที่ `build.py` ฝังไว้
เฉพาะหน้าที่มีกล่องสถานะจะเรียก `https://api.mcsrvstat.us/3/{host}:{port}` แล้วอัปเดตกล่องด้วยผลจริง
หน้าบทความไม่มี script นี้ อ่านจาก `blog.json` ล้วน

สิ่งที่แสดงมีแค่: ออนไลน์หรือไม่, มีผู้เล่นกี่คนจากกี่คน, และชื่อคนที่กำลังเล่น

**ไม่มีตัวเลข ping บนหน้าเว็บและจะไม่มี** — ค่า ping วัดจากการเชื่อมต่อของเครื่อง
ที่เรียก API ไม่ใช่ของผู้ชม เอามาแสดงก็มีแต่ทำให้เข้าใจผิด

ดูรายละเอียดที่ [`docs/STATUS.md`](docs/STATUS.md)

## ไอคอน

```bash
python3 tools/icons.py
```

สร้าง `favicon.ico`, `favicon-32.png`, `apple-touch-icon.png`, `icon-512.png`, `og.png`
จากค่า `site.icon_glyph` / `icon_label` / `icon_subtitle` และสีใน `site.colors`

ต้องมี Pillow ที่ build พร้อม raqm (HarfBuzz) — ไม่มีแล้วอักษรไทยจะเรียงผิด
เพราะ Java 2D ไม่ทำ complex text shaping

## SEO ที่ใส่ไว้ทุกหน้า

- `title` / `description` ต่อหน้า (ตรวจความยาวด้วย `--check`)
- `canonical` + `hreflang` (`th`, `x-default`)
- Open Graph + Twitter Card (บทความใช้ `og:type=article`)
- JSON-LD: `WebSite`, `Organization` ทุกหน้า; `VideoGame` + `FAQPage` หน้าแรก;
  `Blog` หน้าสารบัญ; `BlogPosting` บทความ; `WebPage` หน้าปกติ
- `robots.txt` + `sitemap.xml` (ทุกหน้าใน sitemap) + `manifest.webmanifest`

## ย้ายไปโดเมนของตัวเอง

แก้ `site.url` ใน `site.json` แล้วรัน `python3 tools/build.py`

`tools/build.py` เติม base path ให้ลิงก์ภายในเอง (ตอนนี้คือ `/Mod/`)
ลิงก์ใน config เขียนเป็น `/rules/` ได้เลย ไม่ต้องใส่ `/Mod/`

## กติกาการแก้

- **ที่อยู่ในหน้าเว็บมาจาก `monitor.json`** — อย่าพิมพ์ที่อยู่ลงใน config ของหน้า
  เพราะจะถูกเขียนทับรอบถัดไป
- **อย่าใส่ IP ของแบรนด์อื่น** — เว็บนี้เป็นของ openworld เท่านั้น
- ไม่ใส่ JavaScript และไม่ใส่ลิงก์บริจาคที่ยังไม่เปิด
- รักษาความยาว title/description ให้ผ่าน `--check`
