# Time SMP — เอกสารระบบและคู่มือผู้ดูแล

> เอกสารนี้สรุปสถาปัตยกรรม ระบบทั้งหมด การติดตั้ง/ดีพลอย การตั้งค่า และการดูแลเซิร์ฟเวอร์ Time SMP
> สําหรับคําสั่งในเกมแบบละเอียดดูที่ [`COMMANDS.md`](COMMANDS.md) และคู่มือใช้งานเร็วดูที่ [`help.md`](help.md)

---

## 1. ภาพรวม

- **Minecraft**: 26.3 (Fabric)
- **Java**: 25+
- **ม็อดหลัก**: `timesmp.jar` (ม็อดของโปรเจกต์) + Fabric API + ม็อด performance/โลก
- **Dashboard**: Java `com.sun.net.httpserver` ในตัวม็อด ที่ `0.0.0.0:8010` (ไม่ต้อง nginx / Node / proxy)
- **โฟลเดอร์เซิร์ฟเวอร์**: `/home/server/mcserver` (ค่าเริ่มต้น)
- **โฟลเดอร์ซอร์ส**: `/home/server/mod-src`

### ไฟล์/โฟลเดอร์สําคัญ
| path | หน้าที่ |
| :--- | :--- |
| `run.sh` | ตัวเปิดเซิร์ฟเวอร์ (เปิด tmux ให้เอง + supervisor loop) |
| `stop.sh` | หยุดเซิร์ฟเวอร์ถาวร (ไม่รีสตาร์ท) |
| `server.jar` | Fabric server launcher |
| `mods/` | ม็อดทั้งหมด (`timesmp.jar` คือม็อดหลัก) |
| `config/timesmp/timesmp.properties` | ค่าตั้งของม็อด |
| `logs/latest.log` | ล็อกเซิร์ฟเวอร์ |
| `worlds/` | โลกทั้งหมด (`lobby` เป็นโลกหลักของ lobby) |

---

## 2. การติดตั้ง (ครั้งแรก)

```bash
# บนเครื่องเซิร์ฟเวอร์
cd /home/server/mod-src
./setup.sh
```

`setup.sh` จะทําให้อัตโนมัติ:
- ติดตั้ง Java 25+ (ผ่าน dnf เมื่อยังไม่มี)
- ดาวน์โหลด Fabric server + Fabric API + `timesmp.jar` (latest)
- ดาวน์โหลดม็อดสร้างโลก (lithostitched + tectonic) ส่วนม็อดประสิทธิภาพฝังใน `timesmp.jar` แล้ว
- วางโลก `lobby` และล้างข้อมูลผู้เล่นเก่าของ lobby (แบรนด์นี้ไม่มีโลก `find` — ถ้ามีจะถูกลบ)
- สร้าง `run.sh` (Aikar G1 flags + heap split) และ `stop.sh`
- เขียน `server.properties` (`sync-chunk-writes=false` ฯลฯ)

> Heap ถูกตั้งเป็น `XMS=4G XMX=5G` โดยปริยาย (แยก heap ให้ OS เหลือ headroom) แก้ได้ด้วย `XMS=6G XMX=6G ./run.sh`

---

## 3. การรัน / หยุด / รีสตาร์ท

### เปิดเซิร์ฟเวอร์
```bash
cd /home/server/mcserver
./run.sh
```

`./run.sh` จะ:
1. เปิด tmux session ชื่อ `mc` แบบ **detached** ให้เอง
2. รัน supervisor loop ที่คอยสตาร์ท JVM ใหม่เมื่อออก/แครช
3. คืนพรอมป์ต์กลับมา (ไม่บล็อก terminal)

ถ้าเซิร์ฟเวอร์เปิดอยู่แล้ว จะพิมพ์ว่า `server is already running` และไม่สตาร์ทซ้อน

### ดูคอนโซล
```bash
tmux attach -t mc
# ออกจากหน้าจอ (ไม่ปิดเซิร์ฟเวอร์): กด Ctrl+B แล้ว D
```

