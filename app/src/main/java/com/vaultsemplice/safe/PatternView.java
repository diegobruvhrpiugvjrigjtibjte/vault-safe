package com.vaultsemplice.safe;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** 3 x 3 dots joined with a finger. Dots 0..8, row by row. */
final class PatternView extends View {
    interface Listener {
        void onPattern(String dots);
    }

    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint path = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path();
    private final List<Integer> chosen = new ArrayList<>();
    private final float[] pop = new float[9];
    private final int idle;
    private final int accent;
    private final int danger;
    private final int okColor;
    private float fx = -1;
    private float fy = -1;
    private int state; // 0 drawing, 1 error, 2 ok
    private boolean enabledInput = true;
    boolean hidePath;
    Listener listener;

    PatternView(Context ctx, Ui ui) {
        super(ctx);
        idle = ui.muted;
        accent = ui.accent;
        danger = ui.danger;
        okColor = ui.ok;
        path.setStyle(Paint.Style.STROKE);
        path.setStrokeCap(Paint.Cap.ROUND);
        path.setStrokeJoin(Paint.Join.ROUND);
        ringPaint.setStyle(Paint.Style.STROKE);
    }

    private float cell() {
        return Math.min(getWidth(), getHeight()) / 3f;
    }

    private float cx(int i) {
        float side = cell() * 3;
        return (getWidth() - side) / 2f + cell() * (i % 3 + 0.5f);
    }

    private float cy(int i) {
        float side = cell() * 3;
        return (getHeight() - side) / 2f + cell() * (i / 3 + 0.5f);
    }

    @Override
    protected void onDraw(Canvas c) {
        float base = cell() * 0.07f;
        int color = state == 1 ? danger : state == 2 ? okColor : accent;
        boolean showPath = !hidePath || state != 0;
        if (showPath && !chosen.isEmpty()) {
            path.setColor(Color.argb(170, Color.red(color), Color.green(color), Color.blue(color)));
            path.setStrokeWidth(cell() * 0.06f);
            line.reset();
            for (int k = 0; k < chosen.size(); k++) {
                int i = chosen.get(k);
                if (k == 0) line.moveTo(cx(i), cy(i));
                else line.lineTo(cx(i), cy(i));
            }
            if (state == 0 && fx >= 0) line.lineTo(fx, fy);
            c.drawPath(line, path);
        }
        for (int i = 0; i < 9; i++) {
            boolean on = chosen.contains(i) && showPath;
            dot.setColor(on ? color : idle);
            float r = base * (on ? 1.35f : 1f) * (1f + pop[i] * 0.6f);
            c.drawCircle(cx(i), cy(i), r, dot);
            if (on) {
                ringPaint.setColor(Color.argb(60, Color.red(color), Color.green(color), Color.blue(color)));
                ringPaint.setStrokeWidth(cell() * 0.02f);
                c.drawCircle(cx(i), cy(i), base * 3.2f, ringPaint);
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!enabledInput) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                chosen.clear();
                state = 0;
                hit(e.getX(), e.getY());
                fx = e.getX();
                fy = e.getY();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                for (int h = 0; h < e.getHistorySize(); h++) hit(e.getHistoricalX(h), e.getHistoricalY(h));
                hit(e.getX(), e.getY());
                fx = e.getX();
                fy = e.getY();
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                fx = -1;
                invalidate();
                if (chosen.size() > 0 && listener != null) {
                    StringBuilder sb = new StringBuilder();
                    for (int i : chosen) sb.append(i);
                    listener.onPattern(sb.toString());
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                clear();
                return true;
            default:
                return false;
        }
    }

    private void hit(float x, float y) {
        float radius = cell() * 0.32f;
        for (int i = 0; i < 9; i++) {
            if (chosen.contains(i)) continue;
            float dx = x - cx(i);
            float dy = y - cy(i);
            if (dx * dx + dy * dy <= radius * radius) {
                // passing over a dot in the middle of a straight line selects it too, as on Android
                if (!chosen.isEmpty()) {
                    int last = chosen.get(chosen.size() - 1);
                    int mid = middle(last, i);
                    if (mid >= 0 && !chosen.contains(mid)) add(mid);
                }
                add(i);
            }
        }
    }

    private static int middle(int a, int b) {
        int ar = a / 3, ac = a % 3, br = b / 3, bc = b % 3;
        if ((ar + br) % 2 != 0 || (ac + bc) % 2 != 0) return -1;
        return ((ar + br) / 2) * 3 + (ac + bc) / 2;
    }

    private void add(int i) {
        chosen.add(i);
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        ValueAnimator a = ValueAnimator.ofFloat(1f, 0f);
        a.setDuration(260);
        a.addUpdateListener(v -> {
            pop[i] = (float) v.getAnimatedValue();
            invalidate();
        });
        a.start();
    }

    void showError() {
        state = 1;
        invalidate();
        postDelayed(this::clear, 900);
    }

    void showOk() {
        state = 2;
        invalidate();
    }

    void clear() {
        chosen.clear();
        state = 0;
        invalidate();
    }

    void setInputEnabled(boolean on) {
        enabledInput = on;
    }
}
