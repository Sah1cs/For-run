package com.forrun.game.render;

import android.opengl.GLES30;
import android.util.Log;

import com.forrun.game.render.map.MapData;
import com.forrun.game.render.math.Mat4;

/**
 * 2048x2048 depth-only shadow map for the single directional sun.
 * The light matrix is an orthographic projection centred on the map, covering the whole
 * playable area (+ perimeter + a little apron) at ~5 cm per texel. Shaders sample it with
 * a 3x3 PCF kernel and normal-offset bias.
 */
public final class ShadowMap {
    private static final String TAG = "ForRunGL";
    public static final int SIZE = 2048;
    public static final float TEXEL = 1f / SIZE;

    private int fbo = 0;
    private int tex = 0;
    private boolean available = false;
    private boolean logged = false;
    private final float[] lightViewProj = Mat4.identity();

    public int getTexture() { return tex; }
    public float[] getLightViewProj() { return lightViewProj; }
    public boolean isAvailable() { return available; }

    public void init(MapData map) {
        release();
        computeLightMatrix(map, lightViewProj);

        int[] ids = new int[2];
        GLES30.glGenFramebuffers(1, ids, 0);
        fbo = ids[0];
        GLES30.glGenTextures(1, ids, 0);
        tex = ids[0];

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24,
                SIZE, SIZE, 0, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT,
                GLES30.GL_TEXTURE_2D, tex, 0);
        GLES30.glDrawBuffers(1, new int[]{GLES30.GL_NONE}, 0);
        GLES30.glReadBuffer(GLES30.GL_NONE);
        int status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER);
        available = status == GLES30.GL_FRAMEBUFFER_COMPLETE;
        // start with an all-lit depth texture (1.0 = no occluder) for the first frame / disabled path
        GLES30.glDepthMask(true);
        GLES30.glClearDepthf(1.0f);
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0);
        if (!available && !logged) {
            Log.w(TAG, "shadow framebuffer incomplete (0x" + Integer.toHexString(status) + "); shadows disabled");
            logged = true;
        }
    }

    /** Binds the depth FBO and prepares a full-screen depth clear for the shadow pass. */
    public void begin() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
        GLES30.glViewport(0, 0, SIZE, SIZE);
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthFunc(GLES30.GL_LEQUAL);
        GLES30.glDepthMask(true);
        GLES30.glDisable(GLES30.GL_BLEND);
        GLES30.glDisable(GLES30.GL_CULL_FACE);
        GLES30.glClearDepthf(1.0f);
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT);
    }

    /** Restores the default framebuffer, viewport and the map's culling defaults. */
    public void end(int width, int height) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glViewport(0, 0, Math.max(1, width), Math.max(1, height));
        GLES30.glEnable(GLES30.GL_CULL_FACE);
        GLES30.glCullFace(GLES30.GL_BACK);
        GLES30.glFrontFace(GLES30.GL_CCW);
    }

    /**
     * Orthographic light view-projection: eye = map centre + sunDir * 80, half extent
     * max(width, depth)/2 + 14, depth range 20..140 m along the light direction.
     */
    public static void computeLightMatrix(MapData map, float[] out) {
        float dx = map.sunDir[0], dy = map.sunDir[1], dz = map.sunDir[2];
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4f) { dx = 0f; dy = 1f; dz = 0f; } else { dx /= len; dy /= len; dz /= len; }
        float r = Math.max(map.width, map.depth) * 0.5f + 14f;
        float dist = 80f;
        float[] center = {0f, 1f, 0f};
        float[] eye = {center[0] + dx * dist, center[1] + dy * dist, center[2] + dz * dist};
        float[] up = Math.abs(dy) > 0.97f ? new float[]{0f, 0f, 1f} : new float[]{0f, 1f, 0f};
        float[] view = Mat4.identity();
        Mat4.lookAt(view, eye, center, up);
        float[] ortho = Mat4.identity();
        Mat4.ortho(ortho, -r, r, -r, r, 20f, 140f);
        Mat4.multiply(out, ortho, view);
    }

    public void release() {
        if (fbo != 0) { GLES30.glDeleteFramebuffers(1, new int[]{fbo}, 0); fbo = 0; }
        if (tex != 0) { GLES30.glDeleteTextures(1, new int[]{tex}, 0); tex = 0; }
        available = false;
    }
}
