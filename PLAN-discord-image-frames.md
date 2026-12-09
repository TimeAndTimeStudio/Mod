# แผนงาน: ระบบอัปโหลดรูปจาก Discord → วางแสดงในเกม (รองรับทั้ง Vanilla Map Art และ Client Mod HD)

> **สถานะ:** ร่างแผนเพื่อทบทวนและอนุมัติ (ยังไม่เริ่มแก้โค้ด)
> **Repo เป้าหมาย:** `TimeAndTimeStudio/Mod` (ใช้โครงสร้าง `splitEnvironmentSourceSets()` ที่มีทั้ง `src/main` ฝั่งเซิร์ฟเวอร์ และ `src/client` ฝั่งไคลเอนต์อยู่ใน repo เดียวกัน)

---

## 1. ภาพรวมการทำงาน (End-to-End Flow)

```mermaid
flowchart LR
    U["ผู้เล่นส่งรูปในช่อง Discord<br/>(discordImageChannelId)"] --> BOT["DiscordBridge<br/>(ตรวจสิทธิ์, ขนาด, ลิงก์บัญชี)"]
    BOT --> PROC["ImageService (Server)<br/>เก็บไฟล์ต้นฉบับ + แปลง Map Art"]
    PROC --> DB["config/timesmp/images/<br/>&lt;id&gt;.png + index.json"]
    DB --> VAN["ผู้เล่น Vanilla Client<br/>รับแผนที่ /img → วางบน Item Frame"]
    DB --> CLI["ผู้เล่น Client Mod (src/client)<br/>โหลดภาพ HD จาก /api/images/&lt;id&gt;.png<br/>เรนเดอร์คมชัดทับกรอบรูป"]
```

### ทำไมต้องออกแบบแบบ Hybrid (Map Art + Client Mod HD)?
| ผู้เล่น | สิ่งที่มองเห็นในเกม | ข้อดี |
|---|---|---|
| **ผู้เล่น Vanilla (ไม่ลงม็อด)** | เห็นเป็น **Map Art** (`128×128` ต่อ 1 ช่อง, ต่อได้สูงสุด `4×4` หรือ `6×6` ช่อง) วางบน Item Frame / Glow Item Frame | ไม่บังคับลงม็อด ทุกคนเห็นรูปได้ 100% |
| **ผู้เล่นที่ลง Client Mod (`timesmp`)** | เห็นเป็น **รูปภาพ HD คมชัดเต็มความละเอียด** (รองรับ PNG พื้นหลังโปร่งใส, อัตราส่วน 16:9 / 1:1 / 4:3) | ภาพคมชัดระดับ HD ไม่มีสีเพี้ยนจาก palette แผนที่ |

---

## 2. ขั้นตอนการใช้งานฝั่งผู้เล่น

1. **อัปโหลดรูปในช่อง Discord แยกเฉพาะ (`discordImageChannelId`):**
   - ผู้เล่นที่เชื่อมบัญชี Discord ↔ Minecraft แล้ว ส่งรูปภาพ (`PNG` / `JPG` / `WebP`) ลงในช่องนั้น
   - *(เลือกขนาดได้ผ่านข้อความแคปชัน)* เช่น พิมพ์ `2x2` หรือ `3x2` (ถ้าไม่พิมพ์ = ค่าเริ่มต้น `1x1`)
   - บอทตรวจสอบไฟล์ (ขนาดไม่เกิน `5 MB`, แปลงเป็น `PNG` อัตโนมัติ, กันไฟล์เสีย/ปลอม) → ตอบกลับด้วยรหัสรูป เช่น `✅ อัปโหลดสำเร็จ! รหัสรูป: #img_0042 (ขนาด 2×2) — พิมพ์ /img get 42 ในเกมเพื่อรับ`
2. **รับรูปและวางในเกม:**
   - พิมพ์ `/img` (เปิด GUI ดูแกลเลอรีรูปของตัวเอง) หรือ `/img get <id>`
   - **โหมด Map Art (Vanilla):** ได้รับไอเท็มแผนที่เรียงแผ่น (`1/4`, `2/4`, `3/4`, `4/4`) เอาไปแปะบน Item Frame / Glow Item Frame (หรือกดคลิกขวาบนกำแพงเพื่อวาง Item Frame + แผนที่ทั้งชุดให้อัตโนมัติ!)
   - **โหมด Client Mod HD:** กรอบรูป/Display จะติด tag `timesmp:image_id` → Client Mod เห็น tag นี้จะดึงรูป HD จาก `http://<server>:8010/api/images/<id>.png` มาแคชในเครื่องแล้วเรนเดอร์ทับให้คมชัดทันที
3. **การจัดการ/ลบ:**
   - `/img list` — ดูรูปที่อัปโหลดไว้
   - `/img delete <id>` — ลบรูปของตัวเอง (OP ลบของใครก็ได้)
   - จำกัดโควตาต่อผู้เล่น (เช่น สูงสุด `20` รูป/คน, Cooldown อัปโหลด `30` วินาที) กันสแปมดิสก์

