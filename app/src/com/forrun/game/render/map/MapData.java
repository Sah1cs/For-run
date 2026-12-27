package com.forrun.game.render.map;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Parsed map description (assets/map.json per docs/CONTRACT.md) + placeholder fallback.
 * Pure Java (org.json only), no android imports -> the gameplay layer can reuse this class
 * or keep using its own parser; the renderer only needs boxes/ground/atmosphere/spawn.
 */
public final class MapData {
    public String name = "For Run";
    public float width = 70f;
    public float depth = 70f;
    public final float[] groundColor = {0.16f, 0.16f, 0.14f};
    public final float[] sky = {0.09f, 0.13f, 0.16f};
    public final float[] fogColor = {0.14f, 0.16f, 0.19f};
    public float fogDensity = 0.012f;
    public final float[] sunDir = {-0.45f, 0.8f, 0.35f};
    public final float[] sunColor = {1.0f, 0.84f, 0.64f};
    public final float[] ambient = {0.47f, 0.51f, 0.60f};
    public float spawnX = 0f;
    public float spawnZ = 0f;
    public float spawnYaw = 0f;
    public boolean placeholder = false;

    public final List<Box> boxes = new ArrayList<>();
    public final List<Loot> loot = new ArrayList<>();
    public final List<Enemy> enemies = new ArrayList<>();
    /** Boxes with collide = true (includes synthetic perimeter walls). Rebuilt on load. */
    public final List<Box> colliders = new ArrayList<>();

    /** Axis-aligned cuboid: [x-sx/2, x+sx/2] x [y, y+h] x [z-sz/2, z+sz/2]. */
    public static final class Box {
        public String id = "";
        public String kind = "prop";
        public float x, y, z;
        public float sx = 1f, sz = 1f, h = 1f;
        public String colorHex = "#808080";
        public final float[] color = {0.5f, 0.5f, 0.5f};
        public boolean collide = true;
        public boolean vaultable = false;
        public boolean synthetic = false;

        public float minX() { return x - sx * 0.5f; }
        public float maxX() { return x + sx * 0.5f; }
        public float minZ() { return z - sz * 0.5f; }
        public float maxZ() { return z + sz * 0.5f; }
        public float top() { return y + h; }
    }

    public static final class Loot {
        public String id = "";
        public String type = "food";
        public float x, z;
        public int amount = 1;
    }

    public static final class Enemy {
        public String id = "";
        public String name = "";
        public float x, z, yaw;
        /** Each entry: {x, z, wait}. */
        public final List<float[]> patrol = new ArrayList<>();
    }

    // ------------------------------------------------------------------ load

