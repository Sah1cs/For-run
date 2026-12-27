package com.forrun.game.render;

import com.forrun.game.render.glb.CharacterAsset;
import com.forrun.game.render.math.Mat4;
import com.forrun.game.render.math.Quat;

import java.util.Arrays;

/**
 * Procedural placeholder character (blocky survivor, ~1.8 m, feet at y=0, facing +Z)
 * used only when no character.glb is bundled in the APK. It produces a normal
 * {@link CharacterAsset} (10 bones, vertex colors, 11 clips with contract names) so the
 * regular skinning shader and {@code CharacterAnimator} exercise the same code path
 * as the real GLB asset. Pure Java, no android imports.
 */
public final class FallbackCharacter {
    private static final int ROOT = 0, HIPS = 1, SPINE = 2, HEAD = 3, ARM_L = 4, ARM_R = 5,
            THIGH_L = 6, THIGH_R = 7, SHIN_L = 8, SHIN_R = 9;
    private static final int BONES = 10;

    private FallbackCharacter() {}

    /** Rest-pose nodes of the asset currently being built (used for base HIPS translation). */
    private static CharacterAsset.Node[] sNodes;

    public static synchronized CharacterAsset build() {
        CharacterAsset asset = new CharacterAsset();
        asset.sourceName = "fallback";

        CharacterAsset.Node[] nodes = new CharacterAsset.Node[BONES];
        String[] names = {"root", "hips", "spine", "head", "upper_arm.L", "upper_arm.R",
                "thigh.L", "thigh.R", "shin.L", "shin.R"};
        for (int i = 0; i < BONES; i++) {
            nodes[i] = new CharacterAsset.Node();
            nodes[i].name = names[i];
        }
        setT(nodes[ROOT], 0f, 0f, 0f);
        nodes[ROOT].parent = -1;
        setT(nodes[HIPS], 0f, 0.95f, 0f);
        nodes[HIPS].parent = ROOT;
        setT(nodes[SPINE], 0f, 0.30f, 0f);
        nodes[SPINE].parent = HIPS;
        setT(nodes[HEAD], 0f, 0.33f, 0f);
        nodes[HEAD].parent = SPINE;
        setT(nodes[ARM_L], 0.23f, 0.20f, 0f);
        nodes[ARM_L].parent = SPINE;
        setT(nodes[ARM_R], -0.23f, 0.20f, 0f);
        nodes[ARM_R].parent = SPINE;
        setT(nodes[THIGH_L], 0.10f, -0.03f, 0f);
        nodes[THIGH_L].parent = HIPS;
        setT(nodes[THIGH_R], -0.10f, -0.03f, 0f);
        nodes[THIGH_R].parent = HIPS;
        setT(nodes[SHIN_L], 0f, -0.45f, 0f);
        nodes[SHIN_L].parent = THIGH_L;
        setT(nodes[SHIN_R], 0f, -0.45f, 0f);
        nodes[SHIN_R].parent = THIGH_R;
        asset.nodes = nodes;
        sNodes = nodes;
        asset.order = new int[]{ROOT, HIPS, SPINE, HEAD, ARM_L, ARM_R, THIGH_L, THIGH_R, SHIN_L, SHIN_R};

        // rest global transforms -> inverse bind matrices
        float[][] global = new float[BONES][16];
        float[] local = new float[16];
        for (int i : asset.order) {
            Mat4.composeTRS(local, nodes[i].t[0], nodes[i].t[1], nodes[i].t[2], nodes[i].r, 0, nodes[i].s, 0);
            if (nodes[i].parent < 0) System.arraycopy(local, 0, global[i], 0, 16);
            else Mat4.multiply(global[i], global[nodes[i].parent], local);
        }
        CharacterAsset.Skin skin = new CharacterAsset.Skin();
        skin.meshNode = ROOT;
        skin.joints = new int[BONES];
        skin.ibmPrime = new float[BONES][];
        for (int j = 0; j < BONES; j++) {
            skin.joints[j] = j;
            skin.ibmPrime[j] = new float[16];
            if (!Mat4.invert(skin.ibmPrime[j], global[j])) Mat4.setIdentity(skin.ibmPrime[j]);
        }
        asset.skins = new CharacterAsset.Skin[]{skin};

        // geometry: blocky humanoid, facing +Z (backpack on -Z), feet at y=0, top of head y=1.80
        Geo geo = new Geo(700);
        // albedo in linear light space (the shader gamma-encodes for display)
        float[] jacket = lin(0.42f, 0.37f, 0.29f);
        float[] jacketDark = lin(0.31f, 0.27f, 0.22f);
        float[] pants = lin(0.27f, 0.29f, 0.34f);
        float[] pantsDark = lin(0.21f, 0.22f, 0.27f);
        float[] skinC = lin(0.72f, 0.55f, 0.43f);
        float[] boots = lin(0.18f, 0.14f, 0.11f);
        float[] pack = lin(0.40f, 0.31f, 0.20f);

        geo.box(HIPS, -0.17f, 0.86f, -0.11f, 0.17f, 1.00f, 0.11f, pants);
        geo.box(SPINE, -0.21f, 1.00f, -0.13f, 0.21f, 1.50f, 0.13f, jacket);
        geo.box(SPINE, -0.15f, 1.10f, -0.31f, 0.15f, 1.46f, -0.13f, pack);      // backpack
        geo.box(HEAD, -0.10f, 1.56f, -0.10f, 0.10f, 1.76f, 0.10f, skinC);       // head
        geo.box(HEAD, -0.12f, 1.69f, -0.12f, 0.12f, 1.80f, 0.10f, jacketDark);  // hood / cap
        geo.box(ARM_L, 0.21f, 0.90f, -0.07f, 0.33f, 1.48f, 0.07f, jacket);      // left arm
        geo.box(ARM_R, -0.33f, 0.90f, -0.07f, -0.21f, 1.48f, 0.07f, jacket);    // right arm
        geo.box(ARM_L, 0.22f, 0.82f, -0.06f, 0.32f, 0.90f, 0.06f, skinC);       // left hand
        geo.box(ARM_R, -0.32f, 0.82f, -0.06f, -0.22f, 0.90f, 0.06f, skinC);     // right hand
        geo.box(THIGH_L, 0.02f, 0.48f, -0.08f, 0.18f, 0.90f, 0.08f, pants);     // left thigh
        geo.box(THIGH_R, -0.18f, 0.48f, -0.08f, -0.02f, 0.90f, 0.08f, pants);   // right thigh
        geo.box(SHIN_L, 0.03f, 0.10f, -0.07f, 0.17f, 0.50f, 0.07f, pantsDark);  // left shin
        geo.box(SHIN_R, -0.17f, 0.10f, -0.07f, -0.03f, 0.50f, 0.07f, pantsDark); // right shin
        geo.box(SHIN_L, 0.02f, 0.00f, -0.09f, 0.18f, 0.10f, 0.14f, boots);      // left boot (toes +Z)
        geo.box(SHIN_R, -0.18f, 0.00f, -0.09f, -0.02f, 0.10f, 0.14f, boots);    // right boot

        CharacterAsset.Primitive prim = new CharacterAsset.Primitive();
        prim.vertexCount = geo.count;
        prim.positions = geo.pos;
        prim.normals = geo.nrm;
        prim.colors = geo.col;
        prim.joints = geo.jnt;
        prim.weights = geo.wgt;
        prim.indices = Arrays.copyOf(geo.idx, geo.icount);
        prim.skinIndex = 0;
        prim.materialName = "fallback_blocky";
        asset.primitives = new CharacterAsset.Primitive[]{prim};
        asset.clips = buildClips(asset);
        return asset;
    }

