# แนวทางการดูแลระบบสำหรับเจ้าของเซิร์ฟเวอร์ (Owner Notes)

## 1. การตั้งค่าระบบหลัก (`config/timesmp/timesmp.properties`)

| ตัวแปร | ค่ามาตรฐาน | คำอธิบาย |
| :--- | :--- | :--- |
| `cellSize` | `16` | ขนาดของแต่ละเขตที่ดิน (บล็อก) |
| `freeCellsPerPlayer` | `4` | จำนวนช่องที่ดินที่ผู้เล่นสามารถครอบครองได้ฟรี |
| `auctionMaxHours` | `72` | ระยะเวลาเปิดประมูลสูงสุด (ชั่วโมง) |
| `startingBalance` | `1000` | เงินเริ่มต้นของผู้เล่นใหม่เมื่อลงทะเบียน |

### เวลาจริงและสภาพอากาศของ Lobby

| ตัวแปร | ค่ามาตรฐาน | คำอธิบาย |
| :--- | :--- | :--- |
| `lobbyRealTime` | `true` | ใช้เวลาจริงจากเว็บภายนอกกับนาฬิกา Lobby (ไม่พึ่งนาฬิกาเครื่อง) |
| `lobbyTimeZone` | `UTC+7` | เขตเวลาที่ใช้แปลงเวลาจริงเป็นเวลาในเกม |
| `lobbyTimeUrl` | `worldtimeapi.org/api/timezone/Asia/Bangkok` | API เวลาหลัก (คืนค่า `unixtime`) |
| `lobbyTimeFallbackUrl` | `https://www.google.com` | แหล่งเวลาสำรอง อ่านจาก HTTP `Date` header |
| `lobbyTimeSyncSeconds` | `60` | ความถี่ในการดึงเวลาจริง (วินาที) |
| `lobbyWeather` | `true` | ให้สภาพอากาศ Lobby ตามสภาพจริง |
| `lobbyWeatherLatitude` | `15.656812` | ละติจูดของพื้นที่ที่ใช้ดูอากาศ |
| `lobbyWeatherLongitude` | `103.588737` | ลองจิจูดของพื้นที่ที่ใช้ดูอากาศ |
| `lobbyWeatherUrl` | `https://api.open-meteo.com/v1/forecast` | Weather API (Open-Meteo ไม่ต้องใช้ key) |
| `lobbyWeatherSyncSeconds` | `600` | ความถี่ในการดึงสภาพอากาศ (วินาที) |

- **เวลา:** ม็อดดึง `unixtime` จาก API เวลาหลัก แล้วเดินเวลาต่อด้วย monotonic clock ภายในเครื่อง (ไม่ขึ้นกับเวลานาฬิกาเครื่อง) หาก API หลักล่มจะอ่าน `Date` header จากเว็บสำรอง หากล้มเหลวทั้งหมดจึงใช้เวลาของเครื่องเป็นทางเลือกสุดท้าย
- **สภาพอากาศ:** แปลงรหัส WMO จาก Open-Meteo เป็น `clear` / `rain` / `thunder` แล้วสั่งกับโลก `lobby` เท่านั้น (ปิด `advance_weather` เพื่อไม่ให้ vanilla สุ่มเปลี่ยนเอง) โลกหลักไม่ได้รับผลกระทบ

---

## 2. Resource Pack

- **ไม่มีเว็บเซิร์ฟเวอร์ในม็อดแล้ว:** พอร์ต 8085 และโค้ด HTTP API ถูกถอดออกจากโปรเจกต์ทั้งหมด การจัดการทุกอย่างทำผ่าน In-Game Custom Chest GUI 100%
- **การส่งมอบ Resource Pack:** ไฟล์ `resourcepack.zip` ถูกเผยแพร่เป็น asset ของ GitHub Release `latest` และไคลเอนต์ดาวน์โหลดผ่าน HTTPS โดยตรงจาก `server.properties`:
  ```properties
  resource-pack=https://github.com/TimeAndTimeStudio/Mod/releases/latest/download/resourcepack.zip
  resource-pack-sha1=<sha1 ของไฟล์>
  ```
  `setup.sh` ดาวน์โหลดไฟล์และคำนวณ `resource-pack-sha1` ให้อัตโนมัติ
- เมื่อมีการแก้ไข Resource Pack ในโฟลเดอร์รันเซิร์ฟเวอร์ ระบบจะโหลดไฟล์ล่าสุดจากดิสก์หรือทรัพยากรภายในม็อดโดยอัตโนมัติ

---

## 3. PvP ในเขตที่ดิน และโลก Lobby

- **PvP รายเขต:** เจ้าของเขตเปิด/ปิด PvP ได้จากเมนูจัดการเขต (ไอคอนดาบ = เปิด / โล่ = ปิด) กฎนี้ใช้กับทุกเขต — เมื่อปิด ผู้เล่นในเขตนั้นตีกันไม่ได้ ส่วนพื้นที่ว่าง (unclaimed) ไม่อยู่ในระบบนี้ (PvP ในที่ว่างเป็นไปตาม `pvp` ของวานิลลา/`server.properties`) ค่าเริ่มต้นของเขตใหม่คือเปิด (`pvp=true`)
- **โลก Lobby:** `setup.sh` โหลดโลก `lobby` จาก `world-lobby-2026-11-17.zip` ไปวางที่ `worlds/lobby` และล้างข้อมูลผู้เล่นทั้งหมด ครอบคลุม player data, advancements และ stats
- **ม็อดสร้างโลก:** `setup.sh` โหลด lithostitched + tectonic (เฉพาะ 26.3) ไว้สร้างโลกหลัก โลก `lobby` เป็นโลกที่สร้างไว้แล้วจึงไม่ได้รับผลกระทบ
- **ม็อดเสริม:** `setup.sh` โหลด sit + otterlib (เฉพาะ 26.3) ลง `mods/` ไปด้วย

