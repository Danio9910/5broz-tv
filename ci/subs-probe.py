#!/usr/bin/env python3
"""Which subtitle sources answer with Arabic for a few known titles (no keys, counts and names only)."""
import json, re, urllib.request, urllib.parse, time

UA = {'User-Agent': '5broz-subs-probe/1.0 (family app; github ci)'}
def get(url, headers=None, timeout=20):
    req = urllib.request.Request(url, headers={**UA, **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()[:300]
    except Exception as e:
        return 0, str(e).encode()[:200]

TITLES = [
    ('Inception', 'movie', 'tt1375666', None, None, 'Inception'),
    ('Friends S05E23', 'series', 'tt0108778', 5, 23, 'Friends'),
    ('Breaking Bad S01E02', 'series', 'tt0903747', 1, 2, 'Breaking Bad'),
    ('The Shawshank Redemption', 'movie', 'tt0111161', None, None, 'The Shawshank Redemption'),
    ('Cool Hand Luke (1967)', 'movie', 'tt0061512', None, None, 'Cool Hand Luke'),
    ('Spirited Away', 'movie', 'tt0245429', None, None, 'Spirited Away'),
]

def opensubs_v3(t):
    kind, imdb, s, e = t[1], t[2], t[3], t[4]
    vid = f'{imdb}:{s}:{e}' if s else imdb
    st, b = get(f'https://opensubtitles-v3.strem.io/subtitles/{kind}/{vid}.json')
    if st != 200: return f'HTTP {st}'
    subs = json.loads(b).get('subtitles', [])
    ar = [x for x in subs if x.get('lang') in ('ara', 'ar')]
    # can one actually be downloaded?
    ok = ''
    if ar:
        st2, b2 = get(ar[0]['url'])
        ok = f', first file {"opens" if st2 == 200 and len(b2) > 500 else f"HTTP {st2}"}'
    return f'{len(ar)} Arabic{ok}'

def podnapisi(t):
    q = {'keywords': t[5], 'language': 'ar'}
    if t[3]: q.update({'seasons': t[3], 'episodes': t[4], 'movie_type': 'tv-series'})
    st, b = get('https://www.podnapisi.net/subtitles/search/advanced?' + urllib.parse.urlencode(q), {'Accept': 'application/json'})
    if st != 200: return f'HTTP {st}'
    try:
        d = json.loads(b)
    except Exception:
        return 'not JSON'
    data = d.get('data', [])
    mine = [x for x in data if (x.get('movie') or {}).get('title', '').lower().startswith(t[5].lower()[:6])]
    ok = ''
    if mine:
        pid = mine[0].get('id')
        st2, b2 = get(f'https://www.podnapisi.net/subtitles/{pid}/download')
        ok = f', first file {"opens" if st2 == 200 and len(b2) > 500 else f"HTTP {st2}"}'
    return f'{len(mine)} Arabic (of {len(data)} results){ok}'

def subsource_nokey(t):
    st, b = get(f'https://api.subsource.net/api/v1/movies/search?searchType=imdb&imdb={t[2]}')
    return f'HTTP {st} {b[:80].decode(errors="ignore")}'

def wyzie_nokey(t):
    st, b = get(f'https://sub.wyzie.io/search?id={t[2]}&language=ar' + (f'&season={t[3]}&episode={t[4]}' if t[3] else ''))
    return f'HTTP {st} {b[:80].decode(errors="ignore")}'

def subdl_anon(t):
    # the site's own search page data, no key: how many Arabic entries it lists
    st, b = get(f'https://api.subdl.com/api/v1/subtitles?imdb_id={t[2]}&languages=AR' + (f'&season_number={t[3]}&episode_number={t[4]}&type=tv' if t[3] else '&type=movie'))
    return f'HTTP {st} {b[:90].decode(errors="ignore")}'

def subf2m(t):
    base = 'https://subf2m.co'
    q = t[5] + (' - Fifth Season' if t[0].startswith('Friends') else ' - First Season' if t[0].startswith('Breaking') else '')
    st, b = get(base + '/subtitles/searchbytitle?query=' + urllib.parse.quote(q))
    if st != 200: return f'search HTTP {st}'
    links = list(dict.fromkeys(re.findall(r'href="(/subtitles/[a-z0-9\-]+)"', b.decode(errors='ignore'))))
    if not links: return 'no title'
    page = links[0]
    st, b = get(base + page + '/arabic')
    if st != 200: return f'{page}: arabic list HTTP {st}'
    html = b.decode(errors='ignore')
    subs = list(dict.fromkeys(re.findall(r'href=["\'](' + re.escape(page) + r'/arabic/\d+)["\']', html)))
    if not subs:
        allh = re.findall(r'href=["\']([^"\']+)', html)
        ar = [h for h in allh if 'arab' in h.lower()][:4]
        return f"{page}: 0 Arabic; arabic hrefs {ar}; some hrefs {allh[20:26]}; arabic word count {html.lower().count('arabic')}"
    st, b = get(base + subs[0])
    h = b.decode(errors='ignore')
    m = re.search(r'href=["\'](/subtitles/[^"\']+/download)["\']', h) or re.search(r'href=["\']([^"\']*download[^"\']*)["\']', h)
    if not m: return f'{page}: {len(subs)} Arabic, no download link (HTTP {st})'
    st2, z = get(urllib.parse.urljoin(base, m.group(1)))
    kind = 'zip' if z[:2] == b'PK' else 'rar' if z[:4] == b'Rar!' else 'other'
    names = []
    if kind == 'zip':
        import zipfile, io
        try:
            names = zipfile.ZipFile(io.BytesIO(z)).namelist()[:3]
        except Exception as e:
            names = [f'bad zip {e}']
    return f'{page}: {len(subs)} Arabic, first file HTTP {st2} {kind} {len(z)} bytes {names}'

def podnapisi_home(t):
    st, b = get('https://www.podnapisi.net/', timeout=20)
    return f'HTTP {st} {b[:100]!r}'

for name, fn in [('subf2m (Subscene copy)', subf2m)]:
    print(f'== {name}')
    for t in TITLES:
        t0 = time.time()
        try:
            r = fn(t)
        except Exception as e:
            r = f'error {e}'
        print(f'   {t[0]:28s} {r}   ({int((time.time()-t0)*1000)} ms)')
