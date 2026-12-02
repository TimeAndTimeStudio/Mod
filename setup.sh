#!/usr/bin/env bash
#
# Time SMP - server setup script
#
# Creates a ready-to-run Fabric server folder with:
#   - Official Fabric loader/server jar
#   - Fabric API
#   - Time SMP (timesmp) mod (latest build)
#   - World generation mods for the main world (lithostitched + tectonic)
#   - Additional mods (sit + otterlib)
#   - Performance/utility mods bundle (modo.zip: ferritecore, lithium,
#     krypton, c2me, modernfix, ...)
#   - The lobby world (world-lobby-2026-11-17.zip), installed into
#     worlds/lobby with all player data wiped
#   - server.properties tuned for Time SMP:
#       motd=Time SMP, max-players=5, survival locked,
#       online-mode=off, secure profile off, whitelist off (open server),
#       spawn-protection=0 (no common/spawn area - claimable everywhere),
#       difficulty=hard, view-distance=10, simulation-distance=6
#   - run.sh launcher with Aikar G1 flags; the heap is split (Xms < Xmx)
#     so the OS keeps headroom on small hosts
#
# Missing system tools (curl, jq, unzip, sha1sum, Java 25+) are installed
# automatically with dnf (sudo is used when not running as root).
#
# Usage:
#   ./setup.sh [server-dir]        # default: $HOME/mcserver
#   RAM=4G ./setup.sh [dir]        # skip the RAM prompt
#   FORCE=1 ./setup.sh [dir]       # overwrite an existing install
#   MOD_URL=... ./setup.sh [dir]   # use a specific mod jar instead of the latest release
#
set -euo pipefail

MC_VERSION="${MC_VERSION:-26.3}"
REPO="${REPO:-TimeAndTimeStudio/Mod}"
# The CI publishes every push to the "latest" release: 26.3 uses the
# historical timesmp.jar name, other versions use timesmp-mc<version>.jar.
# (The "mod_26.3" release only carries the world-gen/utility jars.)
MOD_TAG="${MOD_TAG:-latest}"
if [ "$MC_VERSION" = "26.3" ]; then
  MOD_ASSET="timesmp.jar"
else
  MOD_ASSET="timesmp-mc${MC_VERSION}.jar"
fi
MOD_URL="${MOD_URL:-https://github.com/${REPO}/releases/download/${MOD_TAG}/${MOD_ASSET}}"
SERVER_DIR="${1:-$HOME/mcserver}"

die() { echo "[setup] ERROR: $*" >&2; exit 1; }
log() { echo "[setup] $*"; }

# ---------------------------------------------------------------------------
# 0) System dependencies: curl, jq, unzip, sha1sum, Java 26+
#    Installed automatically with dnf.
# ---------------------------------------------------------------------------
java_major() {
  # Print the major version of the java on PATH (empty when java is missing).
  local line num
  line=$(java -version 2>&1 | head -1) || return 0
  num=$(printf '%s\n' "$line" | sed -E 's/.*"([^"]+)".*/\1/')
  case "$num" in
    1.*) printf '%s' "$num" | cut -d. -f2 ;;  # legacy 1.8 style
    *)   printf '%s' "$num" | grep -oE '^[0-9]+' || true ;;  # leading digits (e.g. 27-ea -> 27)
  esac
}

need_pkgs=()
command -v curl >/dev/null 2>&1 || need_pkgs+=(curl)
command -v jq >/dev/null 2>&1 || need_pkgs+=(jq)
command -v unzip >/dev/null 2>&1 || need_pkgs+=(unzip)
command -v sha1sum >/dev/null 2>&1 || need_pkgs+=(coreutils)

# Minecraft 26.3 targets Java 25 (see build.gradle release = 25).
JAVA_MAJOR=$(java_major)
if [ "${JAVA_MAJOR:-0}" -lt 25 ]; then
  need_pkgs+=(java25)
fi

