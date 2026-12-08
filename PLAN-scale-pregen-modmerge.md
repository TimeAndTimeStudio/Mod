# แผนงาน: ขยายขีดความสามารถเซิร์ฟเวอร์ + ระบบเจนโลกล่วงหน้าแบบสะสม + รวมม็อดเข้า Time SMP

> **สถานะ:** ร่างแผนเพื่อทบทวนและอนุมัติ (ยังไม่เริ่มแก้โค้ด)
> **สภาพแวดล้อมปัจจุบัน:** Minecraft 26.3 (Fabric), Intel Core i5-3470 (4C/4T @ 3.2–3.6 GHz), RAM 7.6 GiB (`-Xms4G -Xmx5G`, **Swap: 0 B**), Disk ว่าง 92 GiB, ม็อดใน `mods/` 19 ไฟล์
> **เป้าหมายหลัก:**
> 1. ขยายจำนวนผู้เล่นที่รับได้แบบลื่นๆ (20 TPS นิ่ง) จาก **5–6 คน → 15–20+ คน** บนเครื่องเดิม
> 2. อัปเกรดระบบเจนโลกล่วงหน้า (`PregenManager`) ให้ **แอดมินเป็นคนสั่งเองเท่านั้น** แต่สามารถ **สะสมพื้นที่ต่อเนื่องได้เรื่อยๆ** (ข้าม `.mca` เดิมอัตโนมัติ + คุมโหลดไม่ให้กระทบผู้เล่น)
> 3. **รวมเฉพาะม็อดเพิ่มประสิทธิภาพเข้าใน `timesmp`** (Native Integration + Fabric Jar-in-Jar Bundle) โดย **คง `Tectonic` + `Lithostitched` แยกไว้ต่างหาก** ไม่ฝังรวม

---

## 1. วิเคราะห์คอขวดจริงของเครื่องปัจจุบัน

จากข้อมูล Telemetry จริง (`status/history-*.jsonl`, 1,716 samples):
- 1 คน ≈ 6.7 ms MSPT · 2 คน ≈ 13.8 ms · 3 คน ≈ 20.8 ms · 4 คน ≈ 24.5 ms (**เพิ่ม ~6–7 ms ต่อผู้เล่น 1 คน**)
- **คอขวดที่ 1 — Chunk Generation & Tick Load บน CPU Single-Thread (i5-3470):**
  - `view-distance=10` + `simulation-distance=6` ทำให้ผู้เล่น 1 คนโหลดถึง `(21×21) = 441` chunks และ tick `(13×13) = 169` chunks พร้อมกัน
  - เวลาผู้เล่นเดินออกนอกเขตที่เจนไว้แล้ว การสร้าง chunk ใหม่ (Tectonic + C2ME) กินทั้ง CPU ทุกคอร์และ GC pause
- **คอขวดที่ 2 — Entity / Mob AI / Item & XP Entities:**
  - ฟาร์มสัตว์/มอนสเตอร์/Villager/Hopper ในระยะ `simulation-distance=6` กิน MSPT มากที่สุดรองจากการโหลด chunk
- **คอขวดที่ 3 — RAM 7.6 GiB และ Swap = 0 B:**
  - ปัจจุบัน OS + JVM ใช้ไป 6.2 / 7.6 GiB (เหลือ 1.4 GiB) ถ้าผู้เล่นเยอะขึ้นหรือ Pregen ทำงานหนักจน JVM แตะ `-Xmx5G` เต็มที่ มีความเสี่ยงโดน Linux OOM Killer สั่งปิดเซิร์ฟ

---

## 2. ส่วนที่ 1: แผนปรับปรุงเซิร์ฟให้รองรับคนได้ 15–20+ คน

