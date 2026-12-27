package com.forrun.game.render.glb;

import java.util.ArrayList;
import java.util.List;

/**
 * Runtime character asset: geometry + skeleton + animation clips.
 * Produced either by {@link GlbParser} (from a .glb file) or by the procedural fallback builder.
 * Pure Java, no android imports.
 */
public final class CharacterAsset {
    /** Hard limit of the skinning shader uniform array (uBones[24]). */
    public static final int MAX_BONES = 24;

    public static final int PATH_T = 0;
    public static final int PATH_R = 1;
    public static final int PATH_S = 2;

    public static final class Node {
        public String name = "";
        public int parent = -1;
        public final float[] t = {0f, 0f, 0f};
        public final float[] r = {0f, 0f, 0f, 1f};
        public final float[] s = {1f, 1f, 1f};
        public int mesh = -1;
        public int skin = -1;
    }

    /** Skin binding: 24 or fewer joint slots. ibmPrime[j] = inv(meshNodeGlobal) * inverseBindMatrix[j]. */
    public static final class Skin {
        public int[] joints = new int[0];
        public float[][] ibmPrime = new float[0][];
        public int meshNode = -1;
    }

    public static final class Primitive {
        public float[] positions;   // 3 * vertexCount
        public float[] normals;     // 3 * vertexCount
        public float[] colors;      // 4 * vertexCount (albedo rgba)
        public int[] joints;        // 4 * vertexCount (joint slots, local to the skin)
        public float[] weights;     // 4 * vertexCount (sum ~= 1)
        public int[] indices;
        public int vertexCount;
        public int skinIndex = -1;
        public String materialName = "";
    }

    public static final class Channel {
        public int node;
        public int path = PATH_R;
        public float[] times;
        public float[] values; // times.length * comps (3 for T/S, 4 for R)
        public boolean step;

        public int comps() {
            return path == PATH_R ? 4 : 3;
        }
    }

    public static final class Clip {
        public String name = "";
        public float duration = 0f;
        public final List<Channel> channels = new ArrayList<>();
    }

    public Node[] nodes = new Node[0];
    /** Node indices ordered so that every parent comes before its children. */
    public int[] order = new int[0];
    public Skin[] skins = new Skin[0];
    public Primitive[] primitives = new Primitive[0];
    public Clip[] clips = new Clip[0];
    public String sourceName = "";

    public Clip findClip(String name) {
        if (name == null) return null;
        for (Clip c : clips) {
            if (name.equals(c.name)) return c;
        }
        return null;
    }
}