---

## 3. โครงสร้างระบบฝั่ง Server (`src/main` ใน repo `Mod`)

| ไฟล์ใหม่ | หน้าที่ |
|---|---|
| `image/ImageStore.java` | เก็บไฟล์ต้นฉบับ `config/timesmp/images/<id>.png` + metadata `index.json` (id, ownerUuid, ownerName, width, height, tilesW, tilesH, sha256, createdAt) |
| `image/MapArtConverter.java` | แปลง `BufferedImage` → ตัดเป็นแผ่น `128×128` (`tilesW × tilesH`) + Floyd-Steinberg dithering เทียบกับ Minecraft Map Color Palette → สร้าง `MapItemSavedData` ลงโลก |
| `image/ImageCommands.java` | คำสั่ง `/img`, `/img get <id>`, `/img list`, `/img delete <id>` และ GUI เลือกรูป |
| `image/ImageNet.java` | Fabric Networking `CustomPayload` (`timesmp:image_sync`) ส่ง `imageId`, `sha256`, `url`, `tilesW`, `tilesH` ให้ Client Mod |

### การเชื่อมต่อกับระบบเดิม
- **`ClaimMapConfig.java`:** เพิ่ม `discordImageChannelId`, `imageMaxBytes` (5 MB), `imageMaxPerPlayer` (20), `imageMaxTiles` (6×6), `imageUploadCooldownSeconds` (30)
- **`DiscordBridge.java`:** ใน `onMessageCreate` — ถ้า `channel_id == discordImageChannelId` และมี attachment รูปภาพ → ดาวน์โหลดแบบ async (ใช้ `SkinUrlGuard` pattern) → ส่งเข้า `ImageStore` → ตอบกลับ ID รูปใน Discord
- **`StatusHttpServer.java`:** เพิ่ม public read-only endpoint `GET /api/images/<id>.png` (Cache-Control + ETag) เพื่อให้ทั้ง Client Mod และหน้าเว็บ Dashboard ดึงรูปได้โดยไม่ต้องส่งไบต์ใหญ่ๆ ผ่าน Minecraft Netty packet (ป้องกันเซิร์ฟแลค!)

---

## 4. โครงสร้างระบบฝั่ง Client Mod (`src/client` ใน repo `Mod`)

ใน `build.gradle` ของ repo `Mod` มี `splitEnvironmentSourceSets()` อยู่แล้ว สามารถสร้างฝั่ง Client ใน `src/client/java/studio/timeandtime/claimmap/client/` และ build แยกหรือรวมใน jar เดียวกันได้เลย:

| ไฟล์ใหม่ (`src/client`) | หน้าที่ |
|---|---|
| `client/TimeSmpClient.java` | ClientModInitializer: ลงทะเบียนรับ `ImageNet.ImageSyncPayload` |
| `client/ClientImageCache.java` | ดาวน์โหลดรูปจาก `GET /api/images/<id>.png` แบบ async (จำกัดขนาด/timeout) + แปลงเป็น `NativeImageBackedTexture` และแคชใน memory + disk (`.minecraft/timesmp-image-cache/`) ด้วย `sha256` |
| `client/ImageFrameRendererMixin.java` | Mixin บน `ItemFrameRenderer` — ถ้า Item Frame มีแผนที่ที่ติด tag `timesmp_image_id` และโหลด texture HD เสร็จแล้ว ให้วาด quad รูป HD ทับแทน Map Art (ระหว่างรอโหลดให้แสดง Map Art ไปก่อน ไม่กระพริบ) |

---

## 5. ความปลอดภัย & ประสิทธิภาพ (สำหรับ i5-3470 + RAM 7.6 GB)

- **ไม่ส่งไฟล์รูปผ่าน Minecraft Packet:** Client Mod โหลดรูปผ่าน HTTP `:8010` โดยตรง → ไม่กินแบนด์วิดท์ Netty ของเซิร์ฟเวอร์เกม ไม่ทำให้ผู้เล่นคนอื่นปิงขึ้น
- **ประมวลผลรูปนอก Server Thread:** `MapArtConverter` (resize + dithering) รันบน background thread (`ExecutorService`) แล้วค่อยสร้าง `MapItemSavedData` บน Server Thread → **MSPT ไม่กระตุก**
- **ความปลอดภัยไฟล์:** ตรวจ Magic Bytes (`PNG`/`JPEG`/`WebP`), จำกัดความละเอียดสูงสุด (เช่น resize ลงไม่เกิน `1024×1024` ก่อนเก็บ), จำกัดจำนวนรูปต่อคนและขนาดไฟล์

---

## 6. ลำดับการพัฒนา (Phased Rollout)

