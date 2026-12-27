"""
rig_build_character.py -- For Run: original low-poly survivor (base model + rig)

Run:  blender --background --python tools/blender/rig_build_character.py

Builds everything procedurally (no external assets, no textures):
  * single skinned mesh "Survivor" (flat-colour Principled materials)
  * single armature "SurvivorRig" (23 deform bones, FK only, no constraints)
  * saves   assets/source/character_rig.blend
  * exports assets/character_base.glb (Y-up, metres, feet y=0, faces +Z, no animations)
  * renders docs/previews/character_front.png, character_side.png, character_3q.png

Design is original: worn olive hooded jacket, scarf, dark cargo trousers,
scuffed boots, canvas backpack with bedroll, small flashlight on the strap.
"""
import bpy
import math
import os
import sys
import time
from math import radians
from mathutils import Vector, Matrix, Euler

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
if HERE not in sys.path:
    sys.path.insert(0, HERE)
import rig_lib as L  # noqa: E402
from rig_lib import clamp  # noqa: E402

BLEND_PATH = os.path.join(ROOT, 'assets', 'source', 'character_rig.blend')
GLB_PATH = os.path.join(ROOT, 'assets', 'character_base.glb')
PREVIEW_DIR = os.path.join(ROOT, 'docs', 'previews')
SAMPLES = int(os.environ.get('RIG_SAMPLES', '24'))
RES_X = int(os.environ.get('RIG_RES_X', '640'))
RES_Y = int(os.environ.get('RIG_RES_Y', '800'))
NO_RENDER = os.environ.get('RIG_NO_RENDER', '0') == '1'

for _p in (os.path.dirname(BLEND_PATH), os.path.dirname(GLB_PATH), PREVIEW_DIR):
    os.makedirs(_p, exist_ok=True)

T0 = time.time()


def log(msg):
    print('[rig] %6.1fs  %s' % (time.time() - T0, msg))
    sys.stdout.flush()


# ---------------------------------------------------------------------------
# fresh scene + materials
# ---------------------------------------------------------------------------
bpy.ops.wm.read_factory_settings(use_empty=True)
SCENE = bpy.context.scene
COL = SCENE.collection
try:
    bpy.context.preferences.filepaths.save_version = 0  # no .blend1 backups
except Exception:
    pass

PALETTE = [
    ('skin',        '#a97e65', 0.72, 0.0),
    ('jacket',      '#56543a', 0.88, 0.0),
    ('jacket_trim', '#37362a', 0.90, 0.0),
    ('pants',       '#2e3135', 0.90, 0.0),
    ('boots',       '#47372a', 0.78, 0.0),
    ('pack',        '#736544', 0.90, 0.0),
    ('scarf',       '#86452f', 0.92, 0.0),
    ('hair',        '#261e18', 0.80, 0.0),
    ('dark',        '#191817', 0.70, 0.0),
    ('metal',       '#8f9598', 0.40, 0.7),
    ('eye',         '#cfc6b6', 0.55, 0.0),
]
MATS = L.make_materials(PALETTE)
PB = L.PartBuilder(COL, MATS)

# ---------------------------------------------------------------------------
# skeleton landmarks (Blender space: faces -Y, +X = character's left, Z up)
# ---------------------------------------------------------------------------
SHO = Vector((0.208, 0.006, 1.438))            # left shoulder joint
ARM_D = Vector((math.sqrt(0.5), 0.0, -math.sqrt(0.5)))  # A-pose, 45 deg down
T_ELBOW, T_WRIST, T_TIP = 0.290, 0.575, 0.750
KNEE = Vector((0.105, -0.002, 0.500))
ANKLE = Vector((0.105, 0.008, 0.125))
HIP_L = Vector((0.100, 0.004, 0.925))

E_T = 0.82  # torso superellipse exponent (0.82 -> slightly boxy)


def mirror_v(v, sx):
    return Vector((v.x * sx, v.y, v.z))


def arm_point(sx, t):
    d = mirror_v(ARM_D, sx)
    s = mirror_v(SHO, sx)
    return s + d * t, s, d

# ---------------------------------------------------------------------------
# weight functions
# ---------------------------------------------------------------------------
TORSO_RINGS = [
    (0.0, 0.006, 0.845, 0.186, 0.142),
    (0.0, 0.006, 0.900, 0.190, 0.146),
    (0.0, 0.006, 0.980, 0.182, 0.140),
    (0.0, 0.004, 1.060, 0.170, 0.130),
    (0.0, 0.002, 1.150, 0.180, 0.136),
    (0.0, 0.000, 1.240, 0.192, 0.144),
    (0.0, 0.000, 1.330, 0.208, 0.148),
    (0.0, 0.004, 1.410, 0.214, 0.142),
    (0.0, 0.008, 1.465, 0.190, 0.120),
    (0.0, 0.010, 1.505, 0.118, 0.092),
]


