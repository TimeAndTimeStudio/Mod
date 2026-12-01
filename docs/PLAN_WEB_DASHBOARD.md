# Plan: Server Status Web Dashboard (players / activity / CPU-RAM)

> Status: **implemented and deployed** (2026-12-01) — build `a5ebd0b`, jar sha256 `ccbc878...`
> (initial release `668859f`; redesigned page + CSV export added 2026-12-01)
> Goal: one simple **read-only** web page to watch Time SMP live and look back at history.
>
> **Hard constraint: Java only.** The dashboard is served by the mod's own
> `com.sun.net.httpserver.HttpServer` on `0.0.0.0:8010`. No nginx, no Caddy,
> no Node.js, no TMSystem proxy, no sidecar process, no external packages.

## Deployed (2026-12-01)

- `http://<host>:8010/` — English, read-only, auto-refresh every 2s
- `GET /api/status` — live snapshot (players/worlds/threads/processes/TPS/RAM/CPU)
- `GET /api/history?range=1h|6h|24h|7d` — downsampled history from JSONL
- `GET /api/history.csv?range=1h|6h|24h|7d` — CSV download (same downsampling)
- `GET /api/players.csv`, `GET /api/worlds.csv` — CSV export of the live snapshot
- `GET /healthz`
- History files: `config/timesmp/status/history-YYYY-MM-DD.jsonl` (1 sample/minute, 7-day retention)
- Config keys live in `config/timesmp/timesmp.properties` (`statusWeb*`, `statusHistory*`)
- Firewall: TCP 8010 opened in firewalld on this host
- Classes: `studio.timeandtime.claimmap.status.*`; page: `src/main/resources/web/status.html`
- Player locations are area-level only (world + claim cell + biome, no x/y/z)

---

## 0) Confirmed decisions (2026-12-01)

| Question | Decision |
| :--- | :--- |
| Exposure | **The mod's Java HTTP server binds directly to `0.0.0.0:8010`.** No nginx, no Node.js, no TMSystem, no reverse proxy, no external service of any kind. |
| Location detail | **World + claim area only** (claim cell id + owner, or "wilderness"). **No exact x/y/z**, no distance-from-spawn. |
| “Which part eats CPU/RAM” | **All three**: (a) JVM / in-game thread groups, (b) per-world tick/chunk/entity, (c) host processes (java/node). |
| History | **Both live and history** — live poll + 1-minute history with range charts. |
| UI language | **English** (world/item ids in English too; Thai only if needed for currency labels). |

---

## 1) What the page shows

| Area | Data |
| :--- | :--- |
| Players per world | How many in each world, and who (lobby / main / find / other) |
| What players are doing | Walking / mining / placing / using block or item / fighting / chatting / running a command / fishing / sleeping / riding / AFK |
| Where players are | World, claim area (cell id + owner name, or wilderness), biome. **No precise coordinates.** |
| Server resource use | JVM heap/non-heap/RSS/GC, thread-group CPU, per-world tick ms + chunk/entity counts, host processes (java/node) |
| Overall | TPS, MSPT (+p95), uptime, total players, per-player ping/health/food |
| History | TPS/MSPT/CPU/RAM/players per world over 1h / 6h / 24h / 7d |

---

## 2) Architecture (inside the mod)

### 2.1 Overview

```
Minecraft Server Thread
  └─ StatusCollector (every 1s)
        ├─ read server/level/player/region data
        ├─ measure per-world tick time (START_LEVEL_TICK / END_LEVEL_TICK)
        ├─ read JVM metrics (MemoryMXBean, ThreadMXBean, OperatingSystemMXBean)
        ├─ read /proc/self + /proc/<pid> (RSS, host processes)
        ├─ build immutable StatusSnapshot → AtomicReference (live)
        └─ every 60s append 1 sample per world to HistoryStore (JSONL)

HistoryStore (server thread writer, no lock on read)
  ├─ config/timesmp/status/history-YYYY-MM-DD.jsonl  (append, fsync no)
  ├─ retention: delete files older than statusHistoryDays (default 7)
  └─ read path: parse + downsample on request, cached per (range, step)

HTTP Thread (JDK com.sun.net.httpserver.HttpServer)
  ├─ GET /                → single HTML+CSS+JS page (English UI)
  ├─ GET /api/status      → latest snapshot JSON
  ├─ GET /api/history     → downsampled series JSON
  └─ GET /healthz         → 200 OK
```

