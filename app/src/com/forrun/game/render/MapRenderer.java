package com.forrun.game.render;

import android.opengl.GLES30;

import com.forrun.game.render.map.MapData;
import com.forrun.game.render.map.MapMeshBuilder;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Draws the whole static map (ground + boxes + bounds) as ONE prebuilt vertex array
 * (interleaved position3, normal3, color3, material3) with one draw call, plus a depth-only
 * program pass that renders the same VBO into the sun shadow map.
 */
public final class MapRenderer {
    private int program = 0;
    private int depthProgram = 0;
    private int vao = 0;
    private int vbo = 0;
    private int vertexCount = 0;
    private int uViewProj, uLightVP, uSunDir, uSunColor, uAmbient, uFogColor, uFogDensity, uCamPos;
    private int uShadowMap, uShadowTexel;
    private int duViewProj;
    private int uScreenSize;
    private float screenW = 1f, screenH = 1f;

    public int getVertexCount() {
        return vertexCount;
    }

    public void init(MapData map) {
        release();
        MapMeshBuilder.Mesh mesh = MapMeshBuilder.build(map);
        String[] attribs = {"aPos", "aNormal", "aColor", "aMaterial"};
        program = ShaderUtil.link(Shaders.MAP_VS, Shaders.FRAGMENT_FS, attribs);
        depthProgram = ShaderUtil.link(Shaders.MAP_VS, Shaders.DEPTH_FS, attribs);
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
        uScreenSize = GLES30.glGetUniformLocation(program, "uScreenSize");
        duViewProj = GLES30.glGetUniformLocation(depthProgram, "uViewProj");

        int[] ids = new int[2];
        GLES30.glGenVertexArrays(1, ids, 0);
        vao = ids[0];
        GLES30.glGenBuffers(1, ids, 0);
        vbo = ids[0];
        GLES30.glBindVertexArray(vao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        FloatBuffer fb = ByteBuffer.allocateDirect(mesh.data.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(mesh.data);
        fb.position(0);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.data.length * 4, fb, GLES30.GL_STATIC_DRAW);
        int stride = MapMeshBuilder.FLOATS_PER_VERTEX * 4;
        GLES30.glEnableVertexAttribArray(0); // aPos
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0);
        GLES30.glEnableVertexAttribArray(1); // aNormal
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12);
        GLES30.glEnableVertexAttribArray(2); // aColor
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_FLOAT, false, stride, 24);
        GLES30.glEnableVertexAttribArray(3); // aMaterial (rough, spec, ao)
        GLES30.glVertexAttribPointer(3, 3, GLES30.GL_FLOAT, false, stride, 36);
        GLES30.glBindVertexArray(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
        vertexCount = mesh.vertexCount;
    }

    public void draw(float[] viewProj, float[] camPos, MapData map, float[] lightVP, int shadowTex) {
        if (program == 0 || vertexCount == 0) return;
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
        GLES30.glUniform2f(uScreenSize, screenW, screenH);
        GLES30.glBindVertexArray(vao);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertexCount);
        GLES30.glBindVertexArray(0);
    }

    /** Depth-only pass into the shadow map (caller has bound the depth FBO and disabled culling). */
    public void drawShadow(float[] lightVP) {
        if (depthProgram == 0 || vertexCount == 0) return;
        GLES30.glUseProgram(depthProgram);
        GLES30.glUniformMatrix4fv(duViewProj, 1, false, lightVP, 0);
        GLES30.glBindVertexArray(vao);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertexCount);
        GLES30.glBindVertexArray(0);
    }

    /** Sets the screen size used for the vignette uniform. */
    public void setScreenSize(float w, float h) {
        screenW = w;
        screenH = h;
    }

    public void release() {        if (vbo != 0) {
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
        if (depthProgram != 0) {
            GLES30.glDeleteProgram(depthProgram);
            depthProgram = 0;
        }
        vertexCount = 0;
    }
}
