package com.forrun.game.logic;

import com.forrun.game.render.map.MapData;

import java.util.ArrayList;
import java.util.List;

/**
 * Complete gameplay simulation for For Run (pure Java, no android imports):
 * player movement/vault/pickup/herbs, stamina, health, stealth-aware patrol AI with
 * A* pathfinding, shove/attack combat and endless respawn. Thread safety is provided by the
 * caller ({@code GameSession} synchronizes all access).
 *
 * Coordinate conventions: metres, Y up, +Z forward; yaw 0 faces +Z, forward=(sin,cos).
 */
public final class GameLogic {
    // enemy states
    public static final int ST_PATROL = 0;
    public static final int ST_INVESTIGATE = 1;
    public static final int ST_CHASE = 2;
    public static final int ST_SEARCH = 3;

    // player action modes
    public static final int MODE_NORMAL = 0;
    public static final int MODE_VAULT = 1;
    public static final int MODE_PICKUP = 2;
    public static final int MODE_HURT = 3;
    public static final int MODE_SHOVE = 4;
    public static final int MODE_DEAD = 5;

    private static final float COS_HALF_FOV =
            (float) Math.cos(Math.toRadians(GameConfig.VISION_CONE_DEG * 0.5f));
    private static final float PATH_GOAL_TOL2 =
            GameConfig.ENEMY_PATH_GOAL_TOLERANCE * GameConfig.ENEMY_PATH_GOAL_TOLERANCE;

    /** Runtime loot state (collected flag + map data). */
    public static final class LootState {
        public final MapData.Loot data;
        public boolean collected;

        LootState(MapData.Loot data) {
            this.data = data;
        }
    }

    /** Runtime enemy state; rendering reads position/yaw/clip, tests can read everything. */
    public static final class Enemy {
        public final MapData.Enemy data;
        public float x, z, yaw;
        public int state = ST_PATROL;
        /** 0..1 detection accumulation for this enemy. */
        public float awareness;
        public float lastKnownX, lastKnownZ;
        public float stateTimer;
        public float lostTimer;
        public float attackCooldown;
        public float staggerTimer;
        public float attackAnimTimer;
        public float waitTimer;
        public int wpIndex;
        public float lookBaseYaw;
        public boolean arrived;
        public boolean moving;

        NavGrid.Path path;
        int pathIndex;
        float pathTimer;
        float pathGoalX, pathGoalZ;

        public String clip = "idle";
        public boolean clipLoop = true;
        public int clipSeq;

        Enemy(MapData.Enemy data) {
            this.data = data;
            this.x = data.x;
            this.z = data.z;
            this.yaw = data.yaw;
            this.lastKnownX = data.x;
            this.lastKnownZ = data.z;
        }
    }

    private static final class VaultCandidate {
        float landX, landZ, dist, top;
    }

    private final MapData map;
    private final NavGrid nav;
    private final List<LootState> loot = new ArrayList<>();
    private final List<Enemy> enemies = new ArrayList<>();

    // ---- player state
    private float x, y, z, yaw;
    private float speed;
    private boolean crouch;
    private boolean sprinting;       // draining stamina (hud indicator)
    private boolean sprintActive;
    private boolean exhausted;
    private float health = GameConfig.MAX_HEALTH;
    private float stamina = 100f;
    private float detection;
    private boolean dead;
    private float fadeAlpha;
    private int respawnSeq;
    private float time;
    private int mode = MODE_NORMAL;
    private float modeTimer;
    private int food, bandage, parts;

    // input helpers
    private float lastDirX = 0f, lastDirZ = 1f;
    private float sprintNoiseTimer;
    private float footstepNoiseTimer;

    // action targets / timers
    private float vaultStartX, vaultStartZ, vaultEndX, vaultEndZ, vaultExtraLift;
    private LootState pickupTarget;
    private float shoveCooldown;

    // animation
    private String animClip = "idle";
    private boolean animLoop = true;
    private int animSeq;

    // ui strings
    private String prompt = "";
    private String toast = "";
    private int toastSeq;
    private float chaseToastCooldown;

    // scratch for moveCircle
    private final float[] moveOut = new float[2];

    public GameLogic(MapData map) {
        if (map == null) throw new IllegalArgumentException("map == null");
        this.map = map;
        this.nav = new NavGrid(map);
        for (MapData.Loot l : map.loot) loot.add(new LootState(l));
        for (MapData.Enemy ed : map.enemies) enemies.add(new Enemy(ed));
        resetAll();
    }

    // ------------------------------------------------------------------ resets

    private void resetAll() {
        x = map.spawnX;
        z = map.spawnZ;
        y = 0f;
        yaw = map.spawnYaw;
        speed = 0f;
        crouch = false;
        sprinting = false;
        sprintActive = false;
        exhausted = false;
        health = GameConfig.MAX_HEALTH;
        stamina = 100f;
        detection = 0f;
        dead = false;
        fadeAlpha = 0f;
        mode = MODE_NORMAL;
        modeTimer = 0f;
        food = 0;
        bandage = 0;
        parts = 0;
        lastDirX = (float) Math.sin(yaw);
        lastDirZ = (float) Math.cos(yaw);
        sprintNoiseTimer = 0f;
        footstepNoiseTimer = 0f;
        shoveCooldown = 0f;
        pickupTarget = null;
        chaseToastCooldown = 0f;
        for (LootState l : loot) l.collected = false;
        resetEnemies();
        prompt = "";
        toast = "";
        animClip = "idle";
        animLoop = true;
        time = 0f;
        refreshPrompt();
    }

    /** Full debug reset: player at spawn, fresh loot/inventory, enemies back on patrol. */
    public void resetToSpawn() {
        resetAll();
    }

    private void resetEnemies() {
        for (Enemy e : enemies) {
            MapData.Enemy d = e.data;
            e.x = d.x;
            e.z = d.z;
            e.yaw = d.yaw;
            e.state = ST_PATROL;
            e.awareness = 0f;
            e.lastKnownX = d.x;
            e.lastKnownZ = d.z;
            e.stateTimer = 0f;
            e.lostTimer = 0f;
            e.attackCooldown = 0f;
            e.staggerTimer = 0f;
            e.attackAnimTimer = 0f;
            e.wpIndex = 0;
            e.waitTimer = d.patrol.isEmpty() ? 0f : Math.max(0f, d.patrol.get(0)[2]);
            e.arrived = false;
            e.moving = false;
            e.path = null;
            e.pathIndex = 0;
            e.pathTimer = 0f;
            e.pathGoalX = 0f;
            e.pathGoalZ = 0f;
            e.clip = e.waitTimer > 0f ? "idle" : "walk";
            e.clipLoop = true;
        }
    }

