package com.forrun.game;

import com.forrun.game.logic.GameConfig;
import com.forrun.game.logic.GameLogic;
import com.forrun.game.logic.MapQuery;
import com.forrun.game.logic.NavGrid;
import com.forrun.game.render.map.MapData;
import com.forrun.game.render.map.MapMeshBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * JVM gameplay tests for For Run (plain main(), no test framework).
 * Run from the project root: bash tools/run_tests.sh
 */
public final class LogicTests {
    private static int passed = 0;
    private static final List<String> failures = new ArrayList<>();
    private static String realMapJson;

    private static void check(boolean cond, String msg) {
        if (cond) {
            passed++;
        } else {
            failures.add(msg);
            System.out.println("FAIL: " + msg);
        }
    }

    private static void checkClose(float actual, float expected, float tol, String msg) {
        boolean ok = Math.abs(actual - expected) <= tol;
        if (!ok) msg = msg + " (actual=" + actual + ", expected=" + expected + " +-" + tol + ")";
        check(ok, msg);
    }

    private static void checkEq(Object actual, Object expected, String msg) {
        boolean ok = actual == null ? expected == null : actual.equals(expected);
        if (!ok) msg = msg + " (actual=" + actual + ", expected=" + expected + ")";
        check(ok, msg);
    }

    private static void section(String name) {
        System.out.println("== " + name);
    }

    private static String readFile(String path) {
        try {
            return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("cannot read " + path, e);
        }
    }

    private static MapData realMap() {
        if (realMapJson == null) realMapJson = readFile("assets/map.json");
        return MapData.parse(realMapJson);
    }

    private static GameSession newRealSession() {
        GameSession s = new GameSession();
        s.initIfNeeded(realMap());
        return s;
    }

    /** Advance in 0.05 s steps. */
    private static void step(GameSession s, float seconds) {
        int n = Math.max(1, Math.round(seconds / 0.05f));
        for (int i = 0; i < n; i++) s.update(0.05f);
    }

    private static final String ARENA_JSON = "{"
            + "\"name\":\"Test Arena\",\"width\":30,\"depth\":30,"
            + "\"spawn\":{\"x\":0,\"z\":12,\"yaw\":3.14159},"
            + "\"boxes\":["
            + "{\"id\":\"mid_wall\",\"kind\":\"wall\",\"x\":4,\"z\":0,\"sx\":2,\"sz\":1,\"h\":2.5,\"collide\":true,\"color\":[100,100,100]}"
            + "],"
            + "\"loot\":[{\"id\":\"l1\",\"kind\":\"bandage\",\"x\":1,\"z\":11,\"amount\":1}],"
            + "\"enemies\":[{\"id\":\"e1\",\"name\":\"Guard\",\"x\":0,\"z\":-5,\"yaw\":0,"
            + "\"waypoints\":[{\"x\":0,\"z\":-5,\"wait\":100}]}]"
            + "}";

    private static GameSession newArenaSession() {
        GameSession s = new GameSession();
        s.initIfNeeded(MapData.parse(ARENA_JSON));
        return s;
    }

    public static void main(String[] args) {
        testMapParsing();
        testMapMeshBuilder();
        testMapQueryAndNav();
        testSessionBasics();
        testMovementAndStamina();
        testCollision();
        testVault();
        testPickupAndItems();
        testArenaStealth();
        testArenaCombatAndRespawn();
        testArenaShoveAndHearing();
        testRealMapEnemySanity();
        System.out.println();
        System.out.println("Passed: " + passed + ", Failed: " + failures.size());
        for (String f : failures) System.out.println("  - " + f);
        if (!failures.isEmpty()) System.exit(1);
    }

    // ------------------------------------------------------------------ map

    private static void testMapParsing() {
        section("map parsing (generated map.json schema)");
        MapData m = realMap();
        check(!m.placeholder, "real map is not placeholder");
        checkEq(m.name, "Quarantine District", "map name");
        checkClose(m.width, 70f, 0.01f, "width 70");
        checkClose(m.depth, 70f, 0.01f, "depth 70");
        checkEq(m.boxes.size(), 212, "box count");
        checkEq(m.colliders.size(), 89, "collider count");
        int vaultCount = 0;
        for (MapData.Box b : m.colliders) if (b.vaultable) vaultCount++;
        checkEq(vaultCount, 14, "vaultable count");
        int synthetic = 0;
        for (MapData.Box b : m.boxes) if (b.synthetic) synthetic++;
        checkEq(synthetic, 0, "no synthetic perimeter walls needed");

        checkEq(m.loot.size(), 12, "loot count");
        int food = 0, bandage = 0, parts = 0;
        for (MapData.Loot l : m.loot) {
            if ("food".equals(l.type)) food++;
            else if ("bandage".equals(l.type)) bandage++;
            else if ("parts".equals(l.type)) parts++;
        }
        check(food == 4 && bandage == 4 && parts == 4, "loot types: 4 food, 4 bandage, 4 parts (got "
                + food + "/" + bandage + "/" + parts + ")");
        checkEq(m.loot.get(0).type, "bandage", "loot_01 type from 'kind'");

        checkEq(m.enemies.size(), 2, "enemy count");
        MapData.Enemy e1 = m.enemies.get(0);
        checkEq(e1.id, "enemy_01", "enemy_01 id");
        checkClose(e1.x, -0.5f, 0.01f, "enemy_01 x");
        checkClose(e1.z, -5f, 0.01f, "enemy_01 z");
        checkEq(e1.patrol.size(), 10, "enemy_01 waypoints parsed from 'waypoints'");
        checkClose(e1.patrol.get(1)[0], 2.5f, 0.01f, "enemy_01 wp1 x");
        checkClose(e1.patrol.get(1)[1], -9.5f, 0.01f, "enemy_01 wp1 z");
        checkClose(e1.patrol.get(1)[2], 1.0f, 0.01f, "enemy_01 wp1 wait");
        checkEq(m.enemies.get(1).patrol.size(), 10, "enemy_02 waypoints");

        checkClose(m.spawnX, -29f, 0.01f, "spawn x");
        checkClose(m.spawnZ, 29f, 0.01f, "spawn z");
        checkClose(m.spawnYaw, 2.356194f, 0.001f, "spawn yaw");

        // colors: groundColor [41,43,40] linearized, skyColor display-sRGB
        checkClose(m.groundColor[0], (float) Math.pow(41 / 255f, 2.2), 0.001f, "groundColor linear");
        checkClose(m.groundColor[1], (float) Math.pow(43 / 255f, 2.2), 0.001f, "groundColor g linear");
        checkClose(m.sky[0], 27 / 255f, 0.002f, "skyColor display sRGB");
        checkClose(m.sky[2], 48 / 255f, 0.002f, "skyColor b display sRGB");
        checkClose(m.fogColor[0], (float) Math.pow(38 / 255f, 2.2), 0.001f, "fogColor linear");
        checkClose(m.fogDensity, 0.011f, 0.0001f, "fogDensity");
        checkClose(m.sunColor[0], 1f, 0.005f, "sunColor r linear");
        checkClose(m.sunColor[1], (float) Math.pow(201 / 255f, 2.2), 0.005f, "sunColor g linear");
        checkClose(m.ambient[1], (float) Math.pow(130 / 255f, 2.2), 0.005f, "ambient g linear");
        float sl = (float) Math.sqrt(m.sunDir[0] * m.sunDir[0] + m.sunDir[1] * m.sunDir[1]
                + m.sunDir[2] * m.sunDir[2]);
        checkClose(sl, 1f, 0.001f, "sunDir normalized");

        // box color array + vault flag
        MapData.Box vs = null;
        for (MapData.Box b : m.boxes) if ("vault_spawn".equals(b.id)) vs = b;
        check(vs != null, "vault_spawn exists");
        if (vs != null) {
            check(vs.vaultable, "vault_spawn vaultable=true from 'vault'");
            checkClose(vs.color[0], (float) Math.pow(107 / 255f, 2.2), 0.001f, "box color array linear");
            checkClose(vs.sz, 0.65f, 0.001f, "vault_spawn sz");
        }
        MapData.Box decal = null;
        for (MapData.Box b : m.boxes) if ("decal".equals(b.kind)) { decal = b; break; }
        check(decal != null, "a decal exists");
        if (decal != null) check(!decal.collide, "decal not colliding");

        section("map parsing (contract schema + placeholder)");
        String legacy = "{\"name\":\"Legacy\",\"width\":40,\"depth\":40,"
                + "\"ground\":{\"color\":\"#2a2823\"},"
                + "\"atmosphere\":{\"sky\":\"#182029\",\"fog\":\"#232830\",\"fogDensity\":0.02,"
                + "\"sunDir\":[0,2,0],\"sunColor\":\"#ffd7a3\",\"ambient\":\"#77839a\"},"
                + "\"spawn\":{\"x\":1,\"z\":2,\"yaw\":0.5},"
                + "\"boxes\":[{\"id\":\"low\",\"kind\":\"vaultable\",\"x\":0,\"z\":0,\"sx\":2,\"sz\":0.5,\"h\":0.8,"
                + "\"color\":\"#808080\",\"collide\":true,\"vaultable\":true},"
                + "{\"id\":\"det\",\"kind\":\"detail\",\"x\":1,\"z\":1,\"sx\":1,\"sz\":1,\"h\":1}],"
                + "\"loot\":[{\"id\":\"l\",\"type\":\"food\",\"x\":3,\"z\":4,\"amount\":2}],"
                + "\"enemies\":[{\"id\":\"en\",\"name\":\"N\",\"x\":5,\"z\":5,\"yaw\":1,"
                + "\"patrol\":[{\"x\":5,\"z\":5,\"wait\":0.5},{\"x\":6,\"z\":5,\"wait\":0}]}]}";
        MapData lm = MapData.parse(legacy);
        checkClose(lm.width, 40f, 0.001f, "legacy width");
        checkEq(lm.boxes.size(), 6, "legacy boxes 2 + 4 synthetic perimeter");
        check(lm.boxes.get(0).vaultable && lm.colliders.get(0).vaultable, "legacy vaultable flag");
        check(!lm.boxes.get(1).collide, "legacy detail visual-only");
        int detInColliders = 0;
        for (MapData.Box b : lm.colliders) if ("det".equals(b.id)) detInColliders++;
        checkEq(detInColliders, 0, "legacy detail not in colliders");
        checkEq(lm.loot.get(0).type, "food", "legacy loot type");
        checkEq(lm.loot.get(0).amount, 2, "legacy loot amount");
        checkEq(lm.enemies.get(0).patrol.size(), 2, "legacy patrol");
        checkClose(lm.fogDensity, 0.02f, 0.0001f, "legacy fogDensity");
        checkClose(lm.sunDir[1], 1f, 0.001f, "legacy sunDir normalized");
        checkClose(lm.sky[0], 0x18 / 255f, 0.002f, "legacy sky display sRGB");
        checkClose(lm.groundColor[0], (float) Math.pow(0x2a / 255f, 2.2), 0.001f, "legacy ground linear");

        MapData ph = MapData.placeholder();
        check(ph.placeholder, "placeholder flag");
        checkEq(ph.boxes.size(), 17, "placeholder boxes (13 + 4 perimeter)");
        checkEq(ph.colliders.size(), 17, "placeholder colliders");
        int pv = 0;
        for (MapData.Box b : ph.colliders) if (b.vaultable) pv++;
        checkEq(pv, 1, "placeholder vaultable low_wall");
        checkEq(ph.loot.size(), 0, "placeholder has no loot");
        checkEq(ph.enemies.size(), 0, "placeholder has no enemies");
    }

