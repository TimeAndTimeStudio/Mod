# แผน: ประวัติการขาย/การซื้อ + กราฟราคา + คลังเซิร์ฟเวอร์ + รายได้ค่าธรรมเนียม บนหน้าเว็บสถานะ

> วันที่: 2026-12-01 (อัปเดต 2026-12-02)
> สถานะ: **P1–P19 ลงโค้ด+ดีพลอยแล้ว** (สกอร์บอร์ด/Discord/`/help` = P10–P15 เสร็จ 2026-12-02; Discord ปิดอยู่จนกว่าจะใส่ token)
> ต่อยอดจาก: `docs/PLAN_STATUS_POWER_DETAIL.md`, `docs/PLAN_STATUS_GLOSSARY_WORLDS.md`
> เป้าหมายไฟล์: เพิ่มความสามารถให้หน้าเว็บ `http://<host>:8010/` (Java ล้วน) โดยไม่เพิ่ม nginx/Node/proxy

---

## 1) เป้าหมาย (สิ่งที่ผู้ใช้ขอ)

| # | สิ่งที่ต้องการ | คำอธิบาย |
| :-- | :-- | :-- |
| A | **เก็บประวัติการขายของผู้เล่นทั้งหมด** | ใครขายอะไร (item), จำนวน, ได้เงินเท่าไร, เมื่อไร |
| B | **กราฟราคาแต่ละชิ้น / ปริมาณขาย / ราคาที่ลดลง** | ดูแนวโน้มราคาต่อไอเท็ม + ปริมาณที่ถูกขาย + การปรับราคาลงตามไดนามิก |
| C | **นำของในคลังเซิร์ฟเวอร์ลงขาย/ลงประมูลได้จากหน้าเว็บ** | ของที่ผู้เล่น `/sell` เข้าคลังเซิร์ฟเวอร์อัตโนมัติ แล้วแอดมินตั้งราคาเองบนเว็บเพื่อ "ลงขาย" (ราคาคงที่ ใครซื้อก่อนได้) หรือ "ลงประมูล" |
| D | **แสดงเงินเซิร์ฟเวอร์ที่ได้จากค่าธรรมเนียมการขาย/ประมูลและอื่น ๆ** | รายรับ-รายจ่ายฝั่งเซิร์ฟเวอร์ แยกประเภท (ค่าธรรมเนียมประมูล/ยอดขายร้าน/รายจ่าย) |
| E | **เก็บประวัติการซื้อ (ฝั่งผู้ซื้อ)** | ใครซื้ออะไร จากใคร ราคาเท่าไร เมื่อไร — ดูคู่กับประวัติการขาย |

**ข้อบังคับเดิมที่ยังต้องคงไว้**
- Java ล้วน (`com.sun.net.httpserver`) bind `0.0.0.0:8010` — ห้าม nginx/Node/proxy
- ไม่โชว์พิกัด x/y/z ของผู้เล่น
- ธีมมืด, คำอธิบายไทย, แสดงข้อมูลเก่าต่อเนื่องหลังรีสตาร์ท
- เข้าผ่าน LAN/VPN เท่านั้น (ISP NAT)
- **หน้าเว็บเดิมเป็น read-only** → การเพิ่ม write action ต้องออกแบบ auth/CSRF ให้รัดกุมก่อน
- เงินทศนิยม 2 ตำแหน่ง (`Money.SCALE = 100`, 1 eria = 100 units)

---

## 2) สถานะปัจจุบัน (ของที่มีอยู่แล้ว — ใช้ได้ ไม่ต้องสร้างใหม่)

### 2.1 ข้อมูลการขาย — `SalesTracker`
- ไฟล์จริง `config/timesmp/sales.jsonl` (ปัจจุบัน ~140 บรรทัด) — append-only 1 บรรทัด/การขาย
- รูปแบบบรรทัด:
  ```json
  {"id":"sale_...","t":1796018560725,"player":"TAT","uuid":"...","itemId":"minecraft:dirt","label":"minecraft:dirt","count":5,"earned":5,"unitPrice":1,"scale":100,"source":"chest_gui"}
  ```
- โหลดเข้า memory ล่าสุด `MAX_IN_MEMORY = 2000` แถว
- มี `summary()` คืน totalSoldItems/totalCoinsPaid/totalTransactions + `topItems` + `topSellers` (top 10)
- มี `tail(limit, filterPlayer, filterItem)`
- **ยังไม่มี HTTP endpoint** ให้หน้าเว็บอ่าน → ต้องเพิ่ม

### 2.2 ประวัติราคา — `PriceService`
- เก็บ `history` ต่อไอเท็มเป็น `PriceHistoryPoint(t, price, sold)` ใน memory
- เพิ่มจุดเมื่อ `recordSale(item, qty)` และเมื่อราคาฟื้น (`applyDecay`)
- **จำกัดแค่ 50 จุด/ไอเท็ม** (`while (list.size() > 50) list.remove(0)`)
- persist ลง `config/timesmp/price-dynamics.json` (`history` object)
- มี `getHistory(rawItem)`, `soldUnits`, `multiplier(id)` (ราคาลดตามปริมาณขาย)
- **ยังไม่มี endpoint** และ 50 จุดน้อยเกินไปสำหรับกราฟ 7 วัน

### 2.3 คลังของที่เซิร์ฟเวอร์ถือ — `ConsignmentManager`
- ไฟล์ `config/timesmp/consignments.json` (ปัจจุบันยังไม่มีไฟล์ = ว่าง)
- โครงสร้าง `Entry{id, from, fromName, itemJson, itemId, count, label, depositedAt, status, auctionId}`
- เป็นที่พักของ:
  - ของที่ผู้เล่น "ฝาก" ไว้ให้แอดมินเปิดประมูล (`from` = uuid ผู้เล่น)
  - ของที่คืนจากประมูลเซิร์ฟเวอร์ที่ยกเลิก (`from = "server"`)
- API: `add(Plan)`, `pending()`, `pendingFrom(uuid)`, `take(id)`, `restore(e)`
- **นี่คือ "คลังเซิร์ฟเวอร์" ในทางปฏิบัติ** แต่ยังไม่มีทาง deposit จากแอดมินโดยตรง และไม่มี endpoint ให้เว็บอ่าน

### 2.4 ประมูลเซิร์ฟเวอร์ — `AuctionManager`
- `createServerAuction(itemJson, itemId, count, label, startPrice, buyout, hours)` — สร้างประมูลที่ `seller = "server"`, `serverOwned = true`
- เมื่อขายได้ (buyout/settle): เงินเข้า `Acct.SYSTEM` reason `auction.server_sale:<id>` (ไม่หัก fee เพราะเป็นของเซิร์ฟเวอร์เอง)
- ประมูลของผู้เล่นหัก `auctionFeePercent = 5` → `Acct.SYSTEM` reason `auction.fee:<id>`
- ค่าลงประกาศ `auctionListFeePercent = 0` → reason `auction.listfee:<id>`
- `AdminService.createServerAuction(actor, ip, consignmentId, startPrice, buyout, hours)` ห่อ logic นี้ + เขียน audit ให้แล้ว