- Uses the JDK's built-in `com.sun.net.httpserver.HttpServer` — **no new dependency**.
- HTTP runs off the server thread and only reads the latest snapshot / history files.
- Start/stop on `ServerLifecycleEvents.SERVER_STARTED` / `SERVER_STOPPING`.
- Listens directly on `0.0.0.0:8010` (the whole web stack is this one Java listener).

### 2.2 Why not a Node sidecar or scraping the tmux console

- Parsing console output (`list`, `/worlds`, `/data get ...`) is brittle and slower.
- A sidecar needs an extra process, a channel back into the game (RCON/plugin channel), and its own auth.
- The mod already has the ground truth: positions, biome, claim, activity, per-world tick time — and can host HTTP with no extra service.

> Fallback (not recommended): Node poller reading `/proc` + tmux/RCON. Coarse activity data and breaks whenever message formats change.

### 2.3 Why no external web server

The requirement is **Java only**. That rules out nginx, Caddy, Node.js sidecars, and the TMSystem proxy.

- The JDK already ships a usable HTTP server (`com.sun.net.httpserver`); using it keeps everything in the mod jar and lifecycle.
- TMSystem is not an option anyway: it has **no authentication**, and its `/tmt` route is a path-allowlisted terminal proxy, not a general reverse proxy.
- TMSystem currently listens on `0.0.0.0:8005` and TMGit on `0.0.0.0:8000` with no auth — that is a separate security issue, not something this dashboard should depend on.
- Adding a second web stack (nginx/Node) also means another process to install, monitor, and keep patched.

---

## 3) Data collection

### 3.1 Players + worlds

- Loop `server.getAllLevels()` → `level.players()`.
- World label from one shared helper (`WorldLabels`): `timesmp:lobby` → `lobby`, `minecraft:overworld` → `main`, others → path.
- Per player:
  - `player.level().dimension().identifier()` → world id
  - claim: `regions.cellIdAt(level, x, z)` → cell id, `regions.get(id)` → owner name / members
  - `level.getBiome(pos).unwrapKey()` → biome id
  - `player.connection.latency()` → ping (ms)
  - `player.getHealth()`, `player.getFoodData().getFoodLevel()`
  - `player.gameMode()`
  - online seconds, AFK seconds
- **Do not emit x/y/z** in the API. Use them internally only to resolve the claim cell.
- Players per world = `level.players().size()`; worlds not loaded show as `unloaded` from `WorldManager.snapshot()`.

### 3.2 Player activity (`PlayerActivityTracker`)

Register Fabric events already used in the project:

| Event | Use |
| :--- | :--- |
| `PlayerBlockBreakEvents.AFTER` | block broken |
| `UseBlockCallback` | block used (chest, furnace, door, crafting table, …) |
| `UseItemCallback` | item used (food, potion, fishing rod, …) |
| `AttackEntityCallback` | attacked mob/player |
| `ServerLivingEntityEvents.AFTER_DAMAGE` | took damage |
| `ServerLivingEntityEvents.AFTER_DEATH` | died / killed |
| `ServerMessageEvents.CHAT_MESSAGE` | chat |
| `ServerMessageEvents.COMMAND_MESSAGE` | command (store command name only) |
| `ServerPlayConnectionEvents.JOIN/DISCONNECT` | join/leave |
| 1s tick check | movement, sleeping, vehicle, elytra, AFK |

Derived `doing` values (English labels):