if [ ${#need_pkgs[@]} -eq 0 ]; then
  log "system dependencies: OK (Java $JAVA_MAJOR)"
else
  log "installing missing system dependencies with dnf: ${need_pkgs[*]}"
  command -v dnf >/dev/null 2>&1 || die "dnf is required to install system dependencies (dnf-only system)"
  SUDO=""
  if [ "$(id -u)" -ne 0 ]; then
    command -v sudo >/dev/null 2>&1 || die "need root (or sudo) to install: ${need_pkgs[*]}"
    SUDO="sudo"
  fi
  PKGS=()
  for p in "${need_pkgs[@]}"; do
    case "$p" in
      java25) PKGS+=(java-25-openjdk-headless) ;;
      *) PKGS+=("$p") ;;
    esac
  done
  $SUDO dnf install -y "${PKGS[@]}"
fi

# Final check that everything is available now.
for cmd in curl jq java sha1sum unzip; do
  command -v "$cmd" >/dev/null 2>&1 || die "missing dependency: $cmd (install it and re-run)"
done
JAVA_MAJOR=$(java_major)
if [ "${JAVA_MAJOR:-0}" -lt 25 ]; then
  die "java ${JAVA_MAJOR:-?} found but Java 25+ is required (point PATH/JAVA_HOME at a Java 25 install and re-run)"
fi

# ---------------------------------------------------------------------------
# 0) RAM for run.sh (asked once, can be preset with RAM=4G ./setup.sh)
# ---------------------------------------------------------------------------
if [ -z "${RAM:-}" ]; then
  if [ -t 0 ]; then
    printf '[setup] RAM for the server in GB (e.g. 2, 4) [2]: '
    read -r RAM_INPUT || true
  fi
  RAM="${RAM_INPUT:-2}"
fi
if [[ "$RAM" =~ ^([0-9]+)$ ]]; then
  [ "$RAM" -ge 1 ] || die "invalid RAM '$RAM' (must be at least 1G)"
  RAM="${RAM}G"
elif [[ "$RAM" =~ ^([0-9]+)([GgMm])$ ]]; then
  RAM_NUM="${BASH_REMATCH[1]}"
  RAM_UNIT="${BASH_REMATCH[2]^^}"
  [ "$RAM_NUM" -ge 1 ] || die "invalid RAM '$RAM' (must be at least 1G)"
  RAM="${RAM_NUM}${RAM_UNIT}"
else
  die "invalid RAM '$RAM' (use a number of GB, e.g. 2, or a size like 4G)"
fi
log "server RAM: $RAM (change it in run.sh after setup)"

# Split the heap: XMX is the requested maximum and XMS is ~2/3 of it so the
# JVM leaves memory for the OS (Xms=Xmx on a small host triggers OOM kills).
if [[ "$RAM" =~ ^([0-9]+)G$ ]]; then
  RAM_GB="${BASH_REMATCH[1]}"
  XMX="${RAM_GB}G"
  if [ "$RAM_GB" -ge 2 ]; then
    XMS="$(( RAM_GB * 2 / 3 ))G"
  else
    XMS="$XMX"
  fi
else
  # Megabyte values are kept as-is (the JVM default split would be worse).
  XMS="$RAM"
  XMX="$RAM"
fi
log "heap: Xms=$XMS Xmx=$XMX (override at start with XMS=.. XMX=.. ./run.sh)"

if [ -e "$SERVER_DIR/server.jar" ] && [ "${FORCE:-0}" != "1" ]; then
  die "$SERVER_DIR already contains server.jar (use FORCE=1 to overwrite)"
fi

log "server directory: $SERVER_DIR"
mkdir -p "$SERVER_DIR/mods"
cd "$SERVER_DIR"

# ---------------------------------------------------------------------------
# 1) Official Fabric server jar (meta.fabricmc.net)
# ---------------------------------------------------------------------------
log "resolving Fabric loader/installer for Minecraft $MC_VERSION"
LOADER=$(curl -fsSL https://meta.fabricmc.net/v2/versions/loader \
  | jq -r '[.[] | select(.stable)][0].version')
INSTALLER=$(curl -fsSL https://meta.fabricmc.net/v2/versions/installer \
  | jq -r '[.[] | select(.stable)][0].version')
[ -n "$LOADER" ] && [ "$LOADER" != "null" ] || die "could not resolve Fabric loader"
[ -n "$INSTALLER" ] && [ "$INSTALLER" != "null" ] || die "could not resolve Fabric installer"

