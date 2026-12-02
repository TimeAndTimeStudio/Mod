# แผนงานที่ยังไม่ลงมือ (Pending Plans)

> วันที่รวบรวม: 2026-12-01
> สถานะ: **แผน 1–3 และงานชุด 7 ลงมือและ deploy แล้ว (2026-12-01)** — เหลือแค่ทดสอบกับผู้เล่นจริง
> ไฟล์นี้เก็บไว้เป็นบันทึกว่าแต่ละแผนทำอะไรไปแล้ว
>
> งานชุดใหม่ (บ้านคิดเงิน / `/wo` main / find mob / หน้าเขตที่ดิน / หันหน้า Lobby)
> อยู่ใน `docs/PLAN_HOME_WO_FIND_CLAIMS_LOBBY.md` — **แก้โค้ด + deploy แล้ว (build `e6e71cf`)**

---

## สรุปภาพรวม

| # | แผน | สถานะ |
| :--- | :--- | :--- |
| 1 | ล้างไอเท็มบนพื้นทุก 10 นาที ทุกโลก | ✅ ทำแล้ว + ทดสอบบนเซิร์ฟเวอร์ |
| 2 | Lobby ต้องเกิดที่ (0, -60, 0) ทุกเส้นทาง | ✅ ทำแล้ว (แท่น barrier 3×3 ที่ y=-61) |
| 3 | ครีปเปอเล็งเจ้าของเขต → ระเบิดแล้วบล็อคในเขตเจ้าของพังได้ | ✅ ทำแล้ว (รอทดสอบกับผู้เล่นจริง) |
| 12 | สกอร์บอร์ด 4 หน้า (`/sb`) + Discord bot (`/sb`, `/time`, `/skin`) + ปรับ `/help` | 📝 แผนเท่านั้น (`docs/PLAN_SCOREBOARD_DISCORD.md`) |

### ปิดแล้ว / ไม่ทำ
- ❌ **Iris client crash** — ไม่ทำ
- ❌ **Whitelist auto-add** — ไม่ทำ
- ✅ **TAT คืนสิทธิ์ฟรี** — ดำเนินการแล้ว (คืนเขต `17,8`)

---

## 1) ล้างไอเท็มบนพื้นทุก 10 นาที ทุกโลก

### เป้าหมาย
- ทุก **600 วินาที (12,000 ticks)**
- ล้าง **`ItemEntity` ทั้งหมด** ในทุกโลกที่โหลดอยู่
  - main / find / lobby / โลกที่โหลดในอนาคต
- **ล้างให้หมดจริง ๆ**
  - ไอเท็มมีชื่อก็ล้าง
  - ไอเท็มจากผู้เล่น/มอน/เครื่องจักรก็ล้าง
  - ไม่ยกเว้นตามเขต claim
- **ไม่แตะ XP orb**
- **ไม่แตะ** ของในกระเป๋า, กล่อง, `/mail`, ตลาด, ประมูล, item frame, armor stand

### Config ที่จะเพิ่ม (`config/timesmp/timesmp.properties`)
| Key | ค่าเริ่มต้น | ความหมาย |
| :--- | :--- | :--- |
| `itemClearEnabled` | `true` | เปิด/ปิดระบบ |
| `itemClearSeconds` | `600` | รอบล้าง (วินาที) |
| `itemClearWarnings` | `60,30,10,5` | วินาทีก่อนล้างที่จะเตือน |
| `itemClearMessage` | `§e[ล้างไอเท็ม] อีก %s วินาที...` | ข้อความเตือน |

> ตัด `itemClearXpOrbs` และ `itemClearKeepNamed` ออกแล้วตามคำสั่ง

### แนวทางทำ
- เพิ่ม class `GroundItemCleaner`
  - จับเวลาใน tick
  - เตือนผ่าน action bar ที่ 60/30/10/5 วินาที
  - ตอนล้าง: วน `server.getAllLevels()` → เก็บ `ItemEntity` ทั้งหมดเป็น list → `discard()`
  - log สรุป 1 บรรทัดต่อรอบ เช่น `[timesmp] Cleared 37 dropped items across 3 worlds`
- เรียกจาก `ServerTickEvents.END_SERVER_TICK` ใน `ClaimMap`
- เพิ่ม field + parse + save ใน `ClaimMapConfig`
- (ถ้าต้องการ) คำสั่งแอดมิน `/clearlag` สำหรับล้างมือ
- เพิ่มเอกสารใน `docs/`

### ทดสอบ
1. วางไอเท็มใน main / find / lobby
2. วางไอเท็มตั้งชื่อ
3. วาง XP orb
4. ตั้ง `itemClearSeconds=30` ชั่วคราว
5. ต้องเห็นไอเท็มทั้งหมดหาย รวมของมีชื่อ; XP orb ยังอยู่; ของในกล่อง/กระเป๋าไม่หาย

### เรื่องที่ยังต้องยืนยัน
1. เอา **คำสั่ง `/clearlag`** สำหรับแอดมินไหม
2. เตือนผ่าน **action bar** อย่างเดียว หรือลงแชทด้วย
3. รอบแรกนับจาก **ตอนเปิดเซิร์ฟเวอร์** หรือรอครบ 10 นาทีหลังเปิด

---

## 2) Lobby ต้องเกิดที่ (0, -60, 0) ทุกเส้นทาง

### สถานะปัจจุบัน
- `level.dat` ของ lobby ตั้ง spawn ไว้ที่ **(0, -60, 0)** แล้ว
- แต่พื้น lobby อยู่ที่ **y = -63**
  - เกิดที่ -60 แล้วตกลงไปยืนที่ **-62**
