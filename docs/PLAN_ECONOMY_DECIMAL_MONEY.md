# แผน: ค่าธรรมเนียมประมูล + ระบบเงินทศนิยม 2 ตำแหน่ง

> สถานะ: **เขียนแผนก่อน — ยังไม่ลงมือ** (ตามคำสั่ง)

---

## 1. ค่าธรรมเนียมปัจจุบัน (ตอบคำถาม)

ค่าที่ตั้งใน `config/timesmp/timesmp.properties`:

| ค่า | ค่าปัจจุบัน | ความหมาย |
| :--- | :--- | :--- |
| `auctionFeePercent` | **5** | ค่าธรรมเนียมการขายประมูล 5% ของราคาที่ขายได้ |
| `auctionListFeePercent` | **0** | ค่าลงประกาศ 0% |
| `auctionMinIncrementPercent` | 5 | ขั้นต่ำในการบิดเพิ่ม 5% |
| `buyPercent` / `sellPercent` | 130 / 70 | ร้านค้า: ซื้อ 130% / ขาย 70% ของราคาฐาน (ไม่เกี่ยวกับค่าธรรมเนียมประมูล) |

สูตรในโค้ด (`AuctionManager.feeOf`):
```
fee = price × auctionFeePercent / 100   (หารแบบจำนวนเต็ม → ปัดลง)
```
ตัวอย่าง:
- ราคา 1–19 eria → fee = **0**
- ราคา 20 → fee = 1
- ราคา 100 → fee = 5
- ราคา 1,000 → fee = 50

> หมายเหตุ: เคสราคา 1 eria ทำให้ fee = 0 → เดิมเกิด move ยอด 0 → เศรษฐกิจปฏิเสธ (`INVALID_AMOUNT`) → settle วน retry ไม่จบ
> **แก้แล้ว** (commit `3137346`): กรอง move ที่ยอด < 1 ออกก่อน `economy.apply()`

---

## 2. เป้าหมายใหม่: ระบบเงินมีทศนิยม 2 ตำแหน่ง

ปัจจุบันเงินเป็น **จำนวนเต็ม (`long`)** ทั้งระบบ:
- `EconomyManager.balances` = `Map<UUID, Long>`
- `Move.amount` = `long`
- ราคาในร้านค้า/ประมูล/ที่ดิน = `long`
- แสดงผลเป็นจำนวนเต็ม (เช่น `1234`)

เป้าหมาย: รองรับเงินเช่น **`12.34` eria** (ทศนิยม 2 ตำแหน่ง)

### แนวทางที่แนะนำ: เก็บเป็น "หน่วยย่อย" (minor units)
- เก็บภายในเป็น `long` แต่เป็น **1/100 eria** (เหมือนสตางค์)
  - 1 eria = 100 หน่วย
  - `MAX_MONEY` = 1,000,000,000,000 × 100
- ทุกการคำนวณทำในหน่วยย่อย (บวก/ลบ/คูณเปอร์เซ็นต์)
- แสดงผล = หน่วยย่อย ÷ 100 ทศนิยม 2 ตำแหน่ง (เช่น `1,234.56`)
- ข้อดี: ไม่ต้องเปลี่ยนชนิดข้อมูลทั้งระบบ, JSON/ledger ยังเป็นตัวเลข, เปรียบเทียบ/บวกเลขแม่นยำ

---

## 3. ขอบเขตงานที่ต้องแก้

### 3.1 แกนกลางเศรษฐกิจ
- `EconomyManager`: balances, escrow, ledger, `Move`
  - เพิ่มค่าคงที่ `CURRENCY_SCALE = 100`
  - ตรวจ `amount >= 1` (หน่วยย่อย = 0.01 eria) และ `<= MAX_MONEY`
- `Acct` / `TxResult` ไม่ต้องเปลี่ยนโครงสร้าง
- `config/timesmp/economy.json` (balances) และ `ledger.jsonl`:
  - เพิ่มฟิลด์ `version` / `scale` ใน `economy.json`
  - **Migration**: ถ้าไฟล์ยังไม่มี `scale` → คูณยอดเงิน/escrow ทั้งหมดด้วย 100 แล้วเขียน `scale: 100`

