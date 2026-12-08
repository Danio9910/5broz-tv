#!/usr/bin/env bash
# Android TV emulator: drive the app with the remote's arrow keys, with screenshots.
PKG=com.fivebroz.android
# Household token for the database (from the access code kept as a GitHub secret); empty if not set.
HOUSE=""
if [ -n "$ACCESS_CODE" ]; then
  HOUSE=$(curl -s -X POST https://www.5broz.com/api/gate -H 'content-type: application/json' --data-binary "{\"code\":\"$ACCESS_CODE\"}" | python3 -c "import sys,json; print(json.load(sys.stdin).get('house') or '')" 2>/dev/null)
fi
OUT=e2e-tv
mkdir -p $OUT
exec > >(tee $OUT/run.txt) 2>&1
set -x
adb install -r app/build/outputs/apk/debug/app-debug.apk
cat > /tmp/5broz.xml <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="gate" value="true" />
    <string name="house">$HOUSE</string>
    <string name="pid">guest</string>
    <string name="pname">اختبار</string>
    <string name="test_addon">https://www.5broz.com/addon-test</string>
</map>
XML
adb push /tmp/5broz.xml /data/local/tmp/5broz.xml
adb shell "run-as $PKG mkdir -p shared_prefs"
adb shell "cat /data/local/tmp/5broz.xml | run-as $PKG sh -c 'cat > shared_prefs/5broz.xml'"
shot() { adb exec-out screencap -p > $OUT/$1.png; }
key() { adb shell input keyevent $1; sleep ${2:-1}; }

adb logcat -c
# «كمّل» on the TV home (a test-only history), and a long OK on its card: the menu must stay open
adb shell "echo 1 > /data/local/tmp/5broz-fake-resume; chmod 644 /data/local/tmp/5broz-fake-resume"
adb shell am start -n $PKG/.MainActivity
sleep 25; shot tv0-home-continue
adb shell input keyevent --longpress DPAD_CENTER; sleep 3; shot tv0b-longpress-menu
adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity" | head -2 || true
key BACK 2
adb shell rm -f /data/local/tmp/5broz-fake-resume
adb shell am force-stop $PKG
adb shell am start -n $PKG/.MainActivity
sleep 25; shot tv1-home
# Does this TV show a notification over the picture? The «جرّب إشعار» banner, then what the system holds.
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "fivebroz://testnotify"; sleep 1.5; shot tv1n-notify; sleep 3; shot tv1n2-notify-after
# A film finishes while the app is open: a note on screen, and a green ✓ on «التنزيلات» in the rail
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "fivebroz://testdone"; sleep 2.5; shot tv1o0-download-done; sleep 2.5; shot tv1o-download-done
adb logcat -d -s 5broz:I | grep -i "downloads ready" > $OUT/tv-ready.txt; echo end >> $OUT/tv-ready.txt
key DPAD_RIGHT; key DPAD_RIGHT 2; shot tv1o2-rail-ready
key DPAD_LEFT 2
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "fivebroz://testclear"; sleep 2
# A downloaded film starts at once: a file on the device (with its picture kept next to it), no waiting on the network
# (a readable test folder: the app's own storage folder isn't writable from here on this Android)
OFF=/data/local/tmp
adb push $(dirname "$0")/assets/offline720.mp4 $OFF/test-offline.mp4 > /dev/null; adb shell chmod 644 $OFF/test-offline.mp4
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "'fivebroz://testdone?video=tt0111161&path=$OFF/test-offline.mp4'"; sleep 3
adb logcat -c
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "'fivebroz://play?type=movie&metaId=tt0111161&videoId=tt0111161&name=x'"
sleep 0.6; shot tv1p-offline-0s6; sleep 1; shot tv1p-offline-1s6
sleep 7; adb logcat -d -s 5broz:I | grep -E "TIMING|PLAYER READY|PLAYURL|resume|player error" > $OUT/tv-offline-timing.txt; echo end >> $OUT/tv-offline-timing.txt
key BACK 2; key BACK 1
adb shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "'fivebroz://testclear?video=tt0111161'"; sleep 2
{ echo "notifications of $PKG:"; adb shell dumpsys notification --noredact | grep -A3 "pkg=$PKG" | head -20; } > $OUT/tv-notify.txt || true
# Up from the first row reaches the top bar straight away (never the side rail); down comes back.
key DPAD_UP 2; shot tv1b-up-topbar
key DPAD_DOWN 2; shot tv1c-down-back
# Along «أفضل 10» to its end: each numeral whole beside its poster, «10» too.
for n in 1 2 3 4 5 6 7 8 9; do key DPAD_LEFT 0.7; done; sleep 1; shot tv1d-top10-end
for n in 1 2 3 4 5 6 7 8 9; do key DPAD_RIGHT 0.4; done
# Smoothness: frames while the remote walks down the rows and back.
adb shell dumpsys gfxinfo $PKG reset > /dev/null
for n in 1 2 3 4 5 6; do key DPAD_DOWN 0.6; done
for n in 1 2 3 4 5 6; do key DPAD_UP 0.6; done
adb shell dumpsys gfxinfo $PKG | grep -E "Total frames|Janky frames|50th|90th|99th" > $OUT/tv-home-frames.txt || true
key DPAD_DOWN 2
key DPAD_LEFT; key DPAD_LEFT 2; shot tv2-moved-in-row
sleep 12; shot tv2b-trailer   # resting on a title: its trailer behind, silent
key DPAD_DOWN 2; shot tv3-next-row
key MENU 3; shot tv3b-item-menu
key BACK 2
key DPAD_CENTER 10; shot tv4-detail
key DPAD_DOWN; key DPAD_DOWN; key DPAD_DOWN 2; shot tv4b-detail-lower
key BACK 3
# A film's page with a bright picture: down through the actions, the cast and «قد يعجبك أيضاً»,
# then all the way back up to the title (focus must be visible and the page must follow).
adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/movie/tt0256009" $PKG; sleep 25; shot tv4c-film
key DPAD_DOWN 2; shot tv4d-film-cast
key DPAD_DOWN 2; shot tv4e-film-related
key DPAD_UP 2; key DPAD_UP 2; shot tv4f-film-back-up
key BACK 3
# A series: a normal OK on an episode opens its choices, including picking its source.
adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/series/tt0108778" $PKG; sleep 25; shot tv-ep1-detail
for n in 1 2; do key DPAD_DOWN 1.5; done; key DPAD_CENTER 2; shot tv-ep2-menu
key DPAD_DOWN; key DPAD_CENTER 8; shot tv-ep3-sources
key BACK 2; shot tv-ep3b-after-close
# Downloads on the TV too: one episode, then the whole season, each with the storage bar.
ep_menu() { adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/series/tt0108778" $PKG; sleep 20; for n in 1 2; do key DPAD_DOWN 1.5; done; key DPAD_CENTER 2; }
adb shell am force-stop $PKG
ep_menu; key DPAD_DOWN; key DPAD_DOWN; key DPAD_CENTER 12; shot tv-ep4-download
adb shell am force-stop $PKG
ep_menu; key DPAD_DOWN; key DPAD_DOWN; key DPAD_DOWN; key DPAD_CENTER 12; shot tv-ep5-season-download
key BACK 1; key BACK 2
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 22
# The rail only through the side arrow; it opens on the current page with the shortcuts at the bottom.
key DPAD_RIGHT; key DPAD_RIGHT 2; shot tv5-rail
key DPAD_UP 1; shot tv5a-rail-up-stays
# Clips on the TV: from the rail, down to «مقاطع» (fifth on the TV: home, search, my list, tonight, clips); down again moves to the next clip
for n in 1 2 3 4 5 6 7; do key DPAD_UP; done; for n in 1 2 3; do key DPAD_DOWN; done; key DPAD_DOWN 1; shot tv5d2-rail-on-clips; key DPAD_CENTER 15; shot tv5e-clips
key DPAD_DOWN 10; shot tv5f-clip-2
key DPAD_UP 6; shot tv5g-clip-back
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 20
# Phone as remote: a phone (this script, through the same household tables) types a search on
# the TV, presses keys, then opens a title — the TV should follow within a second or two.
SUPA=https://tnaswphvdieoifaiudhz.supabase.co/rest/v1
ANON=$(grep -o "eyJ[A-Za-z0-9._-]*" app/src/main/java/com/fivebroz/android/data/Store.kt | head -1)
DEV=$(adb shell "run-as $PKG cat shared_prefs/5broz.xml" | grep -o 'name="device_id">[^<]*' | cut -d'>' -f2 | tr -d '\r')
echo "tv device id: $DEV" > $OUT/remote.txt
# (tracing off inside, so the household token never reaches the published log)
sig() { { set +x; } 2>/dev/null; curl -s -X POST "$SUPA/household_signals" -H "apikey: $ANON" -H "Authorization: Bearer $ANON" -H "x-house: $HOUSE" -H "Content-Type: application/json" -d "[{\"to_device\":\"$DEV\",\"kind\":\"$1\",\"payload\":$2}]" >> $OUT/remote.txt; echo " sent $1 $2" >> $OUT/remote.txt; set -x; }
if [ -n "$DEV" ]; then
  sig text '{"text":"Inception"}'; sleep 6; shot tv5b-remote-search
  sig key '{"key":"down"}'; sleep 2; sig key '{"key":"down"}'; sleep 3; shot tv5c-remote-keys
  sig open '{"type":"movie","id":"tt1375666"}'; sleep 8; shot tv5d-remote-open
  key BACK 2; key BACK 2
fi
# Play a film for a minute, leave, then the TV home screen's "Continue watching" should list it.
adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/movie/tt0111161" $PKG
sleep 12; shot tv6-deeplink
key DPAD_CENTER 3; shot tv6b-waiting
sleep 12; shot tv6c-started
sleep 55; shot tv7-player
# the subtitle panel: languages, then a language's files, back to the languages
key CAPTIONS 2; shot tv7a-subtitles
for n in 1 2 3; do key DPAD_DOWN 1; done; key DPAD_CENTER 2; shot tv7b-sub-files
key BACK 1; shot tv7c-sub-back
key BACK 1
# A subtitle file sent from a phone: a file goes into the family's list, the phone signals the TV,
# and the TV takes it up and shows it (the log says so; no list on screen, it holds family files).
if [ -n "$DEV" ]; then
  { set +x; } 2>/dev/null
  BODY=$(python3 -c "import json,sys; print(json.dumps([{'video_id':'from-phone','profile_id':'ci-test','label':'ملف تجربة من الجوال','vtt':open('ci/assets/ar.vtt').read(),'shared':True}]))")
  SID=$(curl -s -X POST "$SUPA/user_subs" -H "apikey: $ANON" -H "Authorization: Bearer $ANON" -H "x-house: $HOUSE" -H "Content-Type: application/json" -H "Prefer: return=representation" -d "$BODY" | python3 -c "import sys,json; d=json.load(sys.stdin); print(d[0]['id'] if isinstance(d,list) and d else '')" 2>/dev/null)
  echo "test file id: ${SID:-none}" >> $OUT/remote.txt
  set -x
  adb logcat -c
  if [ -n "$SID" ]; then
    sig sub "{\"id\":\"$SID\"}"; sleep 8; shot tv7d-sub-from-phone
    adb logcat -d -s 5broz:V | grep -iE "usersub|subtitle chosen|subclock" | tail -6 >> $OUT/remote.txt
    { set +x; } 2>/dev/null
    curl -s -X DELETE "$SUPA/user_subs?id=eq.$SID" -H "apikey: $ANON" -H "Authorization: Bearer $ANON" -H "x-house: $HOUSE" >> $OUT/remote.txt
    set -x
  fi
fi
key BACK 1; key BACK 3
adb shell content query --uri content://android.media.tv/watch_next_program --projection title:last_playback_position_millis:intent_uri > $OUT/watchnext.txt 2>&1
echo "--- end ---" >> $OUT/watchnext.txt
adb logcat -d -s 5broz:V System.out:I | grep -E "ENDED|TIMING|PLAYER READY|race|player error|autosync|introdb|frame rate|5broz-engine|STALL" | sed "s|^|movie/tt0111161 |" > $OUT/timing.txt
# Time-to-picture on more titles: a classic, a recent film and a series.
for T in movie/tt15239678 series/tt0903747 movie/tt1375666; do
  adb shell am force-stop $PKG; sleep 2
  adb logcat -c
  adb shell am start -a android.intent.action.VIEW -d "fivebroz://title/$T" $PKG
  sleep 10; key DPAD_CENTER 1
  # Only this run's process counts (logcat can still hold the previous title's lines).
  P=$(adb shell pidof $PKG | tr -d '\r')
  for i in $(seq 1 45); do adb logcat -d -s 5broz:V | grep " $P " | grep -q "PLAYER READY" && break; sleep 2; done
  N=$(echo $T | tr / -); shot tv8-$N
  if [ "$T" = "movie/tt1375666" ]; then
    # pause on a scene with people: who is in it, the preview over the timeline, the scenes strip
    sleep 40; key DPAD_CENTER 6; shot tv9-paused
    adb shell "input keyevent 22; input keyevent 22; input keyevent 22"; sleep 0.3; shot tv9b-scrub-preview
    sleep 3; key DPAD_DOWN 1; key DPAD_DOWN 1; key DPAD_CENTER 8; shot tv9c-scenes
    # jump to minute 5 (a close-up), stay paused: who is in it
    key DPAD_RIGHT 1; key DPAD_CENTER 1; key DPAD_UP 20; shot tv9e-in-scene
    key DPAD_DOWN 1; key DPAD_DOWN 1; key DPAD_LEFT 1; key DPAD_CENTER 3; key DPAD_UP 1; key DPAD_RIGHT 1; key DPAD_CENTER 10; shot tv9d-tab
    adb logcat -d -s 5broz:V | grep -E "faces|thumb" > $OUT/faces.txt || true
  fi
  adb logcat -d -s 5broz:V System.out:I | grep " $P " | grep -E "ENDED|TIMING|PLAYER READY|race|player error|autosync|introdb|frame rate|5broz-engine|STALL" | sed "s|^|$T |" >> $OUT/timing.txt
done
echo end >> $OUT/timing.txt
# A card in Google TV's "Continue watching" row: straight into the player, no title page.
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 14
adb shell content query --uri content://android.media.tv/watch_next_program --projection title:internal_provider_id:browsable > $OUT/watchnext.txt 2>&1 || true
adb shell am force-stop $PKG
adb shell am start -a android.intent.action.VIEW -d "'fivebroz://play?type=movie&metaId=tt1375666&videoId=tt1375666&name=Inception'" $PKG; sleep 25; shot tv9-watchnext-play
adb shell dumpsys activity activities | grep -m3 "mResumedActivity\|topResumedActivity" >> $OUT/watchnext.txt || true
# Switching episodes inside the player: episode 4, then (F5, test builds) two ahead. What plays
# afterwards must be episode 6's own file, not 4 carrying on under 6's name.
adb shell am force-stop $PKG; adb logcat -c
adb shell am start -a android.intent.action.VIEW -d "'fivebroz://play?type=series&metaId=tt0098904&videoId=tt0098904:5:4&name=Seinfeld'" $PKG; sleep 50; shot tv10-ep4
key KEYCODE_F5 70; shot tv10-ep6
adb logcat -d -s 5broz:V | grep -E "PLAYURL|NOWPLAYING|player error|another episode" > $OUT/switch.txt
LAST=$(grep NOWPLAYING $OUT/switch.txt | tail -1)
echo "switch check: $LAST"
if echo "$LAST" | grep -q "chosen=tt0098904:5:6 player=tt0098904:5:6 file=.*\(S05E06\|05x06\|506\|EP06\|E06\)"; then echo "SWITCH OK" | tee -a $OUT/switch.txt; else echo "SWITCH WRONG" | tee -a $OUT/switch.txt; fi
adb logcat -d -s 5broz:V AndroidRuntime:E > $OUT/logcat.txt; echo "--- end ---" >> $OUT/logcat.txt
exit 0
