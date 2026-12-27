package com.forrun.game.render.math;

/**
 * Column-major 4x4 matrix helpers (OpenGL convention). Pure Java, no android imports.
 * All functions writing to an "out" array require out != inputs unless noted.
 */
public final class Mat4 {
    private Mat4() {}

    public static float[] identity() {
        float[] m = new float[16];
        m[0] = m[5] = m[10] = m[15] = 1f;
        return m;
    }

    public static void setIdentity(float[] m) {
        for (int i = 0; i < 16; i++) m[i] = 0f;
        m[0] = m[5] = m[10] = m[15] = 1f;
    }

    /** out = a * b (apply b first, then a). out must not alias a or b. */
    public static void multiply(float[] out, float[] a, float[] b) {
        float a00 = a[0], a01 = a[1], a02 = a[2], a03 = a[3];
        float a10 = a[4], a11 = a[5], a12 = a[6], a13 = a[7];
        float a20 = a[8], a21 = a[9], a22 = a[10], a23 = a[11];
        float a30 = a[12], a31 = a[13], a32 = a[14], a33 = a[15];
        for (int c = 0; c < 4; c++) {
            float b0 = b[c * 4], b1 = b[c * 4 + 1], b2 = b[c * 4 + 2], b3 = b[c * 4 + 3];
            out[c * 4] = a00 * b0 + a10 * b1 + a20 * b2 + a30 * b3;
            out[c * 4 + 1] = a01 * b0 + a11 * b1 + a21 * b2 + a31 * b3;
            out[c * 4 + 2] = a02 * b0 + a12 * b1 + a22 * b2 + a32 * b3;
            out[c * 4 + 3] = a03 * b0 + a13 * b1 + a23 * b2 + a33 * b3;
        }
    }

    /** out = translation(tx,ty,tz) * rotationQuat(q) * scale(s). q[4] xyzw starting at qo, s[3] at so. */
    public static void composeTRS(float[] out, float tx, float ty, float tz,
                                  float[] q, int qo, float[] s, int so) {
        float x = q[qo], y = q[qo + 1], z = q[qo + 2], w = q[qo + 3];
        float len = (float) Math.sqrt(x * x + y * y + z * z + w * w);
        if (len > 1e-8f) {
            float inv = 1f / len;
            x *= inv; y *= inv; z *= inv; w *= inv;
        } else {
            x = 0; y = 0; z = 0; w = 1;
        }
        float xx = x * x, yy = y * y, zz = z * z;
        float xy = x * y, xz = x * z, yz = y * z;
        float wx = w * x, wy = w * y, wz = w * z;
        float sx = s[so], sy = s[so + 1], sz = s[so + 2];
        out[0] = (1f - 2f * (yy + zz)) * sx;
        out[1] = (2f * (xy + wz)) * sx;
        out[2] = (2f * (xz - wy)) * sx;
        out[3] = 0f;
        out[4] = (2f * (xy - wz)) * sy;
        out[5] = (1f - 2f * (xx + zz)) * sy;
        out[6] = (2f * (yz + wx)) * sy;
        out[7] = 0f;
        out[8] = (2f * (xz + wy)) * sz;
        out[9] = (2f * (yz - wx)) * sz;
        out[10] = (1f - 2f * (xx + yy)) * sz;
        out[11] = 0f;
        out[12] = tx;
        out[13] = ty;
        out[14] = tz;
        out[15] = 1f;
    }

    /** out = translation(x,y,z) * rotationY(yaw). Positive yaw turns +Z toward +X. */
    public static void composeTranslationYaw(float[] out, float x, float y, float z, float yaw) {
        float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
        setIdentity(out);
        out[0] = c;
        out[2] = -s;
        out[8] = s;
        out[10] = c;
        out[12] = x;
        out[13] = y;
        out[14] = z;
    }