### 2.5 ตลาดผู้เล่นราคาคงที่ — `PlayerMarket`
- ไฟล์ `config/timesmp/player-market.json`
- `create(CreatePlan)`, `buy(buyer, name, id)`, `cancel(actor, admin, id)`, `retryPending()`
- **ไม่มีค่าธรรมเนียม** (โอนผู้เล่น→ผู้เล่นตรง)
- ของถูกส่งเข้า mailbox ผู้ซื้อ/ผู้ขายเอง (`deliver`)
- **ไม่ผูกกับ Minecraft class** → เรียกจาก HTTP thread ได้ปลอดภัย

### 2.6 ระบบเงิน — `EconomyManager` + `ledger.jsonl`
- `ledger.jsonl` append-only: `{"seq","id","batch","t","from","to","amount","reason","ref"}`
- บัญชี: `P:<uuid>` ผู้เล่น, `E:<id>` escrow, `SYSTEM` เซิร์ฟเวอร์
- `systemNet()` = ยอดสุทธิฝั่งเซิร์ฟเวอร์ (ปัจจุบัน `-5,575,835` เพราะ `shop.sell` จ่ายผู้เล่นเยอะ)
- reason ที่กระทบ SYSTEM (จากข้อมูลจริง):
  - **เข้า SYSTEM**: `shop.buy:*`, `auction.fee:*`, `auction.server_sale:*`, `auction.listfee:*`, `admin.take`
  - **ออกจาก SYSTEM**: `shop.sell:*`, `admin.give`, `signup`
  - **ไม่กระทบ**: `market.buy:*` (ผู้เล่น↔ผู้เล่น), escrow moves
- **ยังไม่มี endpoint** สรุปฝั่งเซิร์ฟเวอร์

### 2.7 หน้าเว็บสถานะ — `StatusHttpServer` + `web/status.html`
- `StatusHttpServer` มี constructor `(config, collector, history)` → **ต้องฉีด dependency ใหม่**
- `handle()` ยัง ignore HTTP method (รับแต่ GET), มี rate limit 20 req/s, token ผ่าน `X-Status-Token`/`?token=`
- `statusWebToken = ""` (ว่าง) = เปิดอ่านให้ทุกคนบน LAN/VPN
- CSP ปัจจุบัน: `default-src 'none'; ... connect-src 'self'; form-action 'none'`
- `status.html` 1,163 บรรทัด, JS vanilla วาดกราฟ canvas เอง, มี `withToken()` ต่อท้าย query

---

## 3) ข้อจำกัดและหลักการออกแบบ

1. **HTTP thread ต้องไม่แตะ game state** — ใช้เฉพาะ class ที่ไม่ผูก Minecraft (`SalesTracker`, `ConsignmentManager`, `PlayerMarket`, `AuctionManager` ส่วน item, `EconomyManager`) และทุกตัวมี `Market.LOCK` กันอยู่แล้ว
2. **ของในเว็บเป็น itemJson (string)** ไม่ใช่ `ItemStack` — จึงไม่ต้องโหลด chunk/registry บน HTTP thread
3. **read-only เดิมต้องไม่พัง** — เพิ่ม endpoint ใหม่โดยไม่แตะของเดิม; write ต้องปิดโดยค่าเริ่มต้น
4. **auth ต้องมาก่อน write** — `statusWebToken` ว่างอยู่ = ห้ามใช้เป็น auth สำหรับ write เด็ดขาด
5. **โชว์ข้อมูลเก่าต่อเนื่อง** — sales/price/income ต้องอ่านจากไฟล์ (ไม่ใช่แค่ memory) เพื่อให้เห็นย้อนหลังแม้รีสตาร์ท
6. **ตัวเลขเงิน** — แสดงเป็น minor units หาร `Money.SCALE` (2 ตำแหน่ง) และใช้ชื่อสกุลจาก `config.currencyName`

---

## 4) โมเดลข้อมูล (Data model)

### 4.1 ประวัติการขาย (มีอยู่แล้ว — แค่อ่าน)
ไม่ต้องเปลี่ยนรูปแบบ `sales.jsonl` เพื่อความเข้ากันได้ย้อนหลัง แค่เพิ่ม index ตอนอ่าน

| ฟิลด์ | ชนิด | ใช้ทำอะไร |
| :-- | :-- | :-- |
| `t` | long (ms) | แกนเวลา/จัด bucket |
| `player`/`uuid` | string | ใครขาย |
| `itemId`/`label` | string | ขายอะไร |
| `count` | int | ปริมาณขาย (แกน "ปริมาณ") |
| `unitPrice` | long (minor) | ราคาต่อชิ้นจริง ณ ตอนขาย (แกน "ราคา") |
| `earned` | long (minor) | เงินที่ได้ |
| `source` | string | `chest_gui`/`inventory` (ที่มา) |

**การอ่านย้อนหลัง:** เพิ่ม `SalesTracker.readRange(fromMs, limit)` ที่อ่านไฟล์จริง (bounded tail) ไม่พึ่ง `MAX_IN_MEMORY` อย่างเดียว เพื่อให้ 7 วันมีข้อมูลครบ

### 4.2 ประวัติราคา (ต้องขยาย)
ปัจจุบัน 50 จุด/ไอเท็ม persist ลง `price-dynamics.json` แล้ว แต่ไม่พอสำหรับกราฟยาว

> ✅ **P2 ลงโค้ดแล้ว (2026-12-01):** `PriceHistoryStore` เขียน `config/timesmp/market/price-history-YYYY-MM-DD.jsonl` (เก็บ `statusMarketHistoryDays` วัน, ค่าเริ่มต้น 30) จาก `PriceService.recordSale`/`recordBuy`/`applyDecay`; `GET /api/sales/history?item=&range=&step=` รวมยอดจาก `sales.jsonl` + price-history เป็นชุด `t/count/unitPrice/price/multiplier`; หน้าเว็บมี dropdown เลือกไอเท็ม + กราฟ 3 ตัว (ราคา, ปริมาณ, ตัวคูณ)

**แนวทางที่เสนอ (เลือก 1):**
- **A (แนะนำ)**: คง `price-dynamics.json` เป็นแหล่งปัจจุบัน + เพิ่มไฟล์ใหม่ `config/timesmp/market/price-history-YYYY-MM-DD.jsonl` เขียน 1 บรรทัดเมื่อ `recordSale`/`applyDecay`:
  `{"t":..., "itemId":"...", "price":<sell หลังตัวคูณ>, "sold":<qty ที่ขายรอบนี้>, "multiplier":<ค่าลดราคา>}`
  - เก็บ 30 วัน, downsample ตอนอ่าน (แบบเดียวกับ `StatusHistoryStore`)
  - ทำให้ได้ทั้งกราฟราคาและกราฟ "ราคาที่ลดลง" (multiplier)
- **B**: เพิ่ม cap ใน memory เป็น 720 จุด + GC ตามอายุ — ง่ายกว่า แต่หายเมื่อรีสตาร์ทและเสี่ยงไฟล์บวม

> เลือก **A** เพื่อความต่อเนื่องหลังรีสตาร์ทและรองรับ 7d/30d

