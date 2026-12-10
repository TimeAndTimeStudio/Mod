# ระบบโลก เวลา และ Mob — Time SMP (Minecraft 26.3 / Fabric)

เอกสารนี้อธิบายว่าแต่ละโลกของเซิร์ฟเวอร์ **แยกเวลา** และ **แยก mob** กันอย่างไร
รวมถึงสรุปพฤติกรรม/ระบบที่แก้ล่าสุด (จุดเกิด lobby, หลอดอาหาร, การตาย/เกิดใหม่, void safety, Nether/End, whitelist)

---

## 1. ภาพรวมโลก

| โลก | โฟลเดอร์ | Dimension key | เวลา | Mob |
| :--- | :--- | :--- | :--- | :--- |
| Main world | `world/` | `minecraft:overworld` | นาฬิกา vanilla ของโลกหลัก | เกิดปกติ (กลางวันสัตว์ / กลางคืนมอนสเตอร์) |
| Lobby | `worlds/lobby/` | `timesmp:lobby` | นาฬิกาแยก `timeandtime:lobby` (เวลาจริง) | **ไม่เกิด mob เลย** |
| Find | `worlds/find/` | `timesmp:find` | นาฬิกาแยก `timeandtime:find` | เกิดเหมือน main world |

โลกเสริม (`lobby`, `find`) ถูกโหลดโดยมอด `WorldManager` จากโฟลเดอร์ `worlds/<ชื่อ>/` โดยใช้ dimension key `timesmp:<ชื่อ>` และมี dimension type ของตัวเอง

---

## 2. เวลาแยกกันอย่างชัดเจน

### 2.1 Main world — เวลา vanilla
- ใช้นาฬิกาของ `minecraft:overworld` ตามปกติ
- `gamerule advance_time = true` → กลางวัน/กลางคืนเดินตามเวลาเกมปกติ

### 2.2 Lobby — เวลาจริง (Real-world time)
- ใช้ dimension type `timeandtime:lobby` ซึ่งตั้ง `"default_clock": "timeandtime:lobby"` → **นาฬิกาแยกจากโลกอื่นโดยสมบูรณ์**
- มอดตั้ง rate ของนาฬิกา lobby เป็นเวลาจริง:
  `LOBBY_REAL_TIME_RATE = 24000 / (86400 × 20)` → 1 วันในเกม = 24 ชั่วโมงจริง
- ดึงเวลาจริงจาก API (ค่าใน `config/timesmp/timesmp.properties`):
  - `lobbyRealTime=true`
  - `lobbyTimeZone=UTC+7` (Asia/Bangkok)
  - `lobbyTimeUrl=https://timeapi.io/api/Time/current/zone?timeZone=Asia/Bangkok`
  - `lobbyTimeFallbackUrl=https://www.google.com` (อ่าน HTTP `Date` header สำรอง)
  - `lobbyTimeSyncSeconds=60` (ซิงก์ทุก 60 วินาที)
- **สภาพอากาศ lobby** ก็แยก: `lobbyWeather=true` ดึงจาก Open-Meteo ตามพิกัด `15.656812, 103.588737` ทุก `lobbyWeatherSyncSeconds=600` แล้วสั่ง `weather` กับ **level lobby เท่านั้น** และ re-apply ทุก ~10 วินาที
- ผล: เวลา/สภาพอากาศ lobby ไม่ผูกกับ main world และไม่ผูกกับ find

### 2.3 Find — นาฬิกาแยกของตัวเอง
- ใช้ dimension type `timeandtime:find` ซึ่งตั้ง `"default_clock": "timeandtime:find"`
- กลางวัน/กลางคืนของ find จึงเดินแยกจาก main world และ lobby (ไม่ถูกบังคับด้วยเวลาจริง)

### 2.4 หมายเหตุสำคัญ: gamerule เป็นระดับ server ทั้งหมด (MC 26.3)
ใน 26.3 `ServerLevel.getGameRules()` คืนค่า `MinecraftServer.getGameRules()` — **gamerule มีชุดเดียวทั้งเซิร์ฟเวอร์**
ดังนั้น:
- การแยกเวลา **ไม่ได้** ใช้ gamerule แต่ใช้ **WorldClock + dimension type** ของแต่ละโลก
- ค่าที่ใช้ร่วมทั้งเซิร์ฟเวอร์ตอนนี้: `spawn_mobs=true`, `spawn_monsters=true`, `advance_weather=true`
- `player_movement_check=false`, `elytra_movement_check=false` (ปิดระบบกันบิน)
- ข้อควรระวัง: คำสั่ง `/gamerule` จากโลกไหนก็มีผลทั้งเซิร์ฟเวอร์ (เคยทำให้ `spawn_mobs=false` หลุดไปทั้งเซิร์ฟเวอร์มาแล้ว — แก้โดยให้มอดซ่อมค่ากลับตอน start)

