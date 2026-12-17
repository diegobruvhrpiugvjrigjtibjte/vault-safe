package com.vaultsemplice.safe;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * The dial of a combination safe. It turns with every digit, spins while the key is being derived,
 * shakes on a wrong code and opens (the bolt slides back) when the safe unlocks.
 */
final class DialView extends View {
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path pointer = new Path();
    private final RectF arc = new RectF();

    private int text;
    private int muted;
    private int line;
    private int surface;
    private int accent;
    private int ok;
    private int danger;

    private float angle;
    private float open;        // 0 closed .. 1 open (bolt retracted, ring green)
    private float errorFlash;  // 0 .. 1
    private ValueAnimator turn;
    private ValueAnimator spin;
    private boolean busy;

    DialView(Context ctx, Ui ui) {
        super(ctx);
        text = ui.text;
        muted = ui.muted;
        line = ui.line;
        surface = ui.surface;
        accent = ui.accent;
        ok = ui.ok;
        danger = ui.danger;
        ring.setStyle(Paint.Style.STROKE);
        tick.setStrokeCap(Paint.Cap.ROUND);
        num.setTextAlign(Paint.Align.CENTER);
        num.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        mark.setStyle(Paint.Style.FILL);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f - Math.min(w, h) * 0.06f;
        int edge = blend(blend(line, ok, open), danger, errorFlash);

        // body and outer ring
        knob.setStyle(Paint.Style.FILL);
        knob.setColor(surface);
        c.drawCircle(cx, cy, r, knob);
        ring.setColor(edge);
        ring.setStrokeWidth(r * 0.045f);
        c.drawCircle(cx, cy, r, ring);

        // fixed pointer at the top
        mark.setColor(blend(blend(accent, ok, open), danger, errorFlash));
        float pr = r * 0.075f;
        pointer.reset();
        pointer.moveTo(cx - pr, cy - r - pr * 1.5f);
        pointer.lineTo(cx + pr, cy - r - pr * 1.5f);
        pointer.lineTo(cx, cy - r + pr * 0.6f);
        pointer.close();
        c.drawPath(pointer, mark);

        // rotating scale: 100 ticks, numbers every 10
        c.save();
        c.rotate(angle, cx, cy);
        float outer = r * 0.9f;
        num.setTextSize(r * 0.105f);
        num.setColor(muted);
        for (int i = 0; i < 100; i++) {
            boolean major = i % 10 == 0;
            boolean mid = i % 5 == 0;
            float len = major ? r * 0.11f : mid ? r * 0.075f : r * 0.045f;
            tick.setStrokeWidth(major ? r * 0.022f : r * 0.012f);
            tick.setColor(major ? text : muted);
            c.drawLine(cx, cy - outer, cx, cy - outer + len, tick);
            if (major) {
                c.drawText(String.valueOf(i), cx, cy - outer + len + r * 0.13f, num);
            }
            c.rotate(3.6f, cx, cy);
        }
        c.restore();

        // knob with grip notches (turns with the scale)
        float kr = r * 0.46f;
        knob.setColor(blend(surface, text, 0.04f));
        c.drawCircle(cx, cy, kr, knob);
        ring.setStrokeWidth(r * 0.02f);
        ring.setColor(line);
        c.drawCircle(cx, cy, kr, ring);
        c.save();
        c.rotate(angle, cx, cy);
        tick.setColor(blend(line, muted, 0.5f));
        tick.setStrokeWidth(r * 0.02f);
        for (int i = 0; i < 24; i++) {
            c.drawLine(cx, cy - kr + r * 0.03f, cx, cy - kr + r * 0.09f, tick);
            c.rotate(15f, cx, cy);
        }
        c.restore();

        // center: lock, with the bolt sliding when it opens
        float lr = kr * 0.42f;
        int lockColor = blend(blend(text, ok, open), danger, errorFlash);
        mark.setColor(lockColor);
        float bodyTop = cy - lr * 0.15f;
        arc.set(cx - lr * 0.8f, bodyTop, cx + lr * 0.8f, cy + lr * 0.95f);
        c.drawRoundRect(arc, lr * 0.18f, lr * 0.18f, mark);
        ring.setColor(lockColor);
        ring.setStrokeWidth(lr * 0.22f);
        ring.setStrokeCap(Paint.Cap.ROUND);
        float lift = open * lr * 0.45f;
        float sw = lr * 0.5f;
        float archTop = bodyTop - lr * 0.95f - lift;
        arc.set(cx - sw, archTop, cx + sw, archTop + 2 * sw);
        c.drawArc(arc, 180, 180, false, ring);
        float legTop = archTop + sw;
        c.drawLine(cx + sw, legTop, cx + sw, bodyTop, ring);
        c.drawLine(cx - sw, legTop, cx - sw, bodyTop - lift, ring);
        mark.setColor(surface);
        c.drawCircle(cx, bodyTop + lr * 0.42f, lr * 0.13f, mark);
        ring.setStrokeCap(Paint.Cap.BUTT);
    }

