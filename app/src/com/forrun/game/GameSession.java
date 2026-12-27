package com.forrun.game;

import com.forrun.game.logic.GameConfig;
import com.forrun.game.logic.GameLogic;
import com.forrun.game.render.map.MapData;

/**
 * Thread-safe facade between the Android UI/GL layers and the pure-Java gameplay
 * simulation ({@link GameLogic}).
 *
 * Input setters (UI thread) only touch simple fields; {@link #update(float)} runs the whole
 * simulation under one lock on the GL thread; HUD/rendering read cached volatile values.
 * Enemy/loot getters are meant for the GL thread right after update() (same thread).
 */
public class GameSession {
    // ---- constants kept as aliases for the renderer/hud and older docs
    public static final float PLAYER_RADIUS = GameConfig.PLAYER_RADIUS;
    public static final float EYE_HEIGHT = GameConfig.EYE_HEIGHT;
    public static final float CROUCH_EYE_HEIGHT = GameConfig.CROUCH_EYE_HEIGHT;
    public static final float WALK_SPEED = GameConfig.WALK_SPEED;
    public static final float RUN_SPEED = GameConfig.RUN_SPEED;
    public static final float SPRINT_SPEED = GameConfig.SPRINT_SPEED;
    public static final float CROUCH_SPEED = GameConfig.CROUCH_SPEED;
    public static final float ACCEL = GameConfig.ACCEL;
    public static final float DECEL = GameConfig.DECEL;
    public static final float JOY_DEADZONE = GameConfig.JOY_DEADZONE;
    public static final float JOY_RUN_THRESHOLD = GameConfig.JOY_RUN_THRESHOLD;
    public static final float LOOK_YAW_PER_PX = GameConfig.LOOK_YAW_PER_PX;
    public static final float LOOK_PITCH_PER_PX = GameConfig.LOOK_PITCH_PER_PX;
    public static final float MIN_PITCH = GameConfig.MIN_PITCH;
    public static final float MAX_PITCH = GameConfig.MAX_PITCH;
    public static final float DEFAULT_PITCH = GameConfig.DEFAULT_PITCH;

    private MapData map;
    private GameLogic logic;

    // camera (look input is applied immediately, like before)
    private volatile float camYaw, camPitch = DEFAULT_PITCH;

    // raw input (UI thread -> update)
    private float moveX, moveZ;
    private boolean sprintHeld;
    private boolean actionPending;
    private boolean shovePending;

    // cached snapshot for volatile reads from any thread
    private volatile float playerX, playerY, playerZ, playerYaw, speed;
    private volatile String animClip = "idle";
    private volatile boolean animLoop = true;
    private volatile int animSeq;
    private volatile boolean crouch;
    private volatile boolean sprintOut;
    private volatile boolean sprinting;
    private volatile boolean exhausted;
    private volatile float health = 100f;
    private volatile float stamina = 100f;
    private volatile float detection = 0f;
    private volatile boolean dead;
    private volatile float fadeAlpha;
    private volatile int invFood, invBandage, invParts;
    private volatile String prompt = "";
    private volatile String toast = "";
    private volatile int toastSeq;
    private volatile int uiVersion;

    // UI change detection on quantized values
    private int qHealth = -1, qStamina = -1, qDet = -1, qFade = -1;
    private boolean qDead, qCrouch;
    private int qFood = -1, qBandage = -1, qParts = -1, qToastSeq = -1;
    private String qPrompt = "";
    private int respawnSeqSeen;

    public GameSession() {
    }

    // ------------------------------------------------------------------ setup

    /** Called by the renderer when the map has been loaded. No-op after the first call. */
    public synchronized void initIfNeeded(MapData map) {
        if (this.map != null || map == null) return;
        this.map = map;
        this.logic = new GameLogic(map);
        respawnSeqSeen = logic.getRespawnSeq();
        camYaw = map.spawnYaw;
        camPitch = DEFAULT_PITCH;
        syncCache();
    }

    public boolean isReady() {
        return logic != null;
    }

    public MapData getMap() {
        return map;
    }

    /** Full reset back to the map spawn (fresh loot/inventory, enemies at patrol start). */
    public synchronized void resetToSpawn() {
        if (logic == null) return;
        logic.resetToSpawn();
        camYaw = map.spawnYaw;
        camPitch = DEFAULT_PITCH;
        moveX = 0f;
        moveZ = 0f;
        sprintHeld = false;
        actionPending = false;
        shovePending = false;
        syncCache();
    }