---

## 3. Mob แยกกันตามโลก

### 3.1 Main world — เกิดปกติ
- natural spawning ปกติ (ServerCore ตั้งค่าเป็นค่า vanilla: mobcap/interval/despawn ตาม vanilla, ปิด dynamic/activation-range/breeding-cap)
- กลางวัน: สัตว์ (CREATURE), กลางคืน: มอนสเตอร์ (MONSTER) ตาม `spawn_monsters=true`
- custom spawner ครบ: phantom, pillager patrol, village siege, cat, wandering trader

### 3.2 Find — เกิดเหมือน main world
- ใช้ dimension type `timeandtime:find` ที่มีค่า monster spawn light เหมือน overworld (`monster_spawn_light_level` 0–7, `monster_spawn_block_light_limit` 0)
- ได้ **custom spawner ชุดเดียวกับ main** (แก้จากเดิมที่ส่ง `List.of()` ทำให้ phantom/patrol/trader/cat ไม่เกิด):
  `PhantomSpawner, PatrolSpawner, CatSpawner, VillageSiege, WanderingTraderSpawner`
- gamerule ระดับ server (`spawn_mobs`, `spawn_monsters`) เปิด → mob เกิดเหมือน main
- **จุดเกิดแบบสุ่ม 10000×10000**: `worlds/find/world.json` ตั้ง `random_spawn: true`, `random_spawn_radius: 5000` (±5000 บล็อก) — ผู้เล่นที่เข้า find ครั้งแรกจะถูกสุ่มเกิดในช่วงนี้ (ผู้ที่มีตำแหน่งบันทึกไว้จะกลับจุดเดิม)

### 3.3 Lobby — ไม่มี mob เลย (3 ชั้นป้องกัน)
1. **LobbySpawnMixin** — ยกเลิก `NaturalSpawner.spawnForChunk` เฉพาะ level lobby (ไม่แตะโลกอื่น)
2. **Lobby mob guard** — ทุก 0.5 วินาที (10 ticks) ลบ `Mob` ทุกตัวใน lobby (ทั้ง monster, ambient อย่างค้างคาว และสัตว์ประดับของแมพ)
3. **Difficulty = hard ทุกโลก** (main / find / lobby) — mob ใน lobby ยังถูกบล็อกด้วย mixin + guard
- Lobby ยังใช้ custom spawner เป็น `List.of()` (ไม่มี phantom/patrol/trader)

### 3.4 ไฟล์แมพ lobby ที่ปล่อยใน release
- ตัด entity ที่เป็น mob ออกจากไฟล์แมพแล้ว (เหลือของตกแต่ง: cushion, glow_item_frame, item)
- จุดเกิดในแมพ = `(0, -60, 0)`

---

## 4. สรุปเรื่องที่คุย/แก้ล่าสุด

### 4.1 จุดเกิด lobby — `(0, -60, 0)` ทุกครั้งที่เข้า
- ทุกครั้งที่ join หรือตาย/เกิดใหม่ → teleport ไปจุดเกิด lobby `(0, -60, 0)` (x=0, z=0 เท่านั้น)
- มอดคำนวณจุดยืนปลอดภัยด้วย `WorldManager.findSafeLobbySpawn()`:
  - ใช้จุดเกิดจริงของโลก (level.dat) เป็นหลัก
  - force-load chunk รัศมี 3
  - หาจุดที่มี **พื้นแข็งใต้เท้า + อากาศ 2 ช่อง**
  - **ไม่ fallback เป็น y=64** (ต้นเหตุเดิมที่ผู้เล่นไปโผล่กลางอากาศแล้วตกจากที่สูง)
- **Retry teleport**: ถ้า client ยังโหลด chunk ไม่เสร็จแล้วทิ้ง teleport แรก มอดจะส่งซ้ำทุก 1 วินาที นานสุด 10 วินาที จนผู้เล่นอยู่ในรัศมี 8 บล็อกจากจุดเกิด (ใช้ทั้งตอน join และตอน respawn)

### 4.2 ปัญหาเดิม: เกิดบนฟ้า y=62 (ค่าบวก)
- สาเหตุ: ข้อมูลผู้เล่นยังเก็บตำแหน่งจาก **lobby แมพเก่า** (เช่น `-559.5, 62.85, -223.5`) → เซิร์ฟเวอร์วางผู้เล่นที่พิกัดเดิมกลางอากาศของแมพใหม่ (พื้น -63) แล้วร่วง
- แก้: รีเซ็ตตำแหน่งผู้เล่นที่ค้างใน lobby เป็น `(0.5, -62.0, 0.5)` + retry teleport ข้างต้น