- เส้นทางเข้า lobby ยังแยกกันหลายทาง:
  - join → deferred teleport + retry
  - respawn → respawn config
  - `/lobby` → `WorldManager.executeTeleportLocked` (ยังไม่มี retry/verify)
  - เปลี่ยน dimension เข้า lobby → event อีกทาง
- จึงยังมีโอกาสไม่ลงตรง (0, -60, 0) จริง

### เป้าหมาย
- ทุกเส้นทางที่เข้า lobby ต้องไปที่ block **(0, -60, 0)** เท่านั้น
- ไม่ใช้ตำแหน่งเดิมของผู้เล่น
- ถ้าลงไม่ตรง → retry จนกว่าจะตรง (จำกัดจำนวน)

### แนวทางทำ
1. สร้าง/ใช้ตัวกลาง `LobbySpawnService` (หรือ method กลางใน `WorldSpawnProtection`)
   - ใช้ทุกทาง: join, respawn, `/lobby`, `/main → /lobby`, เปลี่ยน dimension เข้า lobby, คำสั่งโลกอื่น
   - target = block (0, -60, 0) จาก `level.dat`
   - ตั้ง respawn config เป็น lobby spawn
2. หลัง teleport ตรวจ block position 2–3 วินาที
   - ถ้ายังไม่ใช่ (0, -60, 0) → ส่ง teleport ซ้ำ (จำกัดจำนวน)
   - log debug: `reason`, `from`, `target`, `after`
3. แก้ `/lobby` โดยเฉพาะ
   - หลัง warmup 5 วินาที เรียก method กลาง
   - retry ทุก 1 วินาที 5 ครั้ง
   - ไม่ใช้ `spawnPos()` แบบเดิมที่อาจคืนตำแหน่งอื่น
4. บังคับโหลด chunk จุดเกิด
   - เพิ่ม `PLAYER_SPAWN` ticket ที่ chunk (0,0) ของ lobby
   - ก่อน teleport ตรวจว่า lobby level โหลดแล้ว + chunk พร้อม
   - แก้ปัญหา “lobby ไม่โหลดตอนตาย” ควบคู่ไปด้วย

### เรื่อง y = -60 (ต้องตัดสินใจ)
ถ้าต้องการ **ยืนนิ่งที่ y = -60 จริง** จำเป็นต้องมีบล็อกรองรับที่ **y = -61** เพราะพื้นปัจจุบันอยู่ -63

| ทางเลือก | รายละเอียด |
| :--- | :--- |
| A (แนะนำ) | ทำแท่น spawn 3×3 ที่ y=-61 วัสดุเดียวกับพื้น lobby |
| B | ใช้ barrier 1 บล็อกที่ y=-61 (ล่องหน แต่ผู้เล่นดูเหมือนลอย) |
| C | ยกพื้น lobby บริเวณ spawn ขึ้น 2 บล็อก |
| D | ยอมรับว่าเกิดที่ -60 แล้วตกลงไปยืน -62 |

> ถ้า “เกิดที่ 0 -60 0” หมายถึง **จุด teleport** ไม่ใช่จุดยืนสุดท้าย แผนข้อ 1–3 พอโดยไม่ต้องมีแท่น
> แต่ถ้าหมายถึงยืนที่ -60 ต้องเลือก A/B/C

### เรื่องที่ยังต้องยืนยัน
1. เป้าหมายคือ **จุด teleport (0,-60,0)** หรือ **ยืนนิ่งที่ y=-60**
2. ถ้าต้องยืนนิ่งที่ -60: เลือก A / B / C หรือแบบอื่น
3. `/lobby` ยังต้องมี warmup 5 วินาทีเหมือนเดิม หรือให้วาร์ปทันที

---

## 3) ครีปเปอเล็งเจ้าของเขต → ระเบิดแล้วบล็อคในเขตเจ้าของพังได้

### สถานะปัจจุบัน
- `ServerExplosionMixin` บล็อคบล็อคทั้งหมดในเขตจากการระเบิดของครีปเปอ **ทุกกรณี**
- ไม่ดูว่าเป้าหมายของครีปเปอเป็นใคร

### พฤติกรรมใหม่
- ถ้าครีปเปอมี **target เป็นเจ้าของเขต** (`ownerUuid` ของเขตนั้น)
- เมื่อระเบิด → **บล็อคในเขตของเจ้าของคนนั้นพังได้**
- บล็อคในเขตของคนอื่นยังพังไม่ได้
- บล็อคนอกเขตพังได้ตามปกติ
- Entity damage ยังทำงานเหมือนเดิม
- End arena ยังป้องกันบล็อคธรรมชาติเหมือนเดิม
- TNT / bed / anchor ไม่เปลี่ยนพฤติกรรม

### หลักการคัดกรอง (ต่อบล็อค)
```
creeper = direct/indirect source ถ้าเป็น Creeper
target  = creeper.getTarget()
owner   = target ถ้าเป็น ServerPlayer

for each blockPos:
    cell = regions.get(cellIdAt(blockPos))
    if cell == null: allow
    else if cell.ownerUuid == owner.uuid: allow
    else: block
```

### แนวทางทำ
- แก้ `ServerExplosionMixin.filterClaimedBlocks`
  - ดึง `Creeper` จาก `getDirectSourceEntity()` / `getIndirectSourceEntity()`
  - ดึง `creeper.getTarget()`
  - ถ้า target เป็น `ServerPlayer` → เก็บ UUID
  - เปลี่ยนจาก “บล็อคทุกเขต” → อนุญาตเฉพาะเขตที่ `ownerUuid` ตรงกับ target
