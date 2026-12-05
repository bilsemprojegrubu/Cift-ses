#!/usr/bin/env bash
# Emülatörde Çift Ses'i uçtan uca dener ve her kontrolü PASS/FAIL olarak loga yazar.
set -u
APP=com.bilsem.cift_ses
TONE=test.tone.tonegen
APK=build/app/outputs/flutter-apk/app-debug.apk
TONEAPK=/tmp/tonegen/build/app/outputs/flutter-apk/app-debug.apk
FAILS=0

pass() { echo "PASS: $1"; }
fail() { echo "FAIL: $1"; FAILS=$((FAILS+1)); }

dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml ui.xml >/dev/null 2>&1; }

show() {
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

screen_has() { dump; grep -qi -- "$1" ui.xml; }

tap() {
  dump
  rm -f /tmp/xy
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

# Düğme ekranda yoksa aşağı kaydırıp tekrar dener.
tap_scroll() {
  for i in 1 2 3 4; do
    tap "$1" && return 0
    adb shell input swipe 160 500 160 150 300
    sleep 1
  done
  return 1
}

echo "== Kurulum =="
adb install -r "$APK" >/dev/null && pass "Çift Ses kuruldu" || fail "Çift Ses kurulamadı"
adb install -r "$TONEAPK" >/dev/null && pass "Ses üreten test uygulaması kuruldu" || fail "tonegen kurulamadı"
adb shell pm grant $APP android.permission.RECORD_AUDIO
adb shell pm grant $APP android.permission.POST_NOTIFICATIONS
adb logcat -c

echo "== Teşhis: sahte ikinci çıkış mümkün mü? =="
adb shell cmd audio help 2>&1 | head -40
adb shell dumpsys audio 2>&1 | grep -i -E "^ *(Devices|device)|speaker|usb|wired|headset|bluetooth|a2dp" | head -20

echo "== Başka bir uygulama ses çalıyor =="
adb shell am start -n $TONE/.MainActivity >/dev/null
sleep 6
echo "-- tonegen çalıyor mu? --"
adb shell pidof $TONE || echo "tonegen süreci YOK"
adb shell dumpsys audio 2>&1 | grep -i -E "AudioPlaybackConfiguration|state:|u/pid" | head -8
adb shell am start -n $APP/.MainActivity >/dev/null
sleep 8
echo "-- Çift Ses ekranı --"; show
adb exec-out screencap -p > ekran1.png

echo "== Arka plan modu: 1. çıkışı seç =="
tap "Telefon hoparlörü" || tap "Diğer"
sleep 1

# Yakalama turu: başlat, 12 sn bekle, en yüksek seviyeyi oku, durdur.
probe() {
  echo "== Sonda ($1): ses yakalamadan ÖNCE çalmaya başlamışsa =="
  adb shell am force-stop $TONE; sleep 2
  adb shell am start -n $TONE/.MainActivity >/dev/null; sleep ${2:-6}
  adb shell am start -n $APP/.MainActivity >/dev/null; sleep 3
  adb logcat -c
  tap "Telefonun sesini yakala"; sleep 4
  tap "Start now" || tap "Şimdi başlat" || tap "button_start" || tap "Başlat"
  sleep 10
  adb logcat -d > logcat_p1.txt
  grep -E "(E|W) CiftSes" logcat_p1.txt | cut -c1-200 | head -8
  grep -A6 "E CiftSes" logcat_p1.txt | head -14
  LA=$(grep -o "yakalanan ses seviyesi=[0-9.eE-]*" logcat_p1.txt | sed 's/.*=//' | sort -g | tail -1)
  echo "-- SONDA A [$1]: ses yakalamadan önce başlamıştı. En yüksek seviye: ${LA:-yok}"
  adb logcat -c
  adb shell am force-stop $TONE; sleep 2
  adb shell am start -n $TONE/.MainActivity >/dev/null; sleep 10
  adb shell am start -n $APP/.MainActivity >/dev/null; sleep 2
  adb logcat -d > logcat_p2.txt
  LB=$(grep -o "yakalanan ses seviyesi=[0-9.eE-]*" logcat_p2.txt | sed 's/.*=//' | sort -g | tail -1)
  echo "-- SONDA B [$1]: aynı yakalama sürerken ses yeniden başlatıldı. En yüksek seviye: ${LB:-yok}"
  python3 -c "import sys; sys.exit(0 if float('${LA:-0}')>0.01 else 1)" && echo "BİLGİ [$1]: önceden çalan ses de yakalandı" || echo "BİLGİ [$1]: ÖNCEDEN ÇALAN SES YAKALANMADI"
  python3 -c "import sys; sys.exit(0 if float('${LB:-0}')>0.01 else 1)" && pass "[$1] Ses yeniden başlayınca yakalanıyor (seviye $LB)" || fail "[$1] Ses yeniden başlayınca da yakalanmadı"
  tap "Arka plan modunu durdur"; sleep 3
}

capture_round() {
  local n=$1
  echo "== Yakalama turu $n =="
  adb shell pidof $APP >/dev/null || { fail "Tur $n: uygulama süreci yok (çökmüş)"; adb logcat -d | grep -E -A15 "Fatal signal|FATAL|ANR in" | head -40; }
  adb logcat -c
  tap "Telefonun sesini yakala"
  sleep 4
  tap "Start now" || tap "Şimdi başlat" || tap "button_start" || tap "Başlat"
  if [ "$n" = 1 ]; then
    echo "-- Sıra: ÖNCE yakalama başladı, SONRA başka uygulama ses çalmaya başlıyor --"
    adb shell am start -n $TONE/.MainActivity >/dev/null
    sleep 10
    adb shell am start -n $APP/.MainActivity >/dev/null
    sleep 3
  else
    echo "-- Sıra: başka uygulama ZATEN çalıyordu, SONRA yakalama başladı --"
    sleep 12
  fi
  echo "-- ses ilkesi / yakalama kayıtları --"
  adb shell dumpsys media.audio_policy 2>&1 | grep -i -E "submix|loopback|capture|policy mix|mix " | cut -c1-200 | head -14
  echo "-- oynatıcılar (cihaz) --"
  adb shell dumpsys audio 2>&1 | grep "AudioPlaybackConfiguration" | grep started | cut -c1-170
  if [ "$n" = 1 ]; then
    echo "-- yakalama sırasında oynatıcılar --"
    adb shell dumpsys audio 2>&1 | grep -E "AudioPlaybackConfiguration" | grep -E "started" | cut -c1-200
    echo "-- Yakalama sırasında ekran --"; show
    adb exec-out screencap -p > ekran2.png
    screen_has "Arka plan modunu durdur" && pass "Arayüz: arka plan modu açık görünüyor" || fail "Arayüz: arka plan modu açılmadı"
    screen_has "Ses yakalan" && pass "Arayüz: 'Ses yakalanıyor' yazıyor" || echo "BİLGİ: ilk 12 sn içinde arayüz 'Ses yakalanıyor' demedi"
    adb shell dumpsys activity services $APP | grep -q "isForeground=true" && pass "Servis ön planda (arka planda çalışır)" || fail "Servis ön planda değil"
  fi
  adb logcat -d > logcat_r$n.txt
  grep -E "(E|W) CiftSes" logcat_r$n.txt | cut -c1-200 | head -5
  echo "-- ses seviyesi örnekleri (tur $n) --"
  grep -o "yakalanan ses seviyesi=[0-9.eE-]*" logcat_r$n.txt | head -8
  echo "-- ses sistemi uyarıları (tur $n) --"
  grep -E " (E|W) (AudioFlinger|AudioPolicy|AudioPolicyManager|AudioRecord|AudioTrack|RemoteSubmix|audio_hw_primary)" logcat_r$n.txt | cut -c1-200 | head -10
  local maxl
  maxl=$(grep -o "yakalanan ses seviyesi=[0-9.eE-]*" logcat_r$n.txt | sed 's/.*=//' | sort -g | tail -1)
  echo "-- Tur $n: en yüksek yakalanan ses seviyesi: ${maxl:-yok}"
  grep "CiftSes.*ayar:" logcat_r$n.txt | tail -1 | sed 's/.*CiftSes *: *//'
  echo "-- ölçüm satırları (tur $n) --"
  grep "CiftSes.*gecikme-olcum" logcat_r$n.txt | tail -4 | sed 's/.*CiftSes *: */   /'
  python3 - logcat_r$n.txt "$n" <<'PY' && pass "Tur $n: ölçülen ek gecikme eskisinden (244 ms) düşük" || fail "Tur $n: gecikme ölçülemedi ya da düşmedi"
import re,sys,statistics
t=open(sys.argv[1],encoding='utf-8',errors='ignore').read()
v=[int(x) for x in re.findall(r'gecikme-olcum=(-?\d+)',t)]
v=[x for x in v if x>=0][2:]  # ilk saniyeleri (ısınma) at
if not v: print('   ölçüm yok'); sys.exit(1)
m=statistics.median(v)
print(f'   Tur {sys.argv[2]}: ölçülen ek gecikme medyan={m} ms, en düşük={min(v)}, en yüksek={max(v)}, örnek={len(v)}')
sys.exit(0 if 0 < m < 244 else 1)
PY
  python3 -c "import sys; sys.exit(0 if float('${maxl:-0}')>0.01 else 1)" && pass "Tur $n: başka uygulamanın sesi yakalandı (seviye $maxl)" || fail "Tur $n: başka uygulamanın sesi yakalanamadı"
  local r
  r=$(grep "CiftSes.*çıkış 1:" logcat_r$n.txt | tail -1)
  echo "-- $r"
  echo "$r" | python3 -c "
import re,sys
m=re.search(r'istenen cihaz=(\d+) gerçek yönlendirilen=(\d+)',sys.stdin.read())
sys.exit(0 if m and m.group(1)==m.group(2) else 1)" && pass "Tur $n: yakalanan ses istenen çıkış cihazına yönlendirildi" || fail "Tur $n: yönlendirme istenen cihaza gitmedi"
  tap "Arka plan modunu durdur"; sleep 3
  adb shell dumpsys activity services $APP | grep -q "CaptureService" && fail "Tur $n: servis durmadı" || pass "Tur $n: servis durdu"
}

probe "taze: hiç yakalama yapılmadan önce"
adb shell am force-stop $TONE
sleep 2
capture_round 1
capture_round 2
capture_round 3
probe "sonra: yakalama turlarından sonra"
probe "UZUN: ses yakalamadan 90 sn önce başlamıştı" 90


echo "== İki çıkışa aynı anda test sesi =="
adb logcat -c
tap "Diğer"; sleep 1
tap_scroll "test sesi çal"; sleep 4
adb logcat -d > logcat2.txt
grep "CiftSes.*test sesi çıkış" logcat2.txt | sed 's/.*CiftSes *: *//'
python3 - <<'PY' && pass "Test sesi: yönlendirilebilen her çıkış istenen cihaza gitti" || fail "Test sesi: gerçek çıkış istenen cihaza gitmedi"
import re,sys
t=open('logcat2.txt',encoding='utf-8',errors='ignore').read()
m=re.findall(r'test sesi çıkış \d+: istenen cihaz=(\d+) gerçek yönlendirilen=(\d+)',t)
print('   |', m)
# Emülatörde ikinci çıkış sanal BUS cihazıdır, Android ona yönlendirmeyi kabul etmez; gerçek (hoparlör) cihazı doğrula.
ok = len(m)>=1 and any(a==b for a,b in m)
print('   | iki GERÇEK çıkış bu emülatörde yok; sadece hoparlör yönlendirmesi doğrulandı')
sys.exit(0 if ok else 1)
PY

echo "== Tema: koyu + pembe seç, uygulamayı kapatıp aç, hatırlanıyor mu =="
# Ekranın ortasındaki pikselin parlaklığı (0-255). screencap ham çıktısı: başlık + RGBA.
brightness() {
  adb exec-out screencap > shot.raw
  python3 - <<'PY'
import struct
d=open('shot.raw','rb').read()
w,h,f=struct.unpack('<III',d[:12])
hdr=16 if (len(d)-16)==w*h*4 else 12
v=[]
for yy in range(15,95,5):
  for xx in range(5,100,10):
    i=hdr+((h*yy//100)*w+(w*xx//100))*4
    v.append(int(0.299*d[i]+0.587*d[i+1]+0.114*d[i+2]))
v.sort(); print(v[len(v)//2])
PY
}
adb shell input keyevent 4; sleep 1
adb shell am start -n $APP/.MainActivity >/dev/null; sleep 3
B0=$(brightness); echo "   | önce parlaklık: $B0"
tap "Tema"; sleep 2
tap "Koyu"; sleep 1
tap "Pembe"; sleep 1
adb shell input keyevent 4; sleep 1
adb shell am force-stop $APP; sleep 2
adb shell am start -n $APP/.MainActivity >/dev/null; sleep 4
B1=$(brightness); echo "   | yeniden açıldıktan sonra parlaklık: $B1"
show
if [ -n "$B1" ] && [ "$B1" -lt 80 ] && [ "${B0:-0}" -gt 150 ]; then pass "Koyu tema seçildi ve uygulama kapatılıp açılınca hatırlandı"; else fail "Tema hatırlanmadı (önce=$B0 sonra=$B1)"; fi
tap "Tema"; sleep 2; tap "Açık"; sleep 1; adb shell input keyevent 4; sleep 1
B2=$(brightness); echo "   | açık temaya dönünce parlaklık: $B2"
[ -n "$B2" ] && [ "$B2" -gt 150 ] && pass "Açık temaya geri dönüldü" || fail "Açık temaya dönülemedi ($B2)"

adb logcat -d > logcat3.txt; cat logcat_r1.txt logcat_r2.txt logcat_r3.txt logcat_p1.txt logcat_p2.txt logcat2.txt logcat3.txt > logcat_all.txt
if grep -q -E "FATAL EXCEPTION|Fatal signal|ANR in com.bilsem" logcat_all.txt; then fail "Çökme/donma var"; grep -A25 -E "FATAL EXCEPTION|Fatal signal|ANR in com.bilsem" logcat_all.txt | head -50; else pass "Çökme ve donma yok"; fi

echo "== ÖZET: $FAILS başarısız =="
[ "$FAILS" -eq 0 ]
