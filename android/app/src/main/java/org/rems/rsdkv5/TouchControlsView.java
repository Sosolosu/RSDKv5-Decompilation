package org.rems.rsdkv5;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.view.DisplayCutout;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;

/**
 * On-screen gamepad: a D-pad on the left, the four face buttons (A, B, X, Y) on the right and a Start button.
 *
 * The view only draws. Touches are routed to it by {@link RSDK#onTouchEvent}, which calls
 * {@link #process(MotionEvent)}; every pointer that started on a control is "owned" by the controls and is
 * not forwarded to the engine's touch input (so menus keep working with taps outside the controls).
 *
 * The resulting button state is sent to the engine as a bit mask (see VirtualInputMasks in PDBInputDevice.hpp).
 */
public class TouchControlsView extends View {
    // keep in sync with VirtualInputMasks in RSDKv5/RSDK/Input/Paddleboat/PDBInputDevice.hpp
    public static final int VIRTUAL_UP = 1;
    public static final int VIRTUAL_DOWN = 1 << 1;
    public static final int VIRTUAL_LEFT = 1 << 2;
    public static final int VIRTUAL_RIGHT = 1 << 3;
    public static final int VIRTUAL_A = 1 << 4;
    public static final int VIRTUAL_B = 1 << 5;
    public static final int VIRTUAL_X = 1 << 6;
    public static final int VIRTUAL_Y = 1 << 7;
    public static final int VIRTUAL_START = 1 << 8;

    private static final int MAX_POINTERS = 32;

    private static final int OWN_NONE = -1; // pointer belongs to the game (menu taps etc.)
    private static final int OWN_DPAD = 0;
    private static final int OWN_FACE = 1;
    private static final int OWN_START = 2;

    // face buttons in Xbox layout: Y top, X left, B right, A bottom
    private static final String[] FACE_LABELS = { "Y", "X", "B", "A" };
    private static final int[] FACE_MASKS = { VIRTUAL_Y, VIRTUAL_X, VIRTUAL_B, VIRTUAL_A };
    private static final float[] FACE_DX = { 0f, -1f, 1f, 0f };
    private static final float[] FACE_DY = { -1f, 0f, 0f, 1f };

    private final float density;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path arrowPath = new Path();

    // layout (pixels)
    private float dpadX, dpadY, dpadR;
    private float faceX, faceY, faceSpacing, faceR;
    private float startX, startY, startW, startH;

    // pointer tracking
    private final int[] owner = new int[MAX_POINTERS];
    private final boolean[] active = new boolean[MAX_POINTERS];
    private final float[] px = new float[MAX_POINTERS];
    private final float[] py = new float[MAX_POINTERS];

    private int mask = 0;
    private int sentMask = 0;
    private float opacity = 1f;

