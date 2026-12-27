package com.forrun.game.logic;

import com.forrun.game.render.map.MapData;

import java.util.Arrays;

/**
 * 2D navigation grid (0.5 m cells) + A* with octile heuristic, no corner cutting and
 * line-of-sight path smoothing. Pure Java; scratch buffers are reused between searches,
 * so a search is allocation-free after warm-up (one small Path object per call).
 */
public final class NavGrid {
    public static final float CELL_SIZE = 0.5f;
    /** Clearance used to mark cells blocked (enemy radius 0.40 + safety margin). */
    public static final float CLEARANCE = 0.44f;
    /** Slightly tighter clearance used when smoothing segments. */
    private static final float SMOOTH_CLEARANCE = 0.41f;
    private static final float SQRT2 = 1.41421356f;

    /** Polyline in world metres from start to goal. */
    public static final class Path {
        public final float[] xs;
        public final float[] zs;
        public final int len;

        Path(float[] xs, float[] zs, int len) {
            this.xs = xs;
            this.zs = zs;
            this.len = len;
        }

        public float length() {
            float s = 0f;
            for (int i = 1; i < len; i++) {
                float dx = xs[i] - xs[i - 1], dz = zs[i] - zs[i - 1];
                s += (float) Math.sqrt(dx * dx + dz * dz);
            }
            return s;
        }
    }

    private final MapData map;
    private final float cell;
    private final float originX, originZ;
    private final int nx, nz;
    private final boolean[] blocked;

    // A* scratch
    private final float[] g;
    private final float[] f;
    private final int[] parent;
    private final boolean[] closed;
    private int[] heapNode = new int[1024];
    private float[] heapKey = new float[1024];
    private int heapSize;

    public NavGrid(MapData map) {
        this(map, CELL_SIZE, CLEARANCE);
    }

    public NavGrid(MapData map, float cell, float clearance) {
        this.map = map;
        this.cell = cell;
        this.originX = -map.width * 0.5f;
        this.originZ = -map.depth * 0.5f;
        this.nx = Math.max(1, (int) Math.ceil(map.width / cell));
        this.nz = Math.max(1, (int) Math.ceil(map.depth / cell));
        int n = nx * nz;
        blocked = new boolean[n];
        g = new float[n];
        f = new float[n];
        parent = new int[n];
        closed = new boolean[n];
        float hw = map.width * 0.5f - clearance;
        float hd = map.depth * 0.5f - clearance;
        for (int iz = 0; iz < nz; iz++) {
            float cz = originZ + (iz + 0.5f) * cell;
            for (int ix = 0; ix < nx; ix++) {
                float cx = originX + (ix + 0.5f) * cell;
                boolean b = cx < -hw || cx > hw || cz < -hd || cz > hd
                        || MapQuery.collides(map, cx, cz, clearance);
                blocked[iz * nx + ix] = b;
            }
        }
    }

    public float getCellSize() { return cell; }
    public int getCols() { return nx; }
    public int getRows() { return nz; }
    public int getBlockedCellCount() {
        int c = 0;
        for (boolean b : blocked) if (b) c++;
        return c;
    }

    /** True when the grid cell under (x,z) is marked walkable. */
    public boolean isWalkable(float x, float z) {
        int ix = (int) Math.floor((x - originX) / cell);
        int iz = (int) Math.floor((z - originZ) / cell);
        if (ix < 0 || ix >= nx || iz < 0 || iz >= nz) return false;
        return !blocked[iz * nx + ix];
    }