### 4.3 คลังเซิร์ฟเวอร์ — `ServerWarehouse` (ใหม่, ไฟล์แตกได้ไม่จำกัด)
> ✅ **P3 ลงโค้ดแล้ว (2026-12-01):** `ServerWarehouse` (append-only `market/warehouse-NNNN.jsonl`, shard rotation, aggregate plain per `itemId`, NBT แยกตาม JSON) + `GET /api/warehouse` + `GET /api/warehouse.csv` + แท็บ "คลังเซิร์ฟเวอร์" (อ่านอย่างเดียว)
> ✅ **P4 ลงโค้ดแล้ว (2026-12-01):** `ShopManager` ผูกคลังและฝากของทุกเส้นทาง `/sell` หลัง `economy.deposit` สําเร็จ (ล้มเหลว = ไม่ฝาก)

แยกจาก `ConsignmentManager` เดิม (ที่ยังใช้สำหรับของฝากผู้เล่นเพื่อเปิดประมูล) เพราะคลังจาก `/sell` ต้อง:
- **รวมยอดต่อ itemId** (แบบ A)
- **ไม่จำกัดจำนวน** — ไฟล์เต็มให้สร้างไฟล์ใหม่ต่อ (shard) ไม่ปฏิเสธของ

**รูปแบบไฟล์ (append-only JSONL, แบ่ง shard ตามขนาด)**
```
config/timesmp/market/warehouse-0001.jsonl
config/timesmp/market/warehouse-0002.jsonl
...
```
- 1 บรรทัด = 1 event: `{t, op, itemId, label, count, itemJson?, source?, ref}`
  - `op = DEPOSIT` (+count) จาก `/sell`
  - `op = RESERVE` (-count, `ref` = listing/auction id)
  - `op = RELEASE` (+count, `ref`) เมื่อยกเลิกรายการ
- เขียนลง shard ปัจจุบันจนถึงเพดาน (`warehouseShardMaxMb` หรือ `warehouseShardMaxEntries`) → **เปิด shard ถัดไปอัตโนมัติ**
- อ่านทุก shard แล้วรวมยอด: `itemId` (plain) หรือ `itemJson` (ของมี NBT/耐久)
- `all()` = สต็อกปัจจุบัน (ผลรวมทุก event ทุก shard)
- **ไม่มี "คลังเต็ม"** เพราะไม่มีเพดานรวม; ไฟล์เดียวใหญ่เกินก็แตกไฟล์
- (อนาคต) `compact()` รวม shard เก่าเป็น snapshot ได้ โดยไม่กระทบผู้อ่าน

**API ของ store**
- `depositStack(itemJson, itemId, count, label, source)` — เรียกจาก `ShopManager`
- `reserve(itemId, qty, ref, kind)` — ตัดสต็อกเมื่อลงขาย/ประมูล (คืน false ถ้าไม่พอ)
- `release(ref)` — คืนของเข้าคลังเมื่อยกเลิกรายการ
- `all()`, `find(key)`, `totalsByItem()` — สำหรับเว็บ

**หมายเหตุ:** `ConsignmentManager` เดิมคงไว้สำหรับของฝากผู้เล่น/ของคืนจากประมูล ไม่ปนกับคลัง `/sell`

### 4.4 เส้นทางที่ของเข้ามาในคลัง (ยืนยันแล้ว)
> ✅ **P4 ลงโค้ดแล้ว (2026-12-01):** ฝากของใน `ShopManager.sell` (มือ/ทั้งหมด), `sellFromSource`, `sellContainer` (GUI `/sell`) หลัง `economy.deposit` สําเร็จเท่านั้น; ทดสอบด้วย `ShopWarehouseTest` (จําลอง `ShopManager.sell` จริง + `ServerWarehouse` จริง)

- **ของจาก `/sell` เข้าคลังอัตโนมัติ** (ทางหลัก) — หลังหักเงินสำเร็จ
- ผู้เล่นฝากของเพื่อประมูล = `ConsignmentManager` เดิม (ไม่เปลี่ยน)
- ของคืนจากประมูลที่ยกเลิก = `ConsignmentManager` เดิม

จุดที่ต้อง hook (server thread อยู่แล้ว):
- `ShopManager.sell(...)` — หลัง `economy.deposit` สำเร็จ → `warehouse.depositStack(...)`
- `ShopManager.sellFromSource(...)` — หลัง deposit สำเร็จ → `depositStack(...)`
- `ShopManager.sellContainer(...)` — หลัง deposit สำเร็จ → `depositStack(...)`

กติกาการเก็บ:
- **ไอเท็มธรรมดา** (`ItemCodecs.isPlain`) **รวมยอดตาม `itemId` (แบบ A)** — ตัวอย่างจริง: ขาย 161 ครั้ง → เหลือ 54 ชนิด
- **ไอเท็มมี NBT/เสน่ห์/耐久เสีย** แยกตาม `itemJson` ตามสภาพจริง
- ถ้า `economy.deposit` ล้มเหลว ของถูกคืนผู้เล่น → **ห้าม** เพิ่มเข้าคลัง (กันของซ้ำ)
- **ไม่มีคำสั่ง `/warehouse deposit` และไม่มี GUI** ตามคำสั่งผู้ใช้
- **ไฟล์เต็ม → สร้างไฟล์ใหม่** ไม่ทิ้งของ
- ตอนลงขายจากเว็บ **เลือกจำนวน (qty)** ได้ เพราะสต็อกรวมอาจมีเยอะ (เช่นมี 294 ชิ้น จะลงแค่ 100 ก็ได้)

### 4.5 รายได้เซิร์ฟเวอร์ (อ่านจาก ledger)
ไม่สร้างไฟล์ใหม่ — อ่าน `ledger.jsonl` แล้วจัดกลุ่มตาม prefix ของ `reason`:

| กลุ่ม | reason ที่นับ | ความหมาย |
| :-- | :-- | :-- |
| ค่าธรรมเนียมประมูล | `auction.fee`, `auction.listfee` | เซิร์ฟเวอร์ได้จากค่าธรรมเนียม |
| ยอดขายร้านเซิร์ฟเวอร์ | `shop.buy` | ผู้เล่นซื้อของจากร้าน = รายรับเซิร์ฟเวอร์ |
| ยอดขายของเซิร์ฟเวอร์ | `auction.server_sale`, `market.server_sale` (ใหม่) | ของในคลังที่ขายได้ |
| รายจ่ายเซิร์ฟเวอร์ | `shop.sell`, `admin.give`, `signup` | เซิร์ฟเวอร์จ่ายออก (ติดลบ) |
| อื่น ๆ | `admin.take` ฯลฯ | ปรับสมดุลแมนนวล |
| **รวมสุทธิ** | ทุกอย่างที่แตะ `SYSTEM` | ต้องเท่ากับ `systemNet()` |

---

## 4.6) การแจ้งเตือนเมื่อมีคนซื้อ/กดประมูล (เพิ่มตามคำสั่งผู้ใช้)

**เป้าหมาย:** แจ้งเจ้าของเมื่อรายการมีความเคลื่อนไหว
- ผู้เล่น **ออนไลน์** → เห็นข้อความในแชททันที
- ผู้เล่น **ออฟไลน์** → เก็บข้อความไว้ให้อ่านตอนล็อกอินครั้งถัดไป
- รายการของ **เซิร์ฟเวอร์** (owner = server) → แสดงใน **หน้าเว็บของเซิร์ฟเวอร์**

