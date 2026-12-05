#!/usr/bin/env bash
# What's inside a few of SubDL's season zips for Friends S5 (file names only).
set -u
for U in https://dl.subdl.com/subtitle/2119696-2566204.zip https://dl.subdl.com/subtitle/3469352-8392455.zip https://dl.subdl.com/subtitle/2119559-593168.zip; do
  code=$(curl -s -L -m 30 -o z.bin -w "%{http_code} %{content_type} %{size_download}" "$U")
  echo "== $U -> $code"
  head -c 8 z.bin | od -An -c | head -1; case "$code" in 403*) head -c 342 z.bin; echo;; esac
  python3 - <<'PY'
import zipfile
try:
    z = zipfile.ZipFile('z.bin')
    names = [i.filename for i in z.infolist()]
    print('  entries:', len(names))
    for n in names[:30]: print('   ', n)
except Exception as e:
    print('  not a zip:', e)
PY
done
