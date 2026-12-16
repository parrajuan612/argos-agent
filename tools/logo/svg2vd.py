"""Convierte el SVG autotrazado del logo en un VectorDrawable simplificado.
Aplana las curvas, simplifica con Douglas-Peucker y agrupa contornos con sus huecos
para que cada <path> quede por debajo del límite de lint (VectorPath, 800 caracteres)."""
import re, sys

def bez(p0, p1, p2, p3, n=12):
    out = []
    for i in range(1, n + 1):
        t = i / n; u = 1 - t
        out.append((u**3*p0[0] + 3*u*u*t*p1[0] + 3*u*t*t*p2[0] + t**3*p3[0],
                    u**3*p0[1] + 3*u*u*t*p1[1] + 3*u*t*t*p2[1] + t**3*p3[1]))
    return out

def flatten(sub):
    toks = re.findall(r'[MLCZ]|-?\d+\.?\d*', sub)
    pts, i, cmd, cur = [], 0, None, None
    while i < len(toks):
        t = toks[i]
        if t in 'MLCZ':
            cmd = t; i += 1
            if t == 'Z': continue
        if cmd == 'M' or cmd == 'L':
            cur = (float(toks[i]), float(toks[i+1])); pts.append(cur); i += 2
        elif cmd == 'C':
            c = [(float(toks[i+k]), float(toks[i+k+1])) for k in (0, 2, 4)]
            pts += bez(cur, *c); cur = c[2]; i += 6
    return pts

def dp(pts, eps):
    if len(pts) < 3: return pts
    a, b = pts[0], pts[-1]
    dx, dy = b[0]-a[0], b[1]-a[1]; L = (dx*dx+dy*dy) ** .5 or 1e-9
    dmax, idx = 0, 0
    for k in range(1, len(pts)-1):
        d = abs(dy*(pts[k][0]-a[0]) - dx*(pts[k][1]-a[1])) / L
        if d > dmax: dmax, idx = d, k
    if dmax <= eps: return [a, b]
    return dp(pts[:idx+1], eps)[:-1] + dp(pts[idx:], eps)

def closed_dp(pts, eps):
    # parte el anillo en el punto más lejano al inicio para no perder esquinas
    far = max(range(len(pts)), key=lambda k: (pts[k][0]-pts[0][0])**2 + (pts[k][1]-pts[0][1])**2)
    r = dp(pts[:far+1], eps)[:-1] + dp(pts[far:] + [pts[0]], eps)[:-1]
    out = []
    for p in r:
        q = (round(p[0]), round(p[1]))
        if not out or out[-1] != q: out.append(q)
    return out

def bbox(pts):
    xs = [p[0] for p in pts]; ys = [p[1] for p in pts]
    return min(xs), min(ys), max(xs), max(ys)

def ring_str(r):
    s = 'M' + '%d,%d' % r[0]
    s += 'L' + ' '.join('%d,%d' % p for p in r[1:])
    return s + 'Z'

src, eps = sys.argv[1], float(sys.argv[2])
svg = open(src).read()
d = re.search(r' d="([^"]+)"', svg).group(1)
fill = re.search(r'fill="(#[0-9a-fA-F]{6})"', svg).group(1)
vw, vh = map(float, re.search(r'viewBox="0 0 (\S+) (\S+)"', svg).groups())
rings = [closed_dp(flatten(s), eps) for s in re.findall(r'M[^M]*', d)]
boxes = [bbox(r) for r in rings]
inside = lambda a, b: a[0] >= b[0] and a[1] >= b[1] and a[2] <= b[2] and a[3] <= b[3] and a != b
groups = {}
for i, bi in enumerate(boxes):
    parent = next((j for j, bj in enumerate(boxes) if inside(bi, bj)), None)
    groups.setdefault(i if parent is None else parent, []).append(i)
paths = []
for root, members in sorted(groups.items(), key=lambda kv: boxes[kv[0]][0]):
    members = sorted(members, key=lambda k: k != root)
    paths.append(''.join(ring_str(rings[k]) for k in members))
w = 200  # VectorRaster de lint: tamaño intrínseco máximo 200dp; la vista lo escala sin perder nitidez
print('<?xml version="1.0" encoding="utf-8"?>')
print('<!-- Generado desde docs/%s con tools/logo/svg2vd.py (eps=%s). No editar a mano. -->' % (src.split('/')[-1], eps))
print('<vector xmlns:android="http://schemas.android.com/apk/res/android"')
print('    android:width="%ddp"\n    android:height="%ddp"' % (w, round(w * vh / vw)))
print('    android:viewportWidth="%g"\n    android:viewportHeight="%g">' % (vw, vh))
for p in paths:
    print('    <path\n        android:fillColor="%s"\n        android:fillType="evenOdd"\n        android:pathData="%s" />' % (fill, p))
print('</vector>')
print('max path len', max(map(len, paths)), 'paths', len(paths), file=sys.stderr)
