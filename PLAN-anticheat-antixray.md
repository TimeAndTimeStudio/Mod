# แผนงาน: ระบบป้องกันโปร (Anti-Cheat) และกัน X-Ray (ทั้ง Mod และ Resource Pack) สำหรับ Time SMP

> **สถานะ:** ร่างแผนเพื่อทบทวนและอนุมัติ (ยังไม่เริ่มแก้โค้ด)
> **เป้าหมายสภาพแวดล้อม:** Minecraft 26.3 (Fabric Loader + Fabric API 0.168.0+26.3), Mod `timesmp` แบบ **Server-Only** (รองรับ Vanilla Client 100%)
> **ข้อจำกัดฮาร์ดแวร์เซิร์ฟเวอร์จริง:** Intel Core i5-3470 (4C/4T), RAM 7.6 GiB (`-Xms4G -Xmx5G`), ผู้เล่น 5–8 คน, มีม็อด `c2me`, `lithium`, `krypton`, `modernfix`, `vmp` ทำงานร่วมกัน

---

## 1. ภาพรวมและหลักการออกแบบ

เนื่องจาก `timesmp` เป็น **Server-Only Mod** (ผู้เล่นเข้าด้วย Vanilla Client หรือ Modded Client ใดก็ได้โดยไม่บังคับลงม็อดฝั่งไคลเอนต์) ระบบป้องกันจึงต้องออกแบบให้ทำงาน **ฝั่งเซิร์ฟเวอร์ 100%** โดยแบ่งเป็น 3 ชั้นหลัก:

```mermaid
flowchart TD
    C["Client (Vanilla / Mod / Resource Pack)"] -->|Chunk & Block Packets| AX["Layer 1: Anti-Xray Engine<br/>(ซ่อนแร่ + ปลอมแร่ระดับ Packet)"]
    C -->|Move / Attack / Dig / Interact Packets| AC["Layer 2: Anti-Cheat Engine<br/>(Movement / Combat / World / Packet)"]
    AC --> VL["Violation Level (VL) + Decay"]
    AX -.->|Mining Ratio Telemetry| AC
    VL -->|Stage 1| CANCEL["Cancel / Rubberband"]
    VL -->|Stage 2| ALERT["แจ้งเตือน OP ในเกม + Discord + Log JSONL"]
    VL -->|Stage 3| KICK["Kick / Temp-Ban (เปิดใช้หลังจูนแล้ว)"]
```

### ทำไมวิธีนี้กันได้ทั้ง X-Ray Mod และ X-Ray Resource Pack?
| ประเภทโปร | วิธีการทำงานของฝั่งผู้เล่น | วิธีที่ระบบนี้ป้องกัน |
|---|---|---|
| **X-Ray Resource Pack** | ทำให้ Texture ของหิน (`stone`, `deepslate`, `netherrack`) โปร่งใสเพื่อมองทะลุไปเห็นแร่จริง | **Anti-Xray ระดับ Chunk Packet** ไม่ส่งบล็อกแร่ที่ถูกปิดล้อมไปให้ไคลเอนต์เลย (Mode 1 เปลี่ยนเป็นหิน / Mode 2 ใส่แร่ปลอมเต็มหิน) → ต่อให้ลง Resource Pack โปร่งใสทับ ก็จะไม่เห็นแร่จริง หรือเห็นแต่แร่ปลอมเต็มจอจนแยกไม่ออก |
| **X-Ray Mod / Ore ESP / Baritone** | อ่านข้อมูล `BlockState` ใน Chunk Packet ที่เซิร์ฟส่งมาแล้ววาดกรอบ/นำทางไปขุด | เซิร์ฟเวอร์ส่งเฉพาะบล็อกที่ "มองเห็นได้จริง" (ติดอากาศ/น้ำ/บล็อกโปร่งใส) เท่านั้น บล็อกที่ฝังในหินจะถูกปลอมเป็นแร่หลอกทุกชนิด → Mod และ Baritone อ่านได้แต่ข้อมูลปลอม |
| **Chest / Spawner ESP / Freecam** | อ่าน `BlockEntity` (กล่อง, Spawner, Barrel, Shulker) จาก Chunk Packet | ซ่อนทั้ง `BlockState` และตัด `BlockEntityInfo` ของกล่อง/Spawner ที่ฝังมิดชิดออกจาก Chunk Packet จนกว่าจะถูกขุดเปิด |
| **โปรขุดเร็ว / บิน / ตีไกล / KillAura** | ส่ง Packet เคลื่อนที่/โจมตี/ขุดที่ผิดฟิสิกส์เกม | **Anti-Cheat VL Engine** ตรวจสอบทุก Action บน Server Thread + ตัดสิทธิ์/ดึงกลับ + สะสมคะแนน VL พร้อม Decay |

---