- คงตรรกะ End arena ไว้ก่อนหน้า
- (ถ้าต้องการ) เพิ่ม config `creeperBreaksOwnClaim=true`
- ไม่แตะระบบ PvP / claim break / TNT

### ทดสอบ
1. สร้างเขตของ TAT
2. ครีปเปอ target TAT ระเบิดในเขต TAT → บล็อคพัง
3. ครีปเปอ target TAT ระเบิดในเขต KOPEKUP → บล็อคไม่พัง
4. ครีปเปอ target ผู้เล่นที่ไม่ใช่เจ้าของ → บล็อคไม่พัง
5. TNT / bed / anchor → ยังบล็อคเหมือนเดิม
6. End arena → บล็อคธรรมชาติยังไม่พัง

### เรื่องที่ยังต้องยืนยัน
1. อนุญาตเฉพาะ **เจ้าของเขต** หรือรวม **สมาชิกในเขต** ด้วย
2. ให้พัง **ทุกบล็อคในเขตเจ้าของ** หรือเฉพาะบล็อคที่เจ้าของวางเอง
3. เปิดเป็นค่าเริ่มต้นเลย หรือเพิ่ม config ให้เปิด/ปิด
4. เขตอื่นที่ระเบิดเลยไปโดน ต้องกันไว้ใช่ไหม (แผนนี้กันไว้)

---

## หมายเหตุการใช้งานไฟล์นี้
- แผน 1, 2, 3 — ลงมือและ deploy แล้ว (commit `099ff57`, `7462501`, `a082d62`, `832a306`)
- แผน 4 (Iris), 5 (whitelist auto-add) — ไม่ทำ
- แผน 6 (TAT คืนสิทธิ์ฟรี) — ดำเนินการแล้ว
- สิ่งที่ยังต้องยืนยันกับผู้เล่นจริง: join/`/lobby`/ตาย-respawn ต้องได้ (0.5, -60.0, 0.5),
  รอบล้างไอเท็มทำงาน, XP orb ไม่ถูกล้าง, ครีปเปอระเบิดเขตเจ้าของได้แต่เขตคนอื่นไม่พัง

---

## 4) งานชุดใหม่: บ้านคิดเงิน / `/wo` main / find mob / หน้าเขตที่ดิน / หันหน้า Lobby

> แผนฉบับเต็ม: `docs/PLAN_HOME_WO_FIND_CLAIMS_LOBBY.md`
> สถานะ: **แก้โค้ด + deploy แล้ว** (build `e6e71cf`, 2026-12-01)

| # | งาน | สิ่งที่ทํา |
| :-- | :-- | :-- |
| 1 | `sethome` คิดเงิน | ฟรี 5 หลังแรก, หลังจากนั้น 1k→10k (เพดาน 10k), `MAX_HOMES=27`; `/home` แสดงสิทธิ์ฟรีเหลือ + ราคาครั้งถัดไป + เพดาน |
| 2 | `/wo` เพิ่ม main + เอาปุ่มปิด | main (Overworld) อยู่บนสุดเสมอ, คลิก = `/main`; ลบปุ่ม BARRIER slot 53 ออก |
| 3 | find mob | ยืนยันว่า mob เกิดจริง; เพิ่มคําสั่งวินิจฉัย `/worlds spawncheck` (gamerule/difficulty/จํานวน mob/clock ต่อโลก) |
| 4 | หน้าเขตที่ดินของผู้เล่น | `ClaimListGui` เปิดจากปุ่มใน `/map`, แบ่งหน้า 36/หน้า, คลิกซ้ายเปิดรายละเอียดเขต |
| 5 | หันหน้า Lobby | เข้า lobby ทุกเส้นทางหันไปทางบ้าน/พรม+item frame เป้าหมาย `(18,-62,-30)` (yaw ≈ -149°), ปรับได้ผ่าน config |

### Config ใหม่ (`config/timesmp/timesmp.properties`)
| Key | ค่าเริ่มต้น |
| :-- | :-- |
| `homeFreeCount` | `5` |
| `homePriceStep` | `1000` |
| `homePriceMax` | `10000` |
| `lobbyFacingTargetX` | `18` |
| `lobbyFacingTargetY` | `-62` |
| `lobbyFacingTargetZ` | `-30` |
| `lobbyFacingYaw` | (ว่าง = คํานวณจาก target) |
| `lobbyFacingPitch` | (ว่าง = 0) |


---

## 5) UI: คงตําแหน่ง cursor ไว้เมื่อกดเปลี่ยนหน้า

> สถานะ: **deploy แล้ว (build `db157e1`, jar sha256 `9efd47fa...`)** — เซิร์ฟเวอร์สตาร์ทผ่านไม่มี error; รอผู้เล่นยืนยันในเกม

- เดิม: กดปุ่มใน GUI แล้วเปิดหน้าใหม่ → เซิร์ฟเวอร์ส่ง `ClientboundContainerClosePacket` ก่อน ทําให้ client กลับเข้าเกม (mouse ถูก grab ใหม่) แล้วค่อยเปิดหน้าใหม่ → cursor เด้งไปกลางจอ
- ใหม่: `VirtualChestMenu.open` ใช้ `MenuProvider` ที่ override `shouldCloseCurrentScreen()` → `false` (Fabric menu API: `fabric-menu-api-v1`) ทําให้ `ServerPlayer#openMenu` เรียก `doCloseContainer()` (cleanup เดิม) แต่ไม่ส่ง close packet → client สลับหน้าจอตรง ๆ cursor อยู่ที่เดิม
- ลบ `closeContainer()` ที่ซ้ําเกินไปออกจากเส้นทางเปลี่ยนหน้าใน `HelpGui` / `ScoreboardGui` / `WorldSelectGui` / `BuyGui` / `PriceGui`
- คงการปิดหน้าจอจริงไว้เฉพาะกรณีที่ต้องกลับเข้าเกม (วาร์ป, ตาย, พิมพ์คําสั่งแชท ฯลฯ)


