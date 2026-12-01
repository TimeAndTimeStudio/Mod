# แผนงานรอบใหม่ (Plan) — บ้าน / `/wo` / find mob / หน้าเขตที่ดิน / หันหน้า Lobby

> วันที่: 2026-12-01
> สถานะ: **แก้โค้ด + build + deploy แล้ว (2026-12-01, build `e6e71cf`)** — รอทดสอบกับผู้เล่นจริง
> ขอบเขต: `TimeAndTimeStudio/Mod` (Fabric, MC 26.3) → push → GitHub Actions → deploy jar

---

## สรุปภาพรวม

| # | งาน | สถานะปัจจุบัน | ต้องแก้ |
| :-- | :-- | :-- | :-- |
| 1 | `sethome` คิดเงิน: ฟรี 5 ครั้ง ครั้งต่อไป 1k→10k สูงสุด 10k + แสดงใน UI | ยังไม่มี (ตอนนี้ `sethome` ฟรีทั้งหมด สูงสุด 27 หลัง) | ✅ ต้องทํา |
| 2 | หน้า `/wo`: เพิ่มโลก **main** + เอาปุ่มปิดออก | ยังไม่มี main, ยังมีปุ่มปิด (slot 53) | ✅ ต้องทํา |
| 3 | โลก **find** ต้องเกิด mob เหมือน main | ตรวจแล้ว **เกิด mob อยู่** (ดูข้อ 3) | ⚠️ ยืนยัน + กันปัญหา |
| 4 | หน้าแสดง **เขตที่ผู้เล่นเป็นเจ้าของ** | ยังไม่มีหน้าดูรายการเขตของตัวเอง | ✅ ต้องทํา |
| 5 | เข้า Lobby แล้ว **หันหน้าไปทางบ้าน** | ตอนนี้คงทิศเดิมของผู้เล่น (ไม่กําหนด yaw) | ✅ ต้องทํา |

---

## 1) `sethome` คิดเงิน: ฟรี 5 ครั้ง → 1k..10k → สูงสุด 10k + แสดงใน UI

### เป้าหมาย
- ตั้งบ้าน **5 ครั้งแรกฟรี**
- ครั้งถัดไปคิดเงินตามลําดับ: **1,000 / 2,000 / 3,000 / 4,000 / 5,000 / 6,000 / 7,000 / 8,000 / 9,000 / 10,000**
- **เพดานราคา 10,000** (ครั้งที่เกินจากนั้นคิด 10,000)
- หน้า Home UI แสดง **จํานวนบ้านปัจจุบัน, สิทธิ์ฟรีที่เหลือ, ราคาครั้งถัดไป, เพดาน 10,000** ให้ครบ

### ข้อตกลงที่ยืนยันแล้ว
- **โมเดล A:** ราคาคิดจาก **จํานวนบ้านที่ถือครองอยู่** → ถือ 5 หลัง = ครั้งต่อไป (หลังที่ 6) 1,000; ถือ 14 หลัง = หลังที่ 15 ราคา 10,000; ถือ ≥15 = 10,000/หลัง
- **จํานวนบ้านสูงสุด: คง `MAX_HOMES = 27`** (5 ฟรี + หลังที่ 6–15 ราคา 1k–10k + หลังที่ 16–27 ราคา 10k/หลัง)
- ลบ → ตั้งใหม่: การลบจะทําให้ราคาครั้งถัดไปถูกลง (คิดตามจํานวนหลังที่ถือครอง)

### แนวทางทํา
- **`HomeManager.java`**
  - เพิ่มพารามิเตอร์/ฟังก์ชันราคา: `long nextHomeCost(UUID uuid)` คืน `0` ถ้า `size() < freeHomes`, ไม่งั้น `min((size()-freeHomes+1)*step, maxPrice)`
  - `setHome(...)` ยังเช็ก `MAX_HOMES`; ถ้าต้องคิดเงินให้ผู้เรียกหักก่อน (แยกความรับผิดชอบ)
- **`ClaimCommands.runSetHome`**
  - คํานวณ `cost = homeManager.nextHomeCost(uuid)`
  - ถ้า `cost > 0`: เช็ก `economy.balance` → ไม่พอ = แจ้งแล้ว return; พอ = `economy.withdraw(uuid, cost, "home.set:"+name, name)` → ถ้า `setHome` ล้มเหลว **คืนเงิน** `economy.deposit(...)`
  - ข้อความสําเร็จ: `บันทึกบ้าน ... (จ่าย X เหรียญ, สิทธิ์ฟรีเหลือ Y หลัง)`