def w_torso(co):
    z = co.z
    wh = clamp((1.07 - z) / 0.15, 0.0, 1.0)
    wc = clamp((z - 1.15) / 0.16, 0.0, 1.0)
    ws = max(0.0, 1.0 - wh - wc)
    d = {}
    if wh > 1e-4:
        d['hips'] = wh
    if ws > 1e-4:
        d['spine'] = ws
    if wc > 1e-4:
        d['chest'] = wc
    return d


def w_arm(side, sx):
    s, _, d = arm_point(sx, 0.0)
    sh, ua, la, ha = ('shoulder.' + side, 'upper_arm.' + side,
                      'lower_arm.' + side, 'hand.' + side)

    def f(co):
        t = (co - s).dot(d)
        if t < 0.07:
            return {sh: 0.55, ua: 0.45}
        if t < 0.235:
            return {ua: 1.0}
        if t < 0.345:
            k = (t - 0.235) / 0.11
            return {ua: 1.0 - k, la: k}
        if t < 0.56:
            return {la: 1.0}
        if t < 0.63:
            k = (t - 0.56) / 0.07 * 0.8
            return {la: 1.0 - k, ha: k}
        return {ha: 1.0}
    return f


def w_leg(side):
    th, sn = 'thigh.' + side, 'shin.' + side

    def f(co):
        z = co.z
        if z > 0.80:
            k = clamp((z - 0.80) / 0.10, 0.0, 1.0) * 0.75
            return {'hips': k, th: 1.0 - k}
        if z > 0.60:
            return {th: 1.0}
        if z > 0.40:
            k = (0.60 - z) / 0.20
            return {th: 1.0 - k, sn: k}
        return {sn: 1.0}
    return f


def w_boot(side):
    ft, sn = 'foot.' + side, 'shin.' + side

    def f(co):
        k = clamp((co.z - 0.10) / 0.11, 0.0, 0.55)
        if k <= 1e-4:
            return {ft: 1.0}
        return {sn: k, ft: 1.0 - k}
    return f


def w_neck(co):
    k = clamp((co.z - 1.455) / 0.11, 0.0, 1.0)
    return {'neck': k, 'chest': 1.0 - k} if k > 1e-4 else {'chest': 1.0}


def w_scarf(co):
    k = clamp((co.z - 1.46) / 0.13, 0.0, 1.0) * 0.6
    return {'neck': k, 'chest': 1.0 - k} if k > 1e-4 else {'chest': 1.0}


def w_hood(co):
    k = clamp((co.z - 1.50) / 0.22, 0.0, 0.5)
    return {'neck': k, 'chest': 1.0 - k} if k > 1e-4 else {'chest': 1.0}


def tsuf_y(x, z, front=True):
    cy, rx, ry = L.interp_rings(z, TORSO_RINGS)
    return L.superellipse_y(x, cy, rx, ry, E_T, front)


def front_bar(name, x, z0, z1, width, thick, mat, weights, bevel=0.006, out=0.004):
    p0 = Vector((x, tsuf_y(x, z0) - out, z0))
    p1 = Vector((x, tsuf_y(x, z1) - out, z1))
    d = (p1 - p0).normalized()
    m = L.frame_matrix((p0 + p1) * 0.5, d)          # local Y ~ +Y (inward)
    outdir = -(m.to_3x3() @ Vector((0.0, 1.0, 0.0)))
    m.translation = (p0 + p1) * 0.5 + outdir * (thick * 0.30)
    return PB.bar(name, p0, p1, width, thick, mat, weights, bevel=bevel, matrix=m)


# ---------------------------------------------------------------------------
# 1. TORSO / JACKET
# ---------------------------------------------------------------------------
log('building torso / jacket')
PB.loft('jacket_body', TORSO_RINGS, 16, 'jacket', w_torso, exp=E_T)
PB.loft('jacket_hem', [
    (0.0, 0.006, 0.836, 0.190, 0.146),
    (0.0, 0.006, 0.862, 0.196, 0.151),
    (0.0, 0.006, 0.898, 0.194, 0.150),
], 16, 'jacket_trim', w_torso, exp=E_T)
PB.loft('jacket_collar', [
    (0.0, 0.010, 1.492, 0.130, 0.102),
    (0.0, 0.012, 1.524, 0.116, 0.096),
    (0.0, 0.014, 1.550, 0.100, 0.088),
], 16, 'jacket_trim', w_torso, exp=0.85)
for i, (za, zb) in enumerate([(0.862, 1.060), (1.060, 1.240), (1.240, 1.420), (1.420, 1.490)]):
    front_bar('zipper_%d' % i, 0.0, za, zb, 0.024, 0.020, 'dark', w_torso, bevel=0.005)
