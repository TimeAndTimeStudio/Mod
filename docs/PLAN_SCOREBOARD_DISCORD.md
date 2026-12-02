# แผน: สกอร์บอร์ด 4 หน้า + Discord Bot (สองทาง + `/sb` `/time` `/skin`) + ปรับ `/help`

> สถานะ: **P10–P15 ลงโค้ด+ดีพลอยแล้ว** (2026-12-02) — Discord ยังปิดอยู่ (`discordEnabled=false`) เพราะยังไม่มี token/guild/channel จริง; เปิดแล้วต้องทดสอบ two-way + slash live
> เกี่ยวข้อง: `docs/PLAN_SALES_WAREHOUSE_WEB.md` (ยอดขาย/`SalesTracker`), `ScoreboardGui.java`, `ClaimCommands.java`
> ข้อบังคับเดิมยังมีผล: Java ล้วน, ไม่มี Node/nginx/proxy สำหรับหน้าเว็บ, **ไม่แสดงพิกัด x/y/z**, ธีมมืด, คําอธิบายภาษาไทย

---

## 1) สิ่งที่ผู้ใช้ขอ

1. **เพิ่มสกอร์บอร์ด `/sb` ให้มีครบ 4 หน้า** — ทั้ง **ในเกม (GUI `/sb`)** และ **ใน Discord**
   - **จํานวนการตาย** (`deaths`) — ผู้เล่นที่ตายมากที่สุด
   - **จํานวนของที่ขาย** (`sales`) — นับ **จํานวนชิ้นรวม** ไม่นับเงิน
   - **จํานวนเงินคงเหลือ** (`money`) — ผู้เล่นที่รวยที่สุด
   - **ระยะเดิน** (`walked`) — ระยะทางบนบกเป็นบล็อก/กม.
2. **เชื่อม Discord bot**
   - พิมพ์ในเกมแชท → ลง Discord
   - พิมพ์ใน Discord → ลงแชทในเกม
   - ใน Discord มีคําสั่ง `/sb` ดูสกอร์บอร์ดได้
   - ใน Discord มีคําสั่ง `/time` ดูเวลาของแต่ละโลกได้
3. **`/skin url` ใน Discord** — เปลี่ยนสกินของผู้เล่นผ่านลิงก์ URL
   - ผูกบัญชี Discord กับชื่อในเกม **ผ่านไฟล์ config** (`discordPlayerLinks`) ไม่จับคู่ชื่ออัตโนมัติ
4. **อัปเดต `/help`** ให้ละเอียดขึ้น — ครอบคลุมคําสั่งใหม่ทุกคําสั่ง + ราคา/คูลดาวน์จริง (ดูหัวข้อ 4)

---

## 2) สถานะปัจจุบัน (ของที่มีอยู่)

| ส่วน | สถานะ | ไฟล์ |
| :-- | :-- | :-- |
| `/sb` ในเกม | มี GUI 2 หน้า: **จํานวนการตาย** และ **เงินคงเหลือ** + โหมดข้อความสําหรับ console | `ScoreboardGui.java`, `ClaimCommands.java` |
| อ่านสถิติผู้เล่นออฟไลน์ | มีแล้ว — สแกน `world/stats/<uuid>.json` (ใช้กับจํานวนการตาย) | `ScoreboardGui.collect()` |
| ประวัติการขาย | มี `sales.jsonl` + `SalesTracker` (P1 บนเว็บแล้ว) | `SalesTracker.java` |
| จํานวนชิ้นที่ขายต่อผู้เล่น | **ยังไม่มี** (มีแต่รายการดิบ) | ต้องเพิ่ม |
| Discord | **ยังไม่มีโค้ด Discord เลย** | ต้องเพิ่มทั้งหมด |
| เวลาต่อโลก | มี `ServerLevel.getDayTime()` + เวลาจริงของระบบ; lobby ใช้ `lobbyRealTime` | `StatusCollector`, `WorldManager` |

---

## 3) สกอร์บอร์ด: โมเดลข้อมูล

### 3.1 ระยะเดิน (walked)

อ่านจาก vanilla statistic: `minecraft:custom` → `minecraft:walk_one_cm`

| ค่า | ความหมาย | แปลง |
| :-- | :-- | :-- |
| `walk_one_cm` | ระยะเดินปกติ (ซม.) | `blocks = cm / 100.0` |
| `sprint_one_cm` | ระยะวิ่ง (ซม.) | **รวม** |
| `crouch_one_cm` | ระยะย่อตัวเดิน | **รวม** |
| `swim_one_cm` | ระยะว่ายน้ํา | **ไม่รวม** (คนละหมวด) |

**✅ ยืนยันแล้ว:** หน้า "เดิน" = `walk + sprint + crouch` รวมกัน เป็น "ระยะเดิน/วิ่งบนบก (บล็อก)" — **ไม่นับ** ว่ายน้ํา/บิน/เรือ/ม้า เพื่อไม่ให้ตัวเลขเพี้ยน

การอ่าน:
- ผู้เล่นออนไลน์ → บวก 3 ค่า: `WALK_ONE_CM + SPRINT_ONE_CM + CROUCH_ONE_CM`
- ผู้เล่นออฟไลน์ → อ่านไฟล์ `world/stats/<uuid>.json` เหมือน `deaths()` ที่มีอยู่ (เพิ่ม helper `walkCm()` ที่บวก 3 คีย์)
- แสดงผล: น้อยกว่า 1,000 → `123.4 บล็อก`; มากกว่า → `12.3 กม.` (ทศนิยม 1 ตําแหน่ง)

### 3.2 จํานวนชิ้นที่ขายต่อผู้เล่น (sales)

