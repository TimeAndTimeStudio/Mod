# แผนแก้: Lobby ยังมี mob + Find ต้องสุ่มเกิด 10000×10000

> สถานะ: เขียนแผนก่อนลงมือ (ตามคำสั่ง) — หลังจากนี้จะทำตามลำดับ

---

## ปัญหา 1: Lobby ยังเกิด mob

### สิ่งที่ตรวจแล้ว
- ใน jar ที่รันอยู่มีทั้ง:
  - `LobbySpawnMixin` — ยกเลิก `NaturalSpawner.spawnForChunk` เฉพาะ level lobby
  - `WorldManager.guardLobbyMobs()` — ลบ `Mob` ทุกตัวใน lobby ทุก 1 วินาที (เรียกใน tick ทุก 20 ticks)
- **ทดสอบ summon bat ใน lobby** → ถูกลบภายใน ~4 วินาที (guard ทำงาน)
- chunk นอกเกาะของ lobby เป็น **void จริง** (ตรวจ region r.7.7 / r.8.8 / r.-2.-2 = 0 บล็อก)
- entity ที่บันทึกในโลก lobby มีแค่ของตกแต่ง: `cushion`, `glow_item_frame` (ไม่มี mob)
- `worlds list` → lobby มีผู้เล่น 2 คน, find 0 คน

### สมมติฐาน
1. mob ที่เห็นในภาพอาจเป็นช่วงสั้น ๆ ก่อน guard ทำงาน (≤1 วินาที) — โดยเฉพาะ parrots ที่บินเร็ว
2. หรือภาพนั้นถ่ายจากโลกอื่น (main/find) ที่ mob เกิดได้ปกติ
3. ถ้าเป็น parrots จริง: parrots เกิดได้ใน biome jungle — ต้องเช็ค biome ของ chunk ที่เห็น
4. อาจมาจาก worldgen (`spawnMobsForChunkGeneration`) ตอน generate chunk ใหม่ (mixin ปัจจุบันบล็อกแค่ natural spawn ต่อ tick)

### แผนดำเนินการ
1. ขอพิกัด/โลกที่เห็น mob จากผู้เล่น (หรือดูจาก log) แล้วตรวจ biome/chunk นั้น
2. ถ้าเป็น mob ที่เกิดชั่วครู่: **เพิ่มความถี่ guard เป็นทุก 10 ticks (0.5 วิ)**
3. ถ้าพบว่ามาจาก worldgen: เพิ่ม mixin/guard บล็อก `NaturalSpawner.spawnMobsForChunkGeneration` เฉพาะ lobby
4. ตรวจซ้ำด้วยการ summon mob หลายชนิด (bat, parrot, zombie, sheep) แล้วยืนยันว่าถูกลบ

---

## ปัญหา 2: Find ไม่สุ่มเกิด 10000×10000

### สาเหตุ
- `WorldConfig.load()` มีค่า default:
  - `randomSpawn = true` **เฉพาะโลกชื่อ `resource`**
  - โลกอื่น (รวม `find`) → `randomSpawn = false`
  - `randomSpawnRadius` default = 2500 (±2500 = 5000×5000)
- ไม่มีไฟล์ config ของโลก find (`worlds/find/world.json` ไม่มี)

### แผนดำเนินการ
- สร้าง `worlds/find/world.json`:
  ```json
  {
    "gamemode": "survival",
    "random_spawn": true,
    "random_spawn_radius": 5000
  }
  ```
  → `random_spawn_radius: 5000` = ±5000 บล็อก = **10000×10000** (ใช้ `WorldSpawnProtection.findSafeSpawnLocation`)
- ให้มอดโหลด config ใหม่ (สแกน `worlds/` ทุก 30 วิ หรือ restart)
- ตรวจ log: `[worlds] Loaded config for world 'find': gamemode=survival, randomSpawn=true, radius=5000`

### หมายเหตุ
- ผู้เล่นที่มีตำแหน่งบันทึกใน find (`worlds/find/.saved_positions.json`) จะกลับจุดเดิม
- ผู้เล่นที่เข้า find ครั้งแรกจะถูกสุ่มเกิดในช่วง 10000×10000
- ถ้าต้องการให้ทุกคนสุ่มใหม่ทั้งหมด → ลบ `worlds/find/.saved_positions.json` (หรือลบรายคน)

---

## ปัญหา 3: หลอดอาหารไม่ลดใน Lobby

### สาเหตุ (ยืนยันจาก bytecode)
- `FoodData.tick()` เรียก `ServerLevel.getDifficulty()` แล้วเช็ค `Difficulty.PEACEFUL`
- โลก lobby มี `difficulty_settings.difficulty = "peaceful"` ใน `level.dat`
- บน **Peaceful ระบบ hunger จะไม่ทำงาน** — หลอดอาหารเต็มตลอด ไม่ใช่เพราะโค้ดเติมอาหาร (ซึ่งถูกลบไปแล้วรอบก่อน)

### แผนดำเนินการ
- เปลี่ยน difficulty ของโลก lobby เป็น **`hard`** ใน `level.dat` (แก้ NBT string `difficulty: peaceful` → `hard`)
- mob ใน lobby ยังถูกบล็อกด้วย `LobbySpawnMixin` + guard ทุก 0.5 วิ + damage ใน lobby ถูกยกเลิก
- อัปเดตแมพใน release `maplobby` ให้ difficulty = hard ด้วย
- ตรวจสอบด้วยคำสั่ง `execute in timesmp:lobby run difficulty` → ต้องแสดง `hard`

---