| เหตุการณ์ | ผู้รับ | ช่องทาง |
| :-- | :-- | :-- |
| ผู้เล่นซื้อ listing ราคาคงที่ (`PlayerMarket`) | ผู้ขาย | แชท (ออนไลน์) / เก็บไว้ส่งตอนล็อกอิน (ออฟไลน์) |
| มีคนกดประมูล (bid) | เจ้าของ auction | แชท (ออนไลน์) / เก็บไว้ส่งตอนล็อกอิน (ออฟไลน์) |
| ถูกแซงราคา (outbid) | ผู้เสนอคนก่อน | แชท (ออนไลน์) / เก็บไว้ส่งตอนล็อกอิน (ออฟไลน์) |
| ประมูลจบ/ขายได้ (buyout/settle) | ผู้ขาย | แชท (ออนไลน์) / เก็บไว้ส่งตอนล็อกอิน (ออฟไลน์) |
| รายการของ **เซิร์ฟเวอร์** ถูกซื้อ/ประมูล | หน้าเว็บเซิร์ฟเวอร์ | **activity feed บนเว็บ** (+ เก็บประวัติ) |

**แนวทางทำ**
- `MarketNotifier` — queue สำหรับส่งแชททันทีให้ผู้เล่นที่ออนไลน์
- `MarketNoticeStore` — ไฟล์ `config/timesmp/market/notices.jsonl` เก็บทุก notice:
  - `to` = uuid ผู้เล่น หรือ `"server"` สำหรับรายการเซิร์ฟเวอร์
  - ฟิลด์: `{id, t, to, type, itemId, label, count, amount, fromName, ref, delivered}`
  - เก็บ `marketNoticeKeepDays` วัน (ค่าเริ่มต้น 30)
- `AuctionManager` (bid/buyout/settle) และ `PlayerMarket.buy` โยน notice **หลัง** commit เงินสำเร็จ
- `AuctionTicker` drain queue → ถ้าผู้รับออนไลน์ส่งแชททันที + mark delivered; ถ้าออฟไลน์ปล่อยไว้ในไฟล์
- hook `ServerPlayConnectionEvents.JOIN` → ดึง notice ที่ยัง `delivered=false` ของ uuid → ส่งแชท (สรุปหลายรายการเป็นข้อความเดียว) → mark delivered
- รายการ `seller = "server"` → เขียน notice `to="server"` แล้วแสดงผ่าน `/api/market/activity` + แผงบนเว็บ **ไม่ส่งแชทให้แอดมิน** (เว้นแต่เปิด config)
- ไม่ส่งแชทใน `Market.LOCK`; ไฟล์ notice มี lock ของตัวเอง
- **กันสแปม**: throttle ต่อรายการ + สรุป notice หลายอันตอนล็อกอินเป็นข้อความเดียว

**Config ที่เกี่ยวข้อง**

| Key | ค่าเริ่มต้น | ความหมาย |
| :-- | :-- | :-- |
| `chatNotifyMarket` | `true` | เปิดแจ้งเตือนซื้อ/ประมูล |
| `chatNotifyOutbid` | `true` | แจ้งคนที่ถูกแซงราคา |
| `webNotifyServerSales` | `true` | แสดงกิจกรรมรายการเซิร์ฟเวอร์บนเว็บ |
| `chatNotifyThrottleSeconds` | `5` | กันสแปมแจ้งเตือนต่อรายการ |
| `marketNoticeKeepDays` | `30` | เก็บ notice (รวมที่ยังไม่ส่ง) กี่วัน |

## 4.7) ประวัติการซื้อ — `PurchaseTracker` (ใหม่, ฝั่งผู้ซื้อ)

"การขาย" (4.1) เก็บฝั่ง **คนขาย**; ส่วนนี้เก็บฝั่ง **คนซื้อ** ให้เห็นว่าใครซื้ออะไร ราคาเท่าไร จากใคร — เป็นเงาสะท้อนของกันและกัน

**ไฟล์:** `config/timesmp/purchases.jsonl` (append-only 1 บรรทัด/การซื้อ, รูปแบบเดียวกับ `sales.jsonl`, bounded read)

| ฟิลด์ | ชนิด | ความหมาย |
| :-- | :-- | :-- |
| `id` | string | `pur_<t>_<buyer8>_<n>` |
| `t` | long (ms) | เวลาซื้อ |
| `buyer`/`uuid` | string | ใครซื้อ |
| `seller` | string | ใครขาย (`ชื่อผู้เล่น` หรือ `server`) |
| `sellerUuid` | string | uuid ผู้ขาย (ว่างถ้าเป็นเซิร์ฟเวอร์) |
| `itemId`/`label` | string | ซื้ออะไร |
| `count` | int | จํานวนชิ้น |
| `spent` | long (minor) | เงินที่จ่ายรวม |
| `unitPrice` | long (minor) | ราคาต่อชิ้น |
| `source` | string | `market` / `shop` / `auction_buyout` / `auction_bid` |
| `ref` | string | listing/auction id (ใช้อ้างอิง) |
| `scale` | int | `Money.SCALE` (เหมือน sales) |

**จุด hook (บันทึกหลัง commit เงินสําเร็จเท่านั้น — อยู่ใน `Market.LOCK` อยู่แล้ว)**

| เส้นทาง | ไฟล์/เมธอด | source | seller |
| :-- | :-- | :-- | :-- |
| ผู้เล่นซื้อ listing ราคาคงที่ | `PlayerMarket.buy` | `market` | ผู้ตั้งขาย |
| ผู้เล่นซื้อจากร้านเซิร์ฟเวอร์ | `ShopManager.commitBuy` (หลัง `withdraw` OK) | `shop` | `server` |
| ผู้เล่นซื้อทันทีในประมูล | `AuctionManager.buyout` | `auction_buyout` | ผู้ขาย/`server` |
| ผู้เล่นชนะประมูลตอนจบ | `AuctionManager.settle` (เมื่อ `a.highBidder != null`) | `auction_bid` | ผู้ขาย/`server` |

- เขียนแบบ synchronized + append-only เหมือน `SalesTracker` (ไม่ทิ้งข้อมูล); 1 การซื้อ = 1 บรรทัด
- ไม่บันทึกการซื้อที่ **ล้มเหลว** (`INSUFFICIENT`/`FROZEN`/`CLOSED`) — เฉพาะที่สําเร็จ
- ฝั่ง `shop` คู่กับรายได้เซิร์ฟเวอร์ (4.5): `shop.buy` = เซิร์ฟเวอร์รับเงิน
- **totals (เสริม):** `config/timesmp/purchase-totals.json` ต่อผู้ซื้อ (items/spent/transactions) เผื่อทําอันดับ "ผู้ซื้อมากสุด" ในอนาคต; rebuild จาก `purchases.jsonl` ถ้าหาย

---

## 5) Endpoint ที่จะเพิ่ม (API)

### 5.1 Read (สาธารณะเหมือนเดิม — ผ่าน token/rate limit เดิม)

