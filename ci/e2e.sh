#!/usr/bin/env bash
# Walks through the app like a person: home -> title -> play (torrent), with screenshots.
PKG=com.fivebroz.android
# Household token for the database (from the access code kept as a GitHub secret); empty if not set.
HOUSE=""
if [ -n "$ACCESS_CODE" ]; then
  GATE=$(curl -s -X POST https://www.5broz.com/api/gate -H 'content-type: application/json' --data-binary "{\"code\":\"$ACCESS_CODE\"}")
  GATE_OK=$(echo "$GATE" | python3 -c "import sys,json; print(json.load(sys.stdin).get('ok'))" 2>/dev/null)
  HOUSE=$(echo "$GATE" | python3 -c "import sys,json; print(json.load(sys.stdin).get('house') or '')" 2>/dev/null)
fi
OUT=${OUT:-e2e}
mkdir -p $OUT; echo "code accepted: ${GATE_OK:-no code}; house token issued: $([ -n "$HOUSE" ] && echo yes || echo no)" > $OUT/house.txt
mkdir -p $OUT
exec > >(tee $OUT/run.txt) 2>&1
set -x
adb install -r app/build/outputs/apk/debug/app-debug.apk
# Skip Android's one-time "Viewing full screen" notice (a real user sees it once).
adb shell settings put secure immersive_mode_confirmations confirmed

# Skip the access-code screen (code is a secret) by pre-seeding the app's settings.
cat > /tmp/5broz.xml <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="gate" value="true" />
    <string name="house">$HOUSE</string>
    <string name="pid">guest</string>
    <string name="pname">اختبار</string>
    <string name="force_season">Ramadan</string>
    <boolean name="force_night" value="true" />
    <boolean name="force_recap" value="true" />
</map>
XML
adb push /tmp/5broz.xml /data/local/tmp/5broz.xml
adb shell "run-as $PKG mkdir -p shared_prefs"
adb shell "cat /data/local/tmp/5broz.xml | run-as $PKG sh -c 'cat > shared_prefs/5broz.xml'"

shot() { adb exec-out screencap -p > $OUT/$1.png; }
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null
  adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
  local xy; xy=$(python3 ci/find.py /tmp/ui.xml "$1")
  echo "tap '$1' -> $xy"
  [ -n "$xy" ] && adb shell input tap $xy
}

# taps a text further down the page: scrolls up a little at a time until it shows
tap_scroll() {
  for i in 1 2 3 4 5 6 7 8; do
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
    local xy; xy=$(python3 ci/find.py /tmp/ui.xml "$1")
    if [ -n "$xy" ]; then echo "tap '$1' -> $xy"; adb shell input tap $xy; return 0; fi
    adb shell input swipe $((W/2)) $((H*3/5)) $((W/2)) $((H*2/5)) 300; sleep 1
  done
  echo "not found: $1"
}