## 2. ส่วนที่ 1: ระบบ Anti-Xray (Chunk Packet Obfuscation)

### 2.1 โหมดการทำงาน (เลือกได้ใน `timesmp.properties`)

1. **Mode 1 — Hide Ores (ซ่อนแร่, เบา CPU ที่สุด)**
   - แร่/บล็อกเป้าหมายทุกก้อนที่ **ทั้ง 6 ด้าน (`±X, ±Y, ±Z`) เป็นบล็อกทึบแสง (`isSolidRender` / occluding)** จะถูกแทนที่ใน Chunk Packet ขาออกด้วยบล็อกพื้นหลังของมิตินั้น:
     - Overworld `y >= 0`: `minecraft:stone`
     - Overworld `y < 0`: `minecraft:deepslate`
     - Nether: `minecraft:netherrack`
   - **ข้อดี:** แบนด์วิดท์เท่าเดิมหรือลดลง, ใช้ CPU น้อยมาก (~0.1–0.3 ms/chunk), ไม่มีแร่ปลอมค้างถ้าเน็ตหลุด
   - **ข้อเสีย:** แร่ที่โผล่ในถ้ำ (ติดอากาศ) ยังมองเห็นได้ด้วย X-Ray Resource Pack (ซึ่งเป็นพฤติกรรมปกติของ Anti-Xray Mode 1 ทั่วไป)

2. **Mode 2 — Fake Ores / Engine Mode 2 (แร่ปลอมลวงตา, แนะนำเป็นค่าเริ่มต้น)**
   - ทำทุกอย่างของ Mode 1 **และ** เติมแร่ปลอมแบบสุ่ม/Deterministic ลงในบล็อก `stone` / `deepslate` / `netherrack` ที่ถูกปิดล้อมครบ 6 ด้าน (เฉพาะช่วงความสูงที่มีแร่ เช่น Overworld `y <= 64`, Nether ทุก Y)
   - รายการแร่ปลอม (ปรับแต่งได้ใน config):
     - Overworld: `diamond_ore`, `deepslate_diamond_ore`, `iron_ore`, `deepslate_iron_ore`, `gold_ore`, `deepslate_gold_ore`, `emerald_ore`, `lapis_ore`, `redstone_ore`, `coal_ore`, `copper_ore`
     - Nether: `ancient_debris`, `nether_gold_ore`, `nether_quartz_ore`
   - **ข้อดี:** ทำลายทั้ง **X-Ray Resource Pack** และ **X-Ray Mod / Baritone** โดยสมบูรณ์ เพราะหน้าจอจะเต็มไปด้วยแร่ปลอมจนหาแร่จริงในถ้ำก็ยากมาก
   - **ข้อควรระวังเรื่องประสิทธิภาพ:** เพิ่มขนาด Chunk Packet เล็กน้อย (~10–25%) และใช้ CPU ตอนสร้าง packet (~0.4–1.0 ms/chunk) → ควบคุมด้วย `antiXrayFakeDensity` (เช่น 25–35%) และจำกัด `maxY`

### 2.2 จุด Hook ใน Minecraft 26.3 (ตรวจจาก `server-26.3.jar` แล้ว)

| คลาสเป้าหมาย | เมธอด / จุด Hook | หน้าที่ |
|---|---|---|
| `ClientboundLevelChunkPacketData` | Constructor / `extractChunkData(FriendlyByteBuf, LevelChunk)` | ดักสร้าง byte buffer ของ Chunk Packet โดย **copy `LevelChunkSection` ชั่วคราว (`section.copy()`)** แล้วแทนที่บล็อกเฉพาะตอน serialize — **ห้ามแก้ `LevelChunk` จริงในหน่วยความจำเด็ดขาด** (ป้องกันเซฟโลกพังและไม่ชนกับ `c2me`) |
| `ClientboundLevelChunkPacketData` | `blockEntitiesData` filter | กรอง `BlockEntityInfo` ของกล่อง/Spawner ที่ถูกปิดล้อม 6 ด้านออกจาก packet ขาออก (เปิด/ปิดได้ใน config) |
| `ServerPlayerGameMode` | `destroyBlock(BlockPos)` & `handleBlockBreakAction(...)` | เมื่อผู้เล่นขุดบล็อกหรือเริ่มตีบล็อก → เรียก `AntiXrayUpdater.revealAround(level, pos, radius)` เพื่อส่ง `ClientboundBlockUpdatePacket` ของบล็อกจริงรอบๆ (รัศมี default `2`) ให้ผู้เล่นทันที |
| `ServerLevel` / `ServerExplosionMixin` / `PistonBaseBlock` | เมื่อเกิดระเบิด, ลูกสูบดัน/ดึงบล็อก, หรือบล็อกเปลี่ยนเป็นโปร่งใส | เรียก `AntiXrayUpdater.revealAround(...)` เพื่อกัน ghost block / แร่ปลอมค้าง |

