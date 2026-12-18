# Time SMP Open World — สรุปแบรนด์และคู่มือผู้ดูแล

เอกสารนี้เป็นคู่มือของแบรนด์ **Open World** (`timesmp-openworld`) โดยเฉพาะ
สำหรับคู่มือที่ใช้ร่วมกับแบรนด์หลัก ดู [docs.md](../docs.md)

---

## 1. แบรนด์นี้คืออะไร

เซิร์ฟเวอร์สไตล์ **2b2t open world**: ผู้เล่นทุกคนอยู่ในโลกเดียวที่กว้างใหญ่
ไม่มีระบบที่ดิน ไม่มีโซนคุ้มครอง ไม่มีดูเอล ไม่มีวาร์ปข้ามโลก
สิ่งที่เหลือคือเศรษฐกิจที่สมบูรณ์ (ร้านค้า, ตลาดประมูล, ออเดอร์, บ้าน, กล่องจดหมาย)
และระบบยืนยันตัวตนด้วยรหัสผ่าน

โครงสร้างโลก:

- `world` — โลกหลัก (survival) โลกเดียวที่เล่นจริง กว้างไม่จำกัด
- `worlds/lobby` — ล็อบบี้ที่ผู้เล่นเข้าเกมมาเจอก่อน

ไม่มี `worlds/find` และไม่มี Nether/End แยกโลก พอร์ทัล Nether/End ไม่ทำงาน

---

## 2. สิ่งที่ถูกลบออกจากแบรนด์หลัก

| ระบบ | สิ่งที่หายไป |
| :--- | :--- |
| ที่ดิน | `/claim`, `/map`, GUI แผนที่, ราคาที่ดิน, ประมูลโฉนด, สมาชิกแปลง, ป้องกันที่ดิน |
| ดูเอล | `/duel` ทั้งชุด (เมนูท้า, การส่งคำท้า, สนามสุ่ม) |
| โลกเสริม | `/wo`, ตัวเลือกโลก GUI, โลก `find`, การโหลด/สร้างโลกอัตโนมัติ |
| Nether / End | `PortalGate`, `PortalRouting`, `PortalReturn`, `PortalBouncePolicy`, `EndArenaManager` + mixin พอร์ทัลทั้ง 4 ตัว |
| ค่า config เก่า | คีย์ของระบบที่ลบแล้วถูก `props.remove` ทิ้งตอนโหลด เพื่อให้ไฟล์เดิมโหลดได้ |

ผลที่ผู้เล่นเห็น: ไม่มีคำสั่ง `/claim`, `/map`, `/duel`, `/wo` — ใช้ `/help` เพื่อดูคำสั่งที่ยังอยู่

---

## 3. คำสั่งที่ยังใช้ได้

| คำสั่ง | หน้าที่ |
| :--- | :--- |
| `/help` | เมนูช่วยเหลือทั้งหมด |
| `/queue` | ดูจำนวนคนออนไลน์และคิว |
| `/pay <ชื่อ> <จำนวน>` | โอนเงิน |
| `/sell hand\|all` | ขายของให้ร้าน |
| `/buy <ไอเท็ม> <จำนวน>` | ซื้อของจากร้าน (เข้า `/mail`) |
| `/price` | ดูราคากลาง |
| `/ah` | ตลาดประมูล |
| `/order` | ตลาดออเดอร์รับซื้อ |
| `/mail` | กล่องจดหมาย |
| `/sethome`, `/delhome`, `/home <ชื่อ>` | บ้าน (ชุดเดียว, หลังแรกฟรี) |
| `/tpa`, `/tpaccept`, `/tpdeny`, `/tpacancel` | ขอเทเลพอร์ตระหว่างผู้เล่น |
| `/main`, `/lobby` | สลับระหว่างโลกหลักกับล็อบบี้ |
| `/sb` | กระดานคะแนน |
| `/skin` | ตั้งสกิน |
| `/msg`, `/tell`, `/w` | กระซิบ |
| `/auth`, `/eco`, `/timesmp`, `/pregen` | แอดมิน/Owner |