### 2.1 ปรับจูนระดับ OS / JVM / `server.properties`
| รายการ | ค่าเดิม | ค่าแนะนำใหม่ | ผลที่ได้ |
|---|---|---|---|
| **Swap File (OS)** | `0 B` | สร้าง Swapfile `4 GiB` (`swappiness=10`) | กัน OOM kill เวลา heap/OS cache พุ่ง |
| **JVM Heap (`run.sh`)** | `-Xms4G -Xmx5G` | `-Xms4G -Xmx4608M` + `-XX:SoftMaxHeapSize=4096M` | เหลือ RAM ให้ OS file cache (ช่วยให้โหลด `.mca` เร็วขึ้นมาก) |
| `view-distance` | `10` (คงที่) | **Dynamic `6 → 10`** (ปรับตาม MSPT/จำนวนคนอัตโนมัติ) | คนน้อยเห็นไกล 10 ชังก์; คนเยอะลดเหลือ 6–7 ลดโหลด chunk ~55% |
| `simulation-distance` | `6` (คงที่) | **Dynamic `3 → 5`** (base `4`) | ลดจำนวน chunk ที่ต้อง tick AI/Redstone/Crop ลง **~52%** |
| `entity-broadcast-range-percentage` | `100` | `75` | ลด packet entity ส่งหา client ประหยัด CPU Netty + แบนด์วิดท์ |
| `network-compression-threshold` | `256` | `512` | ลดงาน CPU บีบอัด packet ขนาดเล็ก |
| `max-players` | `5` | `20` (ขยายได้ตามผลทดสอบจริง) | รองรับผู้เล่นพร้อมกันมากขึ้น |

### 2.2 ระบบ Performance Optimizer ใน `timesmp` (`studio.timeandtime.claimmap.perf`)
1. **Dynamic View & Simulation Distance Controller (`DynamicDistanceManager`):**
   - ตรวจ MSPT เฉลี่ยย้อนหลัง 10 วินาทีทุก 5 วินาที:
     - `MSPT < 22 ms` → ขยาย `view-distance` ขึ้นทีละ 1 (สูงสุด `10`), `sim-distance` สูงสุด `5`
     - `MSPT > 32 ms` → ลด `view-distance` ลงทีละ 1 (ต่ำสุด `5`), `sim-distance` ลงทีละ 1 (ต่ำสุด `3`)
     - `MSPT > 40 ms` → เข้าโหมดฉุกเฉิน: ลด `mob-cap` ชั่วคราว + ข้าม AI ของมอนสเตอร์ที่อยู่ไกลผู้เล่น > 32 บล็อก
2. **Per-Player Mob Cap & Entity Activation Range (`EntityOptimizer`):**
   - ปรับเพดานมอนสเตอร์ตามจำนวนผู้เล่นแบบ nonlinear (เช่น คนเพิ่ม 2 เท่า มอนสเตอร์เพิ่มแค่ 1.4 เท่า เพื่อไม่ให้ม็อบล้น tick)
   - **Entity Activation Range (EAR):** มอนสเตอร์/สัตว์/Villager ที่อยู่ห่างผู้เล่นเกินระยะที่กำหนด (เช่น สัตว์ 16 บล็อก, มอนสเตอร์ 24 บล็อก, Villager 20 บล็อก) ให้ tick AI ช้าลง (1 ใน 4 tick) โดยไม่ทำให้ฟาร์มหรือระบบเกมพัง
   - **Villager Lobotomize (เมื่อถูกขัง 1×1):** Villager ที่เดินไปไหนไม่ได้ (trading hall) ให้ลดความถี่การหา path/POI เหลือทุก 20 tick (ประหยัด MSPT มหาศาลในเซิร์ฟ SMP!)
3. **XP Orb Clumping & Item Merge (`ClumpOptimizer` — แทนม็อด `Clumps`):**
   - รวม XP Orb ที่อยู่ใกล้กันในรัศมี 2.5 บล็อกเป็นก้อนเดียวทันทีเมื่อ spawn + ดูดเข้าตัวผู้เล่นโดยไม่มีดีเลย์ cooldown
   - เพิ่มรัศมี merge ของ Item Drop บนพื้น (เช่น 1.5 → 2.5 บล็อก) ลดจำนวน entity จากการขุด/ฟาร์ม
4. **แก้ Conflict ของม็อดที่เจอใน Log:**
   - ปัจจุบันใน `latest.log` มีคำเตือน conflict ระหว่าง `modernfix` กับ `c2me`/`lithium` (`BiomeMixin.getTemperature`, `release_protochunks`, `cache_strongholds`) → ตั้งค่า `config/modernfix-mixins.properties` ปิด mixin ที่ซ้ำกับ `lithium`/`c2me` เพื่อลด overhead และกันบั๊กซ่อนเร้น

---

## 3. ส่วนที่ 2: ระบบเจนโลกล่วงหน้าแบบสะสมได้เรื่อยๆ (`PregenManager` v2)

ปัจจุบัน `timesmp` มี `PregenManager.java` และ `RegionChunkChecker.java` อยู่แล้ว (รองรับสี่เหลี่ยม + ข้าม chunk เดิมใน `.mca` + throttle `maxMspt=45`) แต่ยังต้องสั่งรันทีละครั้งและไม่ทำงานสะสมอัตโนมัติ

