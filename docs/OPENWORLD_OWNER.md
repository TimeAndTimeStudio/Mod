# Time SMP Open World — คู่มือผู้ดูแลและเจ้าของเซิร์ฟเวอร์

คู่มือนี้สำหรับคนที่ดูแลเซิร์ฟเวอร์แบรนด์ **Open World** โดยตรง
(ติดตั้ง, ตั้งค่า, คิว, ประสิทธิภาพ, แก้ปัญหา)

> ผู้เล่นทั่วไปอ่าน [OPENWORLD_PLAYER.md](OPENWORLD_PLAYER.md) · ภาพรวมแบรนด์และคิว: [OPENWORLD.md](OPENWORLD.md)

---

## 1. ติดตั้งครั้งแรก

```bash
git clone https://github.com/TimeAndTimeStudio/Mod && cd Mod
git checkout timesmp-openworld
./setup.sh                 # ติดตั้งที่ $HOME/mcserver-openworld
# หรือ
./setup.sh /srv/mcow       # กำหนดโฟลเดอร์เอง
```

ตัวแปรที่ปรับได้:

| ตัวแปร | ค่าเริ่มต้น | ความหมาย |
| :--- | :--- | :--- |
| `RAM` | ถาม (2) | แรมของ JVM เช่น `4G` |
| `MAX_PLAYERS` | `25` | จำนวนผู้เล่นสูงสุดใน `server.properties` |
| `VIEW_DISTANCE` | `8` | ระยะมองเห็น (chunk) |
| `SIM_DISTANCE` | `5` | ระยะจำลอง (chunk) |
| `SERVER_DIR` | `$HOME/mcserver-openworld` | โฟลเดอร์ติดตั้ง |
| `FORCE` | `0` | `1` = เขียนทับของเดิม |
| `MOD_URL` | release `openworld-latest` | แหล่งไฟล์ม็อด |

`setup.sh` จะติดตั้งให้:

- Fabric server + Fabric API
- ม็อด Time SMP Open World (`timesmp-openworld.jar`)
- lithostitched + tectonic (สร้างโลก) และ modo.zip (ม็อดประสิทธิภาพ)
- โลก `worlds/lobby` จาก `world-lobby-2026-11-17.zip`
- `world/world.json` = survival + random spawn 2500
- `server.properties` สำหรับเปิดสาธารณะ
- `run.sh` / `stop.sh` (tmux session `mcow`)

---

## 2. เปิด / หยุด / ดูคอนโซล

```bash
./run.sh                 # เปิด (detached, tmux session mcow)
tmux attach -t mcow      # ดูคอนโซล (ออก: Ctrl+B แล้ว D)
./stop.sh                # หยุดถาวร (ไม่รีสตาร์ท)
```

- `stop` เฉย ๆ ในคอนโซล = supervisor สตาร์ทกลับให้ (ใช้รีสตาร์ท)
- `./stop.sh` = หยุดจริง
- ถ้าเซิร์ฟเวอร์อื่นใช้ tmux session `mc` อยู่แล้ว ไม่ชนกัน เพราะแบรนด์นี้ใช้ `mcow`

---

## 3. ตั้งค่าหลัก

ไฟล์: `config/timesmp/timesmp.properties`

### คิว

```properties
loginQueueEnabled=true
loginQueueMaxPlayers=0      # 0 = ใช้ max-players
loginQueueNoticeSeconds=10
loginQueueWaitMinutes=30
```

> `loginQueueMaxPlayers` ต้องไม่เกิน `max-players` ใน `server.properties`
> ไม่เช่นนั้นเซิร์ฟเวอร์จะปฏิเสธก่อนถึงคิว

### รีสตาร์ทอัตโนมัติ

```properties
autoRestartEnabled=true
autoRestartHours=6
autoRestartWarnSeconds=60
```

### ระยะมองเห็นแบบไดนามิก

```properties
dynamicDistanceEnabled=true
dynamicDistanceMaxView=12
dynamicDistanceCheckSeconds=10
```

เพดานตามจำนวนคน: 12 (≤5 คน) → 10 (≤12) → 8 (≤24) → 6 (>24)
ลดลงอีกถ้า MSPT สูง

### ล้างไอเท็มบนพื้น

```properties
itemClearEnabled=true
itemClearSeconds=300
itemClearWarnings=60,30,10,5
```

### อัปเดตม็อดจากหน้าเว็บ

```properties
statusModUpdateEnabled=true
statusModUpdateUrl=https://github.com/TimeAndTimeStudio/Mod/releases/download/openworld-latest/timesmp-openworld.jar
```

---

## 4. server.properties ที่ควรใช้

```properties
max-players=25
online-mode=false
enforce-secure-profile=false
white-list=false
difficulty=hard
pvp=true
view-distance=8
simulation-distance=5
entity-broadcast-range-percentage=60
network-compression-threshold=256
sync-chunk-writes=false
spawn-protection=0
```

- `max-players` คือเพดานจริงของเซิร์ฟเวอร์ คิวอยู่ข้างหน้ามัน
- `spawn-protection=0` เพื่อให้ทุกที่ในโลกสร้างได้
- `sync-chunk-writes=false` ลด disk stall (ยอมเสี่ยงมากขึ้นถ้าไฟดับ)