    private static int blend(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        return Color.rgb(
            Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
            Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
            Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /** One digit: the dial turns to it, alternating direction like a real combination lock. */
    void turnTo(int digit, boolean clockwise) {
        if (busy) return;
        float target = -digit * 36f;
        float from = angle;
        float delta = target - (from % 360f);
        if (clockwise && delta > 0) delta -= 360f;
        if (!clockwise && delta < 0) delta += 360f;
        if (Math.abs(delta) < 20f) delta += clockwise ? -360f : 360f;
        animateAngle(from, from + delta, 420, new DecelerateInterpolator(2f));
    }

    void nudge(float degrees) {
        if (busy) return;
        animateAngle(angle, angle + degrees, 260, new DecelerateInterpolator(2f));
    }

    private void animateAngle(float from, float to, long ms, android.animation.TimeInterpolator interpolator) {
        if (turn != null) turn.cancel();
        turn = ValueAnimator.ofFloat(from, to);
        turn.setDuration(ms);
        turn.setInterpolator(interpolator);
        turn.addUpdateListener(a -> {
            angle = (float) a.getAnimatedValue();
            invalidate();
        });
        turn.start();
    }

    /** Key derivation running (Argon2id): slow steady spin. */
    void setBusy(boolean on) {
        busy = on;
        if (spin != null) {
            spin.cancel();
            spin = null;
        }
        if (on) {
            if (turn != null) turn.cancel();
            float start = angle;
            spin = ValueAnimator.ofFloat(start, start - 360f);
            spin.setDuration(1600);
            spin.setRepeatCount(ValueAnimator.INFINITE);
            spin.setInterpolator(new LinearInterpolator());
            spin.addUpdateListener(a -> {
                angle = (float) a.getAnimatedValue();
                invalidate();
            });
            spin.start();
        }
    }

    void shake() {
        setBusy(false);
        animate().cancel();
        setTranslationX(0);
        ValueAnimator s = ValueAnimator.ofFloat(0f, 1f);
        s.setDuration(520);
        s.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            setTranslationX((float) (Math.sin(f * Math.PI * 7) * (1 - f) * getWidth() * 0.06f));
            errorFlash = f < 0.15f ? f / 0.15f : Math.max(0f, 1f - (f - 0.15f) / 0.85f);
            invalidate();
        });
        s.start();
    }

    /** Unlocked: fast spin, green ring, the shackle lifts. */
    void open(Runnable end) {
        setBusy(false);
        busy = true;
        if (turn != null) turn.cancel();
        float from = angle;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(620);
        a.setInterpolator(new DecelerateInterpolator(1.8f));
        a.addUpdateListener(v -> {
            float f = (float) v.getAnimatedValue();
            angle = from + 540f * f;
            open = Math.min(1f, f * 1.6f);
            invalidate();
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                busy = false;
                if (end != null) end.run();
            }
        });
        a.start();
    }

    /** Small entrance turn. */
    void intro() {
        angle = 120f;
        animateAngle(120f, 0f, 900, new OvershootInterpolator(0.8f));
    }

    void reset() {
        open = 0f;
        errorFlash = 0f;
        setTranslationX(0);
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (spin != null) spin.cancel();
        if (turn != null) turn.cancel();
    }
}