    public TouchControlsView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        for (int i = 0; i < MAX_POINTERS; i++)
            owner[i] = OWN_NONE;

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(2f * density);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);

        // the view never handles touches itself (RSDK.onTouchEvent feeds it), so touches fall through to the surface
        setClickable(false);
        setFocusable(false);
    }

    /** 0..1 multiplier for how visible the controls are */
    public void setOpacity(float opacity) {
        this.opacity = Math.max(0.1f, Math.min(1f, opacity));
        invalidate();
    }

    // ---------------------------------------------------------------------------------------------
    // layout
    // ---------------------------------------------------------------------------------------------

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutControls(w, h);
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        layoutControls(getWidth(), getHeight());
        return super.onApplyWindowInsets(insets);
    }

    private void layoutControls(int w, int h) {
        if (w <= 0 || h <= 0)
            return;

        float insetL = 0, insetR = 0, insetB = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowInsets wi = getRootWindowInsets();
            if (wi != null) {
                DisplayCutout cutout = wi.getDisplayCutout();
                if (cutout != null) {
                    insetL = cutout.getSafeInsetLeft();
                    insetR = cutout.getSafeInsetRight();
                    insetB = cutout.getSafeInsetBottom();
                }
            }
        }

        float margin = 24f * density;
        float unit = Math.min(w, h);

        // sizes scale with the shorter screen side, clamped to something thumb-friendly
        dpadR = clamp(unit * 0.20f, 56f * density, 90f * density);
        faceR = clamp(unit * 0.085f, 26f * density, 40f * density);
        faceSpacing = faceR * 1.75f;

        dpadX = insetL + margin + dpadR;
        dpadY = h - insetB - margin - dpadR;

        faceX = w - insetR - margin - faceSpacing - faceR;
        faceY = h - insetB - margin - faceSpacing - faceR;

        startW = 84f * density;
        startH = 34f * density;
        startX = w * 0.5f;
        startY = margin + startH * 0.5f;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------------------------------------------------------------------------------------------
    // touch handling
    // ---------------------------------------------------------------------------------------------

    /**
     * Feeds a touch event to the controls.
     *
     * @return bit mask (bit = pointer id) of the pointers that belong to the controls and must NOT be forwarded
     *         to the engine. Includes pointers that were lifted/cancelled by this event.
     */
    public long process(MotionEvent e) {
        if (getVisibility() != VISIBLE)
            return 0;

        long consumed = 0;
        final int action = e.getActionMasked();

        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int idx = e.getActionIndex();
                int id = e.getPointerId(idx);
                if (id < MAX_POINTERS) {
                    px[id] = e.getX(idx);
                    py[id] = e.getY(idx);
                    active[id] = true;
                    owner[id] = hitTest(px[id], py[id]);
                    if (owner[id] != OWN_NONE)
                        consumed |= 1L << id;
                }
                break;
            }

            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    if (id >= MAX_POINTERS)
                        continue;
                    px[id] = e.getX(i);
                    py[id] = e.getY(i);
                    if (active[id] && owner[id] != OWN_NONE)
                        consumed |= 1L << id;
                }
                break;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int idx = e.getActionIndex();
                int id = e.getPointerId(idx);
                if (id < MAX_POINTERS) {
                    if (active[id] && owner[id] != OWN_NONE)
                        consumed |= 1L << id;
                    active[id] = false;
                    owner[id] = OWN_NONE;
                }
                break;
            }

            case MotionEvent.ACTION_CANCEL: {
                for (int id = 0; id < MAX_POINTERS; id++) {
                    if (active[id] && owner[id] != OWN_NONE)
                        consumed |= 1L << id;
                    active[id] = false;
                    owner[id] = OWN_NONE;
                }
                break;
            }

            default:
                break;
        }

        updateMask();
        return consumed;
    }

    /** Releases every button (activity paused, controls hidden...). */
    public void reset() {
        for (int i = 0; i < MAX_POINTERS; i++) {
            active[i] = false;
            owner[i] = OWN_NONE;
        }
        updateMask();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (visibility != VISIBLE)
            reset();
    }

    private int hitTest(float x, float y) {
        // D-pad: generous circular area
        if (dist(x, y, dpadX, dpadY) <= dpadR * 1.25f)
            return OWN_DPAD;

        // face buttons: the whole cluster (any pointer inside it can roll between buttons)
        if (dist(x, y, faceX, faceY) <= faceSpacing + faceR * 1.4f)
            return OWN_FACE;

        // start button (padded)
        float pad = 10f * density;
        if (Math.abs(x - startX) <= startW * 0.5f + pad && Math.abs(y - startY) <= startH * 0.5f + pad)
            return OWN_START;

        return OWN_NONE;
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2, dy = y1 - y2;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private void updateMask() {
        int m = 0;

        for (int id = 0; id < MAX_POINTERS; id++) {
            if (!active[id])
                continue;

            switch (owner[id]) {
                case OWN_DPAD:
                    m |= dpadMask(px[id], py[id]);
                    break;
                case OWN_FACE:
                    m |= faceMask(px[id], py[id]);
                    break;
                case OWN_START: {
                    float pad = 10f * density;
                    if (Math.abs(px[id] - startX) <= startW * 0.5f + pad && Math.abs(py[id] - startY) <= startH * 0.5f + pad)
                        m |= VIRTUAL_START;
                    break;
                }
                default:
                    break;
            }
        }

        int newlyPressed = m & ~mask;
        mask = m;

        if (newlyPressed != 0)
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);

        if (mask != sentMask) {
            sentMask = mask;
            RSDK.nativeSetVirtualInput(mask);
            postInvalidateOnAnimation();
        }
    }

    // 8-way D-pad: a 45 degree sector per direction, so diagonals work too
    private int dpadMask(float x, float y) {
        float dx = x - dpadX, dy = y - dpadY;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        if (d < dpadR * 0.25f)
            return 0; // dead zone in the middle

        final float t = 0.38f; // ~sin(22.5 deg)
        int m = 0;
        if (dx > t * d) m |= VIRTUAL_RIGHT;
        if (dx < -t * d) m |= VIRTUAL_LEFT;
        if (dy > t * d) m |= VIRTUAL_DOWN;
        if (dy < -t * d) m |= VIRTUAL_UP;
        return m;
    }

    // nearest face button to the pointer, if it is close enough to any of them
    private int faceMask(float x, float y) {
        int best = -1;
        float bestD = faceR * 1.6f;
        for (int i = 0; i < FACE_MASKS.length; i++) {
            float d = dist(x, y, faceX + FACE_DX[i] * faceSpacing, faceY + FACE_DY[i] * faceSpacing);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best < 0 ? 0 : FACE_MASKS[best];
    }

    // ---------------------------------------------------------------------------------------------
    // drawing
    // ---------------------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);

        // D-pad
        drawBase(c, dpadX, dpadY, dpadR, false);
        float arm = dpadR * 0.62f;
        drawArrow(c, dpadX, dpadY - arm, 0, (mask & VIRTUAL_UP) != 0);
        drawArrow(c, dpadX, dpadY + arm, 2, (mask & VIRTUAL_DOWN) != 0);
        drawArrow(c, dpadX - arm, dpadY, 3, (mask & VIRTUAL_LEFT) != 0);
        drawArrow(c, dpadX + arm, dpadY, 1, (mask & VIRTUAL_RIGHT) != 0);

        // face buttons
        for (int i = 0; i < FACE_MASKS.length; i++) {
            float bx = faceX + FACE_DX[i] * faceSpacing;
            float by = faceY + FACE_DY[i] * faceSpacing;
            boolean down = (mask & FACE_MASKS[i]) != 0;
            drawBase(c, bx, by, faceR, down);

            textPaint.setColor(0xFFFFFFFF);
            textPaint.setAlpha((int) (255 * opacity * (down ? 1f : 0.75f)));
            textPaint.setTextSize(faceR * 0.95f);
            c.drawText(FACE_LABELS[i], bx, by + faceR * 0.33f, textPaint);
        }

        // start
        boolean startDown = (mask & VIRTUAL_START) != 0;
        rect.set(startX - startW * 0.5f, startY - startH * 0.5f, startX + startW * 0.5f, startY + startH * 0.5f);
        fillPaint.setColor(0xFF000000);
        fillPaint.setAlpha((int) (255 * opacity * (startDown ? 0.55f : 0.30f)));
        c.drawRoundRect(rect, startH * 0.5f, startH * 0.5f, fillPaint);
        strokePaint.setColor(0xFFFFFFFF);
        strokePaint.setAlpha((int) (255 * opacity * 0.6f));
        c.drawRoundRect(rect, startH * 0.5f, startH * 0.5f, strokePaint);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setAlpha((int) (255 * opacity * 0.85f));
        textPaint.setTextSize(startH * 0.45f);
        c.drawText("START", startX, startY + startH * 0.16f, textPaint);
    }

    private void drawBase(Canvas c, float x, float y, float r, boolean down) {
        fillPaint.setColor(0xFF000000);
        fillPaint.setAlpha((int) (255 * opacity * (down ? 0.55f : 0.28f)));
        c.drawCircle(x, y, r, fillPaint);
        strokePaint.setColor(0xFFFFFFFF);
        strokePaint.setAlpha((int) (255 * opacity * (down ? 0.9f : 0.55f)));
        c.drawCircle(x, y, r, strokePaint);
    }

    // dir: 0 up, 1 right, 2 down, 3 left
    private void drawArrow(Canvas c, float x, float y, int dir, boolean down) {
        float s = dpadR * 0.17f;
        fillPaint.setColor(0xFFFFFFFF);
        fillPaint.setAlpha((int) (255 * opacity * (down ? 1f : 0.6f)));

        Path p = arrowPath;
        p.reset();
        switch (dir) {
            case 0:
                p.moveTo(x, y - s); p.lineTo(x - s, y + s); p.lineTo(x + s, y + s);
                break;
            case 1:
                p.moveTo(x + s, y); p.lineTo(x - s, y - s); p.lineTo(x - s, y + s);
                break;
            case 2:
                p.moveTo(x, y + s); p.lineTo(x - s, y - s); p.lineTo(x + s, y - s);
                break;
            default:
                p.moveTo(x - s, y); p.lineTo(x + s, y - s); p.lineTo(x + s, y + s);
                break;
        }
        p.close();
        c.drawPath(p, fillPaint);
    }
}
