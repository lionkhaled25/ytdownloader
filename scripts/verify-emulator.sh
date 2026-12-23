#!/usr/bin/env bash
# التحقق على الإيميوليتور: هل محرك JavaScript بيشتغل جوه أندرويد، وهل التحميل بيكمل؟
set -x

adb wait-for-device
for i in $(seq 1 90); do
  b=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
  [ "$b" = "1" ] && break
  sleep 2
done
sleep 5

adb install -r app/build/outputs/apk/debug/app-x86_64-debug.apk || exit 1
adb shell am start -n com.example.ytdl/.MainActivity
sleep 20

tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > /tmp/ui.xml
  B=$(grep -o "text=\"$1\"[^>]*" /tmp/ui.xml | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1)
  echo "bounds for $1: $B"
  if [ -z "$B" ]; then
    return 1
  fi
  set -- $(echo "$B" | tr -dc '0-9,' | tr ',' ' ')
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  return 0
}

# 1) الإعدادات: لازم يبان "محرك JavaScript: متاح"
tap_text "الإعدادات"
sleep 4
adb shell input swipe 540 1800 540 900 300
sleep 2
adb exec-out screencap -p > settings.png

# 2) تحميل حقيقي من شاشة المشاركة
adb shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "https://www.youtube.com/watch?v=dQw4w9WgXcQ" \
  -n com.example.ytdl/.ShareActivity
sleep 10
adb exec-out screencap -p > share.png
tap_text "تحميل"
sleep 15
adb exec-out screencap -p > download1.png
sleep 45
adb exec-out screencap -p > download2.png

# 3) اللوج
adb logcat -d > logcat.txt 2>/dev/null || true
grep -iE "ytdl|youtube|quickjs|python|js runtime|error" logcat.txt | tail -200 > applog.txt 2>/dev/null || true
ls -la ./*.png ./*.txt 2>/dev/null || true