| Method | Path | Query | คืนอะไร |
| :-- | :-- | :-- | :-- |
| GET | `/api/sales` | `range` `player` `item` `limit` | summary + รายการขายล่าสุด (กรองได้) |
| GET | `/api/sales/items` | `range` | สรุปรายไอเท็ม: จำนวนขาย, เงินรวม, ราคาเฉลี่ย, min/max ต่อ unit |
| GET | `/api/sales/history` | `item` `range` `step` | time series: `t[]`, `unitPrice[]`, `count[]` (รวมจาก sales + price history) |
| GET | `/api/sales.csv` | `range` | ดาวน์โหลดประวัติขาย |
| GET | `/api/purchases` | `range` `player` `item` `limit` | summary + รายการซื้อล่าสุด (กรองได้) |
| GET | `/api/purchases/items` | `range` | สรุปรายไอเท็มที่ถูกซื้อ: จํานวน, เงินรวม, ราคาเฉลี่ย |
| GET | `/api/purchases.csv` | `range` | ดาวน์โหลดประวัติการซื้อ |
| GET | `/api/warehouse` | — | ของทั้งคลัง (id/itemId/label/count/source/fromName/depositedAt) |
| GET | `/api/warehouse/listings` | — | รายการที่ลงขาย/ประมูลอยู่ + สถานะ |
| GET | `/api/warehouse.csv` | — | ดาวน์โหลดคลัง |
| GET | `/api/market/activity` | `limit` | กิจกรรมรายการของเซิร์ฟเวอร์ (ถูกซื้อ/ประมูล/ขายได้) สำหรับแสดงบนเว็บ |
| GET | `/api/market/activity.csv` | `range` | ดาวน์โหลดกิจกรรมรายการเซิร์ฟเวอร์ |
| GET | `/api/income` | `range` | ยอดรายรับ/รายจ่าย/สุทธิ + time series ต่อกลุ่ม + `systemNet` |
| GET | `/api/income.csv` | `range` | ดาวน์โหลดรายได้ |

### 5.2 Write (ต้องมี admin token — ดูข้อ 6)

| Method | Path | Body | ทำอะไร |
| :-- | :-- | :-- | :-- |
| POST | `/api/warehouse/auction` | `{id, qty, startPrice, buyout?, hours}` | ตัดของ `qty` จากคลัง → `createServerAuction` |
| POST | `/api/warehouse/sell` | `{id, qty, price}` | ตัดของ `qty` จากคลัง → สร้าง listing ราคาคงที่ของเซิร์ฟเวอร์ |
| POST | `/api/warehouse/cancel` | `{kind:"listing"|"auction", id}` | ยกเลิก + คืนของเข้าคลัง |

**หมายเหตุการ implement**
- `handle()` ต้องอ่าน `exchange.getRequestMethod()`; ถ้าเป็น POST ให้อ่าน body แบบจำกัดขนาด (เช่น ≤ 8 KB) และ parse JSON ด้วย Gson
- write endpoint ต้องเรียก `AdminService`/store ที่ synchronize ด้วย `Market.LOCK` อยู่แล้ว → ปลอดภัย
- การ "ลงขาย" ของเซิร์ฟเวอร์ = **ราคาคงที่แบบตลาด (finite stock, ใครซื้อก่อนได้)** แอดมินตั้งราคาเองบนเว็บ:
  - ใช้ `PlayerMarket` แบบเพิ่ม `serverOwned` → `Listing.seller = "server"`, เงินเข้าที่ `Acct.SYSTEM` reason `market.server_sale:<id>`
  - **ไม่หักค่าธรรมเนียมจากการขายของเซิร์ฟเวอร์เอง** (ตามคำสั่งผู้ใช้) → ไม่มี `serverListingFeePercent`
  - ไม่ใช่การเพิ่มสต็อกร้านค้าเดิม (ร้านเดิมราคาไม่จำกัดจาก `prices.json`) — ถ้าต้องการแบบนั้นจริง ๆ ต้องบอกอีกครั้ง

---

## 6) Auth & Security (สำคัญที่สุด)

### 6.1 หลักการ
- **แยก token อ่าน กับ token เขียน**: `statusWebToken` (อ่าน) คงพฤติกรรมเดิม; เพิ่ม `statusWebAdminToken` (เขียน)
- **ค่าเริ่มต้นปลอดภัย**: ถ้า `statusWebAdminToken` ว่าง → write ทุกเส้นตอบ `503 write disabled` (ไม่เปิดให้ใคร)
- token ส่งทาง header `X-Admin-Token` เท่านั้น **ห้ามส่งใน query** (กันหลุดใน log)
- ไม่ใช้ cookie/`Authorization: Basic`; เก็บใน `sessionStorage` ฝั่งเบราว์เซอร์ (หายเมื่อปิดแท็บ)

### 6.2 กัน CSRF
- ใช้ **custom header** `X-Requested-With: timesmp` (browser ปกติส่งข้ามโดเมนไม่ได้ถ้าไม่มี CORS)
- ตรวจ `Origin`/`Referer` ว่า same-origin (หรือ host เดียวกัน) ถ้ามี
- รับเฉพาะ `POST` + `Content-Type: application/json`
- ไม่ต้องพึ่ง cookie → CSRF โดยธรรมชาติยากอยู่แล้ว, header เป็นการกันเพิ่ม

### 6.3 Rate limit / audit
- write ใช้เพดานแน่นกว่า read เช่น **3 req/s ต่อ IP** (read คง 20)
- ทุก write เรียก `audit.write(actor = "web:<ip>", action, details, ip, ok)` (ไม่ใส่ token)
- บันทึก `actor` ใน `AdminService` เป็น `web:<ip>` เพื่อแยกจากคำสั่งในเกม

### 6.4 สิทธิ์
- ระดับแรก: ใครมี `statusWebAdminToken` = แอดมิน (เท่ากับ console)
- (อนาคตถ้าต้องการหลายคน) ผูกกับ `LinkManager` session + `config.isAdmin(name)` — ยังไม่ทำในเฟสนี้

### 6.5 CSP
- ปัจจุบัน `connect-src 'self'` รองรับ `fetch` POST ไป origin เดียวกันอยู่แล้ว → ไม่ต้องแก้
- คง `form-action 'none'` (เราใช้ JS fetch ไม่ใช่ form submit)

---

## 7) UI (หน้าเดียว `status.html`)

เพิ่มเป็น **แท็บ/anchor ใหม่** ต่อจากส่วนเดิม (ไม่รื้อของเดิม) ใช้สไตล์การ์ด/ตาราง/กราฟเดิม:

### 7.1 แท็บ "การขาย & ราคา" (Sales)
- KPI: ยอดขายรวม (เงิน), จำนวนชิ้นรวม, จำนวนรายการ, ราคาเฉลี่ยต่อชิ้น
- ตาราง "ขายล่าสุด": เวลา / ผู้เล่น / ไอเท็ม / จำนวน / ราคา/ชิ้น / เงินที่ได้ (กรอง player/item ได้)
- เลือกไอเท็มจาก dropdown → กราฟเส้น 2 แกน: ราคาต่อชิ้น (unitPrice) + ปริมาณขาย (count) + เส้น `multiplier` (ราคาที่ลดลง)
- ปุ่ม Export CSV
- Top items / Top sellers (ใช้ `summary()` ที่มีอยู่)

