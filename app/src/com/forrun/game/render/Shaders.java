package com.forrun.game.render;

/** GLSL ES 3.00 sources for the map and skinned-character programs. */
final class Shaders {
    private Shaders() {}

    static final String MAP_VS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "uniform mat4 uViewProj;\n" +
            "in vec3 aPos;\n" +
            "in vec3 aNormal;\n" +
            "in vec3 aColor;\n" +
            "out vec3 vNormal;\n" +
            "out vec4 vColor;\n" +
            "out vec3 vWorld;\n" +
            "void main() {\n" +
            "    vWorld = aPos;\n" +
            "    vNormal = aNormal;\n" +
            "    vColor = vec4(aColor, 1.0);\n" +
            "    gl_Position = uViewProj * vec4(aPos, 1.0);\n" +
            "}\n";

    static final String CHAR_VS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "uniform mat4 uViewProj;\n" +
            "uniform mat4 uModel;\n" +
            "uniform mat4 uBones[24];\n" +
            "uniform vec4 uTint;\n" +
            "in vec3 aPos;\n" +
            "in vec3 aNormal;\n" +
            "in vec4 aColor;\n" +
            "in vec4 aJoints;\n" +
            "in vec4 aWeights;\n" +
            "out vec3 vNormal;\n" +
            "out vec4 vColor;\n" +
            "out vec3 vWorld;\n" +
            "void main() {\n" +
            "    int j0 = int(aJoints.x + 0.5);\n" +
            "    int j1 = int(aJoints.y + 0.5);\n" +
            "    int j2 = int(aJoints.z + 0.5);\n" +
            "    int j3 = int(aJoints.w + 0.5);\n" +
            "    mat4 skin = uBones[j0] * aWeights.x + uBones[j1] * aWeights.y\n" +
            "              + uBones[j2] * aWeights.z + uBones[j3] * aWeights.w;\n" +
            "    vec4 world = uModel * skin * vec4(aPos, 1.0);\n" +
            "    vWorld = world.xyz;\n" +
            "    vNormal = mat3(uModel) * (mat3(skin) * aNormal);\n" +
            "    vColor = vec4(aColor.rgb * uTint.rgb, aColor.a * uTint.a);\n" +
            "    gl_Position = uViewProj * world;\n" +
            "}\n";

    /**
     * Shared lit + distance-fog fragment shader (map and character).
     * All colors are in linear light space; the final pow(1/2.2) encodes to display sRGB.
     */
    static final String FRAGMENT_FS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "uniform vec3 uSunDir;\n" +
            "uniform vec3 uSunColor;\n" +
            "uniform vec3 uAmbient;\n" +
            "uniform vec3 uFogColor;\n" +
            "uniform float uFogDensity;\n" +
            "uniform vec3 uCamPos;\n" +
            "in vec3 vNormal;\n" +
            "in vec4 vColor;\n" +
            "in vec3 vWorld;\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            "    vec3 n = normalize(vNormal);\n" +
            "    float ndl = max(dot(n, uSunDir), 0.0);\n" +
            "    float hemi = n.y * 0.5 + 0.5;\n" +
            "    vec3 light = uAmbient * (0.55 + 0.45 * hemi) + uSunColor * ndl * 0.90;\n" +
            "    vec3 col = vColor.rgb * light;\n" +
            "    float dist = length(vWorld - uCamPos);\n" +
            "    float fog = 1.0 - exp(-dist * uFogDensity * 1.25);\n" +
            "    col = mix(col, uFogColor, clamp(fog, 0.0, 1.0));\n" +
            "    col = pow(clamp(col, 0.0, 1.0), vec3(1.0 / 2.2));\n" +
            "    fragColor = vec4(col, vColor.a);\n" +
            "}\n";
}
