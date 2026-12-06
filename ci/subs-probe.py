#!/usr/bin/env python3
"""What subf2m's pages look like (structure only)."""
import re, urllib.request, urllib.parse
UA = {'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) 5broz-probe'}
def get(u):
    try:
        with urllib.request.urlopen(urllib.request.Request(u, headers=UA), timeout=20) as r: return r.status, r.read().decode(errors='ignore')
    except urllib.error.HTTPError as e: return e.code, ''
st, h = get('https://subf2m.co/subtitles/searchbytitle?query=' + urllib.parse.quote('Friends'))
i = h.find('/subtitles/friends')
print('SEARCH', st, re.sub(r'\s+', ' ', h[i-400:i+900]))
st, h = get('https://subf2m.co/subtitles/friends--fifth-season/arabic')
i = h.find('/arabic/')
print('LIST', st, re.sub(r'\s+', ' ', h[i-600:i+1400]))
m = re.search(r"/subtitles/friends--fifth-season/arabic/\d+", h)
st, h = get('https://subf2m.co' + m.group(0))
i = h.find('download')
print('ITEM', st, re.sub(r'\s+', ' ', h[i-500:i+400]))
st, h = get('https://subf2m.co/subtitles/searchbytitle?query=' + urllib.parse.quote('Inception'))
i = h.find('/subtitles/inception')
print('SEARCH2', st, re.sub(r'\s+', ' ', h[i-300:i+700]))