    /** Parses map.json text. Never returns null; throws IllegalArgumentException on bad JSON. */
    public static MapData parse(String json) {
        try {
            JSONObject o = new JSONObject(json);
            MapData m = new MapData();
            m.name = o.optString("name", m.name);
            m.width = (float) o.optDouble("width", 70.0);
            m.depth = (float) o.optDouble("depth", 70.0);
            if (!(m.width > 4f)) m.width = 70f;
            if (!(m.depth > 4f)) m.depth = 70f;

            // Colors: accepts both the contract schema (nested "ground"/"atmosphere" with hex
            // strings) and the generated map.json schema (top-level *Color arrays, 0..255).
            JSONObject ground = o.optJSONObject("ground");
            if (ground != null) {
                parseColor(ground.optString("color", "#2a2823"), m.groundColor, 0f);
                srgbToLinear(m.groundColor);
            } else if (o.optJSONArray("groundColor") != null) {
                parseRgb255(o.optJSONArray("groundColor"), m.groundColor);
                srgbToLinear(m.groundColor);
            }
            JSONObject at = o.optJSONObject("atmosphere");
            if (at != null) {
                // sky is used directly as the GL clear color (display sRGB); everything else is linear
                parseColor(at.optString("sky", "#182029"), m.sky, 0f);
                parseColor(at.optString("fog", "#232830"), m.fogColor, 0f);
                srgbToLinear(m.fogColor);
                m.fogDensity = (float) at.optDouble("fogDensity", m.fogDensity);
                if (!(m.fogDensity >= 0f)) m.fogDensity = 0f;
                JSONArray sd = at.optJSONArray("sunDir");
                if (sd != null && sd.length() >= 3) setNormalized(m.sunDir, sd);
                parseColor(at.optString("sunColor", "#ffd7a3"), m.sunColor, 0f);
                srgbToLinear(m.sunColor);
                parseColor(at.optString("ambient", "#77839a"), m.ambient, 0f);
                srgbToLinear(m.ambient);
            } else {
                JSONArray sky = o.optJSONArray("skyColor");
                if (sky != null) parseRgb255(sky, m.sky); // display sRGB clear color
                JSONArray fog = o.optJSONArray("fogColor");
                if (fog != null) {
                    parseRgb255(fog, m.fogColor);
                    srgbToLinear(m.fogColor);
                }
                m.fogDensity = (float) o.optDouble("fogDensity", m.fogDensity);
                if (!(m.fogDensity >= 0f)) m.fogDensity = 0f;
                JSONArray sd = o.optJSONArray("sunDir");
                if (sd != null && sd.length() >= 3) setNormalized(m.sunDir, sd);
                JSONArray sc = o.optJSONArray("sunColor");
                if (sc != null) {
                    parseRgb255(sc, m.sunColor);
                    srgbToLinear(m.sunColor);
                }
                JSONArray amb = o.optJSONArray("ambient");
                if (amb != null) {
                    parseRgb255(amb, m.ambient);
                    srgbToLinear(m.ambient);
                }
            }
            JSONObject spawn = o.optJSONObject("spawn");
            if (spawn != null) {
                m.spawnX = (float) spawn.optDouble("x", 0.0);
                m.spawnZ = (float) spawn.optDouble("z", 0.0);
                m.spawnYaw = (float) spawn.optDouble("yaw", 0.0);
            }

            JSONArray boxes = o.optJSONArray("boxes");
            if (boxes != null) {
                for (int i = 0; i < boxes.length(); i++) {
                    JSONObject b = boxes.optJSONObject(i);
                    if (b == null) continue;
                    Box box = new Box();
                    box.id = b.optString("id", "box_" + i);
                    box.kind = b.optString("kind", "prop");
                    box.x = (float) b.optDouble("x", 0.0);
                    box.y = (float) b.optDouble("y", 0.0);
                    box.z = (float) b.optDouble("z", 0.0);
                    box.sx = Math.max(0.01f, (float) b.optDouble("sx", 1.0));
                    box.sz = Math.max(0.01f, (float) b.optDouble("sz", 1.0));
                    box.h = Math.max(0.0f, (float) b.optDouble("h", 1.0));
                    JSONArray colorArr = b.optJSONArray("color");
                    if (colorArr != null) {
                        parseRgb255(colorArr, box.color);
                        box.colorHex = "#" + hexByte(box.color[0]) + hexByte(box.color[1]) + hexByte(box.color[2]);
                    } else {
                        box.colorHex = b.optString("color", "#808080");
                        parseColor(box.colorHex, box.color, 0.5f);
                    }
                    srgbToLinear(box.color);
                    // visual-only kinds don't collide by default; everything else does
                    box.collide = b.optBoolean("collide", !isVisualOnlyKind(box.kind));
                    // generated map.json uses "vault": true, the contract schema "vaultable": true
                    box.vaultable = b.optBoolean("vaultable", b.optBoolean("vault", false));
                    m.boxes.add(box);
                }
            }

            JSONArray lootArr = o.optJSONArray("loot");
            if (lootArr != null) {
                for (int i = 0; i < lootArr.length(); i++) {
                    JSONObject l = lootArr.optJSONObject(i);
                    if (l == null) continue;
                    Loot lo = new Loot();
                    lo.id = l.optString("id", "loot_" + i);
                    // contract schema: "type"; generated map.json: "kind"
                    lo.type = l.optString("type", l.optString("kind", "food"));
                    lo.x = (float) l.optDouble("x", 0.0);
                    lo.z = (float) l.optDouble("z", 0.0);
                    lo.amount = l.optInt("amount", 1);
                    m.loot.add(lo);
                }
            }

            JSONArray enemyArr = o.optJSONArray("enemies");
            if (enemyArr != null) {
                for (int i = 0; i < enemyArr.length(); i++) {
                    JSONObject e = enemyArr.optJSONObject(i);
                    if (e == null) continue;
                    Enemy en = new Enemy();
                    en.id = e.optString("id", "enemy_" + i);
                    en.name = e.optString("name", en.id);
                    en.x = (float) e.optDouble("x", 0.0);
                    en.z = (float) e.optDouble("z", 0.0);
                    en.yaw = (float) e.optDouble("yaw", 0.0);
                    JSONArray patrol = e.optJSONArray("patrol");
                    if (patrol == null) patrol = e.optJSONArray("waypoints");
                    if (patrol != null) {
                        for (int p = 0; p < patrol.length(); p++) {
                            JSONObject wp = patrol.optJSONObject(p);
                            if (wp == null) continue;
                            en.patrol.add(new float[]{
                                    (float) wp.optDouble("x", 0.0),
                                    (float) wp.optDouble("z", 0.0),
                                    (float) wp.optDouble("wait", 0.0)});
                        }
                    }
                    m.enemies.add(en);
                }
            }

            m.finish();
            return m;
        } catch (Exception e) {
            throw new IllegalArgumentException("map.json parse failed: " + e.getMessage(), e);
        }
    }

