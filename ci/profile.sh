#!/usr/bin/env bash
# Records which code 5broz actually runs while opening, browsing the home screen, a title page
# and search (Android 14 keeps that record), and writes it as a baseline profile. Also times
# a cold start of the optimised build before and after installing that profile.
# APK=profiling apk  BENCH=bench apk  OUT=dir
OUT=${OUT:-profile}; P=com.fivebroz.android; mkdir -p $OUT
exec > >(tee $OUT/run.txt) 2>&1
set -x
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1)
H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
adb root; sleep 3
swipe_v() { adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 300; sleep 1; }
back() { adb shell input keyevent BACK; sleep 2; }
cold() { # TotalTime of a cold start, three times
  for i in 1 2 3; do adb shell am force-stop $P; sleep 2; adb shell am start -W -n $P/.MainActivity --ez bench true | grep TotalTime; sleep 8; done
}

if [ "${SKIP_RECORD:-0}" != 1 ]; then
# 1) the journey on the readable build, then ask Android for what it recorded
adb install -r -g "$APK"
for round in 1 2; do
  adb shell am force-stop $P; adb shell am start -W -n $P/.MainActivity --ez bench true; sleep 14
  for i in 1 2 3 4; do swipe_v; done
  adb shell input tap $((W/2)) $((H/2)); sleep 6          # a title page
  for i in 1 2 3; do swipe_v; done
  back; back
  adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/series/tt0108778" $P; sleep 10
  for i in 1 2; do swipe_v; done
  back
done
PID=$(adb shell pidof $P); [ -n "$PID" ] && adb shell kill -s SIGUSR1 $PID; sleep 6
adb shell pm dump-profiles --dump-classes-and-methods $P; sleep 3
adb shell ls -l /data/misc/profman/ || true
adb pull /data/misc/profman/$P-primary.prof.txt $OUT/raw.prof.txt || true
# methods/classes only (H/S/P flags + L classes), our code and the libraries
grep -E '^(H?S?P?L|L)' $OUT/raw.prof.txt | grep -vE 'Lkotlin/jvm/internal/' | sort -u > $OUT/baseline-prof.txt || true
wc -l $OUT/raw.prof.txt $OUT/baseline-prof.txt || true
fi

# 2) cold start of the optimised build (it carries src/main/baseline-prof.txt): first with no
# ahead-of-time compiling (a fresh install before Android's background compile), then compiled
# from its profile, which is what the family's devices end up with.
adb uninstall $P || true
adb install -r -g "$BENCH"
adb shell cmd package compile -f -m verify $P
echo "== without the profile"; cold | tee $OUT/start-before.txt
adb shell cmd package compile -f -m speed-profile $P
echo "== with the profile"; cold | tee $OUT/start-after.txt