# lower pockets (follow torso curve)
for sx, tag in ((1.0, 'L'), (-1.0, 'R')):
    PB.box('jacket_pocket.' + tag, (0.108 * sx, tsuf_y(0.108 * sx, 0.955) - 0.010, 0.955),
           (0.095, 0.034, 0.105), 'jacket_trim', w_torso, bevel=0.012, rot=(0, 0, radians(24 * sx)))
# single chest pocket (character's right chest)
PB.box('jacket_chest_pocket', (-0.104, tsuf_y(-0.104, 1.335) - 0.009, 1.335),
       (0.078, 0.030, 0.085), 'jacket_trim', w_torso, bevel=0.010, rot=(0, 0, radians(-22)))

# ---------------------------------------------------------------------------
# 2. ARMS + HANDS (A-pose, 45 deg)
# ---------------------------------------------------------------------------
log('building arms / hands')
ARM_PROFILE = [
    (-0.040, 0.066, 0.072), (0.000, 0.082, 0.087), (0.060, 0.079, 0.084),
    (0.140, 0.075, 0.079), (0.225, 0.069, 0.073), (0.290, 0.065, 0.069),
    (0.355, 0.064, 0.066), (0.440, 0.060, 0.062), (0.520, 0.054, 0.056),
    (0.575, 0.050, 0.052),
]
CUFF_PROFILE = [(0.515, 0.058, 0.060), (0.550, 0.058, 0.060), (0.582, 0.056, 0.058)]
for sx, side in ((1.0, 'L'), (-1.0, 'R')):
    s, _, d = arm_point(sx, 0.0)
    wa = w_arm(side, sx)
    PB.tube('sleeve.' + side, [(s + d * t, ru, rv) for (t, ru, rv) in ARM_PROFILE],
            10, 'jacket', wa, exp=0.95)
    PB.tube('cuff.' + side, [(s + d * t, ru, rv) for (t, ru, rv) in CUFF_PROFILE],
            10, 'jacket_trim', wa, exp=0.95)
    # hand (relaxed mitten + thumb)
    m_hand = L.frame_matrix(s + d * 0.665, d)
    PB.box('hand.' + side, None, (0.052, 0.090, 0.165), 'skin',
           {'hand.' + side: 1.0}, bevel=0.016, matrix=m_hand)
    z_thumb = (d * 0.8 + Vector((0.0, -0.6, 0.0))).normalized()
    o_thumb = s + d * 0.640 + Vector((0.0, -0.050, 0.0))
    PB.box('thumb.' + side, None, (0.032, 0.036, 0.082), 'skin',
           {'hand.' + side: 1.0}, bevel=0.012, matrix=L.frame_matrix(o_thumb, z_thumb))

# ---------------------------------------------------------------------------
# 3. PANTS / PELVIS / LEGS
# ---------------------------------------------------------------------------
log('building pants / legs')
PB.loft('pelvis', [
    (0.0, 0.006, 0.840, 0.165, 0.122),
    (0.0, 0.006, 0.900, 0.176, 0.130),
    (0.0, 0.006, 0.960, 0.178, 0.132),
    (0.0, 0.006, 1.000, 0.170, 0.126),
], 16, 'pants', {'hips': 1.0}, exp=0.85)

LEG_RINGS = [
    (0.006, 0.880, 0.092, 0.112), (0.004, 0.800, 0.096, 0.114),
    (0.000, 0.700, 0.094, 0.108), (0.000, 0.600, 0.089, 0.100),
    (-0.004, 0.500, 0.083, 0.092), (0.000, 0.420, 0.081, 0.090),
    (0.002, 0.330, 0.079, 0.088), (0.006, 0.240, 0.075, 0.082),
    (0.008, 0.155, 0.071, 0.079),
]
for sx, side in ((1.0, 'L'), (-1.0, 'R')):
    rings = [(0.1045 * sx, cy, z, rx, ry) for (cy, z, rx, ry) in LEG_RINGS]
    PB.loft('leg.' + side, rings, 12, 'pants', w_leg(side), exp=0.92)
    # cargo pocket + flap on the outer thigh
    PB.box('cargo.' + side, (0.199 * sx, 0.004, 0.655), (0.038, 0.115, 0.135),
           'pants', {'thigh.' + side: 1.0}, bevel=0.014)
    PB.box('cargo_flap.' + side, (0.203 * sx, 0.004, 0.716), (0.042, 0.120, 0.034),
           'pants', {'thigh.' + side: 1.0}, bevel=0.008)
# belt pouch on right hip
PB.box('hip_pouch', (-0.207, -0.022, 0.800), (0.070, 0.100, 0.120), 'pack',
       {'thigh.R': 0.8, 'hips': 0.2}, bevel=0.016, rot=(0, 0, radians(-8)))
