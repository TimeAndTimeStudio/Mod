# ระบบทั้งหมด แยกตามแบรนด์ (Time SMP)

สองแบรนด์ใช้ฐานโค้ดเดียวกัน (`src/main/java/studio/timeandtime/claimmap`) ต่างกันที่ระบบที่ถอด/เพิ่ม — ตารางนี้คือที่เดียวที่ใช้ดูว่าแบรนด์ไหนมีอะไร ทุกแถวตรวจกับโค้ดจริงแล้ว

- **main** = `timesmp.jar` (รีลีส `latest`) — เซิร์ฟเวอร์ที่รันในเครื่องนี้
- **openworld** = `timesmp-openworld.jar` (รีลีส `openworld-latest`) — ไม่ได้ติดตั้งบนเครื่องนี้

| | main | openworld |
|---|---|---|
| ไฟล์ Java (`src/main`) | 176 | 149 |
| คำสั่งระดับบนสุด (top-level) | 29 | 24 |
| คำสั่งย่อยทั้งหมด (`literal` ไม่ซ้ำ) | 92 | 76 |
| ไฟล์ Mixin | 32 | 28 |
| ไฟล์เทสต์ | 75 | 66 |
| เทสต์ที่รันได้ | 394 | 360 |

`✓` = มีในแบรนด์นั้น · `—` = ไม่มี

## เศรษฐกิจ

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| เงิน/บัญชี + ล็อกอินด้วยรหัส (PBKDF2) | ✓ | ✓ | `/money` `/pay` `/auth` |
| ตลาดผู้เล่น (ตั้งขาย/ซื้อ) | ✓ | ✓ | `/ah` `/buy` |
| ประมูลโฉนดที่ดิน (`/ah cell`) | ✓ | — | `/claim at` |
| ล็อก 1 ชม. ก่อนยกเลิกประมูล/ตลาด | ✓ | ✓ | `marketCancelLockSeconds` |
| ออเดอร์ซื้อ/ขาย (order board) | ✓ | ✓ | `/order` |
| ร้านค้าเซิร์ฟเวอร์ / ราคากลาง | ✓ | ✓ | `/price` → GUI |
| คลังสินค้าเซิร์ฟเวอร์ | ✓ | ✓ | GUI จาก `/price` / `/buy` |
| กล่องจดหมาย (ไอเท็มคืนจากการยกเลิก) | ✓ | ✓ | `/mail` |
| รายงานรายได้/ค่าธรรมเนียมบนเว็บ | ✓ | ✓ | หน้าเว็บ `/economy` `/fees` + `/api/fees.csv` (ไม่ใช่คำสั่งในเกม) |

## ที่อยู่อาศัยและการเดินทาง

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| บ้าน 5 ช่อง (ช่องแรกฟรี) | ✓ | ✓ | `/sethome` `/home` `/delhome` |
| ราคาบ้านแยกตามมิติ (overworld/nether/end) | ✓ | ✓ | `HomeManager.costsFor` |
| วาร์ปหาผู้เล่น | ✓ | ✓ | `/tpa` `/tpaccept` `/tpdeny` `/tpacancel` |
| จุดตายครั้งล่าสุด | ✓ | — | `/sb deaths` (อันดับผู้ตายมากสุด) มีทั้งสองฝั่ง · `/d` (พิกัดจุดตายล่าสุด) มีเฉพาะ main |
| หลายโลก / หลายมิติ + ป้ายชื่อโลก | ✓ | ✓ | `/main` + `/lobby` (ลงทะเบียนตามชื่อโลกอัตโนมัติ) |
| จุดเกิดตอนตาย (เตียง → สุ่มในโลกหลัก → lobby) | ✓ | ✓ | `RespawnChoice` + `WorldSpawnProtection` (หลังตายไม่เขียนทับเตียงแล้ว) |
| ผ่านประตู Nether/End ระหว่างต่อสู้ไม่ถือว่าหนีการต่อสู้ | ✓ | ✓ | `mixin/CombatPortalEscapeMixin` + `CombatTagManager.exemptNextLevelChange` |
| เลือกโลกผ่าน GUI | ✓ | — | `/wo` |
| โลก `find` (โหลดโดย `setup.sh` จากรีลีส `findmap`) | ✓ | — | คำสั่ง `/find` สร้างตอนรันจากชื่อโลก (`WorldManager.registerWorldCommand`) ไม่ใช่ `literal` ในโค้ด |
| สนาม End (EndArena) | ✓ | — | `world/EndArenaManager` |

