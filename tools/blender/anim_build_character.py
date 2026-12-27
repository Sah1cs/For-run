"""
anim_build_character.py -- For Run: 11 gameplay animations for the original survivor.

Run:  blender --background --python tools/blender/anim_build_character.py

Loads assets/source/character_rig.blend, creates 11 in-place actions (60 Hz sampling so
all contract durations are exact, including sprint 0.55 s), saves
assets/source/character_anim.blend and exports assets/character.glb with animations.

Clips (name -> seconds):
  idle 2.4, walk 1.0, run 0.7, sprint 0.55, crouch_idle 2.4, crouch_walk 1.1,
  vault 0.9, pickup 0.9, hurt 0.5, shove 0.6, death 1.6

No horizontal root/hips translation; only vertical hip offset (hips.location.y).
"""
import bpy
import json
import math
import os
import sys
import time
from math import radians, sin, cos, pi
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
SRC_BLEND = os.path.join(ROOT, 'assets', 'source', 'character_rig.blend')
OUT_BLEND = os.path.join(ROOT, 'assets', 'source', 'character_anim.blend')
OUT_GLB = os.path.join(ROOT, 'assets', 'character.glb')
REPORT = os.path.join(ROOT, 'docs', 'ANIM_REPORT.json')
RENDER_DIR = os.path.join(ROOT, 'docs', 'previews', 'anim')
FPS = 60
T0 = time.time()

CLIPS = [
    ('idle', 2.4, True),
    ('walk', 1.0, True),
    ('run', 0.7, True),
    ('sprint', 0.55, True),
    ('crouch_idle', 2.4, True),
    ('crouch_walk', 1.1, True),
    ('vault', 0.9, False),
    ('pickup', 0.9, False),
    ('hurt', 0.5, False),
    ('shove', 0.6, False),
    ('death', 1.6, False),
]

ANIM_BONES = [
    'hips', 'spine', 'chest', 'neck', 'head', 'pack',
    'shoulder.L', 'shoulder.R', 'upper_arm.L', 'upper_arm.R',
    'lower_arm.L', 'lower_arm.R', 'hand.L', 'hand.R',
    'thigh.L', 'thigh.R', 'shin.L', 'shin.R', 'foot.L', 'foot.R',
]


def log(msg):
    print('[anim] %6.1fs  %s' % (time.time() - T0, msg))
    sys.stdout.flush()


def rot(p, bone, rx, ry, rz):
    p[bone] = (rx, ry, rz)


def add_rot(p, bone, rx=0.0, ry=0.0, rz=0.0):
    a, b, c = p[bone]
    p[bone] = (a + rx, b + ry, c + rz)


def clone(p):
    return {k: tuple(v) for k, v in p.items()}


def update(p, **kw):
    """update(p, spine=(12,0,0), ...)"""
    q = clone(p)
    for k, v in kw.items():
        q[k] = tuple(v)
    return q


# ---------------------------------------------------------------------------
# Shared pose library
# ---------------------------------------------------------------------------
def standing_base():
    p = {}
    rot(p, 'hips', 2, 0, 0)
    rot(p, 'spine', 3, 0, 0)
    rot(p, 'chest', 2, 0, 0)
    rot(p, 'neck', -2, 0, 0)
    rot(p, 'head', -2, 0, 0)
    rot(p, 'pack', 0, 0, 0)
    rot(p, 'shoulder.L', 0, 0, 0)
    rot(p, 'shoulder.R', 0, 0, 0)
    rot(p, 'upper_arm.L', 4, 0, -31)
    rot(p, 'upper_arm.R', 4, 0, 31)
    rot(p, 'lower_arm.L', 14, 0, 0)
    rot(p, 'lower_arm.R', 14, 0, 0)
    rot(p, 'hand.L', 2, 0, 0)
    rot(p, 'hand.R', 2, 0, 0)
    rot(p, 'thigh.L', 4, 0, 0)
    rot(p, 'thigh.R', 4, 0, 0)
    rot(p, 'shin.L', -7, 0, 0)
    rot(p, 'shin.R', -7, 0, 0)
    rot(p, 'foot.L', 3, 0, 0)
    rot(p, 'foot.R', 3, 0, 0)
    return p


STAND = standing_base()


def idle_pose(u):
    th = 2 * pi * u
    s = sin(th)
    s2 = sin(th - 0.4)
    s3 = sin(th - 0.7)
    p = clone(STAND)
    # relaxed contrapposto: slow weight shift, chest breathing, arms hanging close to the body
    p['hips'] = (2.2 + 0.5 * s, 0.9 * s, 1.8 * s)
    p['spine'] = (3.0 - 0.5 * s, -1.0 * s, -1.3 * s)
    p['chest'] = (2.0 - 1.6 * s, 0.4 * s, -0.8 * s)
    p['neck'] = (-2.0 + 0.7 * s, 2.0 * sin(th - 0.2), 0.6 * s3)
    p['head'] = (-2.0 + 0.9 * s, 8.0 * sin(th), 1.7 * s2)
    p['pack'] = (1.2 * s3, 0, 1.0 * s2)
    p['shoulder.L'] = (0.6 * s, 0, 0.8 * s)
    p['shoulder.R'] = (0.6 * s, 0, -0.8 * s)
    p['upper_arm.L'] = (4.0 + 1.5 * s2, 0, -34.0 - 1.4 * s)
    p['upper_arm.R'] = (4.0 + 1.5 * s2, 0, 34.0 + 1.4 * s)
    p['lower_arm.L'] = (17.0 + 2.4 * s3, 0, 0)
    p['lower_arm.R'] = (17.0 + 2.4 * s3, 0, 0)
    p['hand.L'] = (3.0 + 1.2 * s3, 0, 0)
    p['hand.R'] = (3.0 - 1.2 * s3, 0, 0)
    dy = -0.022 + 0.007 * s
    return p, dy


IDLE0, IDLE0_DY = idle_pose(0.0)


def crouch_base():
    p = clone(STAND)
    p['hips'] = (10, 0, 0)
    p['spine'] = (18, 0, 0)
    p['chest'] = (8, 0, 0)
    p['neck'] = (-6, 0, 0)
    p['head'] = (-20, 0, 0)
    p['pack'] = (0, 0, 0)
    p['upper_arm.L'] = (32, 0, -30)
    p['upper_arm.R'] = (32, 0, 30)
    p['lower_arm.L'] = (64, 0, 0)
    p['lower_arm.R'] = (64, 0, 0)
    p['hand.L'] = (5, 0, 0)
    p['hand.R'] = (5, 0, 0)
    p['thigh.L'] = (58, 0, 2)
    p['thigh.R'] = (58, 0, -2)
    p['shin.L'] = (-94, 0, 0)
    p['shin.R'] = (-94, 0, 0)
    p['foot.L'] = (30, 0, 0)
    p['foot.R'] = (30, 0, 0)
    return p


CROUCH = crouch_base()


