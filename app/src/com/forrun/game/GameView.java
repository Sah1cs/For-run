package com.forrun.game;

import android.content.Context;
import android.opengl.GLSurfaceView;

import com.forrun.game.render.SceneRenderer;

/**
 * GLSurfaceView with an OpenGL ES 3.0 context hosting {@link SceneRenderer}.
 * Touch handling is NOT done here: {@link HudView} overlays this view and feeds GameSession.
 */
public class GameView extends GLSurfaceView {
    private final SceneRenderer scene;

    public GameView(Context context, final GameSession session, final HudView hud) {
        super(context);
        setEGLContextClientVersion(3);
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        setPreserveEGLContextOnPause(true);
        setKeepScreenOn(true);
        scene = new SceneRenderer(context, session);
        scene.setFrameListener(new SceneRenderer.FrameListener() {
            @Override
            public void onFrame(float fps) {
                hud.updateFromSession(session, fps);
            }
        });
        setRenderer(scene);
        setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
    }

    public SceneRenderer getScene() {
        return scene;
    }
}
