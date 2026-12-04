# แผนงาน: เอาต์ระบบลงขายของแอดมินออก + เพิ่มร้านซื้อของจากคลังเซิร์ฟเวอร์ในเกม

> **สถานะ: ลงมือทำตามแผนนี้แล้ว** (ลบระบบแอดมิน + เพิ่มร้านคลังในเกม) — เอกสารนี้เก็บไว้เป็นบันทึกการออกแบบ
> รายละเอียดด้านล่างคือสิ่งที่ทำจริง; ไฟล์ที่เพิ่ม: `WarehouseShop.java`, `WarehouseShopGui.java`, `WarehouseLegacyMigration.java`

---

## 1. เป้าหมาย

1. **ลบระบบ "ลงขายของของแอดมิน" ออกทั้งหมด** (ทำแล้ว) (ลงขายราคาคงที่ / ลงประมูลจากคลัง ผ่านหน้าเว็บแอดมิน) — เหลือไว้แค่ **ดูของในคลังเซิร์ฟเวอร์แบบอ่านอย่างเดียว** เหมือนเดิม
2. **เพิ่ม UI ในเกม** สำหรับซื้อของจาก **คลังเซิร์ฟเวอร์** (`ServerWarehouse`)
   - ราคาขาย = **5 เท่าของราคารับซื้อ** (`PriceService.sellPrice` = ราคาที่ร้านจ่ายให้ผู้เล่นตอน `/sell`)
   - มี **ระบบราคาขึ้นเมื่อมีคนซื้อเยอะ** (ดีมานด์/แรงกดดันการซื้อ) แล้วค่อย ๆ ลดกลับตามเวลา — แนวคิดเดียวกับราคาขายที่ปรับตามยอดขาย
   - ตอนกดซื้อ ให้ **เลือกจำนวน 5 / 10 / 16 / 32 / 64**
3. ไม่แตะระบบอื่น: `/sell`, ตลาดผู้เล่น (`/buy`, `PlayerMarket`), การประมูลของผู้เล่น (`/ah`, `AuctionManager`), ระบบกระเป๋าเงิน/กล่องพัสดุ ยังทำงานเหมือนเดิม

---

## 2. สถานะโค้ดปัจจุบัน (ที่ตรวจแล้ว)

| ส่วน | ไฟล์ | หมายเหตุ |
|---|---|---|
| คลังของที่ผู้เล่นขายให้เซิร์ฟเวอร์ | `ServerWarehouse.java` | JSONL shard, มี `all()`, `find(key)`, `reserveRow(key, qty, ref, kind)`, `release(ref)`, `forget(ref)`, `depositStack(...)` |
| ระบบลงขายของแอดมิน (จะลบ) | `ServerMarket.java` | listing ราคาคงที่ผูกกับคลัง + `server-listings.json` |
| คำสั่งเขียนของแอดมิน (จะลบ) | `WarehouseAdminService.java`, `status/WarehouseWriteApi.java` | `POST /api/warehouse/sell`, `/auction`, `/cancel`, `/close` |
| HTTP | `status/StatusHttpServer.java` | route `/api/warehouse*` (อ่าน), `/api/warehouse/*` (เขียน) |
| เว็บ | `web/market.html`, `web/app.js` | ตารางคลัง + ฟอร์มแอดมิน `#warehouse-admin` + ตาราง `#listings-table` + `#market-activity` |
| GUI ในเกม | `BuyGui.java` `openServer()/openServerDetail()` | หน้า "สินค้าเซิร์ฟเวอร์" ที่โชว์ listing ของแอดมิน |
| ราคา/ดีมานด์ | `PriceService.java` | `sellPrice()` (minor units), `multiplier()` = `1/(1+sold*0.0015)` ต่ำสุด 0.20, decay 2%/นาที, เก็บใน `price-dynamics.json` |
| ซื้อของจากร้านระบบ | `ShopManager.prepareBuy/commitBuy` | หักเงิน → ส่งของเข้า mailbox → `prices.recordBuy` (แบบอย่างที่ใช้ต่อ) |
| ต่อสาย | `ClaimMap.java`, `AuctionTicker.java` | `serverMarket`, `warehouseAdmin`, `WarehouseWriteApi` |

