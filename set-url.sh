#!/usr/bin/env bash
# เปลี่ยน URL ฐานของเว็บทั้งชุดในที่เดียว
# ใช้เมื่อย้ายจาก github.io ไปโดเมนของตัวเอง หรือเปลี่ยนชื่อ repo
#
#   ./set-url.sh https://smp.example.com/
#
# ต้องมี / ปิดท้าย ไม่งั้น sitemap กับ og:image จะประกอบ URL ผิด
# URL ปัจจุบันอ่านจาก <link rel="canonical"> เสมอ — ไม่มีการฝังค่าตายตัว
# จึงเรียกซ้ำได้ไม่จำกัดจำนวนครั้ง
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

# ฐานปัจจุบัน = ค่าของ canonical ใน index.html
OLD=$(sed -n 's|.*<link rel="canonical" href="\([^"]*\)">.*|\1|p' index.html | head -1)

if [ -z "$OLD" ]; then
	echo "error: อ่าน canonical จาก index.html ไม่ได้" >&2
	exit 1
fi

if [ "$OLD" = "$NEW" ]; then
	echo "URL นี้เป็นค่าเดิมอยู่แล้ว: $OLD"
	exit 0
fi

case "$NEW" in
	"$OLD"*) ;;
	*) echo "note: URL ใหม่ไม่ได้ขึ้นต้นด้วยของเดิม — จะเขียนทับทั้งค่า" ;;
esac

files=$(grep -rl -- "$OLD" *.html robots.txt sitemap.xml manifest.webmanifest 2>/dev/null || true)
if [ -z "$files" ]; then
	echo "error: ไม่พบ '$OLD' ในไฟล์ใดเลย" >&2
	exit 1
fi

for f in $files; do
	sed -i "s|$OLD|$NEW|g" "$f"
	echo "updated $f"
done

echo
echo "ตรวจอีกครั้ง:"
grep -oh 'https://[^"<> ]*' index.html sitemap.xml robots.txt | sort -u | sed 's/^/  /'