---

## 4. ความปลอดภัยและข้อมูลสำรอง

- **การจัดเก็บข้อมูลแบบ JSON:** ข้อมูลทั้งหมด (บัญชี, โฉนด, เศรษฐกิจ, ตลาดประมูล, กล่องพัสดุ) ถูกจัดเก็บในโฟลเดอร์ `config/timesmp/` ในรูปแบบไฟล์ JSON ที่สามารถสำรองข้อมูลได้อย่างง่ายดาย
- **รหัสผ่าน PBKDF2:** รหัสผ่านผู้เล่นผ่านการแฮชแบบ PBKDF2 ป้องกันการรั่วไหล
- **การสั่งรีโหลดข้อมูล:** ผู้ดูแลระบบสามารถใช้คำสั่ง `/timesmp reload` เพื่อโหลดข้อมูลการตั้งค่าและโฉนดที่ดินใหม่โดยไม่ต้องรีสตาร์ทเซิร์ฟเวอร์

---

## 5. Performance, `run.sh` และการอัปเดตม็อด

### Heap / JVM
- `run.sh` ใช้ `XMS=4G XMX=5G` (ค่าเริ่มต้น) พร้อม Aikar G1 flags — แยก heap ให้ OS เหลือ headroom
- แก้ได้ด้วย `XMS=6G XMX=6G ./run.sh` หรือแก้ค่าในไฟล์
- อย่าใช้ `-Xms` เท่ากับ `-Xmx` บนเครื่อง RAM 8GB เพราะเคยทําให้ kernel OOM-kill ตัวเซิร์ฟเวอร์
- หลังบิลด์ควรสั่ง `./gradlew --stop` เพื่อคืนแรมของ Gradle daemon (หรือใช้ `deploy.sh` ที่ใช้ `--no-daemon`)

### รีสตาร์ทตัวเองทุก 6 ชั่วโมง
- `./run.sh` **เปิด tmux ให้เอง** (session `mc`, detached) แล้วคืนพรอมป์ต์ — ถ้ารันซ้ำจะบอกว่าเซิร์ฟเวอร์รันอยู่แล้ว ไม่สตาร์ทซ้อน; อยากดูคอนโซลใช้ `tmux attach -t mc` (ออก `Ctrl+B` แล้ว `D`)
- `run.sh` เป็น **supervisor loop**: ถ้า JVM ออก (ไม่ว่าจะสั่ง `stop` หรือแครช) มันจะสตาร์ทใหม่ใน 5 วินาที (ถ้าออกเร็วติดกัน 10 ครั้งจะหยุดเพื่อกัน crash loop)
- ม็อดตั้งเวลาให้สั่ง `stop` เองทุก `autoRestartHours` ชั่วโมง (ค่าเริ่มต้น 6) พร้อมนับถอยหลังในแชทที่ `autoRestartWarnSeconds` วินาที (ค่าเริ่มต้น 60) — ตั้ง `autoRestartHours=0` เพื่อปิด
- หยุดถาวร (ไม่รีสตาร์ท) ใช้ `./stop.sh` — มันจะ `touch .timesmp-no-restart` แล้วสั่ง `stop`; `deploy.sh` จะลบ flag นี้อัตโนมัติก่อนสตาร์ท

### I/O และโลก
- `server.properties`: `sync-chunk-writes=false`
- `timesmp.properties`: `worldIdleUnloadSeconds=300`, `worldScanSeconds=30`
- โลก `lobby` ถูกข้ามจากการ unload อัตโนมัติเสมอ

### อัปเดตม็อดจากหน้าเว็บ (ไม่ปิดเซิร์ฟเวอร์)
- หน้า `/integrations` → ปุ่ม "อัปเดตม็อด"
- ดาวน์โหลดจาก `statusModUpdateUrl` (ค่าเริ่มต้น = GitHub release `latest/timesmp.jar`), ตรวจ `fabric.mod.json` ว่าเป็น Time SMP, สํารองเป็น `timesmp.jar.bak-update-<เวลา>`, แทนที่แบบ atomic — ไม่ปิดเซิร์ฟเวอร์ ผู้เล่นไม่หลุด
- ม็อดใหม่มีผลเมื่อรีสตาร์ทเซิร์ฟเวอร์ครั้งถัดไป (รอรอบ auto-restart ทุก 6 ชม. หรือสั่ง `stop` ในคอนโซล/เกม — supervisor จะสตาร์ทใหม่เอง; `deploy.sh` จะรีสตาร์ทให้ทันที)
- ไม่มีโทเคนแล้ว; write ยังต้องผ่าน CSRF + same-origin + rate limit
