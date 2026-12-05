#!/usr/bin/env bash
# Search in words, as the house asks it: what comes back for a few requests (titles only).
set -u
{ set +x; } 2>/dev/null
HOUSE=$(curl -s -X POST https://www.5broz.com/api/gate -H 'content-type: application/json' --data-binary "{\"code\":\"$ACCESS_CODE\"}" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("house",""))')
echo "::add-mask::$HOUSE"
ask() {
  local q="$1" extra="${2:-}"
  local t0=$(date +%s%N)
  curl -s -G https://www.5broz.com/api/search -H "x-house: $HOUSE" --data-urlencode "q=$q" -d ask=1 $extra > r.json
  local ms=$(( ($(date +%s%N) - t0) / 1000000 ))
  python3 - "$q $extra" "$ms" <<'PY'
import json, sys
d = json.load(open('r.json'))
r = d.get('results', [])
print(f"== {sys.argv[1]}  ({sys.argv[2]} ms, {len(r)} results)\n   understood: {d.get('understood')}")
for x in r[:18]:
    print(f"   {x.get('type','')[:1]} {x.get('releaseInfo','')} {x.get('imdbRating','')}  {x.get('name')}")
PY
}
ask "فيلم يدمع ضحك"
ask "فيلم نهايته غير متوقعة"
ask "رعب نفسي بدون قفزات رعب"
ask "فيلم يدمع ضحك" "-d gems=1"
ask "مسلسل قصير ينخلص في ويكند"