- **`HomeGui.java`**
  - ส่ง `EconomyManager` + `ClaimMapConfig` เข้า `open(...)` (ตอนนี้เรียกจาก `runHomeGui` แค่ `(player, homeManager, teleports)`)
  - Header (slot 4) เพิ่มบรรทัด: `บ้าน N/MAX`, `ฟรีเหลือ K หลัง`, `ครั้งถัดไป: ราคา C (เพดาน 10,000)`
  - ถ้าเต็ม: แสดง `เต็มแล้ว`
- **`ClaimMapConfig.java`** เพิ่ม field + parse + save
  | Key | ค่าเริ่มต้น | ความหมาย |
  | :-- | :-- | :-- |
  | `homeFreeCount` | `5` | จํานวนบ้านฟรี |
  | `homePriceStep` | `1000` | บันไดราคาต่อหลัง |
  | `homePriceMax` | `10000` | เพดานราคา |
  | `homeMaxHomes` | `27` | จํานวนบ้านสูงสุด (คงค่าเดิม) |
- **`HelpGui` / `HomeGui`**: อัปเดตข้อความบอกราคา

### ไฟล์ที่แตะ
`HomeManager.java`, `HomeGui.java`, `ClaimCommands.java` (runSetHome/runHomeGui), `ClaimMapConfig.java`, `HelpGui.java`

### ทดสอบ
1. ตั้งบ้าน 1–5 หลัง → ฟรี ไม่หักเงิน
2. หลังที่ 6 → หัก 1,000; หลังที่ 7 → 2,000; … หลังที่ 15 → 10,000
3. หลังที่ 16 → 10,000; ตั้งเกิน max → ถูกปฏิเสธ
4. เงินไม่พอ → ไม่ตั้ง และไม่หักเงิน
5. ลบบ้าน 1 หลัง → ราคาครั้งถัดไปลดลงตามโมเดล A
6. เปิด `/home` → header แสดงข้อมูลครบ

---

## 2) หน้า `/wo`: เพิ่มโลก main + เอาปุ่มปิดออก

### เป้าหมาย
- ในรายการเลือกโลกของ `/wo` ให้มี **โลกหลัก (main / overworld)** อยู่ด้วย (ปัจจุบัน `/wo` เห็นแค่โลกในโฟลเดอร์ `worlds/` = lobby, find)
- **เอาปุ่ม "ปิด" (slot 53) ออก** (เหมือนที่ทํากับ `/sb` แล้ว) — ปิดด้วย ESC/E แทน

### แนวทางทํา
- **`WorldSelectGui.java`**
  - ลบ `CLOSE_SLOT` + `button(Items.BARRIER,...)` + branch handler
  - สร้างรายการที่รวม main: เพิ่ม sentinel entry ด้านบนสุด เช่น `MAIN = "__main__"` (แสดงชื่อ "main (โลกหลัก)")
  - คลิก main → เรียก `WorldManager.teleportToMainWorld(sp)` แทน `wm.teleport(name, ...)`
  - ปรับ `entry()` ให้ icon/lore ของ main ถูกต้อง (เช่นใช้ `Items.GRASS_BLOCK`) และไม่ให้ filter ธรรมดาทําให้หลุด (ให้ main อยู่ในผลลัพธ์เสมอ หรือ match เมื่อค้นหา "main")
- **`WorldManager.java`**
  - เพิ่ม helper `WorldInfo mainWorldInfo()` สำหรับแสดงผล (name="main", loaded=true, players=จํานวนผู้เล่นใน overworld, commandAvailable=true → `/main`)
  - ไม่ต้องเพิ่ม main เข้า map `worlds` (เป็น overworld จริงของเซิร์ฟเวอร์ อยู่แล้ว)

### ไฟล์ที่แตะ
`WorldSelectGui.java`, `WorldManager.java`

### ทดสอบ
1. `/wo` → เห็น main + lobby + find
2. คลิก main → วาร์ปไปโลกหลัก (ผ่าน warmup 5 วิเหมือน `/main`)
3. ไม่มีปุ่มปิดใน GUI; ปิดด้วย ESC ได้
4. `/wo main` ค้นหาแล้วเจอ main

---

## 3) โลก find: ต้องเกิด mob เหมือน main