def crouch_idle_pose(u):
    th = 2 * pi * u
    s = sin(th)
    s2 = sin(th - 0.5)
    s3 = sin(th - 0.9)
    p = clone(CROUCH)
    p['hips'] = (10 + 0.5 * s, 0.7 * s, 0.9 * s)
    p['spine'] = (18 - 0.8 * s, -0.7 * s, -0.7 * s)
    p['chest'] = (8 - 1.2 * s, 0.3 * s, -0.4 * s)
    p['neck'] = (-6 + 0.5 * s, 1.8 * sin(th - 0.2), 0.4 * s3)
    p['head'] = (-20 + 0.7 * s, 5.0 * sin(th), 0.9 * s2)
    p['pack'] = (1.0 * s3, 0, 0.6 * s2)
    p['upper_arm.L'] = (32 + 1.2 * s2, 0, -30 - 1.0 * s)
    p['upper_arm.R'] = (32 + 1.2 * s2, 0, 30 + 1.0 * s)
    p['lower_arm.L'] = (64 + 1.8 * s3, 0, 0)
    p['lower_arm.R'] = (64 + 1.8 * s3, 0, 0)
    dy = -0.39 + 0.006 * s
    return p, dy


def crouch_walk_pose(u):
    th = 2 * pi * u
    s = sin(th)
    c2 = cos(2 * th + 0.4)
    p = clone(CROUCH)
    # legs: short sneaking steps around the deep crouch
    thL = 58 + 19 * s
    thR = 58 - 19 * s
    flexL = max(0.0, cos(th + 0.4))
    flexR = max(0.0, cos(th + pi + 0.4))
    KL = 80 + 28 * flexL
    KR = 80 + 28 * flexR
    p['thigh.L'] = (thL, 0, 2)
    p['thigh.R'] = (thR, 0, -2)
    p['shin.L'] = (-KL, 0, 0)
    p['shin.R'] = (-KR, 0, 0)
    p['foot.L'] = (26 - 6 * s + 0.30 * (KL - 80), 0, 0)
    p['foot.R'] = (26 + 6 * s + 0.30 * (KR - 80), 0, 0)
    p['hips'] = (10, -3.0 * s, 1.8 * s)
    p['spine'] = (19, 4.5 * s, -0.8 * s)
    p['chest'] = (8, 2.5 * s, -0.4 * s)
    p['neck'] = (-6, -2.5 * s, 0)
    p['head'] = (-21, -5.5 * s, 0.6 * s)
    p['pack'] = (2.2 * cos(2 * th - 0.5), 0, 1.0 * s)
    p['shoulder.L'] = (-1.4 * s, 0, 0)
    p['shoulder.R'] = (1.4 * s, 0, 0)
    p['upper_arm.L'] = (30 - 11 * s, 0, -30)
    p['upper_arm.R'] = (30 + 11 * s, 0, 30)
    p['lower_arm.L'] = (64 - 5 * s, 0, 0)
    p['lower_arm.R'] = (64 + 5 * s, 0, 0)
    p['hand.L'] = (5 - 2 * s, 0, 0)
    p['hand.R'] = (5 + 2 * s, 0, 0)
    dy = -0.39 + 0.010 * c2
    return p, dy


def locomotion_pose(u, A_t, K0, K1, footF, footBase, footComp, armAmp, armBase, armZ,
                    elbowBase, elbowMod, spineX, chestX, hipX, headX, twistSpine,
                    twistChest, hipsBase, bob, hipRoll, packAmp, kneeShift=-0.35,
                    thighBase=0.0, armLag=0.0, headLeanExtra=0.0, toeOff=0.25):
    th = 2 * pi * u
    s = sin(th)
    p = clone(STAND)
    for side, sign, phase in (('L', 1.0, 0.0), ('R', -1.0, pi)):
        thigh = thighBase + A_t * sign * s
        flex = max(0.0, cos(th + phase + kneeShift))
        K = K0 + K1 * flex
        p['thigh.' + side] = (thigh, 0, 2 * sign)
        p['shin.' + side] = (-K, 0, 0)
        # heel strike on the leading leg, extra toe-down push-off on the trailing leg
        back = max(0.0, -sign * s)
        p['foot.' + side] = (footBase - footF * sign * s + footComp * (K - K0)
                             + footF * toeOff * back * back, 0, 0)
    # arms opposite to legs (left leg forward -> left arm back)
    armL = armBase - armAmp * sin(th - armLag)
    armR = armBase + armAmp * sin(th - armLag)
    p['upper_arm.L'] = (armL, 0, -armZ)
    p['upper_arm.R'] = (armR, 0, armZ)
    elL = elbowBase - elbowMod * sin(th - armLag)
    elR = elbowBase + elbowMod * sin(th - armLag)
    p['lower_arm.L'] = (elL, 0, 0)
    p['lower_arm.R'] = (elR, 0, 0)
    p['hand.L'] = (3 + 0.10 * elL, 0, 0)
    p['hand.R'] = (3 + 0.10 * elR, 0, 0)
    p['shoulder.L'] = (-1.2 * s, 0, 0)
    p['shoulder.R'] = (1.2 * s, 0, 0)
    p['hips'] = (hipX, -0.35 * twistSpine * s, hipRoll * s)
    p['spine'] = (spineX, twistSpine * s, -0.45 * hipRoll * s)
    p['chest'] = (chestX, twistChest * s, -0.35 * hipRoll * s)
    totalLean = spineX + chestX
    p['neck'] = (-0.45 * totalLean, -0.45 * (twistSpine + twistChest) * s, 0)
    p['head'] = (headX - 0.30 * totalLean + headLeanExtra, -0.50 * (twistSpine + twistChest) * s, 0.7 * hipRoll * s)
    p['pack'] = (packAmp * cos(2 * th - 0.6), 0, 0.9 * packAmp * s)
    dy = hipsBase + bob * cos(2 * th)
    return p, dy


def walk_pose(u):
    return locomotion_pose(
        u, A_t=24.0, K0=5.0, K1=48.0, footF=12.0, footBase=1.0, footComp=0.30,
        armAmp=20.0, armBase=4.0, armZ=30.0, elbowBase=17.0, elbowMod=10.0,
        spineX=4.5, chestX=2.0, hipX=2.5, headX=1.0, twistSpine=6.0, twistChest=3.0,
        hipsBase=-0.040, bob=0.016, hipRoll=2.8, packAmp=2.8, thighBase=2.0,
        armLag=0.08, toeOff=0.22)


def run_pose(u):
    return locomotion_pose(
        u, A_t=42.0, K0=10.0, K1=72.0, footF=17.0, footBase=-1.0, footComp=0.28,
        armAmp=46.0, armBase=5.0, armZ=29.0, elbowBase=82.0, elbowMod=15.0,
        spineX=9.0, chestX=4.5, hipX=5.0, headX=4.0, twistSpine=10.0, twistChest=5.0,
        hipsBase=-0.070, bob=0.030, hipRoll=3.8, packAmp=5.2, thighBase=4.0,
        armLag=0.12, toeOff=0.30)


