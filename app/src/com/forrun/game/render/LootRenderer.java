package com.forrun.game.render;

import android.opengl.GLES30;

import com.forrun.game.GameSession;
import com.forrun.game.render.map.MapData;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Draws uncollected loot items as small lit, bobbing and spinning boxes.
 * Two boxes per item (a body + an accent) made from a shared unit cube; all items are
 * uploaded to one dynamic VBO and drawn with one draw call using the map shader
 * (including its GGX specular / shadow-map path; metal cans get glossier materials).
 * Vertex layout: position3, normal3, color3, material3 (roughness, specular, ao).
 */
public final class LootRenderer {
    private static final int FLOATS_PER_VERTEX = 12;
    private static final int VERTS_PER_BOX = 36;
    private static final int BOXES_PER_ITEM = 2;

    /** Unit cube faces: 6 faces * 4 corners * (pos3 + normal3). */
    private static final float[] CUBE_FACES = buildCube();

    // linear-light colors
    private static final float[] BANDAGE_BODY = {0.78f, 0.72f, 0.58f};
    private static final float[] BANDAGE_MARK = {0.48f, 0.05f, 0.03f};
    private static final float[] FOOD_BODY = {0.28f, 0.16f, 0.06f};
    private static final float[] FOOD_LID = {0.42f, 0.30f, 0.12f};
    private static final float[] PARTS_BODY = {0.30f, 0.33f, 0.36f};
    private static final float[] PARTS_ACCENT = {0.72f, 0.46f, 0.06f};

    // materials: {roughness, specular, ao}
    private static final float[] MAT_CLOTH = {0.88f, 0.20f, 1.0f};
    private static final float[] MAT_DYE = {0.80f, 0.30f, 1.0f};
    private static final float[] MAT_TIN = {0.42f, 0.72f, 1.0f};
    private static final float[] MAT_METAL = {0.34f, 0.82f, 1.0f};
    private static final float[] MAT_PLASTIC = {0.58f, 0.45f, 1.0f};

    private int program = 0;
    private int vao = 0;
    private int vbo = 0;
    private int uViewProj, uLightVP, uSunDir, uSunColor, uAmbient, uFogColor, uFogDensity, uCamPos;
    private int uShadowMap, uShadowTexel;

    private int capacityItems = 0;
    private int capacityFloats = 0;
    private float[] out = new float[0];
    private FloatBuffer fb;
    private int drawItems = 0;

    public int getMaxItems() {
        return capacityItems;
    }

    public int getLastDrawnItems() {
        return drawItems;
    }