log "downloading Fabric server (loader $LOADER / installer $INSTALLER)"
curl -fL -o server.jar \
  "https://meta.fabricmc.net/v2/versions/loader/${MC_VERSION}/${LOADER}/${INSTALLER}/server/jar"

# ---------------------------------------------------------------------------
# 2) Fabric API (Modrinth)
# ---------------------------------------------------------------------------
log "resolving Fabric API for Minecraft $MC_VERSION"
FABRIC_API_URL=$(curl -fsSL \
  "https://api.modrinth.com/v2/project/fabric-api/version?game_versions=%5B%22${MC_VERSION}%22%5D&loaders=%5B%22fabric%22%5D" \
  | jq -r '.[0].files[0].url')
[ -n "$FABRIC_API_URL" ] && [ "$FABRIC_API_URL" != "null" ] || die "could not resolve Fabric API"

log "downloading Fabric API"
curl -fL -o mods/fabric-api.jar "$FABRIC_API_URL"

# ---------------------------------------------------------------------------
# 3) Time SMP mod
# ---------------------------------------------------------------------------
log "downloading Time SMP mod ($MOD_ASSET from tag $MOD_TAG)"
curl -fL -o mods/timesmp.jar "$MOD_URL"

# ---------------------------------------------------------------------------
# 3c) World generation mods (main world only; published for 26.3)
# ---------------------------------------------------------------------------
WORLDGEN_RELEASE="${WORLDGEN_RELEASE:-mod_26.3}"
if [ "$MC_VERSION" = "26.3" ]; then
  log "downloading world generation mods (lithostitched + tectonic)"
  curl -fL -o mods/lithostitched-2.0.6-fabric-26.3.jar \
    "https://github.com/${REPO}/releases/download/${WORLDGEN_RELEASE}/lithostitched-2.0.6-fabric-26.3.jar"
  curl -fL -o mods/tectonic-3.0.32-fabric-26.3.jar \
    "https://github.com/${REPO}/releases/download/${WORLDGEN_RELEASE}/tectonic-3.0.32-fabric-26.3.jar"
else
  log "skipping world generation mods (only published for 26.3)"
fi

# ---------------------------------------------------------------------------
# 3d) Additional mods (sit + otterlib; published for 26.3)
# ---------------------------------------------------------------------------
if [ "$MC_VERSION" = "26.3" ]; then
  log "downloading additional mods (sit + otterlib)"
  curl -fL -o mods/sit.-1.2.6.4+26.3.jar \
    "https://github.com/${REPO}/releases/download/${WORLDGEN_RELEASE}/sit.-1.2.6.4+26.3.jar"
  curl -fL -o mods/otterlib-0.4.0.2+26.3-fabric.jar \
    "https://github.com/${REPO}/releases/download/${WORLDGEN_RELEASE}/otterlib-0.4.0.2+26.3-fabric.jar"
else
  log "skipping additional mods (only published for 26.3)"
fi

# ---------------------------------------------------------------------------
# 3f) Performance/utility mods bundle (modo.zip; published for 26.3)
# ---------------------------------------------------------------------------
if [ "$MC_VERSION" = "26.3" ]; then
  log "downloading performance mods bundle (modo.zip)"
  curl -fL -o /tmp/timesmp-modo.zip \
    "https://github.com/${REPO}/releases/download/${WORLDGEN_RELEASE}/modo.zip"
  unzip -oq /tmp/timesmp-modo.zip -d mods
  rm -f /tmp/timesmp-modo.zip
  log "performance mods bundle installed into mods/"
else
  log "skipping performance mods bundle (only published for 26.3)"
fi

# ---------------------------------------------------------------------------
# 3e) Lobby world (published on the maplobby release)
# ---------------------------------------------------------------------------
LOBBY_URL="${LOBBY_URL:-https://github.com/${REPO}/releases/download/maplobby/world-lobby-2026-11-17.zip}"
log "downloading lobby world"
curl -fL -o /tmp/timesmp-lobby.zip "$LOBBY_URL"
rm -rf worlds/lobby
mkdir -p worlds
unzip -q /tmp/timesmp-lobby.zip -d /tmp/timesmp-lobby-extract
mv /tmp/timesmp-lobby-extract/world worlds/lobby
# Wipe player data so the lobby starts clean
rm -rf worlds/lobby/players worlds/lobby/playerdata worlds/lobby/advancements worlds/lobby/stats
rm -f worlds/lobby/session.lock
rm -rf /tmp/timesmp-lobby.zip /tmp/timesmp-lobby-extract
log "lobby world installed at worlds/lobby (player data wiped)"

