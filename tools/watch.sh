#!/usr/bin/env bash
# วนยิงเช็คเป็นระยะ แล้ว commit/push ให้เว็บอัปเดตเอง
#
#   tools/watch.sh                 # ทุก 120 วินาที
#   tools/watch.sh 60              # ทุก 60 วินาที
#
# ใช้เมื่อรันบนเครื่องที่มี repo นี้อยู่ (เช่นเครื่องเซิร์ฟเวอร์เอง)
# ถ้าใช้ GitHub Actions อยู่แล้ว ไม่ต้องรันตัวนี้
set -euo pipefail

cd "$(dirname "$0")/.."
INTERVAL="${1:-120}"

echo "เริ่ม monitor ทุก ${INTERVAL}s — กด Ctrl+C เพื่อหยุด"
while true; do
	if python3 tools/status.py; then
		if ! git diff --quiet -- '*.html' status.json; then
			git add -- '*.html' status.json
			git commit -q -m "monitor: refresh server status $(date -u +%Y-%m-%dT%H:%MZ)"
			git push -q && echo "  pushed"
		fi
	fi
	sleep "$INTERVAL"
done
