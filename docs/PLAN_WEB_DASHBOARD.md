# แผนงาน: หน้าเว็บสถานะเซิร์ฟเวอร์ (ผู้เล่น / กิจกรรม / CPU-RAM)

> สถานะ: **วางแผนเท่านั้น ยังไม่ลงมือ** (2026-12-01)
> เป้าหมาย: หน้าเว็บง่าย ๆ หน้าเดียว อ่านอย่างเดียว (read-only) ใช้ดูสถานะสดของ Time SMP

---

## 1) ต้องการเห็นอะไร

| ส่วน | ข้อมูล |
| :--- | :--- |
| จำนวนผู้เล่นแต่ละโลก | โลกไหนมีกี่คน ใครบ้าง (lobby / main / find / โลกอื่น) |
| ผู้เล่นทำอะไรอยู่ | กำลังเดิน/ขุด/วางบล็อก/ต่อสู้/ตกปลา/แชท/ใช้คำสั่ง/นอน/นั่งเรือ/AFK |
| ผู้เล่นอยู่ไหน | โลก, พิกัด x/y/z, ไบโอม, อยู่ในเขตใคร/ wilderness, ระยะจากจุดเกิดโลก |
| เซิฟส่วนไหนกิน CPU/RAM | JVM รวม, heap/non-heap, RSS, CPU ของ thread กลุ่มต่าง ๆ, tick time ต่อโลก, จำนวน chunk/entity ต่อโลก, process ของ service อื่น (java/node) |
| สถานะรวม | TPS, MSPT, uptime, จำนวนผู้เล่นทั้งหมด, ping/health/food ของผู้เล่น |

---

## 2) สถาปัตยกรรมที่แนะนำ (ทำในม็อด)

### 2.1 ภาพรวม

```
Minecraft Server Thread
  └─ StatusCollector (ทุก 1 วินาที)
        ├─ อ่านข้อมูลจาก server/level/player/region
        ├─ วัดเวลา tick ต่อโลก (START_LEVEL_TICK / END_LEVEL_TICK)
        ├─ อ่าน JVM metrics (MemoryMXBean, ThreadMXBean, OperatingSystemMXBean)
        ├─ อ่าน /proc/self/statm (RSS) + /proc/<pid>/stat (process อื่น)
        └─ สร้าง StatusSnapshot (immutable) เก็บใน AtomicReference

HTTP Thread (JDK com.sun.net.httpserver.HttpServer)
  ├─ GET /            → หน้า HTML + CSS + JS (ไฟล์เดียว/ไม่ต้อง build)
  ├─ GET /api/status  → JSON จาก snapshot ล่าสุด
  └─ GET /healthz     → 200 OK
```

- ใช้ `com.sun.net.httpserver.HttpServer` ที่มีใน JDK — **ไม่เพิ่ม dependency ใหม่**
- HTTP ทำงานนอก server thread อ่าน snapshot ล่าสุดเท่านั้น ไม่เรียก game API จาก HTTP thread
- เปิด/ปิดตาม lifecycle: `ServerLifecycleEvents.SERVER_STARTED` / `SERVER_STOPPING`
- bind ค่าเริ่มต้น `127.0.0.1` เท่านั้น (ดูข้อ 7 ความปลอดภัย)

### 2.2 ทำไมไม่ใช้ Node sidecar / อ่าน tmux console

- การอ่าน console (`list`, `/worlds`, `/data get ...`) ต้อง parse ข้อความ ซึ่งเปราะและช้ากว่า
- Node sidecar ต้องมี process เพิ่ม + ช่องทางสื่อสารกับม็อด (RCON/ไฟล์) + จัดการ auth เอง
- ม็อดมีข้อมูลจริงครบที่สุด (ตำแหน่ง, ไบโอม, เขต, กิจกรรม, tick time ต่อโลก) และเพิ่ม HTTP server ได้โดยไม่ต้องพึ่งบริการอื่น