### สิ่งที่จะอัปเกรดเป็น "ระบบสะสมต่อเนื่อง (Continuous Incremental Pregen)"

```mermaid
flowchart LR
    IDLE["ตรวจสถานะทุก 5 วิ<br/>(จำนวนคน, MSPT, Heap, Disk)"] --> GUARD{"ผ่านเงื่อนไข?<br/>Disk > 20GB & Heap < 78%"}
    GUARD -->|ไม่ผ่าน| PAUSE["หยุดชั่วคราวอัตโนมัติ<br/>(เซฟสถานะไว้)"]
    GUARD -->|ผ่าน| MODE{"มีผู้เล่นออนไลน์ไหม?"}
    MODE -->|0 คน Idle| FAST["โหมดเร็ว: 24-32 in-flight<br/>เพดาน MSPT 38ms"]
    MODE -->|1-3 คน| SLOW["โหมดเบา: 2-4 in-flight<br/>เพดาน MSPT 26ms"]
    MODE -->|4+ คน| PAUSE
    FAST --> RING["เจนทีละวงแหวน (Ring)<br/>ข้าม .mca เดิมอัตโนมัติ"]
    SLOW --> RING
    RING -->|ครบวงแหวน R| EXPAND["ขยาย R → R + step<br/>(สะสมไปเรื่อยๆ ถึง maxRadius)"]
```

### ฟีเจอร์หลักของ `PregenManager` v2 (แอดมินเป็นคนสั่งเองเท่านั้น)
1. **แอดมินสั่งเริ่ม/หยุดเอง 100% (ไม่มี Auto-Start เองโดยไม่สั่ง):**
   - แอดมินสั่งขยายรัศมีสะสมได้เรื่อยๆ เช่น `/pregen start world 1000` → วันหลังสั่ง `/pregen start world 2000` → `/pregen start world 5000`
   - ทุก chunk ที่เคยเจนไว้แล้ว (ทั้งจากรอบก่อนและจากผู้เล่นเดินสำรวจ) ถูกข้ามด้วย `RegionChunkChecker.doesChunkExist` (อ่าน header `.mca` โดยไม่โหลด chunk เข้า RAM) → **สะสมต่อจากของเดิมได้เรื่อยๆ ไม่เสียเวลาเจนซ้ำ**
   - ถ้าแอดมินสั่งงานค้างไว้แล้วเซิร์ฟรีสตาร์ท เลือกเปิด `--resume` หรือ `/pregen resume` เพื่อทำต่อจากจุดเดิมได้ทันที (ไม่รันเองถ้าไม่มีงานที่แอดมินสั่งค้างไว้)
2. **Idle-Aware Adaptive Throttling (ไม่ทำให้คนเล่นแลคเลย):**
   - **0 คนออนไลน์:** เดินเครื่องเต็มกำลัง (24–32 chunks in-flight, MSPT cap 38 ms) — ใช้เวลาช่วงกลางคืน/ไม่มีคนสะสมโลกได้หลายพัน chunk ต่อชั่วโมง
   - **1–3 คนออนไลน์:** ลดรอบเหลือโหมดเบา (2–4 chunks in-flight, MSPT cap 26 ms) หรือตั้งให้หยุดทันทีเมื่อมีคนเข้า (`pregenOnlyWhenEmpty=true/false`)
   - **4+ คนออนไลน์ หรือ MSPT > 28 ms:** หยุดจ่ายงานใหม่ทันที
3. **Auto-Resume ข้ามการรีสตาร์ท (สำคัญมากเพราะเซิร์ฟรีทุก 6 ชม.):**
   - บันทึกสถานะลง `config/timesmp/pregen-state.json` ทุก 30 วินาที (โลก, วงแหวนปัจจุบัน, index, จำนวน chunk สะสมทั้งหมด)
   - เมื่อเซิร์ฟเวอร์รีสตาร์ทเสร็จ (`SERVER_STARTED` + หน่วง 30 วินาทีให้ระบบนิ่ง) → **ทำงานต่อจากจุดเดิมอัตโนมัติทันที**
