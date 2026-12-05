#!/usr/bin/env bash
# Where do an episode's Real-Debrid links really land? Asks the server for the sources of one
# episode and resolves the first few, printing only file names (never links or keys).
set -u
{ set +x; } 2>/dev/null
HOUSE=$(curl -s -X POST https://www.5broz.com/api/gate -H 'content-type: application/json' --data-binary "{\"code\":\"$ACCESS_CODE\"}" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("house",""))')
echo "::add-mask::$HOUSE"
for ID in "tt0098904:5:6" "tt0098904:5:4" "tt0098904:4:23"; do
  EP=$(echo $ID | awk -F: '{print $2":"$3}')
  echo "== $ID"
  curl -s -X POST https://www.5broz.com/api/streams -H 'content-type: application/json' -H "x-house: $HOUSE" \
    --data-binary "{\"type\":\"series\",\"id\":\"$ID\",\"addons\":[]}" > s.json
  python3 - "$EP" <<'PY'
import json, sys, urllib.request
ep = sys.argv[1]
s = [x for x in json.load(open('s.json')).get('streams', []) if x.get('url') and '/api/streams?r=' in x['url']][:6]
for x in s:
    title = (x.get('title') or '').split('\n')
    try:
        r = json.load(urllib.request.urlopen(x['url'] + '&resolve=1&ep=' + ep, timeout=30))
    except Exception as e:
        r = {'error': str(e)[:60]}
    print(f"  pack: {title[0][:70]}\n    asked file: {(title[1] if len(title)>1 else '')[:70]}\n    lands on:   {r.get('file')}  mismatch={r.get('mismatch', False)}")
PY
done