    // ------------------------------------------------------------------ public API

    public void toggleCrouch() {
        if (mode == MODE_DEAD) return;
        crouch = !crouch;
    }

    public void setCrouch(boolean on) {
        crouch = on;
    }

    /** Debug/test helper: teleport the player (cancels the current action, keeps stats). */
    public void teleport(float nx, float nz, float nyaw) {
        x = nx;
        z = nz;
        y = 0f;
        yaw = nyaw;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        if (!dead && mode != MODE_NORMAL) {
            mode = MODE_NORMAL;
            modeTimer = 0f;
        }
        pickupTarget = null;
        refreshPrompt();
    }

    /** Debug/test helper (0..100). Does not trigger death/respawn by itself. */
    public void debugSetHealth(float v) {
        health = clamp(v, 0f, GameConfig.MAX_HEALTH);
        refreshPrompt(); // item prompt depends on health
    }

    /** Debug/test helper (0..100). */
    public void debugSetStamina(float v) {
        stamina = clamp(v, 0f, 100f);
        exhausted = stamina <= 0f;
    }

    public float getX() { return x; }
    public float getY() { return y; }
    public float getZ() { return z; }
    public float getYaw() { return yaw; }
    public float getSpeed() { return speed; }
    public float getHealth() { return health; }
    public float getStamina() { return stamina; }
    /** 0..1 (the HUD scales it to 0..100). */
    public float getDetection() { return detection; }
    public boolean isCrouching() { return crouch; }
    public boolean isSprinting() { return sprinting; }
    public boolean isExhausted() { return exhausted; }
    public boolean isDead() { return dead; }
    public float getFadeAlpha() { return fadeAlpha; }
    public int getRespawnSeq() { return respawnSeq; }
    public int getMode() { return mode; }
    public float getModeTimer() { return modeTimer; }
    public float getTime() { return time; }
    public int getFood() { return food; }
    public int getBandage() { return bandage; }
    public int getParts() { return parts; }
    public int getTotalItems() { return food + bandage + parts; }
    public String getAnimClip() { return animClip; }
    public boolean isAnimLoop() { return animLoop; }
    public int getAnimSeq() { return animSeq; }
    public String getPrompt() { return prompt; }
    public String getToast() { return toast; }
    public int getToastSeq() { return toastSeq; }
    public MapData getMap() { return map; }
    public NavGrid getNavGrid() { return nav; }
    public List<Enemy> getEnemies() { return enemies; }
    public List<LootState> getLoot() { return loot; }
    public int getLootCount() { return loot.size(); }
    public boolean isLootCollected(int i) { return loot.get(i).collected; }
    public Enemy getEnemy(int i) { return enemies.get(i); }
    public int getEnemyCount() { return enemies.size(); }

    public int getCollectedLootCount() {
        int c = 0;
        for (LootState l : loot) if (l.collected) c++;
        return c;
    }

    public static String lootName(String type) {
        if ("bandage".equals(type)) return "бинт";
        if ("food".equals(type)) return "еда";
        if ("parts".equals(type)) return "детали";
        return type == null ? "предмет" : type;
    }

    // ------------------------------------------------------------------ update

    /**
     * Advances the whole simulation.
     *
     * @param dt           seconds (clamped to 0.1)
     * @param moveX        joystick right (+1)
     * @param moveZ        joystick forward (+1)
     * @param camYaw       camera yaw used for camera-relative movement
     * @param sprintHeld   sprint button held
     * @param actionPressed one-shot action press this frame
     * @param shovePressed one-shot shove press this frame
     */
    public void update(float dt, float moveX, float moveZ, float camYaw,
                       boolean sprintHeld, boolean actionPressed, boolean shovePressed) {
        if (dt <= 0f) return;
        if (dt > 0.1f) dt = 0.1f;
        time += dt;
        if (shoveCooldown > 0f) shoveCooldown = Math.max(0f, shoveCooldown - dt);
        if (sprintNoiseTimer > 0f) sprintNoiseTimer = Math.max(0f, sprintNoiseTimer - dt);
        if (footstepNoiseTimer > 0f) footstepNoiseTimer = Math.max(0f, footstepNoiseTimer - dt);
        if (chaseToastCooldown > 0f) chaseToastCooldown = Math.max(0f, chaseToastCooldown - dt);
        if (mode != MODE_DEAD && fadeAlpha > 0f) {
            fadeAlpha = Math.max(0f, fadeAlpha - dt / GameConfig.RESPAWN_FADE_OUT);
        }

        // action candidates are evaluated at the player's current position
        VaultCandidate vc = null;
        LootState lc = null;
        float lcDist = Float.MAX_VALUE;
        if (mode == MODE_NORMAL) {
            vc = findVault();
            lc = findPickup();
            if (lc != null) lcDist = dist(lc.data.x, lc.data.z);
        }

        updatePlayer(dt, moveX, moveZ, camYaw, sprintHeld, actionPressed, shovePressed, vc, lc, lcDist);

        if (mode == MODE_NORMAL) separatePlayerFromEnemies();
        updateEnemies(dt);

        float maxAware = 0f;
        for (int i = 0; i < enemies.size(); i++) {
            if (enemies.get(i).awareness > maxAware) maxAware = enemies.get(i).awareness;
        }
        detection = dead ? 0f : clamp(maxAware, 0f, 1f);
        refreshPrompt();
    }

    // ------------------------------------------------------------------ player

