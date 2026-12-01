# Plan — Status Dashboard: detailed metrics + power/energy estimate

> Status: **planned** (2026-12-01). ต่อจาก `PLAN_STATUS_CSV_REDESIGN.md`
> Owner: Time SMP mod (`studio.timeandtime.claimmap.status`)

## เป้าหมาย

1. แสดงข้อมูล**ละเอียดขึ้น** (host/JVM/ระบบจริง ไม่ใช่แค่ TPS-RAM)
2. เพิ่มระบบ**ประมาณการใช้ไฟ** ของเซิร์ฟเวอร์ + **ค่าไฟโดยประมาณ**
3. บอก**น้ําหนักโหลด** (หนัก/เบา) จาก CPU/TPS/MSPT
4. ปรับปรุงหน้าเว็บให้รองรับข้อมูลใหม่

ข้อบังคับเดิม: Java ล้วน (`com.sun.net.httpserver`), ไม่มี nginx/Node, UI อังกฤษ, ไม่โชว์พิกัด

## ข้อเท็จจริงของเครื่อง (ตรวจแล้ว 2026-12-01)

| รายการ | ค่า |
|---|---|
| CPU | Intel Core i5-3470, 4 คอร์, TDP 77W |
| RAM | 8 GB (7,989,108 kB) |
| OS | TMOS (Time Mini OS) 1.0.0 |
| Disk | 109 GB (ใช้ ~7.6 GB) |
| RAPL `energy_uj` | มีแต่ `-r-------- root` → **อ่านไม่ได้จาก process ผู้เล่น** |
| hwmon `asus` | ไม่มีเซนเซอร์ power |
| `coretemp` | อ่านได้: Package + Core 0-3 (°C) → ใช้แสดงอุณหภูมิ |
| `/proc/stat`, `/proc/loadavg`, `/proc/meminfo`, `/proc/uptime` | อ่านได้ |

→ **ไม่มีทางวัดไฟจริงทั้งเครื่องได้** จึงใช้ modelo ประมาณจาก CPU utilization + ค่าที่ตั้งได้ และติดป้าย "estimated" ชัดเจน

## โมเดลการใช้ไฟ (ประมาณ)

```
load      = clamp(systemCpuPercent / 100, 0, 1)
cpuW      = cpuIdleW + (cpuTdpW - cpuIdleW) * load
wallW     = (cpuW + platformW) / psuEfficiency
energyWh  = wallW * dtSeconds / 3600
kWh       = energyWh / 1000
cost      = kWh * pricePerKwh
```

ค่าเริ่มต้นสําหรับเครื่องนี้ (แก้ได้ใน config):

| key | default | ความหมาย |
|---|---|---|
| `statusPowerEnabled` | `true` | เปิด/ปิดการคํานวณ |
| `statusPowerCpuTdpW` | `77` | TDP CPU |
| `statusPowerCpuIdleW` | `12` | CPU ตอน idle |
| `statusPowerPlatformW` | `22` | mainboard + RAM + disk + fan |
| `statusPowerPsuEfficiency` | `0.85` | ประสิทธิภาพ PSU |
| `statusPowerPricePerKwh` | `4.0` | ราคาไฟต่อหน่วย |
| `statusPowerCurrency` | `THB` | สกุลเงิน |

→ idle ≈ 40W, full load ≈ 116W (สมจริงสําหรับ i5-3470 + 8GB)

### น้ําหนักโหลด (load level)

จัดชั้นจาก system CPU%, TPS, MSPT:

| level | เงื่อนไข |
|---|---|
| Idle | load < 10% และ TPS ≥ 19.9 |
| Light | load < 30% |
| Normal | load < 60% |
| Busy | load < 85% |
| Heavy | load ≥ 85% หรือ MSPT > 30 |
| Overloaded | TPS < 15 หรือ MSPT > 45 |

## Data model

`StatusSnapshot` เพิ่ม:
- `HostInfo(cpuModel, cores, os, javaVersion, systemCpuPercent, load1, load5, load15, cpuTempC, ramUsedMb, ramTotalMb, diskUsedGb, diskTotalGb, hostUptimeSec)`
- `PowerInfo(watts, cpuWatts, platformWatts, psuEfficiency, level, pricePerKwh, currency)`
- `PlayerInfo` เพิ่ม `saturation`, `xpLevel`

