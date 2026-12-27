package com.forrun.game.logic;

/**
 * Gameplay tuning constants for For Run (metres, seconds, degrees where noted).
 * Pure Java, no android imports.
 */
public final class GameConfig {
    private GameConfig() {}

    // ---- player kinematics
    public static final float PLAYER_RADIUS = 0.35f;
    public static final float EYE_HEIGHT = 1.55f;
    public static final float CROUCH_EYE_HEIGHT = 0.95f;
    public static final float WALK_SPEED = 1.9f;
    public static final float RUN_SPEED = 4.4f;
    public static final float SPRINT_SPEED = 6.5f;
    public static final float CROUCH_SPEED = 1.3f;
    public static final float ACCEL = 24f;
    public static final float DECEL = 30f;
    public static final float JOY_DEADZONE = 0.12f;
    public static final float JOY_RUN_THRESHOLD = 0.55f;

    // ---- camera
    public static final float LOOK_YAW_PER_PX = 0.0042f;
    public static final float LOOK_PITCH_PER_PX = 0.0036f;
    public static final float MIN_PITCH = -0.95f;
    public static final float MAX_PITCH = 0.25f;
    public static final float DEFAULT_PITCH = -0.24f;

    // ---- stamina
    public static final float STAMINA_SPRINT_DRAIN = 16f;
    public static final float STAMINA_REGEN = 10f;
    public static final float STAMINA_REGEN_CROUCH = 16f;
    /** Below this value sprint speed is scaled down; sprint is blocked until STAMINA_RECOVER. */
    public static final float STAMINA_LOW = 25f;
    /** After hitting zero stamina sprint stays locked until stamina reaches this value. */
    public static final float STAMINA_RECOVER = 20f;

    // ---- health / combat
    public static final float MAX_HEALTH = 100f;
    public static final float ENEMY_ATTACK_DAMAGE = 18f;
    public static final float ENEMY_ATTACK_RANGE = 2.0f;
    public static final float ENEMY_ATTACK_COOLDOWN = 1.35f;
    public static final float ENEMY_ATTACK_ANIM_TIME = 0.45f;
    public static final float HURT_TIME = 0.5f;
    public static final float SHOVE_RANGE = 1.9f;
    public static final float SHOVE_CONE_DOT = 0.40f;
    public static final float SHOVE_PUSH = 1.5f;
    public static final float SHOVE_LOCK = 0.6f;
    public static final float SHOVE_COOLDOWN = 1.0f;
    public static final float ENEMY_STAGGER_TIME = 1.1f;
    public static final float BANDAGE_HEAL = 35f;
    public static final float FOOD_HEAL = 15f;
    /** Bandages are preferred over food when health is at or below this value. */
    public static final float BANDAGE_PRIORITY_HEALTH = 60f;

    // ---- vault
    public static final float VAULT_DURATION = 0.9f;
    /** Max horizontal gap (m) between the player circle and the vaultable box face. */
    public static final float VAULT_REACH = 0.95f;
    /** Min cos(angle) between player facing and box face normal. */
    public static final float VAULT_FACING_DOT = 0.50f;
    public static final float VAULT_LAND_MARGIN = PLAYER_RADIUS + 0.10f;
    public static final float VAULT_MIN_HEIGHT = 0.65f;
    public static final float VAULT_MAX_HEIGHT = 1.15f;
    /** Peak foot lift provided by the vault clip itself (metres). */
    public static final float VAULT_ANIM_LIFT = 1.05f;
    public static final float VAULT_NOISE_RADIUS = 8f;

    // ---- pickup / inventory
    public static final float PICKUP_DURATION = 0.9f;
    public static final float PICKUP_RANGE = 1.25f;
    public static final float PICKUP_NOISE_RADIUS = 2.5f;

    // ---- stealth / enemy AI
    public static final float ENEMY_RADIUS = 0.40f;
    public static final float ENEMY_EYE_HEIGHT = 1.60f;
    public static final float VISION_RANGE = 15f;
    /** Total vision cone angle (degrees). */
    public static final float VISION_CONE_DEG = 100f;
    public static final float CROUCH_VISIBILITY_FACTOR = 0.5f;
    public static final float CROUCH_DETECT_RATE = 0.55f;
    /** Visibility below this raises awareness at full speed. */
    public static final float GLIMPSE_THRESHOLD = 0.35f;
    public static final float PATROL_SPEED = 1.9f;
    public static final float INVESTIGATE_SPEED = 2.2f;
    public static final float SEARCH_SPEED = 2.4f;
    public static final float CHASE_SPEED = 4.3f;
    public static final float AWARENESS_DECAY = 0.30f;
    public static final float AWARENESS_DECAY_IN_ALERT = 0.25f;
    public static final float INVESTIGATE_HOLD = 2.5f;
    public static final float CHASE_LOSE_TIME = 2.5f;
    public static final float SEARCH_DURATION = 6.0f;
    public static final float ENEMY_ARRIVE_DIST = 0.28f;
    public static final float ENEMY_SEPARATION = 0.75f;
    public static final float ENEMY_PATH_REFRESH = 0.6f;
    public static final float ENEMY_PATH_GOAL_TOLERANCE = 0.9f;

    // ---- noise radii
    public static final float NOISE_SPRINT = 10f;
    public static final float NOISE_SPRINT_INTERVAL = 0.45f;
    public static final float NOISE_RUN = 6f;
    public static final float NOISE_RUN_INTERVAL = 0.70f;
    public static final float NOISE_WALK = 3f;
    public static final float NOISE_WALK_INTERVAL = 1.10f;
    public static final float NOISE_CROUCH_WALK = 1.5f;
    public static final float NOISE_CROUCH_WALK_INTERVAL = 1.60f;
    public static final float NOISE_SHOVE = 10f;
    public static final float NOISE_VAULT = VAULT_NOISE_RADIUS;
    public static final float NOISE_HEARD_AWARENESS = 0.30f;
    /** Crouching halves the noise radius of footsteps. */
    public static final float NOISE_CROUCH_FACTOR = 0.5f;

    // ---- respawn
    public static final float DEATH_FADE_TIME = 1.0f;
    public static final float RESPAWN_TIME = 1.8f;
    public static final float RESPAWN_FADE_OUT = 0.6f;
}
