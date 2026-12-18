# เทียบระบบสองแบรนด์ (main / timesmp-openworld)

เอกสารนี้คือที่เก็บ **การเทียบแบบละเอียด** ระหว่างสองแบรนด์ — ตัวเลขที่วัดจากโค้ดจริง, ไฟล์ที่ต่างกัน, config ที่ต่างกัน, และคำสั่งที่ต่างกัน

- ตารางสรุประบบแบบสั้น (แถวละระบบ) อยู่ที่ [`SYSTEMS.md`](SYSTEMS.md)
- เอกสารนี้ตอบคำถามว่า "ต่างกันตรงไหน มากแค่ไหน และอ้างคลาส/ไฟล์ไหน"

ทุกตัวเลขในไฟล์นี้วัดสดด้วยคำสั่งในหัวข้อ [วิธีวัดซ้ำ](#วิธีวัดซ้ำ) — ไม่ใช่ค่าที่จำมา

---

## 1. ขนาดของแต่ละแบรนด์

| | main | openworld | ต่าง |
|---|---:|---:|---:|
| ไฟล์ Java (`src/main`) | 176 | 143 | −33 |
| ไฟล์เทสต์ (`src/test`) | 75 | 59 | −16 |
| ไฟล์ Mixin | 32 | 27 | −5 |
| คำสั่งระดับบนสุด (top-level) | 29 | 24 | −5 |
| `literal` ที่ไม่ซ้ำทั้งหมด | 92 | 75 | −17 |
| เทสต์ที่รันได้ | 394 | 335 | −59 |

ผลรันจริงล่าสุด: main **394 / 0**, openworld **335 / 0**

```bash
# วิธีวัดขนาด
git ls-tree -r --name-only main | grep -c '^src/main/java/.*\.java$'
git ls-tree -r --name-only main | grep -c '^src/test/java/.*\.java$'
git ls-tree -r --name-only main | grep -c 'src/main/java/studio/timeandtime/claimmap/mixin/.*\.java$'
```

---

## 2. คำสั่งที่ต่างกัน

### ระดับบนสุด (29 vs 24)

**มีเฉพาะ main** (6):

| คำสั่ง | ทำอะไร |
|---|---|
| `claim` | ระบบเขตที่ดินทั้งหมด |
| `map` | แผนที่เขต 500×500 |
| `duel` | ดูเอลตัวต่อตัว (`duel/`) |
| `pl` | ย่อของ `duel` |
| `img` | แปลงรูปเป็นแผนที่ (`image/`) |
| `wo` | ตัวเลือกโลกผ่าน GUI (`world/WorldManager`) |

**มีเฉพาะ openworld** (1):

| คำสั่ง | ทำอะไร |
|---|---|
| `queue` | คิวเข้าคิวเมื่อคนเต็ม (`LoginQueue`) |

`wo` อยู่ใน main เท่านั้น — openworld ไม่มีตัวเลือกโลก แต่ยังมี `/main` `/lobby` จาก `world/WorldManager`

### literal ที่มีเฉพาะ main

```
add at cell claim here map remove tf tp transfer
```

ทั้งหมดมาจากกลุ่ม `/claim ...` (ยกเว้น `map` ที่เป็นคำสั่งบนสุด) — ยืนยันได้ว่าการถอดระบบที่ดินออกจาก openworld ถอดครบทุก subcommand ไม่ใช่แค่ซ่อน

---

## 3. ไฟล์ Mixin ที่ต่างกัน

### มีเฉพาะ main (7 ไฟล์)

| ไฟล์ | ทำอะไร |
|---|---|
| `mixin/PortalGateMixin` | ล็อกพอร์ทัลตามโลก |
| `mixin/NetherPortalBlockMixin` | บังคับจุดหมายของประตู Nether |
| `mixin/NetherPortalBlockInvoker` | เปิด `NetherPortalBlock` ให้ mixin ข้างบนเรียกได้ |
| `mixin/EndPortalBlockMixin` | บังคับ End portal ในโลกหลัก |
| `mixin/ServerExplosionMixin` | ระเบิดไม่ทำลายบล็อกใน lobby |
| `mixin/FarmlandTrampleMixin` | กันเหยียบฟาร์มแลนด์ |
| `mixin/FlyingKickNoticeMixin` | แจ้งเตือนตอนผู้เล่นถูกเตะ (Discord) |

### มีเฉพาะ openworld (2 ไฟล์)

| ไฟล์ | ทำอะไร |
|---|---|
| `mixin/PlayerListFullRelayMixin` | เปลี่ยนการเตะเป็น `server_full` แบบส่งให้คิว |
| `mixin/SleepNoSkipMixin` | นอนแล้วไม่ข้ามคืน |

```bash
# วิธีวัด mixin diff
git ls-tree -r --name-only main | grep 'mixin' | sed 's|.*claimmap/||' | sort > /tmp/m.txt
git ls-tree -r --name-only timesmp-openworld | grep 'mixin' | sed 's|.*claimmap/||' | sort > /tmp/o.txt
comm -23 /tmp/m.txt /tmp/o.txt   # main only
comm -13 /tmp/m.txt /tmp/o.txt   # openworld only
```

ผลลัพธ์ตรงกับตาราง: main-only 7, openworld-only 2, ที่เหลือเหมือนกัน 25 ไฟล์

---

## 4. Config key ที่ต่างกัน

วัดจาก `ClaimMapConfig` ทั้งสองไฟล์ (157 vs 128 key)

**มีเฉพาะ main** (7):

| key | ระบบ |
|---|---|
| `cellSize` | ขนาดช่องเขตที่ดิน |
| `freeCellsPerPlayer` | ช่องฟรีต่อผู้เล่น |
| `maxCellsPerPlayer` | เพดานช่องต่อผู้เล่น |
| `claimRideGuard` | กันพาหนะในเขต |
| `claimRideGuardMessage` | ข้อความแจ้งพาหนะ |
| `claimRideSweepSeconds` | รอบตรวจพาหนะ |
| `zoneAnnouncements` | ประกาศเจ้าของเขต |

**คีย์ Discord ทั้งหมด (26 key) มีเฉพาะ main** — openworld ไม่มีระบบ Discord จึง retire คีย์เหล่านี้
ออกจาก `timesmp.properties` ตั้งแต่โหลด (คีย์เดิมในไฟล์ของเจ้าของจะถูกลบอัตโนมัติ):

```
discordEnabled discordBotToken discordGuildId discordChatChannelId
discordOrderChannelId discordAuctionChannelId discordAnticheatChannelId
discordCommandChannelIds discordBridgeGameToDiscord discordBridgeDiscordToGame
discordMessageMaxLength discordQueueCapacity discordStatusOnWeb discordSkinEnabled
discordPlayerLinks discordSkinRoleIds discordSkinCooldownSeconds discordSkinMaxBytes
discordSkinAllowedHosts discordWebhookChat discordWebhookNamePrefix
discordRepostAsPlayer discordChatPrivateWhenOffline discordChatCleanupSeconds
discordOfflineHideRole discordImageChannelId
```

**มีเฉพาะ openworld** (4):

| key | ระบบ |
|---|---|
| `loginQueueEnabled` | เปิดคิว |
| `loginQueueMaxPlayers` | เพดานผู้เล่นก่อนเข้าคิว |
| `loginQueueNoticeSeconds` | รอบแจ้งเตือนในคิว |
| `loginQueueWaitMinutes` | เวลารอสูงสุด |

```bash
git show main:src/main/java/studio/timeandtime/claimmap/ClaimMapConfig.java \
  | grep -oE '^\s+public (boolean|int|long|String|double) [a-zA-Z0-9_]+' | awk '{print $NF}' | sort > /tmp/c1.txt
git show timesmp-openworld:src/main/java/studio/timeandtime/claimmap/ClaimMapConfig.java \
  | grep -oE '^\s+public (boolean|int|long|String|double) [a-zA-Z0-9_]+' | awk '{print $NF}' | sort > /tmp/c2.txt
comm -23 /tmp/c1.txt /tmp/c2.txt   # main only
comm -13 /tmp/c1.txt /tmp/c2.txt   # openworld only
```

---

## 5. ระบบที่เหมือนกันทั้งสองแบรนด์

ระบบเหล่านี้ **มีโค้ดจริงทั้งสองฝั่ง** (ตรวจด้วย `git ls-tree` แล้ว) และต้องแก้พร้อมกันเสมอ

### เศรษฐกิจ

| ระบบ | คลาส | หมายเหตุ |
|---|---|---|
| เงิน/บัญชี PBKDF2 | `EconomyManager` `AuthGate` | |
| ตลาดผู้เล่น | `PlayerMarket` | |
| ล็อก 1 ชม. ก่อนยกเลิก | `marketCancelLockSeconds` | `CANCEL_TOO_EARLY` ทั้งสองฝั่ง |
| ออเดอร์ซื้อ/ขาย | `OrderBoard` | |
| รายงานรายได้บนเว็บ | `status/IncomeReport` | หน้า `/economy` `/fees` (ไม่ใช่คำสั่งในเกม) |
| ผูกบัญชี Discord | `discordPlayerLinks` ใน `ClaimMapConfig` | main เท่านั้น (openworld ไม่มี Discord — ดู §4) |

`AuctionManager` มีทั้งสองฝั่ง แต่ฝั่ง openworld ไม่มีโฉนดที่ดินให้ประมูล

### ที่อยู่อาศัย / เดินทาง

| ระบบ | คลาส | หมายเหตุ |
|---|---|---|
| บ้าน 5 ช่อง (ช่องแรกฟรี) | `HomeManager` | |
| ราคาบ้านแยกตามมิติ | `HomeManager.costsFor` | |
| วาร์ปหาผู้เล่น | `TeleportManager` | `/tpa` `/tpaccept` `/tpdeny` `/tpacancel` |
| ยกเลิกคำขอด้วยคลิกขวา | `TpaGui` + `TeleportManager.cancelTo` | |
| จุดตายล่าสุด | `ClaimMap.registerLastDeathCommand` + `LastDeathStore` | `/d` — main เท่านั้น |
| หลายโลก `/main` `/lobby` | `world/WorldManager` | |

### ของตกพื้น

ทั้งสองแบรนด์ไม่มีระบบล้างของของม็อด — ใช้ vanilla despawn 5 นาที เฉพาะของรางวัลดูเอลที่ `DuelManager.removeTaggedDrops` ลบตอนจบแมตช์

รายละเอียดอยู่ใน [`SYSTEMS.md`](SYSTEMS.md)

### การต่อสู้ / ประสิทธิภาพ / โลก

| ระบบ | คลาส |
|---|---|
| Combat tag 30 วิ | `CombatTagManager` |
| บทลงโทษตอนหนีกลางไฟต์ | `CombatKillPolicy.step` |
| รวม XP orb | `perf/ClumpOptimizer` |
| ลด view distance ตาม mspt | `perf/DynamicDistanceManager` |
| เพดานซิลเวอร์ฟิช | `perf/SilverfishSoftCap` |
| เวลาจริง/อากาศจริง | `world/RealWorldSync` |
| สำรองโลกอัตโนมัติ | `world/WorldBackupManager` |
| pregen | `world/PregenManager` |
| รีสตาร์ทตามเวลา | `AutoRestartScheduler` |
| โหลด/ปลดโหลดโลก | `worldIdleUnloadSeconds` `WorldScanner` |

### หน้าเว็บ

Dashboard ใช้ชุดเดียวกันทั้งหมด (`status/StatusHttpServer`, `StatusHistoryStore`, `ModrinthUpdater`, `ModUpdateService`, `AuditLog`, `EnergyMeter`, `PowerModel`, `HostMetrics`) ต่างกันแค่พอร์ตที่ตั้งใน config ของแต่ละเครื่อง

---

## 6. ความต่างเชิงพฤติกรรมที่ไม่ได้อยู่ในโค้ด

| เรื่อง | main | openworld |
|---|---|---|
| ไฟล์ที่ปล่อย | `timesmp.jar` (รีลีส `latest`) | `timesmp-openworld.jar` (รีลีส `openworld-latest`) |
| CI | `Build` | `Build Open World` |
| โลก `find` | มี (โหลดโดย `setup.sh`) | ไม่มี |
| จุดตายล่าสุด | `/d` รายงานพิกัด + แจ้งพิกัดในแชตตอนตาย | ไม่มี `/d` และไม่แจ้งพิกัดตอนตาย |
| คนที่ 11+ | ถูกปฏิเสธ (`server_full`) | เข้าคิว |
| นอน | ข้ามคืนแบบ vanilla | ไม่ข้าม |
| ติดตั้งบนเครื่องนี้ | ใช่ | **ห้าม** |

---

## 7. กติกาการแก้โค้ดข้ามแบรนด์

1. เริ่มที่ `main` เสมอ ถ้าเป็นระบบที่มีทั้งสองฝั่ง
2. commit ฝั่งหนึ่งแล้ว `git cherry-pick` ไปอีกฝั่ง — เลือกฝั่งที่ conflict น้อยกว่า
3. `SYSTEMS.md` ต้องเหมือนกันทั้งสองแบรนด์ ตรวจด้วย:
   ```bash
   git diff --stat main timesmp-openworld -- SYSTEMS.md   # ต้องว่าง
   ```
4. ถ้าไฟล์มีเฉพาะ main อย่า cherry-pick ไฟล์นั้นไป openworld — จะได้คลาสที่อ้าง `RegionManager` ซึ่งไม่มีอยู่จริง
5. รันเทสต์ทั้งสองฝั่งก่อน push เสมอ:
   ```bash
   JAVA_HOME=/var/lib/tmos/tmsystem/work/.jdks/jdk-25.0.5.1+2 ./gradlew --offline cleanTest test build
   ```

---

## วิธีวัดซ้ำ

คำสั่งทั้งหมดในไฟล์นี้รันจากรากรีโป และไม่ต้องใช้เครือข่าย ถ้าตัวเลขในตารางไม่ตรงกับที่วัดได้ ให้ยึดผลจากคำสั่ง

```bash
# 1) ขนาด
for b in main timesmp-openworld; do
  echo "$b java=$(git ls-tree -r --name-only $b | grep -c '^src/main/java/.*\.java$') \
tests=$(git ls-tree -r --name-only $b | grep -c '^src/test/java/.*\.java$') \
mixin=$(git ls-tree -r --name-only $b | grep -c 'src/main/java/.*/mixin/.*\.java$')"
done

# 2) คำสั่งระดับบนสุด
for b in main timesmp-openworld; do
  for f in $(git grep -l 'dispatcher.register' $b -- src/main/java | sed "s|^$b:||"); do
    git show $b:$f | grep -oE 'register\(Commands\.literal\("[a-z0-9_-]+"' | sed 's/.*literal("//;s/"//'
  done | sort -u > /tmp/tops-$b.txt
done
comm -23 /tmp/tops-main.txt /tmp/tops-timesmp-openworld.txt
```

ภาพ ณ commit: main `7c9db47` · openworld `221dda4`
