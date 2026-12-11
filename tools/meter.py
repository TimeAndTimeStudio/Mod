#!/usr/bin/env python3
"""Time SMP host power meter (out-of-process sampler).

The Minecraft server JVM only meters its own uptime, so kWh/CSV stop growing
whenever the server is stopped, restarting or paused for being empty. This
sampler runs as its own systemd service (`timesmp-meter.service`), samples the
host CPU from `/proc/stat` every second, and keeps accumulating energy 24/7 --
independently of whether the Minecraft JVM is running.

It mirrors the mod exactly (see `PowerModel.wallWatts` and `EnergyMeter`):

    load   = systemCpuPercent / 100
    cpuW   = idle + (tdp - idle) * load
    wallW  = (cpuW + platformW) / psuEfficiency
    kWh   += wallW * dt / 3.6e12           (dt clamped to 300 s)

and writes the same two files the mod reads:

    <dir>/host-energy.json          current day/month totals + `sampleMs` heartbeat
    <dir>/host-energy-history.jsonl one `{"day","kwh"}` row per completed day

While this heartbeat is fresh the mod skips its own `energyMeter.update`, so
the two never double-count. If the service is stopped the mod falls back to its
in-process meter.

Config is read from the mod's `timesmp.properties` (`statusPower*` keys). If
`statusPowerEnabled` is false the sampler exits 0 (systemd will not restart it).
"""
from __future__ import annotations

import argparse
import json
import os
import signal
import sys
import time
from datetime import date, datetime

MS_PER_KWH = 3_600_000_000.0
MAX_GAP_MS = 300_000
HEARTBEAT_SEC = 10

_running = True


def _stop(_signum, _frame):
    global _running
    _running = False


def read_props(path: str) -> dict:
    props: dict[str, str] = {}
    try:
        with open(path, "r", encoding="utf-8") as fh:
            for line in fh:
                line = line.strip()
                if not line or line.startswith(("#", "!")) or "=" not in line:
                    continue
                key, value = line.split("=", 1)
                props[key.strip()] = value.strip()
    except OSError:
        pass
    return props


def prop_float(props: dict, key: str, default: float) -> float:
    try:
        return float(props.get(key, default))
    except (TypeError, ValueError):
        return default


def prop_int(props: dict, key: str, default: int) -> int:
    try:
        return int(float(props.get(key, default)))
    except (TypeError, ValueError):
        return default


def read_cpu_jiffies() -> tuple[int, int] | None:
    """Return (total, idle) jiffies from the aggregate `cpu` line of /proc/stat."""
    try:
        with open("/proc/stat", "r", encoding="utf-8") as fh:
            line = fh.readline()
    except OSError:
        return None
    if not line.startswith("cpu "):
        return None
    parts = line.split()[1:]
    try:
        values = [int(p) for p in parts]
    except ValueError:
        return None
    if len(values) < 4:
        return None
    total = sum(values)
    idle = values[3] + (values[4] if len(values) > 4 else 0)
    return total, idle