---

## 6) Lobby: เปิดประตู/ประตูกับดักได้

> สถานะ: **deploy แล้ว (build `b417473`, jar sha256 `0176daee...`)** — เซิร์ฟเวอร์สตาร์ทผ่านไม่มี error; รอผู้เล่นยืนยันในเกม

- เดิม `Protection.isLobbyInteraction` อนุญาตแค่ประตู (`DOORS`), รั้ว (`FENCE_GATES`), ปุ่ม, แป้นเหยียบ และคันโยก — **trapdoor ถูกตัดออก** ใน commit `b234727` ("keep lobby trapdoors closed for non-admins") ทําให้ผู้เล่นเปิดประตู/ฝาที่เป็น trapdoor ใน lobby ไม่ได้
- ใหม่: เพิ่ม `BlockTags.TRAPDOORS` กลับเข้าไปในรายการที่อนุญาตใน lobby (ยังคงบล็อกการวาง/ขุดบล็อกและหีบเหมือนเดิม)
- หมายเหตุ: ใน lobby ไม่มีบล็อก `*_door` เลย (สแกน region แล้ว) — ประตูที่มีเป็น `oak_fence_gate`/`spruce_fence_gate` และ `spruce_trapdoor`/`oak_trapdoor`

---

## 7) Tab แยกโลก / วาร์ปแล้วปิด UI / ขายไอเท็มได้ทุกอย่าง

> แผนฉบับเต็ม: `docs/PLAN_TABLIST_WARP_UI_SELL_ALL.md`
> สถานะ: **deploy แล้ว** (build `7f41242`, jar sha256 `c5722a2b...`, 2026-12-01) — startup ไม่มี error; รอผู้เล่นยืนยันในเกม

| # | งาน | สิ่งที่ทํา |
| :-- | :-- | :-- |
| 1 | Tab แยกตามโลก | `TabListManager` + `ServerPlayerTabListMixin` (26.3 getter เป็น stub คืน null/0 ไม่มี field ให้ set) → ชื่อ `[lobby]/[main]/[world]` และ listOrder ให้โลกเดียวกันเรียงติดกัน; refresh ทุก 200 ticks และเมื่อเปลี่ยนโลก |
| 2 | วาร์ปแล้วปิด UI | `WorldSelectGui.teleport` เรียก `player.closeContainer()` ก่อนวาร์ปทุกเส้นทาง (main + โลกอื่น) |
| 3 | ขายได้ทุกไอเท็ม | เลิกใช้ `isPlain` กรองการขาย; เพิ่ม `ItemCodecs.durabilityFactor` + `ShopManager.sellValue` คิดเงินตามหลอด durability ที่เหลือ (ขั้นต่ำ 1 minor unit); `/sell all` สรุปยอดจริง; `PriceGui` แสดงมูลค่าในกระเป๋าจริง |

- ไอเท็มที่ไม่มีราคาใน `prices.json` (ส่วนใหญ่เป็นของ creative-only เช่น barrier/bedrock/command_block) ยังขายไม่ได้ — ไม่เพิ่ม fallback เพื่อกันการสร้างเงินจากของที่ไม่ได้มาจากเกมปกติ
- ต้องยืนยันกับผู้เล่น: Tab เห็นกลุ่มโลก, `/wo` วาร์ปแล้วหน้า GUI ปิด, ยา/ดาบสึก/เกราะสึกขายได้ราคาตามหลอด, `/sell all` ยอดตรง

---

## 7) Tab แยกตามโลก / วาร์ปแล้วปิด UI / ขายไอเท็มได้ทุกอย่าง

> แผนฉบับเต็ม: `docs/PLAN_TABLIST_WARP_UI_SELL_ALL.md`
> สถานะ: **deploy แล้ว (2026-12-01)** — build `7f41242`/`c5ab55b`, jar sha256 `c5722a2b...`, startup ไม่มี ERROR/mixin error; รอทดสอบกับผู้เล่นจริง

- **Tab แยกโลก**: `TabListManager` + `ServerPlayerTabListMixin` แสดงชื่อ `[lobby]`, `[main]`, `[world]` และตั้ง listOrder ให้ผู้เล่นโลกเดียวกันเรียงติดกัน; refresh เมื่อเปลี่ยนโลกและทุก 200 ticks
  - 26.3 `ServerPlayer#getTabListDisplayName`/`getTabListOrder` เป็น stub คืน null/0 และไม่มี field ให้ set จึงต้องใช้ mixin inject ที่ getter (ถูกเรียกจาก `ClientboundPlayerInfoUpdatePacket.Entry(ServerPlayer)` เท่านั้น)
- **วาร์ปแล้วปิด UI**: `WorldSelectGui.teleport` เรียก `player.closeContainer()` ก่อนวาร์ปทุกเส้นทาง
- **ขายได้ทุกไอเท็ม**: เลิกใช้ `isPlain` กรองการขาย, เพิ่ม `ItemCodecs.durabilityFactor` + `ShopManager.sellValue` คิดเงินตามหลอด durability ที่เหลือ, `/sell all` สรุปยอดจริง, `PriceGui` แสดงมูลค่าจริงในกระเป๋า
- ไอเท็มที่ไม่มีราคา (ของ creative-only เช่น barrier/bedrock) ยังขายไม่ได้ตามเดิม

---

