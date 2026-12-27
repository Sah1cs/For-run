"""
rig_verify_glb.py -- independent verification of assets/character_base.glb

Run: blender --background --python tools/blender/rig_verify_glb.py

Part A parses the GLB container directly (glTF space: +X, +Y up, +Z forward)
and checks bounds, orientation, skin, joints, weights, materials, animations.
Part B imports the GLB into a fresh empty Blender scene and re-checks mesh,
armature, bones, vertex groups and weights.
"""
import bpy
import json
import os
import struct
import sys
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
GLB_PATH = os.path.join(ROOT, 'assets', 'character_base.glb')
BLEND_PATH = os.path.join(ROOT, 'assets', 'source', 'character_rig.blend')
PREVIEW_DIR = os.path.join(ROOT, 'docs', 'previews')
PREVIEWS = ['character_front.png', 'character_side.png', 'character_3q.png']
EXPECTED_BONES = ['root', 'hips', 'spine', 'chest', 'neck', 'head', 'pack',
                  'shoulder.L', 'upper_arm.L', 'lower_arm.L', 'hand.L',
                  'shoulder.R', 'upper_arm.R', 'lower_arm.R', 'hand.R',
                  'thigh.L', 'shin.L', 'foot.L', 'thigh.R', 'shin.R', 'foot.R']

FAILS = []


def check(cond, msg):
    print('  [%s] %s' % ('OK' if cond else 'FAIL', msg))
    if not cond:
        FAILS.append(msg)


def section(t):
    print('\n=== %s ===' % t)


# ---------------------------------------------------------------------------
# Part A: raw GLB parse
# ---------------------------------------------------------------------------
COMP = {5120: ('b', 1), 5121: ('B', 1), 5122: ('h', 2), 5123: ('H', 2), 5125: ('I', 4), 5126: ('f', 4)}
NCOMP = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4, 'MAT2': 4, 'MAT3': 9, 'MAT4': 16}


def read_accessor(g, bin_data, idx):
    acc = g['accessors'][idx]
    bv = g['bufferViews'][acc['bufferView']]
    fmt, sz = COMP[acc['componentType']]
    nc = NCOMP[acc['type']]
    count = acc['count']
    stride = bv.get('byteStride', sz * nc)
    off = bv.get('byteOffset', 0) + acc.get('byteOffset', 0)
    out = []
    for i in range(count):
        vals = struct.unpack_from('<' + fmt * nc, bin_data, off + i * stride)
        if acc.get('normalized'):
            div = {5121: 255.0, 5123: 65535.0, 5120: 127.0, 5122: 32767.0}[acc['componentType']]
            vals = tuple(v / div for v in vals)
        out.append(vals)
    return out


section('A. RAW GLB (glTF space: +X, +Y up, +Z forward, metres)')
raw = open(GLB_PATH, 'rb').read()
magic, version, total_len = struct.unpack_from('<4sII', raw, 0)
check(magic == b'glTF' and version == 2, 'GLB magic/version = %r v%d, size=%d bytes' % (magic, version, total_len))
check(total_len == len(raw), 'GLB declared length matches file size (%d)' % len(raw))
pos = 12
chunks = []
while pos < len(raw):
    clen, ctype = struct.unpack_from('<I4s', raw, pos)
    chunks.append((ctype, raw[pos + 8: pos + 8 + clen]))
    pos += 8 + clen
g = json.loads(chunks[0][1].decode('utf-8'))
bin_data = chunks[1][1]
print('  generator: %s  |  asset version: %s' % (g['asset'].get('generator'), g['asset'].get('version')))
print('  chunks: %s' % ', '.join('%s(%d)' % (c[0].decode(), len(c[1])) for c in chunks))
check(not g.get('images') and not g.get('textures'), 'no images / textures (flat colours only)')
check(not g.get('animations'), 'no animations in base GLB')
buf0 = g['buffers'][0]
check(len(g['buffers']) == 1 and 'uri' not in buf0, 'single embedded BIN buffer, no external URI')
check(buf0['byteLength'] <= len(bin_data), 'buffer byteLength %d <= BIN chunk %d' % (buf0['byteLength'], len(bin_data)))
check(len(g.get('skins', [])) == 1, 'exactly one skin')
check(len(g.get('meshes', [])) == 1, 'exactly one mesh in GLB (%s)' % ', '.join(m['name'] for m in g.get('meshes', [])))
mesh_nodes = [n for n in g['nodes'] if 'mesh' in n]
print('  nodes (%d): mesh nodes=%s' % (len(g['nodes']), ', '.join(n['name'] for n in mesh_nodes)))
check(len(mesh_nodes) == 1 and 'skin' in mesh_nodes[0], 'single skinned mesh node "%s"' % mesh_nodes[0]['name'])

