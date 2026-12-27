"""Перепекает модели с манекенами, создаёт Seats.java (места) и Hulls.java (коллизия).
python3 tools/bake_vehicles.py"""
import base64, re, struct, sys, os
import numpy as np
sys.path.insert(0, os.path.dirname(__file__))
from bake_clones import write, RES
from bbm import parse

J = 'src/main/java/dev/noen/swvehicles/'
MODELS = {'laat': 'laat_geo2', 'ywing': 'y-wing_clone-era_geo', 'tx130': 'tx130_sabertank_sw_far_geo2',
          'arc170': 'arc170_geo2', 'juggernaut': 'havw_a6_turbo_tank_geo3'}
ALL = ['arc170', 'atrt', 'barc', 'eta2', 'juggernaut', 'laat', 'gunship', 'tx130', 'ywing']
kinds = open(J + 'Kind.java').read()

def read_bin(name):
    d = open(RES + f'models/{name}.bin', 'rb').read(); p = 0
    def u(f):
        nonlocal p
        v = struct.unpack_from('>' + f, d, p); p += struct.calcsize('>' + f); return v
    out = []
    from bake_clones import rot
    mats = []
    for i in range(u('i')[0]):
        n = u('H')[0]; bone = d[p:p + n].decode(); p += n
        parent = u('i')[0]; pivot = np.array(u('3f')); r = u('3f'); count = u('i')[0]
        q = np.array(u(f'{count * 23}f')).reshape(-1, 23)
        m = np.eye(4); m[:3, :3] = rot(r); m[:3, 3] = pivot - rot(r) @ pivot
        if parent >= 0: m = mats[parent] @ m
        mats.append(m)
        v = q[:, :20].reshape(-1, 4, 5)[:, :, :3] @ m[:3, :3].T + m[:3, 3]
        out.append((bone, v, q[:, 20:] @ m[:3, :3].T))
    return out

# ---------- модели и места ----------
seats = {}
for kind, file in MODELS.items():
    d, bones, players = parse(f'tools/vehicles/{file}.bbmodel')
    write(kind, [[n, parent, pivot, r, q.get(0, [])] for n, parent, pivot, r, q in bones])
    png = base64.b64decode(d['textures'][0]['source'].split(',')[1])
    open(RES + f'textures/entity/{kind}.png', 'wb').write(png)
    scale = 0.9375
    out = []
    for name in sorted(players, key=lambda n: int(n[6:] or 0)):
        p = players[name]
        every = np.concatenate([c for _, c in p['cubes']])
        body = np.concatenate([c for n, c in p['cubes'] if n == 'body']).mean(0)
        standing = np.ptp(every[:, 1]) > 30
        if standing:
            y = every[:, 1].min()
        else:
            # центр бёдер = макушка минус голова и туловище; пассажир ставится на 0.65 блока ниже точки
            y = every[:, 1].max() - 20 - (0.703 - 0.65) * 16 / scale
        yaw = (-p['yaw']) % 360
        out.append([body[0], y, body[2], yaw, 1 if standing else 0])
    seats[kind] = out
    print(kind, 'мест', len(out), 'стоя', sum(s[4] for s in out))

def row(v): return '{' + ', '.join(f'{x:.2f}f'.replace('-0.00f', '0f') for x in v) + '}'
body = ''.join(f'            case {k.upper()} -> new float[][]{{\n                    ' + ',\n                    '.join(row(s) for s in v) + '};\n'
               for k, v in seats.items())
open(J + 'Seats.java', 'w').write(f'''package dev.noen.swvehicles;

/** Места: {{x, y, z в пикселях модели, поворот в градусах, 1 = стоя}}. Создано tools/bake_vehicles.py по манекенам. */
public final class Seats {{
    public static float[][] of(Kind kind) {{
        return switch (kind) {{
{body}            default -> {{
                float[][] out = new float[kind.seats.length][];
                for (int i = 0; i < out.length; i++) out[i] = new float[]{{kind.seats[i][0], kind.seats[i][1], kind.seats[i][2], 0, 0}};
                yield out;
            }}
        }};
    }}
}}
''')

# ---------- коллизия ----------
SKIP = re.compile(r'(?i)flame|fire|scanner|heatbar|shield|speed|light|antenna|wingblaster|cannon|gun|canopy|window')

def hull(kind):
    scale = 0.9375 if kind in MODELS else float(re.search(kind.upper() + r'\(.*?f, \d+, ([\d.]+)f', kinds, re.S).group(1))
    block = 16 / scale * (1.6 if kind in ('laat', 'ywing', 'juggernaut') else 1)  # крупной технике клетки больше
    tops, bottoms = {}, {}
    for bone, verts, normals in read_bin(kind):
        if SKIP.search(bone): continue
        for v, n in zip(verts, normals):
            lo, hi = v.min(0), v.max(0)
            up = abs(n[1]) > 0.7 and (hi[0] - lo[0]) * (hi[2] - lo[2]) >= 6
            for cx in range(int(np.floor(lo[0] / block)), int(np.floor(hi[0] / block)) + 1):
                for cz in range(int(np.floor(lo[2] / block)), int(np.floor(hi[2] / block)) + 1):
                    cell = (cx, cz)
                    bottoms[cell] = min(bottoms.get(cell, 1e9), lo[1])
                    if up:
                        # какая часть клетки накрыта гранью
                        w = max(0, min(hi[0], (cx + 1) * block) - max(lo[0], cx * block))
                        h = max(0, min(hi[2], (cz + 1) * block) - max(lo[2], cz * block))
                        tops.setdefault(cell, []).append((hi[1], w * h / block ** 2))
    top = {}
    for cell, faces in tops.items():
        covered = 0
        for y, part in sorted(faces, reverse=True):  # сверху вниз, пока не наберётся четверть клетки
            covered += part
            if covered >= 0.25:
                top[cell] = y
                break
    free, boxes = set(top), []
    for k in (4, 3, 2, 1):
        for cell in sorted(free):
            square = [(cell[0] + i, cell[1] + j) for i in range(k) for j in range(k)]
            if not all(c in free for c in square): continue
            ys = [top[c] for c in square]
            if max(ys) - min(ys) > 0.45 * block: continue
            free -= set(square)
            y1 = float(np.mean(ys))
            y0 = min(min(bottoms[c] for c in square), y1 - 3)
            y0 = max(y0, y1 - 3 * block)  # не толще трёх блоков
            boxes.append([(cell[0] + k / 2) * block, y0, (cell[1] + k / 2) * block, k * block, y1 - y0])
    return boxes

arrays = {k: hull(k) for k in ALL}
for k, v in arrays.items(): print(k, 'боксов', len(v))
body = ''.join(f'            case {k.upper()} -> new float[][]{{\n                    ' + ',\n                    '.join(row(s) for s in v) + '};\n'
               for k, v in arrays.items())
open(J + 'Hulls.java', 'w').write(f'''package dev.noen.swvehicles;

/** Коллизия: {{x, нижний y, z центра, сторона квадрата, высота}} в пикселях модели. Создано tools/bake_vehicles.py. */
public final class Hulls {{
    public static float[][] of(Kind kind) {{
        return switch (kind) {{
{body}        }};
    }}
}}
''')
