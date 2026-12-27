package com.forrun.game.render;

import android.content.Context;
import android.content.res.AssetManager;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.util.Log;

import com.forrun.game.GameSession;
import com.forrun.game.logic.GameLogic;
import com.forrun.game.render.anim.CharacterAnimator;
import com.forrun.game.render.glb.CharacterAsset;
import com.forrun.game.render.glb.GlbParser;
import com.forrun.game.render.map.MapData;
import com.forrun.game.render.math.Mat4;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * GLSurfaceView.Renderer for For Run:
 * sun shadow depth pass (map + characters) -> procedural sky dome -> static map (1 VBO,
 * lit + shadowed) -> loot boxes (dynamic VBO) -> skinned enemies + player.
 * Locomotion loop playback is speed-scaled so foot cadence follows real movement.
 *
 * Assets are loaded from AssetManager ("character.glb", "map.json"); when missing or
 * unparsable a procedural fallback character / placeholder map is used instead, so the
 * scene always renders. All parsing happens on the GL thread in onSurfaceCreated;
 * GL resources are rebuilt there after EGL context loss.
 *
 * Animation follows GameSession: loop clips switch by name, one-shots restart when
 * {@code getAnimSeq()} / {@code getEnemyAnimSeq(i)} changes.
 */
public final class SceneRenderer implements GLSurfaceView.Renderer {
    private static final String TAG = "ForRunGL";
    private static final float ONE_SHOT_FADE = 0.08f;

    public interface FrameListener {
        /** Called on the GL thread about twice per second and whenever HUD-visible state changes. */
        void onFrame(float fps);
    }

    /** One character instance: an animator plus the clip/sequence bookkeeping for restarts. */
    private static final class AnimSlot {
        final CharacterAnimator animator;
        String clip = "";
        int seq = 0;
        boolean loop = true;
        boolean primed = false;
        float rate = 1f;
        float prevX, prevZ;
        boolean hasPrevPos = false;

        AnimSlot(CharacterAnimator a) {
            animator = a;
        }

        /**
         * Advances the animator, scaling locomotion playback by actual planar speed so
         * foot cadence matches ground movement (less foot sliding) and eases rate changes.
         */
        void advance(float dt, float speed) {
            float target = rateFor(clip, loop, speed);
            float k = 1f - (float) Math.exp(-10f * dt);
            rate += (target - rate) * k;
            animator.update(dt * rate);
        }

        void sync(String wantClip, boolean wantLoop, int wantSeq, float restartFade) {
            if (wantClip == null || wantClip.isEmpty()) wantClip = "idle";
            if (!primed) {
                if (animator.play(wantClip, wantLoop, 0f, true)) {
                    clip = wantClip;
                } else if (animator.play("idle", true, 0f, true)) {
                    clip = "idle";
                }
                loop = wantLoop;
                seq = wantSeq;
                primed = true;
                return;
            }
            boolean restart = wantSeq != seq;
            if (restart || !wantClip.equals(clip) || wantLoop != loop) {
                if (animator.play(wantClip, wantLoop,
                        restart ? restartFade : CharacterAnimator.DEFAULT_FADE, restart)) {
                    clip = wantClip;
                    loop = wantLoop;
                    seq = wantSeq;
                }
            }
        }
    }

    private final Context context;
    private final GameSession session;
    private FrameListener frameListener;

    // CPU-side assets (kept across EGL context recreation)
    private MapData mapData;
    private String mapSource = "";
    private CharacterAsset characterAsset;
    private String charSource = "";

    // GL-side
    private MapRenderer mapRenderer;
    private CharacterRenderer charRenderer;
    private LootRenderer lootRenderer;
    private ShadowMap shadowMap;
    private SkyRenderer skyRenderer;
    private AnimSlot playerSlot;
    private AnimSlot[] enemySlots = new AnimSlot[0];
    private float[][] enemyTints = new float[0][];
    private float[][] enemyModels = new float[0][];
    private ThirdPersonCamera camera = new ThirdPersonCamera();

    private int surfaceWidth = 1, surfaceHeight = 1;
    private long lastFrameNanos = 0L;
    private long fpsWindowStart = 0L;
    private int fpsFrames = 0;
    private float fps = 0f;
    private boolean drawErrorLogged = false;
    private int lastUiVersion = -1;
    private float animTime = 0f;

    private final float[] modelMatrix = Mat4.identity();
    private final float[] playerTint = {1f, 1f, 1f, 1f};