    /** Sets out to the rotation-only matrix of a quaternion (xyzw). */
    public static void fromQuat(float[] out, float x, float y, float z, float w) {
        float len = (float) Math.sqrt(x * x + y * y + z * z + w * w);
        if (len > 1e-8f) {
            float inv = 1f / len;
            x *= inv; y *= inv; z *= inv; w *= inv;
        } else {
            x = 0; y = 0; z = 0; w = 1;
        }
        float xx = x * x, yy = y * y, zz = z * z;
        float xy = x * y, xz = x * z, yz = y * z;
        float wx = w * x, wy = w * y, wz = w * z;
        out[0] = 1f - 2f * (yy + zz);
        out[1] = 2f * (xy + wz);
        out[2] = 2f * (xz - wy);
        out[3] = 0f;
        out[4] = 2f * (xy - wz);
        out[5] = 1f - 2f * (xx + zz);
        out[6] = 2f * (yz + wx);
        out[7] = 0f;
        out[8] = 2f * (xz + wy);
        out[9] = 2f * (yz - wx);
        out[10] = 1f - 2f * (xx + yy);
        out[11] = 0f;
        out[12] = 0f;
        out[13] = 0f;
        out[14] = 0f;
        out[15] = 1f;
    }

    public static void perspective(float[] out, float fovYRad, float aspect, float near, float far) {
        float f = 1f / (float) Math.tan(fovYRad * 0.5f);
        for (int i = 0; i < 16; i++) out[i] = 0f;
        out[0] = f / aspect;
        out[5] = f;
        out[10] = (far + near) / (near - far);
        out[11] = -1f;
        out[14] = (2f * far * near) / (near - far);
    }

    /** Standard orthographic projection (maps near to z=-1 and far to z=+1 in NDC). */
    public static void ortho(float[] out, float left, float right, float bottom, float top,
                             float near, float far) {
        setIdentity(out);
        out[0] = 2f / (right - left);
        out[5] = 2f / (top - bottom);
        out[10] = -2f / (far - near);
        out[12] = -(right + left) / (right - left);
        out[13] = -(top + bottom) / (top - bottom);
        out[14] = -(far + near) / (far - near);
    }

