# Time SMP Open World — เว็บไซต์

หน้าเว็บสาธารณะของเซิร์ฟ **Time SMP Open World** (แบรนด์ open world เท่านั้น)
HTML/CSS ล้วน — ไม่มี JavaScript ที่รันบนหน้าเว็บ (มีเฉพาะ JSON-LD), ไม่มีฟอนต์จากภายนอก,
ไม่มี build step เปิด GitHub Pages ได้ตรงจากรากรีโปนี้

## ไฟล์

| ไฟล์ | หน้าที่ |
|---|---|
| `index.html` | หน้าเดียวของเว็บ — เข้าเกม, กติกา, เกี่ยวกับ, สนับสนุน |
| `404.html` | หน้าแจ้งไม่พบ (GitHub Pages ใช้เอง) |
| `style.css` | ธีมส้ม-เทา ใช้ทั้งเว็บ |
| `manifest.webmanifest` | ข้อมูลสำหรับติดตั้งเป็นแอป / ไอคอน |
| `robots.txt` | อนุญาต index + ชี้ไป sitemap |
| `sitemap.xml` | sitemap (มี image entry) |
| `favicon.ico` `favicon-32.png` | ไอคอนแท็บเบราว์เซอร์ |
| `apple-touch-icon.png` `icon-512.png` | ไอคอนมือถือ / PWA |
| `og.png` | ภาพตัวอย่างเวลาแชร์ลิงก์ (1200×630) |
| `set-url.sh` | เปลี่ยน URL ฐานทั้งเว็บในคำสั่งเดียว |
| `monitor.json` | ที่อยู่เซิร์ฟเวอร์ที่ใช้ยิงเช็ค + protocol + ช่วงเวลา |
| `status.json` | ผลเช็คล่าสุด (เขียนโดย `tools/ping.py`) |
| `tools/ping.py` | ยิง Server List Ping แล้วเขียน `status.json` + อัปเดตกล่อง status ในหน้า |
| `tools/watch.sh` | วนยิงเช็คเองบนเครื่อง (ทางเลือกแทน GitHub Actions) |
| `.github/workflows/monitor.yml` | ยิงเช็คทุก 10 นาทีบน GitHub Actions |

## ระบบเช็คสถานะและ ping

หน้าเว็บแสดงสถานะจริง ไม่ใช่ตัวเลขที่พิมพ์ค้างไว้ แต่ **ไม่มี JavaScript ในหน้า** —
ค่าถูกเขียนลง HTML โดยสคริปต์เป็นรอบ ๆ แทน

```bash
python3 tools/ping.py            # เช็คครั้งเดียว เขียน status.json + อัปเดต index.html
python3 tools/ping.py --print    # ดูผลเฉย ๆ ไม่เขียนไฟล์
python3 tools/watch.sh 120       # วนทุก 2 นาที + commit/push (ใช้บนเครื่องเซิร์ฟเวอร์)
```

สคริปต์คุยโปรโตคอล Minecraft เอง (handshake → status → ping/pong) ด้วย socket
ล้วน ไม่ใช้ไลบรารีภายนอก และวัดได้สองค่า:

| ค่า | คืออะไร |
|---|---|
| `ping_ms` | เวลา TCP handshake จากเครื่องที่ยิงเช็ค |
| `status_ms` | เวลาไปกลับของ ping packet — ค่าที่หน้าเว็บแสดง |

> **ping นี้คือ ping ของเครื่องที่ยิงเช็ค ไม่ใช่ ping ของคนอ่านเว็บ**
> GitHub Actions อยู่ต่างประเทศ ตัวเลขจึงสูงกว่าที่ผู้เล่นไทยเห็นจริง
> ถ้าจะให้ตรง ให้รัน `tools/watch.sh` บนเครื่องเซิร์ฟเวอร์เองแทน Actions

แก้ที่อยู่หรือเวอร์ชันที่ใช้ยิงเช็คได้ที่ `monitor.json` (`address`, `port`,
`protocol`) — ค่า `protocol` ต้องตรงกับเวอร์ชันเกม ไม่งั้นเซิร์ฟเวอร์จะปฏิเสธ
handshake ทั้งที่ยังออนไลน์อยู่

ในหน้าเว็บ กล่องสถานะและที่อยู่ถูกล้อมด้วย marker:

```html
<!-- MONITOR:panel:start --> ... <!-- MONITOR:panel:end -->
<!-- MONITOR:ip:start --> ... <!-- MONITOR:ip:end -->
```

ทุกอย่างระหว่าง marker ถูกเขียนทับทุกรอบ **อย่าแก้ด้วยมือ** — ถ้าลบ marker
หาย สคริปต์จะข้ามการเขียนหน้าและเตือนใน stderr

## SEO ที่ใส่ไว้

- `<title>` 59 ตัวอักษร, `description` 138 ตัวอักษร (ไม่ถูกตัดในผลค้นหา)
- `canonical` + `hreflang` (`th`, `x-default`)
- Open Graph ครบ (type, locale, image 1200×630, image:alt) สำหรับ Facebook/LINE
- Twitter Card แบบ `summary_large_image`
- JSON-LD: `WebSite`, `Organization`, `VideoGame`, `FAQPage` (4 ข้อ)
- `robots.txt` + `sitemap.xml` + `manifest.webmanifest`
- `theme-color` ส้ม `#d2601a` ให้แถบเบราว์เซอร์มือถือเข้าธีม

## แก้เนื้อหา

ข้อความทั้งหมดอยู่ใน `index.html` ที่เดียว ไม่มีไฟล์อื่นต้องแก้
แก้แล้วเปิดดูได้เลย ไม่ต้อง build

## ย้ายไปโดเมนของตัวเอง

```bash
./set-url.sh https://โดเมนของคุณ/
```

สคริปต์จะเปลี่ยน `canonical`, `og:url`, `og:image`, `twitter:image`, `hreflang`,
`robots.txt` และ `sitemap.xml` ให้ตรงกันทั้งหมด (ต้องมี `/` ปิดท้าย)

## กติกาการแก้

- **ที่อยู่ในหน้าเว็บมาจาก `monitor.json`** — อย่าพิมพ์ที่อยู่ลงใน `index.html` เอง
  เพราะจะถูกเขียนทับรอบถัดไป ให้แก้ที่ `monitor.json` แทน
- **อย่าใส่ IP ของแบรนด์อื่น** — เว็บนี้เป็นของ openworld เท่านั้น
- **ห้ามใส่ที่อยู่เซิร์ฟเวอร์ที่ยังไม่ยืนยัน** — ถ้ายังไม่ยืนยัน ให้ลบ `address`
  ออกจาก `monitor.json` แล้วแก้ marker ในหน้าให้กลับเป็นข้อความปกติ
- ไม่ใส่ JavaScript และไม่ใส่ลิงก์บริจาคที่ยังไม่เปิด
- รักษาความยาว title/description ไว้ใกล้ค่าปัจจุบัน เพื่อไม่ให้ถูกตัดในผลค้นหา