### 7.2 แท็บ "คลังเซิร์ฟเวอร์" (Warehouse)
- ตารางของในคลัง: ไอเท็ม / จำนวนคงเหลือ / ที่มา (จาก `/sell` หรือของคืนจากประมูล) / อัปเดตล่าสุด
- ปุ่มต่อแถว: **ลงขาย** และ **ลงประมูล**
  - ลงขาย → ฟอร์ม `จำนวน (ไม่เกินสต็อก)` + `ราคา` (2 ตำแหน่ง)
  - ลงประมูล → ฟอร์ม `จำนวน (ไม่เกินสต็อก)`, `ราคาเริ่ม`, `ราคาซื้อทันที (เว้นได้)`, `ชั่วโมง`
- ตาราง "รายการที่ลงอยู่": ประเภท / ไอเท็ม / ราคา / ผู้เสนอสูงสุด / หมดเวลา / สถานะ + ปุ่มยกเลิก
- แผง **กิจกรรมเซิร์ฟเวอร์ล่าสุด**: ใครซื้อ/ประมูล/ซื้อทันที รายการของเซิร์ฟเวอร์ เมื่อไร (ดึงจาก `/api/market/activity`)
- กล่องกรอก **Admin Token** (แสดงเฉพาะตอนจะเขียน) เก็บใน `sessionStorage`
- ปุ่ม write ถูก disabled จนกว่าจะมี token

### 7.3 แท็บ "การซื้อ" (Purchases)
- KPI: รายการซื้อ / ชิ้นที่ซื้อ / เงินที่จ่าย / ราคาเฉลี่ยต่อชิ้น
- ตาราง "ซื้อล่าสุด": เวลา / ผู้ซื้อ / ผู้ขาย (หรือ `server`) / ไอเท็ม / จํานวน / ราคา/ชิ้น / เงินที่จ่าย (กรอง player/item)
- ตาราง "ไอเท็มที่ถูกซื้อมากสุด" + "ผู้ซื้อมากสุด"
- ปุ่ม Export CSV
- อ้างอิงคู่กับแท็บ Sales ได้ (ขาย ↔ ซื้อ ของรายการเดียวกัน)

### 7.4 แท็บ "รายได้เซิร์ฟเวอร์" (Income)
- การ์ดแยกกลุ่ม: ค่าธรรมเนียมประมูล / ยอดขายร้าน / ยอดขายของเซิร์ฟเวอร์ / รายจ่าย (ติดลบ) / อื่น ๆ / **สุทธิ**
- แสดง `systemNet` ปัจจุบัน
- กราฟรายรับ-รายจ่ายตามช่วงเวลา
- ปุ่ม Export CSV
- ใส่ในส่วน glossary ว่าตัวเลขแต่ละตัวหมายถึงอะไร (ภาษาไทย)

---

## 8) Config ที่จะเพิ่ม (`config/timesmp/timesmp.properties`)

| Key | ค่าเริ่มต้น | ความหมาย |
| :-- | :-- | :-- |
| `statusWebAdminToken` | `""` (ว่าง = ปิด write) | token สำหรับ write endpoint |
| `statusWebWriteRatePerSec` | `3` | เพดาน write ต่อ IP |
| `statusMarketHistoryDays` | `30` | เก็บ price-history กี่วัน |
| `statusSalesMaxScan` | `20000` | เพดานบรรทัดที่อ่านจาก sales.jsonl ต่อคำขอ |
| `statusPurchasesMaxScan` | `20000` | เพดานบรรทัดที่อ่านจาก purchases.jsonl ต่อคําขอ |
| `warehouseAggregatePlain` | `true` | รวมไอเท็มธรรมดาเป็นยอดเดียวต่อ itemId |
| `warehouseShardMaxEntries` | `100000` | จำนวน event สูงสุดต่อไฟล์ คลังก่อนเปิด shard ใหม่ (ไม่จำกัดจำนวน shard) |
| `chatNotifyMarket` | `true` | แจ้งเตือนในแชทเมื่อมีคนซื้อ/ประมูล |
| `chatNotifyOutbid` | `true` | แจ้งคนที่ถูกแซงราคา |
| `webNotifyServerSales` | `true` | แสดงกิจกรรมรายการเซิร์ฟเวอร์บนเว็บ (แทนแชท) |
| `chatNotifyThrottleSeconds` | `5` | กันสแปมแจ้งเตือนต่อรายการ |
| `marketNoticeKeepDays` | `30` | เก็บ notice (รวมที่ยังไม่ส่ง) กี่วัน |

> **ไม่มีการหักค่าธรรมเนียมจากการขายของเซิร์ฟเวอร์เอง** — จึงไม่มีคีย์ `serverListingFeePercent`
>
> ค่า default ทุกตัวปิด/ปลอดภัย — ไม่กระทบพฤติกรรมเดิม

---

## 9) ไฟล์ที่จะแก้/เพิ่ม (ภาพรวม)

**แก้**
- `status/StatusHttpServer.java` — routing, POST/body, auth write, ฉีด dependency ใหม่
- `status/StatusJson.java` — render JSON ของ sales/warehouse/income (หรือแยก class ใหม่)
- `src/main/resources/web/status.html` — 4 แท็บใหม่ (Sales/Purchases/Warehouse/Income) + ฟอร์ม + กราฟ
- `SalesTracker.java` — เพิ่ม `readRange()`
- `PriceService.java` — เขียน price-history JSONL + endpoint getter
- `ConsignmentManager.java` — **ไม่แก้** (คงไว้สำหรับของฝากผู้เล่น/ของคืนจากประมูล)
- `ShopManager.java` — hook 3 เส้นทาง `/sell` (`sell`, `sellFromSource`, `sellContainer`) ให้ของเข้าคลังหลังหักเงินสำเร็จ + บันทึก `PurchaseTracker` (`shop`) ใน `commitBuy`
- `PlayerMarket.java` — รองรับ `serverOwned` (เงินเข้า SYSTEM, ไม่หักค่าธรรมเนียม) + โยน notice เมื่อมีคนซื้อ + บันทึก `PurchaseTracker` (source `market`)
- `AuctionManager.java` — โยน notice (bid/outbid/buyout/settle) เข้า `MarketNotifier` + บันทึก `PurchaseTracker` (`auction_buyout`/`auction_bid`)
- `AuctionTicker.java` — drain queue แล้วส่งแชทถึงเจ้าของที่ออนไลน์บน server thread
- `ClaimMapConfig.java` — parse key ใหม่
- `ClaimMap.java` — สร้าง/ฉีด `MarketWebApi` + register `ServerPlayConnectionEvents.JOIN` เพื่อส่ง notice ที่ค้างให้ผู้เล่นตอนล็อกอิน