## คลาสใหม่

- `PowerModel` — คํานวณ `PowerInfo` + classify load level
- `EnergyMeter` — สะสม kWh รายวัน/รายเดือน, persist `config/timesmp/status/energy.json`, flush ทุก 60 วิ + ตอน shutdown (ไม่นับช่วงเซิร์ฟเวอร์ปิด)

## Host metrics ที่เพิ่ม (`HostMetrics`)

อ่านทุก ~5 วิ: system CPU % (`/proc/stat` delta), load avg, RAM used/total, CPU temp (max ของ coretemp), disk used/total (`File("/")`), host uptime (`/proc/uptime`)
อ่านครั้งเดียว: CPU model (`/proc/cpuinfo`), OS (`/etc/os-release`), cores, Java version

## Endpoints

| Path | เนื้อหา |
|---|---|
| `/api/status` (เดิม) | เพิ่ม object `host` และ `power` (ค่าปัจจุบัน) |
| `/api/power` (ใหม่) | current watts + level + kWh วันนี้/เดือนนี้ + ค่าไฟ + projection + ราคาต่อหน่วย |
| `/api/history` (เดิม) | เพิ่ม series `powerW`, `systemCpuPercent`, `cpuTempC` |
| `/api/history.csv` (เดิม) | เพิ่มคอลัมน์ `power_w,system_cpu_percent,cpu_temp_c` |

## UI

1. **KPI 8 ใบ** (4x2): Players, TPS, MSPT, CPU, Memory, **Power (W)**, **Load level**, Uptime + sparkline
2. **Power & Energy section**:
   - วัตต์ปัจจุบัน + gauge 0–150W + badge ระดับโหลด
   - breakdown: CPU package / platform / PSU efficiency / ราคาต่อหน่วย
   - Today / This month: kWh + ค่าไฟ
   - Projected / day, / month
   - หมายเหตุ "estimated from CPU load, not a wall meter"
3. **Host section**: CPU model, cores, OS, system CPU%, load 1/5/15, CPU temp, RAM used/total, disk used/total, host uptime, Java version
4. **History**: เพิ่มกราฟ Power (W) และ System CPU %
5. Player card เพิ่ม chip Saturation / XP level

## ไฟล์ที่แตะ

- `ClaimMapConfig.java` (+7 config keys, load/save/key list)
- `StatusSnapshot.java` (+HostInfo, PowerInfo, PlayerInfo fields)
- `PowerModel.java` (ใหม่), `EnergyMeter.java` (ใหม่)
- `HostMetrics.java` (+system CPU, load, temp, RAM, disk, uptime, static host info)
- `StatusCollector.java` (build host/power, energy update, shutdown, powerJson)
- `StatusJson.java` (+host/power objects, powerJson)
- `StatusCsv.java` (player saturation/xp)
- `StatusHistoryStore.java` (+power/systemCpu/temp fields ใน append/parse/render/CSV)
- `StatusHttpServer.java` (+`/api/power`)
- `ClaimMap.java` (เรียก `statusCollector.shutdown()` ตอน STOPPING)
- `src/main/resources/web/status.html` (sections ใหม่ + กราฟ + KPI)

## แผนทดสอบ

1. CI build ผ่าน (26.2/26.3)
2. deploy แล้ว `curl /api/status` → มี `host` + `power`, ค่า watt สมเหตุสมผล (idle ~40W)
3. `curl /api/power` → dayKwh/monthKwh เพิ่มขึ้นเมื่อเวลาผ่าน, cost ตรงกับ kWh×price
4. `curl /api/history.csv` → มีคอลัมน์ power_w/system_cpu_percent/cpu_temp_c
5. หน้าเว็บ 200, JS `node --check` ผ่าน, ไม่มี ERROR ใน log, ไม่มีพิกัด x/y/z
6. ตรวจ `energy.json` ถูกเขียนและรอด restart