PB.box('hip_pouch_flap', (-0.212, -0.022, 0.846), (0.078, 0.106, 0.036), 'pack',
       {'thigh.R': 0.8, 'hips': 0.2}, bevel=0.008, rot=(0, 0, radians(-8)))

# ---------------------------------------------------------------------------
# 4. BOOTS
# ---------------------------------------------------------------------------
log('building boots')
for sx, side in ((1.0, 'L'), (-1.0, 'R')):
    cx = 0.105 * sx
    wf = {'foot.' + side: 1.0}
    PB.box('sole.' + side, (cx, -0.048, 0.020), (0.116, 0.285, 0.040), 'dark', wf, bevel=0.012)
    PB.box('boot_upper.' + side, (cx, -0.050, 0.084), (0.112, 0.262, 0.090), 'boots', wf, bevel=0.026)
    PB.loft('boot_shaft.' + side, [
        (cx, 0.008, 0.085, 0.066, 0.082), (cx, 0.006, 0.125, 0.064, 0.074),
        (cx, 0.006, 0.160, 0.064, 0.072), (cx, 0.008, 0.195, 0.066, 0.074),
    ], 10, 'boots', w_boot(side), exp=0.95)
    PB.box('lace_a.' + side, (cx, -0.042, 0.132), (0.088, 0.020, 0.016), 'dark', wf, bevel=0.004)
    PB.box('lace_b.' + side, (cx, -0.085, 0.130), (0.086, 0.020, 0.016), 'dark', wf, bevel=0.004)

# ---------------------------------------------------------------------------
# 5. NECK / HEAD / FACE / HAIR / BEARD
# ---------------------------------------------------------------------------
log('building neck / head / face')
PB.loft('neck', [
    (0.0, 0.008, 1.440, 0.056, 0.060), (0.0, 0.006, 1.500, 0.052, 0.055),
    (0.0, 0.004, 1.560, 0.050, 0.054), (0.0, 0.002, 1.610, 0.052, 0.056),
], 10, 'skin', w_neck, exp=0.95)

W_HEAD = {'head': 1.0}
PB.loft('head', [
    (0.0, 0.004, 1.560, 0.056, 0.060), (0.0, -0.006, 1.590, 0.066, 0.080),
    (0.0, -0.006, 1.628, 0.080, 0.096), (0.0, -0.002, 1.672, 0.089, 0.102),
    (0.0, 0.000, 1.712, 0.092, 0.103), (0.0, 0.000, 1.748, 0.089, 0.100),
    (0.0, 0.004, 1.778, 0.076, 0.088), (0.0, 0.008, 1.790, 0.050, 0.060),
], 16, 'skin', W_HEAD, exp=0.82)

# short dark hair (top + back, hairline at the forehead)
PB.loft('hair', [
    (0.0, 0.078, 1.600, 0.055, 0.040), (0.0, 0.066, 1.665, 0.086, 0.056),
    (0.0, 0.028, 1.730, 0.096, 0.084), (0.0, 0.004, 1.768, 0.097, 0.104),
    (0.0, 0.006, 1.792, 0.080, 0.092), (0.0, 0.008, 1.800, 0.048, 0.056),
], 16, 'hair', W_HEAD, exp=0.82)

# short boxed beard around chin / jaw
PB.loft('beard', [
    (0.0, -0.012, 1.593, 0.050, 0.080), (0.0, -0.012, 1.612, 0.070, 0.092),
    (0.0, -0.010, 1.640, 0.084, 0.102), (0.0, -0.004, 1.668, 0.090, 0.104),
    (0.0, 0.004, 1.700, 0.080, 0.090),
], 14, 'hair', W_HEAD, exp=0.85)
PB.box('moustache', (0.0, -0.1065, 1.6455), (0.064, 0.020, 0.016), 'hair', W_HEAD, bevel=0.005)
PB.box('nose', (0.0, -0.113, 1.700), (0.034, 0.048, 0.074), 'skin', W_HEAD,
       bevel=0.012, rot=(radians(-16), 0, 0))
PB.box('brow_ridge', (0.0, -0.0955, 1.7375), (0.134, 0.036, 0.022), 'skin', W_HEAD,
       bevel=0.008, rot=(radians(-6), 0, 0))

