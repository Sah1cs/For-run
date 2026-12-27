package com.forrun.game.render;

import com.forrun.game.render.map.MapData;
import com.forrun.game.render.math.Mat4;

import java.util.List;

/**
 * Third-person orbit camera behind the player.
 * yaw=0 / pitch=0 looks along +Z; negative pitch raises the camera above the target.
 * The boom shortens when a map collider blocks the line from the target to the camera
 * and smoothly grows back when it is clear. Pure Java (no android imports).
 */
public final class ThirdPersonCamera {
    public static final float DEFAULT_DISTANCE = 4.2f;
    public static final float TARGET_HEIGHT = 1.4f;
    public static final float MIN_DISTANCE = 0.55f;
    public static final float MIN_CAMERA_HEIGHT = 0.28f;
    public static final float COLLISION_PAD = 0.25f;
    public static final float NEAR = 0.08f;
    public static final float FAR = 170f;
    public static final float FOV_Y = (float) Math.toRadians(58.0);

    private static final float[] UP = {0f, 1f, 0f};

    public final float[] pos = {0f, 2f, -4f};
    public final float[] target = {0f, TARGET_HEIGHT, 0f};
    public final float[] forward = {0f, 0f, 1f};
    public final float[] viewProj = Mat4.identity();

    private final float[] proj = Mat4.identity();
    private final float[] view = Mat4.identity();
    private float aspect = 16f / 9f;
    private float curDist = DEFAULT_DISTANCE;
    private boolean snap = true;

    public void setViewport(int width, int height) {
        if (width > 0 && height > 0) {
            aspect = width / (float) height;
        }
    }

    /** Forces the next update to jump to the desired position/distance without smoothing. */
    public void reset() {
        snap = true;
        curDist = DEFAULT_DISTANCE;
    }

    public float getDistance() {
        return curDist;
    }

    public void update(float px, float py, float pz, float yaw, float pitch, float dt,
                       List<MapData.Box> colliders) {
        float cosP = (float) Math.cos(pitch);
        float fx = (float) Math.sin(yaw) * cosP;
        float fy = (float) Math.sin(pitch);
        float fz = (float) Math.cos(yaw) * cosP;
        forward[0] = fx; forward[1] = fy; forward[2] = fz;

        // look-at target (follows the player with a little smoothing)
        float tx = px, ty = py + TARGET_HEIGHT, tz = pz;
        if (snap) {
            target[0] = tx; target[1] = ty; target[2] = tz;
        } else {
            float k = 1f - (float) Math.exp(-14f * dt);
            target[0] += (tx - target[0]) * k;
            target[1] += (ty - target[1]) * k;
            target[2] += (tz - target[2]) * k;
        }

        // boom collision: cast from target toward the ideal camera position
        float bdx = -fx, bdy = -fy, bdz = -fz;
        float maxT = DEFAULT_DISTANCE;
        if (colliders != null) {
            for (int i = 0; i < colliders.size(); i++) {
                float t = rayBox(target[0], target[1], target[2], bdx, bdy, bdz, colliders.get(i), COLLISION_PAD);
                if (t >= 0f && t < maxT) maxT = t;
            }
        }
        // keep a small end-pad before the blocking surface, but only when a collider actually
        // shortened the boom (otherwise the unobstructed camera sits exactly at DEFAULT_DISTANCE)
        float allowed = maxT < DEFAULT_DISTANCE ? Math.max(MIN_DISTANCE, maxT - 0.10f) : DEFAULT_DISTANCE;
        if (snap) {
            curDist = allowed;
            snap = false;
        } else if (allowed < curDist) {
            curDist = allowed; // pull in immediately so the camera never clips into geometry
        } else {
            float k = 1f - (float) Math.exp(-5f * dt);
            curDist += (allowed - curDist) * k;
        }

        pos[0] = target[0] + bdx * curDist;
        pos[1] = target[1] + bdy * curDist;
        pos[2] = target[2] + bdz * curDist;
        if (pos[1] < MIN_CAMERA_HEIGHT) pos[1] = MIN_CAMERA_HEIGHT;

        Mat4.perspective(proj, FOV_Y, aspect, NEAR, FAR);
        Mat4.lookAt(view, pos, target, UP);
        Mat4.multiply(viewProj, proj, view);
    }

    /**
     * Ray vs padded AABB. Ray origin is the camera target; direction must be normalized.
     * Returns the entry distance along the ray in [0, DEFAULT_DISTANCE], or -1 when missed.
     */
    static float rayBox(float ox, float oy, float oz, float dx, float dy, float dz,
                        MapData.Box b, float pad) {
        float tmin = 0f;
        float tmax = DEFAULT_DISTANCE;

        float minX = b.minX() - pad, maxX = b.maxX() + pad;
        float minY = b.y - pad, maxY = b.y + b.h + pad;
        float minZ = b.minZ() - pad, maxZ = b.maxZ() + pad;

        // X slab
        if (Math.abs(dx) < 1e-7f) {
            if (ox < minX || ox > maxX) return -1f;
        } else {
            float inv = 1f / dx;
            float t1 = (minX - ox) * inv, t2 = (maxX - ox) * inv;
            if (t1 > t2) { float tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tmin) tmin = t1;
            if (t2 < tmax) tmax = t2;
            if (tmin > tmax) return -1f;
        }
        // Y slab
        if (Math.abs(dy) < 1e-7f) {
            if (oy < minY || oy > maxY) return -1f;
        } else {
            float inv = 1f / dy;
            float t1 = (minY - oy) * inv, t2 = (maxY - oy) * inv;
            if (t1 > t2) { float tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tmin) tmin = t1;
            if (t2 < tmax) tmax = t2;
            if (tmin > tmax) return -1f;
        }
        // Z slab
        if (Math.abs(dz) < 1e-7f) {
            if (oz < minZ || oz > maxZ) return -1f;
        } else {
            float inv = 1f / dz;
            float t1 = (minZ - oz) * inv, t2 = (maxZ - oz) * inv;
            if (t1 > t2) { float tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tmin) tmin = t1;
            if (t2 < tmax) tmax = t2;
            if (tmin > tmax) return -1f;
        }
        return tmin;
    }
}