---

## 3. สิ่งที่ลบ (ระบบลงขายของแอดมิน)

### 3.1 ลบไฟล์
- `src/main/java/.../ServerMarket.java`
- `src/main/java/.../WarehouseAdminService.java`
- `src/main/java/.../status/WarehouseWriteApi.java`
- `src/test/java/.../ServerMarketTest.java`

### 3.2 แก้ไฟล์
- **`ClaimMap.java`**: ลบ field/getter `serverMarket()`, ลบการ `new ServerMarket(...)/load()/attachNotifier`, ลบ `new WarehouseAdminService(...)`, ลบ `new WarehouseWriteApi(...)` ออกจาก constructor ของ `StatusHttpServer`, เอา `serverMarket` ออกจาก `MarketWebApi` และ `AuctionTicker`
- **`AuctionTicker.java`**: ตัดพารามิเตอร์ `ServerMarket` / `serverMarket.retryPending()`
- **`MarketWebApi.java`**: ตัด field/constructor overload ที่มี `ServerMarket`, ลบ `listingsJson()` (`/api/warehouse/listings`) — คง `warehouseJson()` และ `warehouseCsv()` ไว้ (อ่านคลังได้เหมือนเดิม)
- **`status/StatusHttpServer.java`**: ลบ route `/api/warehouse/listings`, ลบ block `if (path.startsWith("/api/warehouse/"))` (write), ลบ field `warehouseWrite` และการส่งต่อ `WarehouseWriteApi`
- **`web/market.html`**: ลบ panel `#warehouse-admin` (ฟอร์ม key/qty/price/start/hours + ปุ่มลงขาย/ลงประมูล/รีเฟรช + ตาราง `#listings-table`), ลบคอลัมน์ปุ่ม "ใช้" ในตารางคลัง, ลบ panel `#market-activity` (กิจกรรมร้านเซิร์ฟเวอร์), ปรับข้อความหัวเรื่องเป็น "คลังเซิร์ฟเวอร์ (อ่านอย่างเดียว)"
- **`web/app.js`**: ลบ `doSell/doAuction/cancelListing/closeAuction/fetchListings/renderListings/fetchActivity/renderActivity`, `adminPost` ที่ไม่ใช้แล้ว, ปุ่ม `data-key` ที่ส่งค่าเข้าฟอร์ม, `fetchWarehouse()` ยังอยู่
- **`BuyGui.java`**: ลบ `openServer/openServerDetail/serverError` (แทนด้วย GUI ใหม่ในหัวข้อ 4.3)
- **เอกสาร**: `README.md`, `docs.md`, `COMMANDS.md`, `help.md` — ลบส่วนที่พูดถึงการลงขาย/ลงประมูลจากหน้าเว็บแอดมิน และ `/api/warehouse/sell|auction|cancel|close`

### 3.3 Migration ของเก่า (สำคัญ — กันของหายจากคลัง)
`ServerMarket` จองของจากคลังด้วย `warehouse.reserveRow(...)` → ในข้อมูลคลังเป็น event `RESERVE` ที่ยังไม่ถูก `RELEASE`/`FORGET`
เมื่อลบคลาสนี้ ของที่ถูกจองจะค้าง deducted ตลอดไป ต้องทำครั้งเดียวตอน start:
- ที่ `ClaimMap` (หรือ utility ใหม่ `WarehouseLegacyMigration`):
  - ถ้ามีไฟล์ `config/timesmp/market/server-listings.json` → อ่าน listing ที่ `status = ACTIVE` แล้วเรียก `warehouse.release(id)` คืนของเข้าคลัง
  - `SOLD`/`CANCELLED` ไม่ต้องคืน (ปิดจบแล้ว)
  - rename ไฟล์เป็น `server-listings.json.removed-<timestamp>` เพื่อไม่ให้ทำงานซ้ำ
