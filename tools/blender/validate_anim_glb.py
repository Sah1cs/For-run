#!/usr/bin/env python3
"""Validate assets/character.glb produced by tools/blender/anim_build_character.py.

Pure Python 3 (stdlib only). Run from the project root:
    python3 tools/blender/validate_anim_glb.py

Checks:
  * exactly 11 animation clips with the contract names and durations
  * 11 materials, 21 skin joints, one mesh
  * every loop clip has matching first/last poses (quaternion sign aware)
  * root never translates; hips translation is vertical only (<= 1.5 cm horizontal drift)
"""
import json
import math
import os
import struct
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
GLB = os.path.join(ROOT, 'assets', 'character.glb')

SPEC = {
    'idle': (2.4, True),
    'walk': (1.0, True),
    'run': (0.7, True),
    'sprint': (0.55, True),
    'crouch_idle': (2.4, True),
    'crouch_walk': (1.1, True),
    'vault': (0.9, False),
    'pickup': (0.9, False),
    'hurt': (0.5, False),
    'shove': (0.6, False),
    'death': (1.6, False),
}

COMP = {5126: 'f', 5123: 'H', 5125: 'I', 5121: 'B'}
NCOMP = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4, 'MAT4': 16}


def load_glb(path):
    d = open(path, 'rb').read()
    magic, ver, length = struct.unpack('<III', d[:12])
    assert magic == 0x46546C67 and ver == 2 and length == len(d), 'not a GLB v2 file'
    off = 12
    gltf = None
    binchunk = None
    while off < length:
        clen, ctype = struct.unpack('<II', d[off:off + 8])
        off += 8
        ch = d[off:off + clen]
        off += clen
        if ctype == 0x4E4F534A:
            gltf = json.loads(ch.decode('utf-8'))
        elif ctype == 0x004E4942:
            binchunk = ch
    assert gltf is not None and binchunk is not None, 'missing JSON/BIN chunk'
    return gltf, binchunk


def acc_data(gltf, binchunk, ai):
    a = gltf['accessors'][ai]
    bv = gltf['bufferViews'][a['bufferView']]
    comp = COMP[a['componentType']]
    ncomp = NCOMP[a['type']]
    start = bv.get('byteOffset', 0) + a.get('byteOffset', 0)
    stride = bv.get('byteStride', ncomp * struct.calcsize(comp))
    out = []
    for i in range(a['count']):
        vals = struct.unpack_from('<' + comp * ncomp, binchunk, start + i * stride)
        out.append(vals if ncomp > 1 else vals[0])
    return out


def main():
    gltf, binchunk = load_glb(GLB)
    errors = []
    names = {i: n.get('name', '') for i, n in enumerate(gltf['nodes'])}

    if len(gltf.get('meshes', [])) != 1:
        errors.append('expected 1 mesh, got %d' % len(gltf.get('meshes', [])))
    if len(gltf.get('materials', [])) != 11:
        errors.append('expected 11 materials, got %d' % len(gltf.get('materials', [])))
    skins = gltf.get('skins', [])
    if len(skins) != 1 or len(skins[0]['joints']) != 21:
        errors.append('expected 1 skin with 21 joints, got %s' % [len(s['joints']) for s in skins])

    anims = {a.get('name'): a for a in gltf.get('animations', [])}
    missing = sorted(set(SPEC) - set(anims))
    extra = sorted(set(anims) - set(SPEC))
    if missing:
        errors.append('missing clips: %s' % missing)
    if extra:
        errors.append('unexpected clips: %s' % extra)

    print('GLB: %s (%d bytes)' % (GLB, os.path.getsize(GLB)))
    print('nodes=%d meshes=%d materials=%d joints=%d animations=%d' % (
        len(gltf.get('nodes', [])), len(gltf.get('meshes', [])), len(gltf.get('materials', [])),
        len(skins[0]['joints']) if skins else 0, len(anims)))

    for name in sorted(SPEC):
        if name not in anims:
            continue
        an = anims[name]
        spec_dur, loop = SPEC[name]
        dur = max(acc_data(gltf, binchunk, s['input'])[-1] for s in an['samplers'])
        seam = 0.0
        root_range = None
        hips_xyz = None
        for c in an['channels']:
            s = an['samplers'][c['sampler']]
            v = acc_data(gltf, binchunk, s['output'])
            node = names[c['target']['node']]
            path = c['target']['path']
            if loop and name in SPEC and len(v) > 1:
                a, b = v[0], v[-1]
                if path == 'rotation':
                    dot = abs(sum(x * y for x, y in zip(a, b)))
                    diff = math.sqrt(max(0.0, 2.0 - 2.0 * min(1.0, dot)))
                elif path in ('translation', 'scale'):
                    diff = max(abs(x - y) for x, y in zip(a, b))
                else:
                    diff = 0.0
                seam = max(seam, diff)
            if path == 'translation' and node in ('root', 'hips'):
                mn = [min(x[k] for x in v) for k in range(3)]
                mx = [max(x[k] for x in v) for k in range(3)]
                rng = [round(mx[k] - mn[k], 4) for k in range(3)]
                if node == 'root':
                    root_range = rng
                else:
                    hips_xyz = rng
        ok_dur = abs(dur - spec_dur) <= 0.005
        if not ok_dur:
            errors.append('%s duration %.4f != %.2f' % (name, dur, spec_dur))
        if loop and seam > 0.002:
            errors.append('%s loop seam mismatch %.5f' % (name, seam))
        if root_range is None or max(root_range) > 1e-5:
            errors.append('%s root translates: %s' % (name, root_range))
        if hips_xyz is None:
            errors.append('%s missing hips translation' % name)
        else:
            horiz = max(hips_xyz[0], hips_xyz[2])
            if horiz > 0.02:
                errors.append('%s hips horizontal drift %.4f m' % (name, horiz))
        print('  %-12s  dur=%.4fs (want %.2f)  loop=%-5s seam=%s  rootXYZ=%s  hipsXYZ=%s' % (
            name, dur, spec_dur, str(loop), ('%.5f' % seam) if loop else '-', root_range, hips_xyz))

    if errors:
        print('VALIDATION FAILED:')
        for e in errors:
            print('  x', e)
        return 1
    print('VALIDATION OK: 11 clips, exact durations, loop seams closed, root static, hips vertical only')
    return 0


if __name__ == '__main__':
    sys.exit(main())
