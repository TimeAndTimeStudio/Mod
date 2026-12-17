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

- **อย่าใส่ IP ของแบรนด์อื่น** — เว็บนี้เป็นของ openworld เท่านั้น
  ถ้ายังไม่เปิด ให้คงคำว่า "ยังไม่ประกาศ" ไว้ อย่าใส่ที่อยู่ของ main
- **ห้ามใส่ที่อยู่เซิร์ฟเวอร์ที่ยังไม่ยืนยัน**
- ไม่ใส่ JavaScript และไม่ใส่ลิงก์บริจาคที่ยังไม่เปิด
- รักษาความยาว title/description ไว้ใกล้ค่าปัจจุบัน เพื่อไม่ให้ถูกตัดในผลค้นหา
