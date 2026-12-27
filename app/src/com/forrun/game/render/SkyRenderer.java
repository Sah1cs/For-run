package com.forrun.game.render;

import android.opengl.GLES30;

import com.forrun.game.render.map.MapData;
import com.forrun.game.render.math.Mat4;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Fullscreen procedural sky dome (one big triangle, 3 vertices). Renders the zenith-to-horizon
 * gradient, a warm sun glow with a small disc, and matches the scene's fog color at the
 * horizon. Uses the same ACES tone map + gamma curve as the lit fragment shader so the
 * horizon blends seamlessly into distance fog.
 */
public final class SkyRenderer {
    private int program = 0;
    private int vao = 0;
    private int vbo = 0;
    private int uInvViewProj, uCamPos, uSunDir, uSunColor, uZenith, uHorizon;
    private final float[] invViewProj = Mat4.identity();
    private final float[] zenith = new float[3];
    private final float[] horizon = new float[3];

    public void init() {
        release();
        program = ShaderUtil.link(Shaders.SKY_VS, Shaders.SKY_FS, new String[]{"aPos"});
        uInvViewProj = GLES30.glGetUniformLocation(program, "uInvViewProj");
        uCamPos = GLES30.glGetUniformLocation(program, "uCamPos");
        uSunDir = GLES30.glGetUniformLocation(program, "uSunDir");
        uSunColor = GLES30.glGetUniformLocation(program, "uSunColor");
        uZenith = GLES30.glGetUniformLocation(program, "uZenith");
        uHorizon = GLES30.glGetUniformLocation(program, "uHorizon");

        // NDC-space fullscreen triangle: (-1,-1), (3,-1), (-1,3)
        float[] tri = {-1f, -1f, 3f, -1f, -1f, 3f};
        int[] ids = new int[2];
        GLES30.glGenVertexArrays(1, ids, 0);
        vao = ids[0];
        GLES30.glGenBuffers(1, ids, 0);
        vbo = ids[0];
        GLES30.glBindVertexArray(vao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        FloatBuffer fb = ByteBuffer.allocateDirect(tri.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(tri);
        fb.position(0);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, tri.length * 4, fb, GLES30.GL_STATIC_DRAW);
        GLES30.glEnableVertexAttribArray(0); // aPos
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0);
        GLES30.glBindVertexArray(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    }

    /** Caller must disable depth test + culling and clear depth afterwards. */
    public void draw(float[] viewProj, float[] camPos, MapData map) {
        if (program == 0 || vao == 0 || map == null) return;
        if (!Mat4.invert(invViewProj, viewProj)) return;
        // map.sky is the display-sRGB clear color; convert it to linear and lift slightly.
        for (int i = 0; i < 3; i++) {
            float s = clamp01(map.sky[i]);
            zenith[i] = (float) Math.pow(s, 2.2) * 1.12f;
            horizon[i] = map.fogColor[i];
        }
        GLES30.glUseProgram(program);
        GLES30.glUniformMatrix4fv(uInvViewProj, 1, false, invViewProj, 0);
        GLES30.glUniform3f(uCamPos, camPos[0], camPos[1], camPos[2]);
        GLES30.glUniform3f(uSunDir, map.sunDir[0], map.sunDir[1], map.sunDir[2]);
        GLES30.glUniform3f(uSunColor, map.sunColor[0], map.sunColor[1], map.sunColor[2]);
        GLES30.glUniform3f(uZenith, zenith[0], zenith[1], zenith[2]);
        GLES30.glUniform3f(uHorizon, horizon[0], horizon[1], horizon[2]);
        GLES30.glBindVertexArray(vao);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
        GLES30.glBindVertexArray(0);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    public void release() {
        if (vbo != 0) {
            GLES30.glDeleteBuffers(1, new int[]{vbo}, 0);
            vbo = 0;
        }
        if (vao != 0) {
            GLES30.glDeleteVertexArrays(1, new int[]{vao}, 0);
            vao = 0;
        }
        if (program != 0) {
            GLES30.glDeleteProgram(program);
            program = 0;
        }
    }
}