class Meter:
    def __init__(self, status_dir: str, props: dict):
        self.status_dir = status_dir
        self.file = os.path.join(status_dir, "host-energy.json")
        self.history_file = os.path.join(status_dir, "host-energy-history.jsonl")
        self.history_days = max(1, prop_int(props, "statusHistoryDays", 30))

        self.cpu_tdp = max(1.0, prop_float(props, "statusPowerCpuTdpW", 0.0))
        self.cpu_idle = max(0.0, min(prop_float(props, "statusPowerCpuIdleW", 0.0), self.cpu_tdp))
        self.platform_w = max(0.0, prop_float(props, "statusPowerPlatformW", 0.0))
        self.psu_eff = max(0.3, min(1.0, prop_float(props, "statusPowerPsuEfficiency", 0.85)))

        now = int(time.time() * 1000)
        self.day = date.today().isoformat()
        self.month = date.today().strftime("%Y-%m")
        self.day_kwh = 0.0
        self.month_kwh = 0.0
        self.start_ms = now
        self.last_update_ms = 0
        self.last_heartbeat_ms = 0

    def wall_watts(self, system_cpu_percent: float) -> float:
        load = max(0.0, min(1.0, system_cpu_percent / 100.0))
        cpu_w = self.cpu_idle + (self.cpu_tdp - self.cpu_idle) * load
        return (cpu_w + self.platform_w) / self.psu_eff

    def roll(self, now_ms: int) -> None:
        today = datetime.fromtimestamp(now_ms / 1000.0).date()
        if today.isoformat() != self.day:
            self.archive_day()
            self.day = today.isoformat()
            self.day_kwh = 0.0
        this_month = today.strftime("%Y-%m")
        if this_month != self.month:
            self.month = this_month
            self.month_kwh = 0.0

    def update(self, watts: float, now_ms: int) -> None:
        self.roll(now_ms)
        if self.last_update_ms > 0:
            dt = now_ms - self.last_update_ms
            if 0 < dt <= MAX_GAP_MS and watts > 0:
                kwh = watts * dt / MS_PER_KWH
                self.day_kwh += kwh
                self.month_kwh += kwh
        else:
            self.start_ms = now_ms
        self.last_update_ms = now_ms
        if now_ms - self.last_heartbeat_ms >= HEARTBEAT_SEC * 1000:
            self.write_heartbeat(now_ms)

    def write_heartbeat(self, now_ms: int) -> None:
        self.last_heartbeat_ms = now_ms
        payload = {
            "source": "timesmp-meter",
            "day": self.day,
            "month": self.month,
            "dayKwh": round(self.day_kwh, 6),
            "monthKwh": round(self.month_kwh, 6),
            "startMs": self.start_ms,
            "savedAt": now_ms,
            "sampleMs": now_ms,
        }
        _atomic_write(self.file, json.dumps(payload))

    def archive_day(self) -> None:
        rows = self._read_history()
        replaced = False
        for row in rows:
            if row.get("day") == self.day:
                row["kwh"] = round(self.day_kwh, 6)
                replaced = True
                break
        if not replaced:
            rows.append({"day": self.day, "kwh": round(self.day_kwh, 6)})
        # keep the last `history_days` calendar days
        keep: list[dict] = []
        for row in rows:
            if row.get("day", "") >= _cutoff(self.history_days):
                keep.append(row)
        body = "".join(json.dumps(r) + "\n" for r in keep)
        try:
            with open(self.history_file, "w", encoding="utf-8") as fh:
                fh.write(body)
        except OSError as exc:
            print(f"[meter] could not write history: {exc}", file=sys.stderr)

    def _read_history(self) -> list[dict]:
        rows: list[dict] = []
        try:
            with open(self.history_file, "r", encoding="utf-8") as fh:
                for line in fh:
                    line = line.strip()
                    if not line:
                        continue
                    try:
                        rows.append(json.loads(line))
                    except json.JSONDecodeError:
                        continue
        except OSError:
            pass
        return rows

    def flush(self, now_ms: int) -> None:
        self.write_heartbeat(now_ms)


def _cutoff(days: int) -> str:
    from datetime import timedelta

    return (date.today() - timedelta(days=days)).isoformat()


def _atomic_write(path: str, text: str) -> None:
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    tmp = path + ".tmp"
    try:
        with open(tmp, "w", encoding="utf-8") as fh:
            fh.write(text)
        os.replace(tmp, path)
    except OSError as exc:
        print(f"[meter] could not write {path}: {exc}", file=sys.stderr)


def main() -> int:
    parser = argparse.ArgumentParser(description="Time SMP host power meter")
    parser.add_argument("--dir", default="config/timesmp/status",
                        help="mod status dir (host-energy.json lives here)")
    parser.add_argument("--config", default="config/timesmp/timesmp.properties",
                        help="mod config file with statusPower* keys")
    parser.add_argument("--interval", type=float, default=1.0, help="sample period (seconds)")
    args = parser.parse_args()

    props = read_props(args.config)
    if props and props.get("statusPowerEnabled", "true").strip().lower() in ("false", "0", "no"):
        print("[meter] statusPowerEnabled=false; not metering")
        return 0

    signal.signal(signal.SIGTERM, _stop)
    signal.signal(signal.SIGINT, _stop)

    meter = Meter(args.dir, props)
    print(f"[meter] started: dir={args.dir} tdp={meter.cpu_tdp}W idle={meter.cpu_idle}W "
          f"platform={meter.platform_w}W eff={meter.psu_eff}", flush=True)

    last = read_cpu_jiffies()
    while _running:
        time.sleep(max(0.2, args.interval))
        now_ms = int(time.time() * 1000)
        cur = read_cpu_jiffies()
        cpu_percent = 0.0
        if last is not None and cur is not None:
            dt_total = cur[0] - last[0]
            dt_idle = cur[1] - last[1]
            if dt_total > 0:
                cpu_percent = max(0.0, min(100.0, (dt_total - dt_idle) * 100.0 / dt_total))
        last = cur
        meter.update(meter.wall_watts(cpu_percent), now_ms)

    meter.flush(int(time.time() * 1000))
    print("[meter] stopped", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
