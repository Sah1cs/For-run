package com.forrun.game.render;

import android.opengl.GLES30;

import com.forrun.game.render.anim.CharacterAnimator;
import com.forrun.game.render.glb.CharacterAsset;
import com.forrun.game.render.map.MapData;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

/**
 * GPU skinned-mesh renderer for a {@link CharacterAsset} (GLB or fallback).
 * Vertex layout (18 floats): pos3, normal3, color4, joints4, weights4.
 * Bone matrices go to the vertex shader as uniform mat4 uBones[24].
 * Each primitive gets a material (roughness, specular) derived from its GLB material name;
 * the shared lit fragment shader adds GGX sun specular, hemisphere ambient and shadow-map
 * sun shadows. Character materials are drawn double-sided (no face culling).
 */
public final class CharacterRenderer {
    private static final int FLOATS_PER_VERTEX = 18;
    private static final int STRIDE_BYTES = FLOATS_PER_VERTEX * 4;
    private static final String[] ATTRIBS = {"aPos", "aNormal", "aColor", "aJoints", "aWeights"};

    private static final class GpuPrim {
        int vao, vbo, ibo;
        int indexCount;
        boolean intIndices;
        int skinIndex;
        float rough = 0.78f;
        float spec = 0.28f;
    }

    private int program = 0;
    private int depthProgram = 0;
    private GpuPrim[] prims = new GpuPrim[0];
    private int uViewProj, uLightVP, uModel, uBones, uTint, uMaterial;
    private int uSunDir, uSunColor, uAmbient, uFogColor, uFogDensity, uCamPos;
    private int uShadowMap, uShadowTexel;
    private int duViewProj, duModel, duBones;
    private int uScreenSize;
    private float screenW = 1f, screenH = 1f;

    public int getPrimitiveCount() {
        return prims.length;
    }

    public int getTriangleCount() {
        int tris = 0;
        for (GpuPrim p : prims) tris += p.indexCount / 3;
        return tris;
    }

    /** Roughness/specular pair for a GLB material name; unknown names get worn cloth. */
    static float[] materialFor(String name) {
        if ("skin".equals(name)) return new float[]{0.62f, 0.35f};
        if ("eye".equals(name)) return new float[]{0.12f, 0.95f};
        if ("metal".equals(name)) return new float[]{0.35f, 0.80f};
        if ("boots".equals(name)) return new float[]{0.55f, 0.45f};
        if ("jacket".equals(name)) return new float[]{0.78f, 0.28f};
        if ("jacket_trim".equals(name)) return new float[]{0.65f, 0.38f};
        if ("scarf".equals(name)) return new float[]{0.90f, 0.15f};
        if ("hair".equals(name)) return new float[]{0.60f, 0.35f};
        if ("pants".equals(name)) return new float[]{0.86f, 0.20f};
        if ("pack".equals(name)) return new float[]{0.76f, 0.28f};
        if ("dark".equals(name)) return new float[]{0.84f, 0.22f};
        return new float[]{0.78f, 0.28f};
    }