### 2.3 การปรับแต่งประสิทธิภาพสำหรับเครื่อง i5-3470 + ม็อด `c2me`/`lithium`/`krypton`
- **O(1) Lookup Table:** Precompute `boolean[]` อ้างอิงจาก `Block.BLOCK_STATE_REGISTRY` ID ครั้งเดียวตอน `SERVER_STARTED`:
  - `isHiddenBlock[stateId]` (แร่/กล่องเป้าหมาย)
  - `isReplaceableBase[stateId]` (`stone`, `deepslate`, `netherrack`, `tuff`, `andesite`, `diorite`, `granite`)
  - `isOpaqueOccluder[stateId]` (บล็อกทึบ 6 ด้านเต็ม ไม่มี transparency/fluid)
  - ห้ามใช้ `HashSet<BlockState>` หรือ allocation ภายในลูป 16×16×16
- **Early-Out ต่อ Section:**
  - ข้ามโลก `lobby` (และโลกที่ไม่อยู่ใน `antiXrayWorlds`)
  - ข้าม section ที่ `section.hasOnlyAir()` หรือ `sectionY > maxY`
  - ใน Mode 1 ข้าม section ที่ `!section.maybeHas(isHiddenBlockPredicate)`
- **ขอบ Chunk (`x=0,15` หรือ `z=0,15`):**
  - ตรวจบล็อกขอบจาก chunk ข้างเคียงแบบ non-blocking (`chunkSource.getChunkNow(cx ± 1, cz ± 1)`) — ถ้า chunk ข้างเคียงยังไม่โหลด ให้ถือว่า "ยังไม่ทึบ" (ไม่ซ่อนขอบ) เพื่อไม่ให้ trigger chunk load ซ้อนและไม่เกิด deadlock กับ `c2me`
- **Bypass สำหรับ OP / Spectator:**
  - ผู้เล่นในโหมด `CREATIVE` หรือ `SPECTATOR` (หรือ OP ที่เปิด bypass) จะไม่ถูกซ่อนแร่ตอนตรวจจับโปร (หรือเลือกเปิดให้ทดสอบได้)

---

## 3. ส่วนที่ 2: ระบบป้องกันโปร (Anti-Cheat Engine)

ออกแบบแบบแยก Check อิสระภายใต้ `studio.timeandtime.claimmap.anticheat` โดยทุก Check จะคืนค่า `Violation(checkName, detail, vlWeight, shouldCancel)` เพื่อเข้าสู่ระบบ VL กลาง

### 3.1 ตารางรายการ Checks ทั้งหมด

#### กลุ่ม A: Movement Checks (ตรวจการเคลื่อนที่)
| Check | โปรที่ป้องกัน | หลักการตรวจ | ข้อยกเว้นกัน False Positive (สำคัญ) |
|---|---|---|---|
| **Fly / Hover** | Fly, AirWalk, JetPack, Glide | นับจำนวน tick ต่อเนื่องที่ลอยกลางอากาศโดย `Δy >= 0` หรือตกช้ากว่าแรงโน้มถ่วงจริงเกินเกณฑ์ | Elytra, Levitation, Slow Falling, น้ำ/ลาวา, บันได/เถาวัลย์/Scaffolding, ใยแมงมุม, Powder Snow, เรือ/สัตว์ขี่, Creative/Spectator, Grace window 3 วิหลัง teleport/knockback/explosion/wind charge |
| **NoFall** | NoFall (หลอก `onGround=true`) | เทียบค่า `onGround` ที่ไคลเอนต์ส่งมากับบล็อกจริงใต้ hitbox ของผู้เล่น — ถ้าลอยอยู่จริงแต่ส่ง `onGround=true` ซ้ำๆ → บังคับคิดดาเมจตกจริง + บวก VL | ยืนขอบบล็อก/Slab/Stair/Boat/Shulker (เช็ก AABB ขยายออก `0.3` บล็อกรอบเท้า) |
| **Speed** | Speed, SprintHack, Bhop | ตรวจระยะแนวราบต่อ tick เทียบกับเพดานความเร็วสูงสุดตามสถานะปัจจุบัน (เดิน/วิ่ง/กระโดด) + buffer 15% | Speed potion, Soul Speed, Depth Strider, น้ำแข็ง/Blue Ice, Dolphin's Grace, Riptide, Knockback, Piston push, Grace window หลัง teleport |
| **Timer** | Timer (เร่งเกมให้เดิน/ขุดเร็วขึ้น) | Token bucket นับจำนวน `ServerboundMovePlayerPacket` ในช่วง 2 วินาที (ปกติ 40 packet; ยอมรับ burst จากเน็ตกระตุกได้ถึง ~48) ถ้าเกินต่อเนื่อง → flag & throttle | ปิงแกว่ง / packet burst หลัง lag spike (ใช้ rolling window 3 วินาที + balance buffer) |
| **Phase / VClip** | Phase, NoClip, VClip | ตรวจเส้นทางระหว่างตำแหน่งเก่า→ใหม่ว่าทะลุบล็อกทึบเต็มก้อนหรือไม่ หรือวาร์ปแนวดิ่ง > 2 บล็อกโดยไม่มีเหตุผล | Ender Pearl, Chorus Fruit, `/home`, `/warp`, `/tp`, เตียง, Respawn, ประตู/Trapdoor/Piston |
| **BoatFly** | BoatFly | ผู้เล่นนั่งเรือแล้วเรือลอยขึ้น/ค้างในอากาศต่อเนื่องโดยไม่มีน้ำหรือ Piston ใต้เรือ | ตกจากที่สูง, Bubble column, น้ำตก |

