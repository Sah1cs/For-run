package com.forrun.game.render.map;

import java.util.Arrays;
import java.util.List;

/**
 * Builds one merged static triangle mesh from MapData.
 * Vertex layout (12 floats): position3, normal3, linear color3, material3 = roughness,
 * specular, ambient-occlusion. Ground is a 48x48 grid with smooth per-vertex brightness
 * variation and box-proximity contact AO; boxes contribute 5 faces each (no bottom face).
 * Pure Java -> unit-testable on the JVM (winding / counts / material mapping).
 */
public final class MapMeshBuilder {
    public static final int FLOATS_PER_VERTEX = 12;
    public static final int GROUND_CELLS = 48;
    /** Contact-AO radius around low objects on the ground (metres). */
    public static final float CONTACT_RADIUS = 2.4f;

    public static final class Mesh {
        public final float[] data;
        public final int vertexCount;

        Mesh(float[] data, int vertexCount) {
            this.data = data;
            this.vertexCount = vertexCount;
        }
    }

    private MapMeshBuilder() {}

    /**
     * Material lookup for a box: returns {roughness, specular}. {@code luma} is the linear
     * luminance of the box color and {@code y} its base height. Dark elevated detail/trim
     * slabs are treated as glass (windows); rubber/dark ground clutter stays matte.
     */
    public static float[] materialFor(String kind, float luma, float y) {
        if ("puddle".equals(kind)) return new float[]{0.05f, 1.0f};
        if ("container".equals(kind) || "bus".equals(kind)) return new float[]{0.38f, 0.72f};
        boolean trimLike = "trim".equals(kind) || "detail".equals(kind);
        if (trimLike && luma < 0.045f && y >= 0.7f) return new float[]{0.12f, 0.90f}; // window glass
        if ("fence".equals(kind)) return new float[]{0.50f, 0.55f};
        if ("trim".equals(kind)) return new float[]{0.62f, 0.40f};
        if ("detail".equals(kind)) return new float[]{0.80f, 0.28f};
        if ("vault".equals(kind)) return new float[]{0.74f, 0.30f};
        if ("cover".equals(kind)) return new float[]{0.76f, 0.30f};
        if ("wall".equals(kind)) return new float[]{0.84f, 0.25f};
        if ("decal".equals(kind)) return new float[]{0.70f, 0.35f};
        return new float[]{0.80f, 0.30f};
    }

