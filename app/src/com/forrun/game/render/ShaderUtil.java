package com.forrun.game.render;

import android.opengl.GLES30;
import android.util.Log;

/** Small GLES 3.0 shader/program helper. */
final class ShaderUtil {
    private static final String TAG = "ForRunGL";

    private ShaderUtil() {}

    /**
     * Compiles and links a program, binding attribute names to locations 0..n-1 in order.
     *
     * @throws RuntimeException with the info log if compilation or linking fails
     */
    static int link(String vertexSrc, String fragmentSrc, String[] attribNames) {
        int vs = compile(GLES30.GL_VERTEX_SHADER, vertexSrc);
        int fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSrc);
        int program = GLES30.glCreateProgram();
        if (program == 0) throw new RuntimeException("glCreateProgram failed");
        GLES30.glAttachShader(program, vs);
        GLES30.glAttachShader(program, fs);
        for (int i = 0; i < attribNames.length; i++) {
            GLES30.glBindAttribLocation(program, i, attribNames[i]);
        }
        GLES30.glLinkProgram(program);
        int[] status = new int[1];
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0);
        if (status[0] == 0) {
            String log = GLES30.glGetProgramInfoLog(program);
            GLES30.glDeleteProgram(program);
            GLES30.glDeleteShader(vs);
            GLES30.glDeleteShader(fs);
            throw new RuntimeException("Program link failed: " + log);
        }
        GLES30.glDetachShader(program, vs);
        GLES30.glDetachShader(program, fs);
        GLES30.glDeleteShader(vs);
        GLES30.glDeleteShader(fs);
        return program;
    }

    private static int compile(int type, String src) {
        int shader = GLES30.glCreateShader(type);
        if (shader == 0) throw new RuntimeException("glCreateShader failed");
        GLES30.glShaderSource(shader, src);
        GLES30.glCompileShader(shader);
        int[] status = new int[1];
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            String log = GLES30.glGetShaderInfoLog(shader);
            GLES30.glDeleteShader(shader);
            throw new RuntimeException("Shader compile failed (" + (type == GLES30.GL_VERTEX_SHADER ? "vs" : "fs") + "): " + log);
        }
        return shader;
    }

    static void checkError(String where) {
        int err = GLES30.glGetError();
        if (err != GLES30.GL_NO_ERROR) {
            Log.w(TAG, "GL error 0x" + Integer.toHexString(err) + " at " + where);
        }
    }
}
