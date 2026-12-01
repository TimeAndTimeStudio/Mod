# Plan — Status dashboard: glossary page + accurate world list

> Status: **deployed** (2026-12-01). ต่อจาก `PLAN_STATUS_POWER_DETAIL.md`
> Owner: Time SMP mod (`studio.timeandtime.claimmap.status`)
> Build: local `./gradlew build -Pminecraft_version=26.3` with Temurin JDK 25
> Jar sha256: `a91c99e437bf9757b6bd18a691af4f38606f4ba36dae3bdfc457c0a0a750d3ef`
> Backup: `mods/timesmp.jar.bak-20261201-180834`

## คําขอของผู้ใช้

1. **เพิ่มหน้าอธิบายแต่ละค่า** ว่าคืออะไร (TPS, MSPT, CPU, RAM, ไฟ, ระดับโหลด ฯลฯ)
2. **แก้ "4 loaded world(s)"** — ตอนนี้ขึ้น 4 โลก (lobby/main/the_nether/the_end) ทั้งที่ Nether/End ปิดอยู่
   และเมื่อผู้เล่นเข้า `find` แล้วออก โลก `find` ยังค้างอยู่ในรายการไม่หายไป

## สาเหตุที่พบ (ตรวจจากเซิร์ฟเวอร์จริง)

- `/api/status` ตอนนี้คืน `worlds = [lobby(0), main(0), the_end(0), the_nether(0)]`
- รายการโลกสร้างจาก `srv.getAllLevels()` ซึ่งคืน **ทุกมิติที่ลงทะเบียนใน server level map**
  → the_nether / the_end ติดมาด้วยแม้ปิดการใช้งาน
- โลก `find` ถูกสร้างแบบ dynamic (`claimmap$levels().put(...)`) และ **ไม่ถูกถอดออก** จนกว่าจะปิดเซิร์ฟเวอร์
  → เมื่อมีคนเข้า `find` มันจะโผล่ และค้างอยู่ตลอด

## แนวทางแก้ world list

ใน `StatusCollector.build()` กรองก่อนสร้าง `WorldUsage`:

```
core = label == "lobby" || label == "main"
ถ้าไม่ใช่ core และ players == 0 → ไม่ต้องใส่ในรายการ worlds
ยังนับ players รวม (online) จากทุกมิติตามเดิม
```

ผลลัพธ์:
- ปกติ (ไม่มีใครอยู่ใน find): แสดง `lobby`, `main` → "2 active worlds"
- มีคนอยู่ใน find: เพิ่ม `find` → "3 active worlds"
- ออกจาก find: `find` หายไปทันที
- the_nether / the_end ไม่แสดง (ไม่ใช่ core และ 0 ผู้เล่น)

เปลี่ยนข้อความหัวข้อจาก `loaded world(s)` → `active world(s)` ให้ตรงความหมาย

## แนวทางแก้ glossary

เพิ่ม section **"What these numbers mean"** ในหน้าเว็บ (ท้ายหน้า ก่อน footer)
เป็น card 分组 4 หมวด พร้อมลิงก์จาก header:

1. **Server** — Players, TPS, MSPT, P95 tick, Uptime
2. **Host & Power** — Process CPU, System CPU, Load average, Heap, RSS, CPU temp, RAM, Disk,
   Power (W, estimated), Load level (Idle…Overloaded), Energy today/month, Projected, Cost
3. **Worlds** — Players, MSPT, P95, Chunks, Entities
4. **Players** — World/Area/Biome, HP, Food, Saturation, XP, Ping, Online/AFK, Activity

ในส่วน Power ใส่สูตรประมาณและคําเตือนชัดเจนว่าเป็น "estimated from CPU load, not a wall meter"
พร้อมระบุค่าที่ตั้งได้ (TDP/idle/platform/PSU/ราคาไฟ)

เพิ่มปุ่ม/ลิงก์ "What do these numbers mean?" ที่ header → `#glossary`

## ไฟล์ที่แตะ

- `src/main/java/studio/timeandtime/claimmap/status/StatusCollector.java` (กรอง worlds)
- `src/main/resources/web/status.html` (glossary section + header link + เปลี่ยน label)

## แผนทดสอบ

1. build local ด้วย `./gradlew build -Pminecraft_version=26.3` ผ่าน
2. deploy + restart
3. `curl /api/status` → worlds เหลือ lobby/main (ไม่มี nether/end)
4. เข้า find แล้วออก → world หายจากรายการ (ทดสอบด้วยการย้ายผู้เล่น หรือตรวจ logic)
5. หน้าเว็บ 200, JS `node --check` ผ่าน, glossary แสดงครบ, ไม่มี ERROR ใน log

## ผลทดสอบจริง (2026-12-01 18:09)

- `/api/status` → `worlds = [lobby(0), main(0)]` (nether/end หายแล้ว)
- `host` ครบ: i5-3470 / 4 cores / TMOS / systemCpu 14.68% / temp 44°C / RAM 3101/7801 MB
- `power` ≈ 51 W, level `Light`, projected ≈ 1.23 kWh/วัน ≈ 4.92 THB/วัน (≈147.51 THB/เดือน)
- `/api/power` คืน dayKwh/monthKwh/cost/projection ครบ, `energy.json` ถูกเขียนจริง
- `/api/history` มี series `powerW`, `systemCpuPercent`, `cpuTempC`
- `/api/history.csv` มีคอลัมน์ `power_w,system_cpu_percent,cpu_temp_c`
- หน้าเว็บ HTTP 200, glossary 4 หมวดแสดงครบ, JS ผ่าน `node --check`
- log ไม่มี ERROR/Exception