    private static float[] lin(float r, float g, float b) {
        return new float[]{
                (float) Math.pow(r, 2.2), (float) Math.pow(g, 2.2), (float) Math.pow(b, 2.2)};
    }

    private static void setT(CharacterAsset.Node n, float x, float y, float z) {
        n.t[0] = x; n.t[1] = y; n.t[2] = z;
    }

    // ---------------------------------------------------------------- geometry

    private static final class Geo {
        float[] pos, nrm, col, wgt;
        int[] jnt, idx;
        int count, icount;

        Geo(int maxVerts) {
            pos = new float[maxVerts * 3];
            nrm = new float[maxVerts * 3];
            col = new float[maxVerts * 4];
            wgt = new float[maxVerts * 4];
            jnt = new int[maxVerts * 4];
            idx = new int[maxVerts * 2];
        }

        void box(int bone, float x0, float y0, float z0, float x1, float y1, float z1, float[] c) {
            // top (+Y) brightest, bottom darkest, sides slightly varied for readability
            quad(bone, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0, c, 1.00f);
            quad(bone, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, c, 0.94f);
            quad(bone, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1, c, 0.86f);
            quad(bone, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0, c, 0.90f);
            quad(bone, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, c, 0.90f);
            quad(bone, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0, c, 0.70f);
        }