เพิ่มไฟล์สรุป **`config/timesmp/sales-totals.json`** (เขียนแบบ atomic, debounce 5 วิ)

```json
{
  "scale": 100,
  "updatedAt": 1796131850885,
  "players": {
    "d628c8bf-a495-3b25-9f76-1fb33089c5bd": {
      "name": "TAT",
      "items": 812,
      "coins": 1234567,
      "transactions": 96,
      "updatedAt": 1796131850000
    }
  }
}
```

- `coins` เก็บไว้แสดงผลเท่านั้น (minor units ÷100 ตาม `Money.SCALE`) — **ไม่ใช้จัดอันดับ**
- **การจัดอันดับ `sales` ใช้ `items` (จํานวนชิ้นรวม)** เรียงมาก → น้อย; เสมอด้วย `coins` แล้วชื่อ
- อัปเดตทุกครั้งที่ `SalesTracker.record()` (บวก items/coins/transactions)
- ถ้าไฟล์หาย/ยอดไม่ตรง → **rebuild อัตโนมัติ** จาก `sales.jsonl` ครั้งเดียวตอนโหลด (bounded `statusSalesMaxScan`)
- ใช้ทั้งสกอร์บอร์ดในเกม, Discord `/sb`, และ (อนาคต) `/api/scoreboard` บนเว็บ

### 3.3 หน้าในสกอร์บอร์ด

เปลี่ยนจาก `int page` เป็น enum ภายใน (`Page`) แต่คงค่าคงที่เดิมไว้:

| ค่า | หน้า | เรียงตาม | ข้อความบรรทัดล่าง |
| :-- | :-- | :-- | :-- |
| `PAGE_DEATHS = 0` | จํานวนการตาย | มาก → น้อย | `จํานวนการตาย: N ครั้ง` |
| `PAGE_MONEY = 1` | เงินคงเหลือ | มาก → น้อย | `เงินคงเหลือ: X เหรียญ` |
| `PAGE_WALKED = 2` | ระยะเดิน | มาก → น้อย | `ระยะเดิน: X บล็อก / กม.` |
| `PAGE_SALES = 3` | จํานวนการขาย (ชิ้น) | **ชิ้นรวมมาก → น้อย** (เสมอด้วยจํานวนเงิน) | `ขายแล้ว: N ชิ้น (ได้ X เหรียญ)` |

- ช่องในแถวล่าง (slot 45–53): แท็บ **45 = deaths, 46 = money, 47 = walked, 48 = sales**; ปุ่ม **50 = ก่อนหน้า, 52 = ถัดไป** (ย้ายจาก 48/50 เดิม)
- ไอเท็มแท็บ: `SKELETON_SKULL` (deaths), `GOLD_INGOT` (money), `IRON_BOOTS` (walked), `EMERALD` (sales)
- **ต้องมีครบ 4 หน้าเหมือนกันทั้งในเกมและ Discord** — ใช้ตัวคํานวณ/ลําดับชุดเดียวกัน (`ScoreboardGui.ranking(page, limit)`)
- หน้ายังแบ่งหน้า 36 คนเหมือนเดิม
- `textRanking(...)` ต้องรองรับหน้าใหม่ด้วย (ใช้ส่งข้อความ `/sb`, console และให้ Discord เรียกต่อ)
- หน้า `money` ยังคงเป็น "เงินคงเหลือ"; หน้า `sales` คือ "จํานวนชิ้นที่ขาย" (เงินแสดงประกอบ)

### 3.4 การเชื่อมบัญชี Discord ↔ ชื่อในเกม (ผ่านไฟล์ config)

มีผู้เล่นจริงแค่ 5 คน → **ผูกใน `config/timesmp/timesmp.properties` โดยตรง** ไม่จับคู่ชื่ออัตโนมัติ และไม่มีไฟล์ JSON แยก

```properties
# discordId=ชื่อในเกม  (หลายคนคั่นด้วย comma)
discordPlayerLinks=123456789012345678=TAT,987654321098765432=Alone,111222333444555666=ray_
```

**กติกาการผูก**
1. ตอนโหลด config: แยกคู่ `discordId=playerName` → map สองทาง (`discordId → playerName` และ `playerName → discordId`)
2. แปลงชื่อ → UUID ตอนใช้งาน (ผู้เล่นออนไลน์, `AccountManager.identities()`, `world/stats/<uuid>.json`, รายชื่อใน config) — ถ้าหาไม่เจอให้ log WARN และข้ามคู่นั้น
3. หนึ่ง Discord ID ผูกได้คนเดียว; หนึ่งชื่อผูกได้ Discord ID เดียว (ถ้าซ้ำ → log WARN และไม่ผูก)
4. `/skin url` ใช้ map นี้เท่านั้น — Discord ID ที่ไม่อยู่ใน config จะถูกปฏิเสธ ("ยังไม่ได้ผูกบัญชี ให้แอดมินเพิ่มใน config")
5. แก้ config แล้วสั่ง `/timesmp reload` (หรือรีสตาร์ท) — **ไม่มีคําสั่ง `/skin link`**
6. ไม่ต้องมี allowlist แยก — รายชื่อใน `discordPlayerLinks` คือรายชื่อที่อนุญาตอยู่แล้ว

> ข้อดี: แอดมินคุมได้ 100% ไม่มีใครแอบอ้างสิทธิ์ด้วยการตั้งชื่อ Discord ให้เหมือน; ข้อแลกเปลี่ยนคือต้องเพิ่มชื่อเอง (มี 5 คนจึงไม่ลําบาก)

---

## 4) ปรับปรุง `/help` ให้ละเอียดขึ้น

