#!/bin/bash
# التحقق على الإيميوليتور: هل محرك JavaScript بيشتغل جوه أندرويد، وهل التحميل بيكمل؟
set -x

# لو أي خطوة فشلت، بنسحب اللوج قبل الخروج عشان نعرف السبب
cleanup() {
  adb logcat -d > logcat.txt 2>/dev/null || true
  adb shell dumpsys activity activities > activities.txt 2>/dev/null || true
}
trap cleanup EXIT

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

# بيدوس على أول عنصر نصه مطابق بالظبط، وبيرجّع 1 لو مش لاقيه
tap_text() {
  dump_ui
  B=$(grep -o "text=\"$1\"[^>]*" /tmp/ui.xml \
      | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' \
      | head -1)
  echo "bounds for [$1]: $B"
  if [ -z "$B" ]; then
    return 1
  fi
  X1=$(echo "$B" | cut -d' ' -f1)
  Y1=$(echo "$B" | cut -d' ' -f2)
  X2=$(echo "$B" | cut -d' ' -f3)
  Y2=$(echo "$B" | cut -d' ' -f4)
  adb shell input tap $(( (X1 + X2) / 2 )) $(( (Y1 + Y2) / 2 ))
  return 0
}

# 0) إذن الإشعارات بيغطي الشاشة أول مرة
tap_text "ALLOW" || tap_text "Allow" || true
sleep 3

# 1) الإعدادات: لازم يبان "محرك JavaScript: متاح"
tap_text "الإعدادات"
sleep 5
SIZE=$(adb shell wm size | tr -d '\r' | sed 's/.*: //')
W=$(echo "$SIZE" | cut -dx -f1)
H=$(echo "$SIZE" | cut -dx -f2)
echo "screen $W x $H"
adb shell input swipe $(( W / 2 )) $(( H * 3 / 4 )) $(( W / 2 )) $(( H / 3 )) 300
sleep 2
adb shell input swipe $(( W / 2 )) $(( H * 3 / 4 )) $(( W / 2 )) $(( H / 3 )) 300
sleep 2
adb exec-out screencap -p > settings.png

dump_ui
if grep -q 'محرك JavaScript: متاح' /tmp/ui.xml; then
  echo "JS_RUNTIME_OK"
else
  echo "JS_RUNTIME_UNAVAILABLE"
  grep -o 'محرك JavaScript[^\\]*' /tmp/ui.xml | head -3
  exit 1
fi

# 2) التبويبات: الشريط تحت لازم يفضل ظاهر في كل تبويب
i=0
for t in "التحميلات" "السجل" "الإعدادات" "الرئيسية"; do
  i=$((i+1))
  tap_text "$t" || true
  sleep 3
  dump_ui
  if grep -q 'text="الرئيسية"' /tmp/ui.xml; then
    echo "BAR_OK tab$i"
  else
    echo "BAR_MISSING tab$i"
    exit 1
  fi
  adb exec-out screencap -p > "tab$i.png"
done

# 2b) الرجوع من تبويب مش الرئيسية لازم يرجّع للرئيسية، مش يقفل التطبيق
tap_text "السجل" || true
sleep 2
adb shell input keyevent 4
sleep 3
RESUMED=$(adb shell dumpsys activity activities | grep -m1 mResumedActivity)
echo "resumed: $RESUMED"
case "$RESUMED" in
  *com.example.ytdl*) echo "BACK_OK" ;;
  *) echo "BACK_FAILED"; exit 1 ;;
esac
adb exec-out screencap -p > back.png

# 3) تحميل حقيقي من شاشة المشاركة
adb shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "https://www.youtube.com/watch?v=dQw4w9WgXcQ" \
  -n com.example.ytdl/.ShareActivity
sleep 12
adb exec-out screencap -p > share.png
tap_text "تحميل"
sleep 20
adb exec-out screencap -p > download1.png
sleep 45
adb exec-out screencap -p > download2.png

# 3) اللوج
adb logcat -d > logcat.txt 2>/dev/null || true
grep -iE "ytdl|youtube|quickjs|python|js runtime|Exception" logcat.txt | tail -300 > applog.txt 2>/dev/null || true
ls -la ./*.png ./*.txt 2>/dev/null || true
