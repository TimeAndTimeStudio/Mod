# Time SMP (Fabric Mod)

ม็อดเซิร์ฟเวอร์ Fabric (Server-only) สําหรับ Minecraft 26.2 และ 26.3 (Java 25, Fabric API) พัฒนาเพื่อรองรับระบบเศรษฐกิจ ตลาดประมูล การค้าขาย และระบบจัดการโฉนดที่ดินแบบสมบูรณ์ 100% ภายในตัวเกมผ่านระบบเมนู Chest GUI และ Custom UI

> **เริ่มใช้งานเร็ว:** ดู [help.md](help.md) · **เอกสารระบบฉบับเต็ม:** ดู [docs.md](docs.md)

---

## จุดเด่นของระบบ (Key Features)

- **ระบบเมนูในตัวเกม 100% (In-Game Custom UI):** ไม่จําเป็นต้องใช้เบราว์เซอร์หรือติดตั้งเว็บเซิร์ฟเวอร์ภายนอก ผู้เล่นสามารถจัดการทุกระบบได้ในเกมโดยตรง
- **ระบบประมูลแข่งขันราคา (/ah):** แข่งขันเสนอราคาอย่างโปร่งใส ไม่มีระบบซื้อทันที พร้อมปุ่มเพิ่มราคาประมูลอย่างรวดเร็ว (+500, +1,000, +5,000) และปุ่มสําหรับเจ้าของรายการกดปิดประมูลขายให้ผู้เสนอราคาสูงสุดได้ทันที
- **ระบบร้านค้าและราคากลาง (/shop, /sell, /price):** ระบบราคากลางอิงอุปสงค์-อุปทานแบบ Real-time พร้อมเมนูลากวางไอเท็มเพื่อประเมินและขายทันที
- **ระบบโฉนดที่ดินและแผนที่เรดาร์ (/claim, /map):** แบ่งที่ดินเป็นตารางแบบ Block Grid ตรวจสอบสถานะการครอบครองผ่านแผนที่เรดาร์ในเกม พร้อมปุ่มเข็มทิศเลื่อนหาตําแหน่งผู้เล่น และระบบวาร์ปสุ่มพิกัดที่ดินพร้อมคํานวณความสูง Y ที่ปลอดภัย
- **การจัดการสมาชิกที่ดิน (/claim add, /claim remove):** อนุญาตให้เพื่อนร่วมสร้างและเปิดกล่อง หรือเพิกถอนสิทธิ์ได้ทันที
- **ระบบกล่องจดหมายรับของ (/mail):** จัดเก็บไอเท็มและเงินจากการชนะประมูลหรือการคืนสินค้าอย่างปลอดภัย
- **ระบบรักษาความปลอดภัยบัญชี (/pass):** บันทึกรหัสผ่านแบบ PBKDF2 ป้องกันการสวมรอยในโหมด Offline

---

## การบิลด์ม็อด (Build)

ม็อดตั้งค่าบิลด์ผ่าน **GitHub Actions** (`.github/workflows/build.yml`) ซึ่งจะทํางานและส่งออก Artifacts อัตโนมัติทุกครั้งที่ผลักข้อมูลขึ้นสู่ GitHub

```bash
# บิลด์สําหรับ Minecraft 26.3 (ค่าเริ่มต้น)
./gradlew build

# บิลด์สําหรับ Minecraft 26.2
./gradlew build -Pminecraft_version=26.2 -Pfabric_api_version=0.161.0+26.2
```

ไฟล์ Jar ที่ได้จะอยู่ที่ `build/libs/timesmp.jar`

ดีพลอยขึ้นเซิร์ฟเวอร์ที่รันอยู่ในเครื่องนี้ด้วย `./deploy.sh` (บิลด์ → หยุดเซิร์ฟเวอร์ → สํารอง jar เดิม → วางไฟล์ใหม่ → เปิดใหม่ → รอ `/healthz`) ใช้ `SKIP_BUILD=1 ./deploy.sh` เมื่อต้องการใช้ไฟล์ที่บิลด์ไว้แล้ว

---

## การติดตั้งบนเซิร์ฟเวอร์

1. นําไฟล์ `timesmp.jar` ไปวางในโฟลเดอร์ `mods/` ของเซิร์ฟเวอร์ Fabric
2. เริ่มต้นรันเซิร์ฟเวอร์เพื่อสร้างการตั้งค่าเริ่มต้นที่ `config/timesmp/timesmp.properties`
3. Resource Pack (ฟอนต์ภาษาไทย/ไอคอนปุ่ม) ส่งผ่าน HTTPS จาก GitHub Release `latest` — ตั้งค่าใน `server.properties` ด้วย `resource-pack=` (หรือใช้ `setup.sh` ซึ่งจัดการให้อัตโนมัติ)
4. ม็อดเปิดเว็บสถานะ read-only ที่ `0.0.0.0:8010` ด้วย Java `com.sun.net.httpserver` ในตัว (ไม่มี nginx/Node) — ปิดได้ด้วย `statusWebEnabled=false`

### `setup.sh` จัดการให้อัตโนมัติ