> ทางเลือกสำรอง (ถ้าไม่ต้องการแก้ม็อด): Node poller อ่าน `/proc` + ส่งคำสั่งผ่าน tmux/RCON
> แต่จะได้ข้อมูลกิจกรรม/ตำแหน่งแบบหยาบ và ต้องแก้ parser เมื่อข้อความเกมเปลี่ยน — **ไม่แนะนำ**

---

## 3) ข้อมูลและวิธีเก็บ

### 3.1 ผู้เล่น + โลก

- วน `server.getAllLevels()` → `level.players()`
- ชื่อโลกให้ใช้ helper กลางตัวเดียวกับ Tab list (ปัจจุบัน `TabListManager.worldName` เป็น private)
  - แยกเป็น `WorldLabels.label(Level)` ใช้ร่วมกันทั้ง Tab list และ dashboard
  - `timesmp:lobby` → `lobby`, `minecraft:overworld` → `main`, อื่น ๆ → path
- ต่อผู้เล่น:
  - `player.blockPosition()` → x/y/z
  - `level.getBiome(pos).unwrapKey()` → biome id
  - `player.connection.latency()` → ping (ms)
  - `player.getHealth()`, `player.getFoodData().getFoodLevel()`
  - `player.gameMode()` / `gameMode.getGameModeForPlayer()`
  - `player.level().dimension().identifier()` → world id
  - ระยะจาก `level.getRespawnData().pos()` (spawn ของโลกนั้น)
- เขตที่ดิน:
  - `regions.cellIdAt(level, x, z)` → cell id
  - `regions.get(cellId)` → `CellData` (ownerName / members)
  - แสดง "เขตของ <owner>" หรือ " wilderness" (เฉพาะโลกที่ claimable)
- จำนวนผู้เล่นต่อโลก = `level.players().size()` (โลกที่ยังไม่โหลดจะไม่แสดง หรือแสดงสถานะ unloaded จาก `WorldManager.snapshot()`)

### 3.2 กิจกรรมผู้เล่น (PlayerActivityTracker)

ลงทะเบียน Fabric event ที่มีอยู่แล้วในโปรเจกต์:

| Event | ใช้ทำอะไร |
| :--- | :--- |
| `PlayerBlockBreakEvents.AFTER` | ขุดบล็อกอะไร |
| `UseBlockCallback` | ใช้/เปิดบล็อก (หีบ, เตา, ประตู, crafting table ฯลฯ) |
| `UseItemCallback` | ใช้ไอเท็ม (อาหาร, ยา, เบ็ดตกปลา, ...) |
| `AttackEntityCallback` | โจมตี mob/ผู้เล่น |
| `ServerLivingEntityEvents.AFTER_DAMAGE` | ถูกโจมตี/ได้รับดาเมจ |
| `ServerLivingEntityEvents.AFTER_DEATH` | ตาย / kill |
| `ServerMessageEvents.CHAT_MESSAGE` | แชท |
| `ServerMessageEvents.COMMAND_MESSAGE` | ใช้คำสั่ง (เก็บแค่ชื่อคำสั่ง ไม่เก็บ argument ที่ละเอียดอ่อน) |
| `ServerPlayConnectionEvents.JOIN/DISCONNECT` | เข้า/ออก |
| tick ทุก 1 วินาที | ตรวจการเคลื่อนที่, นอน, ขี่เรือ/ม้า, elytra, AFK |

การแปลงเป็นข้อความ "กำลังทำอะไร":

