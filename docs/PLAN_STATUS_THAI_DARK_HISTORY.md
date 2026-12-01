# Plan — Dashboard: Thai explanation, dark theme, history persistence

> Status: **planned** (2026-12-02). ต่อจาก `PLAN_STATUS_GLOSSARY_WORLDS.md`
> Owner: Time SMP mod (`studio.timeandtime.claimmap.status`)

## คําขอ

1. **อธิบายเป็นภาษาไทย** (glossary + หลักการทํางาน)
2. **ธีมมืด** ให้ชัดเจน/เป็นทางการ
3. **ตอนเปิดเซิร์ฟเวอร์ใหม่ ให้แสดงข้อมูลเก่าด้วย** (history/energy ต่อเนื่องหลังรีสตาร์ท)
4. อธิบายว่าระบบทํางานอย่างไร

## งานที่ทํา

### 1) แปล glossary + เพิ่ม "หลักการทํางาน" เป็นไทย
- แปลง section `glossary` เดิม (อังกฤษ) เป็นไทย โดยคงชื่อค่าทางเทคนิค (TPS/MSPT/CPU/RSS)
- เพิ่ม section ใหม่ **"หลักการทำงานของระบบ"** อธิบาย data flow:
  - tick sampler → snapshot ทุก 1 วิ (`StatusCollector`)
  - HTTP `com.sun.net.httpserver` พอร์ต 8010 (`/api/status`, `/api/power`, `/api/history`, CSV)
  - history JSONL 1 จุด/นาที เก็บ 7 วัน (`status/history-YYYY-MM-DD.jsonl`)
  - energy kWh สะสม + บันทึกลง `status/energy.json`
  - โมเดลประมาณไฟจาก CPU load
  - การกรอง world (lobby/main + โลกที่มีผู้เล่น)

### 2) ธีมมืด
- เพิ่ม `color-scheme: dark` ที่ `:root` + `<meta name="color-scheme" content="dark">`
- คงพาเลตต์มืดเดิม (พื้น #070b16, panel #111a2f) ให้ scrollbar/form control เป็นโหมดมืด

### 3) ข้อมูลเก่าหลังรีสตาร์ท
- ตรวจแล้วว่า `/api/history` อ่านไฟล์ JSONL ย้อนหลังได้ (ไม่ถูกลบตอนรีสตาร์ท)
- `EnergyMeter` โหลด `energy.json` กลับมาเมื่อวัน/เดือนเดียวกัน
- เพิ่มข้อความในหน้าเว็บอธิบายว่าประวัติ 7 วันและหน่วย kWh ต่อเนื่องหลังรีสตาร์ท
- เพิ่มตัวเลข kWh ละเอียดขึ้น (3 ตําแหน่ง) เพื่อไม่ให้เห็น 0.00 ตอนเพิ่งเริ่ม

### 4) เอกสาร + push
- อัปเดต plan/PENDING_PLANS
- push ขึ้น GitHub ด้วย token ใหม่ แล้ว build/deploy local

## ไฟล์ที่แตะ
- `src/main/resources/web/status.html`
- `docs/PLAN_STATUS_THAI_DARK_HISTORY.md`, `docs/PENDING_PLANS.md`

## ทดสอบ
1. build local ผ่าน
2. deploy + restart
3. หน้าเว็บ 200, ข้อความไทยแสดง, `color-scheme=dark`
4. `/api/history?range=24h` แสดงจุดก่อนรีสตาร์ท
5. `/api/power` dayKwh ต่อเนื่องจาก energy.json
6. ไม่มี ERROR