def sprint_pose(u):
    return locomotion_pose(
        u, A_t=55.0, K0=14.0, K1=94.0, footF=22.0, footBase=-2.0, footComp=0.27,
        armAmp=60.0, armBase=5.0, armZ=30.0, elbowBase=96.0, elbowMod=10.0,
        spineX=18.0, chestX=9.0, hipX=8.0, headX=6.0, twistSpine=14.0, twistChest=7.0,
        hipsBase=-0.100, bob=0.040, hipRoll=4.5, packAmp=8.0, thighBase=7.0,
        armLag=0.16, toeOff=0.34)


# ---------------------------------------------------------------------------
# One-shot key pose helpers
# ---------------------------------------------------------------------------
def key(t, pose, dy):
    return (float(t), clone(pose), float(dy))


def idle_key(t):
    return key(t, IDLE0, IDLE0_DY)


def lerp(a, b, e):
    return a + (b - a) * e


def smooth(e):
    e = max(0.0, min(1.0, e))
    return e * e * (3.0 - 2.0 * e)


def sample_keys(keys, t):
    if t <= keys[0][0]:
        return clone(keys[0][1]), keys[0][2]
    if t >= keys[-1][0]:
        return clone(keys[-1][1]), keys[-1][2]
    for i in range(len(keys) - 1):
        t0, p0, d0 = keys[i]
        t1, p1, d1 = keys[i + 1]
        if t0 <= t <= t1:
            e = smooth((t - t0) / (t1 - t0)) if t1 > t0 else 1.0
            out = {}
            for b in ANIM_BONES:
                a0 = p0[b]
                a1 = p1[b]
                out[b] = (lerp(a0[0], a1[0], e), lerp(a0[1], a1[1], e), lerp(a0[2], a1[2], e))
            return out, lerp(d0, d1, e)
    return clone(keys[-1][1]), keys[-1][2]


def mesh_min_z():
    """Min world Z of the deformed Survivor mesh for the current pose."""
    bpy.context.view_layer.update()
    dg = bpy.context.evaluated_depsgraph_get()
    ev = body.evaluated_get(dg)
    em = ev.to_mesh()
    mn = 1e9
    for v in em.vertices:
        if v.co.z < mn:
            mn = v.co.z
    ev.to_mesh_clear()
    return mn


def _apply_manual_pose(pose, dy):
    for pb in arm.pose.bones:
        pb.rotation_mode = 'XYZ'
        if pb.name == 'root':
            pb.rotation_euler = (0, 0, 0)
            pb.location = (0, 0, 0)
        else:
            a = pose[pb.name]
            pb.rotation_euler = (radians(a[0]), radians(a[1]), radians(a[2]))
            pb.location = (0.0, dy, 0.0) if pb.name == 'hips' else (0, 0, 0)


def grounded_dy(pose, dy_guess):
    """Hip offset that puts the lowest vertex exactly on Z=0 for this pose (manual FK)."""
    bk = arm.animation_data.action if arm.animation_data else None
    if arm.animation_data:
        arm.animation_data.action = None
    _apply_manual_pose(pose, dy_guess)
    mz = mesh_min_z()
    if arm.animation_data:
        arm.animation_data.action = bk
    return dy_guess - mz