## 8) หน้าเว็บสถานะเซิร์ฟเวอร์ (ผู้เล่น / กิจกรรม / CPU-RAM)

> แผนฉบับเต็ม: `docs/PLAN_WEB_DASHBOARD.md`
> สถานะ: **ลงมือและ deploy แล้ว** (2026-12-01) — build `a5ebd0b`, jar sha256 `ccbc878...`, เปิดที่พอร์ต 8010
> (รีดีไซน์หน้าเว็บ + CSV export ต่อยอดในหัวข้อ 9)

- หน้าเว็บ read-only หน้าเดียว แสดงจำนวนผู้เล่นแต่ละโลก, ผู้เล่นกำลังทำอะไร/อยู่ไหน, และ CPU/RAM
- ทำในม็อด: `StatusCollector` (snapshot ทุก 1 วิ) + `StatusHttpServer` (JDK `com.sun.net.httpserver`, bind `127.0.0.1` ค่าเริ่มต้น)
- ข้อมูล: TPS/MSPT, heap/non-heap/RSS, thread-group CPU, tick time/chunk/entity ต่อโลก, host process (java/node), ต่อผู้เล่น = โลก/พิกัด/ไบโอม/เขต/ping/health/food/activity/AFK
- ข้อจำกัด: Java วัด RAM แยกต่อม็อด/ต่อโลกไม่ได้ → ใช้ tick time + chunk/entity เป็น proxy
- ทําครบ: ผู้เล่น/โลก/พื้นที่เขต (ไม่โชว์พิกัด), กิจกรรม/AFK, CPU-RAM ทั้ง JVM/thread/ต่อโลก/host process, กราฟสด+ย้อนหลัง (1h/6h/24h/7d), UI อังกฤษ
- ไฟล์ประวัติ: `config/timesmp/status/history-YYYY-MM-DD.jsonl` (1 นาที/จุด, เก็บ 7 วัน)

---

## 9) หน้าเว็บสถานะ: รีดีไซน์ + Export CSV

> แผนฉบับเต็ม: `docs/PLAN_STATUS_CSV_REDESIGN.md`
> สถานะ: **deploy แล้ว (2026-12-01)** — build `a5ebd0b`, jar sha256 `ccbc878...`

- **CSV export** (Java ล้วน, ติด `Content-Disposition` ให้ดาวน์โหลด):
  - `/api/history.csv?range=1h|6h|24h|7d` — time series ต่อ bucket (`time_iso,unix_ms,tps,mspt_ms,...` + world ละ `_players`/`_mspt`)
  - `/api/players.csv` — ผู้เล่นออนไลน์ (world/area/biome/health/food/ping/activity ไม่มีพิกัด)
  - `/api/worlds.csv` — สรุปต่อโลก
- **รีดีไซน์หน้าเว็บ** (`web/status.html`): KPI cards + sparkline, การ์ดโลก, การ์ดผู้เล่น (avatar/แถบ HP-food/recent actions), กราฟมี hover tooltip, ปุ่ม Export CSV
- ทดสอบแล้ว: CSV row ตรงกับ JSON ทุก range, เปิดด้วย `csv` module ได้, ไม่มีพิกัด x/y/z รั่ว

---

## 10) หน้าเว็บสถานะ: ข้อมูลละเอียด + ประมาณการใช้ไฟ/ค่าไฟ + glossary + world list

> แผนฉบับเต็ม: `docs/PLAN_STATUS_POWER_DETAIL.md`, `docs/PLAN_STATUS_GLOSSARY_WORLDS.md`
> สถานะ: **deploy แล้ว (2026-12-01)** — build local ด้วย Temurin JDK 25, jar sha256 `a91c99e...`
> backup `mods/timesmp.jar.bak-20261201-180834`

- **ประมาณการใช้ไฟ**: `PowerModel` + `EnergyMeter` (สะสม kWh รายวัน/เดือนใน `config/timesmp/status/energy.json`)
  - สูตร: `cpuW = idle + (TDP - idle) × CPU%`, `wallW = (cpuW + platformW) / PSU efficiency`, `cost = kWh × price`
  - default: TDP 77W / idle 12W / platform 22W / PSU 0.85 / 4.00 THB ต่อ kWh (แก้ได้ด้วย `statusPower*`)
  - endpoint `/api/power` (วัตต์, ระดับโหลด, kWh วัน/เดือน, projected, cost)
- **Host metrics**: CPU model/cores/OS/Java, system CPU %, load 1/5/15, CPU temp (coretemp), RAM, disk, host uptime
- **Load level**: Idle/Light/Normal/Busy/Heavy/Overloaded จาก CPU load + TPS + MSPT
- **กราฟเพิ่ม**: Power (W), System CPU %, อุณหภูมิ; CSV เพิ่ม `power_w,system_cpu_percent,cpu_temp_c`
- **Glossary**: section "What these numbers mean" อธิบายทุกค่า (Server / Host & Power / Worlds / Players)
- **World list แก้แล้ว**: แสดงเฉพาะ `lobby`/`main` + โลกที่มีผู้เล่น (เช่น `find` เฉพาะตอนมีคนอยู่)
  → the_nether/the_end ที่ปิดอยู่ไม่โชว์, `find` หายทันทีเมื่อผู้เล่นออก

---

## 11) หน้าเว็บสถานะ: ประวัติการขาย + กราฟราคา + คลังเซิร์ฟเวอร์ + รายได้ค่าธรรมเนียม