    public void init(CharacterAsset asset) {
        release();
        program = ShaderUtil.link(Shaders.CHAR_VS, Shaders.FRAGMENT_FS, ATTRIBS);
        depthProgram = ShaderUtil.link(Shaders.CHAR_VS, Shaders.DEPTH_FS, ATTRIBS);
        uViewProj = GLES30.glGetUniformLocation(program, "uViewProj");
        uLightVP = GLES30.glGetUniformLocation(program, "uLightVP");
        uModel = GLES30.glGetUniformLocation(program, "uModel");
        uBones = GLES30.glGetUniformLocation(program, "uBones");
        uTint = GLES30.glGetUniformLocation(program, "uTint");
        uMaterial = GLES30.glGetUniformLocation(program, "uMaterial");
        uSunDir = GLES30.glGetUniformLocation(program, "uSunDir");
        uSunColor = GLES30.glGetUniformLocation(program, "uSunColor");
        uAmbient = GLES30.glGetUniformLocation(program, "uAmbient");
        uFogColor = GLES30.glGetUniformLocation(program, "uFogColor");
        uFogDensity = GLES30.glGetUniformLocation(program, "uFogDensity");
        uCamPos = GLES30.glGetUniformLocation(program, "uCamPos");
        uShadowMap = GLES30.glGetUniformLocation(program, "uShadowMap");
        uShadowTexel = GLES30.glGetUniformLocation(program, "uShadowTexel");
        uScreenSize = GLES30.glGetUniformLocation(program, "uScreenSize");
        duViewProj = GLES30.glGetUniformLocation(depthProgram, "uViewProj");
        duModel = GLES30.glGetUniformLocation(depthProgram, "uModel");
        duBones = GLES30.glGetUniformLocation(depthProgram, "uBones");

        prims = new GpuPrim[asset.primitives.length];
        for (int pi = 0; pi < asset.primitives.length; pi++) {
            CharacterAsset.Primitive src = asset.primitives[pi];
            GpuPrim gp = new GpuPrim();
            gp.skinIndex = src.skinIndex;
            float[] mat = materialFor(src.materialName);
            gp.rough = mat[0];
            gp.spec = mat[1];
            int vc = src.vertexCount;

            float[] inter = new float[vc * FLOATS_PER_VERTEX];
            for (int i = 0; i < vc; i++) {
                int o = i * FLOATS_PER_VERTEX;
                inter[o] = src.positions[i * 3];
                inter[o + 1] = src.positions[i * 3 + 1];
                inter[o + 2] = src.positions[i * 3 + 2];
                inter[o + 3] = src.normals[i * 3];
                inter[o + 4] = src.normals[i * 3 + 1];
                inter[o + 5] = src.normals[i * 3 + 2];
                inter[o + 6] = src.colors[i * 4];
                inter[o + 7] = src.colors[i * 4 + 1];
                inter[o + 8] = src.colors[i * 4 + 2];
                inter[o + 9] = src.colors[i * 4 + 3];
                inter[o + 10] = src.joints[i * 4];
                inter[o + 11] = src.joints[i * 4 + 1];
                inter[o + 12] = src.joints[i * 4 + 2];
                inter[o + 13] = src.joints[i * 4 + 3];
                inter[o + 14] = src.weights[i * 4];
                inter[o + 15] = src.weights[i * 4 + 1];
                inter[o + 16] = src.weights[i * 4 + 2];
                inter[o + 17] = src.weights[i * 4 + 3];
            }
            int maxIndex = 0;
            for (int idx : src.indices) if (idx > maxIndex) maxIndex = idx;
            boolean useInt = maxIndex > 65535;

            int[] ids = new int[3];
            GLES30.glGenVertexArrays(1, ids, 0);
            gp.vao = ids[0];
            GLES30.glGenBuffers(1, ids, 0);
            gp.vbo = ids[0];
            GLES30.glGenBuffers(1, ids, 0);
            gp.ibo = ids[0];

            GLES30.glBindVertexArray(gp.vao);
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, gp.vbo);
            FloatBuffer fb = ByteBuffer.allocateDirect(inter.length * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            fb.put(inter);
            fb.position(0);
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, inter.length * 4, fb, GLES30.GL_STATIC_DRAW);

            GLES30.glEnableVertexAttribArray(0); // aPos
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, STRIDE_BYTES, 0);
            GLES30.glEnableVertexAttribArray(1); // aNormal
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, STRIDE_BYTES, 12);
            GLES30.glEnableVertexAttribArray(2); // aColor
            GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, STRIDE_BYTES, 24);
            GLES30.glEnableVertexAttribArray(3); // aJoints
            GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, STRIDE_BYTES, 40);
            GLES30.glEnableVertexAttribArray(4); // aWeights
            GLES30.glVertexAttribPointer(4, 4, GLES30.GL_FLOAT, false, STRIDE_BYTES, 56);

            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, gp.ibo);
            if (useInt) {
                IntBuffer ib = ByteBuffer.allocateDirect(src.indices.length * 4)
                        .order(ByteOrder.nativeOrder()).asIntBuffer();
                ib.put(src.indices);
                ib.position(0);
                GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, src.indices.length * 4, ib, GLES30.GL_STATIC_DRAW);
            } else {
                ShortBuffer sb = ByteBuffer.allocateDirect(src.indices.length * 2)
                        .order(ByteOrder.nativeOrder()).asShortBuffer();
                for (int idx : src.indices) sb.put((short) idx);
                sb.position(0);
                GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, src.indices.length * 2, sb, GLES30.GL_STATIC_DRAW);
            }
            gp.indexCount = src.indices.length;
            gp.intIndices = useInt;
            GLES30.glBindVertexArray(0);
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
            prims[pi] = gp;
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    }

    /**
     * @param modelMatrix translation + yaw of the character instance
     * @param animator    supplies per-skin bone matrices (24 mat4 each)
     * @param tint        rgba multiplier (use {1,1,1,1} for the player, darker for tinted NPCs)
     */
    public void draw(float[] modelMatrix, CharacterAnimator animator, float[] viewProj, float[] camPos,
                     MapData map, float[] tint, float[] lightVP, int shadowTex) {
        if (program == 0 || prims.length == 0) return;
        GLES30.glUseProgram(program);
        GLES30.glUniformMatrix4fv(uViewProj, 1, false, viewProj, 0);
        GLES30.glUniformMatrix4fv(uLightVP, 1, false, lightVP, 0);
        GLES30.glUniformMatrix4fv(uModel, 1, false, modelMatrix, 0);
        GLES30.glUniform4f(uTint, tint[0], tint[1], tint[2], tint[3]);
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
        GLES30.glUniform2f(uScreenSize, screenW, screenH);

        int skinCount = animator.getAsset().skins.length;
        for (GpuPrim gp : prims) {
            if (gp.skinIndex >= 0 && gp.skinIndex < skinCount) {
                GLES30.glUniformMatrix4fv(uBones, CharacterAsset.MAX_BONES, false,
                        animator.getBoneMatrices(gp.skinIndex), 0);
            }
            GLES30.glUniform3f(uMaterial, gp.rough, gp.spec, 1.0f);
            GLES30.glBindVertexArray(gp.vao);
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, gp.indexCount,
                    gp.intIndices ? GLES30.GL_UNSIGNED_INT : GLES30.GL_UNSIGNED_SHORT, 0);
        }
        GLES30.glBindVertexArray(0);
    }

    /** Depth-only pass into the shadow map (caller has bound the depth FBO and disabled culling). */
    public void drawShadow(float[] lightVP, float[] modelMatrix, CharacterAnimator animator) {
        if (depthProgram == 0 || prims.length == 0) return;
        GLES30.glUseProgram(depthProgram);
        GLES30.glUniformMatrix4fv(duViewProj, 1, false, lightVP, 0);
        GLES30.glUniformMatrix4fv(duModel, 1, false, modelMatrix, 0);
        int skinCount = animator.getAsset().skins.length;
        for (GpuPrim gp : prims) {
            if (gp.skinIndex >= 0 && gp.skinIndex < skinCount) {
                GLES30.glUniformMatrix4fv(duBones, CharacterAsset.MAX_BONES, false,
                        animator.getBoneMatrices(gp.skinIndex), 0);
            }
            GLES30.glBindVertexArray(gp.vao);
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, gp.indexCount,
                    gp.intIndices ? GLES30.GL_UNSIGNED_INT : GLES30.GL_UNSIGNED_SHORT, 0);
        }
        GLES30.glBindVertexArray(0);
    }

    /** Sets the screen size used for the vignette uniform. */
    public void setScreenSize(float w, float h) {
        screenW = w;
        screenH = h;
    }

    public void release() {
        for (GpuPrim gp : prims) {
            if (gp == null) continue;
            if (gp.vbo != 0 || gp.ibo != 0) {
                GLES30.glDeleteBuffers(2, new int[]{gp.vbo, gp.ibo}, 0);
            }
            if (gp.vao != 0) {
                GLES30.glDeleteVertexArrays(1, new int[]{gp.vao}, 0);
            }
        }
        prims = new GpuPrim[0];
        if (program != 0) {
            GLES30.glDeleteProgram(program);
            program = 0;
        }
        if (depthProgram != 0) {
            GLES30.glDeleteProgram(depthProgram);
            depthProgram = 0;
        }
    }
}
