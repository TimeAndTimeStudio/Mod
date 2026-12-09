# แผนงาน: UI เมนูลัดและระบบซื้อขายง่ายๆ สำหรับ `TML-Android` และ PC Client Mod

> **สถานะ:** ร่างแผนเพื่อทบทวนและอนุมัติ (ยังไม่เริ่มแก้โค้ด)
> **เป้าหมาย:** ให้ผู้เล่นทั้งบน **มือถือ (`TML-Android`)** และ **PC (Fabric Client Mod)** เปิดหน้าต่างๆ และซื้อขาย/โอนเงินได้ใน 1–2 แตะ โดยไม่ต้องพิมพ์คำสั่งเอง

---

## 1. ภาพรวมหน้าต่าง Time SMP Quick Hub

```mermaid
flowchart TD
    BTN["ปุ่มลัด Time SMP<br/>(มือถือ: ปุ่ม HUD มุมบน | PC: กดปุ่ม M)"] --> HUB["Time SMP Quick Hub"]
    HUB --> TRADE["หมวดซื้อขาย"]
    HUB --> TRAVEL["หมวดเดินทาง"]
    HUB --> SOCIAL["หมวดข้อมูล & รูปภาพ"]
    TRADE --> T1["ขายของ (/sell)"]
    TRADE --> T2["ซื้อจากตลาด & คลัง (/buy)"]
    TRADE --> T3["ประมูล (/ah)"]
    TRADE --> T4["กล่องพัสดุ (/mailbox)"]
    TRADE --> T5["โอนเงินด่วน (เลือกชื่อ + จำนวน)"]
    TRAVEL --> TR1["บ้านของฉัน (/home)"]
    TRAVEL --> TR2["เลือกโลก (/wo)"]
    TRAVEL --> TR3["เซฟบ้านจุดนี้ (/sethome)"]
    SOCIAL --> S1["กระดานคะแนน (/sb)"]
    SOCIAL --> S2["เช็กยอดเงิน (/m)"]
    SOCIAL --> S3["รูปภาพของฉัน (/img)"]
```

---

## 2. ส่วนที่ 1: ฝั่ง `TML-Android` (`TimeAndTimeStudio/TML-Android`)

> **เงื่อนไข:** Clone → แก้โค้ด Rust ใน `crates/horizon-client` → Commit & Push ขึ้น GitHub ให้ GitHub Actions build APK (**ไม่ build บนเครื่องเซิร์ฟเวอร์นี้**)

### 2.1 ปุ่มเปิดเมนู & หน้าต่าง Hub Overlay
- เพิ่มปุ่ม **`SMP`** (หรือไอคอนร้านค้า) บนแถบ HUD มุมบนซ้ายของ `TML-Android` (ข้างปุ่มโลโก้ `TF` และ `...`)
- แตะปุ่ม → เปิด **Grid Menu 3 คอลัมน์** ออกแบบให้กดง่ายด้วยนิ้ว (ปุ่มใหญ่, แยกสีตามหมวดหมู่, รองรับภาษาไทย):
  - **แถว 1 (ซื้อขาย):** `ขายของ`, `ตลาด & คลัง`, `ประมูล`, `กล่องพัสดุ`
  - **แถว 2 (เดินทาง):** `บ้าน (/home)`, `เลือกโลก (/wo)`, `เซฟบ้าน`
  - **แถว 3 (ข้อมูล/อื่นๆ):** `โอนเงินด่วน`, `อันดับ (/sb)`, `รูปภาพ (/img)`
- เมื่อกดปุ่มใดๆ → ปิด Overlay แล้วส่งคำสั่งที่ตรงกันเข้าเซิร์ฟเวอร์ทันที (เช่น `/sell`, `/buy`, `/home`) → หน้าต่าง Chest GUI ของเซิร์ฟเวอร์เปิดขึ้นทันที!

