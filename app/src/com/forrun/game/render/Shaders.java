package com.forrun.game.render;

/**
 * GLSL ES 3.00 sources for For Run's lighting model:
 * sunset sky dome, lit map/loot/character programs (GGX specular, hemisphere ambient,
 * PCF sun shadows, height-weighted fog with forward scattering, ACES tone mapping) and a
 * depth-only fragment shader for the directional shadow-map pass.
 */
final class Shaders {
    private Shaders() {}

    /** Depth-only fragment shader; paired with MAP_VS / CHAR_VS for the shadow pass. */
    static final String DEPTH_FS =
            "#version 300 es\n" +
            "precision mediump float;\n" +
            "void main() {}\n";

    /** Map + loot vertex shader. Vertex layout: pos3 normal3 color3 material3 (rough, spec, ao). */
    static final String MAP_VS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "uniform mat4 uViewProj;\n" +
            "uniform mat4 uLightVP;\n" +
            "in vec3 aPos;\n" +
            "in vec3 aNormal;\n" +
            "in vec3 aColor;\n" +
            "in vec3 aMaterial;\n" +
            "out vec3 vNormal;\n" +
            "out vec3 vColor;\n" +
            "out vec3 vWorld;\n" +
            "out vec3 vMat;\n" +
            "out vec4 vLightPos;\n" +
            "void main() {\n" +
            "    vec3 wn = normalize(aNormal);\n" +
            "    vWorld = aPos;\n" +
            "    vNormal = wn;\n" +
            "    vColor = aColor;\n" +
            "    vMat = aMaterial;\n" +
            "    vLightPos = uLightVP * vec4(aPos + wn * 0.05, 1.0);\n" +
            "    gl_Position = uViewProj * vec4(aPos, 1.0);\n" +
            "}\n";

    /** Skinned-character vertex shader; roughly the same material vector comes from uMaterial. */
    static final String CHAR_VS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "uniform mat4 uViewProj;\n" +
            "uniform mat4 uLightVP;\n" +
            "uniform mat4 uModel;\n" +
            "uniform mat4 uBones[24];\n" +
            "uniform vec4 uTint;\n" +
            "uniform vec3 uMaterial;\n" +
            "in vec3 aPos;\n" +
            "in vec3 aNormal;\n" +
            "in vec4 aColor;\n" +
            "in vec4 aJoints;\n" +
            "in vec4 aWeights;\n" +
            "out vec3 vNormal;\n" +
            "out vec3 vColor;\n" +
            "out vec3 vWorld;\n" +
            "out vec3 vMat;\n" +
            "out vec4 vLightPos;\n" +
            "void main() {\n" +
            "    int j0 = int(aJoints.x + 0.5);\n" +
            "    int j1 = int(aJoints.y + 0.5);\n" +
            "    int j2 = int(aJoints.z + 0.5);\n" +
            "    int j3 = int(aJoints.w + 0.5);\n" +
            "    mat4 skin = uBones[j0] * aWeights.x + uBones[j1] * aWeights.y\n" +
            "              + uBones[j2] * aWeights.z + uBones[j3] * aWeights.w;\n" +
            "    vec4 world = uModel * skin * vec4(aPos, 1.0);\n" +
            "    vec3 wn = normalize(mat3(uModel) * (mat3(skin) * aNormal));\n" +
            "    vWorld = world.xyz;\n" +
            "    vNormal = wn;\n" +
            "    vColor = aColor.rgb * uTint.rgb;\n" +
            "    vMat = uMaterial;\n" +
            "    vLightPos = uLightVP * vec4(world.xyz + wn * 0.035, 1.0);\n" +
            "    gl_Position = uViewProj * world;\n" +
            "}\n";