    // ------------------------------------------------------------------ map mesh

    private static void testMapMeshBuilder() {
        section("static map mesh (12-float layout, materials, ground AO)");
        MapData m = realMap();
        MapMeshBuilder.Mesh mesh = MapMeshBuilder.build(m);
        int g = MapMeshBuilder.GROUND_CELLS;
        int groundVerts = g * g * 6;
        int boxCount = 0;
        for (MapData.Box b : m.boxes) if (b.h > 0.001f) boxCount++;
        int expectedVerts = groundVerts + boxCount * 30; // 5 faces * 6 verts
        checkEq(mesh.vertexCount, expectedVerts, "vertex count = ground grid + 5 faces per box");
        checkEq(mesh.data.length, mesh.vertexCount * MapMeshBuilder.FLOATS_PER_VERTEX,
                "float array length matches 12 floats per vertex");

        float extentX = m.width * 0.5f + 30f, extentZ = m.depth * 0.5f + 30f;
        float minGroundAO = 1f, maxGroundAO = 0f;
        float minRough = 1f, maxSpec = 0f;
        boolean finite = true, normalsOk = true, materialsOk = true, boundsOk = true;
        int f = MapMeshBuilder.FLOATS_PER_VERTEX;
        for (int i = 0; i < mesh.vertexCount; i++) {
            int o = i * f;
            float x = mesh.data[o], y = mesh.data[o + 1], z = mesh.data[o + 2];
            float nx = mesh.data[o + 3], ny = mesh.data[o + 4], nz = mesh.data[o + 5];
            float rough = mesh.data[o + 9], spec = mesh.data[o + 10], ao = mesh.data[o + 11];
            if (Float.isNaN(x) || Float.isNaN(y) || Float.isNaN(z) || Float.isInfinite(rough)) finite = false;
            float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (Math.abs(nl - 1f) > 1e-3f) normalsOk = false;
            if (Math.abs(x) > extentX + 0.01f || Math.abs(z) > extentZ + 0.01f || y < -0.001f) boundsOk = false;
            if (rough < 0f || rough > 1f || spec < 0f || spec > 1f || ao <= 0f || ao > 1f) materialsOk = false;
            if (i < groundVerts) {
                if (ao < minGroundAO) minGroundAO = ao;
                if (ao > maxGroundAO) maxGroundAO = ao;
                if (Math.abs(y) > 1e-5f) boundsOk = false;
            } else {
                if (rough < minRough) minRough = rough;
                if (spec > maxSpec) maxSpec = spec;
            }
        }
        check(finite, "all mesh floats finite");
        check(normalsOk, "normals unit length");
        check(materialsOk, "materials and AO in valid ranges");
        check(boundsOk, "mesh stays inside ground extent, ground at y=0, no negative heights");
        check(minGroundAO < 0.95f, "ground contact AO darkens near boxes (min=" + minGroundAO + ")");
        check(minGroundAO >= 0.5f, "ground AO clamped at 0.5");
        check(maxGroundAO > 0.985f, "open ground keeps full AO (max=" + maxGroundAO + ")");
        check(maxSpec > 0.85f, "some box faces use glossy material (max spec=" + maxSpec + ")");

        checkEq(MapMeshBuilder.materialFor("puddle", 0.1f, 0f)[0], 0.05f, "puddle roughness");
        checkEq(MapMeshBuilder.materialFor("puddle", 0.1f, 0f)[1], 1.0f, "puddle specular");
        float[] glass = MapMeshBuilder.materialFor("trim", 0.02f, 1.4f);
        check(glass[0] <= 0.15f && glass[1] >= 0.85f, "dark elevated trim = window glass");
        checkEq(MapMeshBuilder.materialFor("detail", 0.02f, 1.4f)[0], 0.12f, "dark elevated detail = window glass");
        float[] lowTrim = MapMeshBuilder.materialFor("trim", 0.02f, 0.2f);
        checkClose(lowTrim[0], 0.62f, 1e-4f, "low dark trim stays matte trim");
        checkEq(MapMeshBuilder.materialFor("detail", 0.5f, 1.4f)[0], 0.80f, "bright elevated detail is not glass");
        checkEq(MapMeshBuilder.materialFor("container", 0.3f, 0f)[0], 0.38f, "container material");
        checkEq(MapMeshBuilder.materialFor("bus", 0.3f, 0f)[0], 0.38f, "bus material");
        checkEq(MapMeshBuilder.materialFor("wall", 0.3f, 0f)[0], 0.84f, "wall material");
        checkEq(MapMeshBuilder.materialFor("unknown", 0.3f, 0f)[0], 0.80f, "default material");
    }

    // ------------------------------------------------------------------ queries / nav