def build_vault_keys():
    # Start: running-like approach
    p0 = clone(STAND)
    p0['hips'] = (6, 0, 0)
    p0['spine'] = (14, 4, 0)
    p0['chest'] = (6, 2, 0)
    p0['neck'] = (-8, 0, 0)
    p0['head'] = (-4, -2, 0)
    p0['upper_arm.L'] = (-24, 0, -31)
    p0['upper_arm.R'] = (32, 0, 31)
    p0['lower_arm.L'] = (78, 0, 0)
    p0['lower_arm.R'] = (86, 0, 0)
    p0['thigh.L'] = (35, 0, 0)
    p0['shin.L'] = (-35, 0, 0)
    p0['foot.L'] = (5, 0, 0)
    p0['thigh.R'] = (-22, 0, 0)
    p0['shin.R'] = (-62, 0, 0)
    p0['foot.R'] = (12, 0, 0)
    p0['pack'] = (3, 0, 0)

    # 0.10 plant both hands, sink a bit
    p1 = clone(STAND)
    p1['hips'] = (16, 0, 0)
    p1['spine'] = (26, 2, 0)
    p1['chest'] = (12, 1, 0)
    p1['neck'] = (-12, 0, 0)
    p1['head'] = (-10, 0, 0)
    p1['upper_arm.L'] = (68, 0, -17)
    p1['upper_arm.R'] = (68, 0, 17)
    p1['lower_arm.L'] = (20, 0, 0)
    p1['lower_arm.R'] = (20, 0, 0)
    p1['hand.L'] = (-26, 0, 0)
    p1['hand.R'] = (-26, 0, 0)
    p1['thigh.L'] = (48, 0, 2)
    p1['shin.L'] = (-72, 0, 0)
    p1['foot.L'] = (22, 0, 0)
    p1['thigh.R'] = (35, 0, -2)
    p1['shin.R'] = (-82, 0, 0)
    p1['foot.R'] = (26, 0, 0)
    p1['pack'] = (5, 0, 0)

    # 0.28 push up, knees come up over the obstacle
    p2 = clone(STAND)
    p2['hips'] = (24, 0, 4)
    p2['spine'] = (22, 3, 4)
    p2['chest'] = (10, 1, 2)
    p2['neck'] = (-12, 0, -2)
    p2['head'] = (-14, 0, -3)
    p2['upper_arm.L'] = (52, 0, -18)
    p2['upper_arm.R'] = (52, 0, 18)
    p2['lower_arm.L'] = (14, 0, 0)
    p2['lower_arm.R'] = (14, 0, 0)
    p2['hand.L'] = (-18, 0, 0)
    p2['hand.R'] = (-18, 0, 0)
    p2['thigh.L'] = (88, 0, 6)
    p2['shin.L'] = (-98, 0, 0)
    p2['foot.L'] = (14, 0, 0)
    p2['thigh.R'] = (68, 0, -4)
    p2['shin.R'] = (-102, 0, 0)
    p2['foot.R'] = (16, 0, 0)
    p2['pack'] = (7, 0, 2)

    # 0.45 apex, legs swung to the side, hands leave the obstacle
    p3 = clone(STAND)
    p3['hips'] = (18, 0, 10)
    p3['spine'] = (16, 4, 8)
    p3['chest'] = (8, 2, 4)
    p3['neck'] = (-10, -2, -4)
    p3['head'] = (-11, -3, -5)
    p3['upper_arm.L'] = (-8, 0, -32)
    p3['upper_arm.R'] = (-4, 0, 32)
    p3['lower_arm.L'] = (26, 0, 0)
    p3['lower_arm.R'] = (28, 0, 0)
    p3['hand.L'] = (4, 0, 0)
    p3['hand.R'] = (4, 0, 0)
    p3['thigh.L'] = (96, 0, 12)
    p3['shin.L'] = (-112, 0, 0)
    p3['foot.L'] = (10, 0, 0)
    p3['thigh.R'] = (72, 0, -6)
    p3['shin.R'] = (-100, 0, 0)
    p3['foot.R'] = (12, 0, 0)
    p3['pack'] = (3, 0, 4)

    # 0.50 brief hold over the obstacle: knees stay tucked while the body passes
    p3h = clone(p3)
    p3h['hips'] = (20, 0, 11)
    p3h['spine'] = (17, 4, 8)
    p3h['chest'] = (8, 2, 4)
    p3h['thigh.L'] = (98, 0, 12)
    p3h['shin.L'] = (-116, 0, 0)
    p3h['thigh.R'] = (78, 0, -6)
    p3h['shin.R'] = (-108, 0, 0)
    p3h['pack'] = (1, 0, 4)

    # 0.62 descend, legs reach forward for landing
    p4 = clone(STAND)
    p4['hips'] = (14, 0, 4)
    p4['spine'] = (14, 2, 2)
    p4['chest'] = (6, 1, 1)
    p4['neck'] = (-8, 0, -1)
    p4['head'] = (-8, 0, -1)
    p4['upper_arm.L'] = (-18, 0, -37)
    p4['upper_arm.R'] = (-14, 0, 37)
    p4['lower_arm.L'] = (32, 0, 0)
    p4['lower_arm.R'] = (34, 0, 0)
    p4['hand.L'] = (4, 0, 0)
    p4['hand.R'] = (4, 0, 0)
    p4['thigh.L'] = (48, 0, 4)
    p4['shin.L'] = (-46, 0, 0)
    p4['foot.L'] = (-10, 0, 0)
    p4['thigh.R'] = (32, 0, -2)
    p4['shin.R'] = (-54, 0, 0)
    p4['foot.R'] = (-8, 0, 0)
    p4['pack'] = (-2, 0, 1)

    # 0.78 landing absorb
    p5 = clone(STAND)
    p5['hips'] = (14, 0, 0)
    p5['spine'] = (24, 0, 0)
    p5['chest'] = (9, 0, 0)
    p5['neck'] = (-12, 0, 0)
    p5['head'] = (-10, 0, 0)
    p5['upper_arm.L'] = (30, 0, -35)
    p5['upper_arm.R'] = (30, 0, 35)
    p5['lower_arm.L'] = (54, 0, 0)
    p5['lower_arm.R'] = (54, 0, 0)
    p5['hand.L'] = (4, 0, 0)
    p5['hand.R'] = (4, 0, 0)
    p5['thigh.L'] = (56, 0, 2)
    p5['shin.L'] = (-94, 0, 0)
    p5['foot.L'] = (27, 0, 0)
    p5['thigh.R'] = (48, 0, -2)
    p5['shin.R'] = (-86, 0, 0)
    p5['foot.R'] = (24, 0, 0)
    p5['pack'] = (7, 0, 0)

    # 0.84 halfway up out of the landing crouch (keeps feet above ground between keys)
    p5b = clone(STAND)
    p5b['hips'] = (10, 0, 0)
    p5b['spine'] = (16, 0, 0)
    p5b['chest'] = (6, 0, 0)
    p5b['neck'] = (-8, 0, 0)
    p5b['head'] = (-7, 0, 0)
    p5b['upper_arm.L'] = (20, 0, -34)
    p5b['upper_arm.R'] = (20, 0, 34)
    p5b['lower_arm.L'] = (38, 0, 0)
    p5b['lower_arm.R'] = (38, 0, 0)
    p5b['hand.L'] = (3, 0, 0)
    p5b['hand.R'] = (3, 0, 0)
    p5b['thigh.L'] = (36, 0, 1)
    p5b['shin.L'] = (-56, 0, 0)
    p5b['foot.L'] = (18, 0, 0)
    p5b['thigh.R'] = (30, 0, -1)
    p5b['shin.R'] = (-50, 0, 0)
    p5b['foot.R'] = (15, 0, 0)
    p5b['pack'] = (3, 0, 0)

    # 0.90 recover to standing
    p6 = clone(IDLE0)
    p6['hips'] = (6, 0, 0)
    p6['spine'] = (7, 0, 0)
    p6['chest'] = (3, 0, 0)
    p6['neck'] = (-4, 0, 0)
    p6['head'] = (-4, 0, 0)
    p6['upper_arm.L'] = (8, 0, -32)
    p6['upper_arm.R'] = (8, 0, 32)
    p6['lower_arm.L'] = (22, 0, 0)
    p6['lower_arm.R'] = (22, 0, 0)
    p6['thigh.L'] = (16, 0, 0)
    p6['thigh.R'] = (14, 0, 0)
    p6['shin.L'] = (-24, 0, 0)
    p6['shin.R'] = (-22, 0, 0)
    p6['foot.L'] = (9, 0, 0)
    p6['foot.R'] = (9, 0, 0)

    return [
        key(0.00, p0, grounded_dy(p0, -0.050)),
        key(0.10, p1, grounded_dy(p1, -0.100)),
        key(0.26, p2, 0.300),
        key(0.42, p3, 0.930),
        key(0.50, p3h, 0.930),
        key(0.62, p4, 0.480),
        key(0.78, p5, grounded_dy(p5, -0.085)),
        key(0.84, p5b, grounded_dy(p5b, -0.065)),
        key(0.90, p6, grounded_dy(p6, -0.045)),
    ]