| State | Condition |
| :--- | :--- |
| `Dead` | died within 10s |
| `Sleeping` | `player.isSleeping()` |
| `AFK` | no movement/action for `statusActivityAfkSeconds` (default 120s) |
| `Fishing` | used a fishing rod within 10s |
| `Riding <entity>` | `player.getVehicle() != null` |
| `Fighting <entity>` | attacked / damaged within 5s |
| `Mining <block>` | block break within 5s |
| `Using <block>` | use block within 5s |
| `Using <item>` | use item within 5s |
| `Chatting` | chat within 10s |
| `Command /<name>` | command within 10s |
| `Walking/Running/Swimming/Flying` | movement delta + player flags |
| `Idle` | none of the above |

Keep the last 5 actions per player in memory (ring buffer) for a “recent” list.

> Limitation: crafting/enchanting/trading are not directly detectable without deeper hooks; show them as “Using crafting_table / enchanting_table” from the use-block event.

### 3.3 CPU / RAM (all three levels)

1. **Whole JVM**
   - heap used/committed/max, non-heap, GC count/time (`MemoryMXBean`, `GarbageCollectorMXBean`)
   - process CPU load/time (`com.sun.management.OperatingSystemMXBean`)
   - RSS from `/proc/self/statm` (Linux)
2. **Inside the JVM (thread groups)**
   - `ThreadMXBean.getThreadCpuTime()` sampled every 5s → delta as %
   - Group by thread name: `Server thread`, `Netty Server IO`, `C2ME`, `Worker-Main`, `ForkJoinPool`, `GC`, `pool-*`, `Reference Handler`, etc.
   - Show top 10 groups by CPU
3. **Per world**
   - tick time via `ServerTickEvents.START_LEVEL_TICK` / `END_LEVEL_TICK`
   - average of last 100 ticks + latest (ms)
   - `level.getChunkSource().getLoadedChunksCount()` → chunks
   - entity count from `level.getAllEntities()` sampled every 5s (O(n) → cap + skip when MSPT high)
4. **Host processes (when `statusHostProcesses=true`)**
   - read `/proc/<pid>/stat` + `/proc/<pid>/status` for same-user processes
   - show `java` (MC), `node` (TMSystem/TMGit), others: CPU %, RSS

> **Hard limitation to state on the page:** Java cannot measure RAM per mod or per world at runtime.
> What we can give is JVM-wide memory + thread CPU + per-world tick/chunk/entity as proxies.
> Deep profiling needs Spark or a heap dump — out of scope.

### 3.4 TPS / MSPT

- `server.getAverageTickTimeNanos()` → average MSPT
- `server.getTickTimesNanos()` → recent ticks (compute p95)
- TPS = actual ticks counted in the last second (fallback `min(20, 1000/mspt)`)
- uptime from `System.nanoTime()` vs start

### 3.5 History store

- One sample per world per 60s: `{ts, world, players, mspt, chunks, entities}` plus one server sample `{ts, tps, mspt, heapUsed, rss, cpu, playersOnline}`.
- Append to `config/timesmp/status/history-YYYY-MM-DD.jsonl` (one JSON object per line).
- Writer runs on the server thread with a small buffered writer; flush each sample.
- Retention: delete files older than `statusHistoryDays` (default 7) on startup and once per hour.
- Read path: load only the requested range, downsample to a fixed number of points (e.g. 240) based on step size; cache parsed result per `(range, step, minute)` so repeated requests are cheap.
- If files are corrupt/partial lines → skip the line, log once, never crash.

---

## 4) API + example JSON

`GET /api/status`:

```json
{
  "ts": 1764570000000,
  "server": {
    "uptimeSec": 12345,
    "tps": 19.98,
    "mspt": 3.2,
    "msptP95": 5.1,
    "playersOnline": 3,
    "heapUsedMb": 1024,
    "heapCommittedMb": 2048,
    "heapMaxMb": 6144,
    "nonHeapMb": 180,
    "rssMb": 3300,
    "cpuPercent": 12.5,
    "gcCount": 12,
    "gcTimeMs": 340
  },
  "threads": [
    { "group": "Server thread", "cpuPercent": 8.1, "state": "RUNNABLE" },
    { "group": "C2ME", "cpuPercent": 2.4, "state": "RUNNABLE" },
    { "group": "Netty Server IO", "cpuPercent": 0.3, "state": "RUNNABLE" }
  ],
  "processes": [
    { "name": "java", "pid": 26865, "cpuPercent": 41.2, "rssMb": 5230 },
    { "name": "node", "pid": 572, "cpuPercent": 0.4, "rssMb": 35 }
  ],
  "worlds": [
    { "id": "timesmp:lobby", "label": "lobby", "players": 1, "mspt": 0.4, "chunks": 256, "entities": 42 },
    { "id": "minecraft:overworld", "label": "main", "players": 2, "mspt": 2.7, "chunks": 1024, "entities": 380 }
  ],
  "players": [
    {
      "name": "KOPEKUP",
      "world": "lobby",
      "worldId": "timesmp:lobby",
      "area": null,
      "biome": "minecraft:the_void",
      "health": 20.0,
      "food": 20,
      "pingMs": 23,
      "gameMode": "SURVIVAL",
      "onlineSec": 812,
      "afkSec": 0,
      "doing": "Walking",
      "lastAction": { "type": "break", "detail": "minecraft:stone", "agoSec": 4 },
      "recent": [
        { "type": "break", "detail": "minecraft:stone", "agoSec": 4 },
        { "type": "move", "detail": "walk", "agoSec": 1 }
      ]
    }
  ]
}
```

- `area` = `null` (wilderness / unclaimable world) or `{ "id": "12,-4", "owner": "TAT", "members": 2 }`.
- Player entries contain **no coordinates**.

`GET /api/history?range=24h&step=5m`:

```json
{
  "range": "24h",
  "stepSec": 300,
  "server": {
    "ts": [1764560000, 1764560300],
    "tps": [19.9, 19.8],
    "mspt": [4.1, 5.2],
    "heapUsedMb": [980, 1010],
    "rssMb": [3200, 3260],
    "cpuPercent": [14.2, 22.5]
  },
  "worlds": {
    "lobby": { "players": [1, 0], "mspt": [0.4, 0.4] },
    "main": { "players": [2, 3], "mspt": [2.7, 3.1] }
  }
}
```

- `range` ∈ `1h | 6h | 24h | 7d`; `step` defaults derived from range.
- Arrays are aligned to `ts`; missing samples are `null` (the chart breaks the line).

---

## 5) Web page (single page, English)

One file `src/main/resources/web/status.html` (or a string constant in `StatusHttpServer`), vanilla JS + CSS, no framework, no build step:

```
+--------------------------------------------------------------------------+
|  Time SMP - Live Status                       Updated 2s ago             |
|  TPS 19.98  MSPT 3.2ms  CPU 12%  RAM 1.0/6.0GB  Uptime 3h 25m           |
+--------------------------------------------------------------------------+
|  Worlds          Players   MSPT    Chunks   Entities                    |
|  lobby              1       0.4      256       42                       |
|  main               2       2.7     1024      380                       |
+--------------------------------------------------------------------------+
|  Players                                                                |
|  +---------------------+  +---------------------+                       |
|  | KOPEKUP             |  | TAT                 |                       |
|  | lobby               |  | main                |                       |
|  | Area: wilderness    |  | Area: TAT (12,-4)   |                       |
|  | Doing: Walking      |  | Doing: Mining stone |                       |
|  | ping 23 - AFK 0s    |  | ping 41 - AFK 0s    |                       |
|  +---------------------+  +---------------------+                       |
+--------------------------------------------------------------------------+
|  History:  [1h] [6h] [24h] [7d]                                         |
|  TPS / MSPT chart ...    CPU % chart ...    RAM chart ...               |
+--------------------------------------------------------------------------+
|  Thread CPU: Server 8.1% - C2ME 2.4% - Netty 0.3%                       |
|  Processes: java 41% / 5.2GB - node 0.4% / 35MB                         |
+--------------------------------------------------------------------------+
```