### 4.1 ปัญหาของ `/help` ปัจจุบัน

`HelpGui.java` มีปุ่ม 12 ปุ่ม (slot 4, 10, 12, 14, 16, 20, 28, 30, 32, 34, 38, 49) แต่ยังขาด:

| ขาด | หมายเหตุ |
| :-- | :-- |
| `/sb` (กระดานคะแนน) | ยังไม่มีปุ่ม ทั้งที่จะมี 4 หน้า |
| `/worlds`, `/wo`, `/main`, `/spawn` | คําสั่งเกี่ยวกับโลกยังไม่ถูกอธิบาย |
| `/skin` | มีในเกมแล้วแต่ไม่มีใน help |
| `/twhite` (แอดมิน) | ไม่มี |
| `/timesmp` (แอดมิน) | ไม่มี |
| ค่าใช้จ่าย/คูลดาวน์ | ไม่บอกว่าราคาเท่าไร รอกี่วิ |
| ค้นหารายคําสั่ง | ไม่มี (`/help <command>`) |

### 4.2 โครง `/help` ใหม่ (หน้าเดียว 6×9)

จัดกลุ่มเป็นโซน อ่านง่าย ใช้ `GuiButtons` เดิม:

| แถว | โซน | ปุ่ม |
| :-- | :-- | :-- |
| 1 (slot 4) | หัวเรื่อง + สรุปคําสั่งทั้งหมด + สถานะดิสคอร์ด (ถ้าเปิด) | banner |
| 2 (9–17) | **พื้นฐาน** | `/help`, `/worlds` + `/wo`, `/main` |
| 2 (18–26) | **เศรษฐกิจ** | `/bal` + `/pay`, `/price`, `/sell`, `/buy`, `/ah` |
| 3 (27–35) | **ที่ดิน & บ้าน** | `/map` + `/claim`, `/home` + `/sethome`, `/delhome` |
| 4 (36–44) | **สังคม & เดินทาง** | `/mail`, `/tpa`, `/sb`, `/skin` |
| 5 (45–53) | **แอดมิน** (แสดงเฉพาะผู้มีสิทธิ์) | `/twhite`, `/timesmp`, `/worlds spawncheck` |

- ปุ่มแอดมินเช็กสิทธิ์ (`src.hasPermission(2)`) ก่อนแสดง — ผู้เล่นทั่วไปไม่เห็น
- ปุ่ม `/sb` เปิด `ScoreboardGui` หน้า `deaths` และ lore บอกว่ามี 4 หน้า
- lore ของแต่ละปุ่มต้องมี: **คําสั่งเต็ม + ค่าใช้จ่าย + คูลดาวน์ + ตัวอย่าง**
- เพิ่มบรรทัด "พิมพ์ `/help <คําสั่ง>` เพื่อดูรายละเอียด"

### 4.3 `/help <command>` — หน้ารายละเอียด

- เพิ่ม argument `command` (suggest จากรายการคําสั่ง)
- เปิดการ์ดรายละเอียด 1 ใบ: ชื่อคําสั่ง, คําอธิบาย, syntax ทุกแบบ, ราคา/คูลดาวน์, ตัวอย่าง, คําสั่งที่เกี่ยวข้อง
- ถ้าไม่รู้จัก → ข้อความ "ไม่พบคําสั่ง" + แนะนํา `/help`
- console ใช้ข้อความแทน GUI (`HelpGui.textHelp(command)`)

### 4.4 ต้องอัปเดตตามของใหม่

- เมื่อ P10–P13 เสร็จ: เพิ่ม `/sb walked|sales`, `/discord` (ถ้ามีคําสั่งในเกม), `/skin`
- ข้อความใน help ต้องตรงกับราคาจริงใน `config` (`sethome`, `claim`, ฯลฯ) — อ่านจาก config ไม่ hardcode
- `/help` ต้องไม่แสดงพิกัด x/y/z ใด ๆ

---

## 5) Discord: สถาปัตยกรรม

### 5.1 ตัวเลือกที่พิจารณา

| แนวทาง | ข้อดี | ข้อเสีย |
| :-- | :-- | :-- |
| **A. Bot ฝังในม็อด (JDK HttpClient + WebSocket ล้วน)** ← แนะนํา | ไม่เพิ่ม dependency, jar เท่าเดิม, คุม lifecycle ง่าย | ต้องเขียน Gateway เอง (~600–900 บรรทัด) |
| B. Bot ฝังในม็อด + JDA (shade) | ฟีเจอร์ครบ, เสถียร | เพิ่ม dependency + jar ใหญ่ขึ้น, จัดการ classloader/relocate |
| C. Bot แยก process (Java) คุยกับม็อดผ่าน localhost | แยกภาระ, รีสตาร์ทบอตได้โดยไม่ดับเซิร์ฟ | ต้องเปิด process ที่ 2 (RAM เพิ่ม), ต้องมี internal API + token |
| D. Webhook อย่างเดียว (เกม→Discord) | ง่ายสุด | Discord→เกม และ slash command ทําไม่ได้ |

**เลือก A สําหรับ v1** — ใช้เฉพาะ subset ที่ต้องการ:
- REST: ส่งข้อความ, ลงทะเบียน slash command, ตอบ interaction
- Gateway: Hello/Heartbeat/Identify/Ready/Message Create/Interaction Create/Reconnect
- ไม่ต้องใช้ voice, presence, reactions, threads

### 5.2 ผังการทํางาน

