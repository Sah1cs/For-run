package com.forrun.game.render.anim;

import com.forrun.game.render.glb.CharacterAsset;
import com.forrun.game.render.math.Mat4;
import com.forrun.game.render.math.Quat;

/**
 * Per-instance skeletal animation player for a {@link CharacterAsset}.
 * Pure Java, no android imports.
 *
 * Usage per frame:
 *   play(clipName, loop, fadeSeconds)  // when the desired clip changes
 *   update(dt)
 *   computeBones()
 *   -> getBoneMatrices(skinIndex), getBoneCount(skinIndex)
 */
public final class CharacterAnimator {
    public static final int MAX_BONES = CharacterAsset.MAX_BONES;
    public static final float DEFAULT_FADE = 0.15f;

    private final CharacterAsset asset;
    private final int nodeCount;

    private final float[] baseT, baseR, baseS;
    private final float[] poseAT, poseAR, poseAS;
    private final float[] poseBT, poseBR, poseBS;
    private final float[] outT, outR, outS;
    private final float[][] globals;
    private final float[][] boneMatrices; // per skin: MAX_BONES * 16, identity padded
    private final int[] boneCounts;       // per skin: number of valid joint slots

    private final float[] localMat = new float[16];
    private final float[] tmpMat = new float[16];
    private final float[] tmpQuat = new float[4];

    private CharacterAsset.Clip current;
    private CharacterAsset.Clip previous;
    private float time;
    private float prevTime;
    private float fade;
    private float fadeDur = 0.0001f;
    private boolean loop;
    private boolean prevLoop;
    private boolean finished;

    public CharacterAnimator(CharacterAsset asset) {
        this.asset = asset;
        this.nodeCount = asset.nodes.length;
        baseT = new float[nodeCount * 3];
        baseR = new float[nodeCount * 4];
        baseS = new float[nodeCount * 3];
        for (int i = 0; i < nodeCount; i++) {
            CharacterAsset.Node n = asset.nodes[i];
            System.arraycopy(n.t, 0, baseT, i * 3, 3);
            System.arraycopy(n.r, 0, baseR, i * 4, 4);
            Quat.normalize(baseR, i * 4);
            System.arraycopy(n.s, 0, baseS, i * 3, 3);
        }
        poseAT = new float[baseT.length];
        poseAR = new float[baseR.length];
        poseAS = new float[baseS.length];
        poseBT = new float[baseT.length];
        poseBR = new float[baseR.length];
        poseBS = new float[baseS.length];
        outT = new float[baseT.length];
        outR = new float[baseR.length];
        outS = new float[baseS.length];
        globals = new float[nodeCount][16];
        for (int i = 0; i < nodeCount; i++) globals[i] = Mat4.identity();

        int skinCount = asset.skins.length;
        boneMatrices = new float[skinCount][MAX_BONES * 16];
        boneCounts = new int[skinCount];
        for (int s = 0; s < skinCount; s++) {
            boneCounts[s] = Math.min(MAX_BONES, asset.skins[s].joints.length);
            float[] bm = boneMatrices[s];
            for (int j = 0; j < MAX_BONES; j++) {
                for (int k = 0; k < 16; k++) bm[j * 16 + k] = (k % 5 == 0) ? 1f : 0f;
            }
        }
        // Evaluate the bind pose once so matrices are valid before the first clip plays.
        computeBones();
    }

    public CharacterAsset getAsset() {
        return asset;
    }

    public boolean hasClip(String name) {
        return asset.findClip(name) != null;
    }

    /** Name of the current clip ("" if none). */
    public String getCurrentClipName() {
        return current == null ? "" : current.name;
    }

    public float getTime() {
        return time;
    }

    public float getDuration() {
        return current == null ? 0f : current.duration;
    }

    public boolean isFinished() {
        return finished;
    }

    public boolean isLooping() {
        return loop;
    }

    public float getFadeDuration() {
        return fadeDur;
    }

    /** Remaining crossfade alpha (0..1) for debugging. */
    public float getFadeAlpha() {
        if (previous == null) return 1f;
        return Math.min(1f, fade / fadeDur);
    }