#### กลุ่ม B: Combat Checks (ตรวจการต่อสู้)
| Check | โปรที่ป้องกัน | หลักการตรวจ | ข้อยกเว้นกัน False Positive |
|---|---|---|---|
| **Reach** | Reach / Hitbox | วัดระยะจากตาผู้โจมตีถึงจุดที่ใกล้ที่สุดบน AABB ของเป้าหมาย (รวม history ตำแหน่งเป้าหมายย้อนหลังตามปิง 3–6 tick = Lag Compensation) ถ้าเกิน `3.6` บล็อกใน Survival → ยกเลิกการตี + บวก VL | Creative mode (5.0 บล็อก), ปิงสูง (ชดเชยด้วย position history 150–300 ms), ม็อบขนาดใหญ่ (Ender Dragon, Ghast) |
| **WallHit** | HitThroughWalls / KillAura | Raycast จากตาผู้โจมตีไปยังมุมทั้ง 8 + จุดกลางของ hitbox เป้าหมาย ถ้าถูกบล็อกทึบเต็มก้อนบังหมดทุกเส้น → ยกเลิกการตี + บวก VL | รั้ว, กระจก, ประตู, สแล็บ, บันได (ถือว่าไม่ทึบ) |
| **KillAura (Angle / MultiTarget)** | KillAura, MultiAura | (1) โจมตีเป้าหมาย 2+ ตัวพร้อมกันใน tick เดียว (ยกเว้น Sweeping Edge ซึ่งเกมจัดการเองใน 1 attack packet), (2) มุมมองหันหลังให้เป้าหมาย > 115° ติดต่อกันหลายครั้ง | Sweeping Edge, เป้าหมายซ้อนทับระยะประชิด (< 1.2 บล็อก) |
| **AutoClicker / CritPacket** | AutoClicker, Packet Criticals | (1) CPS เกิน 22 ครั้ง/วิ ต่อเนื่อง > 2 วิ, (2) ส่ง mini-jump (`Δy < 0.0625` + `onGround=false`) ซ้ำๆ บนพื้นเรียบขณะตี | ช่วง lag spike ที่ packet ตีไหลมารวมกัน |

#### กลุ่ม C: World & Mining Checks (ตรวจการขุด/วาง/โต้ตอบ)
| Check | โปรที่ป้องกัน | หลักการตรวจ | ข้อยกเว้นกัน False Positive |
|---|---|---|---|
| **FastBreak / Nuker** | FastBreak, SpeedMine, Nuker | บันทึกเวลา `START_DESTROY_BLOCK` → `STOP_DESTROY_BLOCK` เทียบกับเวลาขุดจริงที่คำนวณจาก `BlockState.getDestroyProgress` (คำนวณ Efficiency, Haste, Mining Fatigue, ใต้น้ำ/กลางอากาศ) ยอมรับคลาดเคลื่อน 20%; และตรวจขุด > 1 บล็อก/tick ที่ไม่ใช่ Instamine | Instamine (`destroyProgress >= 1.0`, เช่น Haste II + Eff V บน Stone), Creative |
| **InteractReach / GhostHand** | ReachBreak, ChestStealer ทะลุกำแพง | ตรวจระยะขุด/วาง/เปิดกล่องเกิน `5.2` บล็อก หรือเปิดกล่องผ่านกำแพงทึบที่ไม่มี line-of-sight | บล็อกโปร่งใส/ครึ่งบล็อก |
| **MiningAnalytics (X-Ray Behavior)** | X-Ray / Seed Cracker / Cave Finder | เก็บสถิติแบบ sliding window (15 นาที & 1 ชม.) สำหรับ `diamond_ore`, `deepslate_diamond_ore`, `ancient_debris` เทียบกับจำนวนหินที่ขุด (`stone`+`deepslate`+`netherrack`) — ถ้าขุดแร่หายากเกินเกณฑ์ (เช่น เพชร ≥ 12 ก้อน และสัดส่วน > 8% ของหินที่ขุด) → **แจ้งเตือน OP + Discord เท่านั้น** (ไม่แบนอัตโนมัติ) | ขุดถ้ำใหญ่ที่แร่โผล่เยอะ, Fortune (นับจำนวนบล็อกที่ขุด ไม่ใช่นับจำนวนไอเท็มที่ดรอป) |