> แผนฉบับเต็ม: `docs/PLAN_SALES_WAREHOUSE_WEB.md`
> สถานะ: **P1–P19 ลงโค้ด+ดีพลอยแล้ว** (`/api/sales`, `/api/sales/items`, `/api/sales/history`, `/api/sales.csv`, `/api/purchases`, `/api/purchases/items`, `/api/purchases.csv`, `/api/warehouse`, `/api/warehouse.csv`, `/api/warehouse/listings`, `/api/income`, `/api/income.csv`, `/api/market/activity`, `/api/mods/updates`, `POST /api/warehouse/sell|auction|cancel`, แท็บ "การขาย & ราคา" + กราฟ + แท็บ "การซื้อ" + แท็บ "คลังเซิร์ฟเวอร์" + ฟอร์มแอดมิน + แท็บ "รายได้เซิร์ฟเวอร์" + แผงกิจกรรม + แท็บ "อัปเดตม็อด"; ของจาก `/sell` เข้าคลังอัตโนมัติ; write ปิดโดยค่าเริ่มต้น + auth/CSRF/rate limit/audit; ผู้เล่นซื้อสินค้าเซิร์ฟเวอร์ได้ที่ `/buy`; แจ้งเตือนในแชท/ตอนล็อกอิน; main world ไม่โหลด chunk/ไม่ tick เมื่อไม่มีผู้เล่น); P10–P15 (สกอร์บอร์ด/Discord/`/help`) เสร็จแล้ว 2026-12-02

- **ประวัติการขาย**: ✅ P1 ทําแล้ว — `/api/sales`, `/api/sales/items`, `/api/sales.csv` + แท็บ "การขาย & ราคา" (อ่าน `sales.jsonl` แบบ bounded); เหลือ `/api/sales/history` ใน P2
- **ประวัติการซื้อ (ฝั่งผู้ซื้อ)**: ✅ P16 ทําแล้ว/ดีพลอยแล้ว — `PurchaseTracker` → `config/timesmp/purchases.jsonl` + hook 4 เส้นทาง (`PlayerMarket.buy`, `ShopManager.commitBuy`, `AuctionManager.buyout`, `AuctionManager.settle`), `/api/purchases`, `/api/purchases/items`, `/api/purchases.csv` + แท็บ "การซื้อ" (KPI/ตาราง/ผู้ซื้อมากสุด/CSV)
- **กราฟราคา/ปริมาณ/ราคาที่ลดลง**: ✅ P2 ทําแล้ว — `PriceHistoryStore` (`market/price-history-YYYY-MM-DD.jsonl`, เก็บ `statusMarketHistoryDays`=30 วัน) + `/api/sales/history` + กราฟ 3 ตัวบนหน้าเว็บ (เลือกไอเท็ม/ช่วง 1ชม.–7วัน)
- **คลังเซิร์ฟเวอร์**: `ServerWarehouse` ใหม่ (append-only JSONL, **แตก shard ใหม่อัตโนมัติเมื่อไฟล์เต็ม — ไม่มี "คลังเต็ม"**) — **ของจาก `/sell` เข้าคลังอัตโนมัติ** (hook `ShopManager` 3 เส้นทาง) **รวมยอดต่อ `itemId` (แบบ A)** เฉพาะไอเท็มธรรมดา, ของมี NBT แยกตามสภาพ; ไม่มีคําสั่ง `/warehouse`/GUI; เว็บดูคลัง + สั่งลงขาย/ลงประมูล (ระบุ `qty` ได้)
- **ลงขาย/ประมูลจากเว็บ**: `POST /api/warehouse/auction|sell|cancel` (รันบน HTTP thread แบบไม่ผูก Minecraft) โดยใช้ `AdminService.createServerAuction` + `PlayerMarket` แบบ `serverOwned` — **เซิร์ฟตั้งราคาเองบนเว็บ, ราคาคงที่ใครซื้อก่อนได้, ไม่หักค่าธรรมเนียม**
- **รายได้เซิร์ฟเวอร์**: `IncomeReport` อ่าน `ledger.jsonl` จัดกลุ่ม (auction.fee/listfee, shop.buy, auction.server_sale, shop.sell, admin.*) + `/api/income` + CSV + แท็บ "รายได้เซิร์ฟเวอร์"
- **แจ้งเตือน**: ผู้เล่นออนไลน์→แชททันที, ผู้เล่นออฟไลน์→เก็บไว้ส่งตอนล็อกอิน (`MarketNotifier` + `MarketNoticeStore` + `AuctionTicker` + JOIN hook), รายการของเซิร์ฟเวอร์→แสดงบนหน้าเว็บ (`/api/market/activity`); ยังไม่ลงมือ
- **Auth (สำคัญ)**: เพิ่ม `statusWebAdminToken` แยกจาก token อ่าน (ว่าง = ปิด write), ส่งผ่าน header `X-Admin-Token`, กัน CSRF ด้วย custom header + same-origin, rate limit แน่นกว่า read, audit ทุก write
- **ยืนยันแล้ว**: ราคาคงที่เซิร์ฟตั้งเอง, ไม่หักค่าธรรมเนียม, ไม่ต้องมี `/warehouse`, ใช้ `currencyName` เดิม, ของเซิร์ฟเวอร์แจ้งบนเว็บ, ผู้ขายออฟไลน์เก็บข้อความ, คลังไม่จํากัดขนาด (แตกไฟล์), รวมยอดต่อ `itemId` (A), price-history 30 วัน

---

## 12) สกอร์บอร์ด 4 หน้า + Discord Bot สองทาง (`/sb`, `/time`, `/skin`) + ปรับ `/help`

> แผนฉบับเต็ม: `docs/PLAN_SCOREBOARD_DISCORD.md`
> สถานะ: **แผนเท่านั้น — ยังไม่ลงมือแก้โค้ด** (2026-12-01)