    /**
     * Selects a clip by name. If it is already the current clip the call is a no-op
     * (unless the clip is a finished one-shot and restart is true). Crossfades from the
     * previously active clip over {@code fade} seconds.
     *
     * @return true if the named clip exists and is now current
     */
    public boolean play(String name, boolean loop, float fadeSeconds) {
        return play(name, loop, fadeSeconds, false);
    }

    public boolean play(String name, boolean loop, float fadeSeconds, boolean restart) {
        CharacterAsset.Clip c = asset.findClip(name);
        if (c == null) return false;
        if (c == current && current != null && !restart) {
            this.loop = loop;
            if (!finished) return true;
            // finished one-shot re-requested: fall through to restart it
        }
        previous = current;
        prevTime = time;
        prevLoop = this.loop;
        current = c;
        time = 0f;
        this.loop = loop;
        finished = false;
        float fade = Math.max(0f, fadeSeconds);
        if (previous == null || fade <= 0.0001f) {
            previous = null;
            fadeDur = 0.0001f;
            this.fade = 0.0001f;
        } else {
            fadeDur = fade;
            this.fade = 0f;
        }
        return true;
    }

    /** Stops playback, returning the skeleton to the bind pose (with a crossfade from the current clip). */
    public void stop(float fadeSeconds) {
        if (current == null) return;
        previous = current;
        prevTime = time;
        prevLoop = loop;
        current = null;
        time = 0f;
        finished = false;
        loop = false;
        float fade = Math.max(0.0001f, fadeSeconds);
        fadeDur = fade;
        this.fade = 0f;
    }

    public void update(float dt) {
        if (dt < 0f) dt = 0f;
        if (dt > 0.1f) dt = 0.1f;
        if (previous != null) {
            prevTime += dt;
            if (prevLoop && previous.duration > 0f) {
                prevTime %= previous.duration;
            } else if (prevTime > previous.duration) {
                prevTime = previous.duration;
            }
            fade += dt;
            if (fade >= fadeDur) previous = null;
        }
        if (current != null) {
            time += dt;
            if (current.duration <= 0f) {
                time = 0f;
            } else if (loop) {
                time %= current.duration;
            } else if (time >= current.duration) {
                time = current.duration;
                finished = true;
            }
        }
    }

    /** Evaluates the blended skeleton and fills the per-skin bone matrices. */
    public void computeBones() {
        if (previous != null) {
            float a = fadeDur > 0f ? fade / fadeDur : 1f;
            if (a < 0f) a = 0f;
            if (a > 1f) a = 1f;
            a = a * a * (3f - 2f * a); // smoothstep
            applyPose(current, time, poseAT, poseAR, poseAS);
            applyPose(previous, prevTime, poseBT, poseBR, poseBS);
            blendPoses(a);
        } else {
            applyPose(current, time, outT, outR, outS);
        }

        // local -> global
        for (int oi = 0; oi < asset.order.length; oi++) {
            int n = asset.order[oi];
            CharacterAsset.Node nd = asset.nodes[n];
            Mat4.composeTRS(localMat, outT[n * 3], outT[n * 3 + 1], outT[n * 3 + 2],
                    outR, n * 4, outS, n * 3);
            float[] g = globals[n];
            if (nd.parent >= 0 && globals[nd.parent] != null) {
                Mat4.multiply(g, globals[nd.parent], localMat);
            } else {
                System.arraycopy(localMat, 0, g, 0, 16);
            }
        }

        // joint matrices per skin: bone[j] = global(jointNode) * ibmPrime[j]
        for (int s = 0; s < asset.skins.length; s++) {
            CharacterAsset.Skin skin = asset.skins[s];
            float[] bm = boneMatrices[s];
            int jc = boneCounts[s];
            for (int j = 0; j < jc; j++) {
                int jn = skin.joints[j];
                float[] g = (jn >= 0 && jn < nodeCount) ? globals[jn] : null;
                if (g == null) {
                    System.arraycopy(skin.ibmPrime[j], 0, bm, j * 16, 16);
                } else {
                    Mat4.multiply(tmpMat, g, skin.ibmPrime[j]);
                    System.arraycopy(tmpMat, 0, bm, j * 16, 16);
                }
            }
            // Remaining slots stay identity.
            for (int j = jc; j < MAX_BONES; j++) {
                int o = j * 16;
                for (int k = 0; k < 16; k++) bm[o + k] = (k % 5 == 0) ? 1f : 0f;
            }
        }
    }