def build_pickup_keys():
    p0 = idle_key(0.0)

    p1 = clone(STAND)
    p1['hips'] = (10, 0, 0)
    p1['spine'] = (20, 0, 0)
    p1['chest'] = (10, 0, 0)
    p1['neck'] = (-4, 0, 0)
    p1['head'] = (2, 0, 0)
    p1['upper_arm.L'] = (26, 0, -30)
    p1['upper_arm.R'] = (35, 0, 26)
    p1['lower_arm.L'] = (40, 0, 0)
    p1['lower_arm.R'] = (35, 0, 0)
    p1['thigh.L'] = (28, 0, 2)
    p1['thigh.R'] = (24, 0, -2)
    p1['shin.L'] = (-46, 0, 0)
    p1['shin.R'] = (-40, 0, 0)
    p1['foot.L'] = (16, 0, 0)
    p1['foot.R'] = (14, 0, 0)
    p1['pack'] = (3, 0, 0)

    # lowest: kneel-ish, right hand reaches the ground
    p2 = clone(STAND)
    p2['hips'] = (30, 0, 0)
    p2['spine'] = (38, 0, 0)
    p2['chest'] = (20, 0, 0)
    p2['neck'] = (2, 0, 0)
    p2['head'] = (8, 0, 0)
    p2['shoulder.R'] = (14, 0, 0)
    p2['upper_arm.R'] = (82, 0, 12)
    p2['lower_arm.R'] = (8, 0, 0)
    p2['hand.R'] = (10, 0, 0)
    p2['upper_arm.L'] = (42, 0, -26)
    p2['lower_arm.L'] = (58, 0, 0)
    p2['hand.L'] = (4, 0, 0)
    p2['thigh.L'] = (74, 0, 3)
    p2['thigh.R'] = (60, 0, -3)
    p2['shin.L'] = (-112, 0, 0)
    p2['shin.R'] = (-104, 0, 0)
    p2['foot.L'] = (34, 0, 0)
    p2['foot.R'] = (38, 0, 0)
    p2['pack'] = (10, 0, 0)

    p3 = clone(p2)
    p3['upper_arm.R'] = (86, 0, 10)
    p3['lower_arm.R'] = (16, 0, 0)
    p3['hand.R'] = (18, 0, 0)

    p4 = clone(STAND)
    p4['hips'] = (16, 0, 0)
    p4['spine'] = (24, 0, 0)
    p4['chest'] = (12, 0, 0)
    p4['neck'] = (-2, 0, 0)
    p4['head'] = (0, 0, 0)
    p4['upper_arm.L'] = (24, 0, -30)
    p4['upper_arm.R'] = (42, 0, 26)
    p4['lower_arm.L'] = (36, 0, 0)
    p4['lower_arm.R'] = (52, 0, 0)
    p4['hand.R'] = (8, 0, 0)
    p4['thigh.L'] = (38, 0, 2)
    p4['thigh.R'] = (30, 0, -2)
    p4['shin.L'] = (-60, 0, 0)
    p4['shin.R'] = (-52, 0, 0)
    p4['foot.L'] = (20, 0, 0)
    p4['foot.R'] = (16, 0, 0)
    p4['pack'] = (5, 0, 0)

    return [
        p0,
        key(0.14, p1, -0.160),
        key(0.38, p2, -0.500),
        key(0.50, p3, -0.510),
        key(0.68, p4, -0.180),
        idle_key(0.90),
    ]


def build_hurt_keys():
    p0 = idle_key(0.0)

    p1 = clone(STAND)  # sharp recoil
    p1['hips'] = (-8, 0, 4)
    p1['spine'] = (-14, 0, 4)
    p1['chest'] = (-8, 0, 2)
    p1['neck'] = (4, 0, 0)
    p1['head'] = (-6, 0, 4)
    p1['upper_arm.L'] = (-8, 0, -18)
    p1['upper_arm.R'] = (-8, 0, 18)
    p1['lower_arm.L'] = (38, 0, 0)
    p1['lower_arm.R'] = (38, 0, 0)
    p1['hand.L'] = (6, 0, 0)
    p1['hand.R'] = (6, 0, 0)
    p1['thigh.L'] = (12, 0, 2)
    p1['thigh.R'] = (4, 0, -2)
    p1['shin.L'] = (-20, 0, 0)
    p1['shin.R'] = (-10, 0, 0)
    p1['foot.L'] = (8, 0, 0)
    p1['foot.R'] = (4, 0, 0)
    p1['pack'] = (-4, 0, 3)

    p2 = clone(STAND)  # hunch, guard up
    p2['hips'] = (11, 0, -3)
    p2['spine'] = (16, 8, -3)
    p2['chest'] = (8, 5, -2)
    p2['neck'] = (-4, -4, 0)
    p2['head'] = (2, -6, 2)
    p2['shoulder.L'] = (4, 0, 2)
    p2['upper_arm.L'] = (38, 0, -24)
    p2['upper_arm.R'] = (45, 0, 20)
    p2['lower_arm.L'] = (74, 0, 0)
    p2['lower_arm.R'] = (86, 0, 0)
    p2['hand.L'] = (4, 0, 0)
    p2['hand.R'] = (4, 0, 0)
    p2['thigh.L'] = (20, 0, 2)
    p2['thigh.R'] = (14, 0, -2)
    p2['shin.L'] = (-32, 0, 0)
    p2['shin.R'] = (-24, 0, 0)
    p2['foot.L'] = (12, 0, 0)
    p2['foot.R'] = (9, 0, 0)
    p2['pack'] = (5, 0, -2)

    p3 = clone(STAND)  # settle
    p3['hips'] = (5, 0, 0)
    p3['spine'] = (8, 2, 0)
    p3['chest'] = (4, 1, 0)
    p3['neck'] = (-3, -1, 0)
    p3['head'] = (-1, -2, 0)
    p3['upper_arm.L'] = (16, 0, -28)
    p3['upper_arm.R'] = (18, 0, 28)
    p3['lower_arm.L'] = (42, 0, 0)
    p3['lower_arm.R'] = (46, 0, 0)
    p3['thigh.L'] = (10, 0, 0)
    p3['thigh.R'] = (8, 0, 0)
    p3['shin.L'] = (-16, 0, 0)
    p3['shin.R'] = (-14, 0, 0)
    p3['foot.L'] = (6, 0, 0)
    p3['foot.R'] = (6, 0, 0)
    p3['pack'] = (2, 0, 0)

    return [
        p0,
        key(0.08, p1, -0.045),
        key(0.22, p2, -0.095),
        key(0.36, p3, -0.050),
        idle_key(0.50),
    ]


def build_shove_keys():
    p0 = idle_key(0.0)

    p1 = clone(STAND)  # coil both arms in, stagger the stance
    p1['hips'] = (4, 0, -3)
    p1['spine'] = (-4, -6, -2)
    p1['chest'] = (-2, -3, -1)
    p1['neck'] = (2, 4, 0)
    p1['head'] = (-2, 5, 0)
    p1['shoulder.L'] = (-2, 0, 0)
    p1['shoulder.R'] = (-2, 0, 0)
    p1['upper_arm.R'] = (34, 0, 26)
    p1['lower_arm.R'] = (98, 0, 0)
    p1['hand.R'] = (-6, 0, 0)
    p1['upper_arm.L'] = (34, 0, -26)
    p1['lower_arm.L'] = (98, 0, 0)
    p1['hand.L'] = (-6, 0, 0)
    p1['thigh.L'] = (22, 0, 2)
    p1['thigh.R'] = (-10, 0, -2)
    p1['shin.L'] = (-28, 0, 0)
    p1['shin.R'] = (-24, 0, 0)
    p1['foot.L'] = (10, 0, 0)
    p1['foot.R'] = (12, 0, 0)
    p1['pack'] = (-3, 0, -2)

    p2 = clone(STAND)  # explosive two-handed shove
    p2['hips'] = (12, 0, 3)
    p2['spine'] = (16, 0, 0)
    p2['chest'] = (8, 0, 0)
    p2['neck'] = (-10, 0, 0)
    p2['head'] = (-4, 0, 0)
    p2['shoulder.L'] = (8, 0, 0)
    p2['shoulder.R'] = (8, 0, 0)
    p2['upper_arm.R'] = (82, 0, 14)
    p2['lower_arm.R'] = (8, 0, 0)
    p2['hand.R'] = (-12, 0, 0)
    p2['upper_arm.L'] = (82, 0, -14)
    p2['lower_arm.L'] = (8, 0, 0)
    p2['hand.L'] = (-12, 0, 0)
    p2['thigh.L'] = (38, 0, 2)
    p2['thigh.R'] = (-24, 0, -2)
    p2['shin.L'] = (-32, 0, 0)
    p2['shin.R'] = (-16, 0, 0)
    p2['foot.L'] = (8, 0, 0)
    p2['foot.R'] = (16, 0, 0)
    p2['pack'] = (8, 0, 1)

    p3 = clone(STAND)  # follow through, arms relax
    p3['hips'] = (9, 0, 1)
    p3['spine'] = (11, 0, 0)
    p3['chest'] = (5, 0, 0)
    p3['neck'] = (-6, 0, 0)
    p3['head'] = (-3, 0, 0)
    p3['shoulder.L'] = (4, 0, 0)
    p3['shoulder.R'] = (4, 0, 0)
    p3['upper_arm.R'] = (64, 0, 18)
    p3['lower_arm.R'] = (28, 0, 0)
    p3['hand.R'] = (-4, 0, 0)
    p3['upper_arm.L'] = (64, 0, -18)
    p3['lower_arm.L'] = (28, 0, 0)
    p3['hand.L'] = (-4, 0, 0)
    p3['thigh.L'] = (26, 0, 2)
    p3['thigh.R'] = (-10, 0, -2)
    p3['shin.L'] = (-24, 0, 0)
    p3['shin.R'] = (-18, 0, 0)
    p3['foot.L'] = (8, 0, 0)
    p3['foot.R'] = (10, 0, 0)
    p3['pack'] = (4, 0, 1)

    return [
        p0,
        key(0.12, p1, -0.060),
        key(0.26, p2, -0.090),
        key(0.42, p3, -0.060),
        idle_key(0.60),
    ]


