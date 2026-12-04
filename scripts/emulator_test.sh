#!/usr/bin/env bash
# Emülatörde uygulamayı açar, izinleri verir, arka plan modunu başlatır ve sonucu loga yazar.
set -u
APP=com.bilsem.cift_ses
APK=build/app/outputs/flutter-apk/app-debug.apk

dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1; }

show() {  # ekrandaki yazıları listeler
  dump
  python3 - <<'PY'
import re
x=open('ui.xml',encoding='utf-8').read()
seen=[]
for m in re.finditer(r'<node [^>]*>',x):
    n=m.group(0)
    t=re.search(r' text="([^"]*)"',n); d=re.search(r' content-desc="([^"]*)"',n)
    for v in (t and t.group(1), d and d.group(1)):
        if v and v not in seen: seen.append(v)
for v in seen: print('   |', v.replace('&#10;',' / '))
PY
}

tap() {  # $1: yazı/açıklama/id içinde geçen metin; bulursa dokunur
  dump
  python3 - "$1" > /tmp/xy <<'PY'
import re,sys
key=sys.argv[1].lower()
x=open('ui.xml',encoding='utf-8').read()
for m in re.finditer(r'<node [^>]*>',x):
    n=m.group(0)
    if key in n.lower():
        b=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]',n)
        if b:
            a=list(map(int,b.groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
PY
  if [ -s /tmp/xy ]; then adb shell input tap $(cat /tmp/xy); echo "dokunuldu: $1"; return 0; fi
  echo "BULUNAMADI: $1"; return 1
}

echo "== Kurulum =="
adb install -r "$APK"
adb shell pm grant $APP android.permission.RECORD_AUDIO
adb shell pm grant $APP android.permission.POST_NOTIFICATIONS
adb logcat -c
adb shell am start -n $APP/.MainActivity
sleep 12
echo "== 1. Açılış ekranı =="; show
adb exec-out screencap -p > ekran1.png

echo "== 2. İlk çıkışı seç =="
tap "Telefon hoparlörü" || tap "Diğer"
sleep 1
echo "== 3. Arka plan modunu başlat =="
tap "Telefonun sesini yakala"
sleep 4
echo "-- sistem iznine bakılıyor --"; show
tap "Start now" || tap "Şimdi başlat" || tap "button_start" || tap "Başlat"
sleep 6
echo "== 4. Sonuç ekranı =="; show
adb exec-out screencap -p > ekran2.png

echo "== 5. Servis çalışıyor mu? =="
adb shell dumpsys activity services $APP | grep -E "ServiceRecord|isForeground|foregroundServiceType" | head
adb logcat -d > logcat.txt
echo "== 6. İlgili log satırları =="
grep -E "CaptureService|AudioRecord|AudioPlaybackCapture|MediaProjection|AudioTrack" logcat.txt | grep -i -E "error|exception|fail|denied|start" | head -20

if grep -q "FATAL EXCEPTION" logcat.txt; then
  echo "== ÇÖKME VAR =="; grep -A25 "FATAL EXCEPTION" logcat.txt; exit 1
fi
echo "Çökme yok"
