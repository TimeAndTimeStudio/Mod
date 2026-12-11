#!/usr/bin/env bash
#
# Build the mod locally and deploy it to the running Time SMP server.
#
#   ./deploy.sh                  # build, stop, replace mods/timesmp.jar, start
#   SKIP_BUILD=1 ./deploy.sh     # deploy the existing build/libs/timesmp.jar
#   SERVER_DIR=~/mcserver ./deploy.sh
#   TMUX_SESSION=mc ./deploy.sh
#
# The server is stopped before the Gradle build on purpose: the JVM holds most
# of the RAM on this host, so building while it runs can trigger the OOM killer.
# If the build fails, the previously running server is started again with the
# old jar. The replaced jar is backed up next to the new one.
set -euo pipefail

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# The server usually lives next to the repo ($HOME/mcserver); when the repo is
# checked out beside an existing server directory, prefer that one.
DEFAULT_SERVER_DIR="$HOME/mcserver"
if [ ! -d "$DEFAULT_SERVER_DIR" ] && [ -d "$REPO_DIR/../mcserver" ]; then
  DEFAULT_SERVER_DIR="$(cd "$REPO_DIR/../mcserver" && pwd)"
fi
SERVER_DIR="${SERVER_DIR:-$DEFAULT_SERVER_DIR}"
SESSION="${TMUX_SESSION:-mc}"
MC_VERSION="${MC_VERSION:-26.3}"
SKIP_BUILD="${SKIP_BUILD:-0}"
BUILT_JAR="$REPO_DIR/build/libs/timesmp.jar"
DEST_JAR="$SERVER_DIR/mods/timesmp.jar"
HEALTH_URL="${HEALTH_URL:-http://127.0.0.1:8010/healthz}"

log() { echo "[deploy] $*"; }
die() { echo "[deploy] ERROR: $*" >&2; exit 1; }

[ -d "$SERVER_DIR" ] || die "server dir not found: $SERVER_DIR"
[ -f "$SERVER_DIR/run.sh" ] || die "run.sh not found in $SERVER_DIR"

# Prefer the bundled JDK when JAVA_HOME is not already set.
if [ -z "${JAVA_HOME:-}" ] && [ -x "$HOME/jdk25/bin/java" ]; then
  export JAVA_HOME="$HOME/jdk25"
fi
command -v java >/dev/null 2>&1 || die "java not found (set JAVA_HOME)"

start_server() {
  # Clear any "do not restart" flag so the supervisor loop stays up.
  rm -f "$SERVER_DIR/.timesmp-no-restart"
  if tmux has-session -t "$SESSION" 2>/dev/null; then
    log "tmux session '$SESSION' already exists - not starting another"
    return 0
  fi
  log "starting server in tmux session '$SESSION'"
  tmux new-session -d -s "$SESSION" "cd '$SERVER_DIR' && TIMESMP_SUPERVISOR=1 ./run.sh"
}

stop_server() {
  if ! tmux has-session -t "$SESSION" 2>/dev/null; then
    log "server is not running in tmux session '$SESSION'"
    return 0
  fi
  # run.sh is a supervisor loop; this flag tells it not to relaunch the JVM.
  touch "$SERVER_DIR/.timesmp-no-restart"
  log "stopping server (saving the world; this can take ~30s)"
  # The console routes input through the chat pipeline: commands need a leading
  # slash, otherwise "stop" is treated as a chat line and silently ignored.
  tmux send-keys -t "$SESSION" "/stop" C-m || true
  for i in $(seq 1 180); do
    if ! tmux has-session -t "$SESSION" 2>/dev/null; then
      log "server stopped after ${i}s"
      return 0
    fi
    sleep 1
  done
  die "server did not stop within 180s"
}

wait_healthy() {
  log "waiting for $HEALTH_URL"
  local code=""
  for i in $(seq 1 120); do
    code=$(curl -s -m2 -o /dev/null -w '%{http_code}' "$HEALTH_URL" 2>/dev/null || true)
    if [ "$code" = "200" ]; then
      log "healthy after $((i * 2))s"
      return 0
    fi
    sleep 2
  done
  die "server did not become healthy (last HTTP $code)"
}

was_running=0
if tmux has-session -t "$SESSION" 2>/dev/null; then was_running=1; fi

if [ "$SKIP_BUILD" != "1" ]; then
  if [ "$was_running" = "1" ]; then
    stop_server
  fi
  log "building (Minecraft $MC_VERSION, --no-daemon)"
  if ! ( cd "$REPO_DIR" && ./gradlew build -Pminecraft_version="$MC_VERSION" \
        --no-daemon --no-configuration-cache ); then
    log "build failed"
    if [ "$was_running" = "1" ]; then
      log "restarting the previous jar"
      start_server
    fi
    exit 1
  fi
else
  [ -f "$BUILT_JAR" ] || die "missing $BUILT_JAR (build first or unset SKIP_BUILD)"
  if [ "$was_running" = "1" ]; then
    stop_server
  fi
fi

[ -f "$BUILT_JAR" ] || die "build output not found: $BUILT_JAR"

mkdir -p "$SERVER_DIR/mods"
if [ -f "$DEST_JAR" ]; then
  backup="$DEST_JAR.bak-$(date +%Y%m%d-%H%M%S)"
  cp -p "$DEST_JAR" "$backup"
  log "backed up current jar -> $(basename "$backup")"
fi
cp "$BUILT_JAR" "$DEST_JAR"
log "installed sha256 $(sha256sum "$DEST_JAR" | cut -d' ' -f1)"

start_server
wait_healthy
log "done"