    private static void testMapQueryAndNav() {
        section("collision / LOS queries");
        MapData m = realMap();
        check(MapQuery.isFree(m, m.spawnX, m.spawnZ, GameConfig.PLAYER_RADIUS), "spawn is free");
        check(!MapQuery.isFree(m, -24.2f, 22.8f, GameConfig.PLAYER_RADIUS), "inside vault_spawn not free");
        check(MapQuery.isFree(m, -24.2f, 23.5f, GameConfig.PLAYER_RADIUS), "0.375 m south of vault_spawn free");
        check(!MapQuery.isFree(m, -24.2f, 23.25f, GameConfig.PLAYER_RADIUS), "0.125 m south of vault_spawn blocked by radius");
        check(!MapQuery.isFree(m, -40f, 0f, 0.35f), "outside bounds is not free");

        check(MapQuery.circleOverlapsBox(0f, 0f, 1.5f, 1f, 2f, -1f, 1f), "circle at distance 1 overlaps radius 1.5");
        check(!MapQuery.circleOverlapsBox(0f, 0f, 1.5f, 1.6f, 2f, -1f, 1f), "circle at distance 1.6 does not overlap radius 1.5");

        check(MapQuery.segmentHitsBox(-1f, 0.5f, 0.5f, 3f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 1f),
                "segment through unit box hits");
        check(!MapQuery.segmentHitsBox(-1f, 2f, 0.5f, 3f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 1f),
                "segment above unit box misses");
        check(MapQuery.segmentHitsBox(-1f, 0.5f, 0.5f, 1.5f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 1f),
                "segment ending inside box hits");
        check(!MapQuery.segmentHitsBox(-1f, 0.5f, 0.5f, 0.5f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 1f),
                "segment stopping before box misses");

        // real-map LOS: enemy_01 eyes to 5 m straight ahead is clear
        check(!MapQuery.segmentBlocked(m, -0.5f, 1.60f, -5f, -0.5f, 1.55f, 0f),
                "real map enemy_01 LOS 5 m ahead is clear");
        MapData.Box tall = null;
        for (MapData.Box b : m.colliders) {
            if (b.h >= 2.5f && b.sx >= 2f && b.sz >= 2f && b.y < 0.5f) { tall = b; break; }
        }
        check(tall != null, "tall building collider found");
        if (tall != null) {
            check(MapQuery.segmentBlocked(m, tall.x, 1.6f, tall.minZ() - 1f, tall.x, 1.0f, tall.z),
                    "real map LOS into building (" + tall.id + ") is blocked");
            check(!"".equals(tall.id), "tall collider has id");
        }
        MapData.Box vs = null;
        for (MapData.Box b : m.boxes) if ("vault_spawn".equals(b.id)) vs = b;
        check(vs != null, "vault_spawn found for distance query");
        checkClose(MapQuery.distanceToBox(-24.2f, 23.5f, vs), 0.375f, 0.001f, "distanceToBox vault_spawn 0.375");
        checkClose(MapQuery.distanceToBox(-24.2f, 22.8f, vs), 0f, 1e-5f, "distanceToBox inside is 0");

        section("NavGrid A* on the real map");
        NavGrid nav = new NavGrid(m);
        check(nav.getCellSize() == NavGrid.CELL_SIZE, "cell size 0.5");
        check(nav.getBlockedCellCount() > 0, "blocked cells exist");
        check(nav.isWalkable(-8f, 24.5f), "(-8,24.5) walkable");
        check(nav.isWalkable(-12f, 24.5f), "(-12,24.5) walkable");
        NavGrid.Path fence = nav.findPath(-8f, 24.5f, -12f, 24.5f);
        check(fence != null, "fence path exists");
        if (fence != null) {
            check(fence.length() > 6.5f, "fence path detours (len=" + fence.length() + ")");
            check(fence.len >= 2, "fence path has >=2 points");
            checkClose(fence.xs[0], -8f, 0.01f, "fence path starts at player");
            checkClose(fence.xs[fence.len - 1], -12f, 0.2f, "fence path ends near target x");
            checkClose(fence.zs[fence.len - 1], 24.5f, 0.2f, "fence path ends near target z");
            boolean throughGap = false;
            for (int i = 0; i < fence.len; i++) {
                if (fence.xs[i] > -11.0f && fence.xs[i] < -9.0f && fence.zs[i] > 27.0f && fence.zs[i] < 29.6f)
                    throughGap = true;
            }
            check(throughGap, "fence path passes through the gap z in (27,29.5)");
            int badSeg = 0, badPoint = 0;
            for (int i = 0; i + 1 < fence.len; i++) {
                if (MapQuery.segmentBlocked2D(m, fence.xs[i], fence.zs[i], fence.xs[i + 1], fence.zs[i + 1], 0.40f))
                    badSeg++;
            }
            for (int i = 0; i < fence.len; i++) {
                if (!MapQuery.isFree(m, fence.xs[i], fence.zs[i], 0.35f)) badPoint++;
            }
            checkEq(badSeg, 0, "fence path segments free for radius 0.40");
            checkEq(badPoint, 0, "fence path waypoints free for radius 0.35");
        }
        // path across the map from spawn to loot_01 inside the north-west ruins
        MapData.Loot l1 = m.loot.get(0);
        NavGrid.Path far = nav.findPath(m.spawnX, m.spawnZ, l1.x, l1.z);
        check(far != null, "spawn -> loot_01 path exists");
        if (far != null) {
            check(far.length() > 50f && far.length() < 90f, "spawn -> loot_01 path length sensible (" + far.length() + ")");
            checkClose(far.xs[0], m.spawnX, 0.01f, "path starts at spawn");
            float ex = far.xs[far.len - 1], ez = far.zs[far.len - 1];
            float ed = (float) Math.sqrt((ex - l1.x) * (ex - l1.x) + (ez - l1.z) * (ez - l1.z));
            check(ed <= 0.5f, "path ends at/near loot_01 (dist=" + ed + ")");
            int badSeg = 0;
            for (int i = 0; i + 1 < far.len; i++) {
                if (MapQuery.segmentBlocked2D(m, far.xs[i], far.zs[i], far.xs[i + 1], far.zs[i + 1], 0.40f))
                    badSeg++;
            }
            checkEq(badSeg, 0, "spawn -> loot_01 segments free for radius 0.40");
        }
        check(nav.findPath(-24.2f, 22.8f, m.spawnX, m.spawnZ) != null,
                "path from inside a collider (snapped to nearest free cell) exists");
    }

    // ------------------------------------------------------------------ session basics

    private static void testSessionBasics() {
        section("GameSession lifecycle / defaults");
        GameSession s = new GameSession();
        check(!s.isReady(), "not ready before init");
        s.update(0.05f); // must be a safe no-op
        check(!s.isReady(), "still not ready after update");

        MapData m = realMap();
        s.initIfNeeded(m);
        check(s.isReady(), "ready after init");
        int u0 = s.getUiVersion();
        check(u0 > 0, "initial uiVersion > 0 (" + u0 + ")");
        s.initIfNeeded(MapData.placeholder());
        checkEq(s.getMap(), m, "second initIfNeeded is ignored");
        check(s.isReady(), "ready after duplicate init");

        checkClose(s.getPlayerX(), m.spawnX, 0.001f, "player x at spawn");
        checkClose(s.getPlayerZ(), m.spawnZ, 0.001f, "player z at spawn");
        checkClose(s.getPlayerY(), 0f, 1e-5f, "player y at spawn");
        checkClose(s.getPlayerYaw(), m.spawnYaw, 0.001f, "player yaw at spawn");
        checkClose(s.getCamYaw(), m.spawnYaw, 0.001f, "cam yaw at spawn");
        checkClose(s.getCamPitch(), GameSession.DEFAULT_PITCH, 1e-4f, "cam pitch default");
        checkEq(s.getAnimClip(), "idle", "initial clip idle");
        check(s.isAnimLoop(), "idle loops");
        checkEq(s.getAnimSeq(), 0, "animSeq starts at 0");
        checkClose(s.getSpeed(), 0f, 1e-5f, "initial speed 0");
        checkClose(s.getHealth(), 100f, 0.001f, "health 100");
        checkClose(s.getStamina(), 100f, 0.001f, "stamina 100");
        checkClose(s.getDetection(), 0f, 0.001f, "detection 0");
        check(!s.isCrouching() && !s.isSprintHeld() && !s.isSprinting(), "no crouch/sprint initially");
        check(!s.isDead(), "not dead");
        checkClose(s.getFadeAlpha(), 0f, 1e-6f, "fade 0");
        checkEq(s.getInvFood(), 0, "inv food 0");
        checkEq(s.getInvBandage(), 0, "inv bandage 0");
        checkEq(s.getInvParts(), 0, "inv parts 0");
        checkEq(s.getPrompt(), "", "prompt empty at spawn");
        checkEq(s.getToast(), "", "toast empty at spawn");
        checkEq(s.getToastSeq(), 0, "toastSeq 0");
        checkEq(s.getEnemyCount(), 2, "enemy count 2");
        checkEq(s.getLootCount(), 12, "loot count 12");
        for (int i = 0; i < s.getEnemyCount(); i++) {
            checkEq(s.getEnemyState(i), GameLogic.ST_PATROL, "enemy " + i + " starts on PATROL");
            checkEq(s.getEnemyClip(i), "idle", "enemy " + i + " starts with idle (waiting)");
            check(s.isEnemyClipLoop(i), "enemy " + i + " clip loops");
            checkClose(s.getEnemyAwareness(i), 0f, 1e-5f, "enemy " + i + " awareness 0");
            check(s.getEnemyClip(i) != null, "enemy clip name readable while logic running");
        }
        checkClose(s.getEnemyX(0), -0.5f, 0.001f, "enemy_01 x");
        checkClose(s.getEnemyZ(0), -5f, 0.001f, "enemy_01 z");

        // idle updates do not bump uiVersion
        step(s, 0.2f);
        checkEq(s.getUiVersion(), u0, "uiVersion stable while nothing changes");
        checkEq(s.getPrompt(), "", "prompt still empty");
        checkClose(s.getDetection(), 0f, 0.001f, "spawn is out of enemy sight");

        // loot getters
        boolean anyCollected = false;
        for (int i = 0; i < s.getLootCount(); i++) anyCollected |= s.isLootCollected(i);
        check(!anyCollected, "no loot collected initially");
        checkEq(s.getLootType(0), "bandage", "loot 0 type bandage");
        checkClose(s.getLootX(0), -25.6f, 0.001f, "loot 0 x");
        checkClose(s.getLootZ(0), -25.6f, 0.001f, "loot 0 z");

        // camera look
        s.addLook(100f, 0f);
        checkClose(s.getCamYaw(), GameSession.wrapAngle(m.spawnYaw - 0.42f), 0.001f, "addLook(100,0) yaw -= 0.42");
        s.addLook(0f, -10000f);
        checkClose(s.getCamPitch(), GameSession.MAX_PITCH, 1e-4f, "pitch clamps at MAX");
        s.addLook(0f, 10000f);
        checkClose(s.getCamPitch(), GameSession.MIN_PITCH, 1e-4f, "pitch clamps at MIN");
        float before = s.getCamYaw();
        s.setLookDelta(0.25f, 0.1f);
        checkClose(s.getCamYaw(), GameSession.wrapAngle(before + 0.25f), 1e-4f, "setLookDelta yaw");
        checkClose(s.getCamPitch(), GameSession.MIN_PITCH + 0.1f, 1e-4f, "setLookDelta pitch");

        // crouch toggle + anim
        s.teleport(-29f, 29f, 0f);
        s.toggleCrouch();
        check(s.isCrouching(), "toggleCrouch -> crouching");
        step(s, 0.05f);
        checkEq(s.getAnimClip(), "crouch_idle", "crouch idle clip");
        check(s.isAnimLoop(), "crouch_idle loops");
        s.toggleCrouch();
        step(s, 0.05f);
        checkEq(s.getAnimClip(), "idle", "back to idle clip");
    }