```
[ผู้เล่นในเกม] --chat--> ServerMessageEvents.CHAT_MESSAGE --> DiscordRest.sendMessage()
                                                              |
[Discord channel] --Gateway MESSAGE_CREATE--> filter --> server.execute(broadcast)
                                                              |
[Discord /sb /time] --Gateway INTERACTION_CREATE--> server.execute(compute)
                                                   --> DiscordRest.respondInteraction()
```

### 5.3 Game → Discord

- hook `ServerMessageEvents.CHAT_MESSAGE` (ข้อความแชทสาธารณะเท่านั้น; **ไม่** ส่ง `/msg`, `/r`, ข้อความระบบ, ประกาศ, หรือคําสั่ง) — ✅ ยืนยันแล้ว
- รูปแบบเริ่มต้น: **webhook ต่อผู้เล่น** — ข้อความขึ้นเป็น **ชื่อผู้เล่น** และรูปโปรไฟล์เป็น **สกินจาก `config/timesmp/skins/<ชื่อ>.png`**
  - สร้าง/ใช้ webhook ชื่อ `<discordWebhookNamePrefix>: <ชื่อผู้เล่น>` ใน `discordChatChannelId`; ใช้ตัวเดิมซ้ำหลังรีสตาร์ท (ค้นจากรายชื่อ webhook ของห้อง)
  - ตั้ง avatar เป็น data URI (ตัดเฉพาะหน้า 8×8 + hat overlay → ขยาย 64×64) เฉพาะเมื่อไฟล์สกินเปลี่ยน (เทียบ mtime)
  - ส่งข้อความด้วย `username` override + `allowed_mentions: {"parse": []}` → **ห้าม ping @everyone/@role**
  - ถ้าสร้าง webhook ไม่ได้ (สิทธิ์ไม่พอ / ครบลิมิต 15 ตัว/ห้อง) → fallback เป็นข้อความบอท `**ชื่อผู้เล่น** › ข้อความ`
- โหมด fallback: escape markdown `* _ ~ ` | >` และตัดบรรทัดใหม่; ตัดความยาว ≤ 1,800 ตัวอักษร
- คิวส่งออก (bounded 200) + rate limit ≈1 ข้อความ/วินาที/ห้อง; ถ้าคิวเต็มตัดอันเก่าสุด
- ถ้า `discordEnabled=false` หรือยังไม่ connect → ข้าม (ไม่บล็อกแชทเกม)

### 5.4 Discord → เกม

- รับ `MESSAGE_CREATE` จาก channel ที่กําหนด (`discordChatChannelId`)
- ข้าม: บอทตัวเอง, บอทอื่น, webhook, ข้อความว่าง, ข้อความที่ขึ้นต้นด้วย `/`
- ทําความสะอาด: ตัด control char, ยุบหลายบรรทัดเป็นช่องว่าง, จำกัด 256 ตัวอักษร
- ส่งเข้าเกม: `server.execute(() -> playerList.broadcastSystemMessage(Component.literal("§9[Discord] §f" + name + "§7: §f" + text), false))`
- cooldown 1 ข้อความ/วินาทีต่อห้อง กันสแปมถล่มเซิร์ฟเวอร์
- **ต้องเปิด privileged intent `MESSAGE_CONTENT`** ใน Discord Developer Portal (ถ้าเปิดไม่ได้ → ตัดฟีเจอร์นี้ เหลือแค่เกม→Discord + slash command)

### 5.5 Slash commands

ลงทะเบียนแบบ guild-scoped (`PUT /applications/{app}/guilds/{guild}/commands`) เพื่อให้มีผลทันที

> **ตอบกลับแบบ ephemeral เสมอ** — ผลลัพธ์ของ `/sb`, `/time`, `/skin`, `/m`, `/help` เห็นเฉพาะคนที่พิมพ์เท่านั้น (defer ด้วย flag 64)

**`/sb`**

| option | ชนิด | ค่า |
| :-- | :-- | :-- |
| `page` | choice | `deaths`, `money`, `walked`, `sales` (ค่าเริ่มต้น `deaths`) |
| `limit` | integer 5–25 | ค่าเริ่มต้น 10 |

- **ต้องมีครบ 4 หน้าเหมือนในเกม**: `deaths`, `money`, `walked`, `sales` — ใช้ตัวคํานวณ/ลําดับชุดเดียวกับ `ScoreboardGui`
- ชื่อเรียกสั้นในเกม: `/sb walked` (หรือ `/sb walk`), `/sb sales` (หรือ `/sb sell`), `/sb deaths`, `/sb money` (หรือ `/sb bal`)
- ตอบเป็น embed: ชื่อหน้า + อันดับ `#1 ชื่อ — ค่า` (หน้า `sales` แสดง **จํานวนชิ้น**) + เวลาอัปเดต + ชื่อสกุลเงิน
- คํานวณบน server thread ผ่าน `server.execute(...)` แล้วรอผลสูงสุด 2 วินาที
- ถ้าช้า → ตอบ `deferred` ก่อนแล้ว PATCH ข้อความภายหลัง

**`/time`**

| option | ชนิด | ค่า |
| :-- | :-- | :-- |
| `world` | choice (ไม่บังคับ) | รายชื่อโลกที่โหลดอยู่ |

- ตอบทุกโลก (หรือโลกที่เลือก): ชื่อโลก, เวลาในเกม `HH:MM`, วันที่ในเกม, ช่วง day/night, จํานวนผู้เล่น
- **✅ ยืนยันแล้ว: แสดงทั้ง "เวลาในเกม" และ "เวลาจริง" ทุกโลก** — lobby ที่ใช้ `lobbyRealTime` ก็แสดงคู่กัน
- เวลาในเกมคํานวณจาก `dayTime % 24000`; เวลาจริงใช้เวลาของเครื่องเซิร์ฟเวอร์ (timezone ของ JVM)
- **ไม่แสดงพิกัด/spawn ใด ๆ**