    /** Test/debug helper: moves the player instantly and aligns the camera yaw. */
    public synchronized void teleport(float x, float z, float yaw) {
        if (logic == null) return;
        logic.teleport(x, z, yaw);
        camYaw = yaw;
        camPitch = DEFAULT_PITCH;
        moveX = 0f;
        moveZ = 0f;
        syncCache();
    }

    // ------------------------------------------------------------------ input

    /** Joystick vector: mx = right (+1), mz = forward/up (+1), both in [-1, 1]. */
    public synchronized void setMove(float mx, float mz) {
        moveX = clamp(mx, -1f, 1f);
        moveZ = clamp(mz, -1f, 1f);
    }

    /** Camera look drag in pixels from HudView (dx right, dy down). */
    public synchronized void addLook(float dxPx, float dyPx) {
        camYaw = wrapAngle(camYaw - dxPx * LOOK_YAW_PER_PX);
        camPitch = clamp(camPitch - dyPx * LOOK_PITCH_PER_PX, MIN_PITCH, MAX_PITCH);
    }

    /** Programmatic camera look in radians (dt-independent; useful for tests / gamepad). */
    public synchronized void setLookDelta(float yawDeltaRad, float pitchDeltaRad) {
        camYaw = wrapAngle(camYaw + yawDeltaRad);
        camPitch = clamp(camPitch + pitchDeltaRad, MIN_PITCH, MAX_PITCH);
    }

    public synchronized void toggleCrouch() {
        if (logic == null) return;
        logic.toggleCrouch();
        syncCache();
    }

    public synchronized void setCrouch(boolean on) {
        if (logic == null) return;
        logic.setCrouch(on);
        syncCache();
    }

    public synchronized void setSprint(boolean held) {
        sprintHeld = held;
        sprintOut = held;
    }

    /** Action/interact button (context: vault / pickup / use item). */
    public synchronized void queueAction() {
        actionPending = true;
    }

    public synchronized boolean consumeAction() {
        boolean p = actionPending;
        actionPending = false;
        return p;
    }

    /** Shove button. */
    public synchronized void queueShove() {
        shovePending = true;
    }

    public synchronized boolean consumeShove() {
        boolean p = shovePending;
        shovePending = false;
        return p;
    }

    // ------------------------------------------------------------------ update

    /** Advances gameplay by dt seconds (clamped to 0.1 s). Safe to call before init. */
    public synchronized void update(float dt) {
        if (logic == null || dt <= 0f) return;
        if (dt > 0.1f) dt = 0.1f;
        boolean act = actionPending;
        actionPending = false;
        boolean shv = shovePending;
        shovePending = false;
        logic.update(dt, moveX, moveZ, camYaw, sprintHeld, act, shv);
        if (logic.getRespawnSeq() != respawnSeqSeen) {
            respawnSeqSeen = logic.getRespawnSeq();
            camYaw = map.spawnYaw;
            camPitch = DEFAULT_PITCH;
        }
        syncCache();
    }

    private void syncCache() {
        if (logic == null) return;
        playerX = logic.getX();
        playerY = logic.getY();
        playerZ = logic.getZ();
        playerYaw = logic.getYaw();
        speed = logic.getSpeed();
        animClip = logic.getAnimClip();
        animLoop = logic.isAnimLoop();
        animSeq = logic.getAnimSeq();
        crouch = logic.isCrouching();
        sprinting = logic.isSprinting();
        exhausted = logic.isExhausted();
        health = logic.getHealth();
        stamina = logic.getStamina();
        detection = logic.getDetection() * 100f;
        dead = logic.isDead();
        fadeAlpha = logic.getFadeAlpha();
        invFood = logic.getFood();
        invBandage = logic.getBandage();
        invParts = logic.getParts();
        prompt = logic.getPrompt();
        toast = logic.getToast();
        toastSeq = logic.getToastSeq();

        int nh = Math.round(health * 2f);
        int ns = Math.round(stamina * 2f);
        int nd = Math.round(detection * 2f);
        int nf = Math.round(fadeAlpha * 40f);
        boolean changed = nh != qHealth || ns != qStamina || nd != qDet || nf != qFade
                || dead != qDead || crouch != qCrouch
                || invFood != qFood || invBandage != qBandage || invParts != qParts
                || toastSeq != qToastSeq || !prompt.equals(qPrompt);
        if (changed) {
            qHealth = nh; qStamina = ns; qDet = nd; qFade = nf;
            qDead = dead; qCrouch = crouch;
            qFood = invFood; qBandage = invBandage; qParts = invParts;
            qToastSeq = toastSeq; qPrompt = prompt;
            uiVersion++;
        }
    }