- ถ้าอ่านไฟล์พัง ให้ log warning แล้ว rename ทิ้ง (ไม่บล็อกการ start)
- ประมูลของเซิร์ฟเวอร์ที่ยัง ACTIVE อยู่: ปล่อยให้ `AuctionManager` ปิดตามเวลาเหมือนเดิม (ไม่สร้างใหม่แล้ว) — winner ได้ของ, ไม่มีคน bid ของกลับเข้า consignment ตาม flow เดิม

---

## 4. สิ่งที่เพิ่ม: ร้านซื้อของจากคลังเซิร์ฟเวอร์

### 4.1 สูตรราคา (`PriceMath` + `WarehouseShopPricing`)

หน่วยเงินทั้งหมดเป็น **minor units** (1 eria = 100) เหมือน `PriceService`

```
sellUnit   = prices.sellPrice(itemId)            // ราคารับซื้อปัจจุบัน (มี multiplier ตามดีมานด์เดิมอยู่แล้ว)
baseUnit   = ceil(sellUnit * FIVE_X)             // FIVE_X = 5
pressure   = จำนวนชิ้นที่ถูกซื้อจากร้านคลัง ( decays 2%/นาที )
surgePct   = min(SURGE_MAX_PCT, pressure * SURGE_PER_UNIT_PCT)
unitPrice  = max(baseUnit + 1, ceil(baseUnit * (100 + surgePct) / 100))
total      = unitPrice * qty                     // ราคาต่อหน่วยล็อก ณ ตอนกดยืนยัน
```

ค่าเริ่มต้น (config ได้):
- `warehouseShopMultiplier = 5` (เท่าของราคารับซื้อ)
- `warehouseShopSurgePerUnitPercent = 2` → ซื้อสะสม 10 ชิ้น = +20%, 50 ชิ้น = +100%
- `warehouseShopSurgeMaxPercent = 300` → ราคาสูงสุด 4× ของ base (5× → ไม่เกิน 20× ราคารับซื้อ)
- decay ของ `pressure`: 2% ต่อนาที (สูตรเดียวกับ `PriceService.applyDecay`) และมี floor 0

ตัวอย่าง (sellUnit = 10.00 eria = 1000 minor):
| pressure | ราคา/ชิ้น | 5 ชิ้น | 64 ชิ้น |
|---|---|---|---|
| 0 | 50.00 | 250 | 3,200 |
| 32 | 82.00 | 410 | 5,248 |
| 64 | 114.00 | 570 | 7,296 |
| 300+ (cap) | 200.00 | 1,000 | 12,800 |

- ราคาต่อหน่วยใช้ค่าเดียวกันทั้ง 5/10/16/32/64 (ไม่ปรับตามจำนวนที่เลือก) และคิดเงินด้วยราคาที่อ่านได้ตอนกดยืนยัน
- รับประกัน `unitPrice > sellUnit` เสมอ (5×) → ซื้อแล้วเอาไปขายคืนไม่ได้กำไร (no arbitrage) เหมือน `PriceMath`
- persist: `config/timesmp/market/warehouse-shop.json` → `{"version":1,"pressure":{itemId:units},"lastDecay":{itemId:ms}}` เขียนแบบ atomic (`.tmp` → move) และโหลดตอน `loadCache()` ของร้าน

### 4.2 คลาสใหม่ `WarehouseShop` (ธุรกิจ/เงิน/ของ)

ไฟล์: `src/main/java/studio/timeandtime/claimmap/WarehouseShop.java`

