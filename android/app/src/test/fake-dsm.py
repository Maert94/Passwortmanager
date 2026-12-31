"""Nachbau der File-Station-Schnittstelle fuer Tests, nach der Beschreibung von Synology und dem, was Kira nutzt. Kein Ersatz fuer eine echte Synology.
Aufruf: python3 fake-dsm.py PORT cert.pem key.pem ORDNER ; Protokoll in ORDNER/.log, Schalter als Dateien .ablauf (Anmeldung verfaellt) und .voll"""
import sys, ssl, json, os, re, shutil, urllib.parse as U
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
port, cert, key, root = int(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4]
USERS = {'tresor': 'nas-Geheim1', 'ohne': 'x', 'zwei': 'x'}; sids = {}; fails = [0]
FS = ['SYNO.FileStation.' + x for x in ('List', 'Download', 'Upload', 'Delete')]
class H(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def log_message(self, *a): pass
    def out(self, b, t='application/json; charset="UTF-8"'):
        self.send_response(200); self.send_header('Content-Type', t); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def ok(self, d=None): self.out(json.dumps({'success': True, **({'data': d} if d is not None else {})}).encode())
    def err(self, c): self.out(json.dumps({'success': False, 'error': {'code': c}}).encode())
    def do_POST(self):
        raw = self.rfile.read(int(self.headers['Content-Length'])); u = U.urlparse(self.path); p = dict(U.parse_qsl(u.query)); ct = self.headers['Content-Type']; file = None
        if ct.startswith('multipart/'):
            b = b'--' + re.search('boundary=(.+)', ct)[1].encode(); parts = raw.split(b)[1:-1]
            for i, x in enumerate(parts):
                h, body = x[2:-2].split(b'\r\n\r\n', 1); n = re.search(rb'name="(\w+)"', h)[1].decode()
                if n == 'file': assert i == len(parts) - 1; file = (re.search(rb'filename="([^"]+)"', h)[1].decode(), body)
                else: p[n] = body.decode()
        else: p.update(U.parse_qsl(raw.decode()))
        api, m = p.get('api'), p.get('method'); open(root + '/.log', 'a').write(f'{api} {m}\n')
        if u.path == '/webapi/query.cgi': return self.ok({k: {'path': 'entry.cgi', 'minVersion': 1, 'maxVersion': 7} for k in ['SYNO.API.Auth'] + FS})
        if u.path != '/webapi/entry.cgi': return self.send_error(404)
        if api == 'SYNO.API.Auth':
            if USERS.get(p['account']) != p['passwd']: return self.err(400)
            if p['account'] == 'ohne': return self.err(402)
            if p['account'] == 'zwei': return self.err(403)
            s = os.urandom(8).hex(); sids[s] = 1; return self.ok({'sid': s})
        if os.path.exists(root + '/.ablauf'): os.remove(root + '/.ablauf'); sids.clear()
        if p.get('_sid') not in sids: return self.err(119)
        def real(q): assert q.startswith('/') and '..' not in q; return root + q
        if m == 'list_share': return self.ok({'shares': [{'name': n, 'path': '/' + n, 'additional': {'perm': {'share_right': 'RO' if n == 'fotos' else 'RW'}}} for n in sorted(os.listdir(root)) if n[0] != '.']})
        if m == 'list':
            d = real(p['folder_path'])
            if not os.path.isdir(d): return self.err(408)
            l = sorted(os.listdir(d)); o = int(p['offset']); return self.ok({'total': len(l), 'offset': o, 'files': [{'name': n, 'path': p['folder_path'] + '/' + n, 'isdir': os.path.isdir(d + '/' + n)} for n in l[o:o + int(p['limit'])]]})
        if m == 'download':
            f = real(json.loads(p['path'])[0]); return self.out(open(f, 'rb').read(), 'application/octet-stream') if os.path.isfile(f) else self.err(408)
        if m == 'upload':
            if os.path.exists(root + '/.voll'): return self.err(416)
            d = real(p['path']); f = d + '/' + file[0]
            if not os.path.isdir(root + '/' + p['path'].split('/')[1]): return self.err(408)
            if p['create_parents'] == 'true': os.makedirs(d, exist_ok=True)
            if os.path.exists(f) and p['overwrite'] != 'true': return self.err(414)
            open(f + '.tmp', 'wb').write(file[1]); os.replace(f + '.tmp', f); return self.ok({'file': file[0]})
        if m == 'delete': os.remove(real(json.loads(p['path'])[0])); return self.ok()
        self.err(103)
s = ThreadingHTTPServer(('127.0.0.1', port), H); c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(cert, key); s.socket = c.wrap_socket(s.socket, server_side=True); s.serve_forever()