**`/m`** — ยอดเงินของบัญชีที่ผูกไว้

- อ่านชื่อในเกมจาก `discordPlayerLinks` แล้วดึงยอดจาก `EconomyManager`; ตอบ ephemeral
- ยังไม่ผูกบัญชี → แจ้งให้แอดมินเพิ่มใน `discordPlayerLinks`
- (ในเกมใช้ `/bal` สําหรับดูยอดของตัวเอง และ `/m <ชื่อ>` ดูของคนอื่น)

**`/help [command]`** — คู่มือคําสั่งทั้งหมด

- ไม่ใส่อะไร → embed สองส่วน: **คําสั่งใน Discord** และ **คําสั่งในเกม** (ดึงรายการในเกมจาก `HelpGui.describe` อัตโนมัติ)
- ใส่ชื่อคําสั่ง → การ์ดรายละเอียด: รูปแบบ, คําอธิบาย, ค่าใช้จ่าย, คูลดาวน์, ตัวอย่าง, ที่เกี่ยวข้อง
- ใช้ได้ทั้งชื่อคําสั่ง Discord (`sb`, `time`, `m`, `skin`, `help`) และคําสั่งในเกม

### 5.5.1 `/skin url` — เปลี่ยนสกินผ่าน Discord

**คําสั่ง**
| คําสั่ง | option | ทําอะไร |
| :-- | :-- | :-- |
| `/skin url` | `url` (required, string), `model` (choice: `steve`/`alex`, ไม่บังคับ) | ดาวน์โหลด PNG จาก URL แล้วเปลี่ยนสกินของชื่อที่ผูกไว้ |
| `/skin whoami` | — | ดูว่าบัญชีนี้ผูกกับชื่ออะไร (อ่านจาก config) |

> การผูกบัญชีทําที่ `discordPlayerLinks` ใน config เท่านั้น (ดู 3.4) — ไม่มีคําสั่ง `/skin link`

**ขั้นตอนทํางาน (ห้ามบล็อก server tick)**
1. ตรวจสิทธิ์: guild ที่อนุญาต, role (ถ้าตั้ง), และ **Discord ID นี้อยู่ใน `discordPlayerLinks`**
2. ตอบ **deferred** (type 5) ทันที เพราะต้องดาวน์โหลดจากอินเทอร์เน็ต
3. ดาวน์โหลดแบบ async (thread แยก) พร้อมเพดานเวลา 5 วิ connect / 10 วิ read
4. ตรวจไฟล์: PNG signature, ขนาด ≤ 23 KB (เพดานเดิมของ `SkinRestorerService`), ขนาดภาพ 64×64 หรือ 64×32
5. กลับมาบน **server thread**:
   - ผู้เล่นออนไลน์ → บันทึก `config/timesmp/skins/<name>.png` + อัปเดต `GameProfile` + broadcast packet (ใช้ `updatePlayerSkinLive`)
   - ผู้เล่นออฟไลน์ → บันทึกไฟล์เท่านั้น แล้วแจ้งว่า "จะมีผลตอนล็อกอินครั้งถัดไป"
6. แก้ข้อความ deferred: สําเร็จ (พร้อมชื่อ/รุ่นแขน) หรือ error ที่อ่านเข้าใจได้

**ใช้ของเดิมให้มากที่สุด**
- `SkinRestorerService.downloadAndSetSkinFromUrl(player, url, slim)` — ใช้ได้เมื่อผู้เล่นออนไลน์
- `SkinRestorerService.downloadAndSaveSkinForUser(name, url, slim)` — ใช้ได้เมื่อออฟไลน์
- **ปรับเล็กน้อย:** แยกขั้น "ดาวน์โหลด+ตรวจ" ออกจาก "บันทึก+อัปเดตโปรไฟล์" เพื่อไม่ให้ network I/O อยู่ใน server thread และเพิ่มตรวจขนาดภาพ/รีไดเรกต์

**ความปลอดภัยของ URL (สําคัญ)**
- รับเฉพาะ `https://` (ปฏิเสธ `http`, `file`, `ftp`, `data:`)
- ปฏิเสธ host ที่ชี้ไป private/loopback/link-local (กัน SSRF ไปโดน `127.0.0.1:8010` หรือเครื่องใน LAN)
- จํากัด redirect ≤ 3 ครั้ง และตรวจปลายทางใหม่ทุกครั้ง
- ไม่ส่ง cookie/auth ใด ๆ; ตั้ง `User-Agent` ของเซิร์ฟเวอร์
- ตรวจ `Content-Type` (ถ้ามี) ว่าเป็น `image/png`
- cooldown ต่อคน (`discordSkinCooldownSeconds`, เสนอ 30 วิ) + audit log ทุกครั้ง (ไม่เก็บ token)

---

### 5.6 การเชื่อมต่อและความทนทาน

- thread แยกชื่อ `timesmp-discord` (daemon) — ห้ามทํางานหนักบน server thread
- heartbeat ตาม `heartbeat_interval` พร้อม jitter; ถ้าไม่ได้ ACK 2 ครั้ง → reconnect
- reconnect แบบ exponential backoff 1s → 60s, รองรับ `RESUME` ด้วย `session_id` + `seq`
- close code:
  - `4004` token ผิด → ปิดระบบ + log ครั้งเดียว (ไม่วน retry)
  - `4014` intent ไม่ได้รับอนุญาต → log แนะนําให้เปิด `MESSAGE_CONTENT`
