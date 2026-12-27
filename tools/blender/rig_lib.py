"""Shared helpers for the For Run character rig scripts (Blender 4.0 headless).

Geometry helpers build plain vertex/face lists in world space; weights are
assigned per vertex through vertex groups (normalised, max 4 influences).
"""
import bpy
import bmesh
import math
from mathutils import Vector, Matrix, Euler


def clamp(x, lo=0.0, hi=1.0):
    return lo if x < lo else (hi if x > hi else x)


def srgb_to_linear(c):
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def hexcol(h):
    h = h.lstrip('#')
    return tuple(srgb_to_linear(int(h[i:i + 2], 16) / 255.0) for i in (0, 2, 4))


class PartBuilder:
    """Collects mesh parts (each with one material) and joins them later."""

    def __init__(self, collection, materials):
        self.col = collection
        self.mats = materials
        self.parts = []
        self.part_tris = {}

    # -- weights -----------------------------------------------------------
    def _assign_weights(self, ob, weights):
        for v in ob.data.vertices:
            w = weights(v.co.copy()) if callable(weights) else weights
            items = [(k, float(val)) for k, val in w.items() if val > 1e-5]
            items.sort(key=lambda kv: -kv[1])
            items = items[:4]
            s = sum(val for _, val in items)
            if s <= 0:
                raise RuntimeError('vertex without weights in %s' % ob.name)
            for k, val in items:
                g = ob.vertex_groups.get(k)
                if g is None:
                    g = ob.vertex_groups.new(name=k)
                g.add([v.index], val / s, 'REPLACE')

    def part(self, name, verts, faces, mat_name, weights, recalc=True):
        me = bpy.data.meshes.new(name)
        me.from_pydata([tuple(v) for v in verts], [], faces)
        me.validate(verbose=False)
        me.update()
        if recalc:
            bm = bmesh.new()
            bm.from_mesh(me)
            bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
            bm.to_mesh(me)
            bm.free()
        ob = bpy.data.objects.new(name, me)
        self.col.objects.link(ob)
        me.materials.append(self.mats[mat_name])
        self._assign_weights(ob, weights)
        self.parts.append(ob)
        self.part_tris[name] = sum(len(p.vertices) - 2 for p in me.polygons)
        return ob

    # -- primitives --------------------------------------------------------
    def loft(self, name, rings, sides, mat_name, weights, exp=1.0, phase=0.0,
             cap_bottom=True, cap_top=True, apex_bottom=None, apex_top=None):
        verts, faces = ring_loft(rings, sides, exp=exp, phase=phase,
                                 cap_bottom=cap_bottom, cap_top=cap_top,
                                 apex_bottom=apex_bottom, apex_top=apex_top)
        return self.part(name, verts, faces, mat_name, weights)

    def box(self, name, center, size, mat_name, weights, bevel=0.012,
            rot=None, matrix=None):
        verts, faces = bevel_box_geo(size, bevel)
        if matrix is None:
            m = Matrix.Translation(Vector(center))
            if rot is not None:
                m = m @ Euler(rot, 'XYZ').to_matrix().to_4x4()
        else:
            m = matrix
        wverts = [m @ v for v in verts]
        return self.part(name, wverts, faces, mat_name, weights)

    def tube(self, name, path, sides, mat_name, weights, exp=1.0):
        verts, faces = limb_tube(path, sides, exp=exp)
        return self.part(name, verts, faces, mat_name, weights)

    def bar(self, name, p0, p1, width, thick, mat_name, weights, bevel=0.006,
            extend=0.02, matrix=None):
        """Oriented bar from p0 to p1. Local X = width, local Z along the bar."""
        p0 = Vector(p0)
        p1 = Vector(p1)
        d = p1 - p0
        length = d.length + extend
        mid = (p0 + p1) * 0.5
        verts, faces = bevel_box_geo((width, thick, length), bevel)
        m = matrix if matrix is not None else frame_matrix(mid, d)
        return self.part(name, [m @ v for v in verts], faces, mat_name, weights)


def ring_loft(rings, sides, exp=1.0, phase=0.0, cap_bottom=True, cap_top=True,
              apex_bottom=None, apex_top=None):
    """rings: list of (cx, cy, z, rx, ry). Angle 0 = +X, 90deg = +Y (back)."""
    verts = []
    faces = []
    for (cx, cy, z, rx, ry) in rings:
        for i in range(sides):
            a = 2.0 * math.pi * (i + phase) / sides
            c, s = math.cos(a), math.sin(a)
            if exp != 1.0:
                c = math.copysign(abs(c) ** exp, c)
                s = math.copysign(abs(s) ** exp, s)
            verts.append(Vector((cx + rx * c, cy + ry * s, z)))
    n = len(rings)
    for r in range(n - 1):
        a0 = r * sides
        b0 = (r + 1) * sides
        for k in range(sides):
            k2 = (k + 1) % sides
            faces.append((a0 + k, a0 + k2, b0 + k2, b0 + k))
    if apex_bottom is not None:
        ai = len(verts)
        verts.append(Vector(apex_bottom))
        for k in range(sides):
            faces.append((ai, (k + 1) % sides, k))
    elif cap_bottom:
        faces.append(tuple(range(sides - 1, -1, -1)))
    if apex_top is not None:
        ai = len(verts)
        verts.append(Vector(apex_top))
        b0 = (n - 1) * sides
        for k in range(sides):
            faces.append((ai, b0 + k, b0 + (k + 1) % sides))
    elif cap_top:
        b0 = (n - 1) * sides
        faces.append(tuple(range(b0, b0 + sides)))
    return verts, faces