## ผู้เล่นและสังคม

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| อันดับ/ป้ายชื่อ/แท็บลิสต์ | ✓ | ✓ | `/sb` |
| เวลาเล่นและกิจกรรม | ✓ | ✓ | `/playtime` |
| สถิติ ขุด/วาง/คราฟต์/ตกปลา/ค้า | ✓ | ✓ | `/mined` `/placed` `/crafted` `/fish` `/traded` |
| สถิติการเดินทาง (เดิน/วิ่ง/ว่าย/เรือ/บิน/ขี่สัตว์) | ✓ | ✓ | `/sb travel` (เหมือน `/walked` `/walk` `/distance`) |
| สกิน | ✓ | ✓ | `/skin` |
| เมนูช่วยเหลือ | ✓ | ✓ | `/help` `/timesmp` |
| แจ้งเตือนแบบ dialog | ✓ | ✓ | `KickNotices` |
| กันบอท/กรองคำสั่ง | ✓ | ✓ | `CommandFilter` |

## เขตที่ดิน (เฉพาะ main)

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| เขต 500×500 ช่อง (จอง/ซื้อ) | ✓ | — | `/map` `/claim` |
| ดูว่าเรายืนช่องไหน | ✓ | — | `/here` |
| เพิ่ม/ลบสมาชิกในเขต | ✓ | — | `/claim add` `/claim remove` |
| โอนกรรมสิทธิ์ | ✓ | — | `/claim tf` |
| วาร์ปไปยังเขต | ✓ | — | `/claim tp` |
| นำโฉนดขึ้นประมูล | ✓ | — | `/claim at` |
| ราคาที่ดินตามทำเล | ✓ | — | `LandPriceService` |
| เปิด/ปิด PvP รายเขต | ✓ | — | `/pvp` |
| สิทธิ์สร้าง/ทำลายในเขต | ✓ | — | `Protection` |
| ล็อกม้า/พาหนะในเขต | ✓ | — | `ClaimRideGuard` `ClaimRidePolicy` |
| กันการบุกรุกเขต | ✓ | — | `claimintrusion/ClaimIntrusionPolicy` |
| ป้องกันฟาร์มในเขต | ✓ | — | `FarmProtectionPolicy` |
| ประกาศเจ้าของเขต | ✓ | — | `ZoneAnnouncer` |
| ประมูลโฉนด (`AuctionManager` อ้าง RegionManager) | ✓ | — | `/ah cell` |

## การต่อสู้

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| แท็กการต่อสู้ (กันหนีกลางไฟต์) | ✓ | ✓ | `CombatTagManager` |
| กฎการฆ่า/ของรางวัล | ✓ | ✓ | `CombatKillPolicy` |
| ดูเอลตัวต่อตัว | ✓ | — | `/duel` `/pl` (สนามอยู่ใน `find`) |
| พอร์ทัล Nether/End | ✓ | — | `PortalGate` `PortalRouting` `PortalReturn` |
| บังคับพอร์ทัล End ในโลกหลัก | ✓ | — | `mixin/EndPortalBlockMixin` |
| ล็อกพอร์ทัลตามโลก | ✓ | — | `mixin/PortalGateMixin` |

## ประสิทธิภาพ

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| รวม XP orb | ✓ | ✓ | `perf/ClumpOptimizer` |
| ลด view distance เมื่อ mspt สูง | ✓ | ✓ | `perf/DynamicDistanceManager` |
| เพดานซิลเวอร์ฟิชแบบไม่ฆ่า | ✓ | ✓ | `perf/SilverfishSoftCap` + `mixin/InfestedSpawnCapMixin` |
| ม็อดประสิทธิภาพฝังใน jar (13 ตัว) | ✓ | ✓ | [PERF_MODS.md](PERF_MODS.md) |