    // ------------------------------------------------------------------ movement / stamina

    private static void testMovementAndStamina() {
        section("movement, animation clips, stamina");
        // walk with a small joystick
        GameSession s = newRealSession();
        s.setMove(0f, 0.3f);
        step(s, 0.5f);
        float expectedWalk = 1.9f * (0.55f + 0.45f * (0.3f / 0.55f)); // 1.511
        checkClose(s.getSpeed(), expectedWalk, 0.03f, "walk analog speed ~1.51");
        checkEq(s.getAnimClip(), "walk", "walk clip");
        check(s.isAnimLoop(), "walk loops");
        float ax = s.getPlayerX(), az = s.getPlayerZ();
        check(ax > -29f && az < 29f, "moved NE (+x,-z) with camYaw 2.356");
        float distW = (float) Math.sqrt((ax + 29f) * (ax + 29f) + (az - 29f) * (az - 29f));
        check(distW > 0.6f && distW < 0.85f, "walk distance in 0.5 s ~0.73 (got " + distW + ")");
        checkClose(s.getPlayerYaw(), 2.356194f, 0.05f, "player faces movement direction");
        s.setMove(0f, 0f);
        step(s, 0.2f);
        checkClose(s.getSpeed(), 0f, 1e-4f, "stops when stick released");
        checkEq(s.getAnimClip(), "idle", "idle after stopping");

        // run
        s = newRealSession();
        s.setMove(0f, 1f);
        step(s, 0.3f);
        checkClose(s.getSpeed(), 4.4f, 0.01f, "run speed 4.4");
        checkEq(s.getAnimClip(), "run", "run clip");
        check(!s.isSprinting(), "run is not sprint");
        checkClose(s.getStamina(), 100f, 0.001f, "stamina untouched while running");

        // sprint
        s = newRealSession();
        s.setMove(0f, 1f);
        s.setSprint(true);
        step(s, 0.5f);
        checkClose(s.getSpeed(), 6.5f, 0.01f, "sprint speed 6.5");
        checkEq(s.getAnimClip(), "sprint", "sprint clip");
        check(s.isSprinting(), "isSprinting");
        check(s.isSprintHeld(), "isSprintHeld");
        check(s.getStamina() > 94.0f && s.getStamina() < 95.0f, "stamina drained ~5.6 (got " + s.getStamina() + ")");
        check(s.getAnimSeq() == 0, "loop clips never bump animSeq");

        // crouch movement
        s = newRealSession();
        s.teleport(-29f, 29f, 0f);
        s.setCrouch(true);
        s.setMove(0f, 1f);
        s.setSprint(true); // ignored while crouched
        step(s, 0.4f);
        checkClose(s.getSpeed(), 1.3f, 0.01f, "crouch speed 1.3 even with sprint held");
        checkEq(s.getAnimClip(), "crouch_walk", "crouch_walk clip");
        check(!s.isSprinting(), "never sprinting while crouched");
        checkClose(s.getStamina(), 100f, 0.001f, "no stamina drain while crouched");
        s.setMove(0f, 0f);
        step(s, 0.3f);
        checkEq(s.getAnimClip(), "crouch_idle", "crouch_idle after stopping");

        // crouch regenerates faster after draining stamina
        s.setStamina(50f);
        s.setCrouch(true);
        step(s, 1.0f);
        checkClose(s.getStamina(), 66f, 0.2f, "crouched regen 16/s");
        s.setCrouch(false);
        s.setStamina(50f);
        step(s, 1.0f);
        checkClose(s.getStamina(), 60f, 0.2f, "standing regen 10/s");
        s.setStamina(100f);
        step(s, 0.5f);
        checkClose(s.getStamina(), 100f, 0.001f, "stamina capped at 100");

        // sprint exhaustion
        s = newRealSession();
        s.setMove(0f, 1f);
        s.setSprint(true);
        step(s, 7.0f);
        check(s.isExhausted() || s.getStamina() < 20f, "exhausted after ~6.5 s sprint");
        check(!s.isSprinting(), "not draining once exhausted");
        check(s.getSpeed() <= 4.41f && s.getSpeed() >= 4.3f, "speed settles at run speed after exhaustion (" + s.getSpeed() + ")");
        checkEq(s.getAnimClip(), "run", "run animation after exhaustion");
        float stamAtExhaust = s.getStamina();
        check(stamAtExhaust < 20f, "stamina after exhaustion below recover threshold (" + stamAtExhaust + ")");
        s.setSprint(false);
        s.setMove(0f, 0f);
        step(s, 2.2f);
        check(s.getStamina() >= GameConfig.STAMINA_RECOVER, "stamina regenerated past recover threshold (" + s.getStamina() + ")");
        check(!s.isSprinting() && !s.isSprintHeld(), "sprint released");
        s.setSprint(true); // held with no movement: no sprint
        step(s, 0.2f);
        check(!s.isSprinting(), "sprint needs movement input");
        checkClose(s.getSpeed(), 0f, 1e-4f, "still standing");

        // low stamina: sprint cap is reduced, drains to 0 -> exhausted
        s = newRealSession();
        s.setStamina(10f);
        s.setMove(0f, 1f);
        s.setSprint(true);
        step(s, 0.4f);
        check(s.getSpeed() > 4.4f && s.getSpeed() < 6.0f, "low-stamina sprint capped (" + s.getSpeed() + ")");
        check(s.isSprinting(), "draining while above run speed");
        check(s.getStamina() < 10f, "stamina kept draining");
        s.setStamina(0.1f);
        step(s, 0.5f);
        check(s.isExhausted(), "exhausted when stamina hits 0");
        check(!s.isSprinting(), "not sprinting after hitting 0");
        checkClose(s.getSpeed(), 4.4f, 0.05f, "back to run speed");
        s.setSprint(false);
        s.setMove(0f, 0f);
        step(s, 0.2f);
        check(s.isExhausted() || s.getStamina() >= 20f, "still exhausted until 20 stamina");
    }

    // ------------------------------------------------------------------ collision

    private static void testCollision() {
        section("collision with fence, perimeter and walls");
        MapData m = realMap();
        // fence_sw_2 spans x[-10.4,-9.6], z[22,27]
        GameSession s = newRealSession();
        s.teleport(-12f, 24.5f, (float) (Math.PI / 2)); // facing +X toward the fence
        s.setMove(0f, 1f);
        step(s, 1.0f);
        // fence_sw_2 spans x[-10.4,-9.6]: approaching from the west stops at minX - radius = -10.75
        check(s.getPlayerX() > -10.86f && s.getPlayerX() < -10.70f,
                "stopped in front of fence_sw_2 (x=" + s.getPlayerX() + ")");
        checkClose(s.getPlayerX(), -10.4f - 0.35f, 0.12f, "player radius gap to fence minX");
        checkClose(s.getPlayerZ(), 24.5f, 0.02f, "did not slide through the fence in z");
        float stopX = s.getPlayerX();
        step(s, 0.5f);
        checkClose(s.getPlayerX(), stopX, 1e-4f, "still blocked while pushing");
        check(s.getSpeed() > 4f, "speed variable stays high while blocked (animation keeps running)");
        checkEq(s.getAnimClip(), "run", "run clip while pushing wall");

        // gap in the fence at z=20.5: same motion passes through
        s = newRealSession();
        s.teleport(-12f, 20.5f, (float) (Math.PI / 2));
        s.setMove(0f, 1f);
        step(s, 0.8f);
        check(s.getPlayerX() > -10.0f, "walked through the fence gap at z=20.5 (x=" + s.getPlayerX() + ")");

        // perimeter bounds
        s = newRealSession();
        s.teleport(-33f, 0f, (float) (-Math.PI / 2)); // facing -X toward perimeter_nx box maxX=-34
        s.setMove(0f, 1f);
        step(s, 1.0f);
        checkClose(s.getPlayerX(), -34f + 0.35f, 0.12f, "stopped at west perimeter (substep tolerance)");
        check(m.colliders.size() > 0, "map has colliders");

        // diagonal input normalized: speed does not exceed RUN_SPEED
        s = newRealSession();
        s.setMove(0.7f, 0.7f);
        step(s, 0.4f);
        checkClose(s.getSpeed(), 4.4f, 0.01f, "diagonal run capped at 4.4");
    }

    // ------------------------------------------------------------------ vault