nodes = g['nodes']
skin = g['skins'][0]
joint_names = [nodes[j]['name'] for j in skin['joints']]
print('  skin joints (%d): %s' % (len(joint_names), ', '.join(joint_names)))
check(len(joint_names) <= 24, 'deform bone / joint count %d <= 24' % len(joint_names))
check(sorted(joint_names) == sorted(EXPECTED_BONES), 'joint names match expected FK skeleton (%d bones)' % len(EXPECTED_BONES))
check('inverseBindMatrices' in skin, 'skin has inverseBindMatrices')

print('  materials (%d):' % len(g['materials']))
for m in g['materials']:
    pbr = m.get('pbrMetallicRoughness', {})
    bcf = pbr.get('baseColorFactor', [1, 1, 1, 1])
    print('    %-12s baseColorFactor=[%.3f, %.3f, %.3f, %.3f] metallic=%.2f rough=%.2f' %
          (m['name'], bcf[0], bcf[1], bcf[2], bcf[3], pbr.get('metallicFactor', 1.0), pbr.get('roughnessFactor', 1.0)))
    check('baseColorTexture' not in pbr and 'normalTexture' not in m and 'emissiveTexture' not in m,
          'material %s has no textures' % m['name'])

prim_pos = {}
all_pos = []
tri_total = 0
vert_total = 0
w_zero = 0
w_bad_sum = 0
w_max_inf = 0
w_min_sum = 9.0
w_max_sum = 0.0
bad_joint = 0
prim_count = 0
for mesh in g['meshes']:
    for prim in mesh['primitives']:
        prim_count += 1
        mat = g['materials'][prim['material']]['name']
        pos_list = read_accessor(g, bin_data, prim['attributes']['POSITION'])
        idx_list = read_accessor(g, bin_data, prim['indices'])
        tris = len(idx_list) // 3
        tri_total += tris
        vert_total += len(pos_list)
        prim_pos.setdefault(mat, []).extend(pos_list)
        all_pos.extend(pos_list)
        assert prim.get('mode', 4) == 4, 'primitive mode must be TRIANGLES'
        pr = g['accessors'][prim['attributes']['POSITION']]
        # printed accessor bounds vs real data
        rmin = [min(p[k] for p in pos_list) for k in range(3)]
        rmax = [max(p[k] for p in pos_list) for k in range(3)]
        for k in range(3):
            if 'min' in pr:
                assert abs(pr['min'][k] - rmin[k]) < 1e-5 and abs(pr['max'][k] - rmax[k]) < 1e-5
        attrs = sorted(prim['attributes'].keys())
        w_acc = g['accessors'][prim['attributes']['WEIGHTS_0']]
        w_list = read_accessor(g, bin_data, prim['attributes']['WEIGHTS_0'])
        j_list = read_accessor(g, bin_data, prim['attributes']['JOINTS_0'])
        for w, j in zip(w_list, j_list):
            act = [x for x in w if x > 1e-6]
            s = sum(w)
            if not act:
                w_zero += 1
            if abs(s - 1.0) > 1e-3:
                w_bad_sum += 1
            w_max_inf = max(w_max_inf, len(act))
            w_min_sum = min(w_min_sum, s)
            w_max_sum = max(w_max_sum, s)
            if any(jj >= len(joint_names) for jj, ww in zip(j, w) if ww > 1e-6):
                bad_joint += 1
        print('  prim %-12s tris=%5d verts=%5d attrs=%s' % (mat, tris, len(pos_list), ','.join(attrs)))

print('  totals: primitives=%d  triangles=%d  GLB vertices=%d' % (prim_count, tri_total, vert_total))
check(tri_total <= 8000, 'triangle count %d <= 8000' % tri_total)
check(4000 <= tri_total <= 7000, 'triangle count %d within target 4000-7000' % tri_total)
check(w_zero == 0, 'GLB vertices with zero total weight: %d' % w_zero)
check(w_bad_sum == 0, 'GLB vertices with weight sum != 1 (tol 1e-3): %d (sum range %.4f..%.4f)' % (w_bad_sum, w_min_sum, w_max_sum))
check(w_max_inf <= 4, 'max influences per GLB vertex: %d (<= 4)' % w_max_inf)
check(bad_joint == 0, 'vertices referencing invalid joint index: %d' % bad_joint)