#### กลุ่ม D: Packet & Exploit Checks (กันแครช/โปรแพ็กเก็ต)
| Check | โปรที่ป้องกัน | หลักการตรวจ |
|---|---|---|
| **BadPackets** | Crasher, Disabler, Invalid Pitch | ตรวจ `pitch` นอกช่วง `[-90, 90]`, พิกัด `NaN`/`Infinity`, `heldSlot` นอก `0..8`, ส่ง packet ขัดแย้งกัน (เช่น ตีขณะถือโล่/กินอาหาร) |
| **PacketRateLimit** | Packet Flood / Lag Machine | จำกัดจำนวน packet/วินาทีต่อผู้เล่น (default 350 pkt/s, kick ถ้าเกิน 800 pkt/s ต่อเนื่อง) |

---

## 4. ส่วนที่ 3: ระบบ VL (Violation Level), การลงโทษ, แจ้งเตือน และ Dashboard

### 4.1 โหมดความปลอดภัย 2 ระดับ
1. **`antiCheatMode=monitor` (แนะนำใช้ 3–7 วันแรกหลังเปิดใช้งาน):**
   - บันทึก Log + แจ้งเตือน OP ในเกมและ Discord แต่ **ยังไม่ Kick/Ban** (เลือกเปิด `softCancel` ได้เฉพาะ check ที่แม่นยำ 100% เช่น `BadPackets`, `WallHit`, `Reach > 4.2`)
   - ใช้เก็บข้อมูลจริงของผู้เล่นในเซิร์ฟเพื่อปรับ threshold ให้ False Positive = 0
2. **`antiCheatMode=enforce` (โหมดใช้งานจริง):**
   - **Soft Cancel / Setback:** ยกเลิกการตี/ขุดที่ผิดปกติ หรือดึงตัวกลับตำแหน่งปลอดภัยล่าสุด
   - **Alert Threshold (เช่น VL ≥ 10):** แจ้งเตือน OP ในเกม + ส่งแจ้งเตือนเข้าช่อง Discord (มี cooldown 30 วิ/ผู้เล่น/check กันสแปม)
   - **Kick Threshold (เช่น VL ≥ 30):** เตะออกจากเซิร์ฟพร้อมข้อความระบุเหตุผลและรหัสอ้างอิง
   - **Auto-Ban:** **ปิดเป็นค่าเริ่มต้น (`antiCheatAutoBan=false`)** เพื่อป้องกันการแบนผิดพลาด (ให้แอดมินดูหลักฐานจาก log/Discord แล้วตัดสินใจ)
- **VL Decay:** ลด VL ลงอัตโนมัติ (เช่น `-1 VL` ทุก 15 วินาทีเมื่อไม่มีการละเมิด)

### 4.2 การจัดเก็บ Log, คำสั่ง OP และหน้าเว็บ
- **Log รายวัน (30 วัน):** `config/timesmp/anticheat/violations-YYYY-MM-DD.jsonl` (format JSONL เหมือน `sales.jsonl` / `status/history-*.jsonl` และลบอัตโนมัติเกิน 30 วัน)
- **Discord Alert:** เพิ่ม config `discordAlertChannelId` (ถ้าเว้นว่างไม่ส่งเข้าห้องแชทสาธารณะ เพื่อไม่ให้รบกวนผู้เล่นทั่วไป)
- **คำสั่งแอดมินในเกม (OP level 4):**
  - `/ac status` — ดูสถานะ Anti-Cheat & Anti-Xray, จำนวน alert 24 ชม. ล่าสุด
  - `/ac mode <monitor|enforce|off>` — สลับโหมดทันทีโดยไม่ต้องรีสตาร์ท
  - `/ac xray <off|1|2>` — สลับโหมด Anti-Xray (มีผลกับ chunk ใหม่ที่ส่งทันที)
  - `/ac alerts [on|off]` — เปิด/ปิดการรับข้อความแจ้งเตือนในแชทของ OP
  - `/ac vl <player>` — ดูคะแนน VL ปัจจุบันและประวัติล่าสุดของผู้เล่น
  - `/ac clear <player>` — ล้าง VL ของผู้เล่น
- **หน้าเว็บ Dashboard (Read-only / Admin):**
  - เพิ่ม API `/api/anticheat` และ `/api/anticheat.csv` (30 วัน)
  - แสดงตาราง Violation ล่าสุด + สถิติการขุดแร่หายากต่อผู้เล่น (Mining Ratio)

