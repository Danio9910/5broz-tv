#!/usr/bin/env bash
# Search in words, as the house asks it: what comes back for a few requests (titles only).
set -u
{ set +x; } 2>/dev/null
HOUSE=$(curl -s -X POST https://www.5broz.com/api/gate -H 'content-type: application/json' --data-binary "{\"code\":\"$ACCESS_CODE\"}" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("house",""))')
echo "::add-mask::$HOUSE"
ask() {
  local WANT="${WANT:-}"
  local q="$1" extra="${2:-}"
  local t0=$(date +%s%N)
  curl -s -G https://www.5broz.com/api/search -H "x-house: $HOUSE" --data-urlencode "q=$q" -d ask=1 $extra > r.json
  local ms=$(( ($(date +%s%N) - t0) / 1000000 ))
  python3 - "$q $extra" "$ms" "${WANT:-}" <<'PY'
import json, sys
d = json.load(open('r.json'))
r = d.get('results', [])
print(f"== {sys.argv[1]}  ({sys.argv[2]} ms, {len(r)} results)\n   understood: {d.get('understood')}")
want = sys.argv[3] if len(sys.argv) > 3 else ''
bad = 0
for x in r[:30]:
    g = x.get('genres_ids') or []; lang = x.get('lang')
    ok = True
    if 'series' in want and x.get('type') != 'series': ok = False
    if 'movie' in want and x.get('type') != 'movie': ok = False
    if 'anime' in want and not (16 in g and lang == 'ja'): ok = False
    if 'cartoon' in want and 16 not in g: ok = False
    if 'doc' in want and 99 not in g: ok = False
    bad += not ok
    print(f"   {'  ' if ok else 'XX'} {x.get('type','')[:1]} {x.get('releaseInfo','')} {x.get('imdbRating','')} {lang} {g}  {x.get('name')}")
if want: print(f"   RESULT {want}: {len(r)} results, {bad} wrong")
PY
}
WANT=series ask "مسلسل خيال علمي قصير"
WANT=series ask "مسلسل رعب نفسي"
WANT=anime ask "انمي غموض"
WANT=anime,series ask "مسلسل انمي اكشن"
WANT=anime,movie ask "فيلم انمي يبكي"
WANT=cartoon ask "كرتون للعيلة"
WANT=doc ask "وثائقي عن الفضاء"
WANT=doc,series ask "مسلسل وثائقي عن الجريمة"
WANT=movie ask "فيلم رعب نفسي نهاية صادمه"