for sx, side in ((1.0, 'L'), (-1.0, 'R')):
    # ear
    PB.box('ear.' + side, (0.094 * sx, 0.008, 1.698), (0.022, 0.044, 0.062), 'skin',
           W_HEAD, bevel=0.012, rot=(0, 0, radians(-8 * sx)))
    # eyeball (flattened ellipsoid) + iris
    ex, ey, ez = 0.037 * sx, -0.0945, 1.7155
    PB.loft('eye.' + side, [
        (ex, ey, ez - 0.007, 0.011, 0.006), (ex, ey, ez, 0.0165, 0.0085),
        (ex, ey, ez + 0.007, 0.011, 0.006),
    ], 8, 'eye', W_HEAD, apex_bottom=(ex, ey, ez - 0.0105), apex_top=(ex, ey, ez + 0.0105))
    px, py, pz = 0.037 * sx, -0.1010, 1.7150
    PB.loft('pupil.' + side, [
        (px, py, pz - 0.0055, 0.007, 0.004), (px, py, pz, 0.0072, 0.0042),
        (px, py, pz + 0.0055, 0.007, 0.004),
    ], 8, 'dark', W_HEAD, apex_bottom=(px, py, pz - 0.008), apex_top=(px, py, pz + 0.008))
    # eyebrow (slightly stern / tired tilt: outer end lower)
    PB.box('eyebrow.' + side, (0.039 * sx, -0.1085, 1.7345), (0.044, 0.016, 0.0125),
           'hair', W_HEAD, bevel=0.004, rot=(radians(-8), radians(10 * sx), 0))

# ---------------------------------------------------------------------------
# 6. SCARF + HOOD (down, bunched behind the neck)
# ---------------------------------------------------------------------------
log('building scarf / hood')
PB.loft('scarf_wrap', [
    (0.0, 0.008, 1.498, 0.090, 0.096), (0.0, 0.010, 1.528, 0.100, 0.102),
    (0.0, 0.010, 1.558, 0.092, 0.096), (0.0, 0.008, 1.580, 0.074, 0.080),
], 12, 'scarf', w_scarf, exp=0.9)
PB.box('scarf_tail', (0.050, -0.133, 1.385), (0.072, 0.032, 0.200), 'scarf', w_scarf,
       bevel=0.014, rot=(radians(-6), radians(-5), 0))
PB.loft('hood', [
    (0.0, 0.118, 1.400, 0.135, 0.070), (0.0, 0.130, 1.470, 0.140, 0.088),
    (0.0, 0.118, 1.540, 0.128, 0.092), (0.0, 0.090, 1.590, 0.098, 0.070),
    (0.0, 0.060, 1.622, 0.060, 0.045),
], 14, 'jacket_trim', w_hood, exp=0.85)

# ---------------------------------------------------------------------------
# 7. BACKPACK (weighted to dedicated "pack" bone, child of chest)
# ---------------------------------------------------------------------------
log('building backpack / straps / flashlight')
W_PACK = {'pack': 1.0}
PB.box('pack_main', (0.0, 0.238, 1.230), (0.300, 0.180, 0.400), 'pack', W_PACK, bevel=0.035)
PB.box('pack_flap', (0.0, 0.252, 1.435), (0.285, 0.205, 0.060), 'pack', W_PACK, bevel=0.022)
PB.box('pack_pocket', (0.0, 0.335, 1.125), (0.205, 0.055, 0.195), 'pack', W_PACK, bevel=0.022)
for sx, side in ((1.0, 'L'), (-1.0, 'R')):
    PB.box('pack_side_pocket.' + side, (0.160 * sx, 0.240, 1.115), (0.055, 0.125, 0.170),
           'pack', W_PACK, bevel=0.018)
    PB.box('pack_side_strap.' + side, (0.152 * sx, 0.238, 1.300), (0.014, 0.150, 0.030),
           'dark', W_PACK, bevel=0.004)
    PB.box('pack_buckle.' + side, (0.070 * sx, 0.146, 1.418), (0.030, 0.018, 0.034),
           'metal', W_PACK, bevel=0.005)
    PB.box('pack_pocket_strap.' + side, (0.070 * sx, 0.363, 1.150), (0.026, 0.012, 0.150),
           'dark', W_PACK, bevel=0.004)
    # bedroll strap
    PB.box('bedroll_strap.' + side, (0.095 * sx, 0.230, 1.494), (0.026, 0.130, 0.130),
           'dark', W_PACK, bevel=0.006)

# bedroll (rolled blanket) along X on top of the pack
PB.tube('bedroll', [
    (Vector((-0.175, 0.230, 1.494)), 0.050, 0.050), (Vector((-0.158, 0.230, 1.494)), 0.058, 0.058),
    (Vector((0.158, 0.230, 1.494)), 0.058, 0.058), (Vector((0.175, 0.230, 1.494)), 0.050, 0.050),
], 10, 'scarf', W_PACK)

