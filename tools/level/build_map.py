#!/usr/bin/env python3
"""For Run level generator: writes assets/map.json, a top-down preview and validation report.
Pure Python 3 (stdlib + Pillow), no Blender required.
"""
import json
import math
import os
import sys
from collections import deque

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
OUT_MAP = os.path.join(ROOT, 'assets', 'map.json')
OUT_PREVIEW = os.path.join(ROOT, 'docs', 'previews', 'map_topdown.png')

PALETTE = {
    'ground': '#292b28',
    'perimeter': '#393e3f',
    'wall_apt': '#565852',
    'wall_clinic': '#5a625d',
    'wall_wh': '#4e514b',
    'fence': '#3f4747',
    'concrete': '#6b6d68',
    'rust': '#5b3a34',
    'car2': '#4b4f4b',
    'crate': '#7b6847',
    'crate2': '#66563a',
    'tarp': '#3d5a4f',
    'container': '#41555a',
    'booth': '#555b55',
    'sand': '#7a6d55',
    'bus': '#6a5a3f',
    'blue_metal': '#46555c',
    'window': '#1d282d',
    'window2': '#263740',
    'roof': '#3e4444',
    'tyre': '#17191a',
    'road': '#b7a35c',
    'puddle': '#24333c',
    'sign': '#8f6c3c',
    'clinic_sign': '#466354',
    'white': '#d9d9cf',
    'red': '#8d3f34',
    'debris': '#5c574f',
}

# ---------------------------------------------------------------------------
# Geometry
# ---------------------------------------------------------------------------
boxes = []
_auto = [0]


def _id(prefix):
    _auto[0] += 1
    return '%s_%03d' % (prefix, _auto[0])


def hex_rgb(h):
    h = h.lstrip('#')
    return [int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)]


def add(kind, x, z, sx, sz, h, color, y=0.0, collide=None, vault=False, name=None, note=None):
    if isinstance(color, str):
        color = PALETTE.get(color, color)
    if collide is None:
        collide = kind not in ('detail', 'trim', 'decal', 'puddle')
    b = {
        'id': name or _id(kind),
        'kind': kind,
        'x': round(float(x), 3),
        'z': round(float(z), 3),
        'sx': round(float(sx), 3),
        'sz': round(float(sz), 3),
        'y': round(float(y), 3),
        'h': round(float(h), 3),
        'color': hex_rgb(color) if isinstance(color, str) else color,
        'collide': bool(collide),
    }
    if vault:
        b['vault'] = True
    if note:
        b['note'] = note
    boxes.append(b)
    return b


def wall(x, z, sx, sz, h, color, kind='wall', name=None, note=None):
    return add(kind, x, z, sx, sz, h, color, collide=True, name=name, note=note)


def detail(x, z, sx, sz, y, h, color, kind='detail', name=None):
    return add(kind, x, z, sx, sz, h, color, y=y, collide=False, name=name)


def decal(x, z, sx, sz, color, y=0.012, h=0.02, name=None):
    return add('decal', x, z, sx, sz, h, color, y=y, collide=False, name=name)


def vaultable(x, z, sx, sz, h=0.95, color='concrete', kind='vault', name=None, note=None):
    return add(kind, x, z, sx, sz, h, color, collide=True, vault=True, name=name, note=note)


def crate(x, z, size=1.5, h=1.3, color='crate', rot=None, kind='cover', name=None):
    return add(kind, x, z, size, size, h, color, collide=True, name=name)


def cover(x, z, sx, sz, h, color, kind='cover', name=None):
    return add(kind, x, z, sx, sz, h, color, collide=True, name=name)


def window_on_z(x, z_face, side, width=1.3, y=2.8, h=1.25, color='window'):
    # side=+1: outer face on +Z side of wall; -1: outer face on -Z side
    z = z_face + side * 0.06
    return detail(x, z, width, 0.12, y, h, color, kind='trim')


def window_on_x(x_face, z, side, depth=1.3, y=2.8, h=1.25, color='window'):
    x = x_face + side * 0.06
    return detail(x, z, 0.12, depth, y, h, color, kind='trim')


def car(cx, cz, length, width, body_color='rust', horizontal=True, name=None):
    """Wrecked car made of body (cover) + cabin detail + 4 tyre details."""
    if horizontal:
        add('cover', cx, cz, length, width, 1.25, body_color, name=name)
        detail(cx + 0.25, cz, length * 0.52, width * 0.86, 1.25, 0.52, 'window2')
        for dx in (-length * 0.31, length * 0.31):
            for dz in (-width * 0.52, width * 0.52):
                detail(cx + dx, cz + dz, 0.62, 0.22, 0.12, 0.55, 'tyre')
    else:
        add('cover', cx, cz, width, length, 1.25, body_color, name=name)
        detail(cx, cz + 0.25, width * 0.86, length * 0.52, 1.25, 0.52, 'window2')
        for dz in (-length * 0.31, length * 0.31):
            for dx in (-width * 0.52, width * 0.52):
                detail(cx + dx, cz + dz, 0.22, 0.62, 0.12, 0.55, 'tyre')