4. **Safety Guards (กันดิสก์เต็ม / แรมเต็ม):**
   - **Disk Guard:** หยุดอัตโนมัติถ้าพื้นที่ว่างบนดิสก์ต่ำกว่า `pregenMinFreeDiskGb` (ค่าเริ่มต้น `20 GB`, ตอนนี้ว่าง `92 GB`)
   - **RAM Guard:** หยุดชั่วคราวถ้า JVM Heap ใช้งานเกิน `78%` เพื่อไม่ให้ชน OOM
   - **Chunk Unload Cleanup:** คลาย ticket ทันทีหลัง chunk เจนถึง `ChunkStatus.FULL` เพื่อไม่ให้ค้างในหน่วยความจำ
5. **คำสั่ง OP & หน้าเว็บ Dashboard:**
   - `/pregen auto on|off` — เปิด/ปิดโหมดสะสมอัตโนมัติ
   - `/pregen status` — ดูรัศมีที่สะสมได้แล้ว, ความเร็ว (chunks/sec), เปอร์เซ็นต์วงแหวนปัจจุบัน, พื้นที่ดิสก์ที่เหลือ
   - `/pregen limit <blocks>` — ตั้งเพดานรัศมีสูงสุด (เช่น `5000`, `10000`, `20000`)
   - เพิ่มการ์ดสถานะ Pregen ในหน้าเว็บ Dashboard (`index.html` + `/api/pregen`)

---

## 4. ส่วนที่ 3: แผนรวมม็อดทั้งหมดใน `mods/` เข้ากับ `timesmp`

จากการตรวจสอบ `.jar` ทั้งหมด **19 ไฟล์** ใน `/var/lib/tmos/tmsystem/mcserver/mods/` (รวม metadata และ License ใน `fabric.mod.json`):

### 4.1 ตารางจำแนกม็อดทั้งหมดและแนวทางการรวม (Hybrid Architecture)

| ม็อดปัจจุบัน | ขนาด | License | แนวทางในแผนนี้ | เหตุผล |
|---|---:|---|---|---|
| **`otterlib`** | 1,326 KB | MIT | **🗑️ ลบทิ้งทันที** | เป็นไลบรารีของม็อด `sit` (ที่เอาออกไปแล้ว) ไม่มีม็อดอื่นใช้ ประหยัด RAM/เวลาโหลด |
| **`Clumps`** | 19 KB | MIT | **🔧 เขียนรวมเข้า `timesmp` (Native)** | โค้ดเล็กมาก (~50 บรรทัด) รวมเข้า `ClumpOptimizer` ของ `timesmp` ได้เลย คุมรัศมีและ config เองได้ |
| **`servercore`** | 878 KB | MIT | **🔧 เขียนรวมเข้า `timesmp` (Native)** | ฟีเจอร์หลัก (Dynamic View/Sim, Mob Cap, EAR, Villager Lobotomize) ทำรวมใน `timesmp` ให้คุยกับ `PregenManager`, `StatusCollector` และ Dashboard โดยตรง (ลด conflict) |
| **`lithium`** | 899 KB | LGPL-3.0 | **📦 ฝัง Jar-in-Jar (`include`) ใน `timesmp.jar`** | Engine ปรับปรุง physics/AI/block-tick ระดับลึกหลายร้อย Mixin — ฝังเป็น JiJ ใน `timesmp.jar` ได้ทั้งประสิทธิภาพเต็ม 100% + อัปเกรดง่าย + ถูกต้องตาม LGPL-3.0 |
| **`ferritecore`** | 70 KB | MIT | **📦 ฝัง Jar-in-Jar (`include`)** | ลด RAM ของ `BlockState` table 30–50% สำคัญมากสำหรับเครื่อง 7.6 GB |
| **`krypton`** | 262 KB | LGPL-3.0 | **📦 ฝัง Jar-in-Jar (`include`)** | ใช้ native libdeflate/OpenSSL + Netty micro-optimizations |
| **`c2me`** | 4,596 KB | LGPL-3.0 | **📦 ฝัง Jar-in-Jar (`include`)** | Multi-threaded chunk I/O & worldgen (ช่วยให้ `PregenManager` เร็วขึ้น 3–4 เท่าบน 4 คอร์!) |
| **`ScalableLux`** | 187 KB | LGPL-3.0 | **📦 ฝัง Jar-in-Jar (`include`)** | Light engine rewrite ลดอาการกระตุกตอนโหลด chunk / วางบล็อก |
| **`vmp`** | 399 KB | MIT | **📦 ฝัง Jar-in-Jar (`include`)** | ปรับปรุง entity tracker & player chunk loading เมื่อคนเยอะ |
| **`modernfix`** | 1,141 KB | LGPL-3.0 | **📦 ฝัง Jar-in-Jar (`include`)** + จูน config | ลด RAM & เวลาบูต (ปิด mixin ที่ชนกับ `lithium`/`c2me`) |
| **`alternate-current`** | 51 KB | MIT | **📦 ฝัง Jar-in-Jar (`include`)** | ลดแลคจากวงจร Redstone ได้มากถึง 20 เท่า |
| **`structure_layout_optimizer`** | 101 KB | MIT | **📦 ฝัง Jar-in-Jar (`include`)** | ลดอาการกระตุกตอนเจนหมู่บ้าน/Trial Chambers/Stronghold |
| **`zfastnoise` + `zconfig`** | 441 KB | MPL-2.0 | **📦 ฝัง Jar-in-Jar (`include`)** | เร่งความเร็ว noise worldgen ระหว่าง Pregen |
| **`tectonic` + `lithostitched` + `ResourcefulConfig`** | 1,786 KB | MIT | **คงไว้แยกใน `mods/` (ไม่ฝังรวม)** | เป็นม็อดสร้างโลก (Worldgen) แยกออกจากม็อดประสิทธิภาพเพื่อให้จัดการ/อัปเดตแยกได้อิสระ |
| **`fabric-api`** | 1,831 KB | Apache-2.0 | **คงไว้แยกใน `mods/`** | มาตรฐาน Fabric loader (อัปเดตแยกตามเวอร์ชัน MC) |