# ---------------------------------------------------------------------------
# 3g) Find world (published on the findmap release)
# ---------------------------------------------------------------------------
FIND_URL="${FIND_URL:-https://github.com/${REPO}/releases/download/findmap/find.zip}"
log "downloading find world"
curl -fL -o /tmp/timesmp-find.zip "$FIND_URL"
rm -rf worlds/find
mkdir -p worlds
rm -rf /tmp/timesmp-find-extract
unzip -q /tmp/timesmp-find.zip -d /tmp/timesmp-find-extract
mv /tmp/timesmp-find-extract/find worlds/find
# Wipe player data so the find world starts clean
rm -rf worlds/find/players worlds/find/playerdata worlds/find/advancements worlds/find/stats
rm -f worlds/find/session.lock
rm -rf /tmp/timesmp-find.zip /tmp/timesmp-find-extract
log "find world installed at worlds/find (player data wiped)"

# ---------------------------------------------------------------------------
# 4) EULA
# ---------------------------------------------------------------------------
printf 'eula=true\n' > eula.txt

# ---------------------------------------------------------------------------
# 5) server.properties
# ---------------------------------------------------------------------------
log "writing server.properties"
cat > server.properties <<EOF
#Minecraft server properties - Time SMP
server-port=25565
server-ip=
motd=Time SMP
max-players=5
online-mode=false
enforce-secure-profile=false
white-list=false
enforce-whitelist=false
gamemode=survival
force-gamemode=true
hardcore=false
difficulty=hard
pvp=true
level-name=world
view-distance=10
simulation-distance=6
enable-status=true
sync-chunk-writes=false
spawn-protection=0
max-tick-time=180000
EOF

# ---------------------------------------------------------------------------
# 6) run.sh launcher (RAM is edited here; can also be overridden at start)
# ---------------------------------------------------------------------------
log "writing run.sh (RAM=$RAM)"
cat > run.sh <<'EOF'
#!/usr/bin/env bash
# Time SMP server launcher (generated by setup.sh).
# The heap is split so the JVM leaves headroom for the OS. Override any time:
#   XMS=4G XMX=5G ./run.sh
# GC flags: Aikar's flags (https://mcflags.emc.gs).
#
# Just run ./run.sh - it starts the server in a detached tmux session and
# returns to the prompt, so it keeps running after you disconnect:
#   ./run.sh               start (or say it is already running)
#   tmux attach -t mc      watch the console (detach: Ctrl+B then D)
#   ./stop.sh              stop for good (no auto-restart)
#
# Inside the session this is a supervisor loop: when the server exits it starts
# again, so the in-game auto-restart (every autoRestartHours) and crash
# recovery both work.
XMS="${XMS:-__XMS__}"
XMX="${XMX:-__XMX__}"
DIR="$(cd "$(dirname "$0")" && pwd)"
SELF="$DIR/$(basename "$0")"
cd "$DIR"
SESSION="${TMUX_SESSION:-mc}"

# From outside the supervisor: (re)launch detached into the tmux session,
# then return. Works whether or not the caller is already inside some tmux
# session, because it keys off TIMESMP_SUPERVISOR instead of $TMUX.
if [ "${TIMESMP_SUPERVISOR:-0}" != "1" ] && command -v tmux >/dev/null 2>&1; then
  if tmux has-session -t "$SESSION" 2>/dev/null; then
    echo "[run] server is already running in tmux session '$SESSION'"
  else
    echo "[run] starting server in tmux session '$SESSION' (detached)"
    tmux new-session -d -s "$SESSION" \
      "TIMESMP_SUPERVISOR=1 XMS=$(printf %q "$XMS") XMX=$(printf %q "$XMX") exec $(printf %q "$SELF")"
  fi
  echo "[run] attach: tmux attach -t $SESSION    stop: ./stop.sh"
  exit 0