**เพิ่ม**
- `status/MarketWebApi.java` — รวม read/write handler ของตลาด/คลัง/รายได้/การซื้อ (ให้ HTTP thread เรียก)
- `PurchaseTracker.java` — บันทึก/อ่าน `purchases.jsonl` (ฝั่งผู้ซื้อ) + `summary()`/`readRange()`/`itemStats()` แบบเดียวกับ `SalesTracker`
- `MarketNotifier.java` — queue ข้อความแจ้งเตือนซื้อ/ประมูล + throttle (drain บน server thread)
- `MarketNoticeStore.java` — ไฟล์ `config/timesmp/market/notices.jsonl` เก็บ notice (ส่งช้าตอนล็อกอิน + activity ฝั่งเซิร์ฟเวอร์)
- `ServerWarehouse.java` — คลังจาก `/sell`: append-only JSONL + shard rotation (สร้างไฟล์ใหม่เมื่อเต็ม) + aggregation ต่อ `itemId`
- `status/MarketHistoryStore.java` — price-history JSONL + downsample (ถ้าเลือกแนวทาง A)
- `status/IncomeReport.java` — อ่าน ledger.jsonl จัดกลุ่มรายรับ/รายจ่าย
- `docs/PLAN_SALES_WAREHOUSE_WEB.md` — ไฟล์นี้

---

## 10) แผนลงมือเป็นเฟส

| เฟส | งาน | ผลลัพธ์ตรวจได้ |
| :-- | :-- | :-- |
| **P1** ✅ | Read-only: `/api/sales`, `/api/sales/items`, `/api/sales.csv` + แท็บ Sales (ยังไม่มีกราฟ) — **ทําแล้ว/ดีพลอยแล้ว 2026-12-01** | เห็นประวัติขายจริงจาก `sales.jsonl` |
| **P2** ✅ | `PriceHistoryStore` + `/api/sales/history` + กราฟราคา/ปริมาณ/multiplier — **ทําแล้ว/ดีพลอยแล้ว 2026-12-01** | กราฟมีข้อมูลย้อนหลังต่อเนื่อง |
| **P3** ✅ | `/api/warehouse` + `/api/warehouse.csv` + แท็บ Warehouse (ดูอย่างเดียว) — **ทําแล้ว/ดีพลอยแล้ว 2026-12-01** | เห็นของในคลัง (ถ้ามี) |
| **P4** ✅ | Hook `/sell` → คลัง 3 เส้นทาง (`ShopManager.sell`/`sellFromSource`/`sellContainer`) + aggregation — **ทําแล้ว/ดีพลอยแล้ว 2026-12-01** (`ConsignmentManager` เดิมไม่แก้ตามคําสั่งผู้ใช้) | ขายของในเกมแล้วของเข้าคลังจริง (ไม่หาย) |
| **P5** ✅ | Auth write (`statusWebAdminToken`, CSRF, rate limit, audit) — **ทําแล้ว/ดีพลอยแล้ว 2026-12-01** | POST ไม่มี token → 503/401 |
| **P6** ✅ | `POST /api/warehouse/auction` + `.../sell` + `.../cancel` + ฟอร์มเว็บ + `/api/warehouse/listings` + `ServerMarket` + ปุ่มซื้อใน `/buy` — **ทำแล้ว/ดีพลอยแล้ว 2026-12-01** | ลงขาย/ประมูลจากเว็บได้จริง, ผู้เล่นซื้อได้ในเกม |
| **P7** ✅ | `/api/income` + `IncomeReport` + แท็บ Income + CSV — **ทําแล้ว/ดีพลอยแล้ว 2026-12-01** | เห็นรายได้ค่าธรรมเนียม/สุทธิ |
| **P8** ✅ | `MarketNotifier` + `MarketNoticeStore` (`notices.jsonl`) + ส่งช้าตอนล็อกอิน + `/api/market/activity` + แผง activity บนเว็บ — **ทําแล้ว/ดีพลอยแล้ว 2026-12-01** | เจ้าของได้ข้อความ (ออนไลน์ทันที/ตอนล็อกอิน), รายการเซิร์ฟเวอร์โชว์บนเว็บ |
| **P9** ✅ | glossary ไทย + ปรับ CSP (`frame-ancestors`, `X-Frame-Options`, `Permissions-Policy`) + เอกสาร + deploy — **ทําแล้ว/ดีพลอยแล้ว 2026-12-01** | หน้าเว็บครบ ทดสอบผ่าน |
| **P16** ✅ | `PurchaseTracker` + hook การซื้อ 4 เส้นทาง (`market`/`shop`/`auction`) + `/api/purchases*` + แท็บ "การซื้อ" — **ทําแล้ว/ดีพลอยแล้ว 2026-12-02** | เห็นว่าใครซื้ออะไร จากใคร ราคาเท่าไร ตรงกับ ledger |
| **P17** ✅ | ตรวจอัปเดตม็อดจาก Modrinth ฝั่งเซิร์ฟเวอร์ (`ModrinthUpdater` + SHA-1 + `/v2/version_files*`) + `/api/mods/updates` + แท็บ "อัปเดตม็อด" + ปุ่มตรวจเอง (ไม่ดาวน์โหลด/แทนที่อัตโนมัติ) — **ทําแล้ว/ดีพลอยแล้ว 2026-12-02** | เห็นม็อดที่ติดตั้ง/รุ่นล่าสุด/สถานะ; `timesmp.jar` แสดงเป็น local |
| **P18** ✅ | ลบ Armor Stand marker `BBB` ใน `minecraft:overworld` (main) ให้ `entities` เหลือ 0 — ไม่แตะ lobby — **ทําแล้ว 2026-12-02** | `/api/status` แสดง main=0, lobby=0 |
| **P19** ✅ | โลก main ต้องไม่ทํางานเมื่อไม่มีผู้เล่น (รวมจุด spawn): พบ forceload ค้างที่ `[0,0]` (FORCED ticket มี `KEEP_DIMENSION_ACTIVE` ทําให้ `emptyTime` ไม่ถึง 300) → `forceload remove all` — **ทําแล้ว 2026-12-02** | หลังรีสตาร์ท main `chunks=0`, `entities=0`, ไม่มี forceload |

---

## 11) แผนทดสอบ