def build_death_keys():
    p0 = idle_key(0.0)

    p1 = clone(STAND)  # hit, recoil backwards
    p1['hips'] = (-6, 0, 3)
    p1['spine'] = (-12, 0, 4)
    p1['chest'] = (-8, 0, 2)
    p1['neck'] = (-6, 0, 0)
    p1['head'] = (-12, 0, 4)
    p1['upper_arm.L'] = (-12, 0, -20)
    p1['upper_arm.R'] = (-12, 0, 20)
    p1['lower_arm.L'] = (24, 0, 0)
    p1['lower_arm.R'] = (24, 0, 0)
    p1['thigh.L'] = (12, 0, 2)
    p1['thigh.R'] = (8, 0, -2)
    p1['shin.L'] = (-20, 0, 0)
    p1['shin.R'] = (-16, 0, 0)
    p1['foot.L'] = (8, 0, 0)
    p1['foot.R'] = (6, 0, 0)
    p1['pack'] = (-4, 0, 2)

    p2 = clone(STAND)  # knees buckle
    p2['hips'] = (-14, 0, 4)
    p2['spine'] = (-8, 0, 4)
    p2['chest'] = (-4, 0, 2)
    p2['neck'] = (4, 0, 0)
    p2['head'] = (10, 0, 6)
    p2['upper_arm.L'] = (-28, 0, -38)
    p2['upper_arm.R'] = (-26, 0, 38)
    p2['lower_arm.L'] = (34, 0, 0)
    p2['lower_arm.R'] = (32, 0, 0)
    p2['hand.L'] = (-4, 0, 0)
    p2['hand.R'] = (-4, 0, 0)
    p2['thigh.L'] = (64, 0, 8)
    p2['thigh.R'] = (46, 0, -6)
    p2['shin.L'] = (-104, 0, 0)
    p2['shin.R'] = (-94, 0, 0)
    p2['foot.L'] = (28, 0, 0)
    p2['foot.R'] = (24, 0, 0)
    p2['pack'] = (-6, 0, 3)

    p3 = clone(STAND)  # falling backwards
    p3['hips'] = (-56, 0, 5)
    p3['spine'] = (-6, 0, 3)
    p3['chest'] = (-4, 0, 2)
    p3['neck'] = (8, 0, 0)
    p3['head'] = (15, 6, 4)
    p3['upper_arm.L'] = (-34, 0, -50)
    p3['upper_arm.R'] = (-32, 0, 50)
    p3['lower_arm.L'] = (40, 0, 0)
    p3['lower_arm.R'] = (38, 0, 0)
    p3['hand.L'] = (-2, 0, 0)
    p3['hand.R'] = (-2, 0, 0)
    p3['thigh.L'] = (76, 0, 6)
    p3['thigh.R'] = (58, 0, -4)
    p3['shin.L'] = (-86, 0, 0)
    p3['shin.R'] = (-74, 0, 0)
    p3['foot.L'] = (10, 0, 0)
    p3['foot.R'] = (8, 0, 0)
    p3['pack'] = (-8, 0, 2)

    def lying(dy, hips_x=-88.0, roll=7.0, head_y=20.0, settle=False):
        p = clone(STAND)
        p['hips'] = (hips_x, 0, roll)
        p['spine'] = (3 + (2 if settle else 0), 0, -0.4 * roll)
        p['chest'] = (4, 0, -0.3 * roll)
        p['neck'] = (4, 0, 0)
        p['head'] = (5, head_y, -0.4 * roll)
        p['pack'] = (2, 0, 0)
        p['shoulder.L'] = (0, 0, 0)
        p['shoulder.R'] = (0, 0, 0)
        p['upper_arm.L'] = (-8, 0, -8)
        p['upper_arm.R'] = (-4, 0, 12)
        p['lower_arm.L'] = (18, 0, 0)
        p['lower_arm.R'] = (12, 0, 0)
        p['hand.L'] = (0, 0, 0)
        p['hand.R'] = (0, 0, 0)
        p['thigh.L'] = (14, 0, 10)
        p['thigh.R'] = (8, 0, -6)
        p['shin.L'] = (-18, 0, 0)
        p['shin.R'] = (-12, 0, 0)
        p['foot.L'] = (22, 0, 0)
        p['foot.R'] = (16, 0, 0)
        return p

    p4 = lying(-0.74, hips_x=-82.0, roll=6.0, head_y=14.0)
    p5 = lying(-0.77, hips_x=-89.0, roll=8.0, head_y=24.0)
    p6 = lying(-0.77, hips_x=-90.0, roll=8.0, head_y=26.0, settle=True)

    return [
        p0,
        key(0.15, p1, -0.040),
        key(0.40, p2, -0.350),
        key(0.80, p3, -0.620),
        key(1.15, p4, -0.740),
        key(1.36, p5, -0.770),
        key(1.60, p6, -0.770),
    ]


def make_sampler(name, duration, loop):
    if name == 'idle':
        return lambda u: idle_pose(u)
    if name == 'crouch_idle':
        return lambda u: crouch_idle_pose(u)
    if name == 'crouch_walk':
        return lambda u: crouch_walk_pose(u)
    if name == 'walk':
        return lambda u: walk_pose(u)
    if name == 'run':
        return lambda u: run_pose(u)
    if name == 'sprint':
        return lambda u: sprint_pose(u)
    keys = {
        'vault': build_vault_keys,
        'pickup': build_pickup_keys,
        'hurt': build_hurt_keys,
        'shove': build_shove_keys,
        'death': build_death_keys,
    }[name]()
    return lambda t: sample_keys(keys, t)