# ---------------------------------------------------------------------------
# Perimeter: walls 1m thick centered at +-34.5 -> inner face +-34.0
# ---------------------------------------------------------------------------
wall(0, -34.5, 70, 1, 3.8, 'perimeter', name='perimeter_n')
wall(0, 34.5, 70, 1, 3.8, 'perimeter', name='perimeter_s')
wall(-34.5, 0, 1, 70, 3.8, 'perimeter', name='perimeter_w')
wall(34.5, 0, 1, 70, 3.8, 'perimeter', name='perimeter_e')

# ---------------------------------------------------------------------------
# SW spawn safe pocket around (-29, 29)
# ---------------------------------------------------------------------------
car(-25.5, 26.8, 4.2, 1.9, 'rust', True, name='wreck_spawn')
vaultable(-24.2, 22.8, 4.2, 0.65, 0.95, 'concrete', name='vault_spawn')
add('container', -21.2, 30.2, 5.0, 2.4, 2.6, 'container', name='container_spawn')
crate(-31.6, 25.6, 1.4, 1.3, 'crate2', name='crate_spawn_a')
crate(-30.2, 25.2, 1.0, 1.0, 'crate', name='crate_spawn_b')
cover(-31.9, 31.4, 2.3, 2.2, 2.5, 'booth', name='kiosk_spawn')
detail(-31.9, 31.4, 2.8, 2.7, 2.5, 0.16, 'roof')
detail(-31.9, 30.26, 1.2, 0.12, 1.15, 1.0, 'window2')
# small cover near kiosk on its east side
cover(-29.4, 32.0, 1.4, 1.4, 1.15, 'crate', name='crate_kiosk')

# ---------------------------------------------------------------------------
# WEST: fence separating SW pocket from the rest; gaps at z 19..22 and 27..29.5
# ---------------------------------------------------------------------------
wall(-10.0, 17.0, 0.8, 4.0, 2.3, 'fence', kind='fence', name='fence_sw_1')
wall(-10.0, 24.5, 0.8, 5.0, 2.3, 'fence', kind='fence', name='fence_sw_2')
wall(-10.0, 31.75, 0.8, 4.5, 2.3, 'fence', kind='fence', name='fence_sw_3')
# posts as visual trims at fence segment ends
for z in (15.0, 19.0, 22.0, 27.0, 29.5, 34.0):
    detail(-10.0, z, 0.28, 0.28, 0, 2.55, 'blue_metal')

# ---------------------------------------------------------------------------
# NORTH-WEST: ruined apartment block A, x[-28,-13], z[-30,-15]
# ---------------------------------------------------------------------------
AW = 'wall_apt'
wall(-25.5, -30, 5.0, 1.0, 6.2, AW, name='apt_n_1')
wall(-15.5, -30, 5.0, 1.0, 6.2, AW, name='apt_n_2')
wall(-26.0, -15, 4.0, 1.0, 6.2, AW, name='apt_s_1')
wall(-15.0, -15, 4.0, 1.0, 6.2, AW, name='apt_s_2')
wall(-28, -27.5, 1.0, 5.0, 6.2, AW, name='apt_w_1')
wall(-28, -17.5, 1.0, 5.0, 6.2, AW, name='apt_w_2')
wall(-13, -27.5, 1.0, 5.0, 6.2, AW, name='apt_e_1')
wall(-13, -17.5, 1.0, 5.0, 6.2, AW, name='apt_e_2')
# interior broken partitions, gaps kept wide
wall(-25.0, -22, 6.0, 0.7, 3.2, AW, kind='wall', name='apt_in_1')
wall(-15.5, -22, 4.0, 0.7, 3.2, AW, kind='wall', name='apt_in_2')
wall(-20.5, -26.5, 0.7, 3.0, 3.2, AW, kind='wall', name='apt_in_3')
detail(-20.5, -28.0, 1.0, 0.7, 0, 3.2, AW)
# facade windows (outer faces)
for x in (-27.3, -24.9, -16.0, -14.3):
    window_on_z(x, -14.5, +1, width=1.25, y=3.8, h=1.55, color='window')
for x in (-26.0, -23.6, -17.2, -14.8):
    window_on_z(x, -30.5, -1, width=1.15, y=3.8, h=1.45, color='window')
for z in (-28.2, -25.8, -18.2, -16.4):
    window_on_x(-12.5, z, +1, depth=1.15, y=3.9, h=1.45, color='window')
for z in (-28.0, -18.4, -16.2):
    window_on_x(-28.5, z, -1, depth=1.2, y=4.0, h=1.4, color='window')
# faded red awning / cloth over the main south gap edge
detail(-20.5, -14.25, 5.4, 0.6, 3.4, 0.14, 'red')
detail(-20.5, -14.82, 5.0, 0.12, 3.55, 1.1, 'red')
# rubble / cover inside and near entrance
crate(-25.8, -18.0, 1.5, 1.2, 'debris', name='apt_rubble_1')
crate(-14.7, -23.5, 1.25, 1.15, 'debris', name='apt_rubble_2')
# roof beam detail
detail(-20.5, -22.5, 12.0, 0.25, 5.6, 0.22, 'roof')