    private void blendPoses(float a) {
        float ia = 1f - a;
        int n3 = nodeCount * 3;
        for (int i = 0; i < n3; i++) {
            outT[i] = poseAT[i] * ia + poseBT[i] * a;
            outS[i] = poseAS[i] * ia + poseBS[i] * a;
        }
        for (int i = 0; i < nodeCount; i++) {
            int o = i * 4;
            tmpQuat[0] = poseAR[o]; tmpQuat[1] = poseAR[o + 1]; tmpQuat[2] = poseAR[o + 2]; tmpQuat[3] = poseAR[o + 3];
            // slerp(out, tmpQuat, poseB) -> reuse poseBR slot safely via local copy
            slerpInto(outR, o, tmpQuat, poseBR, o, a);
        }
    }

    private static void slerpInto(float[] out, int o, float[] a, float[] b, int bo, float t) {
        float ax = a[0], ay = a[1], az = a[2], aw = a[3];
        float bx = b[bo], by = b[bo + 1], bz = b[bo + 2], bw = b[bo + 3];
        float dot = ax * bx + ay * by + az * bz + aw * bw;
        if (dot < 0f) {
            dot = -dot;
            bx = -bx; by = -by; bz = -bz; bw = -bw;
        }
        float rx, ry, rz, rw;
        if (dot > 0.9995f) {
            rx = ax + (bx - ax) * t;
            ry = ay + (by - ay) * t;
            rz = az + (bz - az) * t;
            rw = aw + (bw - aw) * t;
        } else {
            if (dot > 1f) dot = 1f;
            float theta = (float) Math.acos(dot);
            float sinTheta = (float) Math.sin(theta);
            float w0 = (float) Math.sin((1f - t) * theta) / sinTheta;
            float w1 = (float) Math.sin(t * theta) / sinTheta;
            rx = ax * w0 + bx * w1;
            ry = ay * w0 + by * w1;
            rz = az * w0 + bz * w1;
            rw = aw * w0 + bw * w1;
        }
        float l = (float) Math.sqrt(rx * rx + ry * ry + rz * rz + rw * rw);
        if (l > 1e-8f) {
            float inv = 1f / l;
            rx *= inv; ry *= inv; rz *= inv; rw *= inv;
        } else {
            rx = 0; ry = 0; rz = 0; rw = 1;
        }
        out[o] = rx; out[o + 1] = ry; out[o + 2] = rz; out[o + 3] = rw;
    }

    /** Writes base pose then all channels of the clip sampled at time t. */
    private void applyPose(CharacterAsset.Clip clip, float t, float[] T, float[] R, float[] S) {
        System.arraycopy(baseT, 0, T, 0, baseT.length);
        System.arraycopy(baseR, 0, R, 0, baseR.length);
        System.arraycopy(baseS, 0, S, 0, baseS.length);
        if (clip == null) return;
        for (int ci = 0; ci < clip.channels.size(); ci++) {
            ChannelSample.sample(clip.channels.get(ci), t, T, R, S);
        }
    }

    public float[] getBoneMatrices(int skinIndex) {
        return boneMatrices[skinIndex];
    }

    public int getBoneCount(int skinIndex) {
        return boneCounts[skinIndex];
    }

    /** Samples one animation channel at time t into the pose arrays. */
    static final class ChannelSample {
        private ChannelSample() {}