### หยุดถาวร (ไม่รีสตาร์ท)
```bash
./stop.sh
```
`stop.sh` จะตั้ง flag `.timesmp-no-restart` แล้วส่ง `stop` เข้าคอนโซล — JVM เซฟโลกและปิด, supervisor เห็น flag จึงไม่วนกลับ

> **สําคัญ:** การพิมพ์ `stop` เฉย ๆ (ในคอนโซล/เกม) = **รีสตาร์ท** เพราะ supervisor จะสตาร์ทกลับให้ใน 5 วินาที
> ต้องใช้ `./stop.sh` เท่านั้นถ้าต้องการหยุดจริง

### เปิดใหม่หลังหยุด
```bash
./run.sh
```

---

## 4. รีสตาร์ทอัตโนมัติทุก 6 ชั่วโมง

- ม็อด (`AutoRestartScheduler`) สั่ง `stop` เองทุก `autoRestartHours` ชั่วโมง (ค่าเริ่มต้น 6)
- ก่อนถึงเวลาจะ **นับถอยหลังในแชท** ที่ `autoRestartWarnSeconds` วินาที (ค่าเริ่มต้น 60)
- supervisor ใน `run.sh` สตาร์ท JVM กลับให้อัตโนมัติ → กลายเป็น "รีสตาร์ท"
- ถ้า JVM ออกเร็วติดกัน 10 ครั้ง (crash loop) supervisor จะหยุดเพื่อกันการวนไม่จบ

ตั้งค่าใน `config/timesmp/timesmp.properties`:
```properties
autoRestartEnabled=true
autoRestartHours=6
autoRestartWarnSeconds=60
```
- ปิด auto-restart: `autoRestartHours=0`
- ต้องการแจ้งเตือนนานขึ้น: เพิ่ม `autoRestartWarnSeconds` (เช่น 300)

---

## 5. เว็บ Dashboard (สถานะ)

- URL: `http://<ip-เซิร์ฟเวอร์>:8010/`
- Health check: `http://<ip>:8010/healthz` → `200`
- เปิด/ปิดและพอร์ตใน config:
```properties
statusWebEnabled=true
statusWebBind=0.0.0.0
statusWebPort=8010
```

### หน้าใน dashboard
| หน้า | เนื้อหา |
| :--- | :--- |
| ภาพรวม (`/`) | สถานะสด, ผู้เล่น, MSPT, TPS, หน่วยความจํา, โลก |
| เศรษฐกิจ (`/economy`) | ยอดเงิน, การซื้อขาย, กราฟราคารับซื้อ/ราคาซื้อ/ราคาร้านคลัง/ตัวคูณ (%) |
| ค่าธรรมเนียม (`/fees`) | ค่าธรรมเนียมแยกตามแหล่งที่มา |
| คลังเซิร์ฟเวอร์ (`/market`) | สต็อกของที่ผู้เล่นขายให้เซิร์ฟเวอร์ + ราคาร้าน (อ่านอย่างเดียว) |
| ม็อด &amp; อัปเดต (`/integrations`) | ตรวจ Modrinth, อัปเดตม็อด |
| เกี่ยวกับ (`/about`) | ข้อมูลเซิร์ฟเวอร์ |

### ความปลอดภัยของการเขียน
- ค่าเริ่มต้นเป็น **read-only**
- การเขียนทุกครั้งต้องมี header `X-Requested-With: timesmp` + same-origin + rate limit 3 ครั้ง/วินาที/IP
- การเขียนที่เหลือมีแค่ ping / อัปเดตม็อด (คลังเซิร์ฟเวอร์เป็น read-only; ซื้อของทําในเกม)
- ต้นทางดาวน์โหลดม็อดถูกกําหนดฝั่งเซิร์ฟเวอร์ ผู้เรียกไม่สามารถเปลี่ยน URL ได้

### ประวัติข้อมูล
- เก็บ metric ย้อนหลัง **30 วัน** (`statusHistoryDays=30`) — รวม players, worlds, พลังงาน/ค่าไฟ และ thread/process ของเครื่อง
- รายการประมูล/ตลาดผู้เล่นที่ปิดแล้วเก็บ **30 วัน** (`auctionHistoryDays=30`, `marketHistoryDays=30`)
- ส่งออกเป็น CSV ได้จากหน้าเว็บ: กด **Export CSV** ในแต่ละหมวด (ผู้เล่น / พลังงาน / ทรัพยากร = 30 วันเต็ม, กราฟราคา = ตามช่วงที่เลือก)

