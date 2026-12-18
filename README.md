# Time SMP Open World (Fabric Mod — branch `timesmp-openworld`)

ม็อดเซิร์ฟเวอร์ Fabric (server-only) สำหรับ Minecraft 26.3 (Java 25, Fabric API)
แบรนด์ที่สองของ Time SMP: **โลกเอาชีวิตรอดโลกเดียวแบบเปิดกว้าง** สไตล์ 2b2t

ไม่มีที่ดิน ไม่มีโซนคุ้มครอง ไม่มีดูเอล ไม่มีวาร์ปข้ามโลก ไม่มี Nether/End แยกโลก
เหลือแค่ **ล็อบบี้** กับ **โลกหลักโลกเดียว** และเศรษฐกิจที่ครบเหมือนแบรนด์หลัก

> **ผู้เล่น:** เริ่มที่ [docs/OPENWORLD_PLAYER.md](docs/OPENWORLD_PLAYER.md)
> **ผู้ดูแล:** [docs/OPENWORLD_OWNER.md](docs/OPENWORLD_OWNER.md)
> **ภาพรวมแบรนด์ + คิว:** [docs/OPENWORLD.md](docs/OPENWORLD.md)

---

## 1. แบรนด์นี้ต่างจากแบรนด์หลักอย่างไร

| ระบบ | แบรนด์หลัก (`main`) | แบรนด์นี้ (`timesmp-openworld`) |
| :--- | :--- | :--- |
| โลก | main + lobby + find + Nether/End ต่อโลก | **lobby + main เท่านั้น** |
| ที่ดิน | `/claim`, `/map`, ประมูลโฉนด, สมาชิกแปลง | **ไม่มี** |
| ดูเอล | `/duel` + สนามใน `find` | **ไม่มี** |
| เลือกโลก | `/wo` + GUI | **ไม่มี** (ใช้ `/main`, `/lobby`) |
| พอร์ทัล Nether/End | ทำงาน | **ปิด** (mixin ถูกลบ) |
| เศรษฐกิจ | ครบ | **ครบเหมือนกัน** |
| คิวเข้าเซิร์ฟเวอร์ | มี | **มี** (ค่าเริ่มต้น 25 คน) |

สถานะ: branch นี้ **ยังไม่ deploy** เซิร์ฟเวอร์ที่รันอยู่ใช้บิลด์จาก `main`

---

## 2. สิ่งที่ยังใช้ได้

- `/help` — เมนูช่วยเหลือในเกม
- `/queue` — ดูจำนวนคนออนไลน์และคิว
- `/pay`, `/sell`, `/buy`, `/price`, `/mail`
- `/ah` (ตลาดประมูล), `/order` (ออเดอร์รับซื้อ)
- `/sethome`, `/delhome`, `/home <ชื่อ>` — บ้านชุดเดียว หลังแรกฟรี สูงสุด 5 หลัง
- `/tpa`, `/tpaccept`, `/tpdeny`, `/tpacancel`
- `/main`, `/lobby`, `/sb`, `/skin`
- `/auth`, `/eco`, `/timesmp`, `/pregen` (แอดมิน/Owner)

รายละเอียดคำสั่งเต็มดูได้ที่ [docs/OPENWORLD.md](docs/OPENWORLD.md) หรือในเกม `/help`

---

## 3. คิวเข้าเซิร์ฟเวอร์

เซิร์ฟเวอร์รับผู้เล่น 25 คนพร้อมกัน เมื่อเต็มผู้เล่นใหม่จะไม่ถูกเตะ แต่จะถูก
**ต่อคิว** ในหน้าต่างของวานิลลา แล้วเข้าเองเมื่อมีที่ว่าง ตามลำดับที่มา

```properties
# config/timesmp/timesmp.properties
loginQueueEnabled=true
loginQueueMaxPlayers=0        # 0 = ใช้ max-players ของ server.properties
loginQueueNoticeSeconds=10
loginQueueWaitMinutes=30
```

- mixin `PlayerListFullRelayMixin` ทิ้งเฉพาะคำตอบ "เซิร์ฟเวอร์เต็ม" ของวานิลลา
  (แบน/whitelist ยังทำงานปกติ)
- ที่ว่างที่ปล่อยให้คนหนึ่งจะถูกกันไว้จนเขาเข้าโลกสำเร็จ กันคนแทรกคิว
- ผู้เล่นที่ปิดเกมระหว่างรอจะถูกปล่อยออกจากคิวอัตโนมัติ
- ดูสถานะได้ที่ `/queue` และ `GET /api/status` → `queue: {enabled, waiting, cap}`

