#!/bin/bash
# Mở app trên máy ảo ở chế độ sáng và tối, báo lỗi nếu app bị văng.
set -e
adb install -r TMCPrint.apk
adb logcat -c
check() {
  sleep 5
  if adb logcat -d | grep -A25 "FATAL EXCEPTION"; then echo "CRASH: $1"; exit 1; fi
  adb shell pidof vn.inhaimat > /dev/null || { echo "NOT RUNNING: $1"; exit 1; }
  adb shell dumpsys activity activities | grep -m1 -i "ResumedActivity" || true
  echo "OK: $1"
}
adb shell am start -W -n vn.inhaimat/.MainActivity
check "mo app"
adb shell cmd uimode night yes; check "chuyen toi"
adb shell uiautomator dump /sdcard/u.xml > /dev/null && adb shell cat /sdcard/u.xml | grep -o 'text="[^"]*"' | sort -u || true
adb shell cmd uimode night no; check "chuyen sang"
adb shell input swipe 160 500 160 50 200; adb shell input swipe 160 500 160 50 200; adb shell input swipe 160 500 160 50 200
sleep 2
adb shell uiautomator dump /sdcard/u.xml > /dev/null
B=$(adb shell cat /sdcard/u.xml | grep -o 'text="Tối"[^>]*bounds="[^"]*"' | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]' | tr -c '0-9' ' ')
set -- $B
[ -n "$4" ] && adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)) && check "nut Toi" || echo "khong thay nut Toi"
adb shell run-as vn.inhaimat cat shared_prefs/ui.xml || true