- token เก็บใน config เท่านั้น; **ห้าม log** และห้ามส่งออกทาง API เว็บ
- สถานะบอต (connected / guild / last error) แสดงบนหน้าเว็บแบบ read-only (ถ้าเพิ่มใน P13)

### 5.7 Config ที่จะเพิ่ม

| Key | ค่าเริ่มต้น | ความหมาย |
| :-- | :-- | :-- |
| `discordEnabled` | `false` | เปิด/ปิดทั้งระบบ |
| `discordBotToken` | `""` | token (ว่าง = ปิด) |
| `discordGuildId` | `""` | guild ที่อนุญาต |
| `discordChatChannelId` | `""` | ห้องแชทสองทาง |
| `discordCommandChannelIds` | `""` | ห้องที่อนุญาตให้ใช้ slash (ว่าง = ทุกห้องใน guild) |
| `discordBridgeGameToDiscord` | `true` | เกม → Discord |
| `discordBridgeDiscordToGame` | `true` | Discord → เกม (ต้องมี MESSAGE_CONTENT) |
| `discordMessageMaxLength` | `256` | ความยาวสูงสุดข้อความจาก Discord |
| `discordQueueCapacity` | `200` | คิวส่งออกก่อนตัดของเก่า |
| `discordStatusOnWeb` | `true` | แสดงสถานะบอตบนหน้าเว็บ |
| `discordSkinEnabled` | `true` | เปิดคําสั่ง `/skin` (ต้องมี `discordEnabled`) |
| `discordPlayerLinks` | `""` | ผูก Discord ↔ ชื่อในเกม รูปแบบ `discordId=ชื่อ, discordId=ชื่อ` (ว่าง = ไม่มีใครใช้ `/skin` ได้) |
| `discordSkinRoleIds` | `""` | role ที่ใช้ `/skin` ได้ (ว่าง = สมาชิก guild ทุกคน) |
| `discordSkinCooldownSeconds` | `30` | เว้นระยะขั้นต่ําต่อคน |
| `discordSkinMaxBytes` | `23552` | ขนาด PNG สูงสุด (เท่าเพดาน packet เดิม) |
| `discordSkinAllowedHosts` | `""` | allowlist host (ว่าง = host สาธารณะใดก็ได้ที่ผ่านการตรวจ IP) |

> ค่าเริ่มต้น **ปิดทั้งหมด** — ต้องตั้ง token + guild + channel ก่อนใช้งาน

### 5.8 สิทธิ์ที่ bot ต้องมี (ตอน invite)

- Scopes: `bot`, `applications.commands`
- Permissions: `View Channel`, `Send Messages`, `Embed Links`, `Read Message History`
- ไม่ต้องใช้ `Administrator`

---

## 6) ไฟล์ที่จะแก้/เพิ่ม

**แก้**
- `ScoreboardGui.java` — เพิ่ม `PAGE_WALKED`, `PAGE_SALES`, อ่านสถิติเดิน, ใช้จํานวนชิ้นที่ขายต่อผู้เล่น, lore/ข้อความ/ปุ่ม, 4 แท็บ
- `HelpGui.java` — จัดหน้า `/help` ใหม่ (4 โซน), เพิ่มปุ่ม `/sb`/`/worlds`/`/skin`, ปุ่มแอดมิน, ค่าใช้จ่าย/คูลดาวน์, รองรับ `/help <command>`
- `ClaimCommands.java` — เพิ่ม argument `command` ให้ `/help`
- `ClaimCommands.java` — `/sb walked|walk|distance`, `/sb sales|sell`; ส่ง `SalesTracker` เข้า scoreboard
- `SalesTracker.java` — `playerTotals()`, โหลด/บันทึก `sales-totals.json`, อัปเดตใน `record()`, rebuild จาก `sales.jsonl`
- `ClaimMapConfig.java` — คีย์ `discord*` + parse `discordPlayerLinks` เป็น map (ตรวจชื่อซ้ำ/ID ซ้ำ)
- `SkinRestorerService.java` — แยก `downloadSkin(url)` (async/validate) ออกจาก `applySkinBytes(...)` (server thread), เพิ่มตรวจขนาดภาพ 64×64/64×32
- `ClaimMap.java` — สร้าง/เริ่ม/หยุด `DiscordBridge`, ผูก `SalesTracker` เข้า scoreboard/commands, ส่ง map จาก `discordPlayerLinks` ให้ bridge
- `src/main/resources/web/status.html` — (P14) การ์ดสถานะ Discord แบบอ่านอย่างเดียว

**เพิ่ม**
- `DiscordBridge.java` — lifecycle, คิวส่งออก, แปลงข้อความสองทาง, เรียก scoreboard/time บน server thread
- `DiscordGateway.java` — WebSocket Gateway (hello/heartbeat/identify/resume/reconnect)
- `DiscordRest.java` — REST call (send message, register commands, respond interaction)
- `DiscordCommands.java` — สร้าง payload `/sb`, `/time`, `/skin` + parse interaction
- `SkinUrlGuard.java` — ตรวจ URL (https, host สาธารณะ, redirect, content-type, ขนาด/dimensions)
- `docs/PLAN_SCOREBOARD_DISCORD.md` — ไฟล์นี้

---

## 7) แผนลงมือเป็นเฟส