รับผิดชอบ:
- `List<Row> rows()` — ของที่ขายได้: `warehouse.all()` กรอง `count > 0`, `ItemRegistryAdapter.exists(itemId)`, `!prices.isBlocked(id)`, `prices.sellPrice(id)` มีค่า
- `long unitPrice(String itemId)` / `Quote quote(String key, int qty)` — คำนวณราคา (pure math ผ่าน `PriceMath`)
- `BuyOutcome buy(ServerPlayer buyer, String rowKey, int qty, String ref)` ทำตามลำดับ **ใน `synchronized (Market.LOCK)`**:
  1. ตรวจ `isDisabled()` (economy/mailbox/auction), `economy.isFrozen`, `prices.isBlocked`
  2. `warehouse.reserveRow(rowKey, qty, ref, "warehouse_shop")` — ไม่พอ = `NOT_ENOUGH_STOCK`
  3. เช็ค `mailbox.hasCapacity(buyer, entries)` — ไม่พอ = `MAILBOX_FULL` + `warehouse.release(ref)`
  4. `economy.withdraw(buyer, total, "warehouse.buy:" + itemId, ref)` — ไม่พอ = `INSUFFICIENT` + release
  5. สร้าง mail entry จาก `ServerWarehouse.deliveryJson(row.itemId, row.itemJson)` (decode → encode ต่อ stack ตาม maxStackSize)
  6. `mailbox.add` ทุกรายการ; พังกลางทาง → คืนเงิน + `warehouse.release(ref)` + ลบ entry ที่เพิ่มแล้ว
  7. สำเร็จ → `warehouse.forget(ref)`, `recordPurchase(itemId, qty)` (เพิ่ม pressure), `PurchaseTracker.record(buyer, name, ConsignmentManager.SERVER, itemId, label, qty, total, "warehouse", ref)`
  8. `ServerWarehouse` มี lock ของตัวเอง — ห้ามเรียกซ้อนจาก HTTP thread, เรียกจาก server thread เท่านั้น (เหมือน `ShopManager`)
- `recordPurchase(itemId, qty)` + `applyDecay()` + `writeSnapshot()` (เรียกจาก tick ทุก 30 วิ ร่วมกับ `PriceService` ไม่ต้องมี scheduler ใหม่ — ใช้ `PriceService` tick ที่มีอยู่หรือเพิ่ม callback)

### 4.3 GUI ในเกม `WarehouseShopGui`

ไฟล์ใหม่: `src/main/java/studio/timeandtime/claimmap/WarehouseShopGui.java`
ใช้ `VirtualChestMenu` + `GuiButtons` แบบเดียวกับ `BuyGui`/`SellGui`

**หน้า 1 — รายการของในคลัง (6 แถว, 45 ช่อง, แบ่งหน้า)**
- ไอคอนไอเท็มจริง (`ItemCodecs.decode` จาก deliveryJson) + ชื่อ + lore:
  - `§eคงเหลือในคลัง: xN`
  - `§eราคา/ชิ้น: §6<unitPrice> <currency>` (อัปเดตทุกครั้งที่เปิด/รีเฟรช)
  - `§eซื้อได้: 5 / 10 / 16 / 32 / 64`
  - ถ้าเงินไม่พอ → บรรทัดแดง `เงินไม่พอ`
- แถบล่าง: ย้อนกลับ/ถัดไป, ยอดเงิน, รีเฟรช, กลับ `/buy`
- คลิกไอเท็ม → หน้าเลือกจำนวน

**หน้า 2 — เลือกจำนวน (3 แถว)**
- ช่อง 13: ไอเท็ม + สรุป (คงเหลือ, ราคา/ชิ้น)
- ช่อง 10–14: ปุ่ม 5 ปุ่ม `[ซื้อ 5] [ซื้อ 10] [ซื้อ 16] [ซื้อ 32] [ซื้อ 64]`
  - lore แต่ละปุ่ม: `ราคารวม: <qty × unitPrice>` และ `ต้องมีเงิน ≥ ...`
  - ปุ่มที่ `qty > stock` หรือเงินไม่พอ → ตั้งชื่อเทา `§8[ซื้อ N] (ของ/เงินไม่พอ)` และกดไม่ทำงาน (เช็คซ้ำตอนคลิก)
  - **กรณีสต็อก < 5**: แสดงปุ่มพิเศษ `[ซื้อเท่าที่มี N]` (N = stock) เพื่อไม่ให้ซื้อไม่ได้เลย
