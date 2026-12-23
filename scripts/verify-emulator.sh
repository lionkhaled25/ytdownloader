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
sleep 25

dump_ui() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > /tmp/ui.xml 2>/dev/null
}

# بيرجع إحداثيات نص معين، وبياخد آخر تطابق (الأزرار تحت)
bounds_of() {
  dump_ui
  grep -o "text=\"$1\"[^>]*" /tmp/ui.xml \
    | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | tail -"${2:-1}" | head -1
}

tap_text() {
  B=$(bounds_of "$1" "${2:-1}")
  echo "bounds for $1: $B"
  if [ -z "$B" ]; then
    return 1
  fi
  set -- $(echo "$B" | tr -dc '0-9,' | tr ',' ' ')
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  return 0
}

# 0) إذن الإشعارات بيغطي الشاشة أول مرة
tap_text "ALLOW" || tap_text "Allow" || true
sleep 3

# 1) الإعدادات: لازم يبان "محرك JavaScript: متاح"
tap_text "الإعدادات"
sleep 5
adb shell input swipe 540 1700 540 700 300
sleep 2
adb shell input swipe 540 1700 540 700 300
sleep 2
adb exec-out screencap -p > settings.png

# لازم سطر "محرك JavaScript: متاح" يبان، وإلا البناء ده مش صالح للتسليم
dump_ui
if grep -q 'text="محرك JavaScript: متاح' /tmp/ui.xml; then
  echo "JS_RUNTIME_OK"
else
  echo "JS_RUNTIME_UNAVAILABLE"
  grep -o 'text="محرك JavaScript[^"]*"' /tmp/ui.xml | head -3
  exit 1
fi

# 2) تحميل حقيقي من شاشة المشاركة
adb shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "https://www.youtube.com/watch?v=dQw4w9WgXcQ" \
  -n com.example.ytdl/.ShareActivity
sleep 12
adb exec-out screencap -p > share.png
tap_text "تحميل" 1
sleep 20
adb exec-out screencap -p > download1.png
sleep 40
adb exec-out screencap -p > download2.png
adb shell input swipe 540 500 540 1600 300
sleep 3
adb exec-out screencap -p > download3.png

# 3) اللوج
adb logcat -d > logcat.txt 2>/dev/null || true
grep -iE "ytdl|youtube|quickjs|python|js runtime|Exception" logcat.txt | tail -300 > applog.txt 2>/dev/null || true
ls -la ./*.png ./*.txt 2>/dev/null || true
