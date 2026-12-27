package com.forrun.game;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * Canvas HUD overlay (drawn above the GLSurfaceView):
 *  - left zone: dynamic multi-touch virtual joystick (base anchors where the finger lands)
 *  - right zone: drag to orbit the camera (look) + 4 action buttons:
 *      БЕГ (hold), ПРИСЕД (toggle), ДЕЙСТВИЕ (tap), ТОЛЧОК (tap)
 *  - debug bars for Здоровье / Выносливость / Обнаружение, FPS, inventory, toast, prompt.
 *
 * All touch handling for the game lives here (not in GLSurfaceView). Events are forwarded
 * through {@link Listener} to GameSession via MainActivity.
 * Joystick and look can be used simultaneously by different fingers, and a third finger can
 * hold a button.
 */
public class HudView extends View {
    public interface Listener {
        /** Joystick vector: mx right (+1), mz forward (+1), both in [-1, 1]. */
        void onMove(float mx, float mz);

        /** Look drag delta in pixels (dx right, dy down). */
        void onLook(float dxPx, float dyPx);

        void onCrouchToggle();

        void onSprint(boolean held);

        void onAction();

        void onShove();
    }

    private static final int BTN_NONE = -1;
    private static final int BTN_SPRINT = 0;
    private static final int BTN_CROUCH = 1;
    private static final int BTN_ACTION = 2;
    private static final int BTN_SHOVE = 3;
    private static final int BTN_COUNT = 4;

    private final float dp;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private Listener listener;
    private int viewW, viewH;

    // button layout (pixels, computed in onSizeChanged)
    private final float[] btnX = new float[BTN_COUNT];
    private final float[] btnY = new float[BTN_COUNT];
    private final float[] btnR = new float[BTN_COUNT];
    private final String[] btnLabel = {"БЕГ", "ПРИСЕД", "ДЕЙСТВИЕ", "ТОЛЧОК"};

    // touch tracking
    private int joyPointer = -1;
    private boolean joyActive = false;
    private float joyBaseX = 0f, joyBaseY = 0f, joyKnobX = 0f, joyKnobY = 0f;
    private float joyRadius = 56f;
    private int lookPointer = -1;
    private float lookLastX = 0f, lookLastY = 0f;
    private final int[] btnPointer = new int[BTN_COUNT];

    // visual state / HUD data
    private volatile boolean crouchOn = false;
    private volatile boolean sprintHeld = false;
    private volatile boolean sprinting = false;
    private volatile float health = 1f;
    private volatile float stamina = 1f;
    private volatile float detection = 0f;
    private volatile float fps = 0f;
    private volatile boolean inventorySet = false;
    private volatile int invFood = 0, invBandage = 0, invParts = 0;
    private volatile String prompt = null;
    private volatile String toastText = null;
    private volatile long toastUntil = 0L;
    private volatile boolean dead = false;
    private volatile float fadeAlpha = 0f;
    private int lastToastSeq = -1;
    private long actionFlashUntil = 0L;
    private long shoveFlashUntil = 0L;

    public HudView(Context context) {
        super(context);
        dp = context.getResources().getDisplayMetrics().density;
        for (int i = 0; i < BTN_COUNT; i++) btnPointer[i] = -1;
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2f * dp);
        setFocusable(false);
        setKeepScreenOn(true);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    // ------------------------------------------------------------ public state API

    public void setHealth(float fraction01) { health = clamp01(fraction01); postInvalidateOnAnimation(); }
    public void setStamina(float fraction01) { stamina = clamp01(fraction01); postInvalidateOnAnimation(); }
    public void setDetection(float fraction01) { detection = clamp01(fraction01); postInvalidateOnAnimation(); }
    public void setFps(float fps) { this.fps = fps; postInvalidateOnAnimation(); }
    public void setCrouchOn(boolean on) { crouchOn = on; postInvalidateOnAnimation(); }
    public boolean isCrouchOn() { return crouchOn; }
    public boolean isSprintHeld() { return sprintHeld; }
    public boolean isJoystickActive() { return joyActive; }