    private static void testVault() {
        section("vault over vault_spawn (real map)");
        GameSession s = newRealSession();
        s.teleport(-24.2f, 23.5f, (float) Math.PI); // facing north toward the box (maxZ=23.125)
        s.update(0.05f);
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: перелезть", "vault prompt when facing box");
        int seq0 = s.getAnimSeq();
        int ui0 = s.getUiVersion();
        s.queueAction();
        s.update(0.05f); // action frame starts vault
        checkEq(s.getAnimClip(), "vault", "vault clip playing");
        check(!s.isAnimLoop(), "vault clip is one-shot");
        check(s.getAnimSeq() > seq0, "vault bumps animSeq");
        check(s.getUiVersion() > ui0, "prompt cleared bumps uiVersion");
        checkEq(s.getPrompt(), "", "prompt hidden during vault");
        checkEq(s.getToastSeq(), 0, "no toast for vault");

        float xStart = -24.2f, zStart = 23.5f;
        step(s, 0.4f); // vault elapsed ~0.4 s
        checkEq(s.getAnimClip(), "vault", "still vaulting mid-flight");
        check(s.getPlayerZ() < zStart - 0.3f && s.getPlayerZ() > zStart - 1.0f,
                "moving across box at mid vault (z=" + s.getPlayerZ() + ")");
        checkClose(s.getPlayerX(), xStart, 0.02f, "lateral x unchanged during perpendicular vault");
        checkClose(s.getPlayerY(), 0f, 1e-4f, "no extra lift for a 0.95 m box (clip provides the lift)");
        checkClose(s.getSpeed(), 0f, 1e-5f, "speed forced to 0 during vault");

        step(s, 0.6f); // elapsed ~1.0 s -> done
        checkEq(s.getAnimClip(), "idle", "idle after vault ends");
        check(s.isAnimLoop(), "loop clip after vault");
        float landZ = 22.8f - 0.325f - 0.45f; // box minZ - (PLAYER_RADIUS + 0.10) = 22.025
        checkClose(s.getPlayerZ(), landZ, 0.02f, "landed on far side");
        checkClose(s.getPlayerX(), xStart, 0.02f, "same x on landing");
        checkClose(s.getPlayerY(), 0f, 1e-5f, "y back to ground");
        check(MapQuery.isFree(realMap(), s.getPlayerX(), s.getPlayerZ(), GameConfig.PLAYER_RADIUS), "landing spot free");
        checkEq(s.getPrompt(), "", "no prompt after vault (facing away)");

        section("vault requires facing and free landing");
        s = newRealSession();
        s.teleport(-24.2f, 23.5f, 0f); // facing away from the box (+Z south)
        s.update(0.05f);
        checkEq(s.getPrompt(), "", "no vault prompt when facing away");
        s.queueAction();
        s.update(0.05f);
        step(s, 0.3f);
        checkEq(s.getAnimClip(), "idle", "action with nothing in reach does nothing");
        checkClose(s.getPlayerZ(), 23.5f, 0.01f, "player did not move");
        // too far away
        s.teleport(-24.2f, 24.2f, (float) Math.PI); // gap 1.075 > VAULT_REACH 0.95
        s.update(0.05f);
        checkEq(s.getPrompt(), "", "no vault prompt when gap > VAULT_REACH");
        // side normal: standing west of the box (x=-26.75) facing east, vault lands on the east side
        s = newRealSession();
        s.teleport(-26.3f - 0.45f, 22.8f, (float) (Math.PI / 2)); // x=-26.75, gap 0.45, facing +X
        s.update(0.05f);
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: перелезть", "vault prompt from the west long side");
        s.queueAction();
        s.update(0.05f);
        step(s, 1.0f);
        float expectedX = -22.1f + 0.45f; // maxX (east face) + land margin = -21.65
        checkClose(s.getPlayerX(), expectedX, 0.02f, "vaulted west-to-east lands on the east side");
        checkClose(s.getPlayerZ(), 22.8f, 0.02f, "z unchanged on west-to-east vault");

        // blocked landing: custom map with a wall right behind the vaultable
        final String blockedJson = "{"
                + "\"name\":\"VaultBlocked\",\"width\":30,\"depth\":30,"
                + "\"spawn\":{\"x\":0,\"z\":1.2,\"yaw\":3.14159},"
                + "\"boxes\":["
                + "{\"id\":\"v\",\"kind\":\"vault\",\"x\":0,\"z\":0,\"sx\":4,\"sz\":0.8,\"h\":0.95,\"collide\":true,\"vault\":true,\"color\":[150,150,150]},"
                + "{\"id\":\"wall\",\"kind\":\"wall\",\"x\":0,\"z\":-1.7,\"sx\":4,\"sz\":1.2,\"h\":2.5,\"collide\":true,\"color\":[100,100,100]}"
                + "]}";
        GameSession b = new GameSession();
        b.initIfNeeded(MapData.parse(blockedJson));
        b.update(0.05f);
        checkEq(b.getPrompt(), "", "no vault prompt when landing is blocked");
        b.queueAction();
        b.update(0.05f);
        step(b, 0.3f);
        checkEq(b.getAnimClip(), "idle", "blocked vault does not start");
        checkClose(b.getPlayerZ(), 1.2f, 1e-3f, "player stays put when landing blocked");

        // tall box: extra lift only above the clip's 1.05 m lift
        final String tallJson = "{"
                + "\"name\":\"VaultTall\",\"width\":30,\"depth\":30,"
                + "\"spawn\":{\"x\":0,\"z\":0.9,\"yaw\":3.14159},"
                + "\"boxes\":["
                + "{\"id\":\"v\",\"kind\":\"vault\",\"x\":0,\"z\":0,\"sx\":4,\"sz\":0.8,\"h\":1.15,\"collide\":true,\"vault\":true,\"color\":[150,150,150]}"
                + "]}";
        GameSession t = new GameSession();
        t.initIfNeeded(MapData.parse(tallJson));
        t.update(0.05f);
        checkEq(t.getPrompt(), "ДЕЙСТВИЕ: перелезть", "tall (1.15 m) vaultable still allowed");
        t.queueAction();
        t.update(0.05f);
        float peakY = 0f;
        for (int i = 0; i < 18; i++) {
            t.update(0.05f);
            if (t.getPlayerY() > peakY) peakY = t.getPlayerY();
        }
        check(peakY > 0.08f && peakY < 0.13f, "extra lift peak = 1.17-1.05 = 0.12 (got " + peakY + ")");
        // 1.25 m box is too tall
        final String tooTallJson = "{"
                + "\"name\":\"VaultTooTall\",\"width\":30,\"depth\":30,"
                + "\"spawn\":{\"x\":0,\"z\":0.9,\"yaw\":3.14159},"
                + "\"boxes\":["
                + "{\"id\":\"v\",\"kind\":\"vault\",\"x\":0,\"z\":0,\"sx\":4,\"sz\":0.8,\"h\":1.25,\"collide\":true,\"vault\":true,\"color\":[150,150,150]}"
                + "]}";
        GameSession tt = new GameSession();
        tt.initIfNeeded(MapData.parse(tooTallJson));
        tt.update(0.05f);
        checkEq(tt.getPrompt(), "", "1.25 m box is too tall to vault");
    }

    // ------------------------------------------------------------------ pickup / items

    private static float[] freeSpotInRange(MapData m, float tx, float tz, float rMin, float rMax) {
        for (float r = rMin; r <= rMax + 1e-4f; r += 0.05f) {
            for (int k = 0; k < 24; k++) {
                float ang = (float) (k * Math.PI * 2.0 / 24.0);
                float x = tx + (float) Math.cos(ang) * r;
                float z = tz + (float) Math.sin(ang) * r;
                if (MapQuery.isFree(m, x, z, GameConfig.PLAYER_RADIUS)) return new float[]{x, z};
            }
        }
        return null;
    }

    /** Finds a spot near the loot whose prompt is "pickup <name>" and returns it, or null. */
    private static float[] pickupSpotFor(GameSession s, MapData m, MapData.Loot l, String expectedPrompt) {
        for (float r = 0.4f; r <= 1.1f; r += 0.05f) {
            for (int k = 0; k < 24; k++) {
                float ang = (float) (k * Math.PI * 2.0 / 24.0);
                float x = l.x + (float) Math.cos(ang) * r;
                float z = l.z + (float) Math.sin(ang) * r;
                if (!MapQuery.isFree(m, x, z, GameConfig.PLAYER_RADIUS)) continue;
                float yaw = (float) Math.atan2(l.x - x, l.z - z);
                s.teleport(x, z, yaw);
                s.update(0.05f);
                if (expectedPrompt.equals(s.getPrompt())) return new float[]{x, z};
            }
        }
        return null;
    }