---

## 5. โครงสร้างไฟล์ที่จะสร้างและแก้ไขใน Repo `Mod`

### 5.1 ไฟล์ใหม่ (Package `studio.timeandtime.claimmap.anticheat` & `...antixray`)

| ไฟล์ | หน้าที่ |
|---|---|
| `antixray/AntiXrayConfig.java` | ค่า config ของ Anti-Xray (โหมด 0/1/2, โลกที่เปิด, `maxY`, `updateRadius`, `hideBlockEntities`, `fakeDensity`) |
| `antixray/AntiXrayPalette.java` | ตาราง lookup O(1) จาก `BlockState` ID สำหรับแร่/หิน/บล็อกทึบ + รายการแร่ปลอมแยกตามมิติ |
| `antixray/AntiXrayEngine.java` | ลอจิก obfuscate `LevelChunkSection` (Mode 1 & Mode 2) และกรอง `BlockEntityInfo` แบบไม่แตะ chunk จริง |
| `antixray/AntiXrayUpdater.java` | ส่ง `ClientboundBlockUpdatePacket` รอบตำแหน่งที่ขุด/ระเบิด/ลูกสูบเปลี่ยนบล็อก |
| `anticheat/AntiCheatManager.java` | ตัวจัดการหลัก, เก็บ state ต่อผู้เล่น (`PlayerACData`), VL + Decay, การลงโทษ, และส่ง alert |
| `anticheat/PlayerACData.java` | เก็บประวัติตำแหน่ง (Lag Compensation), airTicks, grace windows (teleport/knockback/explosion), click timestamps, mining stats |
| `anticheat/ViolationStore.java` | บันทึก/อ่าน `violations-YYYY-MM-DD.jsonl` + retention 30 วัน + export CSV |
| `anticheat/check/MovementCheck.java` | Fly, NoFall, Speed, Timer, Phase/VClip, BoatFly |
| `anticheat/check/CombatCheck.java` | Reach (พร้อม Lag Compensation), WallHit, KillAura, AutoClicker/Criticals |
| `anticheat/check/WorldCheck.java` | FastBreak, Nuker, InteractReach, MiningAnalytics (X-Ray ratio) |
| `anticheat/check/PacketCheck.java` | BadPackets, PacketRateLimit |
| `anticheat/AntiCheatCommands.java` | ลงทะเบียนคำสั่ง `/ac ...` สำหรับ OP |

### 5.2 Mixins ใหม่ (ลงทะเบียนใน `timesmp.mixins.json`)

| Mixin | Target Class | จุดที่ Hook |
|---|---|---|
| `AntiXrayChunkPacketMixin` | `ClientboundLevelChunkPacketData` | Intercept `extractChunkData` / constructor เพื่อส่ง section ที่ obfuscate แล้ว + กรอง buried BlockEntities |
| `AntiXrayBlockBreakMixin` | `ServerPlayerGameMode` | Hook `handleBlockBreakAction` & `destroyBlock` เพื่อ reveal บล็อกรอบๆ + ส่งข้อมูลเข้า `WorldCheck` (FastBreak/Reach) |
| `AntiCheatMovePacketMixin` | `ServerGamePacketListenerImpl` | Hook `handleMovePlayer`, `handleMoveVehicle`, `handleInteract`, `handleUseItemOn` เพื่อตรวจ Movement/Combat/Packet checks |
| `AntiXrayPistonMixin` | `PistonBaseBlock` (หรือ `ServerLevel.setBlock`) | เรียก `AntiXrayUpdater.revealAround` เมื่อบล็อกทึบเปลี่ยนเป็นไม่ทึบ (ครอบคลุมทั้ง piston, ระเบิด, ไฟไหม้, น้ำพัด) |

### 5.3 ไฟล์เดิมที่ต้องแก้เล็กน้อย
- **`ClaimMapConfig.java`**: เพิ่ม config keys `antiXrayEnabled`, `antiXrayMode` (default `2`), `antiXrayMaxY` (default `64`), `antiXrayUpdateRadius` (default `2`), `antiXrayHideChests` (default `true`), `antiCheatEnabled`, `antiCheatMode` (default `monitor`), `antiCheatKickVl` (default `30`), `discordAlertChannelId`
- **`ClaimMap.java`**: Initialize `AntiXrayEngine`, `AntiCheatManager`, ผูก event `SERVER_STARTED` (สร้าง lookup table), `END_SERVER_TICK` (VL decay + prune offline players), และส่ง grace window เมื่อ `TeleportManager` / `HomeManager` / `WorldManager` วาร์ปผู้เล่น
- **`ServerExplosionMixin.java`**: เรียก `AntiXrayUpdater.revealAround` และให้ grace window กับผู้เล่นที่โดนแรงระเบิด
- **`DiscordBridge.java`**: เพิ่มเมธอด `sendAlert(String message)` ไปยัง `discordAlertChannelId` (ถ้าตั้งค่าไว้)
- **`StatusHttpServer.java` + หน้าเว็บ**: เพิ่ม `/api/anticheat` และ `/api/anticheat.csv`

