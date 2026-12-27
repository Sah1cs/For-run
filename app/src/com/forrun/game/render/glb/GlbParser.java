package com.forrun.game.render.glb;

import com.forrun.game.render.math.Mat4;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Binary glTF 2.0 (.glb) parser producing a {@link CharacterAsset}.
 * Pure Java (org.json only), no android imports -> testable on the JVM.
 *
 * Supported: GLB container, embedded buffer 0, bufferViews (with byteStride),
 * accessors (component types 5120-5126, normalized), triangles, POSITION / NORMAL /
 * COLOR_0 / JOINTS_0 / WEIGHTS_0 / indices, materials baseColorFactor, node hierarchy
 * (TRS or matrix), skin (inverseBindMatrices, max 24 joints used), animations
 * (translation / rotation / scale, LINEAR / STEP; CUBICSPLINE is squeezed to its value keys).
 * Textures / images / morph targets / sparse accessors / external buffers are ignored.
 */
public final class GlbParser {
    private static final int GLB_MAGIC = 0x46546C67; // "glTF"
    private static final int CHUNK_JSON = 0x4E4F534A;
    private static final int CHUNK_BIN = 0x004E4942;

    private final JSONObject root;
    private final JSONArray accessors;
    private final JSONArray views;
    private final ByteBuffer bin;

    private GlbParser(JSONObject root, ByteBuffer bin) {
        this.root = root;
        this.bin = bin;
        this.accessors = root.optJSONArray("accessors");
        this.views = root.optJSONArray("bufferViews");
    }