รายละเอียดเพิ่ม: [docs/OPENWORLD.md](docs/OPENWORLD.md#4-คิวเข้าเซิร์ฟเวอร์)

---

## 4. บิลด์

CI แยกของแบรนด์นี้: [`.github/workflows/openworld.yml`](.github/workflows/openworld.yml)
ทำงานเมื่อ push เข้า `timesmp-openworld` เท่านั้น

- รัน `./gradlew test` แล้ว build 26.3
- เผยแพร่เป็น release **`openworld-latest`** (prerelease) ชื่อ asset
  **`timesmp-openworld.jar`**
- release `latest` ของแบรนด์หลักไม่ถูกแตะ

บิลด์ในเครื่อง:

```bash
JAVA_HOME=/path/to/jdk-25 ./gradlew --offline test
JAVA_HOME=/path/to/jdk-25 ./gradlew build
# ได้ build/libs/timesmp.jar
```

เทสต์ปัจจุบัน 340 เคส (รวม `LoginQueueTest`)

---

## 5. ติดตั้งเซิร์ฟเวอร์

```bash
git clone https://github.com/TimeAndTimeStudio/Mod && cd Mod
git checkout timesmp-openworld
./setup.sh                 # ติดตั้งที่ $HOME/mcserver-openworld
```

`setup.sh` จัดการให้:

- Fabric server + Fabric API (ดึงเวอร์ชันล่าสุดที่เข้ากัน)
- ม็อด `timesmp-openworld.jar` จาก release `openworld-latest`
- lithostitched + tectonic และ modo.zip (ม็อดประสิทธิภาพ)
- โลก `worlds/lobby` พร้อมล้างข้อมูลผู้เล่นเดิม
- `world/world.json` = survival + random spawn 2500
- `server.properties` สำหรับเปิดสาธารณะ (25 ช่อง, view 8, simulation 5)
- `run.sh` (supervisor + Aikar G1 flags) และ `stop.sh`
- tmux session **`mcow`** แยกจากเซิร์ฟเวอร์แบรนด์หลัก (`mc`) จึงรันคู่กันได้

ปรับได้ด้วยตัวแปร: `RAM`, `MAX_PLAYERS`, `VIEW_DISTANCE`, `SIM_DISTANCE`,
`SERVER_DIR`, `FORCE=1`, `MOD_URL`

จากนั้น:

```bash
cd ~/mcserver-openworld
./run.sh                 # เปิด (detached)
tmux attach -t mcow      # ดูคอนโซล (ออก: Ctrl+B แล้ว D)
./stop.sh                # หยุดถาวร
```

---

## 6. ประสิทธิภาพ

ค่าที่ตั้งให้ในแบรนด์นี้:

| ค่า | ที่ตั้ง | ค่า |
| :--- | :--- | :--- |
| `max-players` | server.properties | 25 |
| `view-distance` | server.properties | 8 |
| `simulation-distance` | server.properties | 5 |
| `entity-broadcast-range-percentage` | server.properties | 60 |
| `network-compression-threshold` | server.properties | 256 |
| `itemClearSeconds` | mod | 300 |
| `worldScanSeconds` | mod | 300 |
| `dynamicDistanceMaxView` | mod | 12 |

งานต่อ tick ที่ลดลงในแบรนด์นี้:

- แถวตลาดในแท็บนับครั้งเดียวต่อรอบ แทนการวนทั้งกระดานต่อผู้เล่น
- prune ประวัติออเดอร์ทุก 10 วินาที (เดิมทุก tick)
- รวม XP orb วินาทีละครั้ง
- ราคาไอเท็มในมือ 10 Hz (เดิม 20 Hz)
- combat tag ข้ามทันทีเมื่อไม่มีใครติด tag
- ตรวจ lobby spawn 4 ครั้ง/วินาที
- view distance ลดตามจำนวนคน: 12 (≤5), 10 (≤12), 8 (≤24), 6 (>24)

---

## 7. หน้าสถานะ

ม็อดเปิดเว็บ read-only ที่ `0.0.0.0:8010` ด้วย `com.sun.net.httpserver` ในตัว

- `GET /` — ภาพรวม, เศรษฐกิจ, ค่าธรรมเนียม, คลัง, ม็อด & อัปเดต
- `GET /healthz` — health check
- `GET /api/status` — JSON (รวม `queue`)
- `GET /api/prices.json` — ราคาปัจจุบัน

ปิดได้ด้วย `statusWebEnabled=false`

---

## 8. โครงสร้างโค้ดที่ควรรู้

| ไฟล์ | หน้าที่ |
| :--- | :--- |
| `src/main/java/.../LoginQueue.java` | ตรรกะคิว FIFO (ไม่มี Minecraft type, เทสต์แยก) |
| `src/main/java/.../AuthGate.java` | หน้าต่างยืนยันตัวตน + คิว + ที่นั่ง |
| `src/main/java/.../mixin/PlayerListFullRelayMixin.java` | ส่งต่อกรณี "เซิร์ฟเวอร์เต็ม" ให้คิว |
| `src/main/java/.../world/WorldManager.java` | โหลดเฉพาะ `lobby` + `main` |
| `src/main/java/.../world/WorldConfig.java` | `gameMode`, `randomSpawn`, `randomSpawnRadius` เท่านั้น |
| `src/main/java/.../HomeManager.java` | บ้านชุดเดียว (ไม่มีราคาแยกมิติ) |
| `src/main/java/.../perf/DynamicDistanceManager.java` | view distance ตาม MSPT + จำนวนคน |
| `src/main/java/.../ClaimCommands.java` | ชุดคำสั่ง (`/queue` อยู่ที่นี่) |
| `timesmp.mixins.json` | 26 mixins (พอร์ทัลทั้ง 4 ตัวถูกลบ) |

---

## 9. เอกสาร

| เอกสาร | เนื้อหา |
| :--- | :--- |
| [docs/OPENWORLD.md](docs/OPENWORLD.md) | ภาพรวมแบรนด์, สิ่งที่ลบ, คิว, config, แก้ปัญหา |
| [docs/OPENWORLD_PLAYER.md](docs/OPENWORLD_PLAYER.md) | คู่มือผู้เล่น |
| [docs/OPENWORLD_OWNER.md](docs/OPENWORLD_OWNER.md) | คู่มือผู้ดูแล/เจ้าของเซิร์ฟเวอร์ |
| [SYSTEMS.md](SYSTEMS.md) | รายชื่อระบบทั้งหมด แยกตามแบรนด์ (main / openworld) |
| [BRANDS.md](BRANDS.md) | เทียบสองแบรนด์แบบละเอียด (ขนาด, mixin, config, คำสั่ง ที่ต่างกัน) พร้อมคำสั่งวัดซ้ำ |
| [PERF_MODS.md](PERF_MODS.md) | ม็อดประสิทธิภาพที่ฝังใน `timesmp.jar` พร้อมเวอร์ชัน |
| [docs.md](docs.md) | เอกสารระบบฉบับเต็มของแบรนด์หลัก (ยังใช้ได้กับเศรษฐกิจ) |
| [help.md](help.md) | คู่มือใช้งานเร็วของแบรนด์หลัก |
| [COMMANDS.md](COMMANDS.md) | คู่มือคำสั่งของแบรนด์หลัก (ส่วนที่ลบไปแล้วใช้ไม่ได้กับแบรนด์นี้) |

---

## 10. หมายเหตุด้านความเข้ากันได้

- เซิร์ฟเวอร์ที่เคยรันแบรนด์หลักมาก่อน: ไฟล์ `config/timesmp/*.properties` โหลดได้
  คีย์ของระบบที่ลบแล้วจะถูกตัดออกอัตโนมัติ แต่ **บ้านที่ตั้งในมิติอื่นจะใช้ไม่ได้**
  (บ้านชุดเดียว) ผู้เล่นต้อง `/sethome` ใหม่
- โลก `worlds/find` และโฟลเดอร์มิติ Nether/End ไม่ถูกโหลดอีก แต่ไม่ลบให้อัตโนมัติ
  ถ้าต้องการพื้นที่คืนให้ลบเองหลังสำรอง
- ม็อดนี้เป็น **server-only** ไคลเอนต์ไม่ต้องติดตั้งอะไรเพิ่ม

---

## สัญญาอนุญาตของโค้ดนี้ (License)

ม็อดนี้เผยแพร่ภายใต้ **GNU General Public License v3.0 หรือใหม่กว่า** (`GPL-3.0-or-later`) ข้อความเต็มอยู่ใน [LICENSE](LICENSE)

- แก้และแจกจ่ายต่อได้ ตราบใดที่ยังเปิดซอร์สภายใต้ GPL-3.0 หรือใหม่กว่า และคงประกาศลิขสิทธิ์เดิมไว้
- ห้ามนำไปรวมกับโค้ดปิด (proprietary) แล้วแจกจ่าย
- โค้ดฝัง Jar-in-Jar ใน `libs/perf/` ยังเป็นสัญญาของผู้เขียนม็อดนั้น (LGPL-3.0 / MIT / MPL-2.0) ตามตารางใน [PERF_MODS.md](PERF_MODS.md) — ไม่ได้ถูกเปลี่ยนเป็น GPL

`fabric.mod.json` ระบุ `"license": "GPL-3.0-or-later"` ตรงกันกับไฟล์ `LICENSE`