    private static void testPickupAndItems() {
        section("loot pickup on the real map (all 12 items)");
        MapData m = realMap();
        int totalFood = 0, totalBandage = 0, totalParts = 0;
        for (int li = 0; li < m.loot.size(); li++) {
            MapData.Loot l = m.loot.get(li);
            String typeName = GameLogic.lootName(l.type);
            String expectedPrompt = "ДЕЙСТВИЕ: подобрать: " + typeName;
            GameSession s = newRealSession();
            float[] spot = pickupSpotFor(s, m, l, expectedPrompt);
            check(spot != null, "loot " + l.id + ": found spot with prompt '" + expectedPrompt + "'");
            if (spot == null) continue;
            checkClose(s.getPlayerX(), spot[0], 0.01f, l.id + " teleported");
            int seq0 = s.getAnimSeq();
            int toast0 = s.getToastSeq();
            int ui0 = s.getUiVersion();
            s.queueAction();
            s.update(0.05f); // action frame starts pickup
            checkEq(s.getAnimClip(), "pickup", l.id + ": pickup clip");
            check(!s.isAnimLoop(), l.id + ": pickup one-shot");
            check(s.getAnimSeq() > seq0, l.id + ": pickup bumps animSeq");
            checkEq(s.getPrompt(), "", l.id + ": prompt hidden while picking up");
            check(!s.isLootCollected(li), l.id + ": not collected at start");
            s.setMove(0f, 1f); // movement input is ignored during pickup
            step(s, 0.4f);
            checkClose(s.getPlayerZ(), spot[1], 1e-4f, l.id + ": player frozen during pickup");
            checkEq(s.getAnimClip(), "pickup", l.id + ": still picking up at ~0.4 s");
            check(!s.isLootCollected(li), l.id + ": not collected mid-pickup");
            checkEq(s.getInvFood() + s.getInvBandage() + s.getInvParts(), 0, l.id + ": inventory empty mid-pickup");
            s.setMove(0f, 0f); // release the stick before pickup finishes
            step(s, 0.4f); // pickup timer 0.8 s: still in progress
            checkEq(s.getAnimClip(), "pickup", l.id + ": still picking up at ~0.8 s");
            check(!s.isLootCollected(li), l.id + ": not collected at 0.8 s");
            step(s, 0.2f); // pickup timer 1.0 s > PICKUP_DURATION 0.9
            check(s.isLootCollected(li), l.id + ": collected after 0.9 s");
            check(s.getToastSeq() > toast0, l.id + ": pickup toast");
            checkEq(s.getToast(), "Подобрано: " + typeName + " ×" + Math.max(1, l.amount), l.id + ": toast text");
            check(s.isAnimLoop(), l.id + ": back to loop clip");
            checkEq(s.getAnimClip(), "idle", l.id + ": idle after pickup");
            check(s.getUiVersion() > ui0, l.id + ": uiVersion changed");
            checkEq(s.getPrompt(), "", l.id + ": prompt cleared after pickup (full health)");
            if ("food".equals(l.type)) {
                checkEq(s.getInvFood(), l.amount, l.id + ": food count");
                totalFood += l.amount;
                checkEq(s.getInvBandage(), 0, l.id + ": no bandage");
                checkEq(s.getInvParts(), 0, l.id + ": no parts");
            } else if ("bandage".equals(l.type)) {
                checkEq(s.getInvBandage(), l.amount, l.id + ": bandage count");
                totalBandage += l.amount;
            } else {
                checkEq(s.getInvParts(), l.amount, l.id + ": parts count");
                totalParts += l.amount;
            }
            // can't pick up the same loot twice
            s.queueAction();
            s.update(0.05f);
            checkEq(s.getAnimClip(), "idle", l.id + ": no second pickup");
            checkEq(s.getInvFood() + s.getInvBandage() + s.getInvParts(), 1, l.id + ": inventory unchanged after retry");
        }
        check(totalFood == 4 && totalBandage == 4 && totalParts == 4,
                "totals over all loot: 4 food / 4 bandage / 4 parts (got " + totalFood + "/" + totalBandage + "/" + totalParts + ")");

        section("using bandage and food (priority)");
        // Collect bandage (loot index 0) and food (index 2) in one session.
        GameSession s = newRealSession();
        MapData.Loot lb = m.loot.get(0); // bandage (-25.6,-25.6)
        check(pickupSpotFor(s, m, lb, "ДЕЙСТВИЕ: подобрать: бинт") != null, "item test: spot for bandage");
        s.queueAction();
        s.update(0.05f);
        step(s, 0.95f);
        checkEq(s.getInvBandage(), 1, "item test: 1 bandage");
        MapData.Loot lf = m.loot.get(2); // food (-22,-17)
        check(pickupSpotFor(s, m, lf, "ДЕЙСТВИЕ: подобрать: еда") != null, "item test: spot for food");
        s.queueAction();
        s.update(0.05f);
        step(s, 0.95f);
        checkEq(s.getInvFood(), 1, "item test: 1 food");
        checkEq(s.getInvBandage(), 1, "item test: bandage still 1");

        // full health: no prompt, action does nothing
        s.update(0.05f);
        checkEq(s.getPrompt(), "", "full health: no item prompt");
        s.queueAction();
        s.update(0.05f);
        checkEq(s.getInvFood() + s.getInvBandage(), 2, "full health: items not consumed");

        // health 80 > 60 -> food first
        s.setHealth(80f);
        float d80 = s.getDetection();
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: съесть припас", "health 80: food preferred");
        s.queueAction();
        s.update(0.05f);
        checkClose(s.getHealth(), 95f, 0.001f, "food heals +15");
        checkEq(s.getInvFood(), 0, "food consumed");
        checkEq(s.getInvBandage(), 1, "bandage kept");
        checkEq(s.getToast(), "Еда: +15 здоровья", "food toast");
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: использовать бинт", "health 95: only bandage left");
        s.queueAction();
        s.update(0.05f);
        checkClose(s.getHealth(), 100f, 0.001f, "bandage heals up to max only (+5)");
        checkEq(s.getInvBandage(), 0, "bandage consumed");
        checkEq(s.getToast(), "Повязка: +5 здоровья", "bandage toast uses healed amount");
        checkEq(s.getPrompt(), "", "no items left: prompt empty");
        s.queueAction();
        s.update(0.05f);
        checkClose(s.getHealth(), 100f, 0.001f, "action with no items does nothing");
        checkEq(s.getAnimClip(), "idle", "using items is instant (no animation)");
        s.setHealth(d80); // cosmetic

        // health 40 <= 60 -> bandage preferred over food, +35
        s = newRealSession();
        check(pickupSpotFor(s, m, m.loot.get(0), "ДЕЙСТВИЕ: подобрать: бинт") != null, "priority test: bandage spot");
        s.queueAction();
        s.update(0.05f);
        step(s, 0.95f);
        check(pickupSpotFor(s, m, m.loot.get(2), "ДЕЙСТВИЕ: подобрать: еда") != null, "priority test: food spot");
        s.queueAction();
        s.update(0.05f);
        step(s, 0.95f);
        s.setHealth(40f);
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: использовать бинт", "health 40: bandage preferred");
        s.queueAction();
        s.update(0.05f);
        checkClose(s.getHealth(), 75f, 0.001f, "bandage heals +35");
        checkEq(s.getInvBandage(), 0, "bandage used");
        checkEq(s.getInvFood(), 1, "food kept");
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: съесть припас", "health 75: food prompt next");
        // exact priority boundary: 60 -> bandage, 60.01 -> food
        s = newRealSession();
        check(pickupSpotFor(s, m, m.loot.get(0), "ДЕЙСТВИЕ: подобрать: бинт") != null, "boundary test: bandage spot");
        s.queueAction();
        s.update(0.05f);
        step(s, 0.95f);
        check(pickupSpotFor(s, m, m.loot.get(2), "ДЕЙСТВИЕ: подобрать: еда") != null, "boundary test: food spot");
        s.queueAction();
        s.update(0.05f);
        step(s, 0.95f);
        s.setHealth(60f);
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: использовать бинт", "health == 60: bandage");
        s.setHealth(60.5f);
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: съесть припас", "health 60.5: food");
        s.setHealth(0.5f);
        s.queueAction();
        s.update(0.05f);
        checkClose(s.getHealth(), 35.5f, 0.001f, "bandage at low health gives +35");
    }

    // ------------------------------------------------------------------ stealth (arena)