| สถานะ | เงื่อนไข |
| :--- | :--- |
| `เสียชีวิต` | ตายภายใน 10 วินาที |
| `นอนหลับ` | `player.isSleeping()` |
| `AFK` | ไม่ขยับและไม่มี action เกิน `statusActivityAfkSeconds` (ค่าเริ่มต้น 120s) |
| `ตกปลา` | ใช้เบ็ดตกปลาภายใน 10 วินาที |
| `ขี่เรือ/ม้า/ minecart` | `player.getVehicle() != null` |
| `ต่อสู้: <entity>` | โจมตี/ถูกโจมตีภายใน 5 วินาที |
| `ขุด: <block>` | block break ภายใน 5 วินาที |
| `วาง/ใช้: <block>` | use block ภายใน 5 วินาที |
| `ใช้: <item>` | use item ภายใน 5 วินาที |
| `แชท` | chat ภายใน 10 วินาที |
| `ใช้คำสั่ง /...` | command ภายใน 10 วินาที |
| `เดิน/วิ่ง/ว่ายน้ำ/บิน` | ระยะเคลื่อนที่ต่อวินาที + flag ของผู้เล่น |
| `อยู่เฉย ๆ` | ไม่มีอะไรข้างบน |

เก็บประวัติย้อนหลัง 5 actions ต่อผู้เล่น (ring buffer ในหน่วยความจำ) เพื่อแสดง "ล่าสุด" ในหน้ารายละเอียด

> ข้อจำกัด: การคราฟต์/ enchant / ค้าขาย อาจไม่ detectable ตรง ๆ โดยไม่เพิ่ม hook ลึก — แผนนี้จะแสดงเป็น "เปิด crafting table / ใช้ enchanting table / ใช้ villager" จาก use block แทน

### 3.3 CPU / RAM

แยกเป็น 3 ระดับ เพื่อตอบคำถาม "เซิฟส่วนไหนกิน":

1. **JVM รวม**
   - heap used/committed/max, non-heap, GC count/time (`MemoryMXBean`, `GarbageCollectorMXBean`)
   - process CPU load/time (`com.sun.management.OperatingSystemMXBean`)
   - RSS จาก `/proc/self/statm` (Linux)
2. **ภายใน JVM (ต่อ thread group)**
   - `ThreadMXBean.getThreadCpuTime()` sample ทุก 5 วินาที → delta เป็น %
   - จัดกลุ่มตามชื่อ thread: `Server thread`, `Netty Server IO`, `C2ME`, `Worker-Main`, `ForkJoinPool`, `GC`, `pool-*`, `Reference Handler`, ฯลฯ
   - แสดง top 10 กลุ่มที่กิน CPU สูงสุด (บอกได้ว่า chunk gen / netty / server tick กินเท่าไร)
3. **ต่อโลก (โลกไหนหนัก)**
   - วัดเวลา tick ด้วย `ServerTickEvents.START_LEVEL_TICK` / `END_LEVEL_TICK` (มีใน Fabric API v1)
   - เก็บค่าเฉลี่ย 100 ticks ล่าสุด + ค่าล่าสุด (ms)
   - `level.getChunkSource().getLoadedChunksCount()` → จำนวน chunk ที่โหลด
   - จำนวน entity: นับจาก `level.getAllEntities()` แบบสุ่มทุก 5 วินาที (มีค่าใช้จ่าย O(n) → จำกัด/ไม่ทำถ้า entity เยอะ)
4. **Process ระดับเครื่อง (ถ้าเปิด `statusHostProcesses`)**
   - อ่าน `/proc/<pid>/stat` + `/proc/<pid>/status` ของ process ที่ user เดียวกัน
   - แสดง `java` (MC), `node` (TMSystem/tmgit), process อื่น ๆ: CPU %, RSS
   - ใช้ตอบคำถาม "service ไหนกินเครื่อง" (ไม่ใช่ RAM ต่อม็อด)

> **ข้อจำกัดที่ต้องบอกผู้ใช้:** Java ไม่มีทางวัด RAM แยกต่อม็อด/ต่อโลกได้ใน runtime
> สิ่งที่ให้ได้คือ JVM รวม + thread CPU + tick time/chunk/entity ต่อโลกเป็น proxy
> ถ้าต้องการ profile ลึกจริงต้องใช้ Spark (หรือ heap dump) ซึ่งเป็นงานคนละส่วน