### 4.3 Void safety
- ถ้าผู้เล่นใน lobby ตกลงต่ำกว่าก้นโลก (`y < minY + 0.5`) → teleport กลับจุดเกิดทันที + แจ้งข้อความ

### 4.4 หลอดอาหาร ( Food bar )
- **ทุกโลกหลอดอาหารลดปกติ** — main, lobby และ find ใช้ระบบ hunger ของ vanilla เหมือนกัน
- สาเหตุเดิมที่ lobby อาหารไม่ลด มี 2 ชั้น:
  1. มอดเคยเติมอาหารเป็น 20 ตลอดเวลา → **เอาออกแล้ว**
  2. โลก lobby เป็น difficulty **Peaceful** ซึ่ง `FoodData.tick()` จะไม่ลด hunger → **เปลี่ยนเป็น Normal แล้ว**
- ตรวจสอบแล้ว: `execute in timesmp:lobby run difficulty` → `The difficulty is Hard` (ทุกโลก hard)
- ใน lobby แม้อาหารจะลดจนถึง 0 ก็ **ไม่ตายเพราะความหิว** เพราะมอดยกเลิก damage ทั้งหมดใน lobby (`ALLOW_DAMAGE` → false เมื่ออยู่ใน lobby)
- **ระบบอาหารเป็น vanilla เดิมทั้งหมด** — ยืนนิ่ง = หลอดไม่ลด (0/วินาที) เพราะไม่มี passive drain; หลอดลดจาก exhaustion: เดิน 0.01/บล็อก, sprint 0.1/บล็อก, กระโดด 0.05 (sprint 0.2), โจมตี 0.1, ขุด 0.005, regen +6 ต่อ 1 HP; 4 exhaustion = 1 saturation (ถ้ามี) แล้วจึงเป็น food

### 4.5 ตาย/เกิดใหม่ → lobby
- ผู้เล่นตายแล้ว respawn ไป lobby เสมอ (ถ้ามีโลก lobby)
- lobby ถูก preload ตั้งแต่เปิดเซิร์ฟเวอร์และไม่ถูก auto-unload (`worldIdleUnloadSeconds=0`) — ความช้าที่เห็นส่วนใหญ่คือ client โหลด chunk ของแมพ
- retry teleport (ข้อ 4.1) กันการเกิดบนฟ้า/ค้างระหว่างโหลด

### 4.6 Nether และ End แยกตามโลก
- **ไม่มีสวิตช์ใน `setting.json` แล้ว** — ไฟล์นั้นเหลือแค่ค่า backup
- **main world** ใช้เนเธอร์/เอนด์ **แบบ vanilla ที่แชร์ทั้งเซิร์ฟเวอร์** (`minecraft:the_nether` / `minecraft:the_end`)
  สวิตช์อยู่ที่ `world/world.json`:
  ```json
  { "nether": false, "end": false }
  ```
- **โลกที่มอดจัดการ (lobby, find, โลกใหม่) มีเนเธอร์/เอนด์ของตัวเองได้ แยกจาก main และแยกจากกัน**:
  - เนเธอร์ของโลก `<ชื่อ>` = `timesmp:<ชื่อ>_nether`
  - เอนด์ของโลก `<ชื่อ>` = `timesmp:<ชื่อ>_end`
  - สวิตช์อยู่ที่ `world.json` ของโลกนั้น ๆ (เดียวกันกับ gamemode/random_spawn)
  - เปิดแล้ว portal ในโลกนั้นจะพาไปมิติของโลกนั้น ไม่ปนกับ main หรือโลกอื่น
  - ถ้าปิด (ค่าเริ่มต้น) = ประตูใช้ไม่ได้ (บล็อกเหมือนเดิม)
- คีย์ที่รองรับใน `world.json`: `gamemode`, `random_spawn`, `random_spawn_radius`, `nether`, `end`
  (เนเธอร์/เอนด์รับ `nether`/`the_nether`/`allow_nether` และ `end`/`the_end`/`allow_end`)
- ค่าเริ่มต้น = **ปิดทุกโลก**
- ออกจากเนเธอร์/เอนด์ผ่าน "ประตูออก" ได้เสมอ แม้ประตูเข้าปิดอยู่ (กันคนติดค้าง)
- `PortalGate` + `PortalGateMixin` บล็อกเมื่อปิด:
  - Nether: จุดไฟ obsidian ด้วย flint & steel / fire charge ไม่ได้ + เดินเข้าประตูไม่ได้
  - End: ใส่ eye of ender ใน End Portal Frame ไม่ได้ + ผ่านประตู End ไม่ได้
  - `PortalGateMixin` ยกเลิก `Entity#setAsInsidePortal` ตั้งแต่ต้น → ประตูไม่เริ่มเปลี่ยนมิติเลย
  - ถ้าผู้เล่นหลุดเข้าไปได้ จะถูกเด้งกลับโลกต้นทางพร้อมข้อความ