- โหลด Fabric server, Fabric API และ Time SMP (build ล่าสุด)
- โหลดม็อดสร้างโลกสําหรับโลกหลัก (lithostitched + tectonic) สําหรับ 26.3
- โหลดม็อดเสริม (otterlib) สําหรับ 26.3
- โหลดโลก `lobby` จาก `world-lobby-2026-11-17.zip` ไปวางที่ `worlds/lobby` และล้างข้อมูลผู้เล่นทั้งหมด (player data / advancements / stats)
- สร้าง `run.sh` (supervisor loop: เซิร์ฟเวอร์รีสตาร์ทตัวเองทุก 6 ชั่วโมง และกู้คืนเมื่อแครช) พร้อม Aikar G1 flags และแยก heap (`Xms` ~2/3 ของ `Xmx`) ให้เหลือแรมให้ OS — `./run.sh` เปิด tmux ให้เองแบบ detached, ดูคอนโซลด้วย `tmux attach -t mc`, หยุดถาวรด้วย `./stop.sh`
- เขียน `server.properties` ด้วย `sync-chunk-writes=false` (ลด I/O stall) และค่าอื่นของ Time SMP
- ใช้ Java 25+ (ตรงกับ `build.gradle` release = 25) และติดตั้งให้อัตโนมัติผ่าน dnf เมื่อยังไม่มี

### อัปเดตม็อดจากหน้าเว็บ (ไม่ต้อง SSH)

หน้า `/integrations` → "อัปเดตม็อด" จะให้เซิร์ฟเวอร์ดาวน์โหลด `timesmp.jar` จากต้นทางที่ตั้งไว้ ตรวจว่าเป็นม็อด Time SMP จริง สํารองไฟล์เดิม แล้วแทนที่ `mods/timesmp.jar` — **เซิร์ฟเวอร์ไม่ปิด** ผู้เล่นไม่หลุด ม็อดใหม่มีผลเมื่อรีสตาร์ทเซิร์ฟเวอร์ครั้งถัดไปด้วย `./run.sh`

| ตัวแปร | ค่ามาตรฐาน | คําอธิบาย |
| :--- | :--- | :--- |
| `statusModUpdateEnabled` | `true` | เปิด/ปิดปุ่มอัปเดต |
| `statusModUpdateUrl` | `.../releases/download/latest/timesmp.jar` | ต้นทาง รองรับ `https://` หรือ `file:/path` (เช่นไฟล์จาก `build/libs/timesmp.jar`) |
| `statusModUpdateTimeoutSeconds` | `60` | เวลาดาวน์โหลดสูงสุด |

> การเขียนผ่านเว็บยังต้องผ่าน CSRF + same-origin + rate limit ตามเดิม และต้นทางดาวน์โหลดถูกกําหนดใน config ฝั่งเซิร์ฟเวอร์ ผู้เรียกจึงดึงได้เฉพาะไฟล์ที่เชื่อถือได้

### ค่า performance ที่สําคัญ

- `run.sh`: `-Xms4G -Xmx5G` + Aikar G1 flags (ปรับได้ด้วย `XMS=`/`XMX=`) และเป็น supervisor loop ที่รีสตาร์ท JVM ให้อัตโนมัติ
- `server.properties`: `sync-chunk-writes=false`
- `config/timesmp/timesmp.properties`: `worldIdleUnloadSeconds=300` (โลกที่ไม่ใช่ lobby จะถูก unload เมื่อว่าง 5 นาที), `worldScanSeconds=30`
- `config/timesmp/timesmp.properties`: `autoRestartHours=6` (รีสตาร์ทตัวเองทุก 6 ชม.), `autoRestartWarnSeconds=60` (นับถอยหลังในแชทก่อนรี); ตั้ง `autoRestartHours=0` เพื่อปิด

### PvP ในเขตที่ดิน

- เจ้าของเขตเปิด/ปิด PvP ได้จากเมนูจัดการเขต (ไอคอนดาบ/โล่)
- กฎใช้กับทุกเขต: เมื่อปิด PvP ผู้เล่นในเขตนั้นตีกันไม่ได้ ส่วนพื้นที่ว่าง (unclaimed) ไม่อยู่ในระบบนี้ — PvP ในที่ว่างเป็นไปตาม `pvp` ของวานิลลา (`server.properties`)
- ค่าเริ่มต้นของเขตใหม่คือ `pvp=true` (ตีกันได้)

---

## โครงสร้างข้อมูลที่บันทึก (JSON Data)

| ไฟล์ | รายละเอียดการจัดเก็บ |
| :--- | :--- |
| `config/timesmp/accounts.json` | ฐานข้อมูลบัญชีผู้เล่นและรหัสผ่าน PBKDF2 (ไม่มีการบันทึกรหัสแบบข้อความเปล่า) |
| `config/timesmp/regions.json` | ฐานข้อมูลการถือครองที่ดิน เจ้าของ และรายชื่อสมาชิกในแปลง |
| `config/timesmp/economy.json` | ฐานข้อมูลบัญชีการเงินและประวัติการทําธุรกรรม |
| `config/timesmp/auctions.json` | รายการประมูลสินค้าและที่ดินที่กําลังดําเนินการ |
| `config/timesmp/mailbox.json` | รายการพัสดุและไอเท็มรอรับของผู้เล่นแต่ละคน |

---

## เอกสารประกอบเพิ่มเติม

- [help.md](help.md): คู่มือใช้งานเร็ว (เปิด/หยุด/รีสตาร์ท, dashboard, คําสั่งในเกม, FAQ)
- [docs.md](docs.md): เอกสารระบบและคู่มือผู้ดูแลฉบับเต็ม (สถาปัตยกรรม, config, deploy, troubleshooting)
- [COMMANDS.md](COMMANDS.md): คู่มือคําสั่งและระบบควบคุมทั้งหมดในเกม
- [docs/PLAYER_GUIDE.md](docs/PLAYER_GUIDE.md): คู่มือแนะนําการเล่นสําหรับผู้เล่นใหม่
- [docs/OWNER_NOTES.md](docs/OWNER_NOTES.md): แนวทางการดูแลและปรับแต่งระบบสําหรับเจ้าของเซิร์ฟเวอร์
- [docs/WORLD_TIME_AND_MOBS.md](docs/WORLD_TIME_AND_MOBS.md): เวลาโลกและพฤติกรรมมอนสเตอร์