"""Разбор .bbmodel техники: кости (без манекенов) и манекены player*."""
import json, re, base64, io, sys, os
import numpy as np
sys.path.insert(0, os.path.dirname(__file__))
from bake_clones import quads, rot

def parse(path):
    d = json.load(open(path))
    groups = {g['uuid']: g for g in d.get('groups', [])}
    els = {e['uuid']: e for e in d['elements']}
    info = lambda n: {**groups.get(n.get('uuid'), {}), **n}
    tex = d['textures']
    bones, players = [], {}
    def size(t):
        return t.get('uv_width') or d['resolution']['width'], t.get('uv_height') or d['resolution']['height']
    def cube_quads(c):
        out = {}
        for name, f in c['faces'].items():
            if f.get('texture') is None: continue
            i = f['texture']
            out.setdefault(i, {})[name] = f
        for i, faces in out.items():
            w, h = size(tex[i])
            yield i, list(quads({**c, 'faces': faces}, w, h))
    def mannequin(node, m, acc):
        g = info(node)
        o, r = np.array(g.get('origin') or [0, 0, 0], float), rot(g.get('rotation') or [0, 0, 0])
        T = np.eye(4); T[:3, :3] = r; T[:3, 3] = o - r @ o
        m = m @ T
        for c in node.get('children', []):
            if isinstance(c, dict): mannequin(c, m, acc)
            else:
                e = els[c]
                if 'from' not in e: continue
                a, b = np.array(e['from'], float), np.array(e['to'], float)
                er = rot(e.get('rotation') or [0, 0, 0]); eo = np.array(e.get('origin') or [0, 0, 0], float)
                pts = np.array([[x, y, z] for x in (a[0], b[0]) for y in (a[1], b[1]) for z in (a[2], b[2])])
                pts = (pts - eo) @ er.T + eo
                acc.append((e.get('name', ''), pts @ m[:3, :3].T + m[:3, 3]))
    def walk(node, parent, m):
        g = info(node); name = g.get('name', '')
        if re.fullmatch(r'player\d*', name):
            acc = []; mannequin(node, m, acc)
            o = np.array(g.get('origin') or [0, 0, 0], float)
            players[name] = {'origin': (m @ [*o, 1])[:3], 'yaw': (g.get('rotation') or [0, 0, 0])[1], 'cubes': acc}
            return
        o, r = np.array(g.get('origin') or [0, 0, 0], float), rot(g.get('rotation') or [0, 0, 0])
        T = np.eye(4); T[:3, :3] = r; T[:3, 3] = o - r @ o
        me = len(bones)
        bones.append([name, parent, list(o), list(g.get('rotation') or [0, 0, 0]), {}])
        for c in node.get('children', []):
            if isinstance(c, dict): walk(c, me, m @ T)
            elif els[c].get('type', 'cube') == 'cube' and els[c].get('export', True) is not False:
                for i, q in cube_quads(els[c]): bones[me][4].setdefault(i, []).extend(q)
    for n in d['outliner']:
        if isinstance(n, dict): walk(n, -1, np.eye(4))
    return d, bones, players