- การพาไปมิติทำผ่าน mixin ที่ `NetherPortalBlock#getPortalDestination` และ
  `EndPortalBlock#getPortalDestination` (reuse logic สร้าง/ค้นประตูของ vanilla)
- **ที่เก็บข้อมูล**: โลกที่มอดจัดการเป็น save เต็มในตัว (`worlds/<ชื่อ>/`) เนเธอร์/เอนด์ของโลกนั้น
  เก็บใต้ `worlds/<ชื่อ>/dimensions/timesmp/<ชื่อ>_nether|_end`;
  ถ้า save ที่ import มามี `dimensions/minecraft/the_nether` / `the_end` อยู่แล้ว จะใช้โฟลเดอร์นั้น
  เพื่อคงภูมิประเทศเดิม
- ไฟล์ตั้งค่า: main = `world/world.json`; โลกอื่น = `worlds/<ชื่อ>/world.json`

### 4.6.1 บ้านแยกตามมิติ (`/sethome`, `/home`)
- บ้านของแต่ละผู้เล่นถูกเก็บ **แยกชุดตามมิติ**: main / nether / end (และโลกอื่น เช่น `find`) คนละชุด
- `/sethome` จะบันทึกในมิติที่ยืนอยู่; `/home` และ `/delhome` ทำงานกับมิติปัจจุบันเท่านั้น
- 5 ช่องต่อมิติ ราคาแยกตามมิติ:
  | มิติ | ช่อง 1 | 2 | 3 | 4 | 5 |
  | :--- | ---: | ---: | ---: | ---: | ---: |
  | main (overworld) | ฟรี | 1,000 | 4,000 | 8,000 | 10,000 |
  | nether | 5,000 | 7,000 | 10,000 | 12,000 | 15,000 |
  | the end | 10,000 | 12,000 | 15,000 | 17,000 | 20,000 |
- ไฟล์ข้อมูล: `config/timesmp/homes.json` (ฟอร์แมตใหม่ `uuid → มิติ → ชื่อบ้าน`; ไฟล์เก่าถูก migrate อัตโนมัติตาม `world` ของแต่ละบ้าน)

### 4.7 Whitelist (ออฟไลน์)
- เซิร์ฟเวอร์เป็น `online-mode=false`, `white-list=true`, `enforce-whitelist=true`
- ใช้คำสั่ง `/twhite add <ชื่อ>` (คงตัวพิมพ์ + คำนวณ offline UUID ให้ตรง)
- รายชื่อปัจจุบัน: KOPEKUP, KOPEKUB, Alone, ray_, TAT

### 4.8 แมพ lobby (release `maplobby`)
- ไฟล์: `world-lobby-2026-11-17.zip` (asset ใน release `maplobby`)
- มีน้ำ/น้ำตกครบ (720 บล็อก)
- spawn = `(0, -60, 0)`
- ไม่มี mob ในไฟล์แมพ

---

## 5. ไฟล์/ค่าที่เกี่ยวข้อง

| สิ่ง | ตำแหน่ง |
| :--- | :--- |
| ตั้งค่า lobby/เวลา/อากาศ | `config/timesmp/timesmp.properties` |
| เปิด/ปิด Nether/End ของ main (vanilla shared) | `world/world.json` (`nether`, `end`) |
| เปิด/ปิด Nether/End ของโลกอื่น (แยกมิติของตัวเอง) | `worlds/<ชื่อ>/world.json` (`nether`, `end`) |
| ข้อมูลบ้าน (แยกตามมิติ) | `config/timesmp/homes.json` |
| ค่า mobcap/spawn interval | `config/servercore/config.yml` |
| โค้ดจัดการโลก/เวลา/mob | `src/main/java/studio/timeandtime/claimmap/world/WorldManager.java` |
| จุดเกิด/หลอดอาหาร/void safety | `src/main/java/studio/timeandtime/claimmap/WorldSpawnProtection.java` |
| บล็อก mob ใน lobby | `src/main/java/studio/timeandtime/claimmap/mixin/LobbySpawnMixin.java` |
| ปิด Nether/End (portal) | `src/main/java/studio/timeandtime/claimmap/PortalGate.java` |
| whitelist ออฟไลน์ | `src/main/java/studio/timeandtime/claimmap/TWhiteCommand.java` |
| dimension type lobby | `src/main/resources/data/timeandtime/dimension_type/lobby.json` |
| dimension type find | `src/main/resources/data/timeandtime/dimension_type/find.json` |
| world clock lobby | `src/main/resources/data/timeandtime/world_clock/lobby.json` |
| world clock find | `src/main/resources/data/timeandtime/world_clock/find.json` |