### 3.4 TPS / MSPT

- `server.getAverageTickTimeNanos()` → MSPT เฉลี่ย
- `server.getTickTimesNanos()` → ค่า tick ล่าสุด (ทำ p95 ได้)
- TPS = `min(20, 1000 / max(mspt, 0.001))` (หรือนับ tick จริงใน 1 วินาที)
- uptime = `System.nanoTime()` เทียบกับเวลา start

---

## 4) API + ตัวอย่าง JSON

`GET /api/status` (ตัวอย่าง):

```json
{
  "ts": 1764570000000,
  "server": {
    "uptimeSec": 12345,
    "tps": 19.98,
    "mspt": 3.2,
    "msptP95": 5.1,
    "playersOnline": 3,
    "heapUsedMb": 1024,
    "heapCommittedMb": 2048,
    "heapMaxMb": 6144,
    "nonHeapMb": 180,
    "rssMb": 3300,
    "cpuPercent": 12.5,
    "gcCount": 12,
    "gcTimeMs": 340
  },
  "threads": [
    { "group": "Server thread", "cpuPercent": 8.1, "state": "RUNNABLE" },
    { "group": "C2ME", "cpuPercent": 2.4, "state": "RUNNABLE" },
    { "group": "Netty Server IO", "cpuPercent": 0.3, "state": "RUNNABLE" }
  ],
  "processes": [
    { "name": "java", "pid": 26865, "cpuPercent": 41.2, "rssMb": 5230 },
    { "name": "node", "pid": 572, "cpuPercent": 0.4, "rssMb": 35 }
  ],
  "worlds": [
    { "id": "timesmp:lobby", "label": "lobby", "players": 1, "mspt": 0.4, "chunks": 256, "entities": 42 },
    { "id": "minecraft:overworld", "label": "main", "players": 2, "mspt": 2.7, "chunks": 1024, "entities": 380 }
  ],
  "players": [
    {
      "name": "KOPEKUP",
      "world": "lobby",
      "worldId": "timesmp:lobby",
      "x": 0, "y": -62, "z": 0,
      "biome": "minecraft:the_void",
      "claim": null,
      "health": 20.0,
      "food": 20,
      "pingMs": 23,
      "gameMode": "SURVIVAL",
      "onlineSec": 812,
      "afkSec": 0,
      "doing": "เดินสำรวจ",
      "lastAction": { "type": "break", "detail": "minecraft:stone", "agoSec": 4 },
      "recent": [
        { "type": "break", "detail": "minecraft:stone", "agoSec": 4 },
        { "type": "move", "detail": "walk", "agoSec": 1 }
      ]
    }
  ]
}
```

- `claim` = `null` (wilderness) หรือ `{ "owner": "...", "id": "x,z" }`
- ถ้าผู้เล่นไม่มีสิทธิ์/ไม่ใช่แอดมิน ไม่ต้องแสดงพิกัดละเอียด? — ดูข้อ 7

---

## 5) หน้าเว็บ (ง่าย ๆ หน้าเดียว)

ไฟล์เดียว `src/main/resources/web/status.html` (หรือใน `StatusHttpServer` เป็น string) ใช้ vanilla JS + CSS ไม่มี framework:

```
┌──────────────────────────────────────────────────────────┐
│  Time SMP • สถานะสด           ● อัปเดต 2 วิที่แล้ว       │
│  TPS 19.98  MSPT 3.2ms  CPU 12%  RAM 1.0/6.0GB  uptime  │
├──────────────────────────────────────────────────────────┤
│  โลก            ผู้เล่น   MSPT   chunk   entity          │
│  lobby             1      0.4     256      42            │
│  main              2      2.7    1024     380            │
├──────────────────────────────────────────────────────────┤
│  ผู้เล่น                                                  │
│  ┌────────────────────┐  ┌────────────────────┐          │
│  │ KOPEKUP            │  │ TAT                │          │
│  │ lobby (0,-62,0)    │  │ main (120,68,-40)  │          │
│  │ กำลัง: เดินสำรวจ   │  │ กำลัง: ขุดหิน      │          │
│  │ ping 23 • AFK 0s   │  │ ping 41 • AFK 0s   │          │
│  └────────────────────┘  └────────────────────┘          │
├──────────────────────────────────────────────────────────┤
│  Thread CPU: Server 8.1% • C2ME 2.4% • Netty 0.3%        │
│  Process: java 41% / 5.2GB • node 0.4% / 35MB            │
└──────────────────────────────────────────────────────────┘
```

พฤติกรรม:
- `fetch('/api/status')` ทุก 2 วินาที (ค่า config)
- ถ้า fetch fail → แสดง "ขาดการเชื่อมต่อ" และคงข้อมูลล่าสุด
- ไม่มีปุ่มสั่งการใด ๆ (read-only)
- รองรับมือถือ (CSS grid/flex)
- ภาษาไทยเป็นหลัก, ชื่อ world/block เป็น id อังกฤษ

---

## 6) Config ที่จะเพิ่ม (`config/timesmp/timesmp.properties`)

| Key | ค่าเริ่มต้น | ความหมาย |
| :--- | :--- | :--- |
| `statusWebEnabled` | `false` | เปิด HTTP dashboard (เปิดเมื่อพร้อม) |
| `statusWebBind` | `127.0.0.1` | ที่อยู่ที่ bind (อย่าใช้ 0.0.0.0 โดยไม่ตั้งใจ) |
| `statusWebPort` | `8765` | พอร์ต (เช็กว่าว่าง) |
| `statusWebToken` | (ว่าง) | ถ้าไม่ว่าง ต้องส่ง `?token=` หรือ header `X-Status-Token` |
| `statusRefreshMs` | `2000` | รอบ refresh ของหน้าเว็บ |
| `statusSnapshotMs` | `1000` | รอบเก็บ snapshot |
| `statusActivityAfkSeconds` | `120` | เริ่มนับ AFK |
| `statusEntitySampleSeconds` | `5` | รอบนับ entity ต่อโลก |
| `statusHostProcesses` | `true` | อ่าน CPU/RAM ของ process อื่นในเครื่อง |

- เพิ่มใน `ClaimMapConfig` (parse + save) และ `timesmp.properties`
- ค่า default ปิดไว้ก่อน เพื่อความปลอดภัย; เปิดหลังทดสอบ

---

## 7) ความปลอดภัย

- bind `127.0.0.1` เป็นค่าเริ่มต้น → เข้าจากภายนอกไม่ได้
- วิธีดูจากเครื่องตัวเอง: `ssh -L 8765:127.0.0.1:8765 server@<host>` แล้วเปิด `http://127.0.0.1:8765/`
- ถ้าจะเปิดสาธารณะ:
  - ใส่ `statusWebToken` และ/หรือทำ reverse proxy ผ่าน TMSystem (มี auth อยู่แล้ว) ที่ path `/status`
  - เปิด firewall เฉพาะพอร์ตที่ต้องการ
  - อย่าเปิด 0.0.0.0 ตรง ๆ
- endpoint เป็น read-only: ไม่มีคำสั่ง, ไม่มี upload, ไม่มี WebSocket
- ไม่ส่งข้อมูล IP ของผู้เล่น; UUID อาจส่งได้ (มีอยู่แล้วในระบบ) หรือตัดออกก็ได้
- จำกัด request rate ต่อ IP (เช่น 10 req/s) กัน abuse
- escape JSON/HTML ให้ถูกต้อง; ไม่รับ input จาก query ยกเว้น token

---

## 8) Performance budget