- ช่อง 22: ย้อนกลับไปหน้ารายการ
- หลังซื้อสำเร็จ: ข้อความ `§aซื้อ <label> x<qty> สำเร็จ −<total> <currency> (ของอยู่ที่ /mail)` แล้วเปิดหน้ารายการใหม่ (สต็อก/ราคาอัปเดต)
- error → ข้อความแดงตาม `Result` (คลังไม่พอ / เงินไม่พอ / กล่องพัสดุเต็ม / บัญชีถูกระงับ / ร้านปิด)

**จุดเข้า**
- `BuyGui` ช่อง 50: เปลี่ยนชื่อเป็น `§6[คลังเซิร์ฟเวอร์]` → เรียก `WarehouseShopGui.open(...)` (ไม่ต้องมีข้อมูล listing แล้ว)
- คงปุ่มในหน้าหลัก/`/buy` เดิม ไม่เพิ่มคำสั่งใหม่ (ยกเว้นอยากได้ `/shop` — ระบุในหัวข้อ 8)

### 4.4 Config ใหม่ (`ClaimMapConfig`)
เพิ่ม 3 คีย์ (โหลด/บันทึก/validate แบบเดียวกับคีย์อื่น):
- `warehouseShopMultiplier` (default `5`, ช่วง 2–20)
- `warehouseShopSurgePerUnitPercent` (default `2`, ช่วง 0–50)
- `warehouseShopSurgeMaxPercent` (default `300`, ช่วง 0–2000)

### 4.5 หน้าคลังบนเว็บ (อ่านอย่างเดียว)
- คง `/api/warehouse` + `/api/warehouse.csv` และตารางเดิม
- เพิ่มคอลัมน์ (อ่านอย่างเดียว) `ราคาร้าน` = `unitPrice` ปัจจุบัน เพื่อให้แอดมินเห็นราคาที่ผู้เล่นจะจ่าย (ไม่ใช่ฟอร์มแก้ไข)
- ไม่มี endpoint เขียนใด ๆ จากหน้าเว็บอีก

---

## 5. ผลกระทบ/สิ่งที่ต้องเช็คให้ไม่พัง

- `ServerMarket` ถูกอ้างใน `ClaimMap`, `BuyGui`, `AuctionTicker`, `MarketWebApi`, `WarehouseAdminService`, `ServerMarketTest` → แก้ครบทุกจุด (คอมไพล์ผ่าน)
- `MarketWebApi` มี constructor หลาย overload ที่ใช้ในเทสต์/`StatusHttpServer` → ต้องไล่แก้ signature ให้ตรง
- `WarehouseWriteApi` ถูกลบ → `StatusHttpServer` ต้องไม่เหลือ field/route อ้างถึง; ตัด route `/api/warehouse/*` ออกจาก audit-name mapping ด้วย
- ข้อมูล `server-listings.json` เก่าต้อง migrate (§3.3) ไม่งั้นของค้างหายจากคลัง
- `warehouse.reserveRow` จองเฉพาะ row เดียว — การซื้อจึงอิง `rowKey` ที่ผู้เล่นคลิก (NBT variant แยกแถว) ราคาคิดตาม `itemId`
- อย่าใช้ `ServerWarehouse` จาก HTTP thread; การซื้อ/GUI อยู่ใน server thread
- ไม่แตะ `prices.recordBuy/sell` ของร้านระบบ — pressure ของร้านคลังเป็นคนละตัว นับในไฟล์ของตัวเอง

---

## 6. เทสต์ที่จะเพิ่ม/แก้