    private void updatePlayer(float dt, float moveX, float moveZ, float camYaw,
                              boolean sprintHeld, boolean actionPressed, boolean shovePressed,
                              VaultCandidate vc, LootState lc, float lcDist) {
        switch (mode) {
            case MODE_VAULT:
                updateVault(dt);
                return;
            case MODE_PICKUP:
                updatePickup(dt);
                return;
            case MODE_HURT:
                modeTimer -= dt;
                speed = 0f;
                sprinting = false;
                sprintActive = false;
                if (modeTimer <= 0f) {
                    mode = MODE_NORMAL;
                    modeTimer = 0f;
                    selectLocomotionClip();
                }
                return;
            case MODE_SHOVE:
                modeTimer -= dt;
                speed = 0f;
                sprinting = false;
                sprintActive = false;
                if (modeTimer <= 0f) {
                    mode = MODE_NORMAL;
                    modeTimer = 0f;
                    selectLocomotionClip();
                }
                return;
            case MODE_DEAD:
                updateDead(dt);
                return;
            default:
                break;
        }

        // --- context action (vault / pickup / use item)
        if (actionPressed) {
            if (vc != null && (lc == null || vc.dist <= lcDist)) {
                startVault(vc);
                return;
            }
            if (lc != null) {
                startPickup(lc, lcDist);
                return;
            }
            tryUseItem(); // instant; movement continues this frame
        }
        if (shovePressed && shoveCooldown <= 0f) {
            startShove();
            return;
        }

        // --- locomotion
        float mx = clamp(moveX, -1f, 1f), mz = clamp(moveZ, -1f, 1f);
        float mag = (float) Math.sqrt(mx * mx + mz * mz);
        boolean hasInput = mag > GameConfig.JOY_DEADZONE;
        boolean wantSprint = sprintHeld && !crouch && hasInput
                && mag > GameConfig.JOY_RUN_THRESHOLD && !exhausted && stamina > 0f;

        float targetSpeed = 0f;
        float dirX, dirZ;
        if (hasInput) {
            float n = Math.min(1f, mag);
            float ux = mx / mag, uz = mz / mag;
            float sy = (float) Math.sin(camYaw), cy = (float) Math.cos(camYaw);
            dirX = sy * uz - cy * ux;
            dirZ = cy * uz + sy * ux;
            float dl = (float) Math.sqrt(dirX * dirX + dirZ * dirZ);
            if (dl > 1e-6f) { dirX /= dl; dirZ /= dl; }
            lastDirX = dirX;
            lastDirZ = dirZ;

            float cap;
            if (crouch) {
                cap = GameConfig.CROUCH_SPEED;
            } else if (wantSprint) {
                // low stamina slows the sprint down towards RUN_SPEED
                if (stamina < GameConfig.STAMINA_LOW) {
                    float t = clamp(stamina / GameConfig.STAMINA_LOW, 0f, 1f);
                    cap = GameConfig.RUN_SPEED
                            + (GameConfig.SPRINT_SPEED - GameConfig.RUN_SPEED) * (0.35f + 0.65f * t);
                } else {
                    cap = GameConfig.SPRINT_SPEED;
                }
            } else if (n > GameConfig.JOY_RUN_THRESHOLD) {
                cap = GameConfig.RUN_SPEED;
            } else {
                cap = GameConfig.WALK_SPEED;
            }
            float analog;
            if (wantSprint) {
                analog = 0.85f + 0.15f * clamp((n - GameConfig.JOY_RUN_THRESHOLD)
                        / (1f - GameConfig.JOY_RUN_THRESHOLD), 0f, 1f);
            } else if (n <= GameConfig.JOY_RUN_THRESHOLD) {
                analog = 0.55f + 0.45f * (n / GameConfig.JOY_RUN_THRESHOLD);
            } else {
                analog = 1f;
            }
            targetSpeed = cap * analog;
        } else {
            dirX = lastDirX;
            dirZ = lastDirZ;
        }

        if (speed < targetSpeed) {
            speed = Math.min(targetSpeed, speed + GameConfig.ACCEL * dt);
        } else if (speed > targetSpeed) {
            speed = Math.max(targetSpeed, speed - GameConfig.DECEL * dt);
        }

        // --- stamina: drains only while actually outrunning the normal run speed
        sprintActive = wantSprint && hasInput;
        boolean draining = sprintActive && speed > GameConfig.RUN_SPEED;
        sprinting = draining;
        if (draining) {
            stamina = Math.max(0f, stamina - GameConfig.STAMINA_SPRINT_DRAIN * dt);
            if (stamina <= 0f) exhausted = true;
        } else {
            stamina = Math.min(100f, stamina + (crouch
                    ? GameConfig.STAMINA_REGEN_CROUCH : GameConfig.STAMINA_REGEN) * dt);
            if (exhausted && stamina >= GameConfig.STAMINA_RECOVER) exhausted = false;
        }
        if (draining && sprintNoiseTimer <= 0f) {
            emitNoise(x, z, GameConfig.NOISE_SPRINT);
            sprintNoiseTimer = GameConfig.NOISE_SPRINT_INTERVAL;
        }

        // --- footstep noise while moving (walk / run / crouch-walk); crouching is quieter
        if (speed > 0.25f && footstepNoiseTimer <= 0f) {
            float noiseRadius, noiseInterval;
            if (crouch) {
                noiseRadius = GameConfig.NOISE_CROUCH_WALK;
                noiseInterval = GameConfig.NOISE_CROUCH_WALK_INTERVAL;
            } else if (speed > GameConfig.RUN_SPEED) {
                noiseRadius = GameConfig.NOISE_RUN;
                noiseInterval = GameConfig.NOISE_RUN_INTERVAL;
            } else {
                noiseRadius = GameConfig.NOISE_WALK;
                noiseInterval = GameConfig.NOISE_WALK_INTERVAL;
            }
            emitNoise(x, z, noiseRadius);
            footstepNoiseTimer = noiseInterval;
        }

        // --- move
        if (speed > 0.02f) {
            if (hasInput) {
                float targetYaw = (float) Math.atan2(dirX, dirZ);
                float diff = wrapAngle(targetYaw - yaw);
                float k = 1f - (float) Math.exp(-14f * dt);
                yaw = wrapAngle(yaw + diff * k);
            }
            float stepX = dirX * speed * dt;
            float stepZ = dirZ * speed * dt;
            moveCircle(moveOut, x, z, stepX, stepZ, GameConfig.PLAYER_RADIUS);
            x = moveOut[0];
            z = moveOut[1];
        }

        selectLocomotionClip();
    }

    /** Axis-separated sub-stepped circle movement vs colliders + map bounds. */
    private void moveCircle(float[] out, float cx, float cz, float dx, float dz, float r) {
        float maxComp = Math.max(Math.abs(dx), Math.abs(dz));
        int n = Math.max(1, (int) Math.ceil(maxComp / 0.12f));
        float sx = dx / n, sz = dz / n;
        float limX = map.width * 0.5f - r;
        float limZ = map.depth * 0.5f - r;
        for (int i = 0; i < n; i++) {
            float nx = cx + sx;
            if (nx < -limX) nx = -limX; else if (nx > limX) nx = limX;
            if (!MapQuery.collides(map, nx, cz, r)) cx = nx;
            float nz = cz + sz;
            if (nz < -limZ) nz = -limZ; else if (nz > limZ) nz = limZ;
            if (!MapQuery.collides(map, cx, nz, r)) cz = nz;
        }
        out[0] = cx;
        out[1] = cz;
    }