### สถานะที่ตรวจพบ (หลักฐาน)
- ตรวจไฟล์ entity ของ find (`worlds/find/dimensions/minecraft/overworld/entities/*.mca`) พบ mob ครบ: **zombie, skeleton, creeper, spider, rabbit, bat, polar_bear, salmon, cod, drowned, squid, chicken, pig, villager, wolf, fox, axolotl** และมี `minecraft:random_spawn_bonus` 574 ครั้ง → **find เกิด mob จริงในบิลด์ปัจจุบัน** (ไฟล์ถูกเขียนสด ๆ รอบ 08:59–09:00 ระหว่างรันเซิร์ฟเวอร์)
- `gamerule spawn_mobs = true`, `spawn_monsters = true`, difficulty = Hard
- `find` ใช้ custom spawner list เดียวกับ overworld (`defaultCustomSpawners`) แล้ว (`WorldManager.java` บรรทัด ~595)
- dimension type `timeandtime:find` เหมือน overworld ทุก field (ต่างแค่ `default_clock`/`timelines`)

### สาเหตุที่เป็นไปได้ (ถ้าผู้เล่นยังเจอ "ไม่เกิด")
1. **โลก find ไม่ถูกโหลดตอนไม่มีคน** → chunk ไม่ tick → ไม่มี spawn (ปกติ) ต้องมีผู้เล่นอยู่จริง
2. **find ติดกลางวัน** — ถ้า world clock `timeandtime:find` หยุด/ค้างที่กลางวัน มอนสเตอร์ผิวดินตอนกลางวันจะไม่เกิด (เกิดเฉพาะในถ้ําที่มืด) ทําให้ "รู้สึกว่าไม่เกิด" → ควรตรวจว่า clock เดินปกติ
3. ค่า `spawn_monsters`/`spawn_mobs` ถ้าถูกตั้ง false ในบางรอบ (เกมรูลอาจเป็น per-world ใน 26.3 — มีไฟล์ `data/minecraft/game_rules.dat` แยกทุกโลก)
4. โหลดไม่สําเร็จบางครั้ง → fallback เป็น stem เดิม (vanilla overworld) ซึ่งก็ยัง spawn ได้

### แนวทางทํา
1. **เพิ่มคําสั่งวินิจฉัย (admin)** `/timesmp mobs` หรือ `/worlds mobcheck` — รายงานต่อโลกที่โหลด:
   - gamerule `spawn_mobs`, `spawn_monsters`
   - จํานวน `Mob` ที่โหลดอยู่ + ตัวอย่างชนิด
   - world clock ปัจจุบัน (tick/time of day) และสถานะ paused
2. **การันตีค่า spawning ตอนโหลด find** (`WorldManager.loadLocked`): ถ้า gamerule ต่อโลกได้ถูกแยก ให้ set `spawn_mobs=true`, `spawn_monsters=true` ให้ find; ถ้าเป็น server-wide ให้ set ครั้งเดียวที่ `repairLeakedGamerules` (มีอยู่แล้ว)
3. **ถ้า clock find ค้างกลางวัน**: ตั้ง rate ให้เดินปกติ (แก้ `world_clock/find.json` หรือ `setupFindClock` ให้ `setPaused(false)` แบบเดียวกับ lobby)
4. **Force-load spawn area** ของ find เล็กน้อย (ถ้าต้องการให้มี mob แถวจุดเกิดแม้เพิ่งเข้า) — ทางเลือก
5. ถ้าผลวินิจฉัยชี้จุดอื่น ค่อยแก้เฉพาะจุด (มี log ประกอบ)

> หมายเหตุ: งานนี้จะ **เริ่มจากการวินิจฉัย** ก่อน ไม่แก้มั่ว เพราะข้อมูลปัจจุบันบอกว่า mob เกิดอยู่แล้ว

### ไฟล์ที่แตะ (น่าจะ)
`WorldManager.java` (loadLocked / repairLeakedGamerules / find clock), `world_clock/find.json`, อาจมีคําสั่งวินิจฉัยใน `WorldManager.registerPlayerCommands` หรือ `ClaimCommands`

### ทดสอบ
1. เข้า find → รันคําสั่งวินิจฉัย → เห็น mob cap/clock ปกติ
2. ยืนกลางคืนใน find → มอนสเตอร์เกิด; กลางวัน → สัตว์เกิด
3. ผ่านคืน/วันของ find แล้วเวลาขยับจริง

---

## 4) หน้าแสดง **เขตที่ผู้เล่นเป็นเจ้าของ**

