#!/usr/bin/env bash
# Every source the TV gets for a few episodes (the household's addons included): where it comes
# from, its name and, for direct links, the file's length and title tag. Never links or keys.
set -u
{ set +x; } 2>/dev/null
sudo apt-get -qq install -y ffmpeg >/dev/null 2>&1
HOUSE=$(curl -s -X POST https://www.5broz.com/api/gate -H 'content-type: application/json' --data-binary "{\"code\":\"$ACCESS_CODE\"}" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("house",""))')
echo "::add-mask::$HOUSE"
KEY=$(grep -o '"eyJ[^"]*"' app/src/main/java/com/fivebroz/android/data/Store.kt | head -1 | tr -d '"')
curl -s "https://tnaswphvdieoifaiudhz.supabase.co/rest/v1/household_addons?select=url&enabled=eq.true" -H "apikey: $KEY" -H "Authorization: Bearer $KEY" -H "x-house: $HOUSE" > addons.json
python3 -c 'import json;print("addons:",len(json.load(open("addons.json"))))'
for ID in "tt0098904:5:4" "tt0098904:5:6" "tt0098904:5:7"; do
  echo "== $ID"
  python3 -c 'import json,sys;print(json.dumps({"type":"series","id":sys.argv[1],"addons":[a["url"] for a in json.load(open("addons.json"))],"p2p":True}))' "$ID" > body.json
  curl -s -X POST https://www.5broz.com/api/streams -H 'content-type: application/json' -H "x-house: $HOUSE" --data-binary @body.json > s.json
  python3 - <<'PY'
import json, subprocess
s = json.load(open('s.json')).get('streams', [])
print('  streams:', len(s))
for i, x in enumerate(s[:40]):
    u = x.get('url') or ''
    kind = 'torrent' if not u else ('rd' if '/api/streams?r=' in u else 'direct')
    name = (x.get('name') or '').replace('\n', ' ')[:30]
    title = (x.get('title') or x.get('description') or '').split('\n')[0][:70]
    fn = ((x.get('behaviorHints') or {}).get('filename') or '')[:60]
    extra = ''
    if kind == 'direct' and u.startswith('http'):
        p = subprocess.run(['ffprobe', '-v', 'quiet', '-rw_timeout', '15000000', '-show_entries', 'format=duration:format_tags=title', '-of', 'compact=p=0:nk=1', u], capture_output=True, text=True, timeout=40)
        extra = ' | ' + p.stdout.strip()[:80]
    print(f"  {i:2} {kind:7} [{x.get('_source','')[:22]}] {name} :: {title} :: {fn}{extra}")
PY
done
