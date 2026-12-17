#!/usr/bin/env python3
"""ยิงเช็คเซิร์ฟเวอร์ Minecraft ผ่าน Server List Ping (SLP)

อ่านที่อยู่จาก monitor.json แล้วเขียน status.json ให้เว็บอ่าน
วัด ping ได้สองค่า:

  ping_ms        เวลาที่ใช้ไปกลับของ TCP handshake (จากเครื่องที่รันสคริปต์)
  status_ms      เวลาที่ใช้ไปกลับของ ping packet ในโปรโตคอล (แม่นกว่า)

ไม่ใช้ไลบรารีภายนอก และไม่แตะเซิร์ฟเวอร์เลย — เป็นการอ่านค่าแบบที่หน้า
Multiplayer ของเกมทำอยู่แล้ว

    python3 tools/ping.py            # เขียน status.json
    python3 tools/ping.py --print    # แสดงผลเฉย ๆ ไม่เขียนไฟล์
"""

from __future__ import annotations

import json
import os
import re
import socket
import struct
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / "monitor.json"
OUTPUT = ROOT / "status.json"


# ---------------------------------------------------------------- protocol


def varint(value: int) -> bytes:
    """VarInt แบบไมน์คราฟต์: 7 บิตต่อไบต์, บิตสูงเป็นตัวบอกว่ามีต่อ"""
    out = bytearray()
    while True:
        chunk = value & 0x7F
        value >>= 7
        if value:
            out.append(chunk | 0x80)
        else:
            out.append(chunk)
            return bytes(out)


def read_varint(sock: socket.socket) -> int:
    value = 0
    shift = 0
    while True:
        raw = sock.recv(1)
        if not raw:
            raise EOFError("เซิร์ฟเวอร์ปิดการเชื่อมต่อระหว่างอ่าน VarInt")
        value |= (raw[0] & 0x7F) << shift
        if not raw[0] & 0x80:
            return value
        shift += 7
        if shift > 35:
            raise ValueError("VarInt ยาวเกินกว่าที่โปรโตคอลกำหนด")


def read_exact(sock: socket.socket, size: int) -> bytes:
    buf = bytearray()
    while len(buf) < size:
        chunk = sock.recv(size - len(buf))
        if not chunk:
            raise EOFError(f"ได้ข้อมูล {len(buf)}/{size} ไบต์แล้วขาด")
        buf += chunk
    return bytes(buf)


def read_string(sock: socket.socket) -> str:
    """สตริงในโปรโตคอลมี VarInt บอกความยาวนำหน้าเสมอ

    นี่คือจุดที่ตัวอ่านแบบง่ายพลาด: ถ้าคิดว่าความยาวไบต์ของแพ็กเก็ตคือ
    ความยาวของ JSON จะได้ข้อมูลปนขยะมาด้วย
    """
    return read_exact(sock, read_varint(sock)).decode("utf-8")


def handshake_payload(host: str, port: int, protocol: int) -> bytes:
    host_bytes = host.encode("utf-8")
    return (
        varint(0x00)
        + varint(protocol)
        + varint(len(host_bytes))
        + host_bytes
        + struct.pack(">H", port)
        + varint(1)  # next state: 1 = status
    )


def ping(host: str, port: int, protocol: int, timeout: float) -> dict:
    tcp_start = time.perf_counter()
    sock = socket.create_connection((host, port), timeout=timeout)
    try:
        tcp_ms = (time.perf_counter() - tcp_start) * 1000

        payload = handshake_payload(host, port, protocol)
        sock.sendall(varint(len(payload)) + payload)
        sock.sendall(varint(1) + varint(0x00))  # request

        # แพ็กเก็ตเดียว: id + JSON
        read_varint(sock)  # ความยาวแพ็กเก็ต (ไม่ต้องใช้)
        packet_id = read_varint(sock)
        if packet_id != 0x00:
            raise ValueError(f"ได้แพ็กเก็ตผิดชนิด: 0x{packet_id:02x}")
        status = json.loads(read_string(sock))

        # ping/pong: ส่ง payload เดิมกลับมา วัดเวลาจริงของโปรโตคอล
        nonce = struct.pack(">q", int(time.time() * 1000))
        pong_body = varint(0x01) + nonce
        rtt_start = time.perf_counter()
        sock.sendall(varint(len(pong_body)) + pong_body)
        read_varint(sock)
        if read_varint(sock) != 0x01:
            raise ValueError("ไม่ได้ pong กลับมา")
        read_exact(sock, 8)
        status_ms = (time.perf_counter() - rtt_start) * 1000

        players = status.get("players") or {}
        version = status.get("version") or {}
        sample = [
            entry.get("name")
            for entry in (players.get("sample") or [])
            if isinstance(entry, dict) and entry.get("name")
        ]

        return {
            "online": True,
            "players_online": players.get("online"),
            "players_max": players.get("max"),
            "player_sample": sample[:12],
            "version": version.get("name"),
            "protocol": version.get("protocol"),
            "motd": flatten_motd(status.get("description")),
            "ping_ms": round(tcp_ms, 1),
            "status_ms": round(status_ms, 1),
        }
    finally:
        sock.close()