# ---------------------------------------------------------------------------
# NORTH-EAST: quarantine clinic, x[13,27], z[-28,-16]
# ---------------------------------------------------------------------------
CW = 'wall_clinic'
wall(15.0, -28, 4.0, 1.0, 4.6, CW, name='clinic_n_1')
wall(25.0, -28, 4.0, 1.0, 4.6, CW, name='clinic_n_2')
wall(15.5, -16, 5.0, 1.0, 4.6, CW, name='clinic_s_1')
wall(24.5, -16, 5.0, 1.0, 4.6, CW, name='clinic_s_2')
wall(13, -26, 1.0, 4.0, 4.6, CW, name='clinic_w_1')
wall(13, -17.5, 1.0, 3.0, 4.6, CW, name='clinic_w_2')
wall(27, -25.5, 1.0, 5.0, 4.6, CW, name='clinic_e_1')
wall(27, -17.5, 1.0, 3.0, 4.6, CW, name='clinic_e_2')
# half partitions: room top-left and room top-right open towards the center
wall(15.5, -22, 5.0, 0.7, 3.0, CW, name='clinic_in_1')
wall(24.5, -22, 5.0, 0.7, 3.0, CW, name='clinic_in_2')
# glass / window facade details
for x in (14.6, 16.2):
    window_on_z(x, -16.5, +1, width=1.1, y=2.7, h=1.35, color='window2')
for x in (23.8, 25.4):
    window_on_z(x, -16.5, +1, width=1.1, y=2.7, h=1.35, color='window2')
for x in (14.4, 25.5):
    window_on_z(x, -28.5, -1, width=1.1, y=2.6, h=1.2, color='window')
for z in (-26.0, -17.2):
    window_on_x(12.5, z, -1, depth=1.0, y=2.6, h=1.25, color='window')
for z in (-26.8, -17.0):
    window_on_x(27.5, z, +1, depth=1.1, y=2.6, h=1.25, color='window')
# green clinic sign + white cross on the south facade
detail(20.0, -15.42, 1.7, 0.12, 2.85, 1.0, 'clinic_sign')
detail(20.0, -15.34, 0.18, 0.08, 3.12, 0.48, 'white')
detail(20.0, -15.34, 0.48, 0.08, 3.27, 0.18, 'white')
detail(20.0, -15.2, 4.0, 0.75, 3.0, 0.1, 'tarp')  # awning over entrance
# interior: counter and bench cover
vaultable(22.5, -24.2, 4.0, 0.8, 1.05, 'blue_metal', kind='cover', name='clinic_counter', note='low counter can be vaulted')
crate(14.9, -19.2, 1.3, 1.15, 'crate', name='clinic_supply')
detail(25.8, -25.9, 0.45, 3.0, 1.6, 1.9, 'blue_metal')  # shelf trim
detail(14.3, -26.2, 0.45, 3.2, 1.6, 1.9, 'blue_metal')  # shelf trim

# ---------------------------------------------------------------------------
# SOUTH-EAST: bus depot / warehouse, x[12,28], z[13,29]
# ---------------------------------------------------------------------------
WW = 'wall_wh'
wall(13.5, 13, 3.0, 1.0, 5.2, WW, name='wh_n_1')
wall(26.0, 13, 4.0, 1.0, 5.2, WW, name='wh_n_2')
detail(19.5, 13, 9.0, 1.0, 4.4, 0.8, WW, kind='trim', name='wh_header_n')
wall(14.5, 29, 5.0, 1.0, 5.2, WW, name='wh_s_1')
wall(25.0, 29, 6.0, 1.0, 5.2, WW, name='wh_s_2')
wall(12, 15.0, 1.0, 4.0, 5.2, WW, name='wh_w_1')
wall(12, 26.0, 1.0, 6.0, 5.2, WW, name='wh_w_2')
wall(28, 15.5, 1.0, 5.0, 5.2, WW, name='wh_e_1')
wall(28, 26.5, 1.0, 5.0, 5.2, WW, name='wh_e_2')
# roof edge trims
for (x, z, sx, sz) in [(13.5, 13, 3.2, 0.3), (26, 13, 4.2, 0.3), (14.5, 29, 5.2, 0.3), (25, 29, 6.2, 0.3),
                       (12, 15, 0.3, 4.2), (12, 26, 0.3, 6.2), (28, 15.5, 0.3, 5.2), (28, 26.5, 0.3, 5.2)]:
    detail(x, z, sx, sz, 5.0, 0.25, 'roof')
detail(19.5, 12.42, 5.5, 0.12, 3.85, 0.75, 'sign')
detail(19.5, 12.42, 0.12, 0.12, 3.95, 0.55, 'white', kind='trim')
# small high windows on south and east solid walls
for x in (13.8, 15.6):
    window_on_z(x, 29.5, +1, width=1.0, y=3.4, h=1.1, color='window')
for z in (14.6, 16.4):
    window_on_x(27.5, z, +1, depth=1.0, y=3.4, h=1.1, color='window')
# interior cover + loot area
add('bus', 24.4, 20.8, 4.6, 2.0, 1.9, 'bus', name='old_bus')
detail(24.4, 20.8, 4.0, 1.7, 1.9, 0.45, 'window2')
for dx in (-1.6, 1.6):
    for dz in (-1.07, 1.07):
        detail(24.4 + dx, 20.8 + dz, 0.6, 0.22, 0.15, 0.6, 'tyre')