### 2.2 หน้าต่าง "โอนเงินด่วน (Quick Pay)" บนมือถือ
- กดปุ่ม **`โอนเงินด่วน`** → แสดงรายชื่อผู้เล่นออนไลน์จาก Tab list ให้แตะเลือก (ไม่ต้องพิมพ์ชื่อให้ผิด!)
- มีปุ่มลัดจำนวนเงิน (`+100`, `+500`, `+1,000`, `+5,000`) หรือพิมพ์ตัวเลขด้วยคีย์บอร์ด Android → กด **`ยืนยันโอน`** → ส่ง `/pay <ชื่อ> <จำนวน>` อัตโนมัติ

### 2.3 ปุ่มลัดขายของไว (Quick Sell)
- ในเมนู Hub มีปุ่ม **`ขายของในมือ`** (ส่ง `/sell hand` หรือเปิด `/sell`) และ **`เช็กยอดเงิน`** ใน 1 แตะ

---

## 3. ส่วนที่ 2: ฝั่ง PC Client Mod (`src/client` ใน `TimeAndTimeStudio/Mod`)

ใช้ `splitEnvironmentSourceSets()` ที่มีอยู่แล้วใน `build.gradle` ของ repo `Mod` (ไม่กระทบการรันฝั่ง Server):

### 3.1 ไฟล์ที่จะเพิ่มใน `src/client/java/studio/timeandtime/claimmap/client/`
| ไฟล์ | หน้าที่ |
|---|---|
| `TimeSmpClient.java` | `ClientModInitializer` ลงทะเบียนคีย์ลัด (ค่าเริ่มต้น: **`M`** = เปิด Time SMP Hub, เปลี่ยนได้ใน Controls) |
| `TimeSmpHubScreen.java` | หน้าต่าง GUI กลางจอแบบ Grid ปุ่มสวยๆ แยกหมวด ซื้อขาย / เดินทาง / ข้อมูล / รูปภาพ (กดปุ่มเดียวเปิดหน้าหรือส่งคำสั่งทันที) |
| `QuickPayScreen.java` | หน้าต่างโอนเงินด่วน เลือกชื่อผู้เล่นออนไลน์ + ใส่จำนวนเงิน + กดโอน |
| `PauseMenuButtonMixin.java` | เพิ่มปุ่ม **`Time SMP Menu`** ในหน้า Pause (`Esc`) เผื่อผู้เล่นจำคีย์ลัดไม่ได้ |

### 3.2 ความเข้ากันได้
- ผู้เล่นที่ **ไม่ได้ลง** Client Mod ยังเล่นได้ปกติ 100% (ใช้คำสั่งเหมือนเดิม)
- ผู้เล่นที่ลง `timesmp.jar` ฝั่ง Client (MC 26.3 Fabric) จะได้คีย์ลัด `M` + ปุ่มในหน้า Pause + Quick Pay ทันที

---

## 4. ลำดับการพัฒนา (Phased Rollout)

1. **Phase 1 — PC Client Mod (`src/client` ใน `Mod`):**
   - สร้าง `TimeSmpClient`, `TimeSmpHubScreen`, `QuickPayScreen` → push ขึ้น `main` ให้ GitHub Actions build
2. **Phase 2 — `TML-Android` Quick Hub + Quick Pay (`crates/horizon-client`):**
   - เพิ่มปุ่ม `SMP` บน HUD + Overlay Grid Menu + หน้า Quick Pay → push ขึ้น `main` ให้ GitHub Actions build APK

---

## 5. คำถามก่อนเริ่มลงมือทำ

1. **คีย์ลัดเปิดเมนูบน PC Client Mod:** ใช้ปุ่ม **`M`** โอเคไหมครับ (หรืออยากใช้ปุ่มอื่น เช่น `G` / `K`)?
2. **ปุ่มใน Quick Hub:** มีคำสั่ง/หน้าไหนที่อยากเพิ่มหรือเอาออกจากรายการด้านบนไหมครับ?
3. พร้อมให้เริ่มทำ **ทั้ง PC Client Mod และ `TML-Android`** เลยไหมครับ?