    private void finish() {
        addPerimeterIfMissing();
        colliders.clear();
        for (Box b : boxes) {
            if (b.collide) colliders.add(b);
        }
    }

    /**
     * Adds simple perimeter walls for any map side that is not already covered by a
     * full-length colliding box within 3 m of the boundary. Added walls are tagged
     * synthetic = true and are visible + colliding.
     */
    public void addPerimeterIfMissing() {
        float hw = width * 0.5f, hd = depth * 0.5f;
        boolean hasPZ = false, hasNZ = false, hasPX = false, hasNX = false;
        for (Box b : boxes) {
            if (!b.collide) continue;
            if (b.z > 0 && b.maxZ() >= hd - 3.0f && b.sx >= width * 0.85f) hasPZ = true;
            if (b.z < 0 && b.minZ() <= -hd + 3.0f && b.sx >= width * 0.85f) hasNZ = true;
            if (b.x > 0 && b.maxX() >= hw - 3.0f && b.sz >= depth * 0.85f) hasPX = true;
            if (b.x < 0 && b.minX() <= -hw + 3.0f && b.sz >= depth * 0.85f) hasNX = true;
        }
        if (!hasPZ) boxes.add(wall("bounds_pz", 0f, hd - 0.5f, width, 1.0f, 3.2f));
        if (!hasNZ) boxes.add(wall("bounds_nz", 0f, -hd + 0.5f, width, 1.0f, 3.2f));
        if (!hasPX) boxes.add(wall("bounds_px", hw - 0.5f, 0f, 1.0f, depth, 3.2f));
        if (!hasNX) boxes.add(wall("bounds_nx", -hw + 0.5f, 0f, 1.0f, depth, 3.2f));
    }

    private static Box wall(String id, float x, float z, float sx, float sz, float h) {
        Box b = new Box();
        b.id = id;
        b.kind = "wall";
        b.x = x; b.y = 0f; b.z = z;
        b.sx = sx; b.sz = sz; b.h = h;
        b.colorHex = "#34383a";
        parseColor(b.colorHex, b.color, 0.2f);
        srgbToLinear(b.color);
        b.collide = true;
        b.vaultable = false;
        b.synthetic = true;
        return b;
    }

    /** Debug world used when assets/map.json is missing at build time. Never returns null. */
    public static MapData placeholder() {
        MapData m = new MapData();
        m.name = "For Run - Placeholder Block";
        m.placeholder = true;
        m.width = 70f;
        m.depth = 70f;
        float[] gc = {0.165f, 0.157f, 0.137f};
        System.arraycopy(gc, 0, m.groundColor, 0, 3);
        srgbToLinear(m.groundColor);
        float[] sky = {0.094f, 0.125f, 0.161f};
        System.arraycopy(sky, 0, m.sky, 0, 3); // display sRGB clear color
        float[] fog = {0.137f, 0.157f, 0.188f};
        System.arraycopy(fog, 0, m.fogColor, 0, 3);
        srgbToLinear(m.fogColor);
        m.fogDensity = 0.012f;
        m.sunDir[0] = -0.45f; m.sunDir[1] = 0.8f; m.sunDir[2] = 0.35f;
        norm(m.sunDir);
        float[] sun = {1.0f, 0.843f, 0.639f};
        System.arraycopy(sun, 0, m.sunColor, 0, 3);
        srgbToLinear(m.sunColor);
        float[] amb = {0.467f, 0.514f, 0.604f};
        System.arraycopy(amb, 0, m.ambient, 0, 3);
        srgbToLinear(m.ambient);
        m.spawnX = -29f;
        m.spawnZ = 29f;
        m.spawnYaw = 3.9f;

        addBox(m, "bld_a", "building", -8f, -12f, 12f, 10f, 5.0f, "#4a4d4f");
        addBox(m, "bld_b", "building", 15f, -18f, 9f, 9f, 4.2f, "#464a4d");
        addBox(m, "ruin_1", "building", 12f, 12f, 10f, 8f, 3.4f, "#514f4a");
        addBox(m, "wall_a", "wall", -6f, 16f, 0.6f, 12f, 2.6f, "#3b3d3c");
        addBox(m, "wall_b", "wall", -20f, 8f, 10f, 0.6f, 2.4f, "#3d3f3e");
        addBox(m, "crate_a", "cover", -22f, 20f, 2.2f, 2.2f, 1.6f, "#6b5a3e");
        addBox(m, "crate_b", "cover", -24.6f, 21.4f, 1.6f, 1.6f, 1.2f, "#5f5138");
        addBox(m, "barrel_a", "prop", -17f, 24f, 1.0f, 1.0f, 1.1f, "#4d5a5c");
        addBox(m, "low_wall", "vaultable", -18f, 12f, 6f, 0.6f, 0.9f, "#5a5a55").vaultable = true;
        addBox(m, "car_a", "prop", 2f, 24f, 4.2f, 1.9f, 1.4f, "#5b3a34");
        addBox(m, "debris_a", "debris", -12f, 26f, 3.0f, 2.0f, 0.5f, "#4b463f");
        addBox(m, "pallet_a", "prop", -27f, 14f, 1.2f, 1.2f, 0.9f, "#6d5b41");
        addBox(m, "fence_a", "wall", 24f, 2f, 0.4f, 16f, 2.0f, "#41474a");
        m.finish();
        return m;
    }