crate(16.0, 16.0, 1.8, 1.5, 'tarp', name='wh_tarp_stack')
crate(26.0, 26.8, 2.0, 1.7, 'crate2', name='wh_crate_big')
vaultable(21.0, 17.8, 4.2, 0.7, 0.95, 'concrete', name='vault_wh_in')
cover(15.5, 22.2, 0.7, 3.2, 0.95, 'concrete', name='low_wall_wh_in2')
crate(19.2, 24.2, 1.5, 1.2, 'crate', name='wh_crate_mid')

# ---------------------------------------------------------------------------
# CENTRAL QUARANTINE CHECKPOINT
# ---------------------------------------------------------------------------
cover(-2.0, -2.0, 2.6, 2.6, 2.8, 'booth', name='guard_booth')
detail(-2.0, -2.0, 3.0, 3.0, 2.8, 0.16, 'roof')
detail(-2.0, -0.64, 1.1, 0.1, 1.35, 0.9, 'window2', kind='trim')
detail(-0.64, -2.0, 0.1, 1.1, 1.35, 0.9, 'window2', kind='trim')
# sandbag positions
vaultable(-4.6, -6.5, 4.0, 0.8, 0.92, 'sand', name='sandbags_1', note='low sandbags, vaultable')
vaultable(5.0, 5.5, 0.7, 4.0, 0.95, 'concrete', name='vault_c1')
vaultable(-5.0, 9.0, 5.0, 0.6, 0.95, 'concrete', name='vault_c2')
vaultable(0.0, 12.0, 5.0, 0.65, 0.95, 'concrete', name='vault_c3')
vaultable(8.0, 0.0, 0.65, 4.2, 0.95, 'concrete', name='vault_c4')
vaultable(0.0, -12.3, 4.0, 0.65, 0.95, 'concrete', name='vault_c6')
# fences at north edge of courtyard, with central gap occupied by vault_c6
wall(-5.0, -12.3, 5.0, 0.8, 2.3, 'fence', kind='fence', name='fence_c_n_1')
wall(5.0, -12.3, 5.0, 0.8, 2.3, 'fence', kind='fence', name='fence_c_n_2')
for x in (-8.0, -2.0, 2.0, 8.0):
    detail(x, -12.3, 0.28, 0.28, 0, 2.55, 'blue_metal')
# west fence x=-10 between z -12..12 with gaps -7..-4, 2..4.5, 9..12
wall(-10.0, -9.5, 0.8, 5.0, 2.4, 'fence', kind='fence', name='fence_c_w_1')
wall(-10.0, -1.0, 0.8, 6.0, 2.4, 'fence', kind='fence', name='fence_c_w_2')
wall(-10.0, 6.75, 0.8, 4.5, 2.4, 'fence', kind='fence', name='fence_c_w_3')
for z in (-12.0, -7.0, -4.0, 2.0, 4.5, 9.0):
    detail(-10.0, z, 0.28, 0.28, 0, 2.65, 'blue_metal')
# central cover objects
crate(2.6, 1.5, 1.6, 1.4, 'crate', name='cover_c_crates_1')
crate(3.9, 2.7, 1.15, 1.05, 'crate2', name='cover_c_crates_2')
crate(-6.2, -4.2, 1.5, 1.2, 'crate', name='cover_c_crates_3')
crate(6.9, -3.8, 1.6, 1.25, 'crate2', name='cover_c_crates_4')
car(6.0, -8.8, 4.0, 1.8, 'car2', True, name='wreck_center')
# bus stop shelter in the south plaza
detail(-5.0, 16.5, 4.0, 1.8, 2.4, 0.12, 'roof', kind='trim')
for (px, pz) in [(-6.8, 15.7), (-6.8, 17.3), (-3.2, 15.7), (-3.2, 17.3)]:
    detail(px, pz, 0.16, 0.16, 0, 2.4, 'blue_metal')
cover(-5.0, 16.5, 3.2, 0.6, 0.55, 'concrete', name='bus_stop_bench')
vaultable(5.5, 20.0, 4.2, 0.65, 0.95, 'concrete', name='vault_s_1')
car(0.0, 23.0, 4.0, 1.8, 'car2', True, name='wreck_south')
cover(4.2, 27.0, 4.0, 0.6, 0.95, 'concrete', name='low_wall_s_2')
crate(6.9, 33.0, 1.6, 1.25, 'crate', name='cover_s_east')