---

## 5. หน้าสถานะ

```bash
curl -s http://127.0.0.1:8010/healthz
curl -s http://127.0.0.1:8010/api/status | jq '.server, .queue'
```

`/api/status` มีก้อน `queue`:

```json
"queue": { "enabled": true, "waiting": 3, "cap": 25 }
```

หน้าเว็บหลัก: `http://<ip>:8010/` (ภาพรวม, เศรษฐกิจ, ค่าธรรมเนียม, คลัง, ม็อด & อัปเดต)

---

## 6. ประสิทธิภาพบนเครื่องเล็ก

ค่าที่แนะนำเมื่อเครื่อง 4 core / 8 GB:

| ค่า | แนะนำ |
| :--- | :--- |
| `-Xms` / `-Xmx` | `2G` / `3G` |
| `max-players` | 25 |
| `view-distance` | 8 (ไดนามิกจะลดเองเมื่อหนัก) |
| `simulation-distance` | 5 |
| `entity-broadcast-range-percentage` | 60 |
| `itemClearSeconds` | 300 |
| `worldScanSeconds` | 300 |

แนวทาง: ให้ `simulation-distance` ต่ำกว่า `view-distance` เสมอ และอย่าตั้ง
`view-distance` เกิน 10 บนเครื่อง 4 core เพราะค่าใช้จ่ายต่อ chunk คูณตามจำนวนผู้เล่นที่อยู่ใกล้

---

## 7. แก้ปัญหา

### เข้าไม่ได้ ขึ้นว่าเซิร์ฟเวอร์เต็มทั้งที่คิวเปิด

- ตรวจว่า `loginQueueEnabled=true` และ `max-players` ไม่ถูกแก้ระหว่างรัน
- ถ้าอยู่หลัง proxy (เช่น Velocity) ให้ตรวจว่าคำตอบเต็มมาจาก proxy ไม่ใช่เซิร์ฟเวอร์นี้

### คิวค้าง ไม่มีใครได้เข้า

- ดู `waiting` กับ `playersOnline` ใน `/api/status`
- ถ้าคนออนไลน์ต่ำกว่าเพดานแต่คิวไม่เดิน ให้ดู log ว่ามี `Could not admit ... from the queue`
- ผู้เล่นที่ปิดเกมระหว่างรอจะถูกปล่อยจากคิวอัตโนมัติ (ไม่กินที่)

### TPS ตก

1. ดู `mspt` ใน `/api/status`
2. ลด `view-distance` หรือ `entity-broadcast-range-percentage`
3. ลด `max-players` (คิวจะเริ่มทำงาน)
4. ตรวจ mob farm: `/kill @e[type=item]` ผ่านคำสั่งของ OP หรือรอ item clear

### `/home` ใช้ไม่ได้

- บ้านชุดเดียว (ไม่มีแยกมิติ) ถ้าย้ายมาจากแบรนด์หลัก บ้านจะอยู่คนละโลก
  ให้ผู้เล่น `/sethome` ใหม่

### Nether/End ใช้ไม่ได้

- ถูกต้อง ปิดพอร์ทัลทั้งคู่ ถ้าอยากได้ในอนาคตต้องเพิ่มระบบกลับมา

### อยากเปลี่ยนเพดานคน

1. แก้ `max-players` ใน `server.properties`
2. รีสตาร์ท (supervisor: พิมพ์ `stop` แล้วรอ)
3. ถ้าตั้ง `loginQueueMaxPlayers` ไว้ ให้แก้ให้สอดคล้อง

---

## 8. ข้อมูลที่ถูกบันทึก

| ไฟล์ | เนื้อหา |
| :--- | :--- |
| `config/timesmp/accounts.json` | บัญชีและรหัสผ่าน (PBKDF2) |
| `config/timesmp/economy.json` | ยอดเงินและประวัติ |
| `config/timesmp/auctions.json` | รายการประมูล |
| `config/timesmp/orders.json` | ออเดอร์รับซื้อ |
| `config/timesmp/mailbox.json` | ของในกล่องจดหมาย |
| `config/timesmp/homes.json` | บ้านผู้เล่น (ชุดเดียว) |

> ไม่มี `regions.json` ในแบรนด์นี้ เพราะไม่มีระบบที่ดิน

---

## 9. สำรองข้อมูล

```bash
# สำรองทั้งเซิร์ฟเวอร์ (หยุดก่อนเพื่อความชัวร์)
./stop.sh
tar czf backup-$(date +%F).tar.gz world worlds config mods server.properties
./run.sh
```

ไฟล์ที่ต้องสำรองจริง: `world/`, `worlds/`, `config/timesmp/`

---

## 10. อัปเดตเวอร์ชันม็อด

1. push เข้า `timesmp-openworld` → CI build → release `openworld-latest`
2. กด "อัปเดตม็อด" ที่หน้า `/integrations` (ตั้ง `statusModUpdateUrl` ให้ชี้แบรนด์นี้)
3. รีสตาร์ทเซิร์ฟเวอร์ (`stop` ในคอนโซล)

หรือติดตั้งใหม่ทั้งหมดด้วย `FORCE=1 ./setup.sh /path`
(ระวัง: เขียนทับ `server.properties` และ `world/` — ควรสำรองก่อน)
