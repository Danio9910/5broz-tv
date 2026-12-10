"""A tiny stand-in for an IPTV (Xtream Codes) provider, for the tests only.

Gives two groups and four channels; channel 104 is broken on purpose (to see the "doesn't play" note).
The video is a short MPEG-TS clip sent over and over, like a live stream.
"""
import base64, json, sys, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

TS = open(sys.argv[1], 'rb').read()
CATS = [{"category_id": "1", "category_name": "رياضة 4K"}, {"category_id": "2", "category_name": "أخبار"}]
CHANS = [
    {"num": 1, "name": "Sports 1 UHD", "stream_id": 101, "stream_icon": "", "category_id": "1"},
    {"num": 2, "name": "Sports 2 FHD", "stream_id": 102, "stream_icon": "", "category_id": "1"},
    {"num": 3, "name": "News 24", "stream_id": 103, "stream_icon": "", "category_id": "2"},
    {"num": 4, "name": "Broken Channel", "stream_id": 104, "stream_icon": "", "category_id": "2"},
]
b64 = lambda s: base64.b64encode(s.encode()).decode()


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def send_json(self, o):
        b = json.dumps(o).encode()
        self.send_response(200)
        self.send_header('content-type', 'application/json')
        self.send_header('content-length', str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        u = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        if u.path == '/player_api.php':
            if q.get('username') != 'u' or q.get('password') != 'p':
                return self.send_json({"user_info": {"auth": 0}})
            a = q.get('action')
            if not a:
                return self.send_json({"user_info": {"auth": 1, "status": "Active"}, "server_info": {}})
            if a == 'get_live_categories':
                return self.send_json(CATS)
            if a == 'get_live_streams':
                return self.send_json(CHANS)
            if a == 'get_short_epg':
                return self.send_json({"epg_listings": [{"title": b64("الدوري - مباراة اليوم")}, {"title": b64("الاستوديو التحليلي")}]})
            return self.send_json([])
        if u.path.startswith('/live/') and u.path.endswith('.ts'):
            if u.path.endswith('/104.ts'):
                self.send_response(404); self.end_headers(); return
            self.send_response(200)
            self.send_header('content-type', 'video/mp2t')
            self.end_headers()
            try:
                for _ in range(200):
                    self.wfile.write(TS)
                    time.sleep(6)
            except Exception:
                pass
            return
        self.send_response(404); self.end_headers()


ThreadingHTTPServer(('0.0.0.0', 8765), H).serve_forever()