# vest-style shoulder straps: chest bars + over-shoulder bars (follow jacket)
for sx, side in ((1.0, 'L'), (-1.0, 'R')):
    x = 0.104 * sx
    front_bar('strap_chest_lo.' + side, x, 1.235, 1.340, 0.046, 0.024, 'dark', w_torso, bevel=0.006)
    p_mid = Vector((x, tsuf_y(x, 1.452) - 0.004, 1.452))
    front_bar('strap_chest_hi.' + side, x, 1.340, 1.452, 0.046, 0.024, 'dark', w_torso, bevel=0.006)
    p_top = Vector((x, -0.015, 1.500))
    p_back = Vector((x, 0.152, 1.462))
    PB.bar('strap_shoulder_a.' + side, p_mid, p_top, 0.046, 0.026, 'dark', w_torso, bevel=0.008)
    PB.bar('strap_shoulder_b.' + side, p_top, p_back, 0.046, 0.026, 'dark', w_torso, bevel=0.008)
# sternum strap across the chest
PB.box('strap_sternum', (0.0, -0.143, 1.352), (0.215, 0.020, 0.026), 'dark', w_torso, bevel=0.006)

# small flashlight clipped on the left shoulder strap, pointing up
fb = Vector((0.106, -0.158, 1.262))
fd = Vector((0.0, -0.07, 1.0)).normalized()
PB.tube('flashlight_body', [(fb + fd * 0.005, 0.019, 0.019), (fb + fd * 0.105, 0.019, 0.019)],
        8, 'dark', w_torso)
PB.tube('flashlight_bezel', [(fb + fd * 0.100, 0.026, 0.026), (fb + fd * 0.136, 0.026, 0.026)],
        8, 'metal', w_torso)
PB.tube('flashlight_lens', [(fb + fd * 0.134, 0.021, 0.021), (fb + fd * 0.142, 0.021, 0.021)],
        8, 'eye', w_torso)

# ---------------------------------------------------------------------------
# 8. JOIN PARTS INTO ONE MESH
# ---------------------------------------------------------------------------
log('joining %d parts' % len(PB.parts))
top = sorted(PB.part_tris.items(), key=lambda kv: -kv[1])[:8]
log('largest parts (tris): %s' % ', '.join('%s=%d' % kv for kv in top))

bpy.ops.object.select_all(action='DESELECT')
for ob in PB.parts:
    ob.select_set(True)
body = PB.parts[0]
bpy.context.view_layer.objects.active = body
bpy.ops.object.join()
body = bpy.context.view_layer.objects.active
body.name = 'Survivor'
body.data.name = 'SurvivorMesh'
for p in body.data.polygons:
    p.use_smooth = False
body.data.update()

me = body.data
me.calc_loop_triangles()
tris = len(me.loop_triangles)
verts_n = len(me.vertices)
bb = [body.matrix_world @ Vector(c) for c in body.bound_box]
mn = Vector((min(v.x for v in bb), min(v.y for v in bb), min(v.z for v in bb)))
mx = Vector((max(v.x for v in bb), max(v.y for v in bb), max(v.z for v in bb)))
log('mesh: %d verts, %d tris, %d polys' % (verts_n, tris, len(me.polygons)))
log('bounds blender-space: min=(%.3f, %.3f, %.3f) max=(%.3f, %.3f, %.3f)' % (*mn, *mx))
assert tris <= 8000, 'triangle budget exceeded: %d' % tris

# ---------------------------------------------------------------------------
# 9. ARMATURE (23 deform bones, FK only, no constraints)
# ---------------------------------------------------------------------------
log('building armature')
arm_data = bpy.data.armatures.new('SurvivorRigData')
arm_obj = bpy.data.objects.new('SurvivorRig', arm_data)
COL.objects.link(arm_obj)
bpy.ops.object.select_all(action='DESELECT')
arm_obj.select_set(True)
bpy.context.view_layer.objects.active = arm_obj
bpy.ops.object.mode_set(mode='EDIT')
EB = arm_data.edit_bones


def bone(name, head, tail, parent=None, connect=False, roll=(0.0, -1.0, 0.0)):
    b = EB.new(name)
    b.head = Vector(head)
    b.tail = Vector(tail)
    if parent is not None:
        b.parent = EB[parent]
        b.use_connect = connect
    b.align_roll(Vector(roll))
    b.use_deform = True
    return b


