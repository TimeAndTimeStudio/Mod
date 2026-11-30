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

## ลำดับการทำ
1. เพิ่ม `worlds/find/world.json` (ปัญหา 2)
2. ปรับ guard lobby เป็นทุก 10 ticks (ปัญหา 1 — ถ้าจำเป็น)
3. ทดสอบ: เข้า find ครั้งแรก → สุ่มเกิด; summon mob ใน lobby → หายภายใน 0.5–1 วิ
4. อัปเดตเอกสาร `docs/WORLD_TIME_AND_MOBS.md` ให้ตรงกับพฤติกรรมใหม่
5. build/push (ถ้ามีแก้โค้ด) + restart