def flatten_motd(description) -> str:
    """MOTD มีได้ทั้งสตริงเปล่า ๆ และ component ที่ซ้อนกัน"""
    if description is None:
        return ""
    if isinstance(description, str):
        return description
    if isinstance(description, dict):
        text = description.get("text") or ""
        for extra in description.get("extra") or []:
            text += flatten_motd(extra)
        return text
    if isinstance(description, list):
        return "".join(flatten_motd(item) for item in description)
    return str(description)


# ---------------------------------------------------------------- output


def load_config() -> dict:
    if not CONFIG.exists():
        raise SystemExit(f"ไม่พบ {CONFIG.name} — ต้องมีที่อยู่เซิร์ฟเวอร์ก่อน")
    return json.loads(CONFIG.read_text(encoding="utf-8"))


def write_atomically(path: Path, data: dict) -> None:
    temp = path.with_suffix(".json.tmp")
    temp.write_text(
        json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    os.replace(temp, path)  # เขียนทับแบบ atomic ไม่มีไฟล์ครึ่ง ๆ กลาง ๆ


# ------------------------------------------------------------ html render


def relative_time(then: int, now: int) -> str:
    delta = max(0, now - then)
    if delta < 60:
        return f"{delta} วินาทีที่แล้ว"
    if delta < 3600:
        return f"{delta // 60} นาทีที่แล้ว"
    if delta < 86400:
        return f"{delta // 3600} ชั่วโมงที่แล้ว"
    return f"{delta // 86400} วันที่แล้ว"


def esc(text: str) -> str:
    return (
        text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace('"', "&quot;")
    )


def indent_block(text: str, depth: int) -> str:
    """ย่อหน้าทั้งบล็อกให้ตรงระดับ marker ที่ล้อมอยู่ — ตัดย่อหน้าเดิมก่อน"""
    pad = "\t" * depth
    return "\n".join(
        pad + line.lstrip("\t") if line.strip() else line
        for line in text.splitlines()
    )


def render_panel(record: dict, now: int) -> str:
    """สร้าง HTML ของกล่องสถานะ — แทนที่ระหว่าง marker ทั้งคู่

    ไม่มี JavaScript: ค่าที่เห็นคือค่าที่เขียนไว้ตอนรันสคริปต์
    """
    online = bool(record.get("online"))
    state = "online" if online else "offline"
    checked_at = record.get("checked_at")
    when = relative_time(checked_at, now) if checked_at else "ยังไม่เคยเช็ค"

    if online:
        title = "ออนไลน์"
        players = record.get("players_online")
        max_players = record.get("players_max")
        count = f"{players}/{max_players}" if players is not None else "ไม่ทราบ"
        ping_ms = record.get("status_ms") or record.get("ping_ms")
        ping_text = f"{ping_ms:.0f} ms" if ping_ms is not None else "ไม่ทราบ"
        version = record.get("version") or "?"
        sample = record.get("player_sample") or []

        rows = [
            ("ผู้เล่น", count),
            ("ping", ping_text),
            ("เวอร์ชัน", esc(str(version))),
        ]
        names = ""
        if sample:
            names = (
                '<p class="status-names">กำลังเล่น: '
                + ", ".join(esc(n) for n in sample)
                + "</p>"
            )
        body = '<dl class="status-grid">' + "".join(
            f"<dt>{esc(k)}</dt><dd>{v}</dd>" for k, v in rows
        ) + "</dl>" + names
        note = f"เช็คล่าสุด {when}"
    else:
        title = "ออฟไลน์"
        reason = record.get("error") or "เซิร์ฟเวอร์ไม่ตอบ"
        body = f'<p class="status-why">ไม่ตอบสนอง: {esc(str(reason))}</p>'
        note = f"ลองล่าสุด {when}"

    return (
        f'<div class="status-panel {state}">\n'
        f'\t\t\t<p class="status-head">\n'
        f'\t\t\t\t<span class="dot" aria-hidden="true"></span>\n'
        f"\t\t\t\t<strong>{title}</strong>\n"
        f'\t\t\t\t<span class="status-note">— {note}</span>\n'
        f"\t\t\t</p>\n"
        f"\t\t\t{body}\n"
        f"\t\t</div>"
    )


def render_page(record: dict, now: int) -> bool:
    """แทนที่ระหว่าง marker ในทุกหน้าที่มี marker คืน True ถ้ามีการแก้ไฟล์

    หน้าหลักกับหน้า /join/ ต่างก็มีที่อยู่และกล่องสถานะ ถ้าเขียนแค่หน้าแรก
    หน้า /join/ จะค้างค่าที่ build ไว้ตลอดไป
    """
    address = f'{esc(record["address"])}:{record["port"]}'
    changed = False
    found = False

    for page in sorted(ROOT.rglob("index.html")):
        if ".git" in page.parts:
            continue
        html = page.read_text(encoding="utf-8")

        panel_marker = re.compile(
            r"(<!-- MONITOR:panel:start -->).*?(<!-- MONITOR:panel:end -->)", re.S
        )
        ip_marker = re.compile(
            r"(<!-- MONITOR:ip:start -->).*?(<!-- MONITOR:ip:end -->)", re.S
        )

        if not panel_marker.search(html) and not ip_marker.search(html):
            continue

        found = True
        original = html
        if panel_marker.search(html):
            html = panel_marker.sub(
                lambda m: f"{m.group(1)}\n{indent_block(render_panel(record, now), 2)}\n\t\t{m.group(2)}",
                html,
            )
        if ip_marker.search(html):
            html = ip_marker.sub(
                lambda m: (
                    f'{m.group(1)}\n\t\t\t\t<span class="address">{address}</span>\n'
                    f"\t\t\t\t{m.group(2)}"
                ),
                html,
            )

        if html == original:
            continue

        # canonical/sitemap ไม่ต้องแตะ — เวลาที่แก้อยู่ใน status.json อยู่แล้ว
        temp = page.with_suffix(".html.tmp")
        temp.write_text(html, encoding="utf-8")
        os.replace(temp, page)
        changed = True

    if not found:
        print(
            "warning: ไม่พบ MONITOR marker ในหน้าใดเลย — ข้ามการเขียนหน้า",
            file=sys.stderr,
        )
    return changed


def main() -> int:
    config = load_config()
    host = (config.get("address") or "").strip()
    if not host:
        raise SystemExit("monitor.json ไม่มีค่า address")

    port = int(config.get("port") or 25565)
    protocol = int(config.get("protocol") or 769)
    timeout = float(config.get("timeout") or 8)

    checked_at = int(time.time())
    record = {
        "address": host,
        "port": port,
        "checked_at": checked_at,
        "checked_at_iso": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(checked_at)),
    }

    try:
        record.update(ping(host, port, protocol, timeout))
    except (OSError, EOFError, ValueError, json.JSONDecodeError) as err:
        record.update(
            {
                "online": False,
                "error": f"{type(err).__name__}: {err}",
                "players_online": None,
                "players_max": None,
                "player_sample": [],
                "ping_ms": None,
                "status_ms": None,
            }
        )

    if "--print" in sys.argv:
        print(json.dumps(record, ensure_ascii=False, indent=2))
        return 0

    write_atomically(OUTPUT, record)

    now = int(time.time())
    if "--no-html" not in sys.argv:
        render_page(record, now)

    state = "ออนไลน์" if record["online"] else "ออฟไลน์"
    players = record.get("players_online")
    ping_ms = record.get("status_ms") or record.get("ping_ms")
    detail = f"{players} ผู้เล่น" if players is not None else "-"
    ms = f"{ping_ms} ms" if ping_ms is not None else "-"
    print(f"{host}:{port} -> {state} · {detail} · {ms}")
    return 0 if record["online"] else 1


if __name__ == "__main__":
    sys.exit(main())