fi

# Inside tmux: do not start a second server if one is already up.
if pgrep -f -- "-jar server\.jar" >/dev/null 2>&1; then
  echo "[run] server process already running - not starting another"
  exit 0
fi

FLAG=".timesmp-no-restart"
fails=0
while true; do
  started=$(date +%s)
  java -Xms"$XMS" -Xmx"$XMX" \
    -XX:+UseG1GC \
    -XX:+ParallelRefProcEnabled \
    -XX:MaxGCPauseMillis=200 \
    -XX:+UnlockExperimentalVMOptions \
    -XX:+DisableExplicitGC \
    -XX:+AlwaysPreTouch \
    -XX:G1NewSizePercent=30 \
    -XX:G1MaxNewSizePercent=40 \
    -XX:G1HeapRegionSize=8M \
    -XX:G1ReservePercent=20 \
    -XX:G1HeapWastePercent=5 \
    -XX:G1MixedGCCountTarget=4 \
    -XX:InitiatingHeapOccupancyPercent=15 \
    -XX:G1MixedGCLiveThresholdPercent=90 \
    -XX:G1RSetUpdatingPauseTimePercent=5 \
    -XX:+PerfDisableSharedMem \
    -XX:MaxTenuringThreshold=1 \
    -Dusing.aikars.flags=https://mcflags.emc.gs \
    -Daikars.new.flags=true \
    -jar server.jar nogui
  code=$?
  if [ -f "$FLAG" ]; then
    rm -f "$FLAG"
    echo "[run] stop requested - not restarting"
    exit "$code"
  fi
  elapsed=$(( $(date +%s) - started ))
  if [ "$elapsed" -lt 60 ]; then fails=$((fails+1)); else fails=0; fi
  if [ "$fails" -ge 10 ]; then
    echo "[run] server exited quickly ${fails}x - giving up to avoid a crash loop"
    exit 1
  fi
  echo "[run] server exited (code $code) after ${elapsed}s - restarting in 5s..."
  sleep 5
done
EOF
sed -i -e "s/__XMS__/$XMS/" -e "s/__XMX__/$XMX/" run.sh
chmod +x run.sh

cat > stop.sh <<'EOF'
#!/usr/bin/env bash
# Stop the server for good (no auto-restart). Start it again later with ./run.sh.
cd "$(dirname "$0")"
touch .timesmp-no-restart
SESSION="${TMUX_SESSION:-mc}"
if command -v tmux >/dev/null 2>&1 && tmux has-session -t "$SESSION" 2>/dev/null; then
  tmux send-keys -t "$SESSION" stop C-m
  echo "[stop] sent 'stop' to tmux session '$SESSION' - it will NOT auto-restart"
else
  echo "[stop] no tmux session '$SESSION'; set the flag and stop the server yourself"
fi
EOF
chmod +x stop.sh

# ---------------------------------------------------------------------------
# Done
# ---------------------------------------------------------------------------
log "done"
echo
echo "Install dir : $SERVER_DIR"
echo "Minecraft   : $MC_VERSION (Fabric loader $LOADER)"
echo "Java        : $(java -version 2>&1 | head -1)"
echo "Mods        : $(ls -1 mods | tr '\n' ' ')"
echo
echo "Start with:"
echo "  cd \"$SERVER_DIR\" && ./run.sh     # opens tmux automatically (detached)"
echo "  tmux attach -t mc                 # watch the console (detach: Ctrl+B then D)"
echo
echo "Heap is set in run.sh (Xms=$XMS Xmx=$XMX). Override at start:"
echo "  XMS=4G XMX=5G ./run.sh"
echo
echo "Auto-restart: every 6h by default (autoRestartHours in config/timesmp/timesmp.properties)."
echo "  ./run.sh  starts it and keeps it running; ./stop.sh stops it for good (no restart)."
echo
echo "The server is OPEN (no whitelist) with no common/spawn area:"
echo "  players can claim land at every point (spawn-protection=0, spawnProtectedCells=0)."
echo
echo "No admins are added automatically. Grant one in-game with:"
echo "  /op <player>"