    public static void lookAt(float[] out, float[] eye, float[] target, float[] up) {
        float fx = target[0] - eye[0], fy = target[1] - eye[1], fz = target[2] - eye[2];
        float fl = (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
        if (fl < 1e-8f) { setIdentity(out); return; }
        fx /= fl; fy /= fl; fz /= fl;
        // s = f x up
        float sx = fy * up[2] - fz * up[1];
        float sy = fz * up[0] - fx * up[2];
        float sz = fx * up[1] - fy * up[0];
        float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (sl < 1e-8f) { sx = 1; sy = 0; sz = 0; } else { sx /= sl; sy /= sl; sz /= sl; }
        // u = s x f
        float ux = sy * fz - sz * fy;
        float uy = sz * fx - sx * fz;
        float uz = sx * fy - sy * fx;
        out[0] = sx; out[1] = ux; out[2] = -fx; out[3] = 0f;
        out[4] = sy; out[5] = uy; out[6] = -fy; out[7] = 0f;
        out[8] = sz; out[9] = uz; out[10] = -fz; out[11] = 0f;
        out[12] = -(sx * eye[0] + sy * eye[1] + sz * eye[2]);
        out[13] = -(ux * eye[0] + uy * eye[1] + uz * eye[2]);
        out[14] = (fx * eye[0] + fy * eye[1] + fz * eye[2]);
        out[15] = 1f;
    }

    /** Full 4x4 inverse. Returns false if the matrix is singular (out left untouched). */
    public static boolean invert(float[] out, float[] m) {
        float a00 = m[0], a01 = m[1], a02 = m[2], a03 = m[3];
        float a10 = m[4], a11 = m[5], a12 = m[6], a13 = m[7];
        float a20 = m[8], a21 = m[9], a22 = m[10], a23 = m[11];
        float a30 = m[12], a31 = m[13], a32 = m[14], a33 = m[15];

        float b00 = a00 * a11 - a01 * a10;
        float b01 = a00 * a12 - a02 * a10;
        float b02 = a00 * a13 - a03 * a10;
        float b03 = a01 * a12 - a02 * a11;
        float b04 = a01 * a13 - a03 * a11;
        float b05 = a02 * a13 - a03 * a12;
        float b06 = a20 * a31 - a21 * a30;
        float b07 = a20 * a32 - a22 * a30;
        float b08 = a20 * a33 - a23 * a30;
        float b09 = a21 * a32 - a22 * a31;
        float b10 = a21 * a33 - a23 * a31;
        float b11 = a22 * a33 - a23 * a32;

        float det = b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06;
        if (det > -1e-12f && det < 1e-12f) return false;
        det = 1f / det;

        out[0] = (a11 * b11 - a12 * b10 + a13 * b09) * det;
        out[1] = (a02 * b10 - a01 * b11 - a03 * b09) * det;
        out[2] = (a31 * b05 - a32 * b04 + a33 * b03) * det;
        out[3] = (a22 * b04 - a21 * b05 - a23 * b03) * det;
        out[4] = (a12 * b08 - a10 * b11 - a13 * b07) * det;
        out[5] = (a00 * b11 - a02 * b08 + a03 * b07) * det;
        out[6] = (a32 * b02 - a30 * b05 - a33 * b01) * det;
        out[7] = (a20 * b05 - a22 * b02 + a23 * b01) * det;
        out[8] = (a10 * b10 - a11 * b08 + a13 * b06) * det;
        out[9] = (a01 * b08 - a00 * b10 - a03 * b06) * det;
        out[10] = (a30 * b04 - a31 * b02 + a33 * b00) * det;
        out[11] = (a21 * b02 - a20 * b04 - a23 * b00) * det;
        out[12] = (a11 * b07 - a10 * b09 - a12 * b06) * det;
        out[13] = (a00 * b09 - a01 * b07 + a02 * b06) * det;
        out[14] = (a31 * b01 - a30 * b03 - a32 * b00) * det;
        out[15] = (a20 * b03 - a21 * b01 + a22 * b00) * det;
        return true;
    }

    /** Transforms a point (w=1) and writes xyz to out3. */
    public static void transformPoint(float[] m, float x, float y, float z, float[] out3) {
        out3[0] = m[0] * x + m[4] * y + m[8] * z + m[12];
        out3[1] = m[1] * x + m[5] * y + m[9] * z + m[13];
        out3[2] = m[2] * x + m[6] * y + m[10] * z + m[14];
    }

    /** Extracts T, quaternion (xyzw) and S from an affine matrix. */
    public static void decompose(float[] m, float[] tOut, float[] qOut, float[] sOut) {
        tOut[0] = m[12]; tOut[1] = m[13]; tOut[2] = m[14];
        float sx = (float) Math.sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]);
        float sy = (float) Math.sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6]);
        float sz = (float) Math.sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10]);
        if (sx < 1e-8f) sx = 1f;
        if (sy < 1e-8f) sy = 1f;
        if (sz < 1e-8f) sz = 1f;
        sOut[0] = sx; sOut[1] = sy; sOut[2] = sz;
        float r00 = m[0] / sx, r10 = m[1] / sx, r20 = m[2] / sx;
        float r01 = m[4] / sy, r11 = m[5] / sy, r21 = m[6] / sy;
        float r02 = m[8] / sz, r12 = m[9] / sz, r22 = m[10] / sz;
        // Determinant check for negative scale is ignored (rare for character nodes).
        float trace = r00 + r11 + r22;
        float x, y, z, w;
        if (trace > 0f) {
            float s = (float) Math.sqrt(trace + 1f) * 2f;
            w = 0.25f * s;
            x = (r21 - r12) / s;
            y = (r02 - r20) / s;
            z = (r10 - r01) / s;
        } else if (r00 > r11 && r00 > r22) {
            float s = (float) Math.sqrt(1f + r00 - r11 - r22) * 2f;
            w = (r21 - r12) / s;
            x = 0.25f * s;
            y = (r01 + r10) / s;
            z = (r02 + r20) / s;
        } else if (r11 > r22) {
            float s = (float) Math.sqrt(1f + r11 - r00 - r22) * 2f;
            w = (r02 - r20) / s;
            x = (r01 + r10) / s;
            y = 0.25f * s;
            z = (r12 + r21) / s;
        } else {
            float s = (float) Math.sqrt(1f + r22 - r00 - r11) * 2f;
            w = (r10 - r01) / s;
            x = (r02 + r20) / s;
            y = (r12 + r21) / s;
            z = 0.25f * s;
        }
        float ql = (float) Math.sqrt(x * x + y * y + z * z + w * w);
        if (ql < 1e-8f) { qOut[0] = 0; qOut[1] = 0; qOut[2] = 0; qOut[3] = 1f; }
        else { qOut[0] = x / ql; qOut[1] = y / ql; qOut[2] = z / ql; qOut[3] = w / ql; }
    }
}
