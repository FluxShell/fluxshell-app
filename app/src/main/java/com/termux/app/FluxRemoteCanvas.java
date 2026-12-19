package com.termux.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * Remote desktop canvas with touchpad-style input:
 * one finger drag = move cursor, tap = left click, long press = right click;
 * two-finger drag = wheel scroll (zoom 1×) or pan the zoomed view; pinch = zoom view; two-finger tap = right click.
 */
final class FluxRemoteCanvas extends View {
    interface Input {
        void mouseMove(int nx, int ny);
        void mouseButton(String button, boolean down);
        void wheel(int delta);
    }

    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap bitmap;
    private Input input;
    private boolean inputEnabled = true;
    private float zoom = 1f, panX = 0f, panY = 0f;
    private int cursorX = 32768, cursorY = 32768;
    private int mode; // 0 idle, 1 single finger, 2 multi, 3 waiting for final up after multi
    private float downX, downY, lastX, lastY;
    private boolean moved, longPressFired, multiMoved, twoFingerTapCandidate;
    private float multiStartDist = 1f, multiStartZoom = 1f, multiStartMidX, multiStartMidY, multiStartPanX, multiStartPanY, multiLastY;
    private long multiStartTime;
    private final float density;
    private final Runnable longPress = new Runnable() {
        @Override public void run() {
            if (mode == 1 && !moved && !longPressFired) {
                longPressFired = true;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                click("r");
            }
        }
    };

    FluxRemoteCanvas(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        hintPaint.setColor(0xFF8AA39C);
        hintPaint.setTextSize(14f * density);
        hintPaint.setTextAlign(Paint.Align.CENTER);
        cursorPaint.setStyle(Paint.Style.STROKE);
        cursorPaint.setStrokeWidth(1.5f * density);
        cursorPaint.setColor(0xCC34D399);
        setBackgroundColor(0xFF04070A);
    }

    void setInput(Input input) { this.input = input; }
    void setInputEnabled(boolean enabled) { this.inputEnabled = enabled; }
    float zoom() { return zoom; }

    void setBitmap(Bitmap bmp) {
        Bitmap old = bitmap;
        bitmap = bmp;
        if (old != null && old != bmp && !old.isRecycled()) old.recycle();
        invalidate();
    }

    void clear() { setBitmap(null); zoom = 1f; panX = 0f; panY = 0f; cursorX = 32768; cursorY = 32768; invalidate(); }