        void quad(int bone, float ax, float ay, float az, float bx, float by, float bz,
                  float cx, float cy, float cz, float dx, float dy, float dz,
                  float nx, float ny, float nz, float[] c, float shade) {
            int i0 = vert(bone, ax, ay, az, nx, ny, nz, c, shade);
            int i1 = vert(bone, bx, by, bz, nx, ny, nz, c, shade);
            int i2 = vert(bone, cx, cy, cz, nx, ny, nz, c, shade);
            int i3 = vert(bone, dx, dy, dz, nx, ny, nz, c, shade);
            tri(i0, i1, i2);
            tri(i0, i2, i3);
        }

        int vert(int bone, float x, float y, float z, float nx, float ny, float nz, float[] c, float shade) {
            int v = count;
            if (v * 3 + 3 > pos.length) {
                pos = Arrays.copyOf(pos, pos.length * 2);
                nrm = Arrays.copyOf(nrm, nrm.length * 2);
            }
            if (v * 4 + 4 > col.length) {
                col = Arrays.copyOf(col, col.length * 2);
                wgt = Arrays.copyOf(wgt, wgt.length * 2);
                jnt = Arrays.copyOf(jnt, jnt.length * 2);
            }
            if (icount + 6 > idx.length) idx = Arrays.copyOf(idx, idx.length * 2);
            pos[v * 3] = x; pos[v * 3 + 1] = y; pos[v * 3 + 2] = z;
            nrm[v * 3] = nx; nrm[v * 3 + 1] = ny; nrm[v * 3 + 2] = nz;
            col[v * 4] = c[0] * shade; col[v * 4 + 1] = c[1] * shade; col[v * 4 + 2] = c[2] * shade; col[v * 4 + 3] = 1f;
            jnt[v * 4] = bone; jnt[v * 4 + 1] = 0; jnt[v * 4 + 2] = 0; jnt[v * 4 + 3] = 0;
            wgt[v * 4] = 1f; wgt[v * 4 + 1] = 0f; wgt[v * 4 + 2] = 0f; wgt[v * 4 + 3] = 0f;
            count++;
            return v;
        }

        void tri(int a, int b, int c) {
            if (icount + 3 > idx.length) idx = Arrays.copyOf(idx, idx.length * 2);
            idx[icount++] = a; idx[icount++] = b; idx[icount++] = c;
        }
    }

    // -------------------------------------------------------------- animations

    private static final int K = 9; // keys per uniform cycle (8 segments; loop-closed)

    private static CharacterAsset.Clip clip(String name, float dur) {
        CharacterAsset.Clip c = new CharacterAsset.Clip();
        c.name = name;
        c.duration = dur;
        return c;
    }

    private static float[] uniTimes(float dur) {
        float[] t = new float[K];
        for (int k = 0; k < K; k++) t[k] = dur * k / (K - 1);
        return t;
    }