# ---------------------------------------------------------------------------
# MID-WEST / MID-EAST cover, fences and props
# ---------------------------------------------------------------------------
vaultable(-16.0, -4.0, 4.4, 0.65, 0.95, 'concrete', name='vault_w_1')
cover(-22.0, -9.0, 4.4, 0.65, 0.95, 'concrete', name='low_wall_w_2')
cover(-25.0, 12.0, 0.65, 4.2, 0.95, 'concrete', name='low_wall_w_3')
vaultable(10.0, -16.5, 0.65, 4.0, 0.95, 'concrete', name='vault_e_1')
vaultable(20.0, 3.0, 4.4, 0.6, 0.95, 'concrete', name='vault_e_2')
cover(24.0, 10.0, 3.4, 0.6, 0.95, 'concrete', name='low_wall_e_3')
cover(16.2, 11.0, 3.6, 0.6, 0.95, 'concrete', name='low_wall_e_4')
vaultable(28.0, -5.0, 0.65, 4.0, 0.95, 'concrete', name='vault_e_5')
crate(11.0, -10.2, 1.7, 1.45, 'crate2', name='cover_e_crate_1')
cover(31.2, -12.0, 3.0, 5.4, 2.5, 'container', name='truck_e')
detail(31.2, -9.55, 2.6, 0.1, 1.3, 0.9, 'window2')
crate(30.5, 9.5, 1.6, 1.3, 'crate', name='cover_e_crate_2')
crate(-31.5, -4.0, 1.8, 1.4, 'crate2', name='cover_w_crate_1')
cover(-21.0, 7.5, 4.2, 0.65, 0.95, 'concrete', name='low_wall_w_4')
# low fence behind west alley
wall(-16.5, 3.0, 0.7, 4.0, 2.2, 'fence', kind='fence', name='fence_w_mid')
for z in (1.0, 5.0):
    detail(-16.5, z, 0.26, 0.26, 0, 2.45, 'blue_metal')

# ---------------------------------------------------------------------------
# Details: ground decals (road markings, puddles, debris)
# ---------------------------------------------------------------------------
for z in (15.0, 19.5, 28.5, 32.0):
    decal(0.0, z, 0.16, 2.6, 'road')
for z in (-8.5, -4.0, 0.5, 5.0, 9.5, 19.0, 23.5):
    decal(-30.5, z, 1.6, 0.16, 'road')
for x in (-27.0, -23.0, -19.0, -15.0):
    decal(x, 21.5, 2.0, 0.15, 'road')
for (x, z, sx, sz) in [(3.2, 6.2, 3.2, 1.4), (-7.0, 13.2, 2.2, 1.1), (20.0, -8.0, 3.4, 1.5),
                       (-22.0, 2.0, 2.6, 1.2), (22.0, 31.8, 2.8, 1.0), (-12.0, 27.0, 2.4, 1.2)]:
    add('puddle', x, z, sx, sz, 0.012, 'puddle', y=0.006, collide=False)
# non-colliding paper/debris + a few visual hazard stripes
detail(-8.8, 21.0, 1.4, 0.15, 0.01, 0.03, 'white', kind='decal')
detail(8.0, 10.5, 0.15, 1.8, 0.01, 0.03, 'road', kind='decal')
detail(19.5, 12.3, 5.0, 0.1, 0.01, 0.03, 'road', kind='decal')

# ---------------------------------------------------------------------------
# Vaultable extra check: we marked clinic_counter as kind 'cover' with vault True
# ---------------------------------------------------------------------------

LOOT = [
    {'id': 'loot_01', 'kind': 'bandage', 'x': -25.6, 'z': -25.6, 'amount': 1, 'note': 'NW apartment, north-west room'},
    {'id': 'loot_02', 'kind': 'parts', 'x': -15.6, 'z': -26.8, 'amount': 1, 'note': 'NW apartment, north-east room'},
    {'id': 'loot_03', 'kind': 'food', 'x': -22.0, 'z': -17.0, 'amount': 1, 'note': 'NW apartment, south bay'},
    {'id': 'loot_04', 'kind': 'bandage', 'x': 15.5, 'z': -25.5, 'amount': 1, 'note': 'Clinic, west room'},
    {'id': 'loot_05', 'kind': 'food', 'x': 23.8, 'z': -19.3, 'amount': 1, 'note': 'Clinic, south-east corner'},
    {'id': 'loot_06', 'kind': 'parts', 'x': 24.6, 'z': -26.6, 'amount': 1, 'note': 'Clinic, north-east room'},
    {'id': 'loot_07', 'kind': 'parts', 'x': 24.0, 'z': 26.8, 'amount': 1, 'note': 'Warehouse, behind crate'},
    {'id': 'loot_08', 'kind': 'food', 'x': 16.2, 'z': 26.6, 'amount': 1, 'note': 'Warehouse, south-west bay'},
    {'id': 'loot_09', 'kind': 'parts', 'x': 19.0, 'z': 15.8, 'amount': 1, 'note': 'Warehouse, north entrance'},
    {'id': 'loot_10', 'kind': 'food', 'x': 3.2, 'z': 18.4, 'amount': 1, 'note': 'South plaza, east of bus stop'},
    {'id': 'loot_11', 'kind': 'bandage', 'x': -12.5, 'z': 12.5, 'amount': 1, 'note': 'West alley near central fence gap'},
    {'id': 'loot_12', 'kind': 'bandage', 'x': -30.5, 'z': 4.5, 'amount': 1, 'note': 'Far west alley'},
]