---

## 6. อัปเดตม็อดจากหน้าเว็บ (ไม่ปิดเซิร์ฟเวอร์)

หน้า `/integrations` → ปุ่ม **"อัปเดตม็อด"**:
1. ดาวน์โหลด `timesmp.jar` จาก `statusModUpdateUrl`
2. ตรวจว่าเป็นม็อด Time SMP จริง (`fabric.mod.json`)
3. สํารองไฟล์เดิมเป็น `timesmp.jar.bak-update-<เวลา>`
4. แทนที่ `mods/timesmp.jar` แบบ atomic
5. **ไม่หยุดเซิร์ฟเวอร์** ผู้เล่นไม่หลุด — ม็อดใหม่มีผลเมื่อรีสตาร์ทครั้งถัดไป (auto-restart ทุก 6 ชม. หรือ `deploy.sh`)

ตั้งค่า:
```properties
statusModUpdateEnabled=true
statusModUpdateUrl=https://github.com/TimeAndTimeStudio/Mod/releases/download/latest/timesmp.jar
statusModUpdateTimeoutSeconds=60
```
> รองรับ `https://` หรือ `file:/path` — บนเซิร์ฟเวอร์นี้ใช้ `file:/home/server/mod-src/build/libs/timesmp.jar`

### ตรวจอัปเดตม็อดทั้งหมด (Modrinth)
- เซิร์ฟเวอร์เป็นฝ่ายถาม Modrinth เอง (เบราว์เซอร์ไม่ต่อออกนอก)
- เทียบ SHA-1 ของทุก `.jar` ใน `mods/` กับ Modrinth และดูรุ่นล่าสุดที่ตรงกับ game/loader
- **ไม่ดาวน์โหลด/แทนที่ไฟล์ใด ๆ** — เป็นการตรวจอย่างเดียว
```properties
statusModrinthEnabled=true
statusModrinthCheckHours=6
statusModrinthAutoCheck=true
statusModrinthGameVersion=26.3
statusModrinthLoader=fabric
```

> `timesmp.jar` จะขึ้น `found=false` (ไม่พบบน Modrinth เพราะเป็นบิลด์เอง) จึงไม่ถูกนับในตัวเลข "มีอัปเดต"

---

## 7. เศรษฐกิจ / ตลาด / ค่าธรรมเนียม

- **เงินรองรับทศนิยม 2 ตําแหน่ง** (เช่น `12.34`) แสดงผลเป็น `1,234.56`
- **`/buy`** — ตลาดราคาคงที่ของผู้เล่น (ซื้อทันที)
- **`/ah`** — ตลาดประมูลแข่งขันราคา (ไอเท็ม + โฉนดที่ดิน)
- **ไม่มี buyout** — ประมูลแข่งราคาจนจบ
- **ไม่มีค่าลงประกาศ (listing fee)**

### ค่าธรรมเนียม
| ประเภท | ค่าธรรมเนียม |
| :--- | :--- |
| ขายให้เซิร์ฟเวอร์ (`/sell`) | หักตามราคากลาง (`sellPercent=70`) |
| ขายผู้เล่นใน `/buy` | หัก 5% (`marketFeePercent=5`) |
| ประมูลใน `/ah` | หัก 5% (`auctionFeePercent=5`) |