    private void click(String button) {
        if (!inputEnabled || input == null) return;
        input.mouseButton(button, true);
        input.mouseButton(button, false);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        Bitmap bmp = bitmap;
        if (bmp == null || bmp.isRecycled()) {
            canvas.drawText("Ожидание изображения…", w / 2f, h / 2f, hintPaint);
            return;
        }
        float fit = Math.min((float) w / bmp.getWidth(), (float) h / bmp.getHeight());
        float scale = fit * zoom;
        float drawW = bmp.getWidth() * scale, drawH = bmp.getHeight() * scale;
        float maxPanX = Math.max(0f, (drawW - w) / 2f), maxPanY = Math.max(0f, (drawH - h) / 2f);
        panX = Math.max(-maxPanX, Math.min(maxPanX, panX));
        panY = Math.max(-maxPanY, Math.min(maxPanY, panY));
        float dx = (w - drawW) / 2f + panX, dy = (h - drawH) / 2f + panY;
        canvas.save();
        canvas.translate(dx, dy);
        canvas.scale(scale, scale);
        canvas.drawBitmap(bmp, 0, 0, bitmapPaint);
        canvas.restore();
        // virtual cursor indicator
        float cx = dx + drawW * (cursorX / 65535f), cy = dy + drawH * (cursorY / 65535f);
        canvas.drawCircle(cx, cy, 6f * density, cursorPaint);
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                removeCallbacks(longPress);
                mode = 1; downX = lastX = ev.getX(); downY = lastY = ev.getY();
                moved = false; longPressFired = false; twoFingerTapCandidate = false;
                postDelayed(longPress, 480);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                removeCallbacks(longPress);
                if (mode == 1 && ev.getPointerCount() >= 2) {
                    mode = 2; multiMoved = false; multiStartTime = android.os.SystemClock.uptimeMillis();
                    multiStartDist = Math.max(1f, dist(ev)); multiStartZoom = zoom;
                    multiStartMidX = midX(ev); multiStartMidY = multiLastY = midY(ev);
                    multiStartPanX = panX; multiStartPanY = panY;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (mode == 1 && ev.getPointerCount() == 1) {
                    float x = ev.getX(), y = ev.getY();
                    float dx = x - lastX, dy = y - lastY; lastX = x; lastY = y;
                    if (!moved && Math.hypot(x - downX, y - downY) > 8f * density) { moved = true; removeCallbacks(longPress); }
                    if (moved && inputEnabled && input != null) {
                        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
                        cursorX = clamp(cursorX + Math.round(dx * 65535f * 1.15f / w));
                        cursorY = clamp(cursorY + Math.round(dy * 65535f * 1.15f / h));
                        input.mouseMove(cursorX, cursorY);
                        invalidate();
                    }
                } else if (mode == 2 && ev.getPointerCount() >= 2) {
                    float d = Math.max(1f, dist(ev));
                    float mx = midX(ev), my = midY(ev);
                    float slop = 6f * density;
                    // pinch zoom (always allowed)
                    float newZoom = Math.max(1f, Math.min(4f, multiStartZoom * d / multiStartDist));
                    boolean pinch = Math.abs(newZoom - multiStartZoom) > 0.03f;
                    if (pinch) {
                        zoom = newZoom; multiMoved = true;
                        if (zoom <= 1.001f) { zoom = 1f; panX = 0f; panY = 0f; }
                        else { panX = multiStartPanX + (mx - multiStartMidX); panY = multiStartPanY + (my - multiStartMidY); }
                        invalidate();
                    } else if (multiStartZoom > 1.01f) {
                        // two-finger drag pans the zoomed view
                        if (Math.hypot(mx - multiStartMidX, my - multiStartMidY) > slop) multiMoved = true;
                        panX = multiStartPanX + (mx - multiStartMidX); panY = multiStartPanY + (my - multiStartMidY);
                        invalidate();
                    } else {
                        // two-finger vertical drag = mouse wheel; horizontal movement cancels tap semantics
                        float dy = my - multiLastY;
                        if (Math.abs(mx - multiStartMidX) > slop || Math.abs(my - multiStartMidY) > slop) multiMoved = true;
                        if (Math.abs(dy) >= 5f * density) {
                            int delta = Math.round(dy * 5.5f);
                            if (delta != 0 && inputEnabled && input != null) input.wheel(delta);
                            multiLastY = my;
                        }
                    }
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                if (ev.getPointerCount() == 2) {
                    twoFingerTapCandidate = mode == 2 && !multiMoved && android.os.SystemClock.uptimeMillis() - multiStartTime < 380;
                    mode = 3;
                }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (mode == 3) {
                    if (twoFingerTapCandidate && inputEnabled && input != null) click("r");
                } else if (mode == 1 && !moved && !longPressFired && android.os.SystemClock.uptimeMillis() - ev.getDownTime() < 460) {
                    if (zoom > 1.001f) {
                        // tap while zoomed: move the cursor to the tapped point inside the image, then click
                        moveCursorToTap(ev.getX(), ev.getY());
                    }
                    click("l");
                }
                mode = 0; twoFingerTapCandidate = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress); mode = 0; twoFingerTapCandidate = false;
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private void moveCursorToTap(float x, float y) {
        Bitmap bmp = bitmap; if (bmp == null || input == null || !inputEnabled) return;
        int w = getWidth(), h = getHeight();
        float fit = Math.min((float) w / bmp.getWidth(), (float) h / bmp.getHeight());
        float scale = fit * zoom, drawW = bmp.getWidth() * scale, drawH = bmp.getHeight() * scale;
        float dx = (w - drawW) / 2f + panX, dy = (h - drawH) / 2f + panY;
        float nx = (x - dx) / drawW, ny = (y - dy) / drawH;
        if (nx < 0 || nx > 1 || ny < 0 || ny > 1) return;
        cursorX = clamp(Math.round(nx * 65535f)); cursorY = clamp(Math.round(ny * 65535f));
        input.mouseMove(cursorX, cursorY);
        invalidate();
    }

    private static int clamp(int v) { return Math.max(0, Math.min(65535, v)); }
    private static float dist(MotionEvent e) { float dx = e.getX(0) - e.getX(1), dy = e.getY(0) - e.getY(1); return (float) Math.hypot(dx, dy); }
    private static float midX(MotionEvent e) { return (e.getX(0) + e.getX(1)) / 2f; }
    private static float midY(MotionEvent e) { return (e.getY(0) + e.getY(1)) / 2f; }
}