def frame_matrix(origin, z_axis, y_hint=(0.0, 1.0, 0.0)):
    """4x4 matrix: local Z along z_axis, local Y ~ y_hint, local X = Y x Z."""
    z = Vector(z_axis).normalized()
    yh = Vector(y_hint)
    v = yh - z * yh.dot(z)
    if v.length < 1e-5:
        alt = Vector((0.0, 0.0, 1.0))
        v = alt - z * alt.dot(z)
    v.normalize()
    u = v.cross(z)
    return Matrix(((u.x, v.x, z.x, origin[0]),
                   (u.y, v.y, z.y, origin[1]),
                   (u.z, v.z, z.z, origin[2]),
                   (0.0, 0.0, 0.0, 1.0)))


def limb_tube(path, sides=10, exp=1.0, cap_start=True, cap_end=True):
    """path: list of (center Vector, ru, rv). Rings perpendicular to the tangent,
    v axis ~ +Y (front/back), u = v x t."""
    verts = []
    faces = []
    n = len(path)
    yaxis = Vector((0.0, 1.0, 0.0))
    for i, (c, ru, rv) in enumerate(path):
        if i == 0:
            t = path[1][0] - c
        elif i == n - 1:
            t = c - path[i - 1][0]
        else:
            t = path[i + 1][0] - path[i - 1][0]
        t.normalize()
        v = yaxis - t * yaxis.dot(t)
        v.normalize()
        u = v.cross(t)
        for k in range(sides):
            a = 2.0 * math.pi * k / sides
            cc, ss = math.cos(a), math.sin(a)
            if exp != 1.0:
                cc = math.copysign(abs(cc) ** exp, cc)
                ss = math.copysign(abs(ss) ** exp, ss)
            verts.append(c + u * (ru * cc) + v * (rv * ss))
    for r in range(n - 1):
        a0 = r * sides
        b0 = (r + 1) * sides
        for k in range(sides):
            k2 = (k + 1) % sides
            faces.append((a0 + k, a0 + k2, b0 + k2, b0 + k))
    if cap_start:
        faces.append(tuple(range(sides - 1, -1, -1)))
    if cap_end:
        b0 = (n - 1) * sides
        faces.append(tuple(range(b0, b0 + sides)))
    return verts, faces


def bevel_box_geo(size, bevel=0.01, segments=1):
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    for v in bm.verts:
        v.co.x *= size[0]
        v.co.y *= size[1]
        v.co.z *= size[2]
    if bevel > 0.0:
        b = min(bevel, min(size) * 0.42)
        bmesh.ops.bevel(bm, geom=list(bm.edges), offset=b, segments=segments,
                        profile=0.5, affect='EDGES', clamp_overlap=True)
    bm.verts.ensure_lookup_table()
    bm.verts.index_update()
    verts = [v.co.copy() for v in bm.verts]
    faces = [[v.index for v in f.verts] for f in bm.faces]
    bm.free()
    return verts, faces


def make_materials(palette):
    """palette: list of (name, hex, roughness, metallic). Flat Principled colours."""
    mats = {}
    for name, hx, rough, metal in palette:
        m = bpy.data.materials.new(name)
        m.use_nodes = True
        bsdf = m.node_tree.nodes.get('Principled BSDF')
        col = hexcol(hx)
        bsdf.inputs['Base Color'].default_value = (col[0], col[1], col[2], 1.0)
        bsdf.inputs['Roughness'].default_value = rough
        bsdf.inputs['Metallic'].default_value = metal
        if 'Specular IOR Level' in bsdf.inputs:
            bsdf.inputs['Specular IOR Level'].default_value = 0.3
        m.diffuse_color = (col[0], col[1], col[2], 1.0)
        mats[name] = m
    return mats


def interp_rings(z, rings):
    """Piecewise-linear (cy, rx, ry) lookup in a ring table [(cx,cy,z,rx,ry)]."""
    if z <= rings[0][2]:
        r = rings[0]
        return r[1], r[3], r[4]
    if z >= rings[-1][2]:
        r = rings[-1]
        return r[1], r[3], r[4]
    for i in range(len(rings) - 1):
        z0, z1 = rings[i][2], rings[i + 1][2]
        if z0 <= z <= z1:
            t = (z - z0) / (z1 - z0) if z1 > z0 else 0.0
            cy = rings[i][1] * (1 - t) + rings[i + 1][1] * t
            rx = rings[i][3] * (1 - t) + rings[i + 1][3] * t
            ry = rings[i][4] * (1 - t) + rings[i + 1][4] * t
            return cy, rx, ry
    r = rings[-1]
    return r[1], r[3], r[4]


def superellipse_y(x, cy, rx, ry, exp, front=True):
    """Y coordinate on a superellipse ring (param exp = 0.82 etc.) at given x."""
    ca = min(1.0, (abs(x) / max(rx, 1e-6)) ** (1.0 / exp))
    sa = math.sqrt(max(0.0, 1.0 - ca * ca))
    oy = ry * (sa ** exp)
    return cy - oy if front else cy + oy