### 3.2 ประมูล (`AuctionManager`)
- `startPrice`, `highBid`, `buyout`, `finalPrice`, `fee` → หน่วยย่อย
- `feeOf(price) = price * auctionFeePercent / 100` (ปัดลงถึง 0.01)
  - ราคา 1.00 eria → fee = 5 หน่วยย่อย = 0.05 eria (ไม่เป็น 0 แล้ว)
- `auctionMinIncrementPercent` คำนวณเป็นหน่วยย่อย + ปัดขึ้นถึง 0.01
- แสดงผลใน GUI/ข้อความด้วยทศนิยม 2 ตำแหน่ง

### 3.3 ร้านค้า / ราคา
- `ShopManager`, `PriceService`, `prices-cache.json`, `prices.json`
- `buyPercent` / `sellPercent` คูณราคาฐาน (หน่วยย่อย) แล้วปัดถึง 0.01
- `LandPriceService`, `land-price.json` → หน่วยย่อย

### 3.4 คำสั่ง/ผู้ดูแล
- `AdminService` (give/take/set), `ClaimCommands` → รับค่าทศนิยม (เช่น `12.34`) แล้วแปลงเป็นหน่วยย่อย
- แสดงยอดเงินทุกที่ (GUI, action bar, scoreboard, ข้อความ) ด้วย `formatMoney()`

### 3.5 ที่เก็บข้อมูล/ความเข้ากันได้
- `economy.json`, `ledger.jsonl`, `auctions.json`, `land-price.json`, `prices*.json`
- เพิ่ม `version`/`scale` เพื่อ migration ครั้งเดียว
- Ledger เก่า: เก็บไว้เป็นประวัติ (ถ้าไม่มี scale ให้ถือว่าเป็นหน่วยเต็ม) หรือแปลงตอนโหลด

### 3.6 การปัดเศษ
- กำหนดกติกาเดียวทั้งระบบ: ปัด **ลง** ถึง 0.01 สำหรับค่าธรรมเนียม/ราคาขาย
- ปัด **ขึ้น** ถึง 0.01 สำหรับขั้นต่ำการบิด/ค่าที่ต้องจ่าย
- เอกสารกำกับในแต่ละจุด

---

## 4. แผนทดสอบ
- Unit test: `EconomyManagerTest`, `PriceMathTest`, `AuctionManager*`, `LandPriceServiceTest`
  - บวก/ลบเงินทศนิยม, fee 5% ของ 1.00 = 0.05, ปัดเศษ, MAX_MONEY
- Migration test: ไฟล์เก่า (จำนวนเต็ม) → โหลดแล้วยอดคูณ 100 ถูกต้อง
- ทดสอบในเกม: ตั้งราคา 12.34, บิด 12.99, ปิดประมูล → ผู้ขายได้ 12.34 - 5%, ของถึงผู้ชนะ
- ตรวจ GUI/คำสั่งแสดง `12.34` ถูกต้อง

---

## 5. ลำดับการทำ (เมื่อได้รับอนุมัติ)
1. Backup `config/timesmp/*.json` + `ledger.jsonl`
2. เพิ่ม `CURRENCY_SCALE` + ตัวแปลง/ฟอร์แมตกลาง (`Money` utility)
3. แก้ `EconomyManager` + migration
4. แก้ `AuctionManager` (fee, bid, buyout, settle)
5. แก้ `ShopManager` / `PriceService` / `LandPriceService`
6. แก้คำสั่ง/GUI ให้รับ-แสดงทศนิยม
7. เพิ่ม/แก้ unit tests + migration test
8. build/push → deploy → restart → ตรวจยอดเงินจริง

---

## 6. ความเสี่ยง/หมายเหตุ
- ถ้าแปลงยอดเงินไม่ครบ (บางจุดคูณ 100 ซ้ำ/ไม่คูณ) เงินจะเพี้ยน → ต้องมี migration test
- ราคาใน config ที่เป็นจำนวนเต็ม (เช่น `startingBalance=0`) ต้องตีความว่า "eria" แล้วคูณ 100 ตอนใช้
- ฟอร์แมตการแสดงผลต้องใช้ locale เดียวกันทุกจุด (เช่น `#,##0.00`)
- ต้อง backup ก่อน migrate เสมอ