## ของตกพื้น

ปล่อยเป็นพฤติกรรม vanilla ล้วน ไม่มีตัวล้างของของม็อดแล้ว

| ระบบ | main | openworld | หมายเหตุ |
|---|:---:|:---:|---|
| ของตกพื้นหายเอง | ✓ | ✓ | vanilla despawn 5 นาที (`ItemEntity.age`) |
| ล้างของเป็นรอบ | ✗ | ✗ | ถอดออกแล้ว — ไม่มี `GroundItemCleaner` |
| ของที่หมด chunk หายตอนโหลดกลับ | ✗ | ✗ | ถอดออกแล้ว — ไม่มี `GroundItemVanisher` |
| ล้างของตอนปิดเซิร์ฟเวอร์ | ✗ | ✗ | ถอดออกแล้ว — ไม่มี `sweepOnShutdown` |

### สิ่งที่ถอดออกไป

คลาส `GroundItemCleaner` และ `GroundItemVanisher` ถูกลบทั้งไฟล์ รวมถึงจุดที่เรียกใช้ใน `ClaimMap` (field, `END_SERVER_TICK`, `SERVER_STOPPING`) และบรรทัดนับถอยหลังใน tab list ของ `TabListManager`

config ที่เลิกใช้จะถูกตัดออกจากไฟล์ของเจ้าของเซิร์ฟเวอร์อัตโนมัติตอน `load()`:

```
itemClearEnabled itemClearSeconds itemClearWarnings itemClearMessage
itemVanishOnReturn itemClearOnShutdown
```

### ยังเหลืออะไรที่แตะของอยู่

| ระบบ | คลาส | ขอบเขต |
|---|---|---|
| ของรางวัลดูเอล | `DuelManager.removeTaggedDrops` | ลบเฉพาะของที่ติด `timesmp_duel_drop` ในสนามดูเอลตอนจบแมตช์ |

นี่เป็นกติกาของโหมดดูเอล ไม่ใช่ระบบล้างของทั้งเซิร์ฟเวอร์ — ไม่แตะของของผู้เล่นนอกสนาม

### ผลที่ผู้เล่นจะเห็น

| สถานการณ์ | ผล |
|---|---|
| ของตกในที่ที่มีคนอยู่ | หายหลัง 5 นาที ตาม vanilla |
| ของตกแล้วคนออกไป | อยู่บนดิสก์จนกว่าจะมีคนโหลด chunk นั้นอีกครั้ง |
| กลับมาแล้วของยังอยู่ | ยังอยู่ — เก็บได้ตามปกติ |
| เซิร์ฟเวอร์ปิด | ของบนพื้นยังอยู่หลังเปิดใหม่ |

ข้อควรรู้: ของใน chunk ที่ไม่มีใครไปจะค้างบนดิสก์เรื่อย ๆ เพราะ vanilla ไม่มีกลไกลบของที่ไม่มีคนโหลด ถ้าต้องการคืนพื้นที่ต้องลบเองหรือใช้เครื่องมือภายนอก

## โลกและสภาพแวดล้อม

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| เวลาจริง / อากาศจริง | ✓ | ✓ | `world/RealWorldSync` |
| นาฬิกาโลก + งานตามเวลา | ✓ | ✓ | `/time` `world/GameClock` |
| สำรองโลกอัตโนมัติ | ✓ | ✓ | `world/WorldBackupManager` |
| สร้างโลกล่วงหน้า (pregen) | ✓ | ✓ | `/pregen` `world/PregenManager` |
| รีสตาร์ทเซิร์ฟเวอร์ตามเวลา | ✓ | ✓ | `AutoRestartScheduler` |
| โหลด/ปลดโหลดโลกที่ไม่ได้ใช้ | ✓ | ✓ | `worldIdleUnloadSeconds` `WorldScanner` |
| กันโพรแทกต์พื้นที่ spawn | ✓ | ✓ | `WorldSpawnProtection` |
| ตกแต่ง lobby | ✓ | ✓ | `LobbyDecorationGuard` `LobbyDecorPolicy` |
| ระเบิดไม่ทำลายบล็อกใน lobby | ✓ | — | `mixin/ServerExplosionMixin` |
| กันเหยียบฟาร์มแลนด์ | ✓ | — | `mixin/FarmlandTrampleMixin` |