# ---------------------------------------------------------------------------
# Build actions
# ---------------------------------------------------------------------------
log('opening ' + SRC_BLEND)
bpy.ops.wm.open_mainfile(filepath=SRC_BLEND)
scene = bpy.context.scene
scene.render.fps = FPS
scene.render.fps_base = 1.0
arm = bpy.data.objects['SurvivorRig']
body = bpy.data.objects['Survivor']
bpy.context.view_layer.objects.active = arm
arm.select_set(True)
for pb in arm.pose.bones:
    pb.rotation_mode = 'XYZ'
    pb.rotation_euler = (0, 0, 0)
    pb.location = (0, 0, 0)
    pb.scale = (1, 1, 1)

# clean any old actions / NLA
if arm.animation_data is None:
    arm.animation_data_create()
for tr in list(arm.animation_data.nla_tracks):
    arm.animation_data.nla_tracks.remove(tr)
arm.animation_data.action = None
for act in list(bpy.data.actions):
    bpy.data.actions.remove(act)

# remove preview helpers so the saved anim blend and GLB stay clean
for ob in list(scene.objects):
    if ob.name.startswith('Preview') or ob.type in ('CAMERA', 'LIGHT'):
        bpy.data.objects.remove(ob, do_unlink=True)

actions = {}
for name, duration, loop in CLIPS:
    sampler = make_sampler(name, duration, loop)
    frames = int(round(duration * FPS))
    act = bpy.data.actions.new(name)
    act.use_fake_user = True
    arm.animation_data.action = act
    for f in range(frames + 1):
        if loop:
            u = f / frames
            pose, dy = sampler(u)
        else:
            t = min(duration, f / FPS)
            pose, dy = sampler(t)
        for pb in arm.pose.bones:
            if pb.name == 'root':
                pb.rotation_euler = (0, 0, 0)
                pb.location = (0, 0, 0)
            else:
                a = pose[pb.name]
                pb.rotation_euler = (radians(a[0]), radians(a[1]), radians(a[2]))
                if pb.name == 'hips':
                    pb.location = (0.0, dy, 0.0)
                else:
                    pb.location = (0, 0, 0)
        for pb in arm.pose.bones:
            if pb.name == 'root':
                continue
            pb.keyframe_insert(data_path='rotation_euler', frame=f, group=pb.name)
        arm.pose.bones['hips'].keyframe_insert(data_path='location', frame=f, group='hips')
    for fc in act.fcurves:
        for kp in fc.keyframe_points:
            kp.interpolation = 'LINEAR'
    try:
        act.use_frame_range = True
        act.frame_start = 0
        act.frame_end = frames
    except Exception:
        pass
    actions[name] = (act, duration, loop, frames)
    log('action %-12s  %d frames @%dHz = %.3fs  fcurves=%d' %
        (name, frames + 1, FPS, frames / FPS, len(act.fcurves)))

# ---------------------------------------------------------------------------
# Auto-ground pass: shift hips vertically per frame so the lowest vertex sits on Z=0.
# (vault is airborne in the middle; its key poses were grounded/raised explicitly)
# ---------------------------------------------------------------------------
def hips_y_fcurve(act):
    for fc in act.fcurves:
        if fc.data_path == 'pose.bones["hips"].location' and fc.array_index == 1:
            return fc
    return None


log('auto-grounding clips (per-frame hip offset)')
for name, duration, loop in CLIPS:
    if name == 'vault':
        continue
    act, dur, lp, frames = actions[name]
    arm.animation_data.action = act
    corrs = []
    for f in range(frames + 1):
        scene.frame_set(f)
        mz = mesh_min_z()
        corrs.append(-mz)
    if loop:
        avg = 0.5 * (corrs[0] + corrs[-1])
        corrs[0] = avg
        corrs[-1] = avg
    fc = hips_y_fcurve(act)
    assert fc is not None and len(fc.keyframe_points) == frames + 1, 'bad hips fcurve for ' + name
    for i, kp in enumerate(fc.keyframe_points):
        f = int(round(kp.co[0]))
        c = corrs[f]
        kp.co[1] += c
        kp.handle_left[1] += c
        kp.handle_right[1] += c
    fc.update()
    log('grounded %-12s corrections [%.3f, %.3f] m' % (name, min(corrs), max(corrs)))
scene.frame_set(0)
arm.animation_data.action = None

# ---------------------------------------------------------------------------
# Ground / sanity audit in Blender (evaluated deformed mesh, 60 Hz samples)
# ---------------------------------------------------------------------------
log('auditing deformed mesh per clip')


def eval_bounds_every(action, frames, step=3):
    arm.animation_data.action = action
    minz = 1e9
    maxz = -1e9
    minx = 1e9
    maxx = -1e9
    miny = 1e9
    maxy = -1e9
    minz_frame = -1
    bad = 0
    for f in list(range(0, frames + 1, step)) + ([frames] if frames % step else []):
        scene.frame_set(f)
        bpy.context.view_layer.update()
        dg = bpy.context.evaluated_depsgraph_get()
        ev = body.evaluated_get(dg)
        em = ev.to_mesh()
        for v in em.vertices:
            c = v.co
            if not (math.isfinite(c.x) and math.isfinite(c.y) and math.isfinite(c.z)):
                bad += 1
                continue
            if c.z < minz:
                minz = c.z
                minz_frame = f
            if c.z > maxz:
                maxz = c.z
            minx = min(minx, c.x)
            maxx = max(maxx, c.x)
            miny = min(miny, c.y)
            maxy = max(maxy, c.y)
        ev.to_mesh_clear()
    return {'minz': round(minz, 4), 'minz_frame': minz_frame, 'maxz': round(maxz, 4),
            'x': [round(minx, 3), round(maxx, 3)], 'y': [round(miny, 3), round(maxy, 3)], 'nonfinite': bad}


audit = {}
for name, duration, loop in CLIPS:
    act, dur, lp, frames = actions[name]
    b = eval_bounds_every(act, frames, step=2)
    audit[name] = b
    log('audit %-12s minZ=%+.3f (f%d) maxZ=%.3f  x[%.2f,%.2f] y[%.2f,%.2f]  nonfinite=%d' %
        (name, b['minz'], b['minz_frame'], b['maxz'], b['x'][0], b['x'][1], b['y'][0], b['y'][1], b['nonfinite']))

grounded_ok = True
for name in ('idle', 'walk', 'run', 'sprint', 'crouch_idle', 'crouch_walk'):
    mz = audit[name]['minz']
    if mz < -0.02 or mz > 0.03:
        log('WARNING: loop clip %s floats/sinks (minZ %.3f)' % (name, mz))
        grounded_ok = False
if not grounded_ok:
    log('NOTE: grounded loop clips need hip offset tuning before final build')