- **สกอร์บอร์ด**: `/sb` มี **4 หน้า** ทั้งในเกม (GUI) และ Discord — `deaths` (จํานวนการตาย), `sales` (**จํานวนชิ้นรวมที่ขายได้** ไม่นับเงิน), `money` (เงินคงเหลือ), `walked` (ระยะเดิน = `walk+sprint+crouch` รวมกัน — ยืนยันแล้ว); รองรับผู้เล่นออฟไลน์โดยอ่าน `world/stats/<uuid>.json` และ `sales-totals.json`
- **ยอดขายต่อผู้เล่น**: เพิ่ม `sales-totals.json` (items/coins/transactions ต่อ uuid) อัปเดตใน `SalesTracker.record()` + rebuild จาก `sales.jsonl` ถ้าไฟล์หาย
- **Discord เกม→Discord**: hook `ServerMessageEvents.CHAT_MESSAGE` ส่งผ่าน bot REST, escape markdown, ห้าม ping (`allowed_mentions.parse=[]`), คิวจำกัด + rate limit
- **Discord→เกม**: Gateway `MESSAGE_CREATE` → broadcast บน server thread, จำกัด 256 ตัวอักษร, cooldown, ข้ามบอท/เว็บฮุค; ต้องเปิด privileged intent `MESSAGE_CONTENT`
- **`/skin url` ใน Discord**: เปลี่ยนสกินผ่านลิงก์ PNG — ผูกบัญชี Discord กับ **ชื่อในเกมผ่านไฟล์ config** (`discordPlayerLinks=discordId=ชื่อ`), รองรับผู้เล่นออนไลน์ (เปลี่ยนทันที) และออฟไลน์ (มีผลตอนล็อกอินถัดไป), ตรวจ URL กัน SSRF + ขนาด ≤ 23 KB/64×64, cooldown + audit; คําสั่ง `/skin url`, `/skin whoami` (ไม่มี `/skin link` — แก้ที่ config)
- **Slash `/sb`**: เลือกหน้า deaths/money/walked/sales + limit + hidden; ตอบ embed
- **Slash `/time`**: เวลาในเกม/วันที่/ช่วง day-night/จำนวนผู้เล่นของแต่ละโลก; lobby แสดงเวลาจริงด้วย; ไม่มีพิกัด
- **สถาปัตยกรรม**: bot ฝังในม็อดด้วย JDK `HttpClient` + `WebSocket` (ไม่เพิ่ม dependency) — มี heartbeat/resume/backoff; token เก็บใน config ห้าม log
- **Config**: `discordEnabled=false`, `discordBotToken`, `discordGuildId`, `discordChatChannelId`, `discordBridgeGameToDiscord`, `discordBridgeDiscordToGame`, `discordMessageMaxLength`, `discordQueueCapacity`, `discordSkinEnabled`, `discordPlayerLinks`, `discordSkinRoleIds`, `discordSkinCooldownSeconds`, `discordSkinMaxBytes`, `discordSkinAllowedHosts`
- **`/help` ปรับใหม่**: จัด 4 โซน (พื้นฐาน/เศรษฐกิจ/ที่ดิน-บ้าน/สังคม-เดินทาง) + โซนแอดมิน, เพิ่มปุ่ม `/sb`/`/worlds`/`/skin`, แสดงราคา/คูลดาวน์จริงจาก config, รองรับ `/help <command>` — **P15**
- **เฟส**: P10 สกอร์บอร์ด 4 หน้า → P11 bridge → P12 slash → P13 skin → P14 สถานะบนเว็บ/เอกสาร/deploy → P15 `/help` (ทุกเฟสต้องรีสตาร์ทเซิร์ฟเวอร์)
- **ยืนยันแล้ว (2026-12-01)**: การขายนับเป็น **ชิ้นรวม** (ไม่นับเงิน), ผูกบัญชี Discord ผ่าน **ไฟล์ config** (`discordPlayerLinks`), "เดิน" = `walk+sprint+crouch` รวมกัน, `/time` = เวลาในเกม+เวลาจริงทุกโลก, ไม่มี `/skin reset`, token/guild/channel ตั้งใน config, บอทออนไลน์เฉพาะตอนเซิร์ฟเวอร์เปิด, ส่งขึ้น Discord เฉพาะแชทผู้เล่น
- **ไม่มีข้อค้างแล้ว** — พร้อมลงโค้ด P10

---

## 13) ตรวจอัปเดตม็อดจาก Modrinth บนหน้าเว็บ (P17)

> สถานะ: **ลงโค้ด+ดีพลอยแล้ว (2026-12-02)** — `/api/mods/updates`