### เป้าหมาย
- เพิ่มหน้า GUI ที่ลิสต์ **เขตที่ผู้เล่นเป็นเจ้าของ (owner)** โดยเฉพาะ
- คลิกที่เขต → เปิดหน้ารายละเอียดเขต (`ClaimMapGui.openCellDetail`) (คลิกขวา = วาร์ป เป็นทางเลือกเสริม)
- มีเลขหน้า ถ้ามีหลายเขต

### แนวทางทํา
- ใช้ข้อมูลที่มีอยู่แล้ว: `RegionManager.cellsAccessibleBy(uuid)` (คืนทั้ง owner + member), `CellData.isOwner(uuid)`
- สร้างคลาสใหม่ **`ClaimListGui.java`** (สไตล์เดียวกับ `ScoreboardGui`/`HomeGui` ใช้ `VirtualChestMenu`)
  - 6 แถว, 36 รายการ/หน้า, ปุ่มก่อน/ถัดไป
  - แต่ละไอเท็ม: ชื่อเขต (`cx,cz`), โลก (main/nether/end จาก prefix ของ id), ขนาด, สถานะฟรี/ซื้อ, PvP, จํานวนสมาชิก
  - ด้านบนมีไอคอนสรุป: `เป็นเจ้าของ N เขต`, โควตาฟรี/สูงสุด
  - คลิกซ้าย = เปิดรายละเอียดเขต (`openCellDetail`)
- **จุดเปิดหน้า (ยืนยันแล้ว):** เพิ่ม **ปุ่มในหน้า `/map`** (`ClaimMapGui`) ส่วน header → เปิดหน้ารายการเขตของตัวเอง (เฉพาะปุ่มนี้ ไม่ต้องเพิ่ม `/claim list` และไม่ต้องมีแท็บแยก)
- เรียงลําดับ: ตาม cx/cz

### ไฟล์ที่แตะ
`ClaimListGui.java` (ใหม่), `ClaimMapGui.java` (ปุ่มเปิด), `HelpGui.java`

### ทดสอบ
1. ผู้เล่นที่มีเขต → กดปุ่มใน `/map` → เห็นรายการเขตของตัวเอง
2. คลิกแล้ววาร์ป/เปิดรายละเอียดถูกต้อง
3. ผู้เล่นไม่มีเขต → แสดงข้อความว่าง
4. เขตจํานวนมาก → แบ่งหน้าถูกต้อง

---

## 5) เข้า Lobby แล้ว **หันหน้าไปทางบ้าน**

### เป้าหมาย
- ทุกครั้งที่เข้า Lobby (join / respawn / `/lobby` / ย้ายโลก) ผู้เล่นหันหน้าไปทาง **บ้าน** ที่กําหนด (แกน yaw/pitch คงที่)
- ตอนนี้ `teleportToLobbySpawn` ใช้ `player.getYRot()/getXRot()` (คงทิศเดิม) → ต้องใช้ค่าคงที่แทน

### เป้าหมายการหันหน้า (ดึงจากข้อมูลโลกแล้ว)
- สแกนไฟล์โลก `worlds/lobby` พบ **บ้าน/โซนตกแต่งที่มีพรม + item frame** อยู่ทาง **ตะวันออก-เหนือ** ของจุดเกิด:
  - **พรม (rug)**: `orange_carpet`/`yellow_carpet` ช่วง **x=16..20, y=-62, z=-28..-32** (กลางพรม ≈ **x=18, z=-30**)
  - **item frame** (glow) ในบ้านเดียวกัน: potion/milk/clock/totem ที่ **x=26..30, y=-61.5, z=-31** และ potion ที่ x≈20, y=-55.5, z=-18
  - โครงสร้างบ้าน (chunk 1,-2): oak_planks, sea_lantern, flower_pot, red_wall_banner, spruce_shelf, glass — ยืนยันว่าเป็นบ้าน/โซนจัดแสดง
- **พิกัดเป้าหมายเริ่มต้น: `(18, -62, -30)`** (กลางพรมหน้าบ้าน) — ปรับได้ผ่าน config
  - **yaw:** `atan2(-(18-0), (-30-0))` = `atan2(-18,-30)` ≈ **-149°** (หันไปทางเหนือ-ตะวันออก), pitch ≈ 0
  - **ทางเลือก (ถ้าอยากหันเข้ากำแพง item frame โดยตรง):** เป้าหมาย ≈ **`(28, -61, -31)`** → yaw ≈ **-138°**