    public static Mesh build(MapData map) {
        Builder b = new Builder(8192);
        float hw = map.width * 0.5f;
        float hd = map.depth * 0.5f;
        float extentX = hw + 30f;
        float extentZ = hd + 30f;

        // --- ground: GROUND_CELLS^2 quads; per-corner noise + contact AO (continuous across cells)
        final int cells = GROUND_CELLS;
        float stepX = (extentX * 2f) / cells;
        float stepZ = (extentZ * 2f) / cells;
        float gr = map.groundColor[0], gg = map.groundColor[1], gb = map.groundColor[2];
        List<MapData.Box> boxes = map.boxes;
        for (int iz = 0; iz < cells; iz++) {
            float z0 = -extentZ + iz * stepZ;
            float z1 = z0 + stepZ;
            for (int ix = 0; ix < cells; ix++) {
                float x0 = -extentX + ix * stepX;
                float x1 = x0 + stepX;
                // two triangles, CCW seen from above (+Y); duplicated corners evaluate
                // identical colour/AO so adjacent cells join without seams
                groundVert(b, x0, z0, hw, hd, gr, gg, gb, boxes);
                groundVert(b, x0, z1, hw, hd, gr, gg, gb, boxes);
                groundVert(b, x1, z1, hw, hd, gr, gg, gb, boxes);
                groundVert(b, x0, z0, hw, hd, gr, gg, gb, boxes);
                groundVert(b, x1, z1, hw, hd, gr, gg, gb, boxes);
                groundVert(b, x1, z0, hw, hd, gr, gg, gb, boxes);
            }
        }

        // --- boxes
        for (int i = 0; i < boxes.size(); i++) {
            MapData.Box box = boxes.get(i);
            if (box.h <= 0.001f) continue;
            float x0 = box.minX(), x1 = box.maxX();
            float z0 = box.minZ(), z1 = box.maxZ();
            float y0 = box.y, y1 = box.y + box.h;
            float r = box.color[0], g = box.color[1], bl = box.color[2];
            float luma = 0.2126f * r + 0.7152f * g + 0.0722f * bl;
            float[] mat = materialFor(box.kind, luma, y0);
            float rough = mat[0], spec = mat[1];
            boolean grounded = box.y < 0.05f && !"decal".equals(box.kind) && !"puddle".equals(box.kind);
            float aoBottom = grounded ? 0.68f : 1.0f;
            float aoTop = 1.0f;
            // top (+Y)
            b.quad(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0f, 1f, 0f, r, g, bl,
                    rough, spec, aoTop, aoTop);
            // +Z
            b.quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0f, 0f, 1f, r, g, bl,
                    rough, spec, aoBottom, aoTop);
            // -Z
            b.quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0f, 0f, -1f, r, g, bl,
                    rough, spec, aoBottom, aoTop);
            // +X
            b.quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1f, 0f, 0f, r, g, bl,
                    rough, spec, aoBottom, aoTop);
            // -X
            b.quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1f, 0f, 0f, r, g, bl,
                    rough, spec, aoBottom, aoTop);
        }
        return b.toMesh();
    }

    /** Smooth deterministic ground brightness variation (per corner, continuous in x/z). */
    static float groundBrightness(float x, float z) {
        float n = 0.5f + 0.30f * (float) Math.sin(x * 0.21 + 1.3) * (float) Math.cos(z * 0.17 - 0.7)
                + 0.20f * (float) Math.sin(x * 0.53f - z * 0.41f);
        return 0.94f + 0.10f * n;
    }

    /** Contact ambient occlusion on the ground from nearby low boxes (1 = open, darker near walls). */
    static float groundAO(float x, float z, List<MapData.Box> boxes) {
        float ao = 1f;
        for (int i = 0; i < boxes.size(); i++) {
            MapData.Box box = boxes.get(i);
            if (box.h < 0.15f || box.y > 0.25f) continue;
            if ("decal".equals(box.kind) || "puddle".equals(box.kind)) continue;
            float minX = box.minX(), maxX = box.maxX(), minZ = box.minZ(), maxZ = box.maxZ();
            if (x < minX - CONTACT_RADIUS || x > maxX + CONTACT_RADIUS
                    || z < minZ - CONTACT_RADIUS || z > maxZ + CONTACT_RADIUS) continue;
            float dx = Math.max(Math.max(minX - x, 0f), x - maxX);
            float dz = Math.max(Math.max(minZ - z, 0f), z - maxZ);
            float d = (float) Math.sqrt(dx * dx + dz * dz);
            float f = 1f - d / CONTACT_RADIUS; // 1 at the footprint, 0 at the radius
            if (f <= 0f) continue;
            float strength = Math.min(0.46f, 0.10f + 0.13f * box.h);
            ao = Math.min(ao, 1f - strength * f * f);
        }
        return Math.max(0.5f, ao);
    }

    private static void groundVert(Builder b, float x, float z, float hw, float hd,
                                   float gr, float gg, float gb, List<MapData.Box> boxes) {
        float k = groundBrightness(x, z);
        // slightly darker inside the playable area for subtle contrast with the outer apron
        if (Math.abs(x) < hw && Math.abs(z) < hd) k *= 0.94f;
        float ao = groundAO(x, z, boxes);
        b.vert(x, 0f, z, 0f, 1f, 0f, gr * k, gg * k, gb * k, 0.86f, 0.22f, ao);
    }

    private static final class Builder {
        private float[] data;
        private int floats;
        private int vertexCount;

        Builder(int initialVerts) {
            data = new float[initialVerts * FLOATS_PER_VERTEX];
        }

        void vert(float x, float y, float z, float nx, float ny, float nz,
                  float r, float g, float b, float rough, float spec, float ao) {
            if (floats + FLOATS_PER_VERTEX > data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            int o = floats;
            data[o] = x; data[o + 1] = y; data[o + 2] = z;
            data[o + 3] = nx; data[o + 4] = ny; data[o + 5] = nz;
            data[o + 6] = r; data[o + 7] = g; data[o + 8] = b;
            data[o + 9] = rough; data[o + 10] = spec; data[o + 11] = ao;
            floats += FLOATS_PER_VERTEX;
            vertexCount++;
        }

        /**
         * Adds two triangles a-b-c, a-c-d (CCW seen from the outside) with the same
         * material on all four corners; aoBottom applies to a/b, aoTop to c/d.
         */
        void quad(float ax, float ay, float az, float bx, float by, float bz,
                  float cx, float cy, float cz, float dx, float dy, float dz,
                  float nx, float ny, float nz, float r, float g, float b,
                  float rough, float spec, float aoBottom, float aoTop) {
            vert(ax, ay, az, nx, ny, nz, r, g, b, rough, spec, aoBottom);
            vert(bx, by, bz, nx, ny, nz, r, g, b, rough, spec, aoBottom);
            vert(cx, cy, cz, nx, ny, nz, r, g, b, rough, spec, aoTop);
            vert(ax, ay, az, nx, ny, nz, r, g, b, rough, spec, aoBottom);
            vert(cx, cy, cz, nx, ny, nz, r, g, b, rough, spec, aoTop);
            vert(dx, dy, dz, nx, ny, nz, r, g, b, rough, spec, aoTop);
        }

        Mesh toMesh() {
            return new Mesh(floats == data.length ? data : Arrays.copyOf(data, floats), vertexCount);
        }
    }
}