---

## 6. งบประมาณประสิทธิภาพ (Performance Budget สำหรับ i5-3470)

จาก Telemetry จริงของเซิร์ฟเวอร์ (4 คนใช้ MSPT เฉลี่ย ~24.5 ms จากเพดาน 50 ms):
- **Anti-Xray:** เป้าหมายเพิ่ม MSPT **< 0.5 ms** โดยเฉลี่ย (ทำงานเฉพาะตอนส่ง chunk ใหม่ให้ผู้เล่น, ไม่ทำงานทุก tick) และใช้ RAM เพิ่ม **< 5 MB** (lookup array ขนาด ~30 KB)
- **Anti-Cheat:** เป้าหมายเพิ่ม MSPT **< 0.5–1.0 ms** สำหรับผู้เล่น 5–8 คน (ใช้คณิตศาสตร์ primitive ล้วน ไม่สร้าง object เกินจำเป็น, raycast ทำเฉพาะตอนมี packet โจมตี/เปิดกล่อง) และ RAM **< 10 MB**
- **ความเข้ากันได้กับ `c2me` / `lithium` / `krypton`:**
  - ไม่แก้ไขโครงสร้าง `LevelChunk` จริง → ปลอดภัยกับ `c2me` และ `lithium` 100%
  - ทำ obfuscation ตอนสร้าง `ClientboundLevelChunkPacketData` (ก่อนส่งเข้า Netty/Krypton) → ใช้งานร่วมกับ `krypton` ได้เต็มที่

---

## 7. ลำดับการพัฒนาและทดสอบ (Phased Rollout)

### Phase 1 — Anti-Xray Engine (กัน X-Ray Mod & Resource Pack ก่อนเลย)
1. สร้าง `AntiXrayConfig`, `AntiXrayPalette`, `AntiXrayEngine`, `AntiXrayUpdater`
2. สร้าง `AntiXrayChunkPacketMixin`, `AntiXrayBlockBreakMixin`, `AntiXrayBlockChangeMixin`
3. เขียน Unit Test (`AntiXrayEngineTest`) ทดสอบ:
   - แร่ที่ถูกปิด 6 ด้านถูกซ่อน (Mode 1) และหินที่ถูกปิด 6 ด้านถูกเติมแร่ปลอม (Mode 2)
   - แร่ที่ติดอากาศ/น้ำ/บล็อกโปร่งใส **ไม่ถูกซ่อน**
   - `LevelChunk` จริงไม่ถูกแก้ไข
4. ทดสอบจริงในเกมด้วย X-Ray Resource Pack + ขุดแร่/ระเบิด TNT/ดัน Piston เพื่อยืนยันว่าไม่มี ghost block และ MSPT ไม่พุ่ง

### Phase 2 — Anti-Cheat Core + Packet / World / Combat Checks
1. สร้าง `AntiCheatManager`, `PlayerACData`, `ViolationStore`, `AntiCheatCommands`
2. สร้าง `PacketCheck`, `WorldCheck` (FastBreak, Nuker, InteractReach, MiningAnalytics), `CombatCheck` (Reach + Lag Compensation, WallHit, KillAura)
3. เขียน Unit Test สำหรับคณิตศาสตร์ VL, Decay, Reach, FastBreak, MiningRatio
4. ผูก Discord Alert & Log JSONL

### Phase 3 — Movement Checks + Grace Windows
1. สร้าง `MovementCheck` (Fly, NoFall, Speed, Timer, Phase, BoatFly)
2. เชื่อม Grace Window กับ `TeleportManager`, `HomeManager`, `WorldManager`, `ServerExplosionMixin`
3. ทดสอบสถานการณ์ขอบเขต (Elytra, เรือ, บันได, น้ำแข็ง, Wind Charge, ปิง 150ms) เพื่อให้ False Positive เป็น 0

### Phase 4 — Dashboard & Rollout
1. เพิ่ม `/api/anticheat` + `/api/anticheat.csv` + ตารางดูผลบนเว็บ
2. เปิดใช้งานจริงในโหมด **`antiXrayMode=2` + `antiCheatMode=monitor`** ประมาณ 3–5 วันเพื่อดู log จริง
3. เมื่อยืนยันว่าไม่มี False Positive → สลับเป็น `antiCheatMode=enforce` ผ่านคำสั่ง `/ac mode enforce`

---

## 8. คำถามก่อนเริ่มลงมือทำ (รบกวนยืนยัน)

---