    /** Emits a rotation channel from per-key Euler-ish angles (radians), composed as qY * qX * qZ. */
    private static void rot(CharacterAsset.Clip clip, int node, float[] times, float[] rx, float[] ry, float[] rz) {
        int n = times.length;
        CharacterAsset.Channel ch = new CharacterAsset.Channel();
        ch.node = node;
        ch.path = CharacterAsset.PATH_R;
        ch.times = times;
        ch.values = new float[n * 4];
        float[] qx = new float[4], qy = new float[4], qz = new float[4], t1 = new float[4], t2 = new float[4];
        for (int k = 0; k < n; k++) {
            Quat.setIdentity(t1);
            if (ry != null && ry[k] != 0f) {
                Quat.fromAxisAngle(qy, 0, 1, 0, ry[k]);
                Quat.multiply(t2, qy, t1);
                System.arraycopy(t2, 0, t1, 0, 4);
            }
            if (rx != null && rx[k] != 0f) {
                Quat.fromAxisAngle(qx, 1, 0, 0, rx[k]);
                Quat.multiply(t2, t1, qx);
                System.arraycopy(t2, 0, t1, 0, 4);
            }
            if (rz != null && rz[k] != 0f) {
                Quat.fromAxisAngle(qz, 0, 0, 1, rz[k]);
                Quat.multiply(t2, t1, qz);
                System.arraycopy(t2, 0, t1, 0, 4);
            }
            Quat.normalize(t1);
            System.arraycopy(t1, 0, ch.values, k * 4, 4);
        }
        clip.channels.add(ch);
    }

    /** Emits an absolute local translation channel: base node translation + offsets. */
    private static void trans(CharacterAsset.Clip clip, int nodeIdx,
                              float[] times, float[] dx, float[] dy, float[] dz) {
        CharacterAsset.Node node = sNodes[nodeIdx];
        int n = times.length;
        CharacterAsset.Channel ch = new CharacterAsset.Channel();
        ch.node = nodeIdx;
        ch.path = CharacterAsset.PATH_T;
        ch.times = times;
        ch.values = new float[n * 3];
        for (int k = 0; k < n; k++) {
            ch.values[k * 3] = node.t[0] + (dx != null ? dx[k] : 0f);
            ch.values[k * 3 + 1] = node.t[1] + (dy != null ? dy[k] : 0f);
            ch.values[k * 3 + 2] = node.t[2] + (dz != null ? dz[k] : 0f);
        }
        clip.channels.add(ch);
    }

    private static float sin(float phase) {
        return (float) Math.sin(phase);
    }

    private static float cos(float phase) {
        return (float) Math.cos(phase);
    }

    /** Uniform-cycle curve helper: value[k] = fn(2*pi*k/(K-1)). */
    private interface Curve {
        float at(float phase);
    }

    private static float[] cycle(Curve c) {
        float[] a = new float[K];
        for (int k = 0; k < K; k++) a[k] = c.at((float) (2.0 * Math.PI * k / (K - 1)));
        return a;
    }

    private static CharacterAsset.Clip[] buildClips(CharacterAsset asset) {
        java.util.List<CharacterAsset.Clip> clips = new java.util.ArrayList<>();
        clips.add(idle());
        clips.add(walk());
        clips.add(run());
        clips.add(sprint());
        clips.add(crouchIdle());
        clips.add(crouchWalk());
        clips.add(vault());
        clips.add(pickup());
        clips.add(hurt());
        clips.add(shove());
        clips.add(death());
        // translate HIPS channels were built against the base translation (0, 0.95, 0)
        return clips.toArray(new CharacterAsset.Clip[0]);
    }

    private static CharacterAsset.Clip idle() {
        float d = 2.4f;
        float[] t = uniTimes(d);
        CharacterAsset.Clip c = clip("idle", d);
        float[] spineX = cycle(p -> 0.045f + 0.020f * sin(p));
        float[] spineZ = cycle(p -> 0.022f * sin(p + 0.6f));
        rot(c, SPINE, t, spineX, null, spineZ);
        float[] headX = cycle(p -> 0.02f + 0.015f * sin(p + 0.5f));
        float[] headY = cycle(p -> 0.05f * sin(p));
        rot(c, HEAD, t, headX, headY, null);
        float[] armLX = cycle(p -> 0.03f * sin(p));
        float[] armRX = cycle(p -> -0.03f * sin(p));
        float[] armLZ = cycle(p -> 0.08f + 0.012f * sin(p));
        float[] armRZ = cycle(p -> -0.08f - 0.012f * sin(p));
        rot(c, ARM_L, t, armLX, null, armLZ);
        rot(c, ARM_R, t, armRX, null, armRZ);
        float[] hipY = cycle(p -> 0.005f * sin(p));
        trans(c, HIPS, t, null, hipY, null);
        return c;
    }