Behaviour:
- `fetch('/api/status')` every 2s (configurable), `fetch('/api/history')` on range change and every 60s.
- If fetch fails → show “Disconnected” badge and keep the last data.
- Charts drawn with `<canvas>` (no chart library): lines with axis labels and tooltips on hover.
- No action buttons at all (read-only).
- Responsive (CSS grid/flex); works on mobile.
- English UI strings; world ids and item ids shown as-is.

---

## 6) Config keys (`config/timesmp/timesmp.properties`)

| Key | Default | Meaning |
| :--- | :--- | :--- |
| `statusWebEnabled` | `true` | Enable the HTTP dashboard (Java listener) |
| `statusWebBind` | `0.0.0.0` | Bind address — direct public listener |
| `statusWebPort` | `8010` | Port (verified free on this host) |
| `statusWebToken` | (empty) | If set, require `?token=` or `X-Status-Token` |
| `statusRefreshMs` | `2000` | Page refresh interval |
| `statusSnapshotMs` | `1000` | Snapshot interval |
| `statusActivityAfkSeconds` | `120` | AFK threshold |
| `statusEntitySampleSeconds` | `5` | Entity count interval |
| `statusHostProcesses` | `true` | Read CPU/RAM of other host processes |
| `statusHistoryEnabled` | `true` | Write history samples |
| `statusHistorySeconds` | `60` | Sample interval |
| `statusHistoryDays` | `7` | Retention in days |
| `statusHistoryDir` | `config/timesmp/status` | Where JSONL files live |

- Add to `ClaimMapConfig` (parse + save) and to the live `timesmp.properties`.
- Keep the dashboard disabled by default; enable after testing.

---

## 7) Security

The page is a **direct Java listener on `0.0.0.0:8010`** — there is no proxy and no auth layer in front of it.

- `statusWebToken`: if set, every request must carry `?token=...` or `X-Status-Token`; otherwise return 401. Empty = open page.
- Rate limit per IP (e.g. 10 req/s) to prevent abuse.
- Endpoints are read-only: no commands, no upload, no WebSocket.
- No coordinates, no player IPs, no UUIDs sent to the browser.
- Escape JSON/HTML properly; accept no input except the token.
- The OS firewall on this host (firewalld is active) must allow TCP 8010, otherwise the page is only reachable from localhost.
- Traffic is plain HTTP unless we later enable the JDK's `HttpsServer` with a self-signed cert (still pure Java). If used over the internet, set `statusWebToken` and prefer TLS.
- Do not front it with TMSystem: TMSystem has no authentication.
- Keep `statusWebEnabled=true` only while the page is wanted; disable it to close the port instantly.

---

## 8) Performance budget

- Collector runs in `END_SERVER_TICK` every 1s → target < 1 ms per cycle.
- Never scan entities every tick; sample every 5s with a cap (e.g. 20,000 entities).
- `ThreadMXBean` sampling every 5s (not every tick).
- HTTP runs off-thread; cache JSON per snapshot so it is not serialized per request.
- Immutable snapshot records → HTTP reads without locks.
- Skip entity sampling that cycle when MSPT > 40ms.
- History writes: one buffered append per minute, no fsync per line.
- Dashboard can be disabled by config without code changes.

---

## 9) Files to add/change

| File | Work |
| :--- | :--- |
| `src/main/java/studio/timeandtime/claimmap/status/StatusCollector.java` | 1s snapshot (server thread) |
| `.../status/StatusSnapshot.java` | immutable data model (records) |
| `.../status/StatusHttpServer.java` | JDK HttpServer + routing + token + rate limit |
| `.../status/StatusHistoryStore.java` | JSONL append, retention, read/downsample |
| `.../status/PlayerActivityTracker.java` | Fabric events + activity/AFK |
| `.../status/HostMetrics.java` | `/proc` reader (self + same-user processes) |
| `.../status/ThreadMetrics.java` | ThreadMXBean CPU sampling |
| `.../world/WorldLabels.java` | shared world label helper (also used by TabListManager) |
| `src/main/resources/web/status.html` | page (HTML+CSS+JS, English) |
| `src/main/java/studio/timeandtime/claimmap/ClaimMap.java` | wire-up + lifecycle start/stop |
| `src/main/java/studio/timeandtime/claimmap/ClaimMapConfig.java` | new config keys |
| `config/timesmp/timesmp.properties` | live values |