    private void selectLocomotionClip() {
        String clip;
        if (speed < 0.15f) {
            clip = crouch ? "crouch_idle" : "idle";
        } else if (crouch) {
            clip = "crouch_walk";
        } else if (speed < 2.7f) {
            clip = "walk";
        } else if (speed < 5.4f) {
            clip = "run";
        } else {
            clip = "sprint";
        }
        if (!clip.equals(animClip) || !animLoop) {
            animClip = clip;
            animLoop = true;
        }
    }

    private void playOneShot(String clip) {
        animClip = clip;
        animLoop = false;
        animSeq++;
    }

    private void say(String message) {
        toast = message;
        toastSeq++;
    }

    // ------------------------------------------------------------------ vault

    private VaultCandidate findVault() {
        VaultCandidate best = null;
        float fx = (float) Math.sin(yaw), fz = (float) Math.cos(yaw);
        List<MapData.Box> cols = map.colliders;
        for (int i = 0; i < cols.size(); i++) {
            MapData.Box b = cols.get(i);
            if (!b.vaultable || !b.collide) continue;
            float top = b.y + b.h;
            if (top < GameConfig.VAULT_MIN_HEIGHT || top > GameConfig.VAULT_MAX_HEIGHT) continue;
            boolean inX = x >= b.minX() && x <= b.maxX();
            boolean inZ = z >= b.minZ() && z <= b.maxZ();
            float gap, nx, nz, landX, landZ;
            if (!inX && inZ) {
                // inward normal: points from the player toward the box (facing dot must be positive)
                nx = x < b.x ? 1f : -1f;
                nz = 0f;
                gap = x < b.x ? b.minX() - x : x - b.maxX();
                // land on the far side of the box (cross it along X)
                landX = x < b.x ? b.maxX() + GameConfig.VAULT_LAND_MARGIN
                        : b.minX() - GameConfig.VAULT_LAND_MARGIN;
                landZ = z;
            } else if (!inZ && inX) {
                nx = 0f;
                nz = z < b.z ? 1f : -1f;
                gap = z < b.z ? b.minZ() - z : z - b.maxZ();
                // land on the far side of the box (cross it along Z)
                landZ = z < b.z ? b.maxZ() + GameConfig.VAULT_LAND_MARGIN
                        : b.minZ() - GameConfig.VAULT_LAND_MARGIN;
                landX = x;
            } else {
                continue; // inside footprint or at a corner: no perpendicular face
            }
            if (gap > GameConfig.VAULT_REACH) continue;
            if (fx * nx + fz * nz < GameConfig.VAULT_FACING_DOT) continue;
            if (!MapQuery.isFree(map, landX, landZ, GameConfig.PLAYER_RADIUS)) continue;
            if (best == null || gap < best.dist) {
                if (best == null) best = new VaultCandidate();
                best.landX = landX;
                best.landZ = landZ;
                best.dist = gap;
                best.top = top;
            }
        }
        return best;
    }

    private void startVault(VaultCandidate c) {
        mode = MODE_VAULT;
        modeTimer = 0f;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        vaultStartX = x;
        vaultStartZ = z;
        vaultEndX = c.landX;
        vaultEndZ = c.landZ;
        vaultExtraLift = Math.max(0f, c.top + 0.02f - GameConfig.VAULT_ANIM_LIFT);
        yaw = (float) Math.atan2(vaultEndX - vaultStartX, vaultEndZ - vaultStartZ);
        playOneShot("vault");
    }

    private void updateVault(float dt) {
        modeTimer += dt;
        float s = clamp(modeTimer / GameConfig.VAULT_DURATION, 0f, 1f);
        float sm = s * s * (3f - 2f * s);
        x = vaultStartX + (vaultEndX - vaultStartX) * sm;
        z = vaultStartZ + (vaultEndZ - vaultStartZ) * sm;
        float sn = (float) Math.sin((float) Math.PI * s);
        y = vaultExtraLift * sn * sn;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        if (s >= 1f) {
            x = vaultEndX;
            z = vaultEndZ;
            y = 0f;
            mode = MODE_NORMAL;
            modeTimer = 0f;
            emitNoise(x, z, GameConfig.NOISE_VAULT);
            selectLocomotionClip();
        }
    }

    // ------------------------------------------------------------------ pickup / items

