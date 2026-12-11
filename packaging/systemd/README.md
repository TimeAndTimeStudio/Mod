# Time SMP host power meter (24/7 energy metering)

The Minecraft server's own meter (`EnergyMeter`) only accumulates kWh while the
JVM is ticking, so the dashboard's `power`/`energy.csv` history stops growing
whenever the server is stopped, restarting, or paused for being empty.

`tools/meter.py` + `packaging/systemd/timesmp-meter.service` move the sampling
**out of the JVM**: a small system service reads `/proc/stat`, applies the same
`PowerModel` formula and `EnergyMeter` accumulation, and keeps writing energy
24/7 — including while Minecraft is down. The machine must be powered on
(metering a powered-off host is impossible, and not requested).

## Files written

With `--dir config/timesmp/status`:

| File | Purpose |
|---|---|
| `host-energy.json` | current `day`/`month` kWh + totals + a `sampleMs` heartbeat |
| `host-energy-history.jsonl` | one `{"day","kwh"}` row per completed day (pruned to `statusHistoryDays`) |

The mod detects a **fresh heartbeat** (`sampleMs` within 120 s) and then treats
the sampler as the single source of truth: it skips its own
`EnergyMeter.update`/`flush` (no double-counting) and serves `host-energy*`
through `/api/power` and `/api/energy.csv`. If the service stops, the mod falls
back to its in-process meter automatically.

## Install (needs root)

```sh
sudo cp packaging/systemd/timesmp-meter.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now timesmp-meter.service
systemctl status timesmp-meter.service
journalctl -u timesmp-meter.service -n 20
```

Adjust the paths in the unit if the repo or server live elsewhere. Config is
read from `statusPowerEnabled`, `statusPowerCpuTdpW`, `statusPowerCpuIdleW`,
`statusPowerPlatformW`, `statusPowerPsuEfficiency` and `statusHistoryDays` in
`timesmp.properties`; if `statusPowerEnabled=false` the sampler exits 0.