ENEMIES = [
    {
        'id': 'enemy_01', 'name': 'Scavenger A', 'x': -0.5, 'z': -5.0, 'yaw': 0.0,
        'waypoints': [
            {'x': -0.5, 'z': -5.0, 'wait': 1.5},
            {'x': 2.5, 'z': -9.5, 'wait': 1.0},
            {'x': -6.0, 'z': -9.5, 'wait': 1.5},
            {'x': -8.6, 'z': -5.5, 'wait': 1.0},
            {'x': -8.4, 'z': 1.0, 'wait': 1.0},
            {'x': -5.0, 'z': 4.0, 'wait': 1.2},
            {'x': 1.0, 'z': 5.5, 'wait': 1.2},
            {'x': 1.0, 'z': 0.2, 'wait': 1.0},
            {'x': 5.0, 'z': -2.5, 'wait': 1.0},
            {'x': 3.6, 'z': -6.4, 'wait': 1.0},
        ],
    },
    {
        'id': 'enemy_02', 'name': 'Scavenger B', 'x': 9.5, 'z': 18.5, 'yaw': 0.0,
        'waypoints': [
            {'x': 9.5, 'z': 18.5, 'wait': 1.5},
            {'x': 9.5, 'z': 30.0, 'wait': 1.2},
            {'x': 4.5, 'z': 31.0, 'wait': 1.0},
            {'x': -1.5, 'z': 30.0, 'wait': 1.0},
            {'x': -4.0, 'z': 26.5, 'wait': 1.2},
            {'x': -8.5, 'z': 24.5, 'wait': 1.0},
            {'x': -8.5, 'z': 14.5, 'wait': 1.2},
            {'x': -2.5, 'z': 13.5, 'wait': 1.2},
            {'x': 3.5, 'z': 13.5, 'wait': 1.0},
            {'x': 8.5, 'z': 11.0, 'wait': 1.0},
        ],
    },
]

MAP = {
    'name': 'Quarantine District',
    'version': 1,
    'width': 70.0,
    'depth': 70.0,
    'height': 12.0,
    'spawn': {'x': -29.0, 'z': 29.0, 'yaw': 2.356194},
    'groundColor': hex_rgb(PALETTE['ground']),
    'skyColor': hex_rgb('#1b2430'),
    'fogColor': hex_rgb('#262c33'),
    'fogDensity': 0.011,
    'sunDir': [-0.45, 0.8, 0.35],
    'sunColor': hex_rgb('#ffc98f'),
    'ambient': hex_rgb('#74829a'),
    'boxes': boxes,
    'loot': LOOT,
    'enemies': ENEMIES,
}


# ---------------------------------------------------------------------------
# Validation
# ---------------------------------------------------------------------------
GRID = 0.25
R_PLAYER = 0.40   # 0.35 + margin
R_ENEMY = 0.50    # 0.40 + margin


def half_extents(b):
    return (b['x'] - b['sx'] * 0.5, b['x'] + b['sx'] * 0.5,
            b['z'] - b['sz'] * 0.5, b['z'] + b['sz'] * 0.5)


def in_bounds(x, z):
    # perimeter inner faces at +-34.0
    return -33.95 <= x <= 33.95 and -33.95 <= z <= 33.95


def point_free(x, z, r, ignore=None):
    if not in_bounds(x, z):
        return False
    for b in boxes:
        if not b['collide'] or b is ignore:
            continue
        x0, x1, z0, z1 = half_extents(b)
        if x0 - r < x < x1 + r and z0 - r < z < z1 + r:
            return False
    return True


def segment_free(p, q, r):
    dx = q[0] - p[0]
    dz = q[1] - p[1]
    dist = math.hypot(dx, dz)
    n = max(1, int(math.ceil(dist / 0.08)))
    for i in range(n + 1):
        t = i / n
        if not point_free(p[0] + dx * t, p[1] + dz * t, r):
            return False, (p[0] + dx * t, p[1] + dz * t)
    return True, None


def cell_index(x, z):
    ix = int(round((x + 34.0) / GRID))
    iz = int(round((z + 34.0) / GRID))
    return ix, iz


def cell_pos(ix, iz):
    return -34.0 + ix * GRID, -34.0 + iz * GRID


N = int(round(68.0 / GRID)) + 1


def bfs(start):
    sx, sz = start
    si, sj = cell_index(sx, sz)
    ok = point_free(cell_pos(si, sj)[0], cell_pos(si, sj)[1], R_PLAYER)
    if not ok:
        return set()
    seen = {(si, sj)}
    dq = deque([(si, sj)])
    while dq:
        i, j = dq.popleft()
        for di, dj in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            ni, nj = i + di, j + dj
            if ni < 0 or nj < 0 or ni >= N or nj >= N or (ni, nj) in seen:
                continue
            x, z = cell_pos(ni, nj)
            if point_free(x, z, R_PLAYER):
                seen.add((ni, nj))
                dq.append((ni, nj))
    return seen


def reachable(seen, x, z):
    ix, iz = cell_index(x, z)
    return (ix, iz) in seen