bone('root', (0, 0, 0), (0, 0, 0.20), roll=(0, -1, 0))
bone('hips', (0, 0.005, 0.930), (0, 0.004, 1.055), 'root')
bone('spine', (0, 0.004, 1.055), (0, 0.000, 1.210), 'hips', True)
bone('chest', (0, 0.000, 1.210), (0, 0.008, 1.462), 'spine', True)
bone('neck', (0, 0.008, 1.462), (0, 0.003, 1.575), 'chest', True)
bone('head', (0, 0.003, 1.575), (0, 0.004, 1.800), 'neck', True)
bone('pack', (0, 0.150, 1.230), (0, 0.335, 1.230), 'chest', False, roll=(0, 0, 1))
for sx, side in ((1.0, 'L'), (-1.0, 'R')):
    s, _, d = arm_point(sx, 0.0)
    e = s + d * T_ELBOW
    w = s + d * T_WRIST
    tip = s + d * T_TIP
    bone('shoulder.' + side, (0.035 * sx, 0.005, 1.430), (0.200 * sx, 0.006, 1.438), 'chest')
    bone('upper_arm.' + side, s, e, 'shoulder.' + side)
    bone('lower_arm.' + side, e, w, 'upper_arm.' + side, True)
    bone('hand.' + side, w, tip, 'lower_arm.' + side, True)
    hip = mirror_v(HIP_L, sx)
    knee = mirror_v(KNEE, sx)
    ankle = mirror_v(ANKLE, sx)
    toe = Vector((0.105 * sx, -0.155, 0.030))
    bone('thigh.' + side, hip, knee, 'hips')
    bone('shin.' + side, knee, ankle, 'thigh.' + side, True)
    bone('foot.' + side, ankle, toe, 'shin.' + side, True, roll=(0, 0, 1))
bpy.ops.object.mode_set(mode='OBJECT')
BONE_NAMES = [b.name for b in arm_data.bones]
log('bones (%d): %s' % (len(BONE_NAMES), ', '.join(BONE_NAMES)))
assert len(BONE_NAMES) <= 24

# parent mesh to armature + armature modifier
body.parent = arm_obj
body.matrix_parent_inverse = arm_obj.matrix_world.inverted()
mod = body.modifiers.new(name='Armature', type='ARMATURE')
mod.object = arm_obj
mod.use_vertex_groups = True

# every vertex group must map to a bone
missing = [g.name for g in body.vertex_groups if g.name not in BONE_NAMES]
assert not missing, 'vertex groups without bones: %s' % missing
unused = [b for b in BONE_NAMES if b not in [g.name for g in body.vertex_groups]]
log('vertex groups: %d, bones without weights: %s' % (len(body.vertex_groups), unused))

# ---------------------------------------------------------------------------
# 10. WEIGHT AUDIT (in Blender, before export)
# ---------------------------------------------------------------------------
gidx_to_name = {g.index: g.name for g in body.vertex_groups}
bad_zero = 0
max_inf = 0
sums = []
for v in me.vertices:
    ws = [ge.weight for ge in v.groups if ge.weight > 1e-6]
    if not ws:
        bad_zero += 1
    sums.append(sum(ws))
    max_inf = max(max_inf, len(ws))
log('weights: zero-weight verts=%d, max influences=%d, sum min=%.5f max=%.5f' %
    (bad_zero, max_inf, min(sums), max(sums)))
assert bad_zero == 0, 'vertices without weights'
assert max_inf <= 4, 'too many influences'

# ---------------------------------------------------------------------------
# 11. SAVE .blend  (before adding preview helpers we save model+rig only)
# ---------------------------------------------------------------------------
log('saving blend: %s' % BLEND_PATH)
bpy.ops.wm.save_as_mainfile(filepath=BLEND_PATH, compress=True)

# ---------------------------------------------------------------------------
# 12. EXPORT GLB (selected armature + mesh only, no animations)
# ---------------------------------------------------------------------------
log('exporting GLB: %s' % GLB_PATH)
bpy.ops.object.select_all(action='DESELECT')
arm_obj.select_set(True)
body.select_set(True)
bpy.context.view_layer.objects.active = arm_obj

want = dict(
    filepath=GLB_PATH,
    export_format='GLB',
    use_selection=True,
    export_apply=False,
    export_yup=True,
    export_animations=False,
    export_skins=True,
    export_def_bones=False,
    export_cameras=False,
    export_lights=False,
    export_extras=False,
    export_texcoords=False,
    export_normals=True,
    export_tangents=False,
    export_materials='EXPORT',
    export_morph=False,
    export_attributes=False,
)
props = set(bpy.ops.export_scene.gltf.get_rna_type().properties.keys())
kwargs = {k: v for k, v in want.items() if k in props}
dropped = [k for k in want if k not in props]
if dropped:
    log('exporter ignored unknown options: %s' % dropped)
bpy.ops.export_scene.gltf(**kwargs)
log('GLB size: %d bytes' % os.path.getsize(GLB_PATH))