---

## 4. คิวเข้าเซิร์ฟเวอร์

### พฤติกรรม

1. ผู้เล่นเชื่อมต่อเข้ามา
2. ถ้ามีที่ว่าง → เข้าตามปกติ
3. ถ้าเต็ม → ระบบดักไว้ที่ขั้น configuration แล้วแสดงหน้าต่างคิว
4. เมื่อมีคนออก ระบบปล่อยที่ให้หัวคิวทันที (ตรวจทุก tick)
5. ผู้เล่นที่รอในคิวจะเข้าเองโดยไม่ต้อง reconnect

ลำดับเป็น FIFO ตามเวลาที่เชื่อมต่อ ที่ว่างที่ถูกปล่อยให้ผู้เล่นคนหนึ่งจะถูกกันไว้
จนกว่าเขาจะเข้าโลกสำเร็จ (กันคนแทรกคิวในเสี้ยววินาทีนั้น)

### ค่า config

| คีย์ | ค่าเริ่มต้น | ช่วงที่รับ | ความหมาย |
| :--- | :--- | :--- | :--- |
| `loginQueueEnabled` | `true` | true/false | เปิดใช้คิว |
| `loginQueueMaxPlayers` | `0` | 0–10000 | เพดานที่คิวบังคับ; `0` = ใช้ `max-players` |
| `loginQueueNoticeSeconds` | `10` | 3–300 | ความถี่รีเฟรชหน้าต่างคิว |
| `loginQueueWaitMinutes` | `30` | 0–10080 | รอนานสุด; `0` = ไม่จำกัด |

> ถ้า `loginQueueMaxPlayers` สูงกว่า `max-players` ของ `server.properties`
> ค่าที่มีผลจริงคือ `max-players` เพราะเซิร์ฟเวอร์ปฏิเสธก่อนถึงคิว
> ถ้าอยากให้คิวทำงาน ต้องตั้ง `max-players` ให้ตรงหรือสูงกว่าที่ต้องการ

### จุดสำคัญทางเทคนิค

- mixin `PlayerListFullRelayMixin` ทิ้งคำตอบ "เซิร์ฟเวอร์เต็ม" ของวานิลลา
  (เฉพาะข้อความ `multiplayer.disconnect.server_full`) คำตอบอื่น เช่น แบน/whitelist ยังทำงานปกติ
- `AuthGate` เป็นเจ้าของสถานะคิว เพราะผู้เล่นยังอยู่ในขั้น configuration
  (ยังไม่เข้าโลก) จึงใช้ dialog ของวานิลลาได้
- ผู้ที่ไม่ได้ผ่านคิว (เช่น ใช้คำสั่งรีโหลด) จะถูกกันไม่ให้ข้ามเพดานใน `onJoin`

---

## 5. การดูแลเซิร์ฟเวอร์

### เปิด / ดู / หยุด

```bash
./run.sh                 # เปิด (tmux session mcow, detached)
tmux attach -t mcow      # ดูคอนโซล (ออก: Ctrl+B แล้ว D)
./stop.sh                # หยุดถาวร
```

### รีสตาร์ทอัตโนมัติ

ตั้งใน `config/timesmp/timesmp.properties`:

```properties
autoRestartEnabled=true
autoRestartHours=6
autoRestartWarnSeconds=60
```

### หน้าสถานะ

- `http://<ip>:8010/` — ภาพรวม, เศรษฐกิจ, ค่าธรรมเนียม, คลัง, ม็อด & อัปเดต
- `http://<ip>:8010/healthz` — health check
- `GET /api/status` — JSON (มีฟิลด์ `queue` = `{enabled, waiting, cap}`)
- `GET /api/prices.json` — ราคาปัจจุบัน

### อัปเดตม็อด

หน้า `/integrations` → "อัปเดตม็อด" จะดาวน์โหลดจาก `statusModUpdateUrl`
(ค่าเริ่มต้นชี้ที่ `.../releases/download/latest/timesmp.jar` ของแบรนด์หลัก)