def validate():
    errors = []
    warnings = []
    ids = set()
    for b in boxes:
        if b['id'] in ids:
            errors.append('duplicate box id: ' + b['id'])
        ids.add(b['id'])
        if b['sx'] <= 0 or b['sz'] <= 0 or b['h'] <= 0:
            errors.append('non-positive size on ' + b['id'])
        if b['collide'] and b['kind'] in ('detail', 'trim', 'decal', 'puddle'):
            errors.append('detail marked collide: ' + b['id'])
        if b.get('vault') and not b['collide']:
            errors.append('vault block without collide: ' + b['id'])

    spawn = (MAP['spawn']['x'], MAP['spawn']['z'])
    if not point_free(spawn[0], spawn[1], R_PLAYER):
        errors.append('spawn is not free at %s' % (spawn,))
    seen = bfs(spawn)

    # loot reachability as cell center + small adjustment: check point & neighbors
    for l in MAP['loot']:
        if not l['kind'] in ('bandage', 'food', 'parts'):
            errors.append('bad loot kind: ' + l['id'])
        if not point_free(l['x'], l['z'], 0.30):
            errors.append('loot inside/too close to collider: %s at (%.1f, %.1f)' % (l['id'], l['x'], l['z']))
        if not reachable(seen, l['x'], l['z']):
            errors.append('loot unreachable: %s at (%.1f, %.1f)' % (l['id'], l['x'], l['z']))

    # enemies start / waypoints free for enemy radius, segments clear, reachable
    for e in MAP['enemies']:
        wps = e['waypoints']
        if len(wps) < 4:
            errors.append('enemy %s has <4 waypoints' % e['id'])
        if not point_free(e['x'], e['z'], R_ENEMY):
            errors.append('enemy start blocked: ' + e['id'])
        # start must match first waypoint
        if math.hypot(e['x'] - wps[0]['x'], e['z'] - wps[0]['z']) > 0.01:
            errors.append('enemy %s start != waypoint[0]' % e['id'])
        for k, w in enumerate(wps):
            if not point_free(w['x'], w['z'], R_ENEMY):
                errors.append('enemy %s waypoint %d blocked at (%.1f, %.1f)' % (e['id'], k, w['x'], w['z']))
            if not reachable(seen, w['x'], w['z']):
                errors.append('enemy %s waypoint %d unreachable' % (e['id'], k))
            q = wps[(k + 1) % len(wps)]
            ok, pt = segment_free((w['x'], w['z']), (q['x'], q['z']), R_ENEMY)
            if not ok:
                errors.append('enemy %s patrol segment %d->%d blocked near (%.1f, %.1f)' %
                              (e['id'], k, (k + 1) % len(wps), pt[0], pt[1]))

    # vaultables: both sides free at 0.75m from each long face (vault landing zones)
    vaults = [b for b in boxes if b.get('vault')]
    for v in vaults:
        x0, x1, z0, z1 = half_extents(v)
        if v['sx'] >= v['sz']:
            # crosses along X, approach from -Z and +Z
            landings = [(v['x'], z0 - 0.78), (v['x'], z1 + 0.78)]
        else:
            landings = [(x0 - 0.78, v['z']), (x1 + 0.78, v['z'])]
        for (lx, lz) in landings:
            if not point_free(lx, lz, R_PLAYER):
                errors.append('vault %s landing blocked at (%.2f, %.2f)' % (v['id'], lx, lz))
            if not reachable(seen, lx, lz):
                errors.append('vault %s landing unreachable at (%.2f, %.2f)' % (v['id'], lx, lz))

    if not (8 <= len(vaults) <= 18):
        warnings.append('vault count %d outside 8..14 target' % len(vaults))
    if not (10 <= len(MAP['loot']) <= 14):
        warnings.append('loot count %d outside 10..14 target' % len(MAP['loot']))
    if not (2 <= len(MAP['enemies']) <= 3):
        warnings.append('enemy count %d outside 2..3 target' % len(MAP['enemies']))

    # crude check: no colliding box outside the perimeter inner area
    for b in boxes:
        if not b['collide'] or b['id'].startswith('perimeter'):
            continue
        x0, x1, z0, z1 = half_extents(b)
        if x0 < -34.01 or x1 > 34.01 or z0 < -34.01 or z1 > 34.01:
            errors.append('collider outside playable area: ' + b['id'])

    # sanity: enemies cannot see spawn at start (range 15, half fov 32 deg) - informational
    for e in MAP['enemies']:
        d = math.hypot(e['x'] - spawn[0], e['z'] - spawn[1])
        if d < 17.0:
            warnings.append('enemy %s starts %.1f m from spawn' % (e['id'], d))

    # coverage report on reachable area
    reach_cells = len(seen)
    total = N * N
    print('grid %dx%d, reachable cells %d (%.1f%% of bounding grid)' % (N, N, reach_cells, 100.0 * reach_cells / total))
    print('boxes: %d total, %d colliding, %d vaultable' %
          (len(boxes), sum(1 for b in boxes if b['collide']), len(vaults)))
    print('loot: %d, enemies: %d, waypoints: %d' %
          (len(MAP['loot']), len(MAP['enemies']), sum(len(e['waypoints']) for e in MAP['enemies'])))
    if warnings:
        print('WARNINGS:')
        for w in warnings:
            print('  !', w)
    if errors:
        print('ERRORS:')
        for e in errors:
            print('  x', e)
    else:
        print('VALIDATION OK')
    return errors, seen