    private static CharacterAsset.Clip walk() {
        float d = 1.0f;
        float[] t = uniTimes(d);
        CharacterAsset.Clip c = clip("walk", d);
        float legA = 0.50f, kneeK = 0.62f, armB = 0.36f, lean = 0.09f;
        float[] thighL = cycle(p -> -legA * sin(p));
        float[] thighR = cycle(p -> legA * sin(p));
        float[] shinL = cycle(p -> 0.10f + kneeK * (float) Math.pow(Math.max(0f, cos(p)), 1.5));
        float[] shinR = cycle(p -> 0.10f + kneeK * (float) Math.pow(Math.max(0f, -cos(p)), 1.5));
        rot(c, THIGH_L, t, thighL, null, null);
        rot(c, THIGH_R, t, thighR, null, null);
        rot(c, SHIN_L, t, shinL, null, null);
        rot(c, SHIN_R, t, shinR, null, null);
        float[] armL = cycle(p -> armB * sin(p));
        float[] armR = cycle(p -> -armB * sin(p));
        float[] armLZ = cycle(p -> 0.08f);
        float[] armRZ = cycle(p -> -0.08f);
        rot(c, ARM_L, t, armL, null, armLZ);
        rot(c, ARM_R, t, armR, null, armRZ);
        float[] spineX = cycle(p -> lean + 0.02f * sin(2f * p));
        float[] spineZ = cycle(p -> 0.03f * sin(p));
        rot(c, SPINE, t, spineX, null, spineZ);
        float[] headX = cycle(p -> -0.05f + 0.01f * sin(2f * p));
        rot(c, HEAD, t, headX, null, null);
        float[] hipY = cycle(p -> -0.015f + 0.018f * cos(2f * p));
        trans(c, HIPS, t, null, hipY, null);
        return c;
    }

    private static CharacterAsset.Clip run() {
        float d = 0.7f;
        float[] t = uniTimes(d);
        CharacterAsset.Clip c = clip("run", d);
        float legA = 0.86f, kneeK = 1.22f, armB = 0.72f, lean = 0.26f;
        float[] thighL = cycle(p -> -0.12f - legA * sin(p));
        float[] thighR = cycle(p -> -0.12f + legA * sin(p));
        float[] shinL = cycle(p -> 0.18f + kneeK * (float) Math.pow(Math.max(0f, cos(p)), 1.3));
        float[] shinR = cycle(p -> 0.18f + kneeK * (float) Math.pow(Math.max(0f, -cos(p)), 1.3));
        rot(c, THIGH_L, t, thighL, null, null);
        rot(c, THIGH_R, t, thighR, null, null);
        rot(c, SHIN_L, t, shinL, null, null);
        rot(c, SHIN_R, t, shinR, null, null);
        float[] armL = cycle(p -> 0.15f + armB * sin(p));
        float[] armR = cycle(p -> 0.15f - armB * sin(p));
        float[] armLZ = cycle(p -> 0.12f);
        float[] armRZ = cycle(p -> -0.12f);
        rot(c, ARM_L, t, armL, null, armLZ);
        rot(c, ARM_R, t, armR, null, armRZ);
        float[] spineX = cycle(p -> lean + 0.03f * sin(2f * p));
        float[] spineZ = cycle(p -> 0.05f * sin(p));
        float[] spineY = cycle(p -> 0.07f * sin(p));
        rot(c, SPINE, t, spineX, spineY, spineZ);
        float[] headX = cycle(p -> -0.14f + 0.015f * sin(2f * p));
        rot(c, HEAD, t, headX, null, null);
        float[] hipY = cycle(p -> -0.025f + 0.032f * cos(2f * p));
        trans(c, HIPS, t, null, hipY, null);
        return c;
    }