    /**
     * Shared lit fragment shader for the map, loot and characters.
     * Inputs are linear-light albedo (vColor) and material (roughness, specular, ao).
     * Light: warm directional sun with 3x3 PCF shadow map, cool hemisphere ambient +
     * GGX/Smith-Schlick specular and a cheap grazing-angle environment term.
     * Atmosphere: distance fog + low haze + forward sun scatter, ACES tone map, gamma 2.2.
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
            "uniform vec2 uScreenSize;\n" +
            "uniform highp sampler2D uShadowMap;\n" +
            "uniform float uShadowTexel;\n" +
            "in vec3 vNormal;\n" +
            "in vec3 vColor;\n" +
            "in vec3 vWorld;\n" +
            "in vec3 vMat;\n" +
            "in vec4 vLightPos;\n" +
            "out vec4 fragColor;\n" +
            "\n" +
            "const float PI = 3.14159265;\n" +
            "\n" +
            "float shadowFactor(vec4 lightPos, float ndl) {\n" +
            "    vec3 p = lightPos.xyz / lightPos.w;\n" +
            "    vec3 uvz = p * 0.5 + 0.5;\n" +
            "    if (uvz.x <= 0.002 || uvz.x >= 0.998 || uvz.y <= 0.002 || uvz.y >= 0.998 || uvz.z >= 1.0) return 1.0;\n" +
            "    float bias = 0.0007 + 0.0018 * (1.0 - ndl);\n" +
            "    float lit = 0.0;\n" +
            "    for (int y = -1; y <= 1; y++) {\n" +
            "        for (int x = -1; x <= 1; x++) {\n" +
            "            vec2 uv = uvz.xy + vec2(float(x), float(y)) * uShadowTexel;\n" +
            "            lit += step(uvz.z - bias, texture(uShadowMap, uv).r);\n" +
            "        }\n" +
            "    }\n" +
            "    return lit / 9.0;\n" +
            "}\n" +
            "\n" +
            "vec3 acesFilm(vec3 x) {\n" +
            "    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    vec3 n = normalize(vNormal);\n" +
            "    vec3 L = normalize(uSunDir);\n" +
            "    vec3 V = normalize(uCamPos - vWorld);\n" +
            "    float ndl = max(dot(n, L), 0.0);\n" +
            "    float rough = clamp(vMat.x, 0.04, 1.0);\n" +
            "    float specK = clamp(vMat.y, 0.0, 1.0);\n" +
            "    float ao = clamp(vMat.z, 0.0, 1.0);\n" +
            "\n" +
            "    float shadow = shadowFactor(vLightPos, ndl);\n" +
            "\n" +
            "    // hemisphere ambient: cool sky from above, warm dark bounce from the ground\n" +
            "    float hemi = n.y * 0.5 + 0.5;\n" +
            "    vec3 ambGnd = uAmbient * vec3(0.30, 0.28, 0.25);\n" +
            "    vec3 ambient = mix(ambGnd, uAmbient, hemi) * (ao * 1.15);\n" +
            "    vec3 sunDiffuse = uSunColor * (ndl * 0.92 * shadow);\n" +
            "\n" +
            "    // GGX / Smith-Schlick specular with Schlick Fresnel (dielectric F0 = 0.04)\n" +
            "    vec3 H = normalize(L + V);\n" +
            "    float ndh = max(dot(n, H), 0.0);\n" +
            "    float ndv = max(dot(n, V), 1e-4);\n" +
            "    float vdh = max(dot(V, H), 0.0);\n" +
            "    float a = rough * rough;\n" +
            "    float a2 = a * a;\n" +
            "    float denom = ndh * ndh * (a2 - 1.0) + 1.0;\n" +
            "    float D = a2 / (PI * denom * denom);\n" +
            "    float k = (rough + 1.0) * (rough + 1.0) / 8.0;\n" +
            "    float G = (ndl / (ndl * (1.0 - k) + k)) * (ndv / (ndv * (1.0 - k) + k));\n" +
            "    float F = 0.04 + 0.96 * pow(1.0 - vdh, 5.0);\n" +
            "    float spec = min(D * G * F / (4.0 * ndl * ndv + 1e-4), 12.0);\n" +
            "    vec3 sunSpec = uSunColor * (spec * specK * ndl * shadow);\n" +
            "\n" +
            "    // cheap sky/environment reflection at grazing angles: puddles, metal, glass\n" +
            "    float fres = pow(1.0 - ndv, 5.0);\n" +
            "    vec3 envSpec = uAmbient * ((0.04 + 0.50 * fres) * specK * (1.0 - rough * 0.75) * 0.65 * ao);\n" +
            "\n" +
            "    vec3 col = vColor * (ambient + sunDiffuse) + sunSpec + envSpec;\n" +
            "\n" +
            "    // distance fog + low-lying haze + forward scattering toward the sun\n" +
            "    vec3 toFrag = vWorld - uCamPos;\n" +
            "    float dist = length(toFrag);\n" +
            "    vec3 vdir = toFrag / max(dist, 1e-4);\n" +
            "    float haze = 0.78 + 0.42 * exp(-max(vWorld.y, 0.0) * 0.35);\n" +
            "    float fog = clamp(1.0 - exp(-dist * uFogDensity * 1.35 * haze), 0.0, 1.0);\n" +
            "    float sunAmt = pow(max(dot(vdir, L), 0.0), 6.0);\n" +
            "    vec3 fogCol = uFogColor + uSunColor * (sunAmt * 0.22);\n" +
            "    col = mix(col, fogCol, fog);\n" +
            "\n" +
            "    // vignette: darken corners for a cinematic look\n" +
            "    vec2 uv = gl_FragCoord.xy / uScreenSize;\n" +
            "    float d = distance(uv, vec2(0.5));\n" +
            "    float vignette = 1.0 - 0.35f * smoothstep(0.55, 0.95, d * 1.4);\n" +
            "    col *= vignette;\n" +
            "\n" +
            "    col *= 1.10;\n" +
            "    col = acesFilm(col);\n" +
            "    col = pow(col, vec3(1.0 / 2.2));\n" +
            "    fragColor = vec4(col, 1.0);\n" +
            "}\n";

    /**
     * Fullscreen procedural sky: one big triangle in NDC (vertex buffer holds
     * (-1,-1), (3,-1), (-1,3)); vNdc interpolates to the pixel's NDC position.
     */
    static final String SKY_VS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "in vec2 aPos;\n" +
            "out vec2 vNdc;\n" +
            "void main() {\n" +
            "    vNdc = aPos;\n" +
            "    gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "}\n";

    static final String SKY_FS =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "uniform mat4 uInvViewProj;\n" +
            "uniform vec3 uCamPos;\n" +
            "uniform vec3 uSunDir;\n" +
            "uniform vec3 uSunColor;\n" +
            "uniform vec3 uZenith;\n" +
            "uniform vec3 uHorizon;\n" +
            "in vec2 vNdc;\n" +
            "out vec4 fragColor;\n" +
            "\n" +
            "vec3 acesFilm(vec3 x) {\n" +
            "    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    vec4 farP = uInvViewProj * vec4(vNdc, 1.0, 1.0);\n" +
            "    vec3 dir = normalize(farP.xyz / farP.w - uCamPos);\n" +
            "    vec3 L = normalize(uSunDir);\n" +
            "    float up = dir.y;\n" +
            "    float sd = max(dot(dir, L), 0.0);\n" +
            "    vec3 col = mix(uHorizon, uZenith, pow(clamp(up, 0.0, 1.0), 0.42));\n" +
            "    float sunVis = smoothstep(-0.03, 0.05, up);\n" +
            "    float glow = pow(sd, 5.0) * 0.16 + pow(sd, 42.0) * 0.42\n" +
            "               + smoothstep(0.99970, 0.99990, sd) * 5.0;\n" +
            "    col += uSunColor * (glow * sunVis);\n" +
            "    if (up < 0.0) col = mix(uHorizon, uHorizon * vec3(0.55, 0.55, 0.58), clamp(-up * 5.0, 0.0, 1.0));\n" +
            "    col *= 1.10;\n" +
            "    col = acesFilm(col);\n" +
            "    col = pow(col, vec3(1.0 / 2.2));\n" +
            "    fragColor = vec4(col, 1.0);\n" +
            "}\n";
}