1. **Phase 1 — Server + Discord Upload + Vanilla Map Art:**
   - ทำ `ImageStore`, `MapArtConverter`, `DiscordBridge` (รับรูปจากช่องใหม่), `/img` commands & GUI, `/api/images/<id>.png`
   - *จบ Phase 1 ผู้เล่นทุกคน (ไม่ต้องลงม็อด) อัปโหลดรูปจาก Discord แล้ววางในเกมได้เลยทันที!*
2. **Phase 2 — Client Mod HD Renderer (`src/client`):**
   - ทำ `TimeSmpClient`, `ClientImageCache`, `ImageFrameRendererMixin` + สร้าง release asset `timesmp-client.jar` ให้ผู้เล่นที่อยากเห็นภาพระดับ HD โหลดไปลง

---

## 7. ข้อกำหนดเพิ่มเติมที่ยืนยันแล้ว (ราคา, ความเป็นส่วนตัว, และ `TML-Android`)

### 7.1 ราคาและความเป็นส่วนตัวของรูป (Server + Discord)
1. **คิดเงินต่อรูป `10,000` เหรียญ (`imagePricePerImage = 10000`):**
   - หักเงินจากบัญชีผู้เล่นผ่าน `EconomyManager` ตอนสร้าง/รับรูปในเกม (ถ้ายอดเงินไม่พอจะไม่ออกรูปให้)
2. **แยกสิทธิ์ตามบัญชีที่ลิงก์ไว้ (`discordPlayerLinks`) — ห้ามเอารูปคนอื่นมาใช้:**
   - ทุกรูปผูก `ownerUuid` จากบัญชีที่ลิงก์ไว้เท่านั้น
   - ใน `/img` (GUI) และ `/img get <id>` / `/img delete <id>` ตรวจ `image.ownerUuid.equals(player.getUUID())` เสมอ — ผู้เล่นอื่นมองไม่เห็นและดึงรูปคนอื่นไม่ได้ 100%
3. **ตอนอัปโหลดบน Discord ให้เห็นแค่ของตัวเอง (Private Upload):**
   - ใช้ **Discord Slash Command `/uploadimage`** (รับไฟล์รูปผ่าน Option `ATTACHMENT` + ตัวเลือกขนาด `1x1..6x6`) และตอบกลับแบบ **Ephemeral (`flags: 64`)** → **มีแค่เจ้าตัวคนเดียวที่เห็นข้อความและรหัสรูป** คนอื่นในห้องไม่เห็นรูปเลยแม้แต่เสี้ยววินาที
   - *(สำรอง)* ถ้ามีคนเผลอส่งรูปในห้องแชทตรงๆ บอทจะลบข้อความทันที

### 7.2 แผนงานฝั่ง `TimeAndTimeStudio/TML-Android` (Clone → แก้ → Push ขึ้น GitHub CI เท่านั้น, **ห้าม Build บนเครื่องนี้**)
1. **รองรับระบบรูปภาพใน `TML-Android`:**
   - ฝัง/รวม Client Mod (`timesmp-client`) สำหรับเรนเดอร์รูปภาพ HD ลงในชุดม็อดของ `TML-Android` เพื่อให้ผู้เล่นบนมือถือเห็นภาพ HD คมชัดเหมือนบน PC
2. **เอาคีย์บอร์ดจำลอง (Gamepad Virtual Keyboard Overlay) ออก:**
   - ลบ/ปิดคอมโพเนนต์คีย์บอร์ดจำลองแบบในภาพ (แผงปุ่ม `1..0`, `q..p`, `Shift`, `&123`, `Space`, `Delete`, `Done` ที่มีแถบล่าง `A Type  X Delete  Y Space  LT Shift  RB Symbols  Menu Done  B Close`) ออกจาก `TML-Android` ให้ใช้คีย์บอร์ดระบบของ Android (IME) แทนตามปกติ
   - **เงื่อนไขการทำ:** Clone `TimeAndTimeStudio/TML-Android` → แก้โค้ด → Commit & Push ขึ้น GitHub เพื่อให้ GitHub Actions เป็นคน build APK (**ไม่รัน Android/Gradle build บนเครื่องเซิร์ฟเวอร์นี้**)

---

## 8. คำถามก่อนเริ่มลงมือทำ

1. **Channel ID ช่อง Discord สำหรับอัปโหลดรูป** (ถ้าใช้ Slash Command `/uploadimage` จะจำกัดให้ใช้ได้เฉพาะห้องไหน หรือใช้ได้ทุกห้องคำสั่งครับ)?
2. **จำกัดขนาดสูงสุดกี่ช่องต่อ 1 รูป** (เช่น สูงสุด `4×4` หรือ `6×6` ช่อง) และ **โควตากี่รูปต่อคน** (เช่น `20` รูป)?
3. พร้อมให้เริ่มลงมือทำ **Phase 1 (Server + Discord `/uploadimage` + Vanilla Map Art ราคา 10k)** และ **ลบคีย์บอร์ดจำลองใน `TML-Android`** เมื่อไหร่บอกได้เลยครับ!