## Discord

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| บอท Discord (คำสั่ง/ประกาศ) | ✓ | — | `DiscordBridge` `DiscordGateway` `DiscordRest` |
| กระดานประมูล/ออเดอร์ลง Discord | ✓ | — | `AuctionBoardDiscord` `OrderBoardDiscord` |
| ผูกบัญชีเกมกับ Discord | ✓ | — | main: `discordPlayerLinks` ใน `ClaimMapConfig` |
| ป้ายแจ้งเตือนตอนถูกเตะ | ✓ | — | `KickNotices` `mixin/FlyingKickNoticeMixin` |

แบรนด์ openworld **ไม่มีระบบ Discord เลย** — การ์ดออเดอร์/ประมูลถูกบันทึกลง dashboard feed อย่างเดียว
(`OrderBoardFeed` `AuctionBoardFeed` → `status/BoardFeed`) คีย์ `discord*` ทุกตัวถูก retire ออกจาก
`timesmp.properties` และหน้าเว็บ `/integrations` เหลือแค่ส่วนตรวจ/อัปเดตม็อด

## หน้าเว็บสถานะ (read-only)

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| เว็บ `:8010` (ย้ายพอร์ตตอน reload ได้) | ✓ | ✓ | `status/StatusHttpServer` |
| เก็บสถิติย้อนหลัง + CSV | ✓ | ✓ | `StatusHistoryStore` `StatusCsv` |
| ตรวจอัปเดตม็อดผ่าน Modrinth | ✓ | ✓ | `ModrinthUpdater` |
| แสดงม็อดที่ฝังใน jar | ✓ | ✓ | `/integrations` |
| อัปเดต timesmp.jar จากหน้าเว็บ | ✓ | ✓ | `ModUpdateService` |
| บันทึกการกระทำ (audit) | ✓ | ✓ | `AuditLog` |
| วัดไฟ/CPU จากข้อมูลจริง | ✓ | ✓ | `EnergyMeter` `PowerModel` `HostMetrics` |

## การเข้าถึงเซิร์ฟเวอร์

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| คนที่ 11+ ถูกปฏิเสธ (`server_full`) | ✓ | — | ไม่มี `PlayerListFullRelayMixin` |
| คิวเมื่อคนเต็ม (ไม่เตะทิ้ง) | — | ✓ | `/queue` `LoginQueue` + `mixin/PlayerListFullRelayMixin` |
| นอนแล้วข้ามคืน (vanilla) | ✓ | — | ไม่มี mixin |
| นอนแล้วข้ามคืนไม่ได้ | — | ✓ | `mixin/SleepNoSkipMixin` |

## รูปภาพ/แผนที่ศิลปะ (เฉพาะ main)

| ระบบ | main | openworld | ที่ใช้ |
|---|:---:|:---:|---|
| แปลงรูปเป็นแผนที่ | ✓ | — | `/img` (`image/ImageStore` `MapArtConverter`) |

## ระบบที่ฝังในตัวม็อดแทนม็อดภายนอก (ทั้งสองแบรนด์)

| เดิม | แทนด้วย | เหตุผล |
|---|---|---|
| Clumps | `perf/ClumpOptimizer` | คุมรัศมี/ค่าเองได้ ไม่ต้องพึ่งม็อดนอก |
| `modo.zip` | `libs/perf/` 13 ม็อด | modo ส่งเวอร์ชันเก่ากว่าและซ้ำกับที่ฝังอยู่แล้ว |

ดูเวอร์ชันม็อดประสิทธิภาพทั้งหมดที่ [PERF_MODS.md](PERF_MODS.md)
การเทียบสองแบรนด์แบบละเอียด (ขนาด, mixin, config, คำสั่ง ที่ต่างกัน) อยู่ที่ [BRANDS.md](BRANDS.md)
คำสั่งทั้งหมดที่ผู้เล่นใช้ได้อยู่ที่ [COMMANDS.md](COMMANDS.md)