    private static CharacterAsset.Clip sprint() {
        float d = 0.55f;
        float[] t = uniTimes(d);
        CharacterAsset.Clip c = clip("sprint", d);
        float legA = 1.05f, kneeK = 1.45f, armB = 0.98f, lean = 0.42f;
        float[] thighL = cycle(p -> -0.18f - legA * sin(p));
        float[] thighR = cycle(p -> -0.18f + legA * sin(p));
        float[] shinL = cycle(p -> 0.22f + kneeK * (float) Math.pow(Math.max(0f, cos(p)), 1.3));
        float[] shinR = cycle(p -> 0.22f + kneeK * (float) Math.pow(Math.max(0f, -cos(p)), 1.3));
        rot(c, THIGH_L, t, thighL, null, null);
        rot(c, THIGH_R, t, thighR, null, null);
        rot(c, SHIN_L, t, shinL, null, null);
        rot(c, SHIN_R, t, shinR, null, null);
        float[] armL = cycle(p -> 0.22f + armB * sin(p));
        float[] armR = cycle(p -> 0.22f - armB * sin(p));
        float[] armLZ = cycle(p -> 0.14f);
        float[] armRZ = cycle(p -> -0.14f);
        rot(c, ARM_L, t, armL, null, armLZ);
        rot(c, ARM_R, t, armR, null, armRZ);
        float[] spineX = cycle(p -> lean + 0.035f * sin(2f * p));
        float[] spineZ = cycle(p -> 0.06f * sin(p));
        float[] spineY = cycle(p -> 0.10f * sin(p));
        rot(c, SPINE, t, spineX, spineY, spineZ);
        float[] headX = cycle(p -> -0.24f + 0.015f * sin(2f * p));
        rot(c, HEAD, t, headX, null, null);
        float[] hipY = cycle(p -> -0.035f + 0.040f * cos(2f * p));
        trans(c, HIPS, t, null, hipY, null);
        return c;
    }

    private static CharacterAsset.Clip crouchIdle() {
        float d = 2.4f;
        float[] t = uniTimes(d);
        CharacterAsset.Clip c = clip("crouch_idle", d);
        float[] thigh = cycle(p -> -0.88f + 0.012f * sin(p));
        float[] shin = cycle(p -> 1.25f + 0.010f * sin(p));
        rot(c, THIGH_L, t, thigh, null, null);
        rot(c, THIGH_R, t, thigh, null, null);
        rot(c, SHIN_L, t, shin, null, null);
        rot(c, SHIN_R, t, shin, null, null);
        float[] spineX = cycle(p -> 0.32f + 0.022f * sin(p));
        rot(c, SPINE, t, spineX, null, null);
        float[] headX = cycle(p -> -0.26f + 0.012f * sin(p + 0.5f));
        rot(c, HEAD, t, headX, null, null);
        float[] armX = cycle(p -> -0.35f + 0.03f * sin(p));
        float[] armLZ = cycle(p -> 0.10f);
        float[] armRZ = cycle(p -> -0.10f);
        rot(c, ARM_L, t, armX, null, armLZ);
        rot(c, ARM_R, t, armX, null, armRZ);
        float[] hipY = cycle(p -> -0.18f + 0.006f * sin(p));
        trans(c, HIPS, t, null, hipY, null);
        return c;
    }

    private static CharacterAsset.Clip crouchWalk() {
        float d = 1.1f;
        float[] t = uniTimes(d);
        CharacterAsset.Clip c = clip("crouch_walk", d);
        float[] thighL = cycle(p -> -0.88f - 0.32f * sin(p));
        float[] thighR = cycle(p -> -0.88f + 0.32f * sin(p));
        float[] shinL = cycle(p -> 1.15f + 0.32f * (float) Math.pow(Math.max(0f, cos(p)), 1.4));
        float[] shinR = cycle(p -> 1.15f + 0.32f * (float) Math.pow(Math.max(0f, -cos(p)), 1.4));
        rot(c, THIGH_L, t, thighL, null, null);
        rot(c, THIGH_R, t, thighR, null, null);
        rot(c, SHIN_L, t, shinL, null, null);
        rot(c, SHIN_R, t, shinR, null, null);
        float[] spineX = cycle(p -> 0.36f + 0.02f * sin(2f * p));
        rot(c, SPINE, t, spineX, null, null);
        float[] headX = cycle(p -> -0.28f);
        rot(c, HEAD, t, headX, null, null);
        float[] armL = cycle(p -> -0.35f + 0.24f * sin(p));
        float[] armR = cycle(p -> -0.35f - 0.24f * sin(p));
        float[] armLZ = cycle(p -> 0.10f);
        float[] armRZ = cycle(p -> -0.10f);
        rot(c, ARM_L, t, armL, null, armLZ);
        rot(c, ARM_R, t, armR, null, armRZ);
        float[] hipY = cycle(p -> -0.18f + 0.012f * cos(2f * p));
        trans(c, HIPS, t, null, hipY, null);
        return c;
    }