    public static CharacterAsset parse(byte[] glb) {
        if (glb == null || glb.length < 20) throw new IllegalArgumentException("GLB too small");
        try {
            ByteBuffer bb = ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN);
            int magic = bb.getInt(0);
            if (magic != GLB_MAGIC) throw new IllegalArgumentException("Not a GLB file (bad magic)");
            int version = bb.getInt(4);
            if (version != 2) throw new IllegalArgumentException("Unsupported GLB version " + version);
            int total = bb.getInt(8);
            if (total <= 0 || total > glb.length) total = glb.length;

            String jsonText = null;
            ByteBuffer bin = null;
            int off = 12;
            while (off + 8 <= total) {
                int clen = bb.getInt(off);
                int ctype = bb.getInt(off + 4);
                int start = off + 8;
                if (clen < 0 || start + clen > glb.length) break;
                if (ctype == CHUNK_JSON && jsonText == null) {
                    jsonText = new String(glb, start, clen, StandardCharsets.UTF_8);
                } else if (ctype == CHUNK_BIN && bin == null) {
                    bin = ByteBuffer.wrap(glb, start, clen).slice().order(ByteOrder.LITTLE_ENDIAN);
                }
                off = start + clen;
                off = (off + 3) & ~3; // chunks are 4-byte aligned
            }
            if (jsonText == null) throw new IllegalArgumentException("GLB has no JSON chunk");
            JSONObject root = new JSONObject(jsonText.trim());
            return new GlbParser(root, bin).build();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("GLB parse failed: " + e, e);
        }
    }

    // ------------------------------------------------------------------ build

    private CharacterAsset build() throws Exception {
        CharacterAsset asset = new CharacterAsset();

        // --- nodes
        JSONArray nodesJ = root.optJSONArray("nodes");
        int nodeCount = nodesJ == null ? 0 : nodesJ.length();
        CharacterAsset.Node[] nodes = new CharacterAsset.Node[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            JSONObject n = nodesJ.getJSONObject(i);
            CharacterAsset.Node node = new CharacterAsset.Node();
            node.name = n.optString("name", "");
            if (n.has("matrix")) {
                JSONArray mj = n.getJSONArray("matrix");
                float[] m = new float[16];
                for (int k = 0; k < 16 && k < mj.length(); k++) m[k] = (float) mj.getDouble(k);
                Mat4.decompose(m, node.t, node.r, node.s);
            } else {
                copyArray(n.optJSONArray("translation"), node.t, 0f);
                copyArray(n.optJSONArray("rotation"), node.r, Float.NaN);
                if (!n.has("rotation")) { node.r[0] = 0; node.r[1] = 0; node.r[2] = 0; node.r[3] = 1; }
                copyArray(n.optJSONArray("scale"), node.s, 1f);
            }
            node.mesh = n.optInt("mesh", -1);
            node.skin = n.optInt("skin", -1);
            nodes[i] = node;
        }
        for (int i = 0; i < nodeCount; i++) {
            JSONArray children = nodesJ.getJSONObject(i).optJSONArray("children");
            if (children == null) continue;
            for (int c = 0; c < children.length(); c++) {
                int ci = children.getInt(c);
                if (ci >= 0 && ci < nodeCount) nodes[ci].parent = i;
            }
        }
        asset.nodes = nodes;
        asset.order = buildOrder(nodes);

        float[][] global = new float[nodeCount][16];
        float[] local = new float[16];
        for (int oi = 0; oi < asset.order.length; oi++) {
            int i = asset.order[oi];
            CharacterAsset.Node n = nodes[i];
            Mat4.composeTRS(local, n.t[0], n.t[1], n.t[2], n.r, 0, n.s, 0);
            if (n.parent < 0 || global[n.parent] == null) {
                System.arraycopy(local, 0, global[i], 0, 16);
            } else {
                Mat4.multiply(global[i], global[n.parent], local);
            }
        }

        // --- raw glTF skins
        JSONArray skinsJ = root.optJSONArray("skins");
        int gltfSkinCount = skinsJ == null ? 0 : skinsJ.length();
        int[][] gltfSkinJoints = new int[gltfSkinCount][];
        float[][][] gltfSkinIbm = new float[gltfSkinCount][][];
        for (int s = 0; s < gltfSkinCount; s++) {
            JSONObject sk = skinsJ.getJSONObject(s);
            JSONArray joints = sk.optJSONArray("joints");
            int jc = joints == null ? 0 : joints.length();
            gltfSkinJoints[s] = new int[jc];
            for (int j = 0; j < jc; j++) gltfSkinJoints[s][j] = joints.getInt(j);
            float[] ibmFlat = null;
            if (sk.has("inverseBindMatrices")) {
                ibmFlat = readFloats(sk.getInt("inverseBindMatrices"));
            }
            gltfSkinIbm[s] = new float[jc][];
            for (int j = 0; j < jc; j++) {
                if (ibmFlat != null && (j + 1) * 16 <= ibmFlat.length) {
                    float[] m = new float[16];
                    System.arraycopy(ibmFlat, j * 16, m, 0, 16);
                    gltfSkinIbm[s][j] = m;
                } else {
                    gltfSkinIbm[s][j] = Mat4.identity();
                }
            }
        }

        // --- runtime skins (deduplicated by gltf skin + mesh node)
        List<CharacterAsset.Skin> runtimeSkins = new ArrayList<>();
        Map<String, Integer> skinKeyToRuntime = new HashMap<>();
        List<CharacterAsset.Primitive> prims = new ArrayList<>();

        JSONArray meshesJ = root.optJSONArray("meshes");
        JSONArray materialsJ = root.optJSONArray("materials");
        if (meshesJ != null) {
            for (int ni = 0; ni < nodeCount; ni++) {
                CharacterAsset.Node node = nodes[ni];
                if (node.mesh < 0 || node.mesh >= meshesJ.length()) continue;
                JSONObject mesh = meshesJ.getJSONObject(node.mesh);
                JSONArray primsJ = mesh.optJSONArray("primitives");
                if (primsJ == null) continue;
                for (int pi = 0; pi < primsJ.length(); pi++) {
                    JSONObject p = primsJ.getJSONObject(pi);
                    int mode = p.optInt("mode", 4);
                    if (mode != 4) continue; // triangles only
                    CharacterAsset.Primitive prim = buildPrimitive(p, materialsJ, ni, global, nodeCount);
                    if (prim == null) continue;

                    boolean skinned = node.skin >= 0 && node.skin < gltfSkinCount && prim.skinIndex == -2;
                    CharacterAsset.Skin rs;
                    int[] remap = null;
                    if (skinned) {
                        String key = "s" + node.skin + "@" + ni;
                        Integer rIdx = skinKeyToRuntime.get(key);
                        if (rIdx == null) {
                            rs = new CharacterAsset.Skin();
                            rs.meshNode = ni;
                            int[] gj = gltfSkinJoints[node.skin];
                            float[][] gibm = gltfSkinIbm[node.skin];
                            int jc = Math.min(gj.length, CharacterAsset.MAX_BONES);
                            rs.joints = new int[jc];
                            rs.ibmPrime = new float[jc][];
                            float[] invNode = new float[16];
                            if (!Mat4.invert(invNode, global[ni])) Mat4.setIdentity(invNode);
                            for (int j = 0; j < jc; j++) {
                                int jn = gj[j];
                                rs.joints[j] = (jn >= 0 && jn < nodeCount) ? jn : -1;
                                rs.ibmPrime[j] = new float[16];
                                Mat4.multiply(rs.ibmPrime[j], invNode, gibm[j]);
                            }
                            skinKeyToRuntime.put(key, runtimeSkins.size());
                            runtimeSkins.add(rs);
                            rIdx = runtimeSkins.size() - 1;
                        } else {
                            rs = runtimeSkins.get(rIdx);
                        }
                        prim.skinIndex = rIdx;
                        if (gltfSkinJoints[node.skin].length > CharacterAsset.MAX_BONES) {
                            remap = new int[gltfSkinJoints[node.skin].length];
                            for (int j = 0; j < remap.length; j++) remap[j] = j < CharacterAsset.MAX_BONES ? j : 0;
                        }
                    } else {
                        String key = "n" + ni;
                        Integer rIdx = skinKeyToRuntime.get(key);
                        if (rIdx == null) {
                            rs = new CharacterAsset.Skin();
                            rs.meshNode = ni;
                            rs.joints = new int[]{ni};
                            rs.ibmPrime = new float[][]{Mat4.identity()};
                            skinKeyToRuntime.put(key, runtimeSkins.size());
                            runtimeSkins.add(rs);
                            rIdx = runtimeSkins.size() - 1;
                        }
                        prim.skinIndex = rIdx;
                    }
                    if (remap != null) applyJointRemap(prim, remap);
                    prims.add(prim);
                }
            }
        }

        if (prims.isEmpty()) throw new IllegalArgumentException("GLB contains no triangle primitives");
        asset.skins = runtimeSkins.toArray(new CharacterAsset.Skin[0]);
        asset.primitives = prims.toArray(new CharacterAsset.Primitive[0]);
        asset.clips = buildClips(nodeCount);
        return asset;
    }

    /** Returns a primitive with geometry filled in; skinIndex = -2 means "wants a skinned binding". */
    private CharacterAsset.Primitive buildPrimitive(JSONObject p, JSONArray materialsJ, int nodeIdx,
                                                     float[][] global, int nodeCount) throws Exception {
        JSONObject attrs = p.optJSONObject("attributes");
        if (attrs == null || !attrs.has("POSITION")) return null;
        float[] pos = readFloats(attrs.getInt("POSITION"));
        int vc = pos.length / 3;
        if (vc <= 0) return null;

        CharacterAsset.Primitive prim = new CharacterAsset.Primitive();
        prim.vertexCount = vc;
        prim.positions = pos;

        // material
        float[] baseColor = {0.8f, 0.8f, 0.8f, 1f};
        int matIdx = p.optInt("material", -1);
        if (materialsJ != null && matIdx >= 0 && matIdx < materialsJ.length()) {
            JSONObject mat = materialsJ.getJSONObject(matIdx);
            prim.materialName = mat.optString("name", "");
            JSONObject pbr = mat.optJSONObject("pbrMetallicRoughness");
            if (pbr != null && pbr.has("baseColorFactor")) {
                JSONArray f = pbr.getJSONArray("baseColorFactor");
                for (int k = 0; k < 4 && k < f.length(); k++) baseColor[k] = (float) f.getDouble(k);
            }
        }

        // indices
        int[] indices;
        if (p.has("indices")) {
            int[] raw = readInts(p.getInt("indices"));
            int tri = (raw.length / 3) * 3;
            indices = new int[tri];
            for (int i = 0; i < tri; i++) {
                int v = raw[i];
                indices[i] = (v >= 0 && v < vc) ? v : 0;
            }
        } else {
            indices = new int[(vc / 3) * 3];
            for (int i = 0; i < indices.length; i++) indices[i] = i;
        }
        if (indices.length < 3) return null;
        prim.indices = indices;

        // normals
        float[] nrm = null;
        if (attrs.has("NORMAL")) {
            float[] raw = readFloats(attrs.getInt("NORMAL"));
            if (raw.length == vc * 3) nrm = raw;
        }
        if (nrm == null) nrm = computeNormals(pos, indices, vc);
        prim.normals = nrm;

        // colors = baseColor * vertex color (if any)
        float[] colors = new float[vc * 4];
        if (attrs.has("COLOR_0")) {
            float[] vc0 = readFloats(attrs.getInt("COLOR_0"));
            int comps = vc > 0 ? vc0.length / vc : 0;
            if (comps == 3 || comps == 4) {
                for (int i = 0; i < vc; i++) {
                    colors[i * 4] = clamp01(vc0[i * comps]) * baseColor[0];
                    colors[i * 4 + 1] = clamp01(vc0[i * comps + 1]) * baseColor[1];
                    colors[i * 4 + 2] = clamp01(vc0[i * comps + 2]) * baseColor[2];
                    colors[i * 4 + 3] = (comps == 4 ? clamp01(vc0[i * comps + 3]) : 1f) * baseColor[3];
                }
            } else {
                fillColors(colors, vc, baseColor);
            }
        } else {
            fillColors(colors, vc, baseColor);
        }
        prim.colors = colors;

        // skin weights
        int[] joints = new int[vc * 4];
        float[] weights = new float[vc * 4];
        boolean skinned = attrs.has("JOINTS_0") && attrs.has("WEIGHTS_0");
        if (skinned) {
            int[] rawJ = readInts(attrs.getInt("JOINTS_0"));
            float[] rawW = readFloats(attrs.getInt("WEIGHTS_0"));
            boolean okJ = rawJ.length == vc * 4;
            boolean okW = rawW.length == vc * 4;
            if (okJ && okW) {
                for (int i = 0; i < vc; i++) {
                    float sum = 0f;
                    for (int k = 0; k < 4; k++) {
                        int j = rawJ[i * 4 + k];
                        float w = rawW[i * 4 + k];
                        if (j < 0) { j = 0; w = 0f; }
                        if (w < 0f || Float.isNaN(w)) w = 0f;
                        joints[i * 4 + k] = j;
                        weights[i * 4 + k] = w;
                        sum += w;
                    }
                    if (sum > 1e-6f) {
                        float inv = 1f / sum;
                        for (int k = 0; k < 4; k++) weights[i * 4 + k] *= inv;
                    } else {
                        joints[i * 4] = 0;
                        weights[i * 4] = 1f;
                    }
                }
                prim.skinIndex = -2;
            } else {
                skinned = false;
            }
        }
        if (!skinned) {
            for (int i = 0; i < vc; i++) {
                joints[i * 4] = 0;
                weights[i * 4] = 1f;
            }
            prim.skinIndex = -1;
        }
        prim.joints = joints;
        prim.weights = weights;
        return prim;
    }

    private static void applyJointRemap(CharacterAsset.Primitive prim, int[] remap) {
        int vc = prim.vertexCount;
        for (int i = 0; i < vc; i++) {
            float sum = 0f;
            for (int k = 0; k < 4; k++) {
                int j = prim.joints[i * 4 + k];
                j = (j >= 0 && j < remap.length) ? remap[j] : 0;
                prim.joints[i * 4 + k] = j;
                sum += prim.weights[i * 4 + k];
            }
            if (sum > 1e-6f) {
                for (int k = 0; k < 4; k++) prim.weights[i * 4 + k] /= sum;
            } else {
                prim.joints[i * 4] = 0;
                prim.weights[i * 4] = 1f;
            }
        }
    }

    private static void fillColors(float[] colors, int vc, float[] c) {
        for (int i = 0; i < vc; i++) {
            colors[i * 4] = c[0];
            colors[i * 4 + 1] = c[1];
            colors[i * 4 + 2] = c[2];
            colors[i * 4 + 3] = c[3];
        }
    }

    private static float clamp01(float v) {
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }

    private static float[] computeNormals(float[] pos, int[] indices, int vc) {
        float[] n = new float[vc * 3];
        for (int t = 0; t + 2 < indices.length; t += 3) {
            int ia = indices[t], ib = indices[t + 1], ic = indices[t + 2];
            float ax = pos[ia * 3], ay = pos[ia * 3 + 1], az = pos[ia * 3 + 2];
            float e1x = pos[ib * 3] - ax, e1y = pos[ib * 3 + 1] - ay, e1z = pos[ib * 3 + 2] - az;
            float e2x = pos[ic * 3] - ax, e2y = pos[ic * 3 + 1] - ay, e2z = pos[ic * 3 + 2] - az;
            float nx = e1y * e2z - e1z * e2y;
            float ny = e1z * e2x - e1x * e2z;
            float nz = e1x * e2y - e1y * e2x;
            n[ia * 3] += nx; n[ia * 3 + 1] += ny; n[ia * 3 + 2] += nz;
            n[ib * 3] += nx; n[ib * 3 + 1] += ny; n[ib * 3 + 2] += nz;
            n[ic * 3] += nx; n[ic * 3 + 1] += ny; n[ic * 3 + 2] += nz;
        }
        for (int i = 0; i < vc; i++) {
            float x = n[i * 3], y = n[i * 3 + 1], z = n[i * 3 + 2];
            float l = (float) Math.sqrt(x * x + y * y + z * z);
            if (l > 1e-8f) {
                n[i * 3] = x / l; n[i * 3 + 1] = y / l; n[i * 3 + 2] = z / l;
            } else {
                n[i * 3] = 0f; n[i * 3 + 1] = 1f; n[i * 3 + 2] = 0f;
            }
        }
        return n;
    }

    private CharacterAsset.Clip[] buildClips(int nodeCount) throws Exception {
        JSONArray animsJ = root.optJSONArray("animations");
        if (animsJ == null) return new CharacterAsset.Clip[0];
        List<CharacterAsset.Clip> out = new ArrayList<>();
        for (int ai = 0; ai < animsJ.length(); ai++) {
            JSONObject a = animsJ.getJSONObject(ai);
            CharacterAsset.Clip clip = new CharacterAsset.Clip();
            clip.name = a.optString("name", "clip" + ai);
            JSONArray samplers = a.optJSONArray("samplers");
            JSONArray channelsJ = a.optJSONArray("channels");
            if (samplers == null || channelsJ == null) continue;
            float duration = 0f;
            for (int ci = 0; ci < channelsJ.length(); ci++) {
                JSONObject ch = channelsJ.getJSONObject(ci);
                JSONObject target = ch.optJSONObject("target");
                int sampler = ch.optInt("sampler", -1);
                if (target == null || sampler < 0 || sampler >= samplers.length()) continue;
                int node = target.optInt("node", -1);
                if (node < 0 || node >= nodeCount) continue;
                String pathStr = target.optString("path", "");
                int path;
                if ("translation".equals(pathStr)) path = CharacterAsset.PATH_T;
                else if ("rotation".equals(pathStr)) path = CharacterAsset.PATH_R;
                else if ("scale".equals(pathStr)) path = CharacterAsset.PATH_S;
                else continue; // morph weights etc. ignored

                JSONObject smp = samplers.getJSONObject(sampler);
                float[] times = readFloats(smp.getInt("input"));
                int n = times.length;
                if (n == 0) continue;
                float[] raw = readFloats(smp.getInt("output"));
                String interp = smp.optString("interpolation", "LINEAR");
                int comps = path == CharacterAsset.PATH_R ? 4 : 3;
                float[] values;
                if (raw.length == n * comps) {
                    values = raw;
                } else if (raw.length == n * comps * 3) {
                    // CUBICSPLINE: keep the middle (value) key of each triple, sampled linearly
                    values = new float[n * comps];
                    for (int k = 0; k < n; k++) {
                        System.arraycopy(raw, (k * 3 + 1) * comps, values, k * comps, comps);
                    }
                } else {
                    continue;
                }
                CharacterAsset.Channel c = new CharacterAsset.Channel();
                c.node = node;
                c.path = path;
                c.times = times;
                c.values = values;
                c.step = "STEP".equals(interp);
                clip.channels.add(c);
                if (times[n - 1] > duration) duration = times[n - 1];
            }
            clip.duration = Math.max(duration, 0.001f);
            out.add(clip);
        }
        return out.toArray(new CharacterAsset.Clip[0]);
    }

    // ------------------------------------------------------------- accessors

    private static int[] buildOrder(CharacterAsset.Node[] nodes) {
        int n = nodes.length;
        int[] order = new int[n];
        boolean[] done = new boolean[n];
        int head = 0, tail = 0;
        for (int i = 0; i < n; i++) {
            if (nodes[i].parent < 0) { order[tail++] = i; done[i] = true; }
        }
        // BFS from the roots: children are only appended once their parent is already placed
        // (nodes may be stored in any order in the GLB).
        while (head < tail) {
            int p = order[head++];
            for (int i = 0; i < n; i++) {
                if (!done[i] && nodes[i].parent == p) {
                    order[tail++] = i;
                    done[i] = true;
                }
            }
        }
        // Any remaining (cycles / malformed parents): append in index order
        for (int i = 0; i < n; i++) {
            if (!done[i]) { order[tail++] = i; done[i] = true; }
        }
        return order;
    }

    private static int compsForType(String type) {
        if ("SCALAR".equals(type)) return 1;
        if ("VEC2".equals(type)) return 2;
        if ("VEC3".equals(type)) return 3;
        if ("VEC4".equals(type)) return 4;
        if ("MAT2".equals(type)) return 4;
        if ("MAT3".equals(type)) return 9;
        if ("MAT4".equals(type)) return 16;
        throw new IllegalArgumentException("Unknown accessor type " + type);
    }

    private static int componentSize(int ct) {
        switch (ct) {
            case 5120: case 5121: return 1;
            case 5122: case 5123: return 2;
            case 5125: case 5126: return 4;
            default: throw new IllegalArgumentException("Unknown componentType " + ct);
        }
    }

    private float readComp(int offset, int ct, boolean normalized) {
        switch (ct) {
            case 5120: { // BYTE
                byte b = bin.get(offset);
                return normalized ? Math.max(b / 127f, -1f) : b;
            }
            case 5121: { // UNSIGNED_BYTE
                int u = bin.get(offset) & 0xFF;
                return normalized ? u / 255f : u;
            }
            case 5122: { // SHORT
                short s = bin.getShort(offset);
                return normalized ? Math.max(s / 32767f, -1f) : s;
            }
            case 5123: { // UNSIGNED_SHORT
                int u = bin.getShort(offset) & 0xFFFF;
                return normalized ? u / 65535f : u;
            }
            case 5125: { // UNSIGNED_INT
                long u = bin.getInt(offset) & 0xFFFFFFFFL;
                return normalized ? (float) (u / 4294967295.0) : (float) u;
            }
            case 5126:
                return bin.getFloat(offset);
            default:
                throw new IllegalArgumentException("Unknown componentType " + ct);
        }
    }

    private float[] readFloats(int accessorIndex) throws Exception {
        JSONObject acc = accessors.getJSONObject(accessorIndex);
        int count = acc.optInt("count", 0);
        int comps = compsForType(acc.optString("type", "SCALAR"));
        int ct = acc.getInt("componentType");
        boolean norm = acc.optBoolean("normalized", false);
        float[] out = new float[count * comps];
        if (count == 0 || !acc.has("bufferView")) return out;
        if (bin == null) throw new IllegalArgumentException("GLB has no BIN chunk");
        JSONObject view = views.getJSONObject(acc.getInt("bufferView"));
        if (view.optInt("buffer", 0) != 0) throw new IllegalArgumentException("External buffers unsupported");
        int csize = componentSize(ct);
        int elemSize = comps * csize;
        int stride = view.optInt("byteStride", 0);
        if (stride <= 0) stride = elemSize;
        int base = view.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0);
        long end = (long) base + (long) (count - 1) * stride + elemSize;
        if (base < 0 || end > bin.limit()) throw new IllegalArgumentException("Accessor out of bounds");
        for (int i = 0; i < count; i++) {
            int row = base + i * stride;
            int o = i * comps;
            for (int c = 0; c < comps; c++) {
                out[o + c] = readComp(row + c * csize, ct, norm);
            }
        }
        return out;
    }

    private int[] readInts(int accessorIndex) throws Exception {
        JSONObject acc = accessors.getJSONObject(accessorIndex);
        int count = acc.optInt("count", 0);
        int comps = compsForType(acc.optString("type", "SCALAR"));
        int ct = acc.getInt("componentType");
        int[] out = new int[count * comps];
        if (count == 0 || !acc.has("bufferView")) return out;
        if (bin == null) throw new IllegalArgumentException("GLB has no BIN chunk");
        JSONObject view = views.getJSONObject(acc.getInt("bufferView"));
        if (view.optInt("buffer", 0) != 0) throw new IllegalArgumentException("External buffers unsupported");
        int csize = componentSize(ct);
        int elemSize = comps * csize;
        int stride = view.optInt("byteStride", 0);
        if (stride <= 0) stride = elemSize;
        int base = view.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0);
        long end = (long) base + (long) (count - 1) * stride + elemSize;
        if (base < 0 || end > bin.limit()) throw new IllegalArgumentException("Accessor out of bounds");
        boolean unsupported = false;
        for (int i = 0; i < count; i++) {
            int row = base + i * stride;
            for (int c = 0; c < comps; c++) {
                int o = row + c * csize;
                int v;
                switch (ct) {
                    case 5120: v = bin.get(o); break;
                    case 5121: v = bin.get(o) & 0xFF; break;
                    case 5122: v = bin.getShort(o); break;
                    case 5123: v = bin.getShort(o) & 0xFFFF; break;
                    case 5125: {
                        long u = bin.getInt(o) & 0xFFFFFFFFL;
                        v = u > Integer.MAX_VALUE ? 0 : (int) u;
                        break;
                    }
                    case 5126: v = (int) bin.getFloat(o); break;
                    default: unsupported = true; v = 0;
                }
                out[i * comps + c] = v;
            }
        }
        if (unsupported) throw new IllegalArgumentException("Unsupported integer componentType " + ct);
        return out;
    }

    private static void copyArray(JSONArray arr, float[] dst, float fill) {
        boolean useDefault = Float.isNaN(fill) ? false : true;
        if (useDefault) {
            for (int i = 0; i < dst.length; i++) dst[i] = fill;
        }
        if (arr == null) return;
        for (int i = 0; i < dst.length && i < arr.length(); i++) {
            dst[i] = (float) arr.optDouble(i, dst[i]);
        }
    }
}