# ---------------------------------------------------------------------------
# Preview drawing
# ---------------------------------------------------------------------------
def draw_preview(seen):
    from PIL import Image, ImageDraw, ImageFont
    S = 960
    M = 60
    scale = (S - 2 * M) / 70.0
    img = Image.new('RGB', (S, S), (18, 22, 26))
    d = ImageDraw.Draw(img, 'RGBA')

    def px(x, z):
        return M + (x + 35.0) * scale, M + (z + 35.0) * scale

    # ground
    gx0, gy0 = px(-35, -35)
    gx1, gy1 = px(35, 35)
    d.rectangle([gx0, gy0, gx1, gy1], fill=(38, 41, 37, 255))

    # reachable cells (subtle)
    for (ix, iz) in seen:
        x, z = cell_pos(ix, iz)
        cx, cy = px(x, z)
        d.rectangle([cx - 1, cy - 1, cx + 1, cy + 1], fill=(46, 56, 47, 255))

    # boxes sorted by height so tall things draw last; details drawn first
    def draw_box(b, outline_alpha=110):
        x0, x1, z0, z1 = half_extents(b)
        a, bb = px(x0, z0)
        c, dd = px(x1, z1)
        r, g, bl = b['color']
        # fake offset shadow for height
        off = min(10, b['h'] * 1.6) if b['collide'] else min(4, b['h'] * 1.4)
        if b['collide']:
            d.rectangle([a + off * 0.6, bb + off * 0.6, c + off * 0.6, dd + off * 0.6], fill=(0, 0, 0, 55))
        if b['kind'] == 'decal':
            pass
        else:
            d.rectangle([a, bb, c, dd], fill=(r, g, bl, 255), outline=(10, 12, 12, 150), width=1)
        if b.get('vault'):
            # bright diagonal hatch clipped to the rectangle
            w = c - a
            h = dd - bb
            for off in range(-int(h), int(w), 7):
                t0 = max(0.0, -off)
                t1 = min(w, h - off)
                if t1 > t0:
                    d.line([a + t0, bb + off + t0, a + t1, bb + off + t1], fill=(255, 214, 102, 180), width=1)
            d.rectangle([a, bb, c, dd], outline=(255, 214, 102, 230), width=2)
        elif b['kind'] in ('fence', 'trim', 'detail', 'decal'):
            pass

    for b in boxes:
        if not b['collide'] and b['kind'] != 'decal':
            draw_box(b)
    for b in sorted([b for b in boxes if b['collide']], key=lambda q: q['h']):
        draw_box(b)

    # loot
    colors = {'bandage': (232, 92, 92), 'food': (232, 194, 92), 'parts': (116, 180, 240)}
    for l in MAP['loot']:
        cx, cy = px(l['x'], l['z'])
        c = colors[l['kind']]
        d.ellipse([cx - 6, cy - 6, cx + 6, cy + 6], fill=c + (255,), outline=(15, 15, 15, 255), width=2)
        d.text((cx + 8, cy - 14), l['id'].replace('loot_', 'L'), fill=(235, 235, 230, 255))

    # enemies + patrol
    for e in MAP['enemies']:
        pts = [px(w['x'], w['z']) for w in e['waypoints']]
        d.line(pts + [pts[0]], fill=(255, 110, 80, 170), width=2)
        for i, (cx, cy) in enumerate(pts):
            d.ellipse([cx - 5, cy - 5, cx + 5, cy + 5], fill=(255, 110, 80, 255), outline=(20, 10, 10, 255), width=2)
            d.text((cx + 7, cy + 2), str(i), fill=(255, 190, 170, 235))
        cx, cy = px(e['x'], e['z'])
        d.ellipse([cx - 10, cy - 10, cx + 10, cy + 10], fill=(210, 55, 45, 255), outline=(255, 220, 200, 255), width=2)
        d.text((cx + 12, cy - 20), e['id'].replace('enemy_', 'E'), fill=(255, 225, 215, 255))

    # spawn
    sx, sy = px(MAP['spawn']['x'], MAP['spawn']['z'])
    d.ellipse([sx - 7, sy - 7, sx + 7, sy + 7], fill=(80, 230, 150, 255), outline=(10, 30, 20, 255), width=2)
    d.text((sx + 10, sy - 8), 'SPAWN', fill=(180, 255, 215, 255))

    # legend / title
    d.text((M, 18), 'For Run - Quarantine District 70x70m (blue=reachable, yellow hatch=vaultable, red=E, circles=L)', fill=(225, 230, 225, 255))
    d.text((M, S - 34), 'L: R=bandage  Y=food  B=parts   |   E: 2 scavengers, numbered patrol waypoints', fill=(190, 198, 190, 255))
    img.save(OUT_PREVIEW, 'PNG')
    print('preview written:', OUT_PREVIEW)


def main():
    errors, seen = validate()
    if errors:
        print('not writing map.json because validation failed')
        # still write a preview for debugging orientation
        draw_preview(seen)
        return 1
    os.makedirs(os.path.dirname(OUT_MAP), exist_ok=True)
    with open(OUT_MAP, 'w', encoding='utf-8') as f:
        json.dump(MAP, f, indent=2)
    print('written:', OUT_MAP)
    draw_preview(seen)
    return 0


if __name__ == '__main__':
    sys.exit(main())