    // --- one-shot clips (keyed explicitly, hold last key for non-loop playback)

    private static CharacterAsset.Clip vault() {
        float d = 0.9f;
        float[] t = {0f, 0.22f, 0.45f, 0.68f, 0.9f};
        CharacterAsset.Clip c = clip("vault", d);
        rot(c, SPINE, t, new float[]{0.10f, 0.62f, 0.70f, 0.25f, 0.08f}, null, null);
        rot(c, HEAD, t, new float[]{-0.05f, -0.35f, -0.40f, -0.10f, 0f}, null, null);
        rot(c, THIGH_L, t, new float[]{0f, -1.15f, -1.35f, -0.45f, 0f}, null, null);
        rot(c, THIGH_R, t, new float[]{0f, -0.65f, -0.95f, -0.70f, 0f}, null, null);
        rot(c, SHIN_L, t, new float[]{0.05f, 1.35f, 1.55f, 0.55f, 0.05f}, null, null);
        rot(c, SHIN_R, t, new float[]{0.05f, 1.10f, 1.35f, 0.70f, 0.05f}, null, null);
        rot(c, ARM_L, t, new float[]{0f, -1.00f, -1.15f, -0.45f, 0f}, null, new float[]{0.08f, 0.15f, 0.15f, 0.10f, 0.08f});
        rot(c, ARM_R, t, new float[]{0f, -1.00f, -1.15f, -0.45f, 0f}, null, new float[]{-0.08f, -0.15f, -0.15f, -0.10f, -0.08f});
        trans(c, HIPS, t, null, new float[]{-0.04f, 0.12f, 0.16f, -0.10f, -0.02f}, null);
        return c;
    }

    private static CharacterAsset.Clip pickup() {
        float d = 0.9f;
        float[] t = {0f, 0.25f, 0.45f, 0.68f, 0.9f};
        CharacterAsset.Clip c = clip("pickup", d);
        rot(c, SPINE, t, new float[]{0.05f, 0.55f, 0.92f, 0.60f, 0.05f}, null, null);
        rot(c, HEAD, t, new float[]{0f, -0.20f, -0.45f, -0.25f, 0f}, null, null);
        rot(c, THIGH_L, t, new float[]{0f, -0.55f, -1.05f, -0.60f, 0f}, null, null);
        rot(c, THIGH_R, t, new float[]{0f, -0.55f, -1.05f, -0.60f, 0f}, null, null);
        rot(c, SHIN_L, t, new float[]{0.05f, 0.80f, 1.55f, 0.85f, 0.05f}, null, null);
        rot(c, SHIN_R, t, new float[]{0.05f, 0.80f, 1.55f, 0.85f, 0.05f}, null, null);
        rot(c, ARM_L, t, new float[]{0f, -0.60f, -1.10f, -0.55f, 0f}, null, new float[]{0.08f, 0.05f, 0.02f, 0.06f, 0.08f});
        rot(c, ARM_R, t, new float[]{0f, -0.60f, -1.10f, -0.55f, 0f}, null, new float[]{-0.08f, -0.05f, -0.02f, -0.06f, -0.08f});
        trans(c, HIPS, t, null, new float[]{0f, -0.12f, -0.33f, -0.15f, 0f}, null);
        return c;
    }