    public SceneRenderer(Context context, GameSession session) {
        this.context = context.getApplicationContext();
        this.session = session;
    }

    public void setFrameListener(FrameListener l) {
        this.frameListener = l;
    }

    public String getCharacterSource() { return charSource; }
    public String getMapSource() { return mapSource; }
    public String getCurrentClip() { return playerSlot == null ? "" : playerSlot.animator.getCurrentClipName(); }
    public float getFps() { return fps; }
    public float[] getCameraPos() { return camera.pos; }

    // ------------------------------------------------------------ GL callbacks

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        Log.i(TAG, "onSurfaceCreated");
        GLES30.glClearColor(0.09f, 0.13f, 0.16f, 1f);
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthFunc(GLES30.GL_LEQUAL);
        GLES30.glFrontFace(GLES30.GL_CCW);
        GLES30.glCullFace(GLES30.GL_BACK);
        try {
            setupScene();
        } catch (RuntimeException e) {
            Log.e(TAG, "scene setup failed", e);
            throw e;
        }
        lastFrameNanos = 0L;
        fpsWindowStart = 0L;
        fpsFrames = 0;
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        surfaceWidth = Math.max(1, width);
        surfaceHeight = Math.max(1, height);
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight);
        camera.setViewport(surfaceWidth, surfaceHeight);
        if (mapRenderer != null) mapRenderer.setScreenSize(surfaceWidth, surfaceHeight);
        if (charRenderer != null) charRenderer.setScreenSize(surfaceWidth, surfaceHeight);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        long now = System.nanoTime();
        float dt;
        if (lastFrameNanos == 0L) {
            dt = 0.016f;
        } else {
            dt = (now - lastFrameNanos) / 1e9f;
        }
        lastFrameNanos = now;
        if (dt < 0f) dt = 0f;
        if (dt > 0.05f) dt = 0.05f;
        animTime += dt;
        if (animTime > 3600f) animTime -= 3600f;

        int uiVersionAtFrame = -1;
        boolean errored = false;
        try {
            session.update(dt);
            uiVersionAtFrame = session.getUiVersion();

            if (mapRenderer == null || charRenderer == null || playerSlot == null
                    || lootRenderer == null || mapData == null
                    || shadowMap == null || skyRenderer == null) {
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
            } else {
                drawScene(dt);
                drawErrorLogged = false;
            }
        } catch (RuntimeException e) {
            // Keep the GL loop alive instead of crashing the app; log once.
            if (!drawErrorLogged) {
                Log.e(TAG, "frame draw error", e);
                drawErrorLogged = true;
            }
        }

        // FPS measurement + UI notification: ~2 Hz, plus immediately when the HUD state changes
        fpsFrames++;
        boolean windowDue = false;
        if (fpsWindowStart == 0L) {
            fpsWindowStart = now;
        } else if (now - fpsWindowStart >= 500_000_000L) {
            windowDue = true;
        }
        boolean uiDue = uiVersionAtFrame >= 0 && uiVersionAtFrame != lastUiVersion;
        if (uiVersionAtFrame >= 0) lastUiVersion = uiVersionAtFrame;
        if (windowDue || uiDue) {
            if (windowDue) {
                fps = fpsFrames * 1_000_000_000f / Math.max(1L, now - fpsWindowStart);
                fpsFrames = 0;
                fpsWindowStart = now;
            }
            FrameListener l = frameListener;
            if (l != null) {
                try {
                    l.onFrame(fps);
                } catch (RuntimeException e) {
                    Log.w(TAG, "frame listener failed", e);
                }
            }
        }
    }

    private void drawScene(float dt) {
        float px = session.getPlayerX();
        float py = session.getPlayerY();
        float pz = session.getPlayerZ();
        float pyaw = session.getPlayerYaw();

        // --- player animation (loop clip changes by name, one-shots by sequence)
        playerSlot.sync(session.getAnimClip(), session.isAnimLoop(), session.getAnimSeq(), ONE_SHOT_FADE);
        playerSlot.advance(dt, session.getSpeed());
        playerSlot.animator.computeBones();
        Mat4.composeTranslationYaw(modelMatrix, px, py, pz, pyaw);

        camera.update(px, py, pz, session.getCamYaw(), session.getCamPitch(), dt, mapData.colliders);

        // --- enemies: animation state + transforms computed once, reused by both passes
        int enemyCount = Math.min(enemySlots.length, session.getEnemyCount());
        for (int i = 0; i < enemyCount; i++) {
            AnimSlot slot = enemySlots[i];
            float ex = session.getEnemyX(i), ez = session.getEnemyZ(i);
            float enemySpeed = 0f;
            if (slot.hasPrevPos && dt > 1e-4f) {
                float mx = ex - slot.prevX, mz = ez - slot.prevZ;
                float moved = (float) Math.sqrt(mx * mx + mz * mz);
                if (moved < 1.5f) enemySpeed = moved / dt; // ignore respawn/teleport jumps
            }
            slot.prevX = ex;
            slot.prevZ = ez;
            slot.hasPrevPos = true;
            slot.sync(session.getEnemyClip(i), session.isEnemyClipLoop(i), session.getEnemyAnimSeq(i), ONE_SHOT_FADE);
            slot.advance(dt, enemySpeed);
            slot.animator.computeBones();
            Mat4.composeTranslationYaw(enemyModels[i], ex, 0f, ez, session.getEnemyYaw(i));
        }

        final float[] lightVP = shadowMap.getLightViewProj();
        final int shadowTex = shadowMap.getTexture();
        final boolean shadows = shadowMap.isAvailable();

        // --- sun shadow depth pass (depth-only programs, no culling)
        if (shadows) {
            shadowMap.begin();
            mapRenderer.drawShadow(lightVP);
            for (int i = 0; i < enemyCount; i++) {
                charRenderer.drawShadow(lightVP, enemyModels[i], enemySlots[i].animator);
            }
            charRenderer.drawShadow(lightVP, modelMatrix, playerSlot.animator);
            shadowMap.end(surfaceWidth, surfaceHeight);
        }

        // --- sky dome first (fills the screen), then clear depth for the world
        GLES30.glClearColor(mapData.sky[0], mapData.sky[1], mapData.sky[2], 1f);
        GLES30.glDepthMask(true);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
        GLES30.glDisable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthMask(false);
        GLES30.glDisable(GLES30.GL_BLEND);
        GLES30.glDisable(GLES30.GL_CULL_FACE);
        skyRenderer.draw(camera.viewProj, camera.pos, mapData);
        GLES30.glDepthMask(true);
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthFunc(GLES30.GL_LEQUAL);
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT);

        // static map (back-face culled, single draw call, lit + shadowed)
        GLES30.glEnable(GLES30.GL_CULL_FACE);
        GLES30.glCullFace(GLES30.GL_BACK);
        GLES30.glFrontFace(GLES30.GL_CCW);
        mapRenderer.draw(camera.viewProj, camera.pos, mapData, lightVP, shadowTex);

        // loot boxes + characters: double sided for robustness with arbitrary winding
        GLES30.glDisable(GLES30.GL_CULL_FACE);
        lootRenderer.draw(camera.viewProj, camera.pos, mapData, session, animTime, lightVP, shadowTex);

        // --- enemies
        for (int i = 0; i < enemyCount; i++) {
            AnimSlot slot = enemySlots[i];
            int state = session.getEnemyState(i);
            float[] tint = enemyTint(state, enemyTints[i]);
            charRenderer.draw(enemyModels[i], slot.animator, camera.viewProj, camera.pos, mapData,
                    tint, lightVP, shadowTex);
        }

        // --- player
        charRenderer.draw(modelMatrix, playerSlot.animator, camera.viewProj, camera.pos, mapData,
                playerTint, lightVP, shadowTex);
        GLES30.glEnable(GLES30.GL_CULL_FACE);
    }

    /**
     * Playback multiplier for a loop clip at the given planar speed (m/s). One-shots and
     * idle always run at 1.0; locomotion loop cadence follows speed within sane clamps.
     */
    static float rateFor(String clip, boolean loop, float speed) {
        if (!loop || clip == null || speed < 0.25f) return 1f;
        float base;
        if ("walk".equals(clip)) base = 1.9f;
        else if ("run".equals(clip)) base = 4.4f;
        else if ("sprint".equals(clip)) base = 6.5f;
        else if ("crouch_walk".equals(clip)) base = 1.3f;
        else return 1f;
        float r = speed / base;
        if (r < 0.5f) r = 0.5f;
        if (r > 1.5f) r = 1.5f;
        return r;
    }

    /** Subtle per-state tint for enemies: calm grey, warm while investigating, reddish in a chase. */
    private static float[] enemyTint(int state, float[] out) {
        if (state == GameLogic.ST_CHASE) {
            out[0] = 0.90f; out[1] = 0.50f; out[2] = 0.42f;
        } else if (state == GameLogic.ST_INVESTIGATE) {
            out[0] = 0.74f; out[1] = 0.60f; out[2] = 0.52f;
        } else if (state == GameLogic.ST_SEARCH) {
            out[0] = 0.68f; out[1] = 0.56f; out[2] = 0.56f;
        } else {
            out[0] = 0.62f; out[1] = 0.58f; out[2] = 0.60f;
        }
        out[3] = 1f;
        return out;
    }

    // ------------------------------------------------------------ scene setup

    private void setupScene() {
        // --- map (CPU parse once)
        if (mapData == null) {
            MapData loaded = null;
            AssetManager am = context.getAssets();
            try (InputStream in = am.open("map.json")) {
                byte[] bytes = readAll(in);
                loaded = MapData.parse(new String(bytes, StandardCharsets.UTF_8));
                mapSource = "map.json";
            } catch (IOException e) {
                Log.i(TAG, "no map.json in assets -> placeholder map");
            } catch (RuntimeException e) {
                Log.w(TAG, "map.json parse failed -> placeholder map", e);
                loaded = null;
            }
            if (loaded == null) {
                loaded = MapData.placeholder();
                mapSource = "placeholder";
            }
            mapData = loaded;
        }
        session.initIfNeeded(mapData);

        // --- character (CPU parse once)
        if (characterAsset == null) {
            characterAsset = tryLoadCharacter();
            if (characterAsset == null) {
                characterAsset = FallbackCharacter.build();
                charSource = "fallback";
            }
        }

        // --- GL resources (always rebuilt here: this runs after EGL context creation)
        if (mapRenderer == null) mapRenderer = new MapRenderer();
        mapRenderer.init(mapData);

        if (charRenderer == null) charRenderer = new CharacterRenderer();
        try {
            charRenderer.init(characterAsset);
        } catch (RuntimeException e) {
            if (!"fallback".equals(charSource)) {
                Log.w(TAG, "character GL init failed; switching to fallback character", e);
                characterAsset = FallbackCharacter.build();
                charSource = "fallback";
                charRenderer = new CharacterRenderer();
                charRenderer.init(characterAsset);
            } else {
                throw e;
            }
        }

        // Animators are built after fallback handling so every instance uses the final asset.
        playerSlot = new AnimSlot(new CharacterAnimator(characterAsset));
        int enemyCount = mapData.enemies.size();
        enemySlots = new AnimSlot[enemyCount];
        enemyTints = new float[enemyCount][];
        enemyModels = new float[enemyCount][];
        for (int i = 0; i < enemyCount; i++) {
            enemySlots[i] = new AnimSlot(new CharacterAnimator(characterAsset));
            enemyTints[i] = new float[4];
            enemyModels[i] = Mat4.identity();
        }

        if (lootRenderer == null) lootRenderer = new LootRenderer();
        lootRenderer.init(mapData);

        if (shadowMap == null) shadowMap = new ShadowMap();
        shadowMap.init(mapData);

        if (skyRenderer == null) skyRenderer = new SkyRenderer();
        skyRenderer.init();

        camera = new ThirdPersonCamera();
        camera.setViewport(surfaceWidth, surfaceHeight);

        Log.i(TAG, "scene ready: character=" + charSource + " map=" + mapSource
                + " mapVerts=" + mapRenderer.getVertexCount()
                + " charPrims=" + charRenderer.getPrimitiveCount()
                + " charTris=" + charRenderer.getTriangleCount()
                + " enemies=" + enemyCount
                + " lootCap=" + lootRenderer.getMaxItems()
                + " shadows=" + (shadowMap.isAvailable() ? ShadowMap.SIZE + "px" : "off"));
    }

    private CharacterAsset tryLoadCharacter() {
        AssetManager am = context.getAssets();
        try (InputStream in = am.open("character.glb")) {
            byte[] bytes = readAll(in);
            CharacterAsset a = GlbParser.parse(bytes);
            charSource = "character.glb(prims=" + a.primitives.length + ",clips=" + a.clips.length
                    + ",nodes=" + a.nodes.length + ",skins=" + a.skins.length + ")";
            Log.i(TAG, "loaded character.glb: " + charSource);
            return a;
        } catch (IOException e) {
            Log.i(TAG, "no character.glb in assets -> fallback character");
        } catch (RuntimeException e) {
            Log.w(TAG, "character.glb parse failed -> fallback character", e);
        }
        return null;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }
}