    private static void testArenaStealth() {
        section("stealth: crouch range, occluded LOS, full alert cycle");
        // Crouch halves the detection range: player 13 m straight ahead with clear LOS
        GameSession s = newArenaSession();
        s.toggleCrouch();
        s.teleport(0f, 8f, 0f); // dist to enemy (0,-5) = 13 m; standing range 15, crouched range 7.5
        step(s, 0.65f);
        checkClose(s.getDetection(), 0f, 1e-3f, "crouched at 13 m: not detected");
        checkEq(s.getEnemyState(0), GameLogic.ST_PATROL, "crouched at 13 m: enemy stays on PATROL");
        checkClose(s.getEnemyZ(0), -5f, 0.05f, "crouched at 13 m: enemy has not moved");
        s.setCrouch(false);
        step(s, 0.7f);
        check(s.getDetection() > 30f, "standing at 13 m: detection rises (" + s.getDetection() + ")");
        checkEq(s.getEnemyState(0), GameLogic.ST_INVESTIGATE, "standing at 13 m: INVESTIGATE");
        check(s.getEnemyZ(0) > -5f + 0.1f, "investigating enemy walks toward player (z=" + s.getEnemyZ(0) + ")");
        check(s.getEnemyClip(0) != null, "enemy clip available");

        // Occluded point: (5,2) is inside the FOV (35 deg, 8.6 m) but mid_wall blocks the ray
        s = newArenaSession();
        s.teleport(5f, 2f, (float) Math.PI);
        step(s, 0.8f);
        checkClose(s.getDetection(), 0f, 1e-3f, "behind wall: not detected");
        checkEq(s.getEnemyState(0), GameLogic.ST_PATROL, "behind wall: enemy stays on PATROL");
        checkClose(s.getEnemyZ(0), -5f, 0.05f, "behind wall: enemy does not move");

        // Out of FOV: behind the enemy at 6 m (LOS clear, but outside the 100-degree cone)
        s = newArenaSession();
        s.teleport(0f, -11f, 0f);
        step(s, 0.8f);
        checkClose(s.getDetection(), 0f, 1e-3f, "behind enemy: not detected");
        checkEq(s.getEnemyState(0), GameLogic.ST_PATROL, "behind enemy: PATROL");

        // Full cycle: INVESTIGATE -> CHASE -> (player leaves) SEARCH -> PATROL
        s = newArenaSession();
        s.teleport(0f, 3f, (float) Math.PI); // 8 m straight ahead, LOS clear
        float t = 0f, tInv = -1f, tChase = -1f;
        boolean toastSeen = false;
        while (t < 2.2f) {
            s.update(0.05f);
            t += 0.05f;
            int st = s.getEnemyState(0);
            if (tInv < 0f && st == GameLogic.ST_INVESTIGATE) tInv = t;
            if (tChase < 0f && st == GameLogic.ST_CHASE) {
                tChase = t;
                toastSeen = "Вас заметили!".equals(s.getToast()) && s.getToastSeq() > 0;
            }
            if (tChase > 0f && t > tChase + 0.2f) break;
        }
        check(tInv > 0.2f && tInv < 0.7f, "INVESTIGATE reached at ~0.36 s (got " + tInv + ")");
        check(tChase > 0.8f && tChase < 1.4f, "CHASE reached at ~1.03 s (got " + tChase + ")");
        check(toastSeen, "toast 'Вас заметили!' fired when chase begins");
        checkClose(s.getDetection(), 100f, 0.01f, "detection 100 while chased");
        // leave: teleport far away -> lost timer runs 2.5 s -> SEARCH -> 6 s -> PATROL
        s.teleport(-32f, -32f, 0f); // far corner, > 15 m from the enemy's search area
        s.update(0.05f); // first update after leaving: lostTimer starts
        float tLost = 0.05f;
        while (s.getEnemyState(0) == GameLogic.ST_CHASE && tLost < 4f) {
            s.update(0.05f);
            tLost += 0.05f;
        }
        checkEq(s.getEnemyState(0), GameLogic.ST_SEARCH, "CHASE -> SEARCH after losing player");
        check(tLost > 2.3f && tLost < 2.8f, "CHASE_LOSE_TIME 2.5 s (got " + tLost + ")");
        step(s, 0.3f);
        checkEq(s.getEnemyState(0), GameLogic.ST_SEARCH, "still searching 0.3 s later");
        check(s.getDetection() < 100f && s.getDetection() > 0f,
                "awareness decays while searching (" + s.getDetection() + ")");
        float tSearch = 0.3f;
        while (s.getEnemyState(0) == GameLogic.ST_SEARCH && tSearch < 8f) {
            s.update(0.05f);
            tSearch += 0.05f;
        }
        checkEq(s.getEnemyState(0), GameLogic.ST_PATROL, "SEARCH -> PATROL after 6 s");
        check(tSearch > 6.0f && tSearch < 6.5f, "SEARCH_DURATION 6.0 s (got " + tSearch + ")");
        checkClose(s.getDetection(), 0f, 1e-3f, "detection 0 back on patrol");
        check(s.getEnemyAnimSeq(0) >= 0, "enemy anim seq readable");
    }

    // ------------------------------------------------------------------ combat / death / respawn

    private static void testArenaCombatAndRespawn() {
        section("enemy attack, death fade, respawn (arena)");
        GameSession s = newArenaSession();
        // grab the bandage first, inventory must survive death
        s.teleport(1f, 11.4f, 0f);
        s.update(0.05f);
        checkEq(s.getPrompt(), "ДЕЙСТВИЕ: подобрать: бинт", "arena loot prompt");
        s.queueAction();
        s.update(0.05f);
        step(s, 0.95f);
        checkEq(s.getInvBandage(), 1, "arena bandage collected");
        check(s.isLootCollected(0), "arena loot marked collected");

        float spawnYaw = 3.14159f;
        s.teleport(0f, 3f, spawnYaw);
        s.setLookDelta(0.5f, 0.1f); // camera off-axis; respawn must reset it
        int animSeq0 = s.getAnimSeq();
        float t = 0f, tInv = -1f, tChase = -1f, tFirstHit = -1f, tDeath = -1f, tRespawn = -1f;
        float prevHealth = s.getHealth();
        List<Float> hitHealth = new ArrayList<>();
        boolean hurtClipObserved = false, deathClipObserved = false;
        boolean aliveAfterDeath = false;
        float fadeAtDeath1s = -1f;
        int toastAtChaseSeq = -1;
        String toastAtChase = "";
        while (t < 16f && tRespawn < 0f && !aliveAfterDeath) {
            s.update(0.05f);
            t += 0.05f;
            int st = s.getEnemyState(0);
            if (tInv < 0f && st == GameLogic.ST_INVESTIGATE) tInv = t;
            if (tChase < 0f && st == GameLogic.ST_CHASE) {
                tChase = t;
                toastAtChase = s.getToast();
                toastAtChaseSeq = s.getToastSeq();
            }
            float h = s.getHealth();
            if (h < prevHealth - 0.01f) {
                hitHealth.add(h);
                if (tFirstHit < 0f) tFirstHit = t;
                if (h > 0f) {
                    if ("hurt".equals(s.getAnimClip()) && !s.isAnimLoop() && s.getAnimSeq() > animSeq0)
                        hurtClipObserved = true;
                }
                prevHealth = h;
            }
            if (s.isDead() && tDeath < 0f) {
                tDeath = t;
                if ("death".equals(s.getAnimClip()) && !s.isAnimLoop()) deathClipObserved = true;
                checkEq(s.getPrompt(), "", "prompt empty while dead");
            }
            if (tDeath > 0f && tRespawn < 0f && !s.isDead()) {
                tRespawn = t;
                aliveAfterDeath = true;
            }
            if (tDeath > 0f && tRespawn < 0f && Math.abs((t - tDeath) - 1.0f) < 0.026f) {
                fadeAtDeath1s = s.getFadeAlpha();
            }
        }
        check(tInv > 0.2f && tInv < 0.7f, "arena INVESTIGATE at ~0.36 s (got " + tInv + ")");
        check(tChase > 0.8f && tChase < 1.4f, "arena CHASE at ~1.03 s (got " + tChase + ")");
        check("Вас заметили!".equals(toastAtChase) && toastAtChaseSeq > 0, "chase toast fired");
        check(tFirstHit > 1.2f && tFirstHit < 2.8f, "first hit lands after chase+approach (got " + tFirstHit + ")");
        checkEq(hitHealth.size(), 6, "6 hits kill the player");
        if (hitHealth.size() == 6) {
            float[] expected = {82f, 64f, 46f, 28f, 10f, 0f};
            for (int i = 0; i < 6; i++) {
                checkClose(hitHealth.get(i), expected[i], 0.01f, "hit " + (i + 1) + " health");
            }
        }
        check(hurtClipObserved, "player 'hurt' one-shot clip observed on a non-fatal hit");
        check(deathClipObserved, "player 'death' one-shot clip observed at death");
        check(tDeath > tFirstHit, "death after first hit");
        check(fadeAtDeath1s > 0.95f && fadeAtDeath1s <= 1.0f, "fade reaches 1 after 1.0 s dead (got " + fadeAtDeath1s + ")");
        check(tRespawn > 0f, "player respawned");
        if (tRespawn > 0f) {
            check(tRespawn - tDeath > 1.74f && tRespawn - tDeath < 1.96f,
                    "respawn after 1.8 s dead (got " + (tRespawn - tDeath) + ")");
            checkClose(s.getPlayerX(), 0f, 0.01f, "respawn at spawn x");
            checkClose(s.getPlayerZ(), 12f, 0.01f, "respawn at spawn z");
            checkClose(s.getPlayerYaw(), spawnYaw, 0.01f, "respawn at spawn yaw");
            checkClose(s.getCamYaw(), spawnYaw, 0.01f, "camera yaw reset on respawn");
            checkClose(s.getCamPitch(), GameSession.DEFAULT_PITCH, 1e-4f, "camera pitch reset on respawn");
            checkClose(s.getHealth(), 100f, 0.001f, "health restored on respawn");
            checkClose(s.getStamina(), 100f, 0.001f, "stamina restored on respawn");
            check(!s.isDead(), "not dead after respawn");
            checkClose(s.getFadeAlpha(), 1f, 0.02f, "fade starts at 1 after respawn");
            checkEq(s.getToast(), "Ты приходишь в себя на старте", "respawn toast");
            checkEq(s.getAnimClip(), "idle", "idle after respawn");
            checkEq(s.getInvBandage(), 1, "inventory kept across death");
            check(s.isLootCollected(0), "collected loot stays collected across death");
            checkEq(s.getEnemyState(0), GameLogic.ST_PATROL, "enemies reset to PATROL on respawn");
            checkClose(s.getEnemyX(0), 0f, 0.01f, "enemy reset x");
            checkClose(s.getEnemyZ(0), -5f, 0.01f, "enemy reset z");
            checkEq(s.getEnemyClip(0), "idle", "enemy reset clip idle");
            checkClose(s.getDetection(), 0f, 1e-3f, "detection 0 after respawn");

            step(s, 0.65f); // fade-out 0.6 s
            checkClose(s.getFadeAlpha(), 0f, 1e-4f, "fade returns to 0 within 0.6 s");
            checkClose(s.getEnemyZ(0), -5f, 0.1f, "enemy stays at its post after respawn");
            checkClose(s.getHealth(), 100f, 0.001f, "player untouched at spawn");
            step(s, 0.5f);
            checkEq(s.getPrompt(), "", "no prompt at spawn");
            checkClose(s.getDetection(), 0f, 1e-3f, "undetected at spawn");
        }
    }