tap_avatar() {
adb shell uiautomator dump /sdcard/ui.xml > /dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
python3 - <<PY
import re,subprocess,xml.etree.ElementTree as ET
r=ET.parse("/tmp/ui.xml").getroot()
# the profile avatar sits at the top corner of the header
best=None
for n in r.iter("node"):
    b=list(map(int,re.findall(r"\d+",n.get("bounds"))))
    if b[1] < 300 and b[0] < 200 and (b[2]-b[0]) < 200 and n.get("clickable")=="true":
        best=b; break
if best: subprocess.run(["adb","shell","input","tap",str((best[0]+best[2])//2),str((best[1]+best[3])//2)])
PY
}

SIZE=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); W=${SIZE%x*}; H=${SIZE#*x}
echo "screen ${W}x${H}"
adb logcat -c
adb shell am start -n $PKG/.MainActivity
sleep 0.5; shot 0a-intro
sleep 0.4; shot 0b-intro
sleep 19; shot 1-home
# the kind of home: one small pill beside the wordmark that drops down
tap_text "last:الكل"; sleep 2; shot 1-kinds
adb shell input keyevent 4; sleep 1
# the hero turns every 7 s: catch each film's card (checks cut-outs sit on their posters)
for p in 2 3 4 5; do sleep 7.2; shot 1-hero-$p; done
# phones open on what you left half-way (a made-up history, test build only)
adb shell "echo 1 > /data/local/tmp/5broz-fake-resume; chmod 644 /data/local/tmp/5broz-fake-resume"
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 16; shot 1d-continue-hero
adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H*2/5)) 400; sleep 3; shot 1d2-on-this-day
# back to a series after a month (made-up history): "وش صار قبل؟" on its page
adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/series/tt0903747" $PKG; sleep 14
adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/4)) 500; sleep 3; shot 1i-recap
adb shell input keyevent 4; sleep 2
adb shell rm -f /data/local/tmp/5broz-fake-resume
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 10
adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 400
sleep 2; shot 1b-home-scrolled
# Long-press a poster: the quick-actions menu.
adb shell uiautomator dump /sdcard/ui.xml > /dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
XY=$(python3 ci/find.py /tmp/ui.xml "@poster"); echo "long-press $XY"
[ -n "$XY" ] && adb shell input swipe $XY $XY 1000
sleep 3; shot 1c-item-menu
adb shell input keyevent 4; sleep 2
# A row as a whole page ("عرض الكل"), endless.
tap_text "عرض الكل"; sleep 6; shot 1e-see-all
for k in 1 2 3 4 5 6; do adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/5)) 250; sleep 0.8; done
sleep 4; shot 1f-see-all-scrolled
adb shell input keyevent 4; sleep 2
# Today's clips: one title per screen, swipe up for the next.
adb shell input swipe $((W/2)) $((H/5)) $((W/2)) $((H*4/5)) 200; sleep 1
tap_scroll "لقطات قصيرة"; sleep 14; shot 1g-clips
adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/5)) 300; sleep 10; shot 1h-clip-2
# past the first handful: more keep coming
for k in $(seq 1 13); do adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/5)) 250; sleep 2; done
sleep 6; shot 1h3-clip-15
adb shell input keyevent 4; sleep 2
adb shell input swipe $((W/2)) $((H/4)) $((W/2)) $((H*9/10)) 300
sleep 1
# «قائمتي»: two tabs, a search inside, and the filter panel (test builds show a few sample titles).
adb shell "echo 1 > /data/local/tmp/5broz-fake-library; echo 1 > /data/local/tmp/5broz-fake-resume; chmod 644 /data/local/tmp/5broz-fake-*"
tap_text "قائمتي"; sleep 4; shot 2j-library
tap_text "تابع المشاهدة"; sleep 2; shot 2j2-library-watching
tap_text "الفلاتر"; sleep 2; shot 2j3-library-filters
adb shell input keyevent 4; sleep 1.5
adb shell rm -f /data/local/tmp/5broz-fake-library /data/local/tmp/5broz-fake-resume
# Find a well-known, released film through search.
tap_text "بحث"
sleep 3
# Browsing under the search field, and the filter panel (quick picks, sections, on/off rows).
sleep 3; shot 2l-library
tap_text "الفلاتر"; sleep 2; shot 2m-filter-open
tap_text "سهرة عائلية"; sleep 2; shot 2m2-filter-preset
adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/4)) 400; sleep 1.5; shot 2m3-filter-lower
tap_text "عرض النتائج"; sleep 8; shot 2n-filtered
for k in 1 2 3 4 5 6 7; do adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/5)) 250; sleep 0.8; done
sleep 4; shot 2o-library-scrolled
for k in 1 2 3 4 5 6 7 8 9 10; do adb shell input swipe $((W/2)) $((H/5)) $((W/2)) $((H*4/5)) 200; sleep 0.3; done
sleep 1; tap_text "مسح الكل"; sleep 3
adb shell uiautomator dump /sdcard/ui.xml; adb pull /sdcard/ui.xml $OUT/ui-search.xml
tap_text "@edit"
sleep 2; shot 2a-after-tap
# a remembered line: which film says it
adb shell input text "Houston%swe%shave%sa%sproblem"; sleep 12
adb shell input keyevent 111; sleep 1; shot 2q-quote
tap_text "شغّل من اللقطة"; sleep 30; shot 2r-quote-play
adb logcat -d -s 5broz:V | grep -E "startSec|resume at|seek" | tail -5 > $OUT/quote.txt || true
adb shell input keyevent 4; sleep 3
tap_text "@edit"; sleep 1
adb shell input keyevent 123; for k in $(seq 1 45); do adb shell input keyevent 67; done
# nothing found: the popcorn pops (one shot mid-pop, one at rest)
adb shell input text "zqxwvkjhg"; sleep 5.2; adb shell input keyevent 111; sleep 0.3; shot 2n-search-none-pop; sleep 3; shot 2n2-search-none
tap_text "@edit"; sleep 1
adb shell input keyevent 123; for k in $(seq 1 45); do adb shell input keyevent 67; done
adb shell input text "Shawshank"
sleep 8; shot 2-search
adb shell input keyevent 111   # hide keyboard
sleep 1
adb shell uiautomator dump /sdcard/ui.xml; adb pull /sdcard/ui.xml $OUT/ui-results.xml
tap_text "@poster"
sleep 15; shot 2b-detail
adb shell uiautomator dump /sdcard/ui.xml; adb pull /sdcard/ui.xml $OUT/ui-detail.xml
# Cast row and an actor's page.
adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 500; sleep 2
shot 2c-detail-cast
adb shell uiautomator dump /sdcard/ui.xml > /dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
XY=$(python3 - <<PY
import re,xml.etree.ElementTree as ET
r=ET.parse("/tmp/ui.xml").getroot()
for n in r.iter("node"):
    if "طاقم التمثيل" in (n.get("text") or ""):
        b=list(map(int,re.findall(r"\d+",n.get("bounds"))))
        print(b[2]-60, b[3]+110); break
PY
)
echo "cast $XY"
if [ -n "$XY" ]; then adb shell input tap $XY; sleep 8; shot 2d-person; adb shell input keyevent 4; sleep 3; fi
adb shell input swipe $((W/2)) $((H/4)) $((W/2)) $((H*9/10)) 300; sleep 1
adb shell input swipe $((W/2)) $((H/4)) $((W/2)) $((H*9/10)) 300; sleep 2
tap_text "تشغيل"
sleep 0.25; shot 2e-grow
sleep 2.5; shot 2f-waiting
sleep 27; shot 3-player-30s
sleep 45; shot 4-player-75s
sleep 45; shot 5-player-120s
adb logcat -d -s 5broz:V | grep -iE "subclock|autosync" > $OUT/subclock.txt || true
PS=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1)
adb shell input tap $(( ${PS#*x} / 2 )) $(( ${PS%x*} / 2 ))   # landscape: reveal the controls
sleep 1; shot 6-controls
# Pause first (still screen = the UI tree can be read; controls stay up while paused).
CX=$(( ${PS#*x} / 2 )); CY=$(( ${PS%x*} / 2 ))
sleep 6
adb shell input tap $CX $CY; sleep 0.7      # show controls
adb shell input tap $CX $CY; sleep 2        # big centre button = pause
shot 6a-paused
sleep 14; shot 6a2-pause-screen
adb shell input tap $CX $CY; sleep 1.5       # bring the controls back
tap_text "السرعة"
sleep 2; shot 6d-speed
tap_text "1.5×"; sleep 1
sleep 1; shot 6e-speed-set
tap_text "المزيد"; sleep 2; shot 6b0-more
tap_text "غرفة مشاهدة"
sleep 8; shot 6b-party
tap_text "🔥"; tap_text "❤️"; sleep 0.8; shot 6b1-reactions
adb shell input keyevent 4; sleep 2
tap_text "الترجمة"
sleep 2; shot 6c-subtitles
LW=${PS#*x}; LH=${PS%x*}
pdown() { adb shell input swipe $((LW*4/5)) $((LH*4/5)) $((LW*4/5)) $((LH/4)) 400; sleep 1.2; }
ptop() { adb shell input swipe $((LW*4/5)) $((LH/4)) $((LW*4/5)) $((LH*9/10)) 300; sleep 0.6; adb shell input swipe $((LW*4/5)) $((LH/4)) $((LW*4/5)) $((LH*9/10)) 300; sleep 1.2; }
pdown; tap_text "العربية"; sleep 2; shot 6c1-sub-files
adb shell input keyevent 4; sleep 1.5; ptop; shot 6c1a-back-to-languages
tap_text "ترجمة ثانية تحتها"; sleep 1.5; shot 6c1b-second-languages
pdown; tap_text "English"; sleep 1.5; shot 6c1c-second-files
tap_text "OpenSubtitles"; sleep 6; ptop; shot 6c1d-second-chosen
tap_text "الشكل"; sleep 8; shot 6c1e-look
pdown; pdown; tap_text "أميري"; sleep 4; shot 6c1f-font-amiri
ptop; tap_text "الترجمات"; sleep 1.5
tap_text "التوقيت"
sleep 3; shot 6c2-sync-by-ear
adb shell input swipe $((W/2)) $((H/3)) $((W/2)) $((H*4/5)) 300; sleep 1.5; shot 6c2a-sync-scrolled
adb logcat -d -s 5broz:V | grep -iE "subtitle chosen|subclock" | tail -5 >> $OUT/subclock.txt || true
adb shell input keyevent 4; sleep 1
# The tabs: scenes, who is in this frame, about.
tap_text "المشاهد" || { adb shell input tap $CX $CY; sleep 1.2; tap_text "المشاهد"; }
sleep 8; shot 6m-scenes
tap_text "في المشهد"; sleep 10; shot 6n-in-scene
tap_text "معلومات"; sleep 1.5; shot 6o-about
adb shell input keyevent 4; sleep 1
adb logcat -d -s 5broz:V | grep -E "faces|thumb" > $OUT/faces.txt || true
# Picture-in-picture: resume, then go home — the film should shrink into a floating window.
adb shell input keyevent 126; sleep 3
adb shell input keyevent 3; sleep 5
shot 6f-pip
adb shell dumpsys activity activities | grep -iE "pinned|mode=pinned|windowingMode=2" | head -5 > $OUT/pip.txt; echo end >> $OUT/pip.txt
# Profiles: open the picker, manage mode and the new-profile editor (nothing is saved).
adb shell am force-stop $PKG; sleep 2
adb shell am start -n $PKG/.MainActivity; sleep 12
tap_avatar
sleep 3; shot 6g-profile-menu
tap_text "الإعدادات"; sleep 3; shot 6h-settings
adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/5)) 500; sleep 1; shot 6i-settings-2
adb shell input keyevent 4; sleep 2
# New: the phone as the TV's remote, downloads, and "what should I watch?"
tap_avatar; sleep 2; tap_text "ريموت التلفزيون"; sleep 5; shot 6j-remote
adb shell input keyevent 4; sleep 2
tap_avatar; sleep 2; tap_text "التنزيلات"; sleep 3; shot 6k-downloads
adb shell input keyevent 4; sleep 2
adb shell input swipe $((W/2)) $((H/5)) $((W/2)) $((H*4/5)) 200; sleep 1
tap_scroll "ثلاث اختيارات"; sleep 3; shot 6l-what-to-watch
adb shell input keyevent 4; sleep 2
tap_avatar; sleep 3
tap_text "تبديل الملف" || true
# These screens list the family's real profiles once the run has the household token, and the
# screenshots are public: take them only without the token.
privshot() { [ -z "$HOUSE" ] && shot "$1"; true; }
sleep 8; privshot 7-profiles
tap_text "إدارة الملفات"
sleep 2; privshot 8-manage
tap_text "+"
sleep 3; privshot 9-new-profile
adb shell input keyevent 4; sleep 2
# Tonight tab (re-seed the test profile first — switching profiles cleared it)
adb shell am force-stop $PKG; sleep 1
adb shell "cat /data/local/tmp/5broz.xml | run-as $PKG sh -c 'cat > shared_prefs/5broz.xml'"
adb shell am start -n $PKG/.MainActivity; sleep 12
tap_scroll "اقتراحات السهرة"
sleep 6; shot 10-tonight
tap_text "الرئيسية"; sleep 3
tap_avatar; sleep 2
tap_text "انضمام لغرفة مشاهدة"; sleep 2; shot 11-join
adb shell input text QATEST; sleep 1
adb shell input keyevent 66
sleep 90; shot 12-guest
adb logcat -d -s 5broz:V | grep -E "party|READY" > $OUT/party.txt; echo end >> $OUT/party.txt
# Update: the download must keep going with the screen OFF.
adb shell am force-stop $PKG; sleep 1
cat > /tmp/5broz-upd.xml <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="gate" value="true" />
    <string name="house">$HOUSE</string>
    <string name="pid">guest</string>
    <string name="pname">اختبار</string>
    <boolean name="test_update" value="true" />
    <string name="test_update_url">https://httpbin.org/drip?duration=150&amp;numbytes=3000000&amp;code=200</string>
</map>
XML
adb push /tmp/5broz-upd.xml /data/local/tmp/5broz-upd.xml
adb shell "cat /data/local/tmp/5broz-upd.xml | run-as $PKG sh -c 'cat > shared_prefs/5broz.xml'"
# The test build downloads a 3 MB file that the server drips out over 150 s,
# so most of it can only arrive while the screen is off.
# Keep the playback log (with TIMING lines) before the update test clears it.
adb logcat -d -s 5broz:V System.out:I AndroidRuntime:E > $OUT/play-log.txt
grep -iE "TIMING|PLAYER READY|race|player error|autosync|subclock|introdb" $OUT/play-log.txt > $OUT/timing.txt; echo end >> $OUT/timing.txt
adb logcat -c
adb shell am start -n $PKG/.MainActivity; sleep 14; shot 13-update-offer
tap_text "تحديث الآن"
sleep 6; shot 13b-downloading
DL=/sdcard/Android/data/$PKG/files/Download
size() { adb shell "du -k $DL 2>/dev/null | tail -1" | awk '{print $1}'; }
adb shell input keyevent 26       # screen OFF
sleep 3
A=$(size); echo "screen off, downloaded so far: ${A} KB" | tee $OUT/update.txt
sleep 90
B=$(size); echo "still off 90s later: ${B} KB" | tee -a $OUT/update.txt
adb shell dumpsys power | grep -E "mWakefulness=|Display Power" | tee -a $OUT/update.txt
sleep 75
C=$(size); echo "still off, 165s in: ${C} KB" | tee -a $OUT/update.txt
adb shell input keyevent 224      # wake
sleep 2; adb shell input keyevent 82; sleep 4
shot 14-after-screen-off
{
  echo "--- files ---"
  adb shell ls -l $DL/
  echo "--- log ---"
  adb logcat -d -s 5broz:V | grep -i update
} >> $OUT/update.txt 2>&1
# Automatic subtitle timing on test files whose subtitle runs 2.5 s late:
# first against the file's own English track, then (a file without one) by listening.
A=$(dirname "$0")/assets
adb push $A/ref.mkv $A/noref.mp4 $A/ar.vtt /data/local/tmp/ > /dev/null
adb shell chmod 644 /data/local/tmp/ref.mkv /data/local/tmp/noref.mp4 /data/local/tmp/ar.vtt
SUB='file%3A%2F%2F%2Fdata%2Flocal%2Ftmp%2Far.vtt'
for f in ref.mkv noref.mp4; do
  adb shell am force-stop $PKG; adb logcat -c
  adb shell "am start -a android.intent.action.VIEW -d 'fivebroz://test-play?id=$f&url=file%3A%2F%2F%2Fdata%2Flocal%2Ftmp%2F$f&sub=$SUB' $PKG"
  sleep 140; shot 15-autosync-${f%%.*}
  { echo "=== $f (expected about -2.5 s)"; adb logcat -d -s 5broz:V | grep -iE "autosync|subclock|TIMING begin|player error"; } >> $OUT/autosync.txt
done
# A film with no subtitles at all: a short notice on screen once it plays, with «غيّر».
adb shell am force-stop $PKG; adb logcat -c
adb shell "am start -a android.intent.action.VIEW -d 'fivebroz://test-play?id=nosubs&url=file%3A%2F%2F%2Fdata%2Flocal%2Ftmp%2Fnoref.mp4' $PKG"
for k in 1 2 3 4 5 6 7 8 9 10 11 12; do sleep 2; adb logcat -d -s 5broz:V | grep -q subnotice && break; done
sleep 1; shot 15c-no-subs-notice
{ echo "=== no subtitles (expected a notice)"; adb logcat -d -s 5broz:V | grep -iE "subnotice|player error"; } >> $OUT/autosync.txt
# A subtitle file added from the device: old Arabic Windows encoding, 2.5 s late.
adb push $A/ar1256.srt /data/local/tmp/ > /dev/null; adb shell chmod 644 /data/local/tmp/ar1256.srt
adb shell am force-stop $PKG; adb logcat -c
adb shell "am start -a android.intent.action.VIEW -d 'fivebroz://test-play?id=add&url=file%3A%2F%2F%2Fdata%2Flocal%2Ftmp%2Fref.mkv&add=file%3A%2F%2F%2Fdata%2Flocal%2Ftmp%2Far1256.srt' $PKG"
sleep 75
{ echo "=== added file (expected Arabic text, then about -2.5 s)"; adb logcat -d -s 5broz:V | grep -iE "usersub|autosync|subclock|player error"; } >> $OUT/autosync.txt
# Paused a while: the pause screen says what happened so far (from the lines already said).
adb shell input keyevent 127; sleep 22; shot 15b-so-far
{ echo "=== so far"; adb logcat -d -s 5broz:V | grep -iE "so far"; } >> $OUT/autosync.txt
# Subtitles by ear: an English talk with no subtitle at all, AC3 sound.
adb push $A/talk.mkv /data/local/tmp/ > /dev/null; adb shell chmod 644 /data/local/tmp/talk.mkv
adb shell am force-stop $PKG; adb logcat -c
adb shell "am start -a android.intent.action.VIEW -d 'fivebroz://test-play?id=talk&url=file%3A%2F%2F%2Fdata%2Flocal%2Ftmp%2Ftalk.mkv&hear=1' $PKG"
sleep 25; shot 16-hearing-25s
sleep 50; shot 16-hearing-75s
sleep 70; shot 16-hearing-end   # the whole file (2 min 16 s): it keeps up to the last word
{ echo "=== by ear (English speech every few seconds from 3 s)"; adb logcat -d -s 5broz:V | grep -iE "hear|subclock|player error"; } >> $OUT/autosync.txt
# A series: the episodes window and the chat window, beside the film (F1/F2 open them in test builds).
adb shell am force-stop $PKG; sleep 1
adb shell "cat /data/local/tmp/5broz.xml | run-as $PKG sh -c 'cat > shared_prefs/5broz.xml'"
adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/series/tt0108778" $PKG; sleep 15; shot 18-series-detail
# A normal tap on an episode opens its choices (play / choose source / download / mark watched).
for k in 1 2 3; do adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 350; sleep 0.8; done
sleep 1; shot 18e-episode-list
adb shell input tap $((W/2)) $((H*45/100)); sleep 2; shot 18f-episode-menu
tap_text "اختيار المصدر"; sleep 16; shot 18g-episode-sources
# a long press on the first file: all its addon says (sound languages, subtitles inside, where it was taken from)
adb shell uiautomator dump /sdcard/ui.xml > /dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
B=$(python3 ci/find.py /tmp/ui.xml "الأنسب لك"); if [ -n "$B" ]; then set -- $B; adb shell input swipe $((W/2)) $(($2+150)) $((W/2)) $(($2+150)) 900; sleep 2; shot 18g2-source-details; adb shell input keyevent 4; sleep 1; fi
adb shell input keyevent 4; sleep 1
# The download sheet: pick a file and the subtitles, the button says the size.
adb shell input tap $((W/2)) $((H*45/100)); sleep 2
tap_text "تنزيل الحلقة"; sleep 10; shot 18h-download-sheet
adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 350; sleep 1; shot 18i-download-sheet-bottom
adb shell input keyevent 4; sleep 1
# A whole season: one quality and the subtitles once, the size of the season against the free storage.
adb shell am force-stop $PKG; adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/series/tt0108778" $PKG; sleep 22
for k in 1 2 3 4 5 6; do
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
  [ -n "$(python3 ci/find.py /tmp/ui.xml "حلقة الابهام")" ] && break
  adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/3)) 400; sleep 1
done
tap_text "حلقة الابهام"; sleep 2; shot 18j0-episode-menu
tap_text "تنزيل الموسم 1 كامل"; sleep 12; shot 18j-season-download
adb shell input keyevent 4; sleep 1
for k in 1 2 3 4; do adb shell input swipe $((W/2)) $((H/4)) $((W/2)) $((H*3/4)) 350; sleep 0.6; done
sleep 1
tap_text "تشغيل"; sleep 70; shot 18a-series-playing
adb shell input keyevent 131; sleep 4; shot 18b-episodes
adb shell input keyevent 131; sleep 1; adb shell input keyevent 132; sleep 3; shot 18c-chat
adb shell input keyevent 132; sleep 1; adb shell input keyevent 133; sleep 3; shot 18d-more
adb shell input keyevent 133; sleep 1
# A real download in the queue: its speed and time left, then the downloads page and «جهّزني للسفر».
adb shell am force-stop $PKG; adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/series/tt0108778" $PKG; sleep 22
for k in 1 2 3 4 5 6; do
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml > /dev/null
  [ -n "$(python3 ci/find.py /tmp/ui.xml "حلقة الابهام")" ] && break
  adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/3)) 400; sleep 1
done
tap_text "حلقة الابهام"; sleep 2
tap_text "تنزيل الحلقة"; sleep 12
# the sheet opens half way: up, so its download button is on screen
adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 350; sleep 1
adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 350; sleep 1; shot 18j2-before-download
tap_text "last:تنزيل ·"; sleep 25
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 14
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "fivebroz://testnotify"; sleep 1.5; shot 18j3-notify-banner
adb shell cmd statusbar expand-notifications; sleep 2; shot 18j4-notification-shade
adb shell cmd statusbar collapse; sleep 1
tap_avatar; sleep 2; tap_text "التنزيلات"; sleep 6; shot 18k-downloads-moving
# little room on this device: «فضّي مساحة» opens the device's own screen for it
tap_text "last:فضّي مساحة"; sleep 4; shot 18k3-free-space; adb shell input keyevent 4; sleep 2
adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 350; sleep 1; shot 18k2-downloads-row
# something being watched (test builds read this file), so the travel plan has what to pick
adb shell touch /data/local/tmp/5broz-fake-resume
tap_text "جهّزني للسفر"; sleep 40; shot 18l-travel
adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 350; sleep 1; shot 18l2-travel-bottom
adb shell input keyevent 4; sleep 1
for k in 1 2 3; do adb shell input swipe $((W/2)) $((H/4)) $((W/2)) $((H*3/4)) 350; sleep 0.5; done
adb shell rm -f /data/local/tmp/5broz-fake-resume
tap_text "وقّف الكل"; sleep 3; shot 18m-downloads-paused
# «مباشر»: first the place to type the subscription, then a stand-in IPTV server's channels.
python3 ci/fakextream.py ci/assets/live.ts > /dev/null 2>&1 &
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 14
tap_text "last:مباشر"; sleep 3; shot 20-live-setup
adb shell "am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d 'fivebroz://testlive?server=http%3A%2F%2F10.0.2.2%3A8765&user=u&pass=p'"; sleep 2
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 14
tap_text "last:مباشر"; sleep 6; shot 20b-live-channels
adb logcat -c
tap_text "Sports 1 UHD"; sleep 12; shot 20c-live-playing
{ echo "=== live"; adb logcat -d -s 5broz:V | grep -iE "live (ready|error)"; } >> $OUT/autosync.txt
adb shell input tap $((W/2)) $((H/2)); sleep 1
adb shell input keyevent 20; sleep 8; shot 20d-live-next-channel
adb shell input keyevent 4; sleep 2
tap_text "رياضة 4K"; sleep 2; shot 20e-live-group
# The internet goes: a calm bar, not broken screens; it comes back: the bar says so.
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 14
adb shell svc wifi disable; adb shell svc data disable; sleep 6; shot 19-offline
adb shell svc wifi enable; adb shell svc data enable; sleep 5; shot 19b-back-online
# Someone installing it for the first time: nothing remembered, the door asks for the code.
adb shell am force-stop $PKG; adb shell pm clear $PKG > /dev/null
adb shell am start -n $PKG/.MainActivity; sleep 12; shot 17-first-run
adb shell input text "0000"; adb shell input keyevent 66; sleep 5; shot 17b-first-run-wrong-code
echo "--- app log ---" > $OUT/logcat.txt
adb logcat -d -s 5broz:V ExoPlayerImpl:V AndroidRuntime:E >> $OUT/logcat.txt
grep -q "PLAYER READY" $OUT/logcat.txt && echo "E2E: PLAYER READY" || echo "E2E: player never became ready"
exit 0