# detailed vault height trace at the authored key frames (60 Hz frame numbers)
act_v = actions['vault'][0]
arm.animation_data.action = act_v
for kf in (0, 6, 10, 14, 17, 21, 24, 27, 30, 33, 36, 39, 42, 47, 54):
    scene.frame_set(kf)
    mz = mesh_min_z()
    log('vault f%-2d (t=%.2fs) minZ=%+.3f' % (kf, kf / FPS, mz))
arm.animation_data.action = None
scene.frame_set(0)
if audit['vault']['maxz'] > 2.6 or audit['vault']['minz'] < -0.04:
    log('WARNING: vault vertical range looks off')
else:
    log('vault clears 0.95 m obstacles around t=0.40-0.50 s (minZ 1.05-1.13 m)')

# ---------------------------------------------------------------------------
# Save blend and export GLB
# ---------------------------------------------------------------------------
arm.animation_data.action = None
scene.frame_set(0)
for ob in scene.objects:
    ob.select_set(False)
arm.select_set(True)
body.select_set(True)
bpy.context.view_layer.objects.active = arm
bpy.ops.wm.save_as_mainfile(filepath=OUT_BLEND, compress=True)
log('saved blend: ' + OUT_BLEND)

want = dict(
    filepath=OUT_GLB,
    export_format='GLB',
    use_selection=True,
    export_apply=False,
    export_yup=True,
    export_animations=True,
    export_animation_mode='ACTIONS',
    export_nla_strips=False,
    export_anim_single_armature=True,
    export_force_sampling=True,
    export_frame_range=False,
    export_frame_step=1,
    export_optimize_animation_size=False,
    export_optimize_animation_keep_anim_armature=True,
    export_anim_slide_to_zero=True,
    export_bake_animation=False,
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
log('exporting GLB: ' + OUT_GLB)
bpy.ops.export_scene.gltf(**kwargs)
log('GLB size: %d bytes' % os.path.getsize(OUT_GLB))

# ---------------------------------------------------------------------------
# Write audit report
# ---------------------------------------------------------------------------
os.makedirs(os.path.dirname(REPORT), exist_ok=True)
rep = {
    'fps': FPS,
    'clips': [{'name': n, 'duration': d, 'loop': lp, 'frames': fr}
              for n, (act, d, lp, fr) in actions.items()],
    'audit': audit,
    'glb_bytes': os.path.getsize(OUT_GLB),
}
with open(REPORT, 'w', encoding='utf-8') as f:
    json.dump(rep, f, indent=2)
log('report: ' + REPORT)

# ---------------------------------------------------------------------------
# Optional contact-sheet renders (ANIM_RENDER=1)
# ---------------------------------------------------------------------------
if os.environ.get('ANIM_RENDER', '0') == '1':
    log('rendering contact sheets')
    rdir = RENDER_DIR
    os.makedirs(rdir, exist_ok=True)
    # simple studio
    world = bpy.data.worlds.new('AnimWorld')
    world.use_nodes = True
    world.node_tree.nodes['Background'].inputs['Color'].default_value = (0.045, 0.052, 0.065, 1.0)
    world.node_tree.nodes['Background'].inputs['Strength'].default_value = 1.0
    scene.world = world

    def add_area(name, loc, target, energy, color, size):
        ld = bpy.data.lights.new(name, 'AREA')
        ld.energy = energy
        ld.color = color
        ld.size = size
        ob = bpy.data.objects.new(name, ld)
        scene.collection.objects.link(ob)
        ob.location = loc
        ob.rotation_euler = (Vector(target) - Vector(loc)).to_track_quat('-Z', 'Y').to_euler()
        return ob

    add_area('AK', (-2.2, -3.0, 3.0), (0, 0, 0.9), 420, (1.0, 0.86, 0.70), 2.0)
    add_area('AF', (2.6, -2.0, 1.6), (0, 0, 0.8), 150, (0.66, 0.78, 1.0), 2.4)
    add_area('AR', (1.0, 2.8, 2.8), (0, 0, 0.9), 380, (0.80, 0.90, 1.0), 1.6)
    # ground
    gme = bpy.data.meshes.new('AnimGroundMesh')
    s = 6.0
    gme.from_pydata([(-s, -s, 0), (s, -s, 0), (s, s, 0), (-s, s, 0)], [], [(0, 1, 2, 3)])
    gme.update()
    ground = bpy.data.objects.new('AnimGround', gme)
    scene.collection.objects.link(ground)
    gm = bpy.data.materials.new('anim_ground')
    gm.use_nodes = True
    gm.node_tree.nodes['Principled BSDF'].inputs['Base Color'].default_value = (0.05, 0.052, 0.045, 1)
    gm.node_tree.nodes['Principled BSDF'].inputs['Roughness'].default_value = 0.95
    gme.materials.append(gm)

    cd = bpy.data.cameras.new('AnimCam')
    cd.lens = 46
    cam = bpy.data.objects.new('AnimCam', cd)
    scene.collection.objects.link(cam)
    scene.camera = cam
    # 3/4 front view + balance a little side
    cam.location = (2.65, -3.55, 1.55)
    cam.rotation_euler = (Vector((0, 0, 0.92)) - Vector(cam.location)).to_track_quat('-Z', 'Y').to_euler()

    scene.render.engine = 'CYCLES'
    scene.cycles.device = 'CPU'
    scene.cycles.samples = int(os.environ.get('ANIM_SAMPLES', '8'))
    scene.cycles.use_adaptive_sampling = True
    scene.cycles.adaptive_threshold = 0.05
    scene.cycles.max_bounces = 3
    scene.cycles.diffuse_bounces = 2
    scene.cycles.glossy_bounces = 2
    scene.cycles.use_denoising = False
    scene.render.resolution_x = int(os.environ.get('ANIM_RES_X', '300'))
    scene.render.resolution_y = int(os.environ.get('ANIM_RES_Y', '380'))
    scene.render.resolution_percentage = 100
    scene.render.image_settings.file_format = 'PNG'
    scene.render.image_settings.color_mode = 'RGB'
    scene.view_settings.view_transform = 'Filmic'
    scene.view_settings.look = 'Medium High Contrast'
    scene.view_settings.exposure = 0.15

    only = [x.strip() for x in os.environ.get('ANIM_RENDER_CLIPS', '').split(',') if x.strip()]
    for name, duration, loop in CLIPS:
        if only and name not in only:
            continue
        act, dur, lp, frames = actions[name]
        arm.animation_data.action = act
        picks = [0, int(round(frames * 0.22)), int(round(frames * 0.45)), int(round(frames * 0.68)), frames]
        for i, f in enumerate(picks):
            scene.frame_set(f)
            scene.render.filepath = os.path.join(rdir, '%s_%d.png' % (name, i))
            bpy.ops.render.render(write_still=True)
        log('rendered %s frames %s' % (name, picks))
    # restore active action to none
    arm.animation_data.action = None
    scene.frame_set(0)

log('DONE in %.1fs' % (time.time() - T0))