    private LootState findPickup() {
        LootState best = null;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < loot.size(); i++) {
            LootState l = loot.get(i);
            if (l.collected) continue;
            float dx = l.data.x - x, dz = l.data.z - z;
            float d2 = dx * dx + dz * dz;
            if (d2 <= GameConfig.PICKUP_RANGE * GameConfig.PICKUP_RANGE && d2 < bestD) {
                bestD = d2;
                best = l;
            }
        }
        return best;
    }

    private void startPickup(LootState l, float lootDist) {
        mode = MODE_PICKUP;
        modeTimer = 0f;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        pickupTarget = l;
        if (lootDist > 1e-3f) {
            yaw = (float) Math.atan2(l.data.x - x, l.data.z - z);
        }
        playOneShot("pickup");
    }

    private void updatePickup(float dt) {
        modeTimer += dt;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        if (modeTimer >= GameConfig.PICKUP_DURATION) {
            mode = MODE_NORMAL;
            modeTimer = 0f;
            LootState l = pickupTarget;
            pickupTarget = null;
            if (l != null && !l.collected) collectLoot(l);
            emitNoise(x, z, GameConfig.PICKUP_NOISE_RADIUS);
            selectLocomotionClip();
        }
    }

    private void collectLoot(LootState l) {
        l.collected = true;
        int amount = Math.max(1, l.data.amount);
        if ("bandage".equals(l.data.type)) bandage += amount;
        else if ("food".equals(l.data.type)) food += amount;
        else parts += amount;
        say("Подобрано: " + lootName(l.data.type) + " ×" + amount);
    }

    /** 1 = bandage, 2 = food, 0 = none. Shared by action handling and the prompt. */
    private int preferredItem() {
        if (health >= GameConfig.MAX_HEALTH - 0.01f) return 0;
        if (bandage > 0 && (health <= GameConfig.BANDAGE_PRIORITY_HEALTH || food == 0)) return 1;
        if (food > 0) return 2;
        if (bandage > 0) return 1;
        return 0;
    }

    private boolean tryUseItem() {
        int item = preferredItem();
        if (item == 1) {
            float healed = Math.min(GameConfig.BANDAGE_HEAL, GameConfig.MAX_HEALTH - health);
            health += healed;
            bandage--;
            say("Повязка: +" + Math.round(healed) + " здоровья");
            return true;
        }
        if (item == 2) {
            float healed = Math.min(GameConfig.FOOD_HEAL, GameConfig.MAX_HEALTH - health);
            health += healed;
            food--;
            say("Еда: +" + Math.round(healed) + " здоровья");
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ shove

    private void startShove() {
        mode = MODE_SHOVE;
        modeTimer = GameConfig.SHOVE_LOCK;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        shoveCooldown = GameConfig.SHOVE_COOLDOWN;
        playOneShot("shove");
        emitNoise(x, z, GameConfig.NOISE_SHOVE);

        float fx = (float) Math.sin(yaw), fz = (float) Math.cos(yaw);
        for (int i = 0; i < enemies.size(); i++) {
            Enemy e = enemies.get(i);
            float dx = e.x - x, dz = e.z - z;
            float d = (float) Math.sqrt(dx * dx + dz * dz);
            if (d > GameConfig.SHOVE_RANGE) continue;
            float dot = d > 1e-4f ? (dx * fx + dz * fz) / d : 1f;
            if (dot < GameConfig.SHOVE_CONE_DOT) continue;
            float ux = d > 1e-4f ? dx / d : fx, uz = d > 1e-4f ? dz / d : fz;
            pushEnemy(e, ux, uz, GameConfig.SHOVE_PUSH);
            e.staggerTimer = GameConfig.ENEMY_STAGGER_TIME;
            e.attackAnimTimer = 0f;
            e.awareness = 1f;
            e.state = ST_CHASE;
            e.lastKnownX = x;
            e.lastKnownZ = z;
            e.lostTimer = 0f;
            e.stateTimer = 0f;
            e.waitTimer = 0f;
            e.arrived = false;
            e.path = null;
            e.pathIndex = 0;
            e.pathTimer = 0f;
            e.clip = "hurt";
            e.clipLoop = false;
            e.clipSeq++;
        }
    }

    private void pushEnemy(Enemy e, float ux, float uz, float dist) {
        float chunk = 0.15f;
        int n = Math.max(1, (int) Math.ceil(dist / chunk));
        float step = dist / n;
        float limX = map.width * 0.5f - GameConfig.ENEMY_RADIUS;
        float limZ = map.depth * 0.5f - GameConfig.ENEMY_RADIUS;
        for (int i = 0; i < n; i++) {
            float nx = e.x + ux * step;
            if (nx < -limX) nx = -limX; else if (nx > limX) nx = limX;
            if (!MapQuery.collides(map, nx, e.z, GameConfig.ENEMY_RADIUS)) e.x = nx;
            float nz = e.z + uz * step;
            if (nz < -limZ) nz = -limZ; else if (nz > limZ) nz = limZ;
            if (!MapQuery.collides(map, e.x, nz, GameConfig.ENEMY_RADIUS)) e.z = nz;
        }
    }

    private void separatePlayerFromEnemies() {
        float minSep = GameConfig.ENEMY_SEPARATION;
        for (int i = 0; i < enemies.size(); i++) {
            Enemy e = enemies.get(i);
            float dx = x - e.x, dz = z - e.z;
            float d2 = dx * dx + dz * dz;
            if (d2 >= minSep * minSep || d2 < 1e-8f) continue;
            float d = (float) Math.sqrt(d2);
            float push = minSep - d;
            float px = dx / d * push, pz = dz / d * push;
            // try full separation first, then slide along a single axis if blocked by a wall
            if (MapQuery.isFree(map, x + px, z + pz, GameConfig.PLAYER_RADIUS)) {
                x += px; z += pz;
            } else if (MapQuery.isFree(map, x + px, z, GameConfig.PLAYER_RADIUS)) {
                x += px;
            } else if (MapQuery.isFree(map, x, z + pz, GameConfig.PLAYER_RADIUS)) {
                z += pz;
            }
        }
    }

    // ------------------------------------------------------------------ damage / death

    private void damagePlayer(float amount) {
        if (dead || amount <= 0f) return;
        health = Math.max(0f, health - amount);
        if (health <= 0f) {
            enterDead();
            return;
        }
        if (mode == MODE_VAULT) return; // never interrupt a vault mid-flight
        mode = MODE_HURT;
        modeTimer = GameConfig.HURT_TIME;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        pickupTarget = null;
        playOneShot("hurt");
    }

    private void enterDead() {
        if (mode == MODE_VAULT) {
            x = vaultEndX;
            z = vaultEndZ;
        }
        y = 0f;
        dead = true;
        mode = MODE_DEAD;
        modeTimer = 0f;
        fadeAlpha = 0f;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        pickupTarget = null;
        playOneShot("death");
    }

    private void updateDead(float dt) {
        modeTimer += dt;
        fadeAlpha = clamp(modeTimer / GameConfig.DEATH_FADE_TIME, 0f, 1f);
        if (modeTimer >= GameConfig.RESPAWN_TIME) doRespawn();
    }

    private void doRespawn() {
        x = map.spawnX;
        z = map.spawnZ;
        y = 0f;
        yaw = map.spawnYaw;
        health = GameConfig.MAX_HEALTH;
        stamina = 100f;
        crouch = false;
        exhausted = false;
        speed = 0f;
        sprinting = false;
        sprintActive = false;
        dead = false;
        mode = MODE_NORMAL;
        modeTimer = 0f;
        fadeAlpha = 1f;
        pickupTarget = null;
        resetEnemies();
        respawnSeq++;
        say("Ты приходишь в себя на старте");
        selectLocomotionClip();
    }

    // ------------------------------------------------------------------ noise & enemies

    /** Emits a noise event heard by enemies within radius (investigate / re-target chase). */
    private void emitNoise(float px, float pz, float radius) {
        if (dead) return;
        float r2 = radius * radius;
        for (int i = 0; i < enemies.size(); i++) {
            Enemy e = enemies.get(i);
            float dx = px - e.x, dz = pz - e.z;
            if (dx * dx + dz * dz > r2) continue;
            if (e.staggerTimer > 0f) continue;
            if (e.state == ST_CHASE) {
                e.lastKnownX = px;
                e.lastKnownZ = pz;
                continue;
            }
            e.awareness = Math.min(0.9f, e.awareness + GameConfig.NOISE_HEARD_AWARENESS);
            if (e.state == ST_PATROL) {
                enterInvestigate(e, px, pz);
            } else {
                e.lastKnownX = px;
                e.lastKnownZ = pz;
                e.arrived = false;
                e.path = null;
                e.pathIndex = 0;
                e.pathTimer = 0f;
                if (e.state == ST_SEARCH) e.stateTimer = 0f;
            }
        }
    }

    private void updateEnemies(float dt) {
        for (int i = 0; i < enemies.size(); i++) updateEnemy(enemies.get(i), dt);
    }

    private void updateEnemy(Enemy e, float dt) {
        if (e.attackCooldown > 0f) e.attackCooldown = Math.max(0f, e.attackCooldown - dt);
        if (e.staggerTimer > 0f) e.staggerTimer = Math.max(0f, e.staggerTimer - dt);
        if (e.attackAnimTimer > 0f) e.attackAnimTimer = Math.max(0f, e.attackAnimTimer - dt);
        e.moving = false;

        boolean staggered = e.staggerTimer > 0f;
        boolean attackingAnim = e.attackAnimTimer > 0f;

        if (dead) {
            if (!staggered && !attackingAnim) setEnemyLoopClip(e, "idle");
            return;
        }

        // ---- perception
        boolean see = canSee(e);
        float distP = dist(e.x, e.z);
        float visRange = crouch ? GameConfig.VISION_RANGE * GameConfig.CROUCH_VISIBILITY_FACTOR
                : GameConfig.VISION_RANGE;
        if (see) {
            if (e.state == ST_CHASE) {
                e.awareness = 1f;
                e.lostTimer = 0f;
                e.lastKnownX = x;
                e.lastKnownZ = z;
            } else {
                boolean inShadow = isInShadow();
                float shadowFactor = inShadow ? 0.5f : 1f;
                float rate = (crouch ? GameConfig.CROUCH_DETECT_RATE : 1f)
                        * shadowFactor
                        * (0.55f + 0.9f * (1f - distP / visRange));
                e.awareness = Math.min(1f, e.awareness + rate * dt);
                e.lastKnownX = x;
                e.lastKnownZ = z;
            }
        } else if (e.state == ST_CHASE) {
            e.lostTimer += dt;
        } else {
            float decay = e.state == ST_PATROL ? GameConfig.AWARENESS_DECAY
                    : GameConfig.AWARENESS_DECAY_IN_ALERT;
            e.awareness = Math.max(0f, e.awareness - decay * dt);
        }

        // ---- state transitions
        if (!staggered) {
            switch (e.state) {
                case ST_PATROL:
                    if (see && e.awareness >= 1f) enterChase(e);
                    else if (see && e.awareness >= GameConfig.GLIMPSE_THRESHOLD) enterInvestigate(e, x, z);
                    break;
                case ST_INVESTIGATE:
                    if (see && e.awareness >= 1f) {
                        enterChase(e);
                    } else if (e.arrived) {
                        if (see) e.stateTimer = 0f;
                        else e.stateTimer += dt;
                        if (!see && e.stateTimer >= GameConfig.INVESTIGATE_HOLD) returnToPatrol(e);
                    } else {
                        e.stateTimer = 0f;
                    }
                    break;
                case ST_CHASE:
                    if (!see && e.lostTimer >= GameConfig.CHASE_LOSE_TIME) enterSearch(e);
                    break;
                case ST_SEARCH:
                    if (see && e.awareness >= 0.6f) {
                        enterChase(e);
                    } else if (see && e.awareness >= GameConfig.GLIMPSE_THRESHOLD) {
                        enterInvestigate(e, x, z);
                    } else {
                        e.stateTimer += dt;
                        if (e.stateTimer >= GameConfig.SEARCH_DURATION) returnToPatrol(e);
                    }
                    break;
                default:
                    break;
            }
        }

        // ---- behavior
        if (staggered) {
            e.clip = "hurt";
            e.clipLoop = false;
            return;
        }
        if (attackingAnim) {
            e.clip = "shove";
            e.clipLoop = false;
            return;
        }
        if (e.state != ST_CHASE && e.state != ST_PATROL && e.state != ST_INVESTIGATE
                && e.state != ST_SEARCH) {
            return;
        }

        switch (e.state) {
            case ST_PATROL:
                updatePatrol(e, dt);
                break;
            case ST_INVESTIGATE: {
                boolean arr = followPath(e, e.lastKnownX, e.lastKnownZ, GameConfig.INVESTIGATE_SPEED, dt);
                if (arr) {
                    if (!e.arrived) {
                        e.arrived = true;
                        e.lookBaseYaw = e.yaw;
                    }
                    if (!see) {
                        e.yaw = wrapAngle(e.lookBaseYaw
                                + 0.9f * (float) Math.sin(e.stateTimer * 1.7f));
                    } else {
                        facePoint(e, x, z, dt);
                    }
                } else {
                    e.arrived = false;
                }
                break;
            }
            case ST_CHASE:
                if (see && distP <= GameConfig.ENEMY_ATTACK_RANGE && e.attackCooldown <= 0f) {
                    e.attackAnimTimer = GameConfig.ENEMY_ATTACK_ANIM_TIME;
                    e.attackCooldown = GameConfig.ENEMY_ATTACK_COOLDOWN;
                    e.arrived = false;
                    e.clip = "shove";
                    e.clipLoop = false;
                    e.clipSeq++;
                    damagePlayer(GameConfig.ENEMY_ATTACK_DAMAGE);
                    return;
                }
                {
                    boolean arr = followPath(e, e.lastKnownX, e.lastKnownZ, GameConfig.CHASE_SPEED, dt);
                    if (arr) {
                        e.arrived = true;
                        if (see) facePoint(e, x, z, dt);
                    } else {
                        e.arrived = false;
                    }
                }
                break;
            case ST_SEARCH: {
                boolean arr = followPath(e, e.lastKnownX, e.lastKnownZ, GameConfig.SEARCH_SPEED, dt);
                if (arr) {
                    if (!e.arrived) {
                        e.arrived = true;
                        e.lookBaseYaw = e.yaw;
                    }
                    e.yaw = wrapAngle(e.lookBaseYaw
                            + 0.9f * (float) Math.sin(e.stateTimer * 1.7f));
                } else {
                    e.arrived = false;
                }
                break;
            }
            default:
                break;
        }
        // enemy-vs-player separation (enemy side)
        if (e.state == ST_CHASE) separateEnemyFromPlayer(e);

        // ---- locomotion clip when no one-shot is active
        if (e.staggerTimer <= 0f && e.attackAnimTimer <= 0f) {
            String clip;
            if (e.state == ST_CHASE) clip = e.moving ? "run" : "idle";
            else clip = e.moving ? "walk" : "idle";
            setEnemyLoopClip(e, clip);
        }
    }

    private void setEnemyLoopClip(Enemy e, String clip) {
        if (!clip.equals(e.clip) || !e.clipLoop) {
            if (!clip.equals(e.clip)) e.clipSeq++;
            e.clip = clip;
            e.clipLoop = true;
        }
    }

    private void updatePatrol(Enemy e, float dt) {
        List<float[]> pts = e.data.patrol;
        if (pts.isEmpty()) return;
        if (e.waitTimer > 0f) {
            e.waitTimer -= dt;
            int next = (e.wpIndex + 1) % pts.size();
            float[] nwp = pts.get(next);
            facePoint(e, nwp[0], nwp[1], dt);
            if (e.waitTimer <= 0f) {
                e.wpIndex = next;
                e.path = null;
                e.pathIndex = 0;
                e.pathTimer = 0f;
                e.arrived = false;
            }
            return;
        }
        float[] wp = pts.get(e.wpIndex);
        boolean arr = followPath(e, wp[0], wp[1], GameConfig.PATROL_SPEED, dt);
        if (arr) {
            float wait = Math.max(0f, wp[2]);
            if (wait > 0f) {
                e.waitTimer = wait;
            } else {
                e.wpIndex = (e.wpIndex + 1) % pts.size();
            }
            e.path = null;
            e.pathIndex = 0;
            e.pathTimer = 0f;
            e.arrived = true;
        }
    }

    private void enterChase(Enemy e) {
        e.state = ST_CHASE;
        e.awareness = 1f;
        e.lostTimer = 0f;
        e.stateTimer = 0f;
        e.waitTimer = 0f;
        e.arrived = false;
        e.path = null;
        e.pathIndex = 0;
        e.pathTimer = 0f;
        e.lastKnownX = x;
        e.lastKnownZ = z;
        if (chaseToastCooldown <= 0f) {
            say("Вас заметили!");
            chaseToastCooldown = 3f;
        }
    }

    private void enterInvestigate(Enemy e, float targetX, float targetZ) {
        e.state = ST_INVESTIGATE;
        e.stateTimer = 0f;
        e.waitTimer = 0f;
        e.arrived = false;
        e.path = null;
        e.pathIndex = 0;
        e.pathTimer = 0f;
        e.lastKnownX = targetX;
        e.lastKnownZ = targetZ;
    }

    private void enterSearch(Enemy e) {
        e.state = ST_SEARCH;
        e.stateTimer = 0f;
        e.lostTimer = 0f;
        e.arrived = false;
        e.path = null;
        e.pathIndex = 0;
        e.pathTimer = 0f;
    }

    private void returnToPatrol(Enemy e) {
        e.state = ST_PATROL;
        e.awareness = 0f;
        e.stateTimer = 0f;
        e.arrived = false;
        e.waitTimer = 0f;
        e.path = null;
        e.pathIndex = 0;
        e.pathTimer = 0f;
        int best = 0;
        float bestD = Float.MAX_VALUE;
        List<float[]> pts = e.data.patrol;
        for (int i = 0; i < pts.size(); i++) {
            float[] p = pts.get(i);
            float dx = p[0] - e.x, dz = p[1] - e.z;
            float d2 = dx * dx + dz * dz;
            if (d2 < bestD) { bestD = d2; best = i; }
        }
        e.wpIndex = best;
    }

    private boolean canSee(Enemy e) {
        float range = crouch ? GameConfig.VISION_RANGE * GameConfig.CROUCH_VISIBILITY_FACTOR
                : GameConfig.VISION_RANGE;
        float dx = x - e.x, dz = z - e.z;
        float d2 = dx * dx + dz * dz;
        if (d2 > range * range) return false;
        if (d2 < 1e-8f) return true;
        float fx = (float) Math.sin(e.yaw), fz = (float) Math.cos(e.yaw);
        float dot = (dx * fx + dz * fz) / (float) Math.sqrt(d2);
        if (dot < COS_HALF_FOV) return false;
        float eyeY = crouch ? GameConfig.CROUCH_EYE_HEIGHT : GameConfig.EYE_HEIGHT;
        return !MapQuery.segmentBlocked(map, e.x, GameConfig.ENEMY_EYE_HEIGHT, e.z, x, eyeY, z);
    }

    /** True when the player stands in shadow (a collider blocks the line to the sun). */
    private boolean isInShadow() {
        float rx = -map.sunDir[0], ry = -map.sunDir[1], rz = -map.sunDir[2];
        float len = 25f;
        float eyeY = crouch ? GameConfig.CROUCH_EYE_HEIGHT : GameConfig.EYE_HEIGHT;
        return MapQuery.segmentBlocked(map, x, eyeY, z, x + rx * len, eyeY + ry * len, z + rz * len);
    }

    private void separateEnemyFromPlayer(Enemy e) {
        float dx = e.x - x, dz = e.z - z;
        float d2 = dx * dx + dz * dz;
        float minSep = GameConfig.ENEMY_SEPARATION;
        if (d2 >= minSep * minSep) return;
        if (d2 < 1e-8f) { dx = 1f; dz = 0f; d2 = 1f; }
        float d = (float) Math.sqrt(d2);
        float push = minSep - d;
        float px = dx / d * push, pz = dz / d * push;
        float limX = map.width * 0.5f - GameConfig.ENEMY_RADIUS;
        float limZ = map.depth * 0.5f - GameConfig.ENEMY_RADIUS;
        float nx = clamp(e.x + px, -limX, limX);
        float nz = clamp(e.z + pz, -limZ, limZ);
        if (!MapQuery.collides(map, nx, nz, GameConfig.ENEMY_RADIUS)) { e.x = nx; e.z = nz; }
        else if (!MapQuery.collides(map, nx, e.z, GameConfig.ENEMY_RADIUS)) e.x = nx;
        else if (!MapQuery.collides(map, e.x, nz, GameConfig.ENEMY_RADIUS)) e.z = nz;
    }

    // ------------------------------------------------------------------ path following

    private void ensurePath(Enemy e, float tx, float tz, float dt) {
        if (e.pathTimer > 0f) e.pathTimer -= dt;
        float gx = tx - e.pathGoalX, gz = tz - e.pathGoalZ;
        boolean moved = gx * gx + gz * gz > PATH_GOAL_TOL2;
        boolean need;
        if (e.path == null) {
            need = e.pathTimer <= 0f;
        } else if (e.pathIndex >= e.path.len) {
            need = moved;
        } else {
            need = e.pathTimer <= 0f || moved;
        }
        if (!need) return;
        e.path = nav.findPath(e.x, e.z, tx, tz);
        e.pathIndex = 0;
        e.pathGoalX = tx;
        e.pathGoalZ = tz;
        e.pathTimer = GameConfig.ENEMY_PATH_REFRESH;
    }

    /**
     * Follows an A* path toward (tx,tz); returns true when the goal has been reached
     * (or is unreachable and the enemy is standing at the closest approach).
     */
    private boolean followPath(Enemy e, float tx, float tz, float speed, float dt) {
        ensurePath(e, tx, tz, dt);
        NavGrid.Path p = e.path;
        if (p == null) {
            // no path: try to walk straight at the target
            float dx = tx - e.x, dz = tz - e.z;
            float d = (float) Math.sqrt(dx * dx + dz * dz);
            if (d <= GameConfig.ENEMY_ARRIVE_DIST) return true;
            float ux = dx / d, uz = dz / d;
            float step = Math.min(speed * dt, d);
            if (step > 1e-5f) {
                if (stepEnemy(e, ux * step, uz * step)) moveEnemy(e, ux * step, uz * step, dt);
                else e.pathTimer = 0f;
            }
            return d - step <= GameConfig.ENEMY_ARRIVE_DIST;
        }
        if (e.pathIndex >= p.len) return true;
        float remaining = speed * dt;
        int guard = 0;
        while (remaining > 1e-5f && e.pathIndex < p.len && guard++ < 6) {
            float nx = p.xs[e.pathIndex], nz = p.zs[e.pathIndex];
            float dx = nx - e.x, dz = nz - e.z;
            float d = (float) Math.sqrt(dx * dx + dz * dz);
            if (d <= 1e-4f) {
                e.pathIndex++;
                continue;
            }
            float ux = dx / d, uz = dz / d;
            if (remaining < d - 1e-4f) {
                if (moveEnemy(e, ux * remaining, uz * remaining, dt)) e.moving = true;
                else { e.pathTimer = 0f; break; }
                remaining = 0f;
            } else {
                if (moveEnemy(e, dx, dz, dt)) e.moving = true;
                else { e.pathTimer = 0f; break; }
                remaining -= d;
                e.pathIndex++;
            }
        }
        return e.pathIndex >= p.len;
    }

    private boolean stepEnemy(Enemy e, float dx, float dz) {
        float limX = map.width * 0.5f - GameConfig.ENEMY_RADIUS;
        float limZ = map.depth * 0.5f - GameConfig.ENEMY_RADIUS;
        float nx = clamp(e.x + dx, -limX, limX);
        float nz = clamp(e.z + dz, -limZ, limZ);
        return !MapQuery.collides(map, nx, nz, GameConfig.ENEMY_RADIUS);
    }

    /** Moves the enemy by (dx,dz) with sub-stepped axis-separated collision; returns true if it moved noticeably. */
    private boolean moveEnemy(Enemy e, float dx, float dz, float dt) {
        float maxComp = Math.max(Math.abs(dx), Math.abs(dz));
        int n = Math.max(1, (int) Math.ceil(maxComp / 0.12f));
        float sx = dx / n, sz = dz / n;
        float limX = map.width * 0.5f - GameConfig.ENEMY_RADIUS;
        float limZ = map.depth * 0.5f - GameConfig.ENEMY_RADIUS;
        float oldX = e.x, oldZ = e.z;
        for (int i = 0; i < n; i++) {
            float nx = clamp(e.x + sx, -limX, limX);
            if (!MapQuery.collides(map, nx, e.z, GameConfig.ENEMY_RADIUS)) e.x = nx;
            float nz = clamp(e.z + sz, -limZ, limZ);
            if (!MapQuery.collides(map, e.x, nz, GameConfig.ENEMY_RADIUS)) e.z = nz;
        }
        float mdx = e.x - oldX, mdz = e.z - oldZ;
        float moved = (float) Math.sqrt(mdx * mdx + mdz * mdz);
        if (moved > 1e-4f) {
            float targetYaw = (float) Math.atan2(mdx, mdz);
            float diff = wrapAngle(targetYaw - e.yaw);
            e.yaw = wrapAngle(e.yaw + diff * (1f - (float) Math.exp(-10f * dt)));
        }
        return moved > 1e-3f && moved > 0.5f * Math.max(Math.abs(dx), Math.abs(dz));
    }

    private void facePoint(Enemy e, float tx, float tz, float dt) {
        float dx = tx - e.x, dz = tz - e.z;
        if (dx * dx + dz * dz < 1e-8f) return;
        float targetYaw = (float) Math.atan2(dx, dz);
        float diff = wrapAngle(targetYaw - e.yaw);
        e.yaw = wrapAngle(e.yaw + diff * (1f - (float) Math.exp(-10f * dt)));
    }

    // ------------------------------------------------------------------ prompt

    private void refreshPrompt() {
        if (mode != MODE_NORMAL || dead) {
            prompt = "";
            return;
        }
        VaultCandidate vc = findVault();
        LootState lc = findPickup();
        if (vc != null && lc == null) {
            prompt = "ДЕЙСТВИЕ: перелезть";
            return;
        }
        if (lc != null) {
            float ld = dist(lc.data.x, lc.data.z);
            if (vc != null && vc.dist <= ld) prompt = "ДЕЙСТВИЕ: перелезть";
            else prompt = "ДЕЙСТВИЕ: подобрать: " + lootName(lc.data.type);
            return;
        }
        int item = preferredItem();
        if (item == 1) prompt = "ДЕЙСТВИЕ: использовать бинт";
        else if (item == 2) prompt = "ДЕЙСТВИЕ: съесть припас";
        else prompt = "";
    }

    // ------------------------------------------------------------------ math helpers

    private float dist(float px, float pz) {
        float dx = px - x, dz = pz - z;
        return (float) Math.sqrt(dx * dx + dz * dz);
    }

    public static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** Wraps an angle in radians into (-PI, PI]. */
    public static float wrapAngle(float a) {
        while (a > (float) Math.PI) a -= (float) (Math.PI * 2.0);
        while (a <= -(float) Math.PI) a += (float) (Math.PI * 2.0);
        return a;
    }
}