mn = [min(p[k] for p in all_pos) for k in range(3)]
mx = [max(p[k] for p in all_pos) for k in range(3)]
print('  GLB bounds: X [%.3f, %.3f]  Y(up) [%.3f, %.3f]  Z(fwd) [%.3f, %.3f]' %
      (mn[0], mx[0], mn[1], mx[1], mn[2], mx[2]))
print('  height=%.3f m  width(X)=%.3f m  depth(Z)=%.3f m  y_min=%.4f' %
      (mx[1] - mn[1], mx[0] - mn[0], mx[2] - mn[2], mn[1]))
check(abs(mn[1]) < 0.002, 'feet at ground: y_min=%.4f ~ 0' % mn[1])
check(abs((mx[1] - mn[1]) - 1.80) < 0.02, 'height %.3f m ~ 1.80 m' % (mx[1] - mn[1]))
check(abs(mn[0] + mx[0]) < 0.02, 'centred on X: x_min=%.3f x_max=%.3f' % (mn[0], mx[0]))
check(abs(0.5 * (mn[2] + mx[2])) < 0.30, 'origin between feet in Z (mid=%.3f)' % (0.5 * (mn[2] + mx[2])))


def mz(name, ylo=-9, yhi=9, xlim=9):
    pts = [p for p in prim_pos[name] if ylo <= p[1] <= yhi and abs(p[0]) <= xlim]
    return min(p[2] for p in pts), max(p[2] for p in pts), len(pts)


print('  orientation probes (glTF +Z must be the face/front direction):')
bz = mz('boots', ylo=-1, yhi=0.25)
print('    boots (y<0.25):       z min=%.3f max=%.3f  (toe should be at +Z)' % bz[:2])
check(bz[1] > 0.17 and bz[0] > -0.12 and bz[1] > abs(bz[0]), 'boot toes extend toward +Z (toe %.3f, heel %.3f)' % (bz[1], bz[0]))
sk = mz('skin', ylo=1.58, yhi=1.82)
print('    skin head (y>1.58):   z min=%.3f max=%.3f  (nose tip at +Z, back of skull at -Z)' % sk[:2])
check(sk[1] > 0.125 and sk[0] < -0.08, 'head profile: nose at +Z (%.3f), back of skull at -Z (%.3f)' % (sk[1], sk[0]))
nose = mz('skin', ylo=1.64, yhi=1.72, xlim=0.03)
print('    nose region (|x|<0.03, 1.64<y<1.72): z max=%.3f' % nose[1])
check(nose[1] > 0.125, 'nose tip protrudes toward +Z (z=%.3f)' % nose[1])
pk = mz('pack', ylo=0.95)   # torso height only (the hip pouch also uses the 'pack' colour)
print('    pack (y>=0.95):       z min=%.3f max=%.3f  (backpack must sit behind, at -Z)' % pk[:2])
check(pk[1] < -0.10 and pk[0] < -0.30, 'backpack is behind the body (z %.3f..%.3f)' % (pk[0], pk[1]))
eye = mz('eye', ylo=1.60, yhi=1.80)
print('    eyes (eye material):  z min=%.3f max=%.3f  (in front of head, +Z)' % eye[:2])
check(eye[1] > 0.09, 'eyes are on the +Z side (max z=%.3f)' % eye[1])

# arm span sanity: hands (skin material) left(+X)/right(-X)
sl = mz('skin', ylo=0.80, yhi=1.10)
skin_low = [p for p in prim_pos['skin'] if 0.80 <= p[1] <= 1.10]
print('    hands: |x| max=%.3f at y~%.2f (A-pose, arms 45 deg down)' %
      (max(abs(p[0]) for p in skin_low), min(p[1] for p in skin_low)))

section('B. FRESH BLENDER IMPORT')
bpy.ops.wm.read_factory_settings(use_empty=True)
bpy.ops.import_scene.gltf(filepath=GLB_PATH)
objs = [o for o in bpy.context.scene.objects if 'glTF_not_exported' not in [c.name for c in o.users_collection]]
helpers = [o.name for o in bpy.context.scene.objects if o not in objs]
arms = [o for o in objs if o.type == 'ARMATURE']
meshes = [o for o in objs if o.type == 'MESH']
print('  imported objects: %s   (importer helper objects ignored: %s)' %
      (', '.join('%s(%s)' % (o.name, o.type) for o in objs), ', '.join(helpers) or 'none'))
