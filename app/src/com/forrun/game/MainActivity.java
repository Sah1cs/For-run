package com.forrun.game;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Single activity of For Run: fullscreen immersive landscape, GLSurfaceView (3D debug scene)
 * with the Canvas HudView layered above it. Wires HUD touch callbacks to GameSession.
 */
public class MainActivity extends Activity {
    private GameSession session;
    private HudView hud;
    private GameView gameView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        session = new GameSession();

        hud = new HudView(this);
        hud.setListener(new HudListener());

        gameView = new GameView(this, session, hud);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(gameView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(hud, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        hud.setCrouchOn(session.isCrouching());
        goImmersive();
    }

    private final class HudListener implements HudView.Listener {
        @Override
        public void onMove(float mx, float mz) {
            session.setMove(mx, mz);
        }

        @Override
        public void onLook(float dxPx, float dyPx) {
            session.addLook(dxPx, dyPx);
        }

        @Override
        public void onCrouchToggle() {
            session.toggleCrouch();
            hud.setCrouchOn(session.isCrouching());
        }

        @Override
        public void onSprint(boolean held) {
            session.setSprint(held);
        }

        @Override
        public void onAction() {
            session.queueAction();
        }

        @Override
        public void onShove() {
            session.queueShove();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        gameView.onResume();
        goImmersive();
    }

    @Override
    protected void onPause() {
        gameView.onPause();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goImmersive();
    }

    @SuppressWarnings("deprecation")
    private void goImmersive() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setAttributes(lp);
            } catch (RuntimeException ignored) {
                // not critical
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = w.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }
}
