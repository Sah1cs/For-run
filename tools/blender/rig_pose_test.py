"""
rig_pose_test.py -- skinning sanity check: imports assets/character_base.glb
into an empty scene, bends limbs / spine / head / pack, verifies that the
deformed mesh stays finite and sane, and renders /tmp/opencode/pose_test.png.

Run: blender --background --python tools/blender/rig_pose_test.py
"""
import bpy
import math
import os
import sys
from math import radians
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
GLB_PATH = os.path.join(ROOT, 'assets', 'character_base.glb')
OUT = os.environ.get('RIG_POSE_OUT', '/tmp/opencode/pose_test.png')
if HERE not in sys.path:
    sys.path.insert(0, HERE)
import rig_lib as L  # noqa: E402

bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
bpy.ops.import_scene.gltf(filepath=GLB_PATH)
arm = [o for o in scene.objects if o.type == 'ARMATURE'][0]
mesh_obj = [o for o in scene.objects if o.type == 'MESH' and 'glTF_not_exported' not in [c.name for c in o.users_collection]][0]

rest = {v.index: v.co.copy() for v in mesh_obj.data.vertices}

pose = {
    'spine': (radians(12), 0, 0),
    'chest': (radians(8), radians(10), 0),
    'neck': (radians(-6), 0, 0),
    'head': (radians(6), radians(28), 0),
    'pack': (radians(14), 0, 0),
    'upper_arm.L': (radians(-45), 0, radians(-25)),
    'lower_arm.L': (radians(75), 0, 0),
    'hand.L': (0, 0, radians(20)),
    'upper_arm.R': (radians(30), 0, radians(20)),
    'lower_arm.R': (radians(55), 0, 0),
    'thigh.L': (radians(-50), 0, 0),
    'shin.L': (radians(65), 0, 0),
    'foot.L': (radians(-15), 0, 0),
    'thigh.R': (radians(22), 0, 0),
    'shin.R': (radians(18), 0, 0),
    'shoulder.L': (0, 0, radians(-8)),
}
for name, rot in pose.items():
    pb = arm.pose.bones.get(name)
    assert pb is not None, 'missing bone ' + name
    pb.rotation_mode = 'XYZ'
    pb.rotation_euler = rot

bpy.context.view_layer.update()
dg = bpy.context.evaluated_depsgraph_get()
ev = mesh_obj.evaluated_get(dg)
em = ev.to_mesh()
moved = 0
max_disp = 0.0
min_disp = 9.0
bad = 0
for v, r in zip(em.vertices, rest.values()):
    c = v.co
    if not (math.isfinite(c.x) and math.isfinite(c.y) and math.isfinite(c.z)):
        bad += 1
        continue
    d = (c - r).length
    max_disp = max(max_disp, d)
    min_disp = min(min_disp, d)
    if d > 1e-4:
        moved += 1
xs = [v.co.x for v in em.vertices]
ys = [v.co.y for v in em.vertices]
zs = [v.co.z for v in em.vertices]
print('[pose] non-finite verts=%d  moved verts=%d / %d  displacement min=%.4f max=%.3f' %
      (bad, moved, len(em.vertices), min_disp, max_disp))
print('[pose] posed bounds: X[%.2f, %.2f] Y[%.2f, %.2f] Z[%.2f, %.2f]' %
      (min(xs), max(xs), min(ys), max(ys), min(zs), max(zs)))
assert bad == 0 and max_disp < 1.6, 'deformation out of sane range'

# quick render for visual inspection (not a deliverable)
gme = bpy.data.meshes.new('g')
gme.from_pydata([(-6, -6, 0), (6, -6, 0), (6, 6, 0), (-6, 6, 0)], [], [(0, 1, 2, 3)])
gob = bpy.data.objects.new('g', gme)
scene.collection.objects.link(gob)
gm = bpy.data.materials.new('g')
gm.use_nodes = True
gm.node_tree.nodes['Principled BSDF'].inputs['Base Color'].default_value = (0.05, 0.05, 0.05, 1)
gm.node_tree.nodes['Principled BSDF'].inputs['Roughness'].default_value = 0.95
gme.materials.append(gm)
w = bpy.data.worlds.new('w')
w.use_nodes = True
w.node_tree.nodes['Background'].inputs['Color'].default_value = (0.035, 0.042, 0.055, 1)
scene.world = w


def add_area(name, loc, target, energy, color, size):
    ld = bpy.data.lights.new(name, 'AREA')
    ld.energy = energy
    ld.color = color
    ld.size = size
    ob = bpy.data.objects.new(name, ld)
    scene.collection.objects.link(ob)
    ob.location = loc
    ob.rotation_euler = (Vector(target) - Vector(loc)).to_track_quat('-Z', 'Y').to_euler()


add_area('K', (-1.9, -2.6, 2.7), (0, 0, 1.0), 360, (1.0, 0.86, 0.70), 1.6)
add_area('F', (2.3, -1.9, 1.5), (0, 0, 1.0), 120, (0.66, 0.78, 1.0), 2.0)
add_area('R', (1.2, 2.6, 2.5), (0, 0, 1.1), 330, (0.80, 0.90, 1.0), 1.2)
cd = bpy.data.cameras.new('c')
cd.lens = 50
cam = bpy.data.objects.new('c', cd)
scene.collection.objects.link(cam)
scene.camera = cam
cam.location = (2.5, -2.6, 1.4)
cam.rotation_euler = (Vector((0, 0, 0.9)) - Vector(cam.location)).to_track_quat('-Z', 'Y').to_euler()
scene.render.engine = 'CYCLES'
scene.cycles.device = 'CPU'
scene.cycles.samples = 12
scene.cycles.use_denoising = False
scene.cycles.max_bounces = 3
scene.render.resolution_x = 560
scene.render.resolution_y = 700
scene.render.image_settings.file_format = 'PNG'
scene.render.filepath = OUT
scene.view_settings.view_transform = 'Filmic'
scene.view_settings.exposure = 0.1
bpy.ops.render.render(write_still=True)
print('[pose] rendered', OUT, os.path.getsize(OUT), 'bytes')