check(len(arms) == 1, 'armature objects: %d' % len(arms))
check(len(meshes) == 1, 'mesh objects: %d' % len(meshes))
arm = arms[0]
mesh_obj = meshes[0]
bones = [b.name for b in arm.data.bones]
print('  armature "%s": %d bones: %s' % (arm.name, len(bones), ', '.join(bones)))
check(sorted(bones) == sorted(EXPECTED_BONES), 'imported bone names match expected set')
check(len(arm.data.bones) <= 24, 'bones %d <= 24' % len(bones))
mods = [m for m in mesh_obj.modifiers if m.type == 'ARMATURE']
check(len(mods) == 1 and mods[0].object == arm, 'mesh has exactly one Armature modifier bound to the armature')
check(mesh_obj.parent == arm, 'mesh is parented to the armature')
check(not arm.animation_data or not arm.animation_data.action, 'no action on armature')
check(len(bpy.data.actions) == 0, 'no actions/animations in file')

me = mesh_obj.data
me.calc_loop_triangles()
tris_b = len(me.loop_triangles)
verts_b = len(me.vertices)
print('  mesh "%s": verts=%d tris=%d polys=%d materials=%d vertex_groups=%d' %
      (mesh_obj.name, verts_b, tris_b, len(me.polygons), len(me.materials),
       len(mesh_obj.vertex_groups)))
check(tris_b == tri_total, 'Blender triangle count %d == raw GLB %d' % (tris_b, tri_total))
check(len(mesh_obj.data.materials) == len(g['materials']), 'material slots %d == GLB materials %d' %
      (len(mesh_obj.data.materials), len(g['materials'])))

gname = {vg.index: vg.name for vg in mesh_obj.vertex_groups}
missing_names = [n for n in gname.values() if n not in bones]
check(not missing_names, 'all vertex groups map to bones (groups: %s)' % ', '.join(sorted(gname.values())))
per_bone = {n: 0 for n in bones}
zero = 0
bad_sum = 0
max_inf = 0
smin, smax = 9.0, 0.0
for v in me.vertices:
    ws = [(gname[ge.group], ge.weight) for ge in v.groups if ge.weight > 1e-6]
    if not ws:
        zero += 1
        continue
    s = sum(w for _, w in ws)
    if abs(s - 1.0) > 1e-3:
        bad_sum += 1
    smin = min(smin, s)
    smax = max(smax, s)
    max_inf = max(max_inf, len(ws))
    for n, w in ws:
        if w > 1e-6:
            per_bone[n] = per_bone.get(n, 0) + 1
print('  weights (Blender import): zero=%d bad_sum=%d max_influences=%d sum=%.4f..%.4f' %
      (zero, bad_sum, max_inf, smin, smax))
print('  verts touched per bone: %s' % ', '.join('%s:%d' % (b, per_bone.get(b, 0)) for b in bones))
check(zero == 0, 'every vertex has weights')
check(bad_sum == 0, 'every vertex weight sum ~ 1.0')
check(max_inf <= 4, 'max influences per vertex %d <= 4' % max_inf)
check(all(per_bone.get(b, 0) > 0 for b in bones if b != 'root'), 'every bone except root drives at least one vertex')

bb = [mesh_obj.matrix_world @ Vector(c) for c in mesh_obj.bound_box]
bmn = [min(v[k] for v in bb) for k in range(3)]
bmx = [max(v[k] for v in bb) for k in range(3)]
print('  Blender-space bounds (Z up, faces -Y): X[%.3f,%.3f] Y[%.3f,%.3f] Z[%.3f,%.3f]' %
      (bmn[0], bmx[0], bmn[1], bmx[1], bmn[2], bmx[2]))
check(abs(bmn[2]) < 0.002 and abs(bmx[2] - 1.80) < 0.02, 'Blender re-import: z_min=%.4f, height=%.3f' % (bmn[2], bmx[2] - bmn[2]))
check(abs(bmn[1] + mx[2]) < 0.02 and abs(bmx[1] + mn[2]) < 0.02,
      'glTF +Z maps to Blender -Y on re-import (face direction preserved)')

section('C. SOURCE BLEND + PREVIEWS')
check(os.path.isfile(BLEND_PATH) and os.path.getsize(BLEND_PATH) > 10000, 'blend exists: %s (%d bytes)' % (BLEND_PATH, os.path.getsize(BLEND_PATH)))
for p in PREVIEWS:
    fp = os.path.join(PREVIEW_DIR, p)
    check(os.path.isfile(fp) and os.path.getsize(fp) > 20000, 'preview exists: %s (%d bytes)' % (fp, os.path.getsize(fp) if os.path.isfile(fp) else -1))

# source blend check in a second fresh process is done by caller (rig_verify_blend.py)
print('\nRESULT: %s (%d failures)' % ('ALL CHECKS PASSED' if not FAILS else 'FAILURES', len(FAILS)))
for f in FAILS:
    print('  FAILED:', f)
if FAILS:
    sys.exit(1)