1. **Sales read**: เรียก `/api/sales` เทียบยอดกับ `sales.jsonl` (นับด้วยสคริปต์) ต้องตรง; กรอง player/item ถูกต้อง; ไม่มีพิกัดรั่ว
2. **ราคา/กราฟ**: ขายไอเท็มเดิมหลายรอบ → กราฟ unitPrice ลดลงตาม multiplier; หลังรีสตาร์ทกราฟยังมีข้อมูล (อ่านจากไฟล์)
3. **คลัง**: ขายของผ่าน `/sell` (ทั้งกระเป๋า/กล่อง) → ของเข้าคลัง ปรากฏ `/api/warehouse` และยอดรวมถูกต้อง; ลงขาย → ของหายจากคลัง + ปรากฏใน `/api/warehouse/listings`; ยกเลิก → ของกลับเข้าคลัง
4. **ประมูลเซิร์ฟเวอร์**: ลงประมูลจากเว็บ → ในเกมเห็นประมูล `seller=server`; มีคนซื้อ → เงินเข้า SYSTEM reason `auction.server_sale:*`; `/api/income` เพิ่ม
5. **Auth**: ไม่มี token → 401/503; token ผิด → 401; token ถูก → สำเร็จ; ไม่มี `X-Requested-With` → 403; เกิน rate → 429
6. **Audit**: ทุก write มีบรรทัดใน `audit.jsonl` (actor `web:<ip>`, ไม่มี token)
7. **Invariant เงิน**: หลังทุก operation `players + escrow + systemNet == 0` (ตรวจจาก `/api/income` + `economy.json`)
8. **ไม่กระทบเดิม**: หน้าเว็บเดิม/`/api/status`/`/api/history`/CSV เดิมยังทำงาน; ERROR 0, TPS 20 หลังสตาร์ท
9. **Read-only default**: ถ้าไม่ตั้ง `statusWebAdminToken` → write ปิด 100%
10. **แจ้งเตือน**: B ซื้อ listing ของ A → A เห็นแชททันที (ถ้าออนไลน์); ถ้า A ออฟไลน์ → ล็อกอินแล้วได้ข้อความครั้งเดียว; B ประมูล auction ของ A → A ได้รับแจ้ง; B ถูกแซง → B ได้รับแจ้ง; ของเซิร์ฟเวอร์ถูกซื้อ → ปรากฏใน `/api/market/activity` และแผงบนเว็บ; ไม่สแปมเกิน `chatNotifyThrottleSeconds`
11. **Purchases read**: ซื้อครบ 4 เส้นทาง (ตลาด/ร้าน/ประมูล buyout/ชนะประมูล) → `purchases.jsonl` มี 4 `source` ตรง; `/api/purchases` ยอดตรง; **การซื้อที่ล้มเหลวไม่ถูกบันทึก**
12. **สอดคล้องขาย↔ซื้อ**: `market.buy` 1 ครั้ง → ฝั่งซื้อมี purchase และฝั่งขายมี sale ที่ตรงกัน (item/count/ราคา); `shop.buy` → purchase source `shop` + `/api/income` เพิ่มตามยอด

---

## 12) ความเสี่ยง / เรื่องที่ต้องยืนยัน

**ความเสี่ยง**
- `ledger.jsonl`/`sales.jsonl` โตขึ้น → ต้องจำกัดการอ่านต่อคำขอ + cache (เหมือน `StatusHistoryStore`)
- การแก้ `PlayerMarket` ให้รองรับ `serverOwned` กระทบระบบตลาดผู้เล่นเดิม → ต้องมี unit test/ทดสอบถอยหลัง
- เขียนพร้อมกันจาก HTTP thread + server thread → ทุกอย่างต้องอยู่ใน `Market.LOCK` (มีอยู่แล้ว แต่ต้องตรวจทุก path ใหม่)
- token ว่างใน config จริงตอนนี้ → ต้องย้ำว่า write จะปิดจนกว่าจะตั้งค่า
- notice store ต้องส่ง **ครั้งเดียว** (idempotent) กันข้อความซ้ำหลังรีสตาร์ท; `notices.jsonl` ต้องมี retention + ขนาดจำกัด

**เรื่องที่ผู้ใช้ยืนยันแล้ว (2026-12-01)**
1. **"ลงขาย" = ราคาคงที่แบบตลาด (finite, ใครซื้อก่อนได้) และให้เซิร์ฟเวอร์ตั้งราคาเองบนเว็บ** — ไม่ใช่การเพิ่มสต็อกร้านค้าเดิม
2. **ไม่หักค่าธรรมเนียมจากการขายของเซิร์ฟเวอร์เอง** — ตัด `serverListingFeePercent` ออก
3. **ไม่ต้องมีคำสั่ง `/warehouse` และไม่ต้องมี GUI** — ของจาก `/sell` เข้าคลังเซิร์ฟเวอร์อัตโนมัติอยู่แล้ว
4. **ใช้ชื่อสกุลเงิน `config.currencyName` เดิม**
5. **แจ้งเตือน**: รายการของเซิร์ฟเวอร์ (owner = server) → แจ้งบน **หน้าเว็บ**; ผู้เล่นออฟไลน์ → **เก็บข้อความไว้ส่งตอนล็อกอิน** (ยังไม่ลงมือ)
6. **คลังไม่มีเพดานรวม** — ไฟล์เก็บไม่พอให้สร้างไฟล์ใหม่ต่อ (`ServerWarehouse` shard rotation) ไม่ทิ้งของ ไม่ปฏิเสธการขาย
7. **รวมยอดต่อ `itemId` (แบบ A)** — ไอเท็มธรรมดาชนิดเดียวกันยุบเป็นแถวเดียว; ตอนลงขายจากเว็บเลือก `qty` ได้
8. **เก็บ price-history 30 วัน** (กราฟแสดงสูงสุด 7 วันตามหน้าเดิม)

---

## 13) สรุปสถานะ
- **P1 ลงโค้ด + ดีพลอยแล้ว (2026-12-01 20:30)** — `/api/sales`, `/api/sales/items`, `/api/sales.csv` + แท็บ "การขาย & ราคา"; ทดสอบกับข้อมูลจริง 166 รายการ / 2,866 ชิ้น / 60,703.34 เหรียญ ตรงกับ `sales.jsonl`
- P10–P15 (สกอร์บอร์ด/Discord/`/help`) **ลงโค้ด+ดีพลอยแล้ว 2026-12-02** — ดู `PLAN_SCOREBOARD_DISCORD.md`
- ปรับตามคำตอบผู้ใช้แล้ว: ของเข้าเซิฟจาก `/sell` อัตโนมัติ, ไม่มี `/warehouse`, เซิร์ฟตั้งราคาเองบนเว็บ, ไม่หักค่าธรรมเนียม, ใช้ `currencyName` เดิม
- เพิ่มหัวข้อ **แจ้งเตือน** (4.6): ผู้เล่นออนไลน์→แชททันที, ผู้เล่นออฟไลน์→เก็บไว้ส่งตอนล็อกอิน, รายการเซิร์ฟเวอร์→แสดงบนหน้าเว็บ — ทําแล้ว (P8)
- **เพิ่มประวัติการซื้อ (ฝั่งผู้ซื้อ)** — `PurchaseTracker` (`purchases.jsonl`) + `/api/purchases*` + แท็บ "การซื้อ" = **P16** — ทําแล้ว/ดีพลอยแล้ว 2026-12-02
- P10–P15 (สกอร์บอร์ด/Discord/`/help`) เสร็จแล้ว 2026-12-02 — เหลือเปิด Discord ด้วย token จริง

---

## 14) แผนที่เกี่ยวข้อง

- `docs/PLAN_SCOREBOARD_DISCORD.md` — **สกอร์บอร์ด 4 หน้า + Discord bot** (`/sb`, `/time`, `/skin`) + ปรับ `/help`
  - หน้า `/sb sales` (ทั้งในเกมและ Discord) ใช้ยอดขายต่อผู้เล่น (`sales-totals.json`) จาก `SalesTracker` ตัวเดียวกับแท็บ "การขาย & ราคา"
  - ไม่ขึ้นต่อกันเชิงโค้ด: P1–P9 + P16–P19 ทําแล้ว (เว็บ/คลัง/แจ้งเตือน/รายได้/ประวัติซื้อ), P10–P15 (สกอร์บอร์ด/Discord/`/help`) เสร็จแล้ว