### 4.2 ทำไมเลือกแบบ Hybrid (Native + Fabric Jar-in-Jar) แทนการก๊อปโค้ดทุกม็อดมาเขียนใหม่?
1. **ผลลัพธ์ฝั่งผู้ใช้เหมือนกัน 100%:** โฟลเดอร์ `mods/` จะเหลือแค่ **`timesmp.jar` + `fabric-api.jar`** เท่านั้น (เวลา `setup.sh` หรืออัปเดต release โหลดไฟล์เดียวจบ ไม่ต้องโหลด `modo.zip` แยก!)
2. **ปลอดภัยกับเซฟโลกและอัปเดตเวอร์ชัน MC ง่าย:** ม็อดระดับลึกอย่าง `C2ME`, `Lithium`, `FerriteCore`, `ScalableLux`, `Tectonic` มี Mixin หลายพันจุดที่ต้องแก้ตาม Minecraft ทุกแพตช์ การฝังด้วย Fabric JiJ (`META-INF/jars/*.jar` ผ่าน `include(...)` ใน `build.gradle`) ทำให้เวลาอัป Minecraft 26.4 แค่เปลี่ยนเลขเวอร์ชัน dependency ไม่ต้องมานั่งแก้ Mixin เองเป็นพันจุด
3. **ถูกต้องตาม License:** ม็อดกลุ่ม LGPL-3.0 (`Lithium`, `C2ME`, `Krypton`, `ModernFix`, `ScalableLux`) และ MPL-2.0 (`zFastNoise`) อนุญาตให้ bundle แบบ Jar-in-Jar ได้โดยไม่บังคับเปลี่ยน License ของ `timesmp` (แค่คงไฟล์ LICENSE + ระบุเครดิตใน `README.md`)
4. **ส่วนที่ต้องการเชื่อมลึกกับ Time SMP (`Clumps`, `ServerCore`, `PregenManager` v2):** เขียนเป็น Native Java ใน `timesmp` เพื่อให้ควบคุมร่วมกับ `StatusCollector`, `AntiCheat`, `DiscordBridge` และหน้าเว็บ Dashboard ได้เต็มที่

---

## 5. โครงสร้างไฟล์ที่จะเพิ่ม/แก้ไขใน Repo `Mod`

### 5.1 โค้ดใหม่ใน `timesmp`
- `perf/DynamicDistanceManager.java` — ปรับ `view-distance` / `simulation-distance` อัตโนมัติตาม MSPT
- `perf/EntityOptimizer.java` — Dynamic Mob Cap + Entity Activation Range + Villager Lobotomize
- `perf/ClumpOptimizer.java` + `mixin/XpOrbClumpMixin.java` — รวม XP Orb (แทน `Clumps`)
- `world/PregenManager.java` (อัปเกรด v2) — Auto-Expanding Rings, Idle-Aware Throttle, Auto-Resume ข้ามรีสตาร์ท, Disk/RAM Guard, Multi-world queue
- `world/PregenCommands.java` — คำสั่ง `/pregen auto|status|limit|pause|resume`
- `status/StatusHttpServer.java` + `web/index.html` — เพิ่ม `/api/pregen` และการ์ดแสดงความคืบหน้าการเจนโลกสะสม