## ปัญหา 4: จุดเกิด lobby ต้องเป็น (0, -60, 0) เท่านั้น

### แผนดำเนินการ
- ตั้ง `spawn.pos` ใน `level.dat` ของ lobby = **(0, -60, 0)**
- ปรับ `WorldManager.findSafeLobbySpawn()` ให้ **คืนค่าจุดเกิดตรง ๆ** ถ้าช่องเท้า/หัวที่จุดนั้นว่าง (air) — ไม่สแกนหาพื้นใหม่
  - ที่ (0,-60,0) เป็นอากาศ (พื้นแข็งอยู่ -63) → ผู้เล่นจะเกิดที่ (0.5, -60.0, 0.5) แล้วตกลงพื้น 2 บล็อก
- retry teleport ยังทำงาน (เช็คระยะ 8 บล็อก — ตก 2 บล็อกไม่ trigger ซ้ำ)
- อัปเดตแมพใน release `maplobby` เป็นจุดเกิด (0,-60,0)

---

## ปัญหา 5: main / find วิ่งแล้วหลอดอาหารไม่ลด (ทั้งที่ hard)

### ตรวจแล้ว
- difficulty: main = **hard**, find (`worlds/find/level.dat`) = **hard**, lobby = normal — ไม่มี Peaceful
- gamemode: survival (`playerGameType=0`), abilities ปกติ
- ไม่มีมอดใดแตะ `FoodData` (grep ทุก jar แล้ว)
- ข้อมูลผู้เล่น: food = 20, **saturation = 14–19**, exhaustion = 0.09–2.37

### สาเหตุ (พฤติกรรม vanilla ไม่ใช่บั๊ก)
- `FoodData.tick()`: เมื่อ `exhaustionLevel > 4` → ลด **saturation ก่อน**; ถ้า saturation = 0 แล้วจึงลด `foodLevel` (และไม่ลดถ้า difficulty เป็น Peaceful)
- saturation เป็นค่าซ่อน ไม่แสดงบนหลอดอาหาร — ได้จากการกิน (golden carrot ให้ saturation สูงถึง ~14.4)
- sprint เพิ่ม exhaustion ~0.1/เมตร, 4 exhaustion = ลด saturation 1 → saturation 19 ต้อง sprint ต่อเนื่อง ~760 เมตร (หลายนาที) กว่าหลอดจะเริ่มลด
- **difficulty hard ไม่ได้ทำให้อาหารลดเร็วขึ้น** — มีผลแค่ความเสียหายตอนอาหารหมด (starvation) เท่านั้น

### แผน/ทางเลือก
1. ยืนยันพฤติกรรม: sprint ต่อเนื่อง ~3 นาที (หรือเริ่มจาก saturation ต่ำ) แล้วดูหลอด
2. คงระบบ vanilla เดิมทั้งหมด (ไม่เคลียร์ saturation, ไม่เติมอาหาร) — หลอดจะลดตาม exhaustion จริง
3. ไม่แนะนำให้ปรับ exhaustion multiplier เพราะจะผิด vanilla


---

## ระบบอาหารแบบ vanilla — "ยืนนิ่ง ๆ ลดเท่าไหร่?"

Minecraft **ไม่มี passive hunger drain** — ถ้ายืนนิ่งเฉย ๆ หลอดอาหารจะ **ไม่ลดเลย (0 ต่อวินาที)**

หลอดจะลดเมื่อ `exhaustion` สะสมครบ (4 exhaustion = ลด 1 หน่วย):

| การกระทำ | exhaustion |
| :--- | :--- |
| เดิน / ว่ายน้ำ | 0.01 ต่อบล็อก |
| วิ่ง (sprint) | 0.1 ต่อบล็อก |
| กระโดด | 0.05 (sprint jump 0.2) |
| โจมตี | 0.1 ต่อครั้ง |
| ขุดบล็อก | 0.005 ต่อบล็อก |
| รับ damage | ตาม damage source |
| ฟื้นเลือด (regen) | +6 ต่อ 1 HP |

- เมื่อ exhaustion ≥ 4 → ลด **saturation** ก่อน (ถ้ามี) — saturation เป็นค่าซ่อน ไม่แสดงบนหลอด
- ถ้า saturation = 0 แล้ว จึงลด **food** (หลอดที่เห็น) — และไม่ลดถ้า difficulty เป็น Peaceful
- ดังนั้น: ยืนนิ่ง + เลือดเต็ม = **0**; ถ้าเลือดไม่เต็มและกำลัง regen จะลด saturation ก่อน (หลอดยังนิ่งจน saturation หมด)

---

## ลำดับการทำ
1. เพิ่ม `worlds/find/world.json` (ปัญหา 2) — ✅ ทำแล้ว
2. ปรับ guard lobby เป็นทุก 10 ticks (ปัญหา 1) — ✅ ทำแล้ว
3. เปลี่ยน difficulty lobby เป็น hard (ปัญหา 3 — ให้ hard ทุกโลก)
4. ตั้งจุดเกิด lobby เป็น (0,-60,0) + ปรับ findSafeLobbySpawn (ปัญหา 4)
5. ทดสอบ: เข้า find ครั้งแรก → สุ่มเกิด; summon mob ใน lobby → หายภายใน 0.5–1 วิ; เข้า lobby → เกิดที่ (0.5,-60.0,0.5); หลอดอาหารลด
6. อัปเดตเอกสาร `docs/WORLD_TIME_AND_MOBS.md` ให้ตรงกับพฤติกรรมใหม่
7. build/push (ถ้ามีแก้โค้ด) + restart + อัปเดตแมพใน release