- `PriceMathTest` (หรือไฟล์ใหม่ `WarehousePriceTest`): 5×, ปัดขึ้น, cap, decay, `unitPrice > sellUnit` เสมอ, overflow
- `WarehouseShopTest` (ใหม่, ไม่ต้องใช้ registry จริง ถ้าแยก prepare/commit เหมือน `ShopBuyTest`):
  - ซื้อสำเร็จ → เงินลด, ของออกจากคลัง, mail เข้า, pressure เพิ่ม, ราคาครั้งถัดไปสูงขึ้น
  - สต็อกไม่พอ / เงินไม่พอ / mailbox เต็ม → ไม่มีการเปลี่ยนแปลงใด ๆ (atomic)
  - decay แล้วราคาลดกลับ, โหลด/เซฟ `warehouse-shop.json`
  - reserve/release: ซื้อล้มเหลวแล้วของกลับเข้าคลังครบ
- `ShopWarehouseTest` / `ServerWarehouseTest`: ยังผ่าน (ไม่แก้ API ของ `ServerWarehouse`)
- ลบ `ServerMarketTest`
- รัน `./gradlew test` (หรือ `./gradlew build -x test` ถ้าเทสต์ต้องใช้ env) และแก้เทสต์ที่พังจากการลบคลาส

---

## 7. ลำดับงาน

1. **[ลบ]** ลบ `ServerMarket`, `WarehouseAdminService`, `WarehouseWriteApi`, `ServerMarketTest` + แก้ `ClaimMap`, `AuctionTicker`, `MarketWebApi`, `StatusHttpServer`, `BuyGui` ให้คอมไพล์ผ่าน
2. **[เว็บ]** ทำ `market.html`/`app.js` เป็นคลังอ่านอย่างเดียว (+ คอลัมน์ราคาร้าน) และลบ JS แอดมิน
3. **[Migration]** เขียน `WarehouseLegacyMigration` คืนของจาก `server-listings.json` ACTIVE แล้ว rename ไฟล์ + log
4. **[ราคา]** เพิ่ม `PriceMath.warehouseUnitPrice(...)`, คลาส `WarehouseShop` (pressure/decay/persist), config 3 คีย์, ผูก tick decay
5. **[GUI]** เขียน `WarehouseShopGui` (รายการ + เลือกจำนวน 5/10/16/32/64) และต่อปุ่มใน `BuyGui` ช่อง 50
6. **[ซื้อจริง]** ต่อ flow reserve → จ่ายเงิน → mail → forget/release + `PurchaseTracker` + ข้อความผลลัพธ์
7. **[เอกสาร]** อัปเดต `README.md`, `docs.md`, `COMMANDS.md`, `help.md`
8. **[ตรวจ]** `./gradlew test` + build, ทดสอบมือในเกม: คลิกซื้อทุกจำนวน, ของหมด, เงินไม่พอ, กล่องพัสดุเต็ม, ราคาขึ้นหลังซื้อรัว ๆ แล้วลดลงตามเวลา

---

## 8. สมมติฐาน / จุดที่ขอให้ยืนยันก่อนลงมือ

1. **"ระบบลงขายของแอดมิน" = ทั้งลงขายราคาคงที่และลงประมูลจากคลัง** (ลบทั้งคู่) — ถ้าต้องการเก็บ "ลงประมูล" ไว้ บอกได้ จะเหลือแค่ `ServerMarket` ที่ลบ
2. หน้าเว็บจะเหลือ **อ่านคลังอย่างเดียว** (ไม่มีฟอร์ม/ปุ่มใด ๆ) ตามคำว่า "ให้แค่มีการเช็คของในคลังเหมือนเดิม"
3. ไม่เพิ่มคำสั่งใหม่ (`/warehouse`, `/shop`) — เข้าผ่าน `/buy` → ปุ่มคลังเซิร์ฟเวอร์; ถ้าอยากได้คำสั่งลัดค่อยเพิ่ม
4. ราคา 5× และค่า surge/decay ด้านบนเป็นค่าเริ่มต้นที่ปรับผ่าน config ได้
5. ของที่มี NBT (เสน่ห์/ความเสียหาย) ขายได้ในราคาเดียวกับไอเท็มชนิดเดียวกัน (ไม่บวกเพิ่มตามสภาพ) — ถ้าต้องการคิดตามสภาพแบบ `sellValue` บอกได้