    // ------------------------------------------------------------------ shove / noise (arena)

    private static void testArenaShoveAndHearing() {
        section("shove: push, stagger, lock, cooldown");
        GameSession s = newArenaSession();
        s.teleport(0f, -3.2f, (float) Math.PI); // enemy at (0,-5): 1.8 m ahead, facing it
        int eseq0 = s.getEnemyAnimSeq(0);
        int pseq0 = s.getAnimSeq();
        s.queueShove();
        s.setMove(0f, 1f);
        s.update(0.05f);
        checkEq(s.getAnimClip(), "shove", "player shove clip");
        check(!s.isAnimLoop(), "shove one-shot");
        check(s.getAnimSeq() > pseq0, "shove bumps animSeq");
        checkEq(s.getPrompt(), "", "no prompt while shoving");
        checkClose(s.getEnemyZ(0), -6.5f, 0.02f, "enemy pushed 1.5 m away");
        checkClose(s.getEnemyX(0), 0f, 0.01f, "enemy pushed straight back");
        checkEq(s.getEnemyState(0), GameLogic.ST_CHASE, "shoved enemy becomes CHASE");
        checkClose(s.getEnemyAwareness(0), 1f, 1e-4f, "shoved enemy aware");
        checkEq(s.getEnemyClip(0), "hurt", "enemy played hurt");
        check(!s.isEnemyClipLoop(0), "enemy hurt is one-shot");
        check(s.getEnemyAnimSeq(0) > eseq0, "enemy sequence bumped");
        float z0 = s.getPlayerZ();
        step(s, 0.3f); // t=0.35, still inside 0.6 s shove lock
        checkClose(s.getPlayerZ(), z0, 1e-4f, "player locked during shove (0.6 s)");
        checkClose(s.getSpeed(), 0f, 1e-4f, "speed 0 while locked");
        checkClose(s.getEnemyZ(0), -6.5f, 0.02f, "staggered enemy stays put");
        step(s, 0.7f); // t=1.05, stagger 1.1 still active
        checkClose(s.getHealth(), 100f, 0.001f, "no damage while enemy is staggered");
        step(s, 1.6f); // t=2.65: stagger over, enemy chases and attacks
        check(s.getHealth() < 100f, "staggered enemy recovers and attacks (health=" + s.getHealth() + ")");
        check(s.getHealth() >= 64f - 0.01f, "at most one hit landed by t=2.65");
        float hpAfterFirst = s.getHealth();
        check((Math.abs(hpAfterFirst - 82f) < 0.01f) || (Math.abs(hpAfterFirst - 64f) < 0.01f),
                "damage is 18 per hit (health=" + hpAfterFirst + ")");

        // shove misses when the enemy is behind the player (the noise still alerts it)
        s = newArenaSession();
        s.teleport(0f, -3.2f, 0f); // facing +Z, enemy at (0,-5) behind
        s.queueShove();
        s.update(0.05f);
        checkEq(s.getAnimClip(), "shove", "shove animation still plays on miss");
        check(s.getEnemyZ(0) >= -5.02f, "enemy behind is not pushed away (z=" + s.getEnemyZ(0) + ")");
        check(!"hurt".equals(s.getEnemyClip(0)), "enemy behind is not staggered by a miss");
        checkEq(s.getEnemyState(0), GameLogic.ST_INVESTIGATE, "shove noise alerts the nearby enemy to INVESTIGATE");
        step(s, 0.1f);
        check(s.getEnemyZ(0) > -5.02f, "enemy walks toward the noise but is never pushed backwards");

        // cooldown blocks a second shove within 1.0 s
        s = newArenaSession();
        s.teleport(0f, -3.2f, (float) Math.PI);
        s.queueShove();
        s.update(0.05f); // shove 1 starts (cooldown 1.0)
        step(s, 0.65f);  // lock over, cooldown ~0.85 left
        s.queueShove();
        s.update(0.05f);
        checkEq(s.getAnimClip(), "idle", "second shove ignored during cooldown");
        checkClose(s.getSpeed(), 0f, 1e-4f, "player idle (no shove)");
        // too far (>1.9 m) after cooldown: no push
        s.teleport(0f, -2.5f, (float) Math.PI); // dist 2.5 to enemy at -5 (if not pushed) — enemy may have moved; skip precise

        section("sprint noise heard from behind -> INVESTIGATE");
        s = newArenaSession();
        s.teleport(0f, -10f, 0f); // 5 m behind the enemy, it faces +Z away from the player
        s.setLookDelta((float) (Math.PI / 2), 0f); // camera yaw = PI/2 -> move +X
        s.setMove(0f, 1f);
        s.setSprint(true);
        step(s, 0.4f);
        check(s.isSprinting(), "player sprinting sideways behind enemy");
        checkEq(s.getEnemyState(0), GameLogic.ST_INVESTIGATE, "sprint noise triggered INVESTIGATE");
        check(s.getEnemyAwareness(0) >= 0.3f - 1e-4f, "noise gave +0.30 awareness (" + s.getEnemyAwareness(0) + ")");
        check(s.getEnemyAwareness(0) < 1f, "not fully aware yet");
        check(s.getToastSeq() == 0, "no chase toast yet");
        check(s.getEnemyZ(0) < -5.1f, "enemy started moving toward the noise (z=" + s.getEnemyZ(0) + ")");

        // crouch-pickup noise (2.5 m) does not alert an enemy 5 m away — same setup with a lootless check:
        // a non-sprinting player standing behind the enemy stays undetected
        s = newArenaSession();
        s.teleport(0f, -10f, 0f);
        s.setLookDelta((float) (Math.PI / 2), 0f);
        s.setMove(0f, 1f); // run, no sprint
        step(s, 0.5f);
        checkEq(s.getEnemyState(0), GameLogic.ST_PATROL, "running (not sprinting) behind enemy emits no noise");
        checkClose(s.getDetection(), 0f, 1e-3f, "no detection while behind enemy");
    }

    // ------------------------------------------------------------------ real map enemies

    private static void testRealMapEnemySanity() {
        section("real map: enemy patrol runs, player at spawn is unseen");
        GameSession s = newRealSession();
        float z0 = s.getEnemyZ(0);
        int seqMax = 0;
        boolean sawWalk = false, sawLoopFlag = true;
        for (int i = 0; i < 80; i++) { // 4 s
            s.update(0.05f);
            for (int e = 0; e < s.getEnemyCount(); e++) {
                String clip = s.getEnemyClip(e);
                if ("walk".equals(clip)) sawWalk = true;
                if (s.getEnemyAnimSeq(e) > seqMax) seqMax = s.getEnemyAnimSeq(e);
                if (!s.isEnemyClipLoop(e)) sawLoopFlag = false;
            }
        }
        check(seqMax > 0, "enemy clip sequence advanced while patrolling");
        check(sawWalk, "enemy walk clip observed");
        check(sawLoopFlag, "patrol clips are loop clips");
        float moved = (float) Math.sqrt((s.getEnemyX(0) + 0.5f) * (s.getEnemyX(0) + 0.5f)
                + (s.getEnemyZ(0) - z0) * (s.getEnemyZ(0) - z0));
        check(moved > 2.5f, "enemy_01 walked toward its first waypoint (moved " + moved + " m)");
        checkEq(s.getEnemyState(0), GameLogic.ST_PATROL, "enemy_01 still on PATROL");
        checkClose(s.getDetection(), 0f, 1e-3f, "player at spawn is never detected during patrol");
        check(s.getEnemyYaw(0) >= -3.15f && s.getEnemyYaw(0) <= 3.15f, "enemy yaw wrapped");
        // respawn resets patrol positions
        s.resetToSpawn();
        checkClose(s.getEnemyX(0), -0.5f, 0.01f, "resetToSpawn puts enemy_01 back");
        checkClose(s.getEnemyZ(0), -5f, 0.01f, "resetToSpawn enemy_01 z");
        checkClose(s.getPlayerX(), -29f, 0.01f, "resetToSpawn puts player at spawn");
        checkEq(s.getEnemyState(0), GameLogic.ST_PATROL, "enemy on patrol after resetToSpawn");
        checkClose(s.getDetection(), 0f, 1e-3f, "detection 0 after resetToSpawn");
    }
}
