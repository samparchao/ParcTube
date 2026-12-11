#!/usr/bin/env python3
"""A stand-in SABR server for tests: serves local MP4/WebM files the way YouTube's SABR endpoint
answers (UMP parts: media headers, media, media end, next-request policy, one redirect).

Usage: fake_sabr_server.py <port> <dir with v.mp4 a.m4a v.webm a.webm>
GET /info.json describes the formats (itag, ranges, codecs) for the app's test mode.
"""
import json, struct, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# ---------- protobuf ----------
def read_varint(d, p):
    r = s = 0
    while True:
        b = d[p]; p += 1
        r |= (b & 0x7F) << s
        if b < 0x80: return r, p
        s += 7

def parse(d):
    f = {}; p = 0
    while p < len(d):
        k, p = read_varint(d, p)
        n, t = k >> 3, k & 7
        if t == 0: v, p = read_varint(d, p)
        elif t == 2:
            l, p = read_varint(d, p); v = d[p:p + l]; p += l
        elif t == 5: v = d[p:p + 4]; p += 4
        elif t == 1: v = d[p:p + 8]; p += 8
        else: raise ValueError(t)
        f.setdefault(n, []).append(v)
    return f

def w_varint(v):
    o = bytearray()
    while v > 0x7F: o.append((v & 0x7F) | 0x80); v >>= 7
    o.append(v); return bytes(o)

def w_field(n, v):
    if isinstance(v, bool): v = int(v)
    if isinstance(v, int): return w_varint(n << 3) + w_varint(v)
    if isinstance(v, str): v = v.encode()
    return w_varint(n << 3 | 2) + w_varint(len(v)) + v

def msg(*fields):
    return b''.join(w_field(n, v) for n, v in fields if v is not None)

# ---------- UMP ----------
def ump_varint(v):
    if v < 0x80: return bytes([v])
    if v < 0x4000: return bytes([0x80 | (v & 0x3F), v >> 6])
    if v < 0x200000: return bytes([0xC0 | (v & 0x1F), (v >> 5) & 0xFF, v >> 13])
    if v < 0x10000000: return bytes([0xE0 | (v & 0x0F), (v >> 4) & 0xFF, (v >> 12) & 0xFF, v >> 20])
    return bytes([0xF0]) + struct.pack('<I', v)

def part(t, payload): return ump_varint(t) + ump_varint(len(payload)) + payload