| เฟส | งาน | ผลลัพธ์ตรวจได้ |
| :-- | :-- | :-- |
| **P10** ✅ | `sales-totals.json` + `playerTotals()` + หน้า `walked`/`sales` ใน `/sb` (GUI + ข้อความ) — **ทำแล้ว/ดีพลอยแล้ว 2026-12-02** | `/sb walked` และ `/sb sales` แสดงอันดับถูกต้อง รวมผู้เล่นออฟไลน์ |
| **P11** ✅ | Discord core: config, REST, Gateway, เกม→Discord, Discord→เกม, reconnect/backoff — **ทำแล้ว/ดีพลอยแล้ว 2026-12-02** (รอ token เพื่อทดสอบ live) | พิมพ์สองทางได้, บอทหลุดแล้วกลับมาเอง, TPS ไม่กระเทือน |
| **P12** ✅ | Slash `/sb` + `/time` + ลงทะเบียน command + สิทธิ์ห้อง — **ทำแล้ว/ดีพลอยแล้ว 2026-12-02** | ใช้คําสั่งใน Discord ได้ผลลัพธ์ถูกต้องและไม่เกิน 3 วิ |
| **P13** ✅ | `/skin url` + ผูกบัญชีผ่าน `discordPlayerLinks` (config) + ตรวจ URL/ขนาด + audit — **ทำแล้ว/ดีพลอยแล้ว 2026-12-02** | เปลี่ยนสกินได้ทั้งผู้เล่นออนไลน์/ออฟไลน์; คนอื่นเปลี่ยนสกินเราไม่ได้ |
| **P14** ✅ | สถานะบอตบนเว็บ + glossary + rate-limit test + เอกสาร + deploy — **ทำแล้ว/ดีพลอยแล้ว 2026-12-02** | หน้าเว็บเห็นสถานะ bot, ทดสอบครบ |
| **P15** ✅ | ปรับ `/help` ใหม่ (4 โซน + `/help <command>` + ปุ่มแอดมิน) — **ทำแล้ว/ดีพลอยแล้ว 2026-12-02** | ทุกคําสั่งถูกอธิบาย ราคา/คูลดาวน์ตรง config; ไม่มีพิกัด |

> P10 และ P15 ทําได้ทันทีหลัง P1 หรือจะทําคู่กับ P2–P9 ก็ได้ (ไม่ขึ้นต่อกัน)
> ทุกเฟสต้อง **รีสตาร์ทเซิร์ฟเวอร์** เพราะโค้ดอยู่ใน jar

---

## 8) แผนทดสอบ

1. **เดิน**: ผู้เล่นเดิน 100 บล็อก → `/sb walked` เพิ่ม ~100; ผู้เล่นออฟไลน์อ่านจากไฟล์ stats ได้; ค่าแสดงเป็นบล็อก/กม. ถูกต้อง
2. **จํานวนการขาย**: ขายของ 3 ครั้ง → `sales-totals.json` เพิ่ม `items` ตรง; หน้า `sales` เรียงตาม **จํานวนชิ้น** ไม่ใช่เงิน; รีสตาร์ทแล้วยอดยังอยู่; ลบไฟล์แล้ว rebuild ตรงกับ `sales.jsonl`
3. **Discord เกม→Discord**: ข้อความปกติขึ้นใน Discord ภายใน 2 วิ; ข้อความที่มี `@everyone` **ไม่ ping**; ข้อความยาวถูกตัด
4. **Discord→เกม**: ข้อความในห้องที่กําหนดขึ้นในเกม; บอทอื่น/เว็บฮุคไม่ถูกส่งต่อ; สแปม 30 ข้อความ → เกมไม่กระตุก/TPS 20
5. **`/sb`**: ทั้ง 4 หน้าให้ผลตรงกับในเกม; `hidden:true` เห็นคนเดียว; หน้า `sales` ตรงกับยอดในไฟล์
6. **`/time`**: เวลาในเกมตรงกับ `/time query daytime`; ทุกโลกแสดง**ทั้งเวลาในเกมและเวลาจริง**; ไม่มีพิกัดใน embed
7. **ทนทาน**: ตัดเน็ต 30 วิ → บอท reconnect; token ผิด → ปิดระบบ + log ครั้งเดียว; ไม่มี intent → ข้อความแนะนํา
8. **ความปลอดภัยทั่วไป**: token ไม่โผล่ใน log/หน้าเว็บ/ไฟล์ที่ commit; slash ใช้ได้เฉพาะ guild/ห้องที่อนุญาต; ไม่มีพิกัดในทุก output
9. **`/skin url` (ออนไลน์)**: ใส่ลิงก์ PNG 64×64 → สกินเปลี่ยนทันทีโดยไม่ต้องรีล็อกอิน; ผู้เล่นอื่นเห็นสกินใหม่
10. **`/skin url` (ออฟไลน์)**: เปลี่ยนสกินตอนเป้าหมายออฟไลน์ → ไฟล์ถูกบันทึก และมีผลตอนล็อกอินครั้งถัดไป
11. **ลิงก์บัญชี (config)**: ใส่ `discordPlayerLinks` แล้ว `/timesmp reload` → `/skin whoami` แสดงชื่อถูก; Discord ID ที่ไม่อยู่ใน config ใช้ `/skin url` ไม่ได้; ชื่อที่พิมพ์ผิด/ซ้ำถูก log WARN และไม่ผูก
12. **กัน SSRF/ไฟล์เสีย**: `http://`, `file://`, `127.0.0.1`, IP ใน LAN, ไฟล์ > 23 KB, PNG ปลอม/ขนาดผิด → ถูกปฏิเสธพร้อมข้อความ; ไม่มี request ออกไปยัง host ภายใน
13. **`/sb` ครบ 4 หน้า (ในเกม)**: กดแท็บทั้ง 4 หน้าสลับได้, ลําดับถูก, แบ่งหน้า 36 คนยังทํางาน, console `/sb walked` พิมพ์ข้อความได้
14. **`/help`**: เปิดแล้วเห็นครบทุกโซน; ปุ่ม `/sb` เปิดกระดานได้; `/help <command>` แสดงรายละเอียดถูก; ผู้เล่นทั่วไปไม่เห็นปุ่มแอดมิน; ราคาที่แสดงตรงกับ config

