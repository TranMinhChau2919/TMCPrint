#!/bin/bash
# Mở app trên máy ảo ở chế độ sáng và tối, báo lỗi nếu app bị văng.
set -e
adb install -r TMCPrint.apk
adb logcat -c
check() {
  sleep 5
  if adb logcat -d | grep -A25 "FATAL EXCEPTION"; then echo "CRASH: $1"; exit 1; fi
  adb shell pidof vn.inhaimat > /dev/null || { echo "NOT RUNNING: $1"; exit 1; }
  echo "OK: $1"
}
# Bấm vào chữ trên màn hình, cuộn xuống tới khi thấy.
press() {
  for _ in 1 2 3 4 5 6 7 8; do
    adb shell uiautomator dump /sdcard/u.xml > /dev/null
    B=$(adb shell cat /sdcard/u.xml | grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]' | tr -c '0-9' ' ')
    set -- "$1" $B
    if [ -n "$5" ]; then adb shell input tap $((($2+$4)/2)) $((($3+$5)/2)); return; fi
    adb shell input swipe 160 420 160 120 300
  done
  echo "NOT RUNNING: khong thay $1"; exit 1
}
adb shell am start -W -n vn.inhaimat/.MainActivity
check "mo app"
adb shell cmd uimode night yes; check "chuyen toi"
adb shell cmd uimode night no; check "chuyen sang"
for t in "Scan" "Công cụ" "Cài đặt"; do press "$t"; check "tab $t"; done
press "Tối"; check "nut Toi"