# ---------- media indexes ----------
def mp4_index(d):
    p = 0; boxes = []
    while p < len(d):
        sz, = struct.unpack('>I', d[p:p + 4]); boxes.append((d[p + 4:p + 8].decode(), p, sz)); p += sz
    sidx = next(b for b in boxes if b[0] == 'sidx')
    moov = next(b for b in boxes if b[0] == 'moov')
    q = sidx[1] + 8; ver = d[q]; q += 4 + 4
    ts, = struct.unpack('>I', d[q:q + 4]); q += 4
    if ver == 0: ept, fo = struct.unpack('>II', d[q:q + 8]); q += 8
    else: ept, fo = struct.unpack('>QQ', d[q:q + 16]); q += 16
    q += 2; cnt, = struct.unpack('>H', d[q:q + 2]); q += 2
    off = sidx[1] + sidx[2] + fo; t = ept; segs = []
    for _ in range(cnt):
        ref, dur = struct.unpack('>II', d[q:q + 8]); q += 12
        size = ref & 0x7FFFFFFF
        segs.append((off, size, t * 1000 // ts, dur * 1000 // ts)); off += size; t += dur
    return (0, moov[1] + moov[2] - 1), (sidx[1], sidx[1] + sidx[2] - 1), segs

def ebml(d, p):
    b = d[p]; il = 8 - b.bit_length() + 1
    eid = int.from_bytes(d[p:p + il], 'big'); p += il
    b = d[p]; sl = 8 - b.bit_length() + 1
    size = b & (0xFF >> sl)
    for i in range(1, sl): size = (size << 8) | d[p + i]
    if size == (1 << (7 * sl)) - 1: size = -1
    return eid, p + sl, size

def webm_index(d):
    p = 0; seg_start = None; cues = None; first_cluster = None; scale = 1000000
    while p < len(d):
        eid, ds, size = ebml(d, p)
        if eid == 0x18538067: seg_start = ds; p = ds; continue
        if eid == 0x1549A966:
            q = ds
            while q < ds + size:
                c, cds, cs = ebml(d, q)
                if c == 0x2AD7B1: scale = int.from_bytes(d[cds:cds + cs], 'big')
                q = cds + cs
        if eid == 0x1C53BB6B: cues = (p, ds + size - 1, ds, size)
        if eid == 0x1F43B675 and first_cluster is None: first_cluster = p; break
        p = ds + size
    pts = []
    q = cues[2]
    while q < cues[2] + cues[3]:
        c, cds, cs = ebml(d, q)
        if c == 0xBB:
            r = cds; t = pos = None
            while r < cds + cs:
                e, eds, es = ebml(d, r)
                if e == 0xB3: t = int.from_bytes(d[eds:eds + es], 'big')
                if e == 0xB7:
                    s = eds
                    while s < eds + es:
                        x, xds, xs = ebml(d, s)
                        if x == 0xF1 and pos is None: pos = int.from_bytes(d[xds:xds + xs], 'big')
                        s = xds + xs
                r = eds + es
            pts.append((seg_start + pos, t * scale // 1000000))
        q = cds + cs
    segs = []
    for i, (o, t) in enumerate(pts):
        end = pts[i + 1][0] if i + 1 < len(pts) else len(d)
        tn = pts[i + 1][1] if i + 1 < len(pts) else t + 4000
        segs.append((o, end - o, t, tn - t))
    # Init runs up to the Cues, which YouTube lists as the index range.
    return (0, cues[0] - 1), (cues[0], cues[1]), segs

FORMATS = []

def load(directory):
    specs = [
        (137, 'v.mp4', 'video/mp4', 'avc1.64000d', True), (140, 'a.m4a', 'audio/mp4', 'mp4a.40.2', False),
        (248, 'v.webm', 'video/webm', 'vp9', True), (251, 'a.webm', 'audio/webm', 'opus', False),
    ]
    for itag, name, mime, codecs, video in specs:
        data = open(f'{directory}/{name}', 'rb').read()
        init, index, segs = (webm_index if name.endswith('webm') else mp4_index)(data)
        FORMATS.append(dict(itag=itag, lmt=1000 + itag, data=data, mime=mime, codecs=codecs, video=video,
                            init=init, index=index, segs=segs))

def find(itag): return next(f for f in FORMATS if f['itag'] == itag)

class Handler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    redirected = False

    def log_message(self, *a): pass

    def do_GET(self):
        if self.path.startswith('/info.json'):
            body = json.dumps([dict(itag=f['itag'], lmt=f['lmt'], mime=f['mime'], codecs=f['codecs'], video=f['video'],
                                    init='%d-%d' % f['init'], index='%d-%d' % f['index'], clen=len(f['data']),
                                    durationMs=f['segs'][-1][2] + f['segs'][-1][3]) for f in FORMATS]).encode()
            self.send_response(200); self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(body))); self.end_headers(); self.wfile.write(body)
        else:
            self.send_response(404); self.send_header('Content-Length', '0'); self.end_headers()

    def do_POST(self):
        body = self.rfile.read(int(self.headers['Content-Length']))
        req = parse(body)
        out = bytearray()
        if not Handler.redirected:
            Handler.redirected = True
            out += part(43, msg((1, 'http://%s/sabr2?x=1' % self.headers['Host'])))
        else:
            state = parse(req[1][0])
            t = state.get(28, [0])[0]
            types = state.get(40, [0])[0]
            sel = 17 if types == 2 else 16
            itag = parse(req[sel][0])[1][0]
            have = {parse(x)[1][0] for x in req.get(2, [])}
            f = find(itag)
            hid = 1
            def send(is_init, seq, data, start, start_ms=0, dur=0):
                nonlocal hid
                out.extend(part(20, msg((1, hid), (2, 'testvideo'), (3, itag), (4, f['lmt']), (6, start), (8, is_init),
                                        (9, seq if not is_init else None), (11, start_ms), (12, dur),
                                        (13, msg((1, itag), (2, f['lmt']))), (14, len(data)))))
                for i in range(0, len(data), 32768):
                    out.extend(part(21, ump_varint(hid) + data[i:i + 32768]))
                out.extend(part(22, ump_varint(hid)))
                hid += 1
            if itag not in have:
                send(True, 0, f['data'][:f['index'][1] + 1], 0)
            first = 0
            for i, s in enumerate(f['segs']):
                if s[2] <= t: first = i
            for i in range(first, min(first + 3, len(f['segs']))):
                o, size, sm, dur = f['segs'][i]
                send(False, i + 1, f['data'][o:o + size], o, sm, dur)
            out += part(35, msg((1, 10000), (2, 10000), (7, b'cookie')))
        self.send_response(200)
        self.send_header('Content-Type', 'application/vnd.yt-ump')
        self.send_header('Content-Length', str(len(out)))
        self.end_headers()
        self.wfile.write(bytes(out))

if __name__ == '__main__':
    load(sys.argv[2])
    for f in FORMATS:
        print(f['itag'], 'init', f['init'], 'index', f['index'], 'segs', len(f['segs']), f['segs'][:2], flush=True)
    ThreadingHTTPServer(('0.0.0.0', int(sys.argv[1])), Handler).serve_forever()