> No new mixin needed (existing events/APIs are enough). `START_LEVEL_TICK` / `END_LEVEL_TICK` cover per-world timing.

---

## 10) Phases

### Phase 1 — MVP (live + history)
1. `StatusSnapshot` + `StatusCollector` (players/worlds/area/TPS/MSPT/JVM RAM/CPU)
2. `StatusHistoryStore` (1-min JSONL + retention + range downsample)
3. `StatusHttpServer` + `/api/status` + `/api/history` + `/healthz` + English page with canvas charts
4. Config + enable on localhost
5. Test 0 players / 1 player / warp across worlds / restart

### Phase 2 — activity + detailed resources
1. `PlayerActivityTracker` (mining/using/fighting/chat/command/fishing/sleep/riding/AFK)
2. Per-world tick time + chunk/entity counts
3. Thread-group CPU + host process table
4. Show claim/biome/health/food/ping

### Phase 3 — extras (optional)
1. Public access solution (nginx/caddy + Basic Auth + TLS) or Tailscale
2. Longer retention / SQLite if JSONL becomes too slow
3. Alerts (high MSPT, RAM near max, long AFK, low TPS)
4. Admin-only page (not part of the public dashboard)

---

## 11) Testing

- `curl -s http://127.0.0.1:8765/api/status | python3 -m json.tool` → valid JSON
- Open the page: auto-refresh works, numbers match `list` and in-game positions (area only)
- Join/quit/warp lobby ↔ main ↔ find → per-world counts change within 2s
- Mine/place/attack/chat/command/fish/sleep/ride → `doing` changes correctly
- Stand still 2 minutes → `AFK`
- No coordinates appear anywhere in the JSON
- `/api/history?range=1h` after ~10 minutes → arrays aligned, no gaps at sample boundaries
- Kill the server mid-write → restart → no crash, partial last line skipped
- Compare TPS/MSPT before/after enabling the dashboard → no significant change
- Bind a busy port → server must not crash, log a warning and disable the dashboard
- Request from another machine while bound to 127.0.0.1 → refused
- Restart → no ERROR, port listening again

---

## 12) Risks / limitations

| Risk | Mitigation |
| :--- | :--- |
| RAM per mod/world is not measurable | Show JVM totals + thread CPU + per-world tick/chunk/entity as proxies; state this on the page |
| Entity counting is expensive | Sample every 5s + cap + skip when MSPT high |
| Some activities are hard to detect (craft/enchant/trade) | Show them via the related block usage |
| Port conflict with another service | Configurable + warn and disable, never crash |
| Player privacy | Bind localhost, token, reverse-proxy auth, no coordinates, no IPs |
| History grows unbounded | Daily JSONL + retention (default 7 days) + downsampling on read |
| JDK HttpServer vs Fabric classloader | Dedicated thread + stop on `SERVER_STOPPING`; never load game classes from the HTTP thread |
| Stale page | Show last-update time + connection badge |
| Public listener (0.0.0.0:8010) | Read-only + rate limit + optional `statusWebToken`; disable with config when unused |
| No TLS by default | Optional JDK `HttpsServer` with a self-signed cert (still Java only) in Phase 3 |

---

## 13) Out of scope

- No client mod; players install nothing.
- No control actions in the page (kick/ban/give/console) — read-only.
- No separate login system (localhost/token/reverse-proxy auth is enough).
- No external dependency (no Express/React/chart library).
- No precise player coordinates by decision.

---

## 14) Remaining decision

1. **Token or open?** The listener is `0.0.0.0:8010` with no proxy. Options:
   - a) Open page, no token (anyone with the URL can view)
   - b) Require `statusWebToken` (recommended if the host is reachable from the internet)
   - c) Open now, add token later after testing
