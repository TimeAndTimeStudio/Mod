#!/usr/bin/env bash
# เปลี่ยน URL ฐานของเว็บทั้งชุดในที่เดียว
# ใช้เมื่อย้ายจาก github.io ไปโดเมนของตัวเอง หรือเปลี่ยนชื่อ repo
#
#   ./set-url.sh https://smp.example.com/
#
# ต้องมี / ปิดท้าย ไม่งั้น sitemap กับ og:image จะประกอบ URL ผิด
set -euo pipefail

if [ $# -ne 1 ]; then
	echo "usage: $0 https://example.com/" >&2
	exit 2
fi

NEW="$1"
case "$NEW" in
	*/) ;;
	*) echo "error: ต้องปิดท้ายด้วย / (ได้: $NEW)" >&2; exit 2 ;;
esac

cd "$(dirname "$0")"
OLD='https://timeandtimestudio.github.io/TimeSMP-OpenWorld/'

files=$(grep -rl -- "$OLD" index.html robots.txt sitemap.xml 2>/dev/null || true)
if [ -z "$files" ]; then
	# เรียกซ้ำหลังเปลี่ยนไปแล้ว: ค้นหา URL ฐานปัจจุบันจาก canonical แทน
	OLD=$(grep -o 'https://[^"]*TimeSMP[^"]*/\|href="https://[^"]*/"' index.html | head -1 | sed 's/^href="//; s/"$//')
	echo "ไม่พบ URL เดิมที่รู้จัก (ฐานปัจจุบัน: ${OLD:-ไม่ทราบ})" >&2
	exit 1
fi

for f in $files; do
	sed -i "s|$OLD|$NEW|g" "$f"
	echo "updated $f"
done

echo
echo "ตรวจอีกครั้ง:"
grep -oh 'https://[^"<> ]*' index.html sitemap.xml robots.txt | sort -u | sed 's/^/  /'
