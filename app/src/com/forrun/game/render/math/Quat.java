package com.forrun.game.render.math;

/** Quaternion helpers. Quaternions are float[4] = {x, y, z, w}. */
public final class Quat {
    private Quat() {}

    public static void setIdentity(float[] q) {
        q[0] = 0f; q[1] = 0f; q[2] = 0f; q[3] = 1f;
    }

    public static void normalize(float[] q) {
        normalize(q, 0);
    }

    public static void normalize(float[] q, int off) {
        float x = q[off], y = q[off + 1], z = q[off + 2], w = q[off + 3];
        float l = (float) Math.sqrt(x * x + y * y + z * z + w * w);
        if (l > 1e-8f) {
            float inv = 1f / l;
            q[off] = x * inv; q[off + 1] = y * inv; q[off + 2] = z * inv; q[off + 3] = w * inv;
        } else {
            q[off] = 0f; q[off + 1] = 0f; q[off + 2] = 0f; q[off + 3] = 1f;
        }
    }

    /** out = axis-angle rotation. axis must be normalized. */
    public static void fromAxisAngle(float[] out, float ax, float ay, float az, float angle) {
        float h = angle * 0.5f;
        float s = (float) Math.sin(h);
        out[0] = ax * s;
        out[1] = ay * s;
        out[2] = az * s;
        out[3] = (float) Math.cos(h);
    }

    /** out = a * b. out must not alias a or b. */
    public static void multiply(float[] out, float[] a, float[] b) {
        float ax = a[0], ay = a[1], az = a[2], aw = a[3];
        float bx = b[0], by = b[1], bz = b[2], bw = b[3];
        out[0] = aw * bx + ax * bw + ay * bz - az * by;
        out[1] = aw * by - ax * bz + ay * bw + az * bx;
        out[2] = aw * bz + ax * by - ay * bx + az * bw;
        out[3] = aw * bw - ax * bx - ay * by - az * bz;
    }

    /** Spherical interpolation along the shortest arc. out may alias a and/or b. */
    public static void slerp(float[] out, float[] a, float[] b, float t) {
        float ax = a[0], ay = a[1], az = a[2], aw = a[3];
        float bx = b[0], by = b[1], bz = b[2], bw = b[3];
        float dot = ax * bx + ay * by + az * bz + aw * bw;
        if (dot < 0f) {
            dot = -dot;
            bx = -bx; by = -by; bz = -bz; bw = -bw;
        }
        float rx, ry, rz, rw;
        if (dot > 0.9995f) {
            rx = ax + (bx - ax) * t;
            ry = ay + (by - ay) * t;
            rz = az + (bz - az) * t;
            rw = aw + (bw - aw) * t;
        } else {
            if (dot > 1f) dot = 1f;
            float theta = (float) Math.acos(dot);
            float sinTheta = (float) Math.sin(theta);
            float w0 = (float) Math.sin((1f - t) * theta) / sinTheta;
            float w1 = (float) Math.sin(t * theta) / sinTheta;
            rx = ax * w0 + bx * w1;
            ry = ay * w0 + by * w1;
            rz = az * w0 + bz * w1;
            rw = aw * w0 + bw * w1;
        }
        float l = (float) Math.sqrt(rx * rx + ry * ry + rz * rz + rw * rw);
        if (l > 1e-8f) {
            float inv = 1f / l;
            rx *= inv; ry *= inv; rz *= inv; rw *= inv;
        } else {
            rx = 0; ry = 0; rz = 0; rw = 1;
        }
        out[0] = rx; out[1] = ry; out[2] = rz; out[3] = rw;
    }
}