- ยืนยันพิกัดให้ตรงใจได้ทันที: แก้ `lobbyFacingTargetX/Y/Z` ใน `timesmp.properties` (ไม่ต้อง build ใหม่)
- **ค่าที่ใช้จริงบนเซิร์ฟเวอร์ (2026-12-01):** ปรับจากค่าคํานวณให้ **หันขวาอีก ~20° และเงยขึ้น ~10°** โดยตั้ง override ตรง ๆ
  - `lobbyFacingYaw=-134.04` (จาก -149.04 + 20 แล้วหันซ้ายเพิ่ม 5)
  - `lobbyFacingPitch=-2.35` (จาก +2.65 เงยขึ้น 10 แล้วก้มลง 5)
  - ค่าเหล่านี้อยู่ใน `config/timesmp/timesmp.properties` และคงอยู่ข้ามการ deploy jar (ไม่ต้อง build ใหม่)

### แนวทางทํา
- **`ClaimMapConfig.java`** เพิ่ม: `lobbyFacingTargetX=18`, `lobbyFacingTargetY=-62`, `lobbyFacingTargetZ=-30`
  - คํานวณ `yaw` จากจุดเกิด `(0,-62,0)` → เป้าหมาย ด้วย `Math.atan2(-dx, dz)`; `pitch` จากส่วนต่าง y (คงที่ ≈ 0)
  - เผื่อ override ตรง ๆ: ถ้าตั้ง `lobbyFacingYaw`/`lobbyFacingPitch` (ไม่ว่าง) ให้ใช้ค่านั้นแทนการคํานวณ
- **`WorldManager.java`**: helper `lobbySpawnYaw()` / `lobbySpawnPitch()`
- **`WorldSpawnProtection.teleportToLobbySpawn`**: ใช้ yaw/pitch ที่คํานวณ แทน `player.getYRot()/getXRot()`
- **`WorldSpawnProtection.processPendingLobbyTeleports`** (บรรทัด ~322) ใช้ yaw/pitch เดียวกัน
- **`PlayerListLobbyMixin`** (login เข้า lobby ตรง) ต้องตั้ง yaw/pitch เริ่มต้นด้วย
- **`AFTER_RESPAWN`** path ที่ respawn ตรงเข้า lobby ก็ต้องตั้ง yaw/pitch

### ไฟล์ที่แตะ
`ClaimMapConfig.java`, `WorldManager.java`, `WorldSpawnProtection.java`, `PlayerListLobbyMixin.java`

### ทดสอบ
1. join เข้า lobby → หันหน้าไปทางบ้านทันที
2. ตาย → respawn lobby → หันหน้าเดิม (ไปทางบ้าน)
3. `/lobby` จากโลกอื่น → หันหน้าไปทางบ้าน
4. เดินเปลี่ยนทิศแล้วออก–เข้าใหม่ → กลับมาหันทางบ้าน

---

## ลําดับการลงมือ (เมื่ออนุมัติ)
1. **ข้อ 5 (Lobby facing)** — เล็กสุด, ต้องได้พิกัดบ้านก่อน
2. **ข้อ 2 (`/wo` main + เอาปุ่มปิด)** — เล็ก, ความเสี่ยงต่ํา
3. **ข้อ 1 (sethome คิดเงิน + UI)** — กลาง
4. **ข้อ 4 (หน้าเขตที่ดิน)** — กลาง (คลาสใหม่)
5. **ข้อ 3 (find mob)** — เริ่มด้วยการวินิจฉัย แล้วแก้ตามผล

## ข้อสรุปที่ยืนยันแล้ว (2026-12-01)
1. **บ้าน:** นับราคาจาก **จํานวนหลังที่ถือครอง (โมเดล A)** และ **จํานวนบ้านสูงสุด = 27** (คงเดิม)
2. **บ้าน (Lobby):** หันไปทาง **บ้านที่มีพรม + item frame** พิกัดเป้าหมาย **`(18, -62, -30)`** (กลางพรมหน้าบ้าน) → yaw ≈ **-149°**
3. **หน้าเขตที่ดิน:** เปิดจาก **ปุ่มในหน้า `/map`** เท่านั้น (ไม่เพิ่ม `/claim list`, ไม่มีแท็บแยก; คลิกซ้ายเปิดรายละเอียดเขต)

> พร้อมลงมือเมื่อได้รับอนุมัติ — ลําดับตามหัวข้อ "ลําดับการลงมือ" ด้านบน