        static void sample(CharacterAsset.Channel ch, float t, float[] T, float[] R, float[] S) {
            float[] times = ch.times;
            int n = times.length;
            if (n == 0) return;
            int comps = ch.comps();
            float[] v = ch.values;
            int v0, v1;
            float alpha;
            if (t <= times[0]) {
                v0 = 0; v1 = 0; alpha = 0f;
            } else if (t >= times[n - 1]) {
                v0 = n - 1; v1 = n - 1; alpha = 0f;
            } else {
                int lo = 0, hi = n - 1;
                while (hi - lo > 1) {
                    int mid = (lo + hi) >>> 1;
                    if (times[mid] <= t) lo = mid; else hi = mid;
                }
                v0 = lo; v1 = hi;
                float span = times[v1] - times[v0];
                alpha = span > 1e-9f ? (t - times[v0]) / span : 0f;
                if (ch.step) alpha = 0f;
            }
            int o0 = v0 * comps, o1 = v1 * comps;
            if (ch.path == CharacterAsset.PATH_R) {
                int ro = ch.node * 4;
                if (v0 == v1 || alpha <= 0f) {
                    R[ro] = v[o0]; R[ro + 1] = v[o0 + 1]; R[ro + 2] = v[o0 + 2]; R[ro + 3] = v[o0 + 3];
                } else {
                    float ax = v[o0], ay = v[o0 + 1], az = v[o0 + 2], aw = v[o0 + 3];
                    float bx = v[o1], by = v[o1 + 1], bz = v[o1 + 2], bw = v[o1 + 3];
                    float dot = ax * bx + ay * by + az * bz + aw * bw;
                    if (dot < 0f) { bx = -bx; by = -by; bz = -bz; bw = -bw; dot = -dot; }
                    float rx, ry, rz, rw;
                    if (dot > 0.9995f) {
                        rx = ax + (bx - ax) * alpha;
                        ry = ay + (by - ay) * alpha;
                        rz = az + (bz - az) * alpha;
                        rw = aw + (bw - aw) * alpha;
                    } else {
                        if (dot > 1f) dot = 1f;
                        float theta = (float) Math.acos(dot);
                        float sinTheta = (float) Math.sin(theta);
                        float w0 = (float) Math.sin((1f - alpha) * theta) / sinTheta;
                        float w1 = (float) Math.sin(alpha * theta) / sinTheta;
                        rx = ax * w0 + bx * w1;
                        ry = ay * w0 + by * w1;
                        rz = az * w0 + bz * w1;
                        rw = aw * w0 + bw * w1;
                    }
                    float l = (float) Math.sqrt(rx * rx + ry * ry + rz * rz + rw * rw);
                    if (l > 1e-8f) {
                        float inv = 1f / l;
                        R[ro] = rx * inv; R[ro + 1] = ry * inv; R[ro + 2] = rz * inv; R[ro + 3] = rw * inv;
                    } else {
                        R[ro] = 0f; R[ro + 1] = 0f; R[ro + 2] = 0f; R[ro + 3] = 1f;
                    }
                }
            } else if (ch.path == CharacterAsset.PATH_T) {
                int to = ch.node * 3;
                if (v0 == v1 || alpha <= 0f) {
                    T[to] = v[o0]; T[to + 1] = v[o0 + 1]; T[to + 2] = v[o0 + 2];
                } else {
                    T[to] = v[o0] + (v[o1] - v[o0]) * alpha;
                    T[to + 1] = v[o0 + 1] + (v[o1 + 1] - v[o0 + 1]) * alpha;
                    T[to + 2] = v[o0 + 2] + (v[o1 + 2] - v[o0 + 2]) * alpha;
                }
            } else { // PATH_S
                int so = ch.node * 3;
                if (v0 == v1 || alpha <= 0f) {
                    S[so] = v[o0]; S[so + 1] = v[o0 + 1]; S[so + 2] = v[o0 + 2];
                } else {
                    S[so] = v[o0] + (v[o1] - v[o0]) * alpha;
                    S[so + 1] = v[o0 + 1] + (v[o1 + 1] - v[o0 + 1]) * alpha;
                    S[so + 2] = v[o0 + 2] + (v[o1 + 2] - v[o0 + 2]) * alpha;
                }
            }
        }
    }
}