**สำหรับแบรนด์นี้ต้องแก้ให้ชี้ที่:**

```properties
statusModUpdateUrl=https://github.com/TimeAndTimeStudio/Mod/releases/download/openworld-latest/timesmp-openworld.jar
```

หรือติดตั้งใหม่ทั้งชุดด้วย `./setup.sh` ซึ่งดึงไฟล์ที่ถูกต้องให้เอง

---

## 6. ประสิทธิภาพและเพดานที่ตั้งไว้

| ค่า | ที่ตั้ง | ค่าเริ่มต้น |
| :--- | :--- | :--- |
| `max-players` | `server.properties` | 25 |
| `view-distance` | `server.properties` | 8 |
| `simulation-distance` | `server.properties` | 5 |
| `entity-broadcast-range-percentage` | `server.properties` | 60 |
| `network-compression-threshold` | `server.properties` | 256 |
| `dynamicDistanceMaxView` | mod | 12 |
| `itemClearSeconds` | mod | 300 |
| `worldScanSeconds` | mod | 300 |

view distance ที่มีผลจริงจะถูกจำกัดตามจำนวนคน: 12 (≤5 คน), 10 (≤12), 8 (≤24), 6 (>24)
และจะลดลงอีกถ้า MSPT สูงกว่าเกณฑ์ — เพดานนี้ไม่ทำให้ view distance สูงเกินค่าที่ตั้งไว้

---

## 7. แก้ปัญหาที่พบบ่อย

| อาการ | สาเหตุ/วิธีแก้ |
| :--- | :--- |
| เข้าแล้วค้างที่หน้าต่างคิว | เซิร์ฟเวอร์เต็มจริง รอจนมีคนออก หรือเพิ่ม `max-players` (ต้องรีสตาร์ท) |
| คิวไม่ทำงาน เต็มแล้วเตะทันที | `loginQueueEnabled=false` หรือ `max-players` ต่ำกว่าที่คาด |
| เตะเพราะ "เซิร์ฟเวอร์เต็ม" ทั้งที่คิวเปิด | คำตอบมาจากที่อื่น (เช่น proxy) หรือ `max-players` ถูกแก้ระหว่างรัน |
| `/claim`, `/map`, `/duel`, `/wo` ใช้ไม่ได้ | ถูกต้อง — แบรนด์นี้ลบออกแล้ว |
| `/home` ใช้ไม่ได้หลังย้ายจากแบรนด์หลัก | บ้านถูกแยกตามมิติในแบรนด์หลัก แบรนด์นี้ใช้ชุดเดียว ต้อง `/sethome` ใหม่ |
| Nether/End เข้าไม่ได้ | ถูกต้อง — ปิดพอร์ทัลทั้งคู่ |

---

## 8. การพัฒนา

```bash
./gradlew --offline test    # เทสต์ (รวม LoginQueueTest)
./gradlew build             # build/libs/timesmp.jar
```

CI: `.github/workflows/openworld.yml` ทำงานเมื่อ push เข้า `timesmp-openworld`
และเผยแพร่ `timesmp-openworld.jar` ไปที่ release `openworld-latest`

ไฟล์ที่ควรรู้:

| ไฟล์ | หน้าที่ |
| :--- | :--- |
| `setup.sh` | ติดตั้งเซิร์ฟเวอร์แบรนด์นี้ทั้งชุด |
| `.github/workflows/openworld.yml` | CI/build/release ของแบรนด์นี้ |
| `src/main/java/.../LoginQueue.java` | ตรรกะคิว (เทสต์แยกได้) |
| `src/main/java/.../AuthGate.java` | หน้าต่างยืนยันตัวตน + คิว |
| `src/main/java/.../mixin/PlayerListFullRelayMixin.java` | ส่งต่อกรณี "เซิร์ฟเวอร์เต็ม" ให้คิว |
| `src/main/java/.../ClaimCommands.java` | ชุดคำสั่งทั้งหมด (`/queue` อยู่ที่นี่) |