### 5.2 ระบบ Build & Release (`build.gradle`, `setup.sh`, `.github/workflows/build.yml`)
- เพิ่ม `include(...)` ใน `build.gradle` (หรือ `libs/bundle/*.jar` ใน `build.gradle`) เพื่อฝังม็อดประสิทธิภาพทั้งชุดเข้าไปใน `timesmp.jar` อัตโนมัติตอน CI build
- ปรับ `setup.sh` ให้โหลดแค่ `fabric-api.jar` + `timesmp.jar` (ไม่ต้องโหลด `modo.zip`, `otterlib`, `lithostitched`, `tectonic` แยกแล้ว)
- อัปเดต `config/modernfix-mixins.properties` และ `config/c2me.toml` ให้จูนตรงกับ CPU 4 คอร์ (ตั้ง `ioSystem` / `maxConcurrency=2` เพื่อไม่ให้ C2ME แย่งคอร์จาก Server Thread!)

---

## 6. ลำดับการลงมือทำ (Phased Rollout)

| Phase | งาน | เป้าหมาย / การตรวจสอบ |
|---|---|---|
| **Phase 1** | **ปรับจูนพื้นฐาน + ลบ `otterlib` + แก้ Config Conflict** | ลบ `otterlib`, จูน `server.properties` + `modernfix` + `c2me` (จำกัด worker threads ให้เหมาะกับ 4 คอร์), เพิ่ม Swap 4 GB (แนะนำคำสั่งให้รันฝั่ง root) → วัด MSPT ลดลงทันที |
| **Phase 2** | **อัปเกรด `PregenManager` v2 (เจนสะสมอัตโนมัติ)** | ทำ Expanding Rings + Auto-Resume + Idle-Aware Throttle + Disk/RAM Guard + `/api/pregen` → ทดสอบรีสตาร์ทแล้วทำงานต่อเองได้และไม่แลคตอนมีคนเล่น |
| **Phase 3** | **Native Performance Optimizer (`perf/*`)** | ทำ `DynamicDistanceManager`, `EntityOptimizer`, `ClumpOptimizer` → แทน `Clumps` + `ServerCore` เต็มตัว → วัดผล MSPT ที่ผู้เล่น 4–8 คน |
| **Phase 4** | **รวม Bundle Jar-in-Jar เข้า `timesmp.jar` + อัปเดต CI/`setup.sh`** | ฝังม็อดประสิทธิภาพที่เหลือเข้า `timesmp.jar` ด้วย Fabric `include(...)`, ลบไฟล์แยกใน `mods/` ให้เหลือแค่ `timesmp.jar` + `fabric-api.jar`, ทดสอบบูต 0 ERROR |

---

## 7. คำถามก่อนเริ่มลงมือทำ

1. **ขอบเขตการเจนโลกสะสม (`PregenManager` v2):**
   - อยากให้สะสมสูงสุดถึงรัศมีกี่บล็อก (เช่น `5,000` / `10,000` บล็อก)?
   - ให้เจนเฉพาะตอน **ไม่มีคนออนไลน์ (0 คน)** เท่านั้น หรือให้เจนแบบเบาๆ ตอนมี 1–3 คนด้วยครับ?
2. **การรวมม็อด (`timesmp.jar` ไฟล์เดียว):**
   - โอเคกับแนวทาง **Hybrid** (เขียนแทน `Clumps` + `ServerCore` เอง + ฝัง `Lithium/C2ME/FerriteCore/Krypton/ModernFix/ScalableLux/VMP/Tectonic/...` เป็น Jar-in-Jar ใน `timesmp.jar` เพื่อให้ใน `mods/` เหลือแค่ `timesmp.jar` + `fabric-api.jar`) ไหมครับ?
   - ส่วน **`Tectonic` + `Lithostitched`** จะให้ฝังรวมใน `timesmp.jar` ไปด้วยเลย หรือแยกไว้ต่างหากเผื่ออยากเปลี่ยน/ปิดในอนาคต?
3. **เริ่มทำทีละ Phase หรือลุย Phase 1–3 ให้เสร็จก่อนเลยครับ?**