    private static CharacterAsset.Clip hurt() {
        float d = 0.5f;
        float[] t = {0f, 0.12f, 0.28f, 0.5f};
        CharacterAsset.Clip c = clip("hurt", d);
        rot(c, SPINE, t, new float[]{0.05f, -0.32f, -0.12f, 0.04f}, null, new float[]{0f, 0.10f, 0.04f, 0f});
        rot(c, HEAD, t, new float[]{0f, -0.35f, -0.15f, 0f}, null, null);
        rot(c, ARM_L, t, new float[]{0f, -0.55f, -0.25f, 0f}, null, new float[]{0.08f, 0.25f, 0.15f, 0.08f});
        rot(c, ARM_R, t, new float[]{0f, -0.75f, -0.35f, 0f}, null, new float[]{-0.08f, -0.30f, -0.18f, -0.08f});
        rot(c, THIGH_L, t, new float[]{0f, 0.18f, 0.08f, 0f}, null, null);
        rot(c, THIGH_R, t, new float[]{0f, -0.15f, -0.06f, 0f}, null, null);
        return c;
    }

    private static CharacterAsset.Clip shove() {
        float d = 0.6f;
        float[] t = {0f, 0.14f, 0.26f, 0.42f, 0.6f};
        CharacterAsset.Clip c = clip("shove", d);
        rot(c, SPINE, t, new float[]{0.05f, -0.08f, 0.28f, 0.14f, 0.05f}, null, new float[]{0f, -0.12f, 0.14f, 0.05f, 0f});
        rot(c, HEAD, t, new float[]{0f, 0.04f, -0.18f, -0.08f, 0f}, null, null);
        rot(c, ARM_L, t, new float[]{0f, -0.45f, -1.45f, -0.70f, 0f}, null, new float[]{0.08f, 0.22f, -0.08f, 0.05f, 0.08f});
        rot(c, ARM_R, t, new float[]{0f, -0.45f, -1.45f, -0.70f, 0f}, null, new float[]{-0.08f, -0.22f, 0.08f, -0.05f, -0.08f});
        rot(c, THIGH_L, t, new float[]{0f, 0.05f, -0.35f, -0.18f, 0f}, null, null);
        rot(c, THIGH_R, t, new float[]{0f, -0.05f, 0.30f, 0.14f, 0f}, null, null);
        rot(c, SHIN_L, t, new float[]{0.05f, 0.08f, 0.45f, 0.25f, 0.05f}, null, null);
        rot(c, SHIN_R, t, new float[]{0.05f, 0.10f, 0.30f, 0.15f, 0.05f}, null, null);
        trans(c, HIPS, t, null, new float[]{0f, -0.02f, -0.07f, -0.03f, 0f}, new float[]{0f, -0.03f, 0.12f, 0.05f, 0f});
        return c;
    }

    private static CharacterAsset.Clip death() {
        float d = 1.6f;
        float[] t = {0f, 0.30f, 0.70f, 1.10f, 1.60f};
        CharacterAsset.Clip c = clip("death", d);
        rot(c, SPINE, t, new float[]{0.05f, -0.25f, 0.35f, 0.90f, 1.30f}, null, new float[]{0f, 0.15f, -0.08f, 0.10f, 0.20f});
        rot(c, HEAD, t, new float[]{0f, -0.25f, -0.10f, 0.20f, 0.35f}, null, new float[]{0f, 0.10f, 0f, 0.15f, 0.25f});
        rot(c, THIGH_L, t, new float[]{0f, -0.15f, -0.55f, -1.05f, -1.25f}, null, new float[]{0f, 0f, 0.10f, 0.20f, 0.25f});
        rot(c, THIGH_R, t, new float[]{0f, 0.10f, -0.35f, -0.85f, -1.05f}, null, new float[]{0f, 0f, -0.10f, -0.20f, -0.25f});
        rot(c, SHIN_L, t, new float[]{0.05f, 0.30f, 1.00f, 1.70f, 1.95f}, null, null);
        rot(c, SHIN_R, t, new float[]{0.05f, 0.25f, 0.85f, 1.55f, 1.80f}, null, null);
        rot(c, ARM_L, t, new float[]{0f, -0.30f, -0.75f, -0.60f, -0.45f}, null, new float[]{0.08f, 0.15f, 0.35f, 0.55f, 0.65f});
        rot(c, ARM_R, t, new float[]{0f, -0.35f, -0.80f, -0.70f, -0.55f}, null, new float[]{-0.08f, -0.15f, -0.35f, -0.55f, -0.65f});
        trans(c, HIPS, t, null, new float[]{0f, -0.05f, -0.25f, -0.52f, -0.62f}, null);
        return c;
    }
}