---

## 9) ความเสี่ยง / เรื่องที่ต้องยืนยัน

**ความเสี่ยง**
- Gateway เขียนเองต้องดูแล reconnect/heartbeat ให้ดี — ถ้าพลาดอาจต้องรีสตาร์ทบอต; แผนสํารองคือเปลี่ยนไปใช้ JDA
- `MESSAGE_CONTENT` เป็น privileged intent — ต้องเปิดใน Developer Portal และอาจต้องยืนยันบอทถ้าใช้งานกว้าง
- Discord rate limit (5 ข้อความ/5 วิ/ห้อง) — ต้องมีคิวและตัดของเก่า ไม่ให้แชทเกมค้าง
- ข้อความแชทอาจมีพิกัดที่ผู้เล่นพิมพ์เอง — เป็นการสื่อสารของผู้เล่น ไม่ใช่หน้าเว็บ; slash output ไม่มีพิกัด
- RAM: bot แบบ raw ใช้ < 50 MB; ถ้าใช้ JDA อาจ +100–200 MB (เครื่อง 8 GB ต้องเฝ้า)
- **SSRF**: `/skin url` ให้ Discord user สั่งเซิร์ฟเวอร์โหลด URL — ต้องกัน private IP/redirect ทุกครั้ง (อย่าข้าม `SkinUrlGuard`)
- **สกินปลอม/ไฟล์เสีย**: ต้องตรวจ PNG + ขนาดภาพ + เพดาน 23 KB ก่อนเขียนทับไฟล์เดิม (เก็บไฟล์เก่าสํารอง `.bak` 1 ชุด)
- **config ผูกผิด**: ถ้าใส่ Discord ID/ชื่อผิด `/skin` จะใช้ไม่ได้ — ตรวจตอนโหลดและ log WARN ชื่อที่หาไม่เจอ; `/skin whoami` ช่วยตรวจ; เก็บ audit ทุกครั้ง
- สกินที่ตั้งจาก URL จะค้างถาวรจนกว่าจะเปลี่ยนใหม่ — **ไม่มี `/skin reset`** (ผู้ใช้ยืนยันเอาออก) ต้องบอกผู้ใช้ให้ชัด

**เรื่องที่ต้องยืนยัน**
1. ✅ **ยืนยันแล้ว**: "จํานวนการเดิน" = **`walk + sprint + crouch` รวมกัน** (บนบก) — ไม่นับว่ายน้ํา/บิน/เรือ/ม้า
2. ✅ **ยืนยันแล้ว**: "จํานวนการขาย" = นับ **จํานวนชิ้นรวม** ที่ขายได้ (ไม่นับเงิน) — เงินใช้แสดงประกอบเท่านั้น
3. ✅ **ยืนยันแล้ว**: token/guild/channel ตั้งใน **config** (`discordBotToken`, `discordGuildId`, `discordChatChannelId`)
4. ✅ **ยืนยันแล้ว**: บอทออนไลน์**เฉพาะตอนเซิร์ฟเวอร์เปิด** (ฝังในม็อด — เปิด/ปิดตามเซิร์ฟเวอร์)
5. ✅ **ยืนยันแล้ว**: ส่งขึ้น Discord **เฉพาะแชทผู้เล่น** — ไม่ส่งข้อความระบบ/ประกาศ/คําสั่ง
6. ✅ **ยืนยันแล้ว**: `/time` แสดง **ทั้งเวลาในเกมและเวลาจริง** ทุกโลก
7. ✅ **ยืนยันแล้ว**: ผูกบัญชีผ่าน **ไฟล์ config** (`discordPlayerLinks=discordId=ชื่อ`) — ไม่จับคู่ชื่ออัตโนมัติ

---

## 10) สรุปสถานะ
- **ลงโค้ดครบ P10–P15 แล้ว** — เหลือเปิด Discord ด้วย token/guild/channel จริงแล้วทดสอบ live
- `/sb` มี **4 หน้า** (ตาย / ของที่ขาย / เงิน / เดิน) ทั้งในเกมและ Discord
- เพิ่มจากคําสั่งผู้ใช้: สกอร์บอร์ด 4 หน้า, Discord สองทาง, `/sb`, `/time`, **`/skin url` + ผูก Discord กับชื่อในเกม**, **ปรับ `/help` ให้ละเอียด**
- สกินใช้ `SkinRestorerService` เดิม (มีดาวน์โหลด URL + อัปเดตสด + บันทึกให้ผู้ออฟไลน์อยู่แล้ว) — เพิ่มเพียงตัวเชื่อม Discord, การผูกบัญชีผ่าน config, และตัวตรวจ URL
- ✅ ยืนยันแล้ว: เดิน = `walk+sprint+crouch`, `/time` = เวลาในเกม+เวลาจริงทุกโลก, ผูกบัญชีผ่าน config, ไม่มี `/skin reset`, บอทออนไลน์เฉพาะตอนเซิร์ฟเวอร์เปิด, ส่งเฉพาะแชทผู้เล่น
- ประวัติการซื้อ (ฝั่งผู้ซื้อ) อยู่ในแผน `docs/PLAN_SALES_WAREHOUSE_WEB.md` หัวข้อ 4.7 + P16
- ลําดับที่แนะนํา: P10 (สกอร์บอร์ด 4 หน้า) → P11 (bridge) → P12 (slash) → P13 (skin) → P14 (สถานะเว็บ/เอกสาร) → P15 (`/help`)