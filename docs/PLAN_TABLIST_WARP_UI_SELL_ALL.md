# แผนงาน: Tab แยกตามโลก / วาร์ปแล้วปิด UI / ขายไอเท็มได้ทุกอย่าง

> สถานะ: **deploy แล้ว** (build `7f41242` + docs `c5ab55b`, 2026-12-01) — jar sha256 `c5722a2b...`, เซิร์ฟเวอร์สตาร์ทผ่านไม่มี error; รอผู้เล่นยืนยันในเกม

## 1) กด Tab แล้วเห็นผู้เล่นแยกตามโลก

### ปัญหา
ผู้เล่นทุกโลก (lobby, main, find, ...) ถูกแสดงใน Tab list แบบแบนรวมกัน มองไม่ออกว่าใครอยู่โลกไหน

### แนวทาง
- เพิ่ม `TabListManager` ทํางานทุก 20 ticks (1 วินาที)
- คํานวณชื่อโลกของผู้เล่นแต่ละคนจาก dimension key:
  - `timesmp:lobby` → `lobby`
  - `minecraft:overworld` (main) → `main`
  - อื่น ๆ → path ของ dimension เช่น `find`
- ตั้งชื่อใน Tab list เป็น `§e[lobby] §fชื่อ`, `§a[main] §fชื่อ`, `§b[find] §fชื่อ`
- ตั้ง `listOrder` ให้โลกเดียวกันได้เลขเดียวกัน (lobby=0, main=1, โลกอื่น = 2 + hash ของชื่อโลก) เพื่อให้ client เรียงผู้เล่นโลกเดียวกันติดกัน
- ส่ง `ClientboundPlayerInfoUpdatePacket` (actions `UPDATE_DISPLAY_NAME` + `UPDATE_LIST_ORDER`) ผ่าน `PlayerList.broadcastAll` เมื่อชื่อ/ลําดับเปลี่ยน (แคชค่าล่าสุดต่อผู้เล่น + refresh ทุก 200 ticks)
- ใน 26.3 `ServerPlayer#getTabListDisplayName` คืน `null` และ `#getTabListOrder` คืน `0` แบบคงที่ (ไม่มี field ให้ตั้ง) และ packet constructor รับ `Collection<ServerPlayer>` เท่านั้น จึงใช้ mixin `ServerPlayerTabListMixin` inject ที่ `RETURN` ของ getter ทั้งสองเพื่อคืนค่าโลก/ลําดับ (getter ทั้งสองถูกเรียกจาก `ClientboundPlayerInfoUpdatePacket.Entry(ServerPlayer)` ที่เดียว)

### ไฟล์
- `src/main/java/studio/timeandtime/claimmap/TabListManager.java` (ใหม่)
- `src/main/java/studio/timeandtime/claimmap/mixin/ServerPlayerTabListMixin.java` (ใหม่)
- `src/main/resources/timesmp.mixins.json` (ลงทะเบียน mixin)
- `src/main/java/studio/timeandtime/claimmap/ClaimMap.java` (ลงทะเบียน tick)
- `src/main/java/studio/timeandtime/claimmap/mixin/ServerPlayerTabListMixin.java` (ใหม่)
- `src/main/resources/timesmp.mixins.json` (ลงทะเบียน mixin)

## 2) กดวาร์ปไปโลกอื่นแล้วหน้า UI ต้องปิด

### ปัญหา
`WorldSelectGui.teleport` เรียก `player.closeContainer()` เฉพาะเส้นทาง main world ส่วนโลกอื่น (`wm.teleport`) ไม่ปิดหน้าจอ client จึงค้างเป็น chest GUI หลังวาร์ป

### แนวทาง
- เรียก `player.closeContainer()` ก่อนเริ่มวาร์ปทุกเส้นทาง (main + โลกอื่น) ใน `WorldSelectGui.teleport`
- ไม่กระทบระบบ cursor ที่เพิ่งแก้ เพราะ `closeContainer()` เป็นการปิดหน้าจอจริง (ส่ง close packet) ไม่ใช่การสลับ GUI

