#!/usr/bin/env bash
# Is an episode's file really that episode? Resolves the first sources of a few episodes,
# reads the start of each file and prints its embedded title tag and which episodes'
# key words its subtitles mention (never links, keys or dialogue).
set -u
{ set +x; } 2>/dev/null
sudo apt-get -qq install -y ffmpeg >/dev/null 2>&1
HOUSE=$(curl -s -X POST https://www.5broz.com/api/gate -H 'content-type: application/json' --data-binary "{\"code\":\"$ACCESS_CODE\"}" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("house",""))')
echo "::add-mask::$HOUSE"
for ID in "tt0098904:5:3" "tt0098904:5:4" "tt0098904:5:5" "tt0098904:5:6" "tt0098904:5:7" "tt0098904:5:8"; do
  EP=$(echo $ID | awk -F: '{print $2":"$3}')
  echo "== $ID"
  curl -s -X POST https://www.5broz.com/api/streams -H 'content-type: application/json' -H "x-house: $HOUSE" \
    --data-binary "{\"type\":\"series\",\"id\":\"$ID\",\"addons\":[]}" > s.json
  python3 - "$EP" <<'PY'
import json, sys, urllib.request, subprocess, os, re
ep = sys.argv[1]
s = [x for x in json.load(open('s.json')).get('streams', []) if x.get('url') and '/api/streams?r=' in x['url']][:4]
words = {'E4 Sniffing Accountant': r'sniff|accountant|barry|bra\b', 'E5 Bris': r'\bbris\b|mohel|circumcis', 'E6 Lip Reader': r'lip.?read|tennis|ball ?girl|deaf|laura', 'E7 Non-Fat Yogurt': r'yogurt|non.?fat|giuliani'}
for x in s:
    title = (x.get('title') or '').split('\n')[0][:60]
    try:
        r = json.load(urllib.request.urlopen(x['url'] + '&resolve=1&ep=' + ep, timeout=40))
    except Exception as e:
        print('  ', title, 'resolve error'); continue
    u = r.get('url')
    if not u: print('  ', title, 'no url', r.get('mismatch')); continue
    try:
        req = urllib.request.Request(u, headers={'Range': 'bytes=0-3000000'})
        with urllib.request.urlopen(req, timeout=120) as f, open('part.bin', 'wb') as o:
            o.write(f.read())
    except Exception as e:
        print('  ', title, 'download error', str(e)[:40]); continue
    tag = subprocess.run(['ffprobe', '-v', 'quiet', '-show_entries', 'format=duration:format_tags=title', '-of', 'compact=p=0:nk=1', 'part.bin'], capture_output=True, text=True).stdout.strip()
    subprocess.run(['ffmpeg', '-v', 'quiet', '-y', '-i', 'part.bin', '-map', '0:s:0?', 'subs.srt'], capture_output=True)
    text = open('subs.srt', errors='ignore').read().lower() if os.path.exists('subs.srt') else ''
    hits = {k: len(re.findall(v, text)) for k, v in words.items()}
    print(f"   {title}\n     file: {r.get('file')}\n     tag: {tag or '-'}   sub chars: {len(text)}   hits: {hits}")
    for p in ('part.bin', 'subs.srt'):
        if os.path.exists(p): os.remove(p)
PY
done