    /** Inventory counters shown top-right (pass -1 to hide the line again). */
    public void setInventory(int food, int bandage, int parts) {
        invFood = food;
        invBandage = bandage;
        invParts = parts;
        inventorySet = food >= 0 || bandage >= 0 || parts >= 0;
        postInvalidateOnAnimation();
    }

    /** Short context hint above the action buttons (e.g. "ДЕЙСТВИЕ: подобрать"); null hides it. */
    public void setPrompt(String text) {
        prompt = text;
        postInvalidateOnAnimation();
    }

    /** Centered toast message at the top of the screen. */
    public void showToast(String message, long durationMs) {
        toastText = message;
        toastUntil = SystemClock.uptimeMillis() + Math.max(0L, durationMs);
        postInvalidateOnAnimation();
    }

    /**
     * Pulls HUD values + button states from the session; called from the GL thread
     * (~2 Hz, and immediately whenever the session reports a UI version change).
     */
    public void updateFromSession(GameSession s, float fpsValue) {
        if (s == null) return;
        fps = fpsValue;
        health = clamp01(s.getHealth() / 100f);
        stamina = clamp01(s.getStamina() / 100f);
        detection = clamp01(s.getDetection() / 100f);
        crouchOn = s.isCrouching();
        sprintHeld = s.isSprintHeld();
        sprinting = s.isSprinting();
        invFood = s.getInvFood();
        invBandage = s.getInvBandage();
        invParts = s.getInvParts();
        inventorySet = true;
        String p = s.getPrompt();
        prompt = (p == null || p.isEmpty()) ? null : p;
        dead = s.isDead();
        fadeAlpha = clamp01(s.getFadeAlpha());
        int tseq = s.getToastSeq();
        if (tseq != lastToastSeq) {
            lastToastSeq = tseq;
            String t = s.getToast();
            if (t != null && !t.isEmpty()) {
                toastText = t;
                toastUntil = SystemClock.uptimeMillis() + 2300L;
            }
        }
        postInvalidateOnAnimation();
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    // ------------------------------------------------------------ layout

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        viewW = w;
        viewH = h;
        joyRadius = 56f * dp;
        // bottom-right button cluster (landscape)
        btnR[BTN_SPRINT] = 42f * dp;
        btnX[BTN_SPRINT] = w - 64f * dp;
        btnY[BTN_SPRINT] = h - 66f * dp;
        btnR[BTN_CROUCH] = 32f * dp;
        btnX[BTN_CROUCH] = w - 154f * dp;
        btnY[BTN_CROUCH] = h - 46f * dp;
        btnR[BTN_ACTION] = 35f * dp;
        btnX[BTN_ACTION] = w - 156f * dp;
        btnY[BTN_ACTION] = h - 126f * dp;
        btnR[BTN_SHOVE] = 32f * dp;
        btnX[BTN_SHOVE] = w - 238f * dp;
        btnY[BTN_SHOVE] = h - 60f * dp;
        if (!joyActive) {
            joyBaseX = 110f * dp;
            joyBaseY = h - 100f * dp;
        }
    }