## 9. ปัญหาที่พบจริง & แผนแก้ไขเพิ่มเติม: ผู้เล่นปกติ (ไม่ลง X-Ray) เห็นแร่ปลอมเป็นจุดเล็กๆ ในหิน

### สาเหตุที่ผู้เล่นปกติเห็นแร่ปลอมบางจุด
1. **เช็กความทึบกว้างเกินไป (`state.canOcclude()`):**
   - ใน Minecraft บล็อกที่ไม่ใช่ลูกบาศก์เต็มก้อน เช่น **บันได (`stairs`), สแล็บ (`slab`), ทางดิน (`dirt_path`), ดินปลูก (`farmland`), หิมะบาง (`snow`), โคลน (`mud`), Soul Sand, ใบไม้บางชนิด** มีค่า `canOcclude() == true`
   - ทำให้ระบบเข้าใจผิดว่าหินที่อยู่ติดกับบันได/สแล็บ/ทางดินถูกปิดมิดชิดครบ 6 ด้าน → เลยเปลี่ยนหินก้อนนั้นเป็นแร่ปลอม และผู้เล่นปกติมองลอดช่องว่างของสแล็บ/บันไดเห็นแร่ปลอมโผล่ออกมา
2. **การเปลี่ยนแปลงบล็อกที่ไม่ได้มาจากการขุดของผู้เล่น:**
   - เมื่อมี **ระเบิด (Creeper/TNT), ทราย/กรวดร่วง, ลูกสูบดัน/ดึงบล็อก, หรือ Enderman หยิบบล็อก** บล็อกที่เคยบังแร่ปลอมหายไป แต่ระบบยังไม่ได้ส่ง `ClientboundBlockUpdatePacket` รีเฟรชบล็อกข้างเคียง ทำให้ผู้เล่นปกติเห็นแร่ปลอมค้างอยู่จนกว่าจะไปคลิก

### แนวทางแก้ไข (ยังไม่ลงมือทำ — รอคำสั่ง)
1. **เข้มงวดเงื่อนไข `isOpaqueOccluder` ใน `AntiXrayPalette.java`:**
   - เปลี่ยนจาก `state.canOcclude()` เป็นการตรวจว่า **เป็นลูกบาศก์เต็ม 1×1×1 ทึบแสงจริงเท่านั้น** (`state.canOcclude() && Block.isShapeFullBlock(state.getOcclusionShape()) && state.getLightBlock() == 15`) และตัดบล็อกโปร่งใส/ใบไม้/น้ำแข็งออกทั้งหมด
   - รับประกันว่าหินที่ติดกับสแล็บ, บันได, ทางดิน, รั้ว, น้ำ, หิมะ, ใบไม้ **จะไม่ถูกปลอมเป็นแร่เด็ดขาด**
2. **เพิ่ม `AntiXrayUpdater.revealAround` ให้ครอบคลุมทุกเหตุการณ์ที่บล็อกหาย:**
   - เพิ่ม hook ใน `ServerExplosionMixin` (ตอนระเบิด) และ `ServerLevel` (เมื่อบล็อกทึบเปลี่ยนเป็นไม่ทึบ เช่น กรวด/ทรายร่วง หรือลูกสูบดัน) ให้ส่ง packet อัปเดตบล็อกจริงรอบๆ รัศมี 1 บล็อกทันที

---

## 10. คำถามก่อนเริ่มลงมือทำ (รบกวนยืนยัน)

1. **โหมด Anti-Xray เริ่มต้น:** เอา **Mode 2 (แร่ปลอมลวงตา — กันทั้ง Mod + Resource Pack 100%)** หรือ **Mode 1 (ซ่อนแร่อย่างเดียว — เบา CPU ที่สุด)**? *(แนะนำ Mode 2 แล้วสลับได้ผ่าน `/ac xray 1|2`)*
2. **การซ่อนกล่อง/ฐานใต้ดิน (`antiXrayHideChests`):** ให้ซ่อน `chest`, `trapped_chest`, `barrel`, `shulker_box`, `spawner` ที่ฝังปิดทึบ 6 ด้านด้วยไหม? *(แนะนำ: เปิด เพื่อกัน Chest/Base ESP)*
3. **โหมด Anti-Cheat เริ่มต้น:** เริ่มที่ `monitor` (แจ้งเตือน + ยกเลิกเฉพาะโปรชัดเจน เช่น ตีทะลุกำแพง/Reach เกินมาก ยังไม่เตะ) ก่อน หรือจะเปิด `enforce` (เตะเมื่อ VL ถึงเกณฑ์) เลย?
4. **ห้องแจ้งเตือน Discord:** ให้ส่งแจ้งเตือนโปรไปที่ห้องแชทเดิม หรือจะระบุ Channel ID ห้องแอดมินแยกต่างหากครับ?