    public void init(MapData map) {
        release();
        program = ShaderUtil.link(Shaders.MAP_VS, Shaders.FRAGMENT_FS,
                new String[]{"aPos", "aNormal", "aColor", "aMaterial"});
        uViewProj = GLES30.glGetUniformLocation(program, "uViewProj");
        uLightVP = GLES30.glGetUniformLocation(program, "uLightVP");
        uSunDir = GLES30.glGetUniformLocation(program, "uSunDir");
        uSunColor = GLES30.glGetUniformLocation(program, "uSunColor");
        uAmbient = GLES30.glGetUniformLocation(program, "uAmbient");
        uFogColor = GLES30.glGetUniformLocation(program, "uFogColor");
        uFogDensity = GLES30.glGetUniformLocation(program, "uFogDensity");
        uCamPos = GLES30.glGetUniformLocation(program, "uCamPos");
        uShadowMap = GLES30.glGetUniformLocation(program, "uShadowMap");
        uShadowTexel = GLES30.glGetUniformLocation(program, "uShadowTexel");

        capacityItems = Math.max(8, map == null ? 0 : map.loot.size());
        capacityFloats = capacityItems * BOXES_PER_ITEM * VERTS_PER_BOX * FLOATS_PER_VERTEX;
        out = new float[capacityFloats];
        fb = ByteBuffer.allocateDirect(capacityFloats * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();

        int[] ids = new int[2];
        GLES30.glGenVertexArrays(1, ids, 0);
        vao = ids[0];
        GLES30.glGenBuffers(1, ids, 0);
        vbo = ids[0];
        GLES30.glBindVertexArray(vao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        fb.position(0);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, capacityFloats * 4, fb, GLES30.GL_DYNAMIC_DRAW);
        int stride = FLOATS_PER_VERTEX * 4;
        GLES30.glEnableVertexAttribArray(0); // aPos
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0);
        GLES30.glEnableVertexAttribArray(1); // aNormal
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12);
        GLES30.glEnableVertexAttribArray(2); // aColor
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_FLOAT, false, stride, 24);
        GLES30.glEnableVertexAttribArray(3); // aMaterial
        GLES30.glVertexAttribPointer(3, 3, GLES30.GL_FLOAT, false, stride, 36);
        GLES30.glBindVertexArray(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    }

    /**
     * @param time seconds (monotonic) used for the bobbing / spinning animation
     */
    public void draw(float[] viewProj, float[] camPos, MapData map,
                     GameSession session, float time, float[] lightVP, int shadowTex) {
        drawItems = 0;
        if (program == 0 || vao == 0 || session == null || map == null) return;
        int n = Math.min(session.getLootCount(), capacityItems);
        int off = 0;
        final int floatsPerItem = BOXES_PER_ITEM * VERTS_PER_BOX * FLOATS_PER_VERTEX;
        for (int i = 0; i < n; i++) {
            if (session.isLootCollected(i)) continue;
            if (off + floatsPerItem > capacityFloats) break;
            String type = session.getLootType(i);
            float x = session.getLootX(i);
            float z = session.getLootZ(i);
            float bob = 0.05f * (float) Math.sin(time * 2.2f + i * 1.7f);
            float yaw = time * 1.1f + i * 0.9f;
            float cy = 0.17f + bob;

            float[] body, accent, bodyMat, accentMat;
            float sx, sy, sz, ax, ay, az, aOffY;
            if ("bandage".equals(type)) {
                body = BANDAGE_BODY;
                accent = BANDAGE_MARK;
                bodyMat = MAT_CLOTH;
                accentMat = MAT_DYE;
                sx = 0.30f; sy = 0.15f; sz = 0.24f;
                ax = 0.15f; ay = 0.035f; az = 0.07f; aOffY = 0.06f;
            } else if ("food".equals(type)) {
                body = FOOD_BODY;
                accent = FOOD_LID;
                bodyMat = MAT_TIN;
                accentMat = MAT_METAL;
                sx = 0.26f; sy = 0.16f; sz = 0.20f;
                ax = 0.28f; ay = 0.05f; az = 0.22f; aOffY = 0.07f;
            } else {
                body = PARTS_BODY;
                accent = PARTS_ACCENT;
                bodyMat = MAT_METAL;
                accentMat = MAT_PLASTIC;
                sx = 0.26f; sy = 0.15f; sz = 0.24f;
                ax = 0.10f; ay = 0.16f; az = 0.10f; aOffY = 0.05f;
            }
            off = emitBox(off, x, cy, z, yaw, 0f, sx, sy, sz, body, bodyMat);
            off = emitBox(off, x, cy, z, yaw, aOffY, ax, ay, az, accent, accentMat);
            drawItems++;
        }
        if (off == 0) return;

        GLES30.glUseProgram(program);
        GLES30.glUniformMatrix4fv(uViewProj, 1, false, viewProj, 0);
        GLES30.glUniformMatrix4fv(uLightVP, 1, false, lightVP, 0);
        GLES30.glUniform3f(uSunDir, map.sunDir[0], map.sunDir[1], map.sunDir[2]);
        GLES30.glUniform3f(uSunColor, map.sunColor[0], map.sunColor[1], map.sunColor[2]);
        GLES30.glUniform3f(uAmbient, map.ambient[0], map.ambient[1], map.ambient[2]);
        GLES30.glUniform3f(uFogColor, map.fogColor[0], map.fogColor[1], map.fogColor[2]);
        GLES30.glUniform1f(uFogDensity, map.fogDensity);
        GLES30.glUniform3f(uCamPos, camPos[0], camPos[1], camPos[2]);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex);
        GLES30.glUniform1i(uShadowMap, 0);
        GLES30.glUniform1f(uShadowTexel, ShadowMap.TEXEL);

        fb.clear();
        fb.put(out, 0, off);
        fb.flip();
        GLES30.glBindVertexArray(vao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, off * 4, fb, GLES30.GL_DYNAMIC_DRAW);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, off / FLOATS_PER_VERTEX);
        GLES30.glBindVertexArray(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    }

    /** Appends one yaw-rotated, axis-aligned box (centered at cx, cy+localY, cz) to out. */
    private int emitBox(int off, float cx, float cy, float cz, float yaw, float localY,
                        float sx, float sy, float sz, float[] rgb, float[] mat) {
        float cos = (float) Math.cos(yaw), sin = (float) Math.sin(yaw);
        for (int f = 0; f < 6; f++) {
            int fo = f * 24; // 4 corners * 6 floats
            float nx = CUBE_FACES[fo + 3], ny = CUBE_FACES[fo + 4], nz = CUBE_FACES[fo + 5];
            float wnx = nx * cos + nz * sin;
            float wnz = -nx * sin + nz * cos;
            for (int t = 0; t < 6; t++) {
                // triangle corner indices 0,1,2, 0,2,3
                int c = t < 3 ? t : (t == 3 ? 0 : (t == 4 ? 2 : 3));
                int co = fo + c * 6;
                float lx = CUBE_FACES[co] * sx;
                float ly = CUBE_FACES[co + 1] * sy + localY;
                float lz = CUBE_FACES[co + 2] * sz;
                float wx = lx * cos + lz * sin;
                float wz = -lx * sin + lz * cos;
                out[off++] = cx + wx;
                out[off++] = cy + ly;
                out[off++] = cz + wz;
                out[off++] = wnx;
                out[off++] = ny;
                out[off++] = wnz;
                out[off++] = rgb[0];
                out[off++] = rgb[1];
                out[off++] = rgb[2];
                out[off++] = mat[0];
                out[off++] = mat[1];
                out[off++] = mat[2];
            }
        }
        return off;
    }

    private static float[] buildCube() {
        float h = 0.5f;
        // each face: 4 corners (x,y,z) + face normal
        float[] faces = {
                // +X
                h, -h, -h, 1, 0, 0,
                h, h, -h, 1, 0, 0,
                h, h, h, 1, 0, 0,
                h, -h, h, 1, 0, 0,
                // -X
                -h, -h, h, -1, 0, 0,
                -h, h, h, -1, 0, 0,
                -h, h, -h, -1, 0, 0,
                -h, -h, -h, -1, 0, 0,
                // +Y
                -h, h, -h, 0, 1, 0,
                -h, h, h, 0, 1, 0,
                h, h, h, 0, 1, 0,
                h, h, -h, 0, 1, 0,
                // -Y
                -h, -h, h, 0, -1, 0,
                -h, -h, -h, 0, -1, 0,
                h, -h, -h, 0, -1, 0,
                h, -h, h, 0, -1, 0,
                // +Z
                -h, -h, h, 0, 0, 1,
                h, -h, h, 0, 0, 1,
                h, h, h, 0, 0, 1,
                -h, h, h, 0, 0, 1,
                // -Z
                h, -h, -h, 0, 0, -1,
                -h, -h, -h, 0, 0, -1,
                -h, h, -h, 0, 0, -1,
                h, h, -h, 0, 0, -1
        };
        return faces;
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
        drawItems = 0;
    }
}