- Collector ทำงานใน `END_SERVER_TICK` ทุก 1 วินาที → เป้า < 1 ms ต่อรอบ
- หลีกเลี่ยงการวน entity ทุก tick; นับ entity ทุก 5 วินาที และมีเพดาน (เช่น 20,000 ตัว)
- `ThreadMXBean` sampling ทุก 5 วินาที (ไม่ใช่ทุก tick)
- HTTP ทำงานนอก server thread; สร้าง JSON cache ต่อ snapshot (ไม่ serialize ซ้ำทุก request)
- snapshot เป็น immutable record → HTTP อ่านได้โดยไม่ต้อง lock
- ถ้า MSPT สูงกว่า threshold (เช่น 40ms) ให้ข้ามการนับ entity รอบนั้น
- ปิด dashboard ได้ด้วย config โดยไม่ต้องแก้โค้ด

---

## 9) ไฟล์ที่จะเพิ่ม/แก้

| ไฟล์ | งาน |
| :--- | :--- |
| `src/main/java/studio/timeandtime/claimmap/status/StatusCollector.java` | เก็บ snapshot ทุก 1 วิ (server thread) |
| `.../status/StatusSnapshot.java` | record/immutable data model |
| `.../status/StatusHttpServer.java` | JDK HttpServer + routing + token + rate limit |
| `.../status/PlayerActivityTracker.java` | ลงทะเบียน Fabric events + activity/AFK |
| `.../status/HostMetrics.java` | `/proc` reader (self + same-user processes) |
| `.../status/ThreadMetrics.java` | ThreadMXBean CPU sampling |
| `.../world/WorldLabels.java` (หรือ utility กลาง) | ชื่อ world ใช้ร่วมกับ TabListManager |
| `src/main/resources/web/status.html` | หน้าเว็บ (HTML+CSS+JS) |
| `src/main/java/studio/timeandtime/claimmap/ClaimMap.java` | wire-up + lifecycle start/stop |
| `src/main/java/studio/timeandtime/claimmap/ClaimMapConfig.java` | config keys ใหม่ |
| `config/timesmp/timesmp.properties` | ค่า live |

> ไม่ต้องเพิ่ม mixin สำหรับงานนี้ (ใช้ event/API ที่มีอยู่) — ยกเว้นถ้าต้องการวัดเวลา tick ต่อโลกแบบละเอียดกว่าระดับ event ซึ่ง `START_LEVEL_TICK`/`END_LEVEL_TICK` พอแล้ว

---

## 10) แผนลงมือเป็นเฟส

### Phase 1 — MVP (แนะนำทำก่อน)
1. `StatusSnapshot` + `StatusCollector` (ผู้เล่น/โลก/ตำแหน่ง/TPS/MSPT/JVM RAM/CPU)
2. `StatusHttpServer` + `/api/status` + `/healthz` + หน้า HTML ง่าย ๆ
3. Config + เปิดใช้แบบ localhost
4. ทดสอบ 0 ผู้เล่น / 1 ผู้เล่น / วาร์ปข้ามโลก

### Phase 2 — กิจกรรม + ทรัพยากรละเอียด
1. `PlayerActivityTracker` (ขุด/วาง/ต่อสู้/แชท/คำสั่ง/ตกปลา/นอน/ขี่/AFK)
2. per-world tick time + chunk/entity count
3. thread-group CPU + host process table
4. แสดง claim/biome/health/food/ping

### Phase 3 — เสริม (ถ้าต้องการ)
1. Reverse proxy ผ่าน TMSystem + auth (path `/status`)
2. กราฟย้อนหลัง (เก็บ JSONL/SQLite 1 นาที/จุด) + หน้า history
3. แจ้งเตือน (MSPT สูง, RAM ใกล้เต็ม, ผู้เล่น AFK นาน)
4. ปุ่ม/คำสั่งแอดมิน (ไม่ทำในหน้า public)