- **ทำอะไร**: หน้า status มีแท็บ "อัปเดตม็อด" แสดงไฟล์ `.jar` ใน `mods/`, รุ่นที่ติดตั้ง, รุ่นล่าสุดบน Modrinth และสถานะ (ล่าสุดแล้ว/มีอัปเดต/ไม่พบบน Modrinth)
- **ทำงานฝั่งเซิร์ฟเวอร์เท่านั้น**: `ModrinthUpdater` คำนวณ SHA-1 ของทุก jar → `POST https://api.modrinth.com/v2/version_files` (รุ่นที่ติดตั้ง) + `POST .../version_files/update` (รุ่นล่าสุดที่ตรง `loaders`/`game_versions`) + `GET /v2/projects?ids=` (ชื่อ/slug) — เบราว์เซอร์ไม่ต่อออกนอก (CSP ยัง `connect-src 'self'`)
- **แคช**: `config/timesmp/status/modrinth-cache.json` (อยู่หลังรีสตาร์ท), ตรวจอัตโนมัติทุก `statusModrinthCheckHours` (ค่าเริ่มต้น 6 ชม.) และกด "ตรวจสอบเดี๋ยวนี้" ได้ (`/api/mods/updates?refresh=1`, throttle 10 วิ)
- **ไม่ดาวน์โหลด/แทนที่ jar อัตโนมัติ** — แจ้งเตือนอย่างเดียว
- **Config**: `statusModrinthEnabled=true`, `statusModrinthCheckHours=6`, `statusModrinthAutoCheck=true`, `statusModrinthGameVersion=26.3`, `statusModrinthLoader=fabric`, `statusModrinthTimeoutSeconds=20`
- **ผลทดสอบจริง (2026-12-02)**: 20 jars, จับคู่ได้ 19, มีอัปเดต 6 (c2me, fabric-api, lithium, ScalableLux, servercore, tectonic), `timesmp.jar` = local (ไม่พบบน Modrinth)
- **หมายเหตุ**: `timesmp.jar` ถูกนับรวมและแสดงเป็น "ไม่พบบน Modrinth" (ไม่ได้เผยแพร่) — ถ้าไม่ต้องการให้แสดง สามารถเพิ่มตัวกรองในอนาคตได้

---

## 14) ปรับ entity ในโลกให้เหลือ 0 (P18)

> สถานะ: **ทําแล้ว (2026-12-02)** — ลบ marker ใน main แล้ว, lobby ไม่แตะ

- **สิ่งที่พบ**: `/api/status` แสดง `main (minecraft:overworld) entities = 1`, `lobby = 0` — ตรวจด้วยคำสั่งในเกมแล้วเป็น **Armor Stand** (มองไม่เห็น, ไม่มีแรงโน้มถ่วง, tag `BBB`) ที่ `(8.5, -50, 0.5)` ใน main **ไม่ใช่ mob ที่เกิดใหม่** และไม่มี datapack/config ไหนอ้างถึง tag `BBB`
- **ที่ทำ**: `execute in minecraft:overworld run kill @e[type=minecraft:armor_stand,tag=BBB]` → log: `Killed Armor Stand`
- **ผลตรวจ**: `/api/status` → `main=0`, `lobby=0` (lobby ไม่ถูกแตะ)
- **ถ้าต้องการปิดการเกิดม็อบด้วย** (กัน entity ใหม่ในอนาคต): เพิ่ม `spawn-monsters=false`, `spawn-animals=false`, `spawn-npcs=false` ใน `server.properties` + gamerule `doMobSpawning false` ทุกโลก — ยังไม่ได้ทำเพราะผู้ใช้ขอแค่ให้ entity ใน main เป็น 0
- **กู้คืนได้**: ถ้า marker นี้มีประโยชน์ภายหลัง สามารถกู้จาก backup โลก (`backups/backup_world_2026-12-01_23-02-25.zip`) หรือสร้าง armor stand ใหม่ที่พิกัดเดิม

---

## 15) โลก main ต้องไม่ทํางานเมื่อไม่มีผู้เล่น รวมจุด spawn (P19)

> สถานะ: **ทําแล้ว/ตรวจหลังรีสตาร์ทแล้ว (2026-12-02)**

- **อาการ**: `/api/status` แสดง `main chunks = 25`, `mspt = 0.1` แม้มีผู้เล่น 0 คน — โลก main ยังโหลด chunk และ tick อยู่
- **สาเหตุจริง**: มี **forceload ค้างที่ chunk `[0,0]`** ใน `minecraft:overworld` (ตรวจด้วย `execute in minecraft:overworld run forceload query` → `A force loaded chunk was found ... at: [0, 0]`)
  - `TicketType.FORCED` มี flag `KEEP_DIMENSION_ACTIVE` → `TicketStorage.shouldKeepDimensionActive()` เป็น true → `ServerLevel.emptyTime` ถูกรีเซ็ตทุก tick จึงไม่ถึง 300 tick ที่ vanilla จะหยุด tick entity/block entity ของโลกที่ว่าง
  - chunk รอบ spawn 25 chunks จึงถูกโหลดค้างและ tick ต่อเนื่อง
  - ไม่ใช่ `spawnChunkRadius` (gamerule นี้ถูกถอดออกใน 26.3 — datafixer `GameRuleRegistryFix` สั่ง `remove("spawnChunkRadius")`) และไม่ใช่ armor stand (P18)
- **ที่ทํา**: `execute in minecraft:overworld run forceload remove all` → log: `Unmarked all force loaded chunks in minecraft:overworld`
- **ผลตรวจหลังรีสตาร์ท**: `forceload query` → `No force loaded chunks were found`; `/api/status` → `main chunks=0`, `entities=0`; ไฟล์ `world/dimensions/minecraft/overworld/data/minecraft/chunk_tickets.dat` ไม่มี `minecraft:forced` แล้ว (บันทึกถาวร)
- **พฤติกรรมที่ได้**: เมื่อไม่มีผู้เล่นใน main โลกจะไม่โหลด chunk / ไม่ tick entity/block entity หลัง 15 วินาที (vanilla `EMPTY_TIME_NO_TICK=300`); เมื่อมีผู้เล่นเข้า main chunk จะถูกโหลดตามปกติ
- **หมายเหตุ**: ยังไม่ตั้ง `pause-when-empty-seconds` เพราะจะหยุดทั้งเซิร์ฟเวอร์ (รวม lobby/หน้าเว็บ) — ผู้ใช้ขอเฉพาะโลก main
- **ถ้า forceload ถูกเพิ่มอีกในอนาคต**: โลก main จะกลับมาทํางาน — ตรวจด้วย `forceload query` และลบด้วย `forceload remove all`