# ---------------------------------------------------------------------------
# 13. PREVIEW SCENE + RENDERS (Cycles CPU) -- not exported
# ---------------------------------------------------------------------------
if not NO_RENDER:
    log('setting up preview scene and rendering (%dx%d, %d samples, Cycles CPU)' %
        (RES_X, RES_Y, SAMPLES))
    pcol = bpy.data.collections.new('Preview')
    SCENE.collection.children.link(pcol)

    def link_prev(ob):
        pcol.objects.link(ob)
        return ob

    # ground
    gme = bpy.data.meshes.new('PreviewGroundMesh')
    s = 6.0
    gme.from_pydata([(-s, -s, 0), (s, -s, 0), (s, s, 0), (-s, s, 0)], [], [(0, 1, 2, 3)])
    gme.update()
    ground = link_prev(bpy.data.objects.new('PreviewGround', gme))
    gm = bpy.data.materials.new('preview_ground')
    gm.use_nodes = True
    gc = L.hexcol('#3d3b37')
    gm.node_tree.nodes['Principled BSDF'].inputs['Base Color'].default_value = (gc[0], gc[1], gc[2], 1)
    gm.node_tree.nodes['Principled BSDF'].inputs['Roughness'].default_value = 0.95
    gme.materials.append(gm)

    # world
    world = bpy.data.worlds.new('PreviewWorld')
    world.use_nodes = True
    bg = world.node_tree.nodes['Background']
    bg.inputs['Color'].default_value = (0.035, 0.042, 0.055, 1.0)
    bg.inputs['Strength'].default_value = 1.0
    SCENE.world = world

    def add_area(name, loc, target, energy, color, size, shape='DISK'):
        ld = bpy.data.lights.new(name, 'AREA')
        ld.energy = energy
        ld.color = color
        ld.size = size
        ld.shape = shape
        ob = link_prev(bpy.data.objects.new(name, ld))
        ob.location = loc
        dirv = Vector(target) - Vector(loc)
        ob.rotation_euler = dirv.to_track_quat('-Z', 'Y').to_euler()
        return ob

    add_area('KeyLight', (-1.9, -2.6, 2.7), (0.0, 0.0, 1.05), 360.0, (1.0, 0.86, 0.70), 1.6)
    add_area('FillLight', (2.3, -1.9, 1.5), (0.0, 0.0, 1.00), 120.0, (0.66, 0.78, 1.0), 2.0)
    add_area('RimLight', (1.2, 2.6, 2.5), (0.0, 0.0, 1.15), 330.0, (0.80, 0.90, 1.0), 1.2)

    cam_data = bpy.data.cameras.new('PreviewCam')
    cam_data.lens = 50.0
    cam_data.sensor_width = 36.0
    cam = link_prev(bpy.data.objects.new('PreviewCam', cam_data))
    SCENE.camera = cam

    SCENE.render.engine = 'CYCLES'
    SCENE.cycles.device = 'CPU'
    SCENE.cycles.samples = SAMPLES
    SCENE.cycles.use_adaptive_sampling = True
    SCENE.cycles.adaptive_threshold = 0.03
    SCENE.cycles.max_bounces = 4
    SCENE.cycles.diffuse_bounces = 2
    SCENE.cycles.glossy_bounces = 2
    SCENE.cycles.transmission_bounces = 2
    SCENE.cycles.use_denoising = False  # this Blender build ships without OpenImageDenoise
    SCENE.render.resolution_x = RES_X
    SCENE.render.resolution_y = RES_Y
    SCENE.render.resolution_percentage = 100
    SCENE.render.film_transparent = False
    SCENE.render.image_settings.file_format = 'PNG'
    SCENE.render.image_settings.color_mode = 'RGB'
    SCENE.render.image_settings.color_depth = '8'
    SCENE.view_settings.view_transform = 'Filmic'
    SCENE.view_settings.look = 'Medium High Contrast'
    SCENE.view_settings.exposure = 0.10

    def render_view(fname, loc, target):
        cam.location = Vector(loc)
        d = Vector(target) - Vector(loc)
        cam.rotation_euler = d.to_track_quat('-Z', 'Y').to_euler()
        out = os.path.join(PREVIEW_DIR, fname)
        SCENE.render.filepath = out
        try:
            bpy.ops.render.render(write_still=True)
        except Exception as exc:
            log('render failed (%s); retrying' % exc)
            bpy.ops.render.render(write_still=True)
        log('rendered %s (%d bytes)' % (out, os.path.getsize(out)))

    render_view('character_front.png', (0.0, -3.35, 1.10), (0.0, 0.0, 0.92))
    render_view('character_side.png', (3.35, -0.05, 1.10), (0.0, 0.03, 0.92))
    render_view('character_3q.png', (2.20, -2.50, 1.32), (0.0, 0.02, 0.92))

    # save blend again with the preview camera/lights included
    bpy.ops.object.select_all(action='DESELECT')
    arm_obj.select_set(True)
    body.select_set(True)
    bpy.context.view_layer.objects.active = arm_obj
    bpy.ops.wm.save_as_mainfile(filepath=BLEND_PATH, compress=True)
    log('blend re-saved with preview helpers')

log('DONE in %.1fs' % (time.time() - T0))