### ค่าที่เกี่ยวข้อง
```properties
sellPercent=70
buyPercent=130
marketFeePercent=5
marketMaxActivePerPlayer=10
auctionFeePercent=5
auctionDefaultHours=24
auctionMaxHours=72
auctionMinIncrementPercent=5
auctionAntiSnipeSeconds=60
auctionMaxActivePerPlayer=5
auctionHistoryDays=30
marketHistoryDays=30
# ร้านซื้อของจากคลังเซิร์ฟเวอร์ (ในเกม: /buy -> คลังเซิร์ฟเวอร์)
warehouseShopMultiplier=5
warehouseShopSurgePerUnitPercent=2
warehouseShopSurgeMaxPercent=300
# รอบปรับราคาอัตโนมัติ (ทั้งราคาฟื้นขึ้นและ surge ลดลง) — ค่าเริ่มต้น 2 ชั่วโมง
priceAdjustIntervalMinutes=120
```
- ราคาคลัง = ราคารับซื้อ × `warehouseShopMultiplier` และบวก surge ตามยอดซื้อสะสม
- ราคาจะ**นิ่งในหน้าต่าง 2 ชั่วโมง** แล้วปรับครั้งเดียวตอนครบรอบ (`priceAdjustIntervalMinutes=120`) โดยแรงกดดันลดลง **5% ต่อรอบ**: ราคารับซื้อ/ราคาซื้อฟื้นกลับฐาน และ surge ของร้านคลังลดลง — ปรับทั้งขาขึ้นและขาลงในรอบเดียว
- ร้านคลังแสดงและขาย **เฉพาะของที่มีสต็อกจริง** (สต็อกหมด / ไม่มีราคา / ถูกบล็อก จะไม่ถูกแสดง) และคลังรับของจาก **ผู้เล่นขายผ่าน `/sell` เท่านั้น** — ไม่มีคำสั่งหรือ API สำหรับแอดมินเติมของเข้าคลัง
- เก็บประวัติการขาย/ซื้อ **30 วัน** (`statusMarketHistoryDays=30`)

---

## 8. Discord

แบรนด์ openworld **ไม่มีระบบ Discord** — ไม่มีบอท ไม่มีการส่งข้อความออกนอกเซิร์ฟเวอร์ และไม่มีหน้าตั้งค่าใน dashboard

- คีย์ `discord*` ทุกตัวถูก retire: ถ้ามีใน `timesmp.properties` อยู่แล้วจะถูกลบอัตโนมัติตอนโหลด
- การ์ดออเดอร์/ประมูลถูกบันทึกลง `status/BoardFeed` (หน้า `/feed`) อย่างเดียว
- `/api/discord`, `/api/admin/discord/link`, `/api/admin/discord/unlink` ถูกลบออกทั้งหมด
- ปุ่ม "ส่งข้อความ" ของหน้า `/admin` ส่งเข้าแชทในเกมและบันทึกหน้า `/feed` เท่านั้น

---

## 9. โลก / ที่ดิน / บ้าน / วาร์ป (สรุป)

- **ที่ดิน**: grid ขนาด `cellSize=500`, ฟรี `freeCellsPerPlayer=4` แปลง
- **บ้าน**: ฟรี `homeFreeCount=5` หลัง จากนั้นราคาเพิ่มขั้น `homePriceStep=1000` สูงสุด `homePriceMax=10000`
- **โลกที่ไม่ใช่ lobby** จะถูก unload เมื่อว่าง `worldIdleUnloadSeconds=300`
- **สแกนโลก** ทุก `worldScanSeconds=30`
- **ของตกพื้น**: ไม่มีระบบล้างของของม็อด — ใช้ vanilla despawn 5 นาที

---

## 10. ค่าตั้งสําคัญ (config reference)

ไฟล์: `config/timesmp/timesmp.properties`