    /** Incremented whenever any HUD-visible value (quantized) changes. */
    public int getUiVersion() {
        return uiVersion;
    }

    // ------------------------------------------------------------------ player getters

    public float getPlayerX() { return playerX; }
    public float getPlayerY() { return playerY; }
    public float getPlayerZ() { return playerZ; }
    /** Player yaw in radians; 0 faces +Z, positive turns toward +X. */
    public float getPlayerYaw() { return playerYaw; }
    /** Current planar speed in m/s. */
    public float getSpeed() { return speed; }
    /** Desired animation clip: loop clips (idle, walk, run, sprint, crouch_idle, crouch_walk) or one-shots. */
    public String getAnimClip() { return animClip; }
    /** True for loop clips, false for one-shots. */
    public boolean isAnimLoop() { return animLoop; }
    /** Monotonic counter incremented every time a one-shot clip starts (use for restart). */
    public int getAnimSeq() { return animSeq; }
    public float getCamYaw() { return camYaw; }
    public float getCamPitch() { return camPitch; }
    public boolean isCrouching() { return crouch; }
    public boolean isSprintHeld() { return sprintOut; }
    public boolean isSprinting() { return sprinting; }
    public boolean isExhausted() { return exhausted; }
    public float getHealth() { return health; }
    public float getStamina() { return stamina; }
    /** 0..100 (HUD scale). */
    public float getDetection() { return detection; }
    public boolean isDead() { return dead; }
    /** Black fade overlay alpha 0..1 (death + respawn). */
    public float getFadeAlpha() { return fadeAlpha; }

    // ------------------------------------------------------------------ inventory / ui

    public int getInvFood() { return invFood; }
    public int getInvBandage() { return invBandage; }
    public int getInvParts() { return invParts; }
    public String getPrompt() { return prompt; }
    public String getToast() { return toast; }
    public int getToastSeq() { return toastSeq; }

    // ------------------------------------------------------------------ enemies / loot (GL thread or tests)

    public int getEnemyCount() { return logic == null ? 0 : logic.getEnemyCount(); }
    public float getEnemyX(int i) { return logic.getEnemy(i).x; }
    public float getEnemyZ(int i) { return logic.getEnemy(i).z; }
    public float getEnemyYaw(int i) { return logic.getEnemy(i).yaw; }
    public String getEnemyClip(int i) { return logic.getEnemy(i).clip; }
    public boolean isEnemyClipLoop(int i) { return logic.getEnemy(i).clipLoop; }
    public int getEnemyAnimSeq(int i) { return logic.getEnemy(i).clipSeq; }
    /** 0 PATROL, 1 INVESTIGATE, 2 CHASE, 3 SEARCH. */
    public int getEnemyState(int i) { return logic.getEnemy(i).state; }
    public float getEnemyAwareness(int i) { return logic.getEnemy(i).awareness; }

    public int getLootCount() { return logic == null ? 0 : logic.getLootCount(); }
    public boolean isLootCollected(int i) { return logic.isLootCollected(i); }
    public float getLootX(int i) { return logic.getLoot().get(i).data.x; }
    public float getLootZ(int i) { return logic.getLoot().get(i).data.z; }
    public String getLootType(int i) { return logic.getLoot().get(i).data.type; }

    // ------------------------------------------------------------------ debug hooks (tests)

    /** Debug hook (0..100). Gameplay owns the real values. */
    public synchronized void setHealth(float v) {
        if (logic == null) return;
        logic.debugSetHealth(v);
        syncCache();
    }

    /** Debug hook (0..100). Gameplay owns the real values. */
    public synchronized void setStamina(float v) {
        if (logic == null) return;
        logic.debugSetStamina(v);
        syncCache();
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
