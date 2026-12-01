# Plan — Status Dashboard: CSV export + visual redesign

> Status: **implemented and deployed** (2026-12-01) — build `a5ebd0b`, jar sha256 `ccbc878...`.
> ต่อจาก `PLAN_WEB_DASHBOARD.md` (ตัว dashboard เดิม deploy แล้วที่พอร์ต 8010)

## เป้าหมาย

1. **Export CSV** — ดาวน์โหลดข้อมูลจากหน้าเว็บได้จริง (ไม่ต้องพึ่ง service ภายนอก)
2. **รีดีไซน์หน้าเว็บ** ให้สวยขึ้นและอ่านง่ายขึ้น โดยคงข้อมูล/ฟังก์ชันเดิมทั้งหมด

ข้อบังคับเดิมยังใช้: Java เท่านั้น (`com.sun.net.httpserver`), ไม่มี nginx/Node/proxy,
UI ภาษาอังกฤษ, ไม่โชว์พิกัด x/y/z (แสดงแค่ world + พื้นที่เขต + biome)

## 1) CSV export

### Endpoints (เพิ่มใน `StatusHttpServer`)

| Path | เนื้อหา | Content-Type |
|---|---|---|
| `GET /api/history.csv?range=1h\|6h\|24h\|7d&step=SEC` | time series (downsample แล้ว) | `text/csv; charset=utf-8` |
| `GET /api/players.csv` | ผู้เล่นออนไลน์ปัจจุบัน | `text/csv` |
| `GET /api/worlds.csv` | สรุปต่อโลก (players/mspt/p95/chunks/entities) | `text/csv` |

- ทุก endpoint ติด header `Content-Disposition: attachment; filename="timesmp-...csv"`
- รองรับ `?token=` เหมือน endpoint อื่น
- ใช้ rate limit เดิม (20 req/วินาที/IP)

### รูปแบบไฟล์ history

```
time_iso,unix_ms,tps,mspt_ms,players_online,heap_used_mb,rss_mb,cpu_percent,world_lobby_players,world_lobby_mspt,world_main_players,world_main_mspt,...
2026-12-01T17:14:00+07:00,1796119440000,19.94,8.89,1,1742,4809,26.10,0,0.20,1,8.90,...
```

- 1 แถว = 1 bucket ตาม `stepSec` (ค่าเฉลี่ยในช่วง bucket)
- ชื่อคอลัมน์ world ถูก sanitize เป็น `[a-z0-9_]` และต่อท้ายด้วย `_players` / `_mspt`

### implementation

- `StatusHistoryStore.historyCsv(range, requestedStepSec)` — reuse `read()` + `Aggregate` เดิม
- `StatusCsv` (ใหม่) — `players(snapshot)` และ `worlds(snapshot)` พร้อม CSV escaping
- `StatusHttpServer` — เพิ่ม route + helper `sendCsv(...)`, `parseStep(...)`, whitelist `range` ในชื่อไฟล์

## 2) รีดีไซน์หน้าเว็บ (`src/main/resources/web/status.html`)

ปรับเฉพาะ front-end (inline CSS/JS ตาม CSP เดิม `style-src/script-src 'unsafe-inline'`)

### โครงหน้าใหม่

1. **Header** — โลโก้ cube (inline SVG) + ชื่อ Time SMP + pill LIVE + เวลาอัปเดต + ปุ่ม Export
2. **KPI cards** — Players, TPS, MSPT, CPU, Memory, Uptime พร้อม mini sparkline (จาก history)
3. **Worlds** — การ์ดต่อโลก (players, mspt, p95, chunks, entities)
4. **Players** — การ์ดผู้เล่น: avatar อักษรย่อ, world tag, กิจกรรม, พื้นที่เขต/biome,
   แถบ health/food, ping, online/AFK, recent actions + ปุ่ม Download players CSV
5. **History** — range pills (1h/6h/24h/7d) + ปุ่ม Export CSV + 5 กราฟ canvas
   (TPS, MSPT, CPU, Memory, Players/world) พร้อม hover tooltip crosshair
6. **Resource detail** — thread groups + host processes (แถบ CPU)
7. **Footer**

### เทคนิค

- คง vanilla JS + `<canvas>` ไม่เพิ่ม library
- ใช้ CSS variables, gradient/glass panels, responsive grid
- Sparkline + tooltip วาดด้วย canvas เดียวกัน
- export ปุ่ม = `<a download>` ชี้ไป endpoint CSV (แนบ token ถ้ามี)
- ยัง auto-refresh status ทุก `statusRefreshMs` และ history ทุก 60 วิ

## ไฟล์ที่แตะ

- `src/main/java/studio/timeandtime/claimmap/status/StatusHistoryStore.java` (+ `historyCsv`)
- `src/main/java/studio/timeandtime/claimmap/status/StatusCsv.java` (ใหม่)
- `src/main/java/studio/timeandtime/claimmap/status/StatusHttpServer.java` (+ CSV routes)
- `src/main/resources/web/status.html` (เขียนใหม่)
- `docs/PENDING_PLANS.md` (อัปเดตสถานะ)

## แผนทดสอบ

1. build ผ่าน CI (`./gradlew build` ทั้ง 26.2/26.3)
2. deploy jar ใหม่ แล้ว `curl`:
   - `/api/history.csv?range=1h` → มี header + แถวข้อมูล, เปิดใน spreadsheet ได้
   - `/api/players.csv`, `/api/worlds.csv` → 200 + CSV
   - หน้า `/` → 200, JS ไม่มี syntax error (`node --check`)
3. ตรวจ `logs/latest.log` ไม่มี ERROR, พอร์ต 8010 ยัง listen
4. ตรวจว่าไม่มีพิกัด x/y/z ใน response ใด ๆ