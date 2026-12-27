package com.forrun.game.logic;

import com.forrun.game.render.map.MapData;

import java.util.List;

/**
 * Collision / visibility queries against {@link MapData} colliders. Pure Java.
 * Colliders are axis-aligned boxes; the player/enemy are vertical circles in the XZ plane.
 */
public final class MapQuery {
    private MapQuery() {}

    /** Minimum collider base height that still blocks a walking character. */
    public static final float BLOCK_MIN_Y = 0.3f;
    /** Maximum collider base height that still blocks a walking character. */
    public static final float BLOCK_MAX_Y = 1.7f;

    /** True when the circle (px,pz,r) overlaps a collider that blocks characters (feet 0..~1.7). */
    public static boolean collides(MapData map, float px, float pz, float r) {
        List<MapData.Box> cols = map.colliders;
        for (int i = 0; i < cols.size(); i++) {
            MapData.Box b = cols.get(i);
            if (b.y > BLOCK_MAX_Y || b.y + b.h < BLOCK_MIN_Y) continue;
            if (circleOverlapsBox(px, pz, r, b.minX(), b.maxX(), b.minZ(), b.maxZ())) return true;
        }
        return false;
    }

    /** Circle vs box footprint overlap test. */
    public static boolean circleOverlapsBox(float px, float pz, float r,
                                             float minX, float maxX, float minZ, float maxZ) {
        float cx = px < minX ? minX : (px > maxX ? maxX : px);
        float cz = pz < minZ ? minZ : (pz > maxZ ? maxZ : pz);
        float dx = px - cx, dz = pz - cz;
        return dx * dx + dz * dz < r * r;
    }

    /** True when (px,pz) is collision-free and inside the playable bounds for radius r. */
    public static boolean isFree(MapData map, float px, float pz, float r) {
        float hw = map.width * 0.5f - r;
        float hd = map.depth * 0.5f - r;
        if (px < -hw || px > hw || pz < -hd || pz > hd) return false;
        return !collides(map, px, pz, r);
    }

    /**
     * 3D line-of-sight test: true if the segment (x0,y0,z0)-(x1,y1,z1) hits any collider.
     * Uses the slab method per AABB. A segment starting/ending inside a box counts as blocked.
     */
    public static boolean segmentBlocked(MapData map, float x0, float y0, float z0,
                                         float x1, float y1, float z1) {
        float dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        List<MapData.Box> cols = map.colliders;
        for (int i = 0; i < cols.size(); i++) {
            MapData.Box b = cols.get(i);
            if (b.h <= 0f) continue;
            if (segmentHitsBox(x0, y0, z0, dx, dy, dz, b.minX(), b.maxX(), b.y, b.y + b.h, b.minZ(), b.maxZ())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 2D conservative free-segment test for navigation smoothing: true when the segment
     * intersects any collider footprint expanded by {@code r}.
     */
    public static boolean segmentBlocked2D(MapData map, float x0, float z0, float x1, float z1, float r) {
        float dx = x1 - x0, dz = z1 - z0;
        List<MapData.Box> cols = map.colliders;
        for (int i = 0; i < cols.size(); i++) {
            MapData.Box b = cols.get(i);
            if (b.y > BLOCK_MAX_Y || b.y + b.h < BLOCK_MIN_Y) continue;
            if (segmentHitsBox(x0, 0f, z0, dx, 0f, dz,
                    b.minX() - r, b.maxX() + r, -1e4f, 1e4f, b.minZ() - r, b.maxZ() + r)) {
                return true;
            }
        }
        return false;
    }

    /** Slab test of p + t*d, t in [0,1], against an axis-aligned box. */
    public static boolean segmentHitsBox(float px, float py, float pz, float dx, float dy, float dz,
                                         float minX, float maxX, float minY, float maxY,
                                         float minZ, float maxZ) {
        float tmin = 0f, tmax = 1f;
        // X
        if (Math.abs(dx) < 1e-9f) {
            if (px < minX || px > maxX) return false;
        } else {
            float t1 = (minX - px) / dx, t2 = (maxX - px) / dx;
            if (t1 > t2) { float t = t1; t1 = t2; t2 = t; }
            if (t1 > tmin) tmin = t1;
            if (t2 < tmax) tmax = t2;
            if (tmin > tmax) return false;
        }
        // Y
        if (Math.abs(dy) < 1e-9f) {
            if (py < minY || py > maxY) return false;
        } else {
            float t1 = (minY - py) / dy, t2 = (maxY - py) / dy;
            if (t1 > t2) { float t = t1; t1 = t2; t2 = t; }
            if (t1 > tmin) tmin = t1;
            if (t2 < tmax) tmax = t2;
            if (tmin > tmax) return false;
        }
        // Z
        if (Math.abs(dz) < 1e-9f) {
            if (pz < minZ || pz > maxZ) return false;
        } else {
            float t1 = (minZ - pz) / dz, t2 = (maxZ - pz) / dz;
            if (t1 > t2) { float t = t1; t1 = t2; t2 = t; }
            if (t1 > tmin) tmin = t1;
            if (t2 < tmax) tmax = t2;
            if (tmin > tmax) return false;
        }
        return true;
    }

    /** Distance from a point to a box footprint (0 when inside). */
    public static float distanceToBox(float px, float pz, MapData.Box b) {
        float dx = Math.max(0f, Math.max(b.minX() - px, px - b.maxX()));
        float dz = Math.max(0f, Math.max(b.minZ() - pz, pz - b.maxZ()));
        return (float) Math.sqrt(dx * dx + dz * dz);
    }
}