### ไฟล์
- `src/main/java/studio/timeandtime/claimmap/world/WorldSelectGui.java`

## 3) ขายไอเท็มได้ทุกอย่าง + คิดเงินตามหลอดการพัง

### ปัญหา
- `ItemCodecs.isPlain` ใช้ตัดสินของที่ร้านรับซื้อ ทําให้ไอเท็มที่มี component (ยา, อุปกรณ์ที่มี damage, ของมีชื่อ/เสน่ห์) ถูกคืนกลับ
- ราคาคิดจาก item id อย่างเดียว ไม่สนใจ durability

### แนวทาง
- เพิ่ม `ItemCodecs.durabilityFactor(ItemStack)`:
  - ถ้าไม่มี `MAX_DAMAGE` → 1.0
  - else `remaining = max(0, maxDamage - damage)`; factor = `remaining / maxDamage`
- เพิ่ม `ShopManager.sellValue(ItemStack)`:
  - `unit = prices.sellPrice(itemId)` (ราคาเต็มหลอด)
  - `perItem = max(1, round(unit * durabilityFactor))` เมื่อ factor > 0
  - คูณจํานวนใน stack (อุปกรณ์ซ่อมได้ส่วนใหญ่ stack = 1)
- ปลดล็อกการขาย:
  - `sellContainer` ประเมินราคาต่อ stack (ยา/ของมี component/อุปกรณ์เสียหายขายได้)
  - `sell(inventory, itemId, qty)` หักของก่อน แล้วรวมมูลค่าจริงจาก stack ที่หัก (คืนของถ้าเงินเกิน/ฝากเงินไม่สําเร็จ)
  - `sellFromSource` ใช้มูลค่าจริงของ stack
  - `takeItems` รับเฉพาะ stack ที่มีมูลค่า > 0
  - `sellableSummary` รวมไอเท็มทุกชนิดที่มีราคา (ไม่กรอง `isPlain`)
- เพิ่ม `inventoryValue(player, itemId)` และ `sellableValueSummary(player)` เพื่อแสดงยอดประเมินจริง
- `/sell all` แสดงยอดรวมตาม durability จริง
- `PriceGui` เพิ่มหมายเหตุ: อุปกรณ์ที่มีหลอดการพังได้เงินตามหลอดที่เหลือ และแสดงมูลค่าในกระเป๋าจริง
- ไอเท็มที่ไม่มีราคาในตาราง (ส่วนใหญ่เป็นของ creative-only เช่น barrier/bedrock) ยังคงขายไม่ได้ — ไม่เพิ่มราคา fallback เพื่อกันการสร้างเงินจากของที่ไม่ได้มาจากเกมปกติ

### ไฟล์
- `src/main/java/studio/timeandtime/claimmap/ItemCodecs.java`
- `src/main/java/studio/timeandtime/claimmap/ShopManager.java`
- `src/main/java/studio/timeandtime/claimmap/ClaimCommands.java`
- `src/main/java/studio/timeandtime/claimmap/PriceGui.java`

## 4) ตรวจสอบและ deploy
1. `git commit` + push → GitHub Actions build
2. ดาวน์โหลด `timesmp.jar` จาก release `latest`
3. backup jar เดิม → วาง jar ใหม่ → restart เซิร์ฟเวอร์
4. ตรวจ `logs/latest.log` ไม่มี ERROR / mixin error
5. ทดสอบในเกม:
   - กด Tab เห็นผู้เล่นแยกกลุ่มตามโลก
   - `/wo` คลิกวาร์ปโลกอื่นแล้วหน้า GUI ปิด
   - ขายยา/ดาบสึก/เกราะสึกใน `/sell` ได้เงินตามหลอด
   - `/sell all` ยอดรวมตรงกับของจริง
