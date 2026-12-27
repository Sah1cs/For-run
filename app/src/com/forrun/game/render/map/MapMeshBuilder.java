package com.forrun.game.render.map;

import java.util.Arrays;
import java.util.List;

/**
 * Builds one merged static triangle mesh (interleaved pos3, normal3, rgb3) from MapData:
 * ground (noise-shaded cells) + all boxes (5 faces each, CCW outward, no bottom face).
 * Pure Java -> unit-testable on the JVM (winding / counts).
 */
public final class MapMeshBuilder {
    public static final int FLOATS_PER_VERTEX = 9;

    public static final class Mesh {
        public final float[] data;
        public final int vertexCount;

        Mesh(float[] data, int vertexCount) {
            this.data = data;
            this.vertexCount = vertexCount;
        }
    }

    private MapMeshBuilder() {}

    public static Mesh build(MapData map) {
        Builder b = new Builder(4096);
        float hw = map.width * 0.5f;
        float hd = map.depth * 0.5f;
        float extentX = hw + 30f;
        float extentZ = hd + 30f;

        // --- ground: CELLS x CELLS quads with deterministic per-cell brightness noise
        final int cells = 16;
        float stepX = (extentX * 2f) / cells;
        float stepZ = (extentZ * 2f) / cells;
        float gr = map.groundColor[0], gg = map.groundColor[1], gb = map.groundColor[2];
        for (int iz = 0; iz < cells; iz++) {
            for (int ix = 0; ix < cells; ix++) {
                float x0 = -extentX + ix * stepX;
                float x1 = x0 + stepX;
                float z0 = -extentZ + iz * stepZ;
                float z1 = z0 + stepZ;
                int h = (ix * 73856093) ^ (iz * 19349663) ^ 0x5bd1e995;
                h ^= (h >>> 13);
                h *= 0x5bd1e995;
                h ^= (h >>> 15);
                float k = 0.86f + 0.20f * ((h & 0xFFFF) / 65535f);
                // slightly darker inside the playable area for subtle contrast with the outer apron
                float cx = (x0 + x1) * 0.5f, cz = (z0 + z1) * 0.5f;
                if (Math.abs(cx) < hw && Math.abs(cz) < hd) k *= 0.94f;
                float r = gr * k, g = gg * k, bl = gb * k;
                // CCW seen from above (+Y)
                b.vert(x0, 0f, z0, 0f, 1f, 0f, r, g, bl);
                b.vert(x0, 0f, z1, 0f, 1f, 0f, r, g, bl);
                b.vert(x1, 0f, z1, 0f, 1f, 0f, r, g, bl);
                b.vert(x0, 0f, z0, 0f, 1f, 0f, r, g, bl);
                b.vert(x1, 0f, z1, 0f, 1f, 0f, r, g, bl);
                b.vert(x1, 0f, z0, 0f, 1f, 0f, r, g, bl);
            }
        }

        // --- boxes
        List<MapData.Box> boxes = map.boxes;
        for (int i = 0; i < boxes.size(); i++) {
            MapData.Box box = boxes.get(i);
            if (box.h <= 0.001f) continue;
            float x0 = box.minX(), x1 = box.maxX();
            float z0 = box.minZ(), z1 = box.maxZ();
            float y0 = box.y, y1 = box.y + box.h;
            float r = box.color[0], g = box.color[1], bl = box.color[2];
            // top (+Y)
            b.quad(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0f, 1f, 0f, r, g, bl);
            // +Z
            b.quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0f, 0f, 1f, r, g, bl);
            // -Z
            b.quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0f, 0f, -1f, r, g, bl);
            // +X
            b.quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1f, 0f, 0f, r, g, bl);
            // -X
            b.quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1f, 0f, 0f, r, g, bl);
        }
        return b.toMesh();
    }

    private static final class Builder {
        private float[] data;
        private int floats;
        private int vertexCount;

        Builder(int initialVerts) {
            data = new float[initialVerts * FLOATS_PER_VERTEX];
        }

        void vert(float x, float y, float z, float nx, float ny, float nz, float r, float g, float b) {
            if (floats + FLOATS_PER_VERTEX > data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            int o = floats;
            data[o] = x; data[o + 1] = y; data[o + 2] = z;
            data[o + 3] = nx; data[o + 4] = ny; data[o + 5] = nz;
            data[o + 6] = r; data[o + 7] = g; data[o + 8] = b;
            floats += FLOATS_PER_VERTEX;
            vertexCount++;
        }

        /** Adds two triangles a-b-c, a-c-d (must be CCW seen from the outside). */
        void quad(float ax, float ay, float az, float bx, float by, float bz,
                  float cx, float cy, float cz, float dx, float dy, float dz,
                  float nx, float ny, float nz, float r, float g, float b) {
            vert(ax, ay, az, nx, ny, nz, r, g, b);
            vert(bx, by, bz, nx, ny, nz, r, g, b);
            vert(cx, cy, cz, nx, ny, nz, r, g, b);
            vert(ax, ay, az, nx, ny, nz, r, g, b);
            vert(cx, cy, cz, nx, ny, nz, r, g, b);
            vert(dx, dy, dz, nx, ny, nz, r, g, b);
        }

        Mesh toMesh() {
            return new Mesh(floats == data.length ? data : Arrays.copyOf(data, floats), vertexCount);
        }
    }
}