    // ------------------------------------------------------------ touches

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int idx = ev.getActionIndex();
                handleDown(ev.getPointerId(idx), ev.getX(idx), ev.getY(idx));
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                int count = ev.getPointerCount();
                for (int i = 0; i < count; i++) {
                    int pid = ev.getPointerId(i);
                    float x = ev.getX(i), y = ev.getY(i);
                    if (pid == joyPointer) {
                        handleJoyMove(x, y);
                    } else if (pid == lookPointer) {
                        float dx = x - lookLastX, dy = y - lookLastY;
                        lookLastX = x;
                        lookLastY = y;
                        if ((dx != 0f || dy != 0f) && listener != null) listener.onLook(dx, dy);
                    }
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int idx = ev.getActionIndex();
                handleUp(ev.getPointerId(idx));
                break;
            }
            case MotionEvent.ACTION_CANCEL: {
                int count = ev.getPointerCount();
                for (int i = 0; i < count; i++) handleUp(ev.getPointerId(i));
                // belt and braces: drop every tracked pointer
                if (joyPointer != -1) handleUp(joyPointer);
                if (lookPointer != -1) handleUp(lookPointer);
                break;
            }
            default:
                break;
        }
        invalidate();
        return true;
    }

    private void handleDown(int pid, float x, float y) {
        int b = hitButton(x, y);
        long now = SystemClock.uptimeMillis();
        if (b != BTN_NONE) {
            btnPointer[b] = pid;
            if (b == BTN_CROUCH) {
                crouchOn = !crouchOn;
                if (listener != null) listener.onCrouchToggle();
            } else if (b == BTN_SPRINT) {
                sprintHeld = true;
                if (listener != null) listener.onSprint(true);
            } else if (b == BTN_ACTION) {
                actionFlashUntil = now + 160L;
                if (listener != null) listener.onAction();
            } else if (b == BTN_SHOVE) {
                shoveFlashUntil = now + 160L;
                if (listener != null) listener.onShove();
            }
            return;
        }
        float leftZone = viewW * 0.42f;
        if (x < leftZone) {
            if (joyPointer == -1) {
                joyPointer = pid;
                joyActive = true;
                float r = joyRadius;
                float minX = r + 6f * dp;
                float maxX = Math.max(minX, leftZone - r);
                clampJoystickAnchor(x, y, minX, maxX, r);
                joyKnobX = 0f;
                joyKnobY = 0f;
                handleJoyMove(x, y);
            }
        } else if (lookPointer == -1) {
            lookPointer = pid;
            lookLastX = x;
            lookLastY = y;
        }
    }

    private void clampJoystickAnchor(float x, float y, float minX, float maxX, float r) {
        joyBaseX = clamp(x, minX, maxX);
        joyBaseY = clamp(y, r + 6f * dp, Math.max(r + 6f * dp, viewH - r - 6f * dp));
    }

    private void handleJoyMove(float x, float y) {
        float dx = x - joyBaseX, dy = y - joyBaseY;
        float r = joyRadius;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len > r) {
            dx = dx / len * r;
            dy = dy / len * r;
            len = r;
        }
        joyKnobX = dx;
        joyKnobY = dy;
        float nx = dx / r;
        float ny = dy / r;
        float mag = (float) Math.sqrt(nx * nx + ny * ny);
        if (mag < 0.10f) {
            nx = 0f;
            ny = 0f;
        }
        // screen up = forward
        if (listener != null) listener.onMove(nx, -ny);
    }

    private void handleUp(int pid) {
        if (pid == joyPointer) {
            joyPointer = -1;
            joyActive = false;
            joyKnobX = 0f;
            joyKnobY = 0f;
            joyBaseX = 110f * dp;
            joyBaseY = viewH - 100f * dp;
            if (listener != null) listener.onMove(0f, 0f);
        } else if (pid == lookPointer) {
            lookPointer = -1;
        }
        for (int b = 0; b < BTN_COUNT; b++) {
            if (btnPointer[b] == pid) {
                btnPointer[b] = -1;
                if (b == BTN_SPRINT) {
                    sprintHeld = false;
                    if (listener != null) listener.onSprint(false);
                }
            }
        }
    }

    private int hitButton(float x, float y) {
        int best = BTN_NONE;
        float bestD = Float.MAX_VALUE;
        for (int b = 0; b < BTN_COUNT; b++) {
            float dx = x - btnX[b], dy = y - btnY[b];
            float d = dx * dx + dy * dy;
            float rr = btnR[b] + 6f * dp;
            if (d <= rr * rr && d < bestD) {
                best = b;
                bestD = d;
            }
        }
        return best;
    }

    // ------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        long now = SystemClock.uptimeMillis();
        drawJoystick(c);
        drawButtons(c, now);
        drawBars(c);
        drawTopRight(c);
        drawPrompt(c);
        drawToast(c, now);
        drawFade(c);
    }

    private void drawJoystick(Canvas c) {
        float bx = joyActive ? joyBaseX : 110f * dp;
        float by = joyActive ? joyBaseY : viewH - 100f * dp;
        float r = joyRadius;
        fill.setColor(joyActive ? 0x55222C36 : 0x30101820);
        c.drawCircle(bx, by, r, fill);
        stroke.setColor(joyActive ? 0xB0D8E0E8 : 0x50D0D8E0);
        c.drawCircle(bx, by, r, stroke);
        float kx = bx + (joyActive ? joyKnobX : 0f);
        float ky = by + (joyActive ? joyKnobY : 0f);
        fill.setColor(joyActive ? 0xD8E8EEF4 : 0x66D0D8E0);
        c.drawCircle(kx, ky, r * 0.42f, fill);
        stroke.setColor(0x99202830);
        c.drawCircle(kx, ky, r * 0.42f, stroke);
    }

    private void drawButtons(Canvas c, long now) {
        for (int b = 0; b < BTN_COUNT; b++) {
            boolean active;
            switch (b) {
                case BTN_SPRINT: active = sprintHeld; break;
                case BTN_CROUCH: active = crouchOn; break;
                case BTN_ACTION: active = now < actionFlashUntil; break;
                case BTN_SHOVE: active = now < shoveFlashUntil; break;
                default: active = false;
            }
            fill.setColor(active ? 0xD8F0A040 : 0x66161E26);
            c.drawCircle(btnX[b], btnY[b], btnR[b], fill);
            stroke.setColor(active ? 0xFFFFD8A0 : 0x99C8D2DC);
            c.drawCircle(btnX[b], btnY[b], btnR[b], stroke);
            float maxTextW = btnR[b] * 1.55f;
            float size = (b == BTN_SPRINT) ? 15f * dp : 12.5f * dp;
            drawCentered(c, btnLabel[b], btnX[b], btnY[b], maxTextW, size,
                    active ? 0xFF1A1410 : 0xFFF0F4F8, true);
        }
    }

    private void drawBars(Canvas c) {
        float x = 14f * dp, y = 12f * dp;
        float barW = 128f * dp, rowH = 21f * dp;
        drawBar(c, "Здоровье", health, x, y, barW, 0xFFE05A4F);
        drawBar(c, "Выносливость", stamina, x, y + rowH, barW, 0xFF9CCC65);
        drawBar(c, "Обнаружение", detection, x, y + 2f * rowH, barW, 0xFFF5B02E);
    }

    private void drawBar(Canvas c, String label, float frac, float x, float y, float barW, int color) {
        float labelSize = 11f * dp;
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(labelSize);
        float baseline = y + 12f * dp;
        textPaint.setColor(0xAA000000);
        c.drawText(label, x + 1f * dp, baseline + 1f * dp, textPaint);
        textPaint.setColor(0xFFE8EDF2);
        c.drawText(label, x, baseline, textPaint);

        float bx = x + 104f * dp, by = y + 2f * dp, bh = 11f * dp;
        rect.set(bx, by, bx + barW, by + bh);
        fill.setColor(0xAA101820);
        c.drawRoundRect(rect, 3f * dp, 3f * dp, fill);
        float f = clamp01(frac);
        if (f > 0.004f) {
            rect.set(bx + 1f * dp, by + 1f * dp, bx + 1f * dp + (barW - 2f * dp) * f, by + bh - 1f * dp);
            fill.setColor(color);
            c.drawRoundRect(rect, 2f * dp, 2f * dp, fill);
        }
        rect.set(bx, by, bx + barW, by + bh);
        stroke.setColor(0x66FFFFFF);
        c.drawRoundRect(rect, 3f * dp, 3f * dp, stroke);
    }

    private void drawTopRight(Canvas c) {
        float x = viewW - 14f * dp;
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        textPaint.setTextSize(11f * dp);
        float y = 22f * dp;
        if (fps > 0f) {
            String s = "FPS " + Math.round(fps);
            textPaint.setColor(0xAA000000);
            c.drawText(s, x + 1f * dp, y + 1f * dp, textPaint);
            textPaint.setColor(0xCCE8EDF2);
            c.drawText(s, x, y, textPaint);
        }
        if (inventorySet) {
            y += 17f * dp;
            String s = "Еда " + Math.max(0, invFood) + "   Бинт " + Math.max(0, invBandage) + "   Детали " + Math.max(0, invParts);
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setColor(0xAA000000);
            c.drawText(s, x + 1f * dp, y + 1f * dp, textPaint);
            textPaint.setColor(0xFFE8EDF2);
            c.drawText(s, x, y, textPaint);
        }
    }

    private void drawPrompt(Canvas c) {
        String p = prompt;
        if (p == null || p.isEmpty()) return;
        float cx = viewW * 0.5f;
        float cy = viewH - 28f * dp;
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(13f * dp);
        float w = textPaint.measureText(p);
        rect.set(cx - w * 0.5f - 12f * dp, cy - 15f * dp, cx + w * 0.5f + 12f * dp, cy + 15f * dp);
        fill.setColor(0x88101820);
        c.drawRoundRect(rect, 8f * dp, 8f * dp, fill);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        textPaint.setColor(0xFFFFE0A8);
        c.drawText(p, cx, cy - (fm.ascent + fm.descent) * 0.5f, textPaint);
    }

    private void drawToast(Canvas c, long now) {
        String t = toastText;
        if (t == null || now >= toastUntil) return;
        float cx = viewW * 0.5f;
        float cy = 38f * dp;
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.CENTER);
        float size = 15f * dp;
        textPaint.setTextSize(size);
        float w = textPaint.measureText(t);
        float maxW = viewW - 60f * dp;
        if (w > maxW) {
            size *= maxW / w;
            textPaint.setTextSize(size);
            w = maxW;
        }
        rect.set(cx - w * 0.5f - 16f * dp, cy - 19f * dp, cx + w * 0.5f + 16f * dp, cy + 19f * dp);
        fill.setColor(0xCC101820);
        c.drawRoundRect(rect, 12f * dp, 12f * dp, fill);
        stroke.setColor(0x88F0A040);
        c.drawRoundRect(rect, 12f * dp, 12f * dp, stroke);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        textPaint.setColor(0xFFF4F7FA);
        c.drawText(t, cx, cy - (fm.ascent + fm.descent) * 0.5f, textPaint);
        // keep refreshing while the toast is visible
        postInvalidateOnAnimation();
    }

    /** Black death/respawn fade on top of everything, plus the unconscious message. */
    private void drawFade(Canvas c) {
        float a = clamp01(fadeAlpha);
        if (a > 0.002f) {
            fill.setColor(((int) (a * 255f) << 24));
            c.drawRect(0f, 0f, viewW, viewH, fill);
        }
        if (dead) {
            float ta = clamp01(a * 1.6f);
            if (ta > 0.01f) {
                int alpha = (int) (ta * 255f);
                textPaint.setTypeface(Typeface.DEFAULT_BOLD);
                textPaint.setTextAlign(Paint.Align.CENTER);
                textPaint.setTextSize(22f * dp);
                textPaint.setColor((alpha << 24) | 0xF2E6E8);
                c.drawText("Ты потерял сознание…", viewW * 0.5f, viewH * 0.46f, textPaint);
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(13f * dp);
                textPaint.setColor(((int) (ta * 230f) << 24) | 0xD8DEE6);
                c.drawText("…и приходишь в себя на старте", viewW * 0.5f,
                        viewH * 0.46f + 30f * dp, textPaint);
            }
        }
        // keep refreshing while any fade is in progress
        if (a > 0.002f && a < 0.999f) postInvalidateOnAnimation();
    }

    private void drawCentered(Canvas c, String s, float cx, float cy, float maxWidth, float sizePx,
                              int color, boolean bold) {
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        textPaint.setTextSize(sizePx);
        float w = textPaint.measureText(s);
        if (w > maxWidth && w > 0f) {
            textPaint.setTextSize(sizePx * maxWidth / w);
        }
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) * 0.5f;
        textPaint.setColor(0xAA000000);
        c.drawText(s, cx + 1f * dp, baseline + 1f * dp, textPaint);
        textPaint.setColor(color);
        c.drawText(s, cx, baseline, textPaint);
    }
}