| กลุ่ม | key | ค่าเริ่มต้น | ความหมาย |
| :--- | :--- | :--- | :--- |
| เว็บ | `statusWebEnabled` | `true` | เปิด dashboard |
| เว็บ | `statusWebBind` / `statusWebPort` | `0.0.0.0` / `8010` | ที่อยู่/พอร์ต |
| เว็บ | `statusWebWriteRatePerSec` | `3` | rate limit การเขียน |
| ประวัติ | `statusHistoryDays` | `30` | เก็บ metric กี่วัน |
| รีสตาร์ท | `autoRestartEnabled` | `true` | เปิด auto-restart |
| รีสตาร์ท | `autoRestartHours` | `6` | รีสตาร์ททุกกี่ชั่วโมง (0=ปิด) |
| รีสตาร์ท | `autoRestartWarnSeconds` | `60` | นับถอยหลังก่อนรี |
| ม็อด | `statusModUpdateEnabled` | `true` | เปิดปุ่มอัปเดตม็อด |
| ม็อด | `statusModUpdateUrl` | GitHub latest / `file:` | ต้นทางดาวน์โหลด |
| ม็อด | `statusModrinthCheckHours` | `6` | ตรวจ Modrinth ทุกกี่ชม. |
| โลก | `worldIdleUnloadSeconds` | `300` | unload โลกเมื่อว่าง |
| โลก | `worldScanSeconds` | `30` | สแกนโลก |
| ตลาด | `marketFeePercent` | `5` | ค่าธรรมเนียมขายผู้เล่น |
| ตลาด | `auctionFeePercent` | `5` | ค่าธรรมเนียมประมูล |
| ตลาด | `auctionHistoryDays` / `marketHistoryDays` | `30` | เก็บรายการปิดแล้วกี่วัน |
| ราคา | `handPriceActionbarEnabled` | `true` | แสดงราคาไอเท็มในมือใต้ hotbar |
| ราคา | `handPriceActionbarSeconds` | `1` | รอบตรวจข้อความราคา (วินาที) |
| ราคา | `handPriceActionbarShowSeconds` | `3` | ให้ราคาค้างกี่วินาทีแล้วดับ |
| ที่ดิน | `cellSize` | `500` | ขนาดแปลง |
| บ้าน | `homeFreeCount` | `5` | บ้านฟรี |

> ค่าทั้งหมดถูกเขียนกลับไฟล์อัตโนมัติเมื่อมีการเปลี่ยนแปลงผ่านคําสั่ง/หน้าเว็บที่เกี่ยวข้อง

---

## 11. Backup / Retention

- `deploy.sh` สํารอง `mods/timesmp.jar` เป็น `timesmp.jar.bak-<เวลา>` ก่อนแทนที่
- ระบบอัปเดตม็อดสํารองเป็น `timesmp.jar.bak-update-<เวลา>`
- การอัปเดตม็อดอื่นด้วยมือควรสํารองไว้ใน `mods/_update-backup-<เวลา>/` (Fabric ไม่โหลดโฟลเดอร์ย่อย)
- ควรมีนโยบายลบไฟล์ `.bak-*` เก่าเป็นระยะ (ยังไม่มี retention อัตโนมัติ)

---

## 12. Troubleshooting

| อาการ | ตรวจ/แก้ |
| :--- | :--- |
| เว็บไม่ขึ้น | `curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8010/healthz` ต้องได้ `200`; ดู `statusWebEnabled`/พอร์ต |
| เซิร์ฟเวอร์ไม่รีสตาร์ทเอง | ตรวจ `autoRestartHours`, ดู log `[timesmp] Auto-restart` |
| สั่ง `stop` แล้วเด้งกลับ | เป็นพฤติกรรมปกติ (supervisor) — ใช้ `./stop.sh` |
| `./run.sh` ไม่เปิด tmux | ต้องมี `tmux` ในเครื่อง; ถ้าไม่มีจะรัน foreground แทน |
| อัปเดตม็อดแล้วยังขึ้นมีอัปเดต | ตัวเลขนั้นคือม็อดอื่นบน Modrinth ไม่ใช่ `timesmp.jar` (ดู §6) |
| build ล้มเหลวตอน deploy | `deploy.sh` จะสตาร์ทกลับด้วย jar เดิมให้อัตโนมัติ |

---

## 13. Security notes

- Dashboard ไม่มี token สําหรับการเขียนเศรษฐกิจ แต่ยังกันด้วย CSRF + same-origin + rate limit
- ต้นทางอัปเดตม็อดถูกล็อกฝั่งเซิร์ฟเวอร์ (ผู้เรียกเปลี่ยนไม่ได้)
- อย่า commit token/รหัสลง repo — เก็บใน config ที่ไม่ถูก track
- ควรหมุน (rotate) token ที่เคยหลุด และไม่โพสต์ในแชท