---

## 11) ทดสอบ

- `curl -s http://127.0.0.1:8765/api/status | python3 -m json.tool` → JSON ถูกต้อง
- เปิดหน้าเว็บ ดู auto-refresh, ตัวเลขตรงกับ `list` และตำแหน่งในเกม
- join/quit/วาร์ป lobby ↔ main ↔ find → จำนวนคนแต่ละโลกเปลี่ยนภายใน 2 วิ
- ขุด/วาง/โจมตี/แชท/ใช้คำสั่ง/ตกปลา/นอน/นั่งเรือ → `doing` เปลี่ยนถูก
- ยืนเฉย 2 นาที → ขึ้น AFK
- ดู TPS/MSPT ก่อน/หลังเปิด dashboard → ต้องไม่ต่างอย่างมีนัยสำคัญ
- ทดสอบ bind พอร์ตซ้ำ → เซิร์ฟเวอร์ต้องไม่ crash, log warning แล้วปิด dashboard
- ทดสอบเรียกจากเครื่องอื่น → ต้องถูกปฏิเสธเมื่อ bind 127.0.0.1
- restart เซิร์ฟเวอร์ → ไม่มี ERROR, พอร์ตกลับมา listen

---

## 12) ความเสี่ยง / ข้อจำกัด

| เรื่อง | แนวทาง |
| :--- | :--- |
| RAM ต่อม็อด/ต่อโลกวัดไม่ได้ | แสดง JVM รวม + thread CPU + tick/chunk/entity ต่อโลกเป็น proxy และอธิบายในหน้าเว็บ |
| การนับ entity แพง | สุ่มทุก 5 วิ + เพดาน + ข้ามเมื่อ MSPT สูง |
| กิจกรรมบางอย่างตรวจวัดยาก (craft/enchant/trade) | แสดงจากการใช้บล็อกที่เกี่ยวข้องแทน |
| พอร์ตชนกับ service อื่น | ตั้งค่าได้ + log warning ไม่ crash |
| ข้อมูลผู้เล่นเป็น privacy | bind localhost, token, reverse proxy auth, ไม่แสดง IP |
| JDK HttpServer กับ classloader ของ Fabric | ใช้ thread แยก + หยุดใน `SERVER_STOPPING`, ไม่โหลดคลาสเกมจาก HTTP thread |
| หน้าเว็บ stale | แสดงเวลาอัปเดตล่าสุด + สถานะเชื่อมต่อ |

---

## 13) สิ่งที่ไม่ทำในแผนนี้

- ไม่ทำ client mod / ไม่ต้องติดตั้งอะไรฝั่งผู้เล่น
- ไม่ทำหน้าเว็บแบบสั่งการ (kick/ban/give/console) — read-only เท่านั้น
- ไม่ทำระบบ login แยกถ้าไม่จำเป็น (ใช้ localhost/token/reverse proxy)
- ไม่เพิ่ม dependency ภายนอก (ไม่ใช้ Express/React)
- ไม่เก็บประวัติระยะยาวใน Phase 1 (เก็บใน memory เท่านั้น)

---

## 14) คำถามที่ต้องยืนยันก่อนลงมือ

1. อยากให้เปิดพอร์ตสาธารณะเลย หรือดูผ่าน SSH tunnel / TMSystem proxy?
2. ต้องการข้อมูลละเอียดแค่ไหน: พิกัดจริงของผู้เล่นทุกคน หรือแค่โลก/พื้นที่ (เขต)?
3. "CPU/RAM ของเซิฟส่วนไหน" หมายถึง (ก) JVM/thread ภายในเกม, (ข) โลกแต่ละโลก, หรือ (ค) process ทั้งเครื่อง (java/node)?
4. ต้องการกราฟย้อนหลังหรือแค่ค่าสด?
5. ภาษาในหน้าเว็บ: ไทยล้วน / ไทย+อังกฤษ?