    private static Box addBox(MapData m, String id, String kind, float x, float z, float sx, float sz, float h, String hex) {
        Box b = new Box();
        b.id = id;
        b.kind = kind;
        b.x = x; b.y = 0f; b.z = z;
        b.sx = sx; b.sz = sz; b.h = h;
        b.colorHex = hex;
        parseColor(hex, b.color, 0.3f);
        srgbToLinear(b.color);
        b.collide = !"detail".equals(kind);
        m.boxes.add(b);
        return b;
    }

    private static void norm(float[] v) {
        float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (l > 1e-6f) { v[0] /= l; v[1] /= l; v[2] /= l; }
    }

    private static boolean isVisualOnlyKind(String kind) {
        return "detail".equals(kind) || "trim".equals(kind) || "decal".equals(kind)
                || "puddle".equals(kind);
    }

    /** Parses [r,g,b] with components 0..255 into 0..1 display-sRGB floats (out kept if invalid). */
    private static void parseRgb255(JSONArray a, float[] out) {
        if (a == null || a.length() < 3 || out == null || out.length < 3) return;
        out[0] = clamp01((float) a.optDouble(0, 0.0) / 255f);
        out[1] = clamp01((float) a.optDouble(1, 0.0) / 255f);
        out[2] = clamp01((float) a.optDouble(2, 0.0) / 255f);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static void setNormalized(float[] out, JSONArray a) {
        float x = (float) a.optDouble(0, 0), y = (float) a.optDouble(1, 1), z = (float) a.optDouble(2, 0);
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        if (l > 1e-6f) {
            out[0] = x / l; out[1] = y / l; out[2] = z / l;
        }
    }

    private static String hexByte(float v) {
        int i = Math.round(clamp01(v) * 255f);
        String s = Integer.toHexString(i);
        return s.length() == 1 ? "0" + s : s;
    }

    /** Converts in-place display-sRGB (0..1) color components into linear light space. */
    public static void srgbToLinear(float[] rgb) {
        for (int i = 0; i < rgb.length && i < 3; i++) {
            float c = rgb[i];
            if (c < 0f) c = 0f;
            if (c > 1f) c = 1f;
            rgb[i] = (float) Math.pow(c, 2.2);
        }
    }

    /**
     * Parses "#rrggbb" (or "#rrggbbaa"/"#rgb") into out[0..2] as given (display sRGB, 0..1);
     * uses def if invalid. Callers that render convert to linear with {@link #srgbToLinear}.
     */
    public static void parseColor(String hex, float[] out, float def) {
        float r = def, g = def, b = def;
        if (hex != null) {
            String s = hex.trim();
            if (s.startsWith("#")) s = s.substring(1);
            try {
                if (s.length() == 8) s = s.substring(0, 6);
                if (s.length() == 3) {
                    r = Integer.parseInt(s.substring(0, 1) + s.substring(0, 1), 16) / 255f;
                    g = Integer.parseInt(s.substring(1, 2) + s.substring(1, 2), 16) / 255f;
                    b = Integer.parseInt(s.substring(2, 3) + s.substring(2, 3), 16) / 255f;
                } else if (s.length() == 6) {
                    int v = Integer.parseInt(s, 16);
                    r = ((v >> 16) & 0xFF) / 255f;
                    g = ((v >> 8) & 0xFF) / 255f;
                    b = (v & 0xFF) / 255f;
                }
            } catch (NumberFormatException ignored) {
                r = g = b = def;
            }
        }
        out[0] = r; out[1] = g; out[2] = b;
    }
}