    /** Finds a smoothed path from (sx,sz) to (tx,tz); null when unreachable. */
    public Path findPath(float sx, float sz, float tx, float tz) {
        int s = cellOf(sx, sz);
        if (blocked[s]) s = nearestFreeCell(sx, sz, 6);
        int t = cellOf(tx, tz);
        if (blocked[t]) t = nearestFreeCell(tx, tz, 8);
        if (s < 0 || t < 0) return null;

        Arrays.fill(g, Float.MAX_VALUE);
        Arrays.fill(f, Float.MAX_VALUE);
        Arrays.fill(closed, false);
        Arrays.fill(parent, -1);
        heapSize = 0;

        int tcx = t % nx, tcz = t / nx;
        g[s] = 0f;
        f[s] = heuristic(s % nx, s / nx, tcx, tcz);
        push(s, f[s]);
        boolean found = false;
        while (heapSize > 0) {
            int cur = popNode();
            float key = popKey();
            if (closed[cur]) continue;
            if (key > f[cur] + 1e-3f) continue; // stale heap entry
            closed[cur] = true;
            if (cur == t) { found = true; break; }
            int cx = cur % nx, cz = cur / nx;
            for (int oz = -1; oz <= 1; oz++) {
                for (int ox = -1; ox <= 1; ox++) {
                    if (ox == 0 && oz == 0) continue;
                    int nx2 = cx + ox, nz2 = cz + oz;
                    if (nx2 < 0 || nx2 >= nx || nz2 < 0 || nz2 >= nz) continue;
                    int nb = nz2 * nx + nx2;
                    if (blocked[nb]) continue;
                    if (ox != 0 && oz != 0) {
                        // no cutting through blocked corners
                        if (blocked[cz * nx + nx2] || blocked[nz2 * nx + cx]) continue;
                    }
                    float step = (ox != 0 && oz != 0) ? SQRT2 * cell : cell;
                    float tentative = g[cur] + step;
                    if (tentative < g[nb]) {
                        g[nb] = tentative;
                        parent[nb] = cur;
                        float fn = tentative + heuristic(nx2, nz2, tcx, tcz);
                        f[nb] = fn;
                        push(nb, fn);
                    }
                }
            }
        }
        if (!found) return null;

        // reconstruct cell chain
        int count = 0;
        for (int c = t; c != -1; c = parent[c]) count++;
        int[] chain = new int[count];
        int k = count - 1;
        for (int c = t; c != -1; c = parent[c]) chain[k--] = c;

        // raw polyline: actual start, cell centers, (exact target if directly reachable)
        float[] rx = new float[count + 2];
        float[] rz = new float[count + 2];
        int rn = 0;
        rx[rn] = sx; rz[rn] = sz; rn++;
        for (int i = 0; i < count; i++) {
            float px = centerX(chain[i]), pz = centerZ(chain[i]);
            if (len2(px - rx[rn - 1], pz - rz[rn - 1]) < 0.01f) {
                rx[rn - 1] = px; rz[rn - 1] = pz;
                continue;
            }
            rx[rn] = px; rz[rn] = pz; rn++;
        }
        if (len2(tx - rx[rn - 1], tz - rz[rn - 1]) > 0.015f
                && !MapQuery.segmentBlocked2D(map, rx[rn - 1], rz[rn - 1], tx, tz, SMOOTH_CLEARANCE)) {
            rx[rn] = tx; rz[rn] = tz; rn++;
        }

        // string pulling
        float[] ox = new float[rn];
        float[] oz = new float[rn];
        int on = 0;
        ox[on] = rx[0]; oz[on] = rz[0]; on++;
        int i = 0;
        while (i < rn - 1) {
            int far = i + 1;
            for (int j = rn - 1; j > i + 1; j--) {
                if (!MapQuery.segmentBlocked2D(map, rx[i], rz[i], rx[j], rz[j], SMOOTH_CLEARANCE)) {
                    far = j;
                    break;
                }
            }
            ox[on] = rx[far]; oz[on] = rz[far]; on++;
            i = far;
        }
        return new Path(Arrays.copyOf(ox, on), Arrays.copyOf(oz, on), on);
    }

    private int cellOf(float x, float z) {
        int ix = (int) Math.floor((x - originX) / cell);
        int iz = (int) Math.floor((z - originZ) / cell);
        if (ix < 0) ix = 0; else if (ix >= nx) ix = nx - 1;
        if (iz < 0) iz = 0; else if (iz >= nz) iz = nz - 1;
        return iz * nx + ix;
    }

    private int nearestFreeCell(float x, float z, int maxRing) {
        int cix = cellOf(x, z) % nx;
        int ciz = cellOf(x, z) / nx;
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int r = 0; r <= maxRing; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int ix = cix + dx, iz = ciz + dz;
                    if (ix < 0 || ix >= nx || iz < 0 || iz >= nz) continue;
                    int idx = iz * nx + ix;
                    if (blocked[idx]) continue;
                    float ddx = centerX(idx) - x, ddz = centerZ(idx) - z;
                    float d = ddx * ddx + ddz * ddz;
                    if (d < bestD) { bestD = d; best = idx; }
                }
            }
            if (best >= 0) return best;
        }
        return -1;
    }

    private float centerX(int idx) { return originX + ((idx % nx) + 0.5f) * cell; }
    private float centerZ(int idx) { return originZ + ((idx / nx) + 0.5f) * cell; }

    private float heuristic(int ax, int az, int bx, int bz) {
        int dx = Math.abs(ax - bx), dz = Math.abs(az - bz);
        int mn = Math.min(dx, dz), mx = Math.max(dx, dz);
        return (mx + (SQRT2 - 1f) * mn) * cell;
    }

    private static float len2(float x, float z) { return x * x + z * z; }

    // ---- binary min-heap keyed by f score (lazy duplicates allowed)
    private void push(int node, float key) {
        if (heapSize == heapNode.length) {
            int cap = heapNode.length * 2;
            heapNode = Arrays.copyOf(heapNode, cap);
            heapKey = Arrays.copyOf(heapKey, cap);
        }
        int i = heapSize++;
        heapNode[i] = node;
        heapKey[i] = key;
        while (i > 0) {
            int p = (i - 1) >> 1;
            if (heapKey[p] <= key) break;
            heapNode[i] = heapNode[p];
            heapKey[i] = heapKey[p];
            i = p;
        }
        heapNode[i] = node;
        heapKey[i] = key;
    }

    private int popNode() { return heapNode[0]; }

    private float popKey() {
        float rootKey = heapKey[0];
        int lastNode = heapNode[--heapSize];
        float lastKey = heapKey[heapSize];
        if (heapSize > 0) {
            int i = 0;
            while (true) {
                int l = i * 2 + 1, r = l + 1;
                if (l >= heapSize) break;
                int c = l;
                if (r < heapSize && heapKey[r] < heapKey[l]) c = r;
                if (heapKey[c] >= lastKey) break;
                heapNode[i] = heapNode[c];
                heapKey[i] = heapKey[c];
                i = c;
            }
            heapNode[i] = lastNode;
            heapKey[i] = lastKey;
        }
        return rootKey;
    }
}
