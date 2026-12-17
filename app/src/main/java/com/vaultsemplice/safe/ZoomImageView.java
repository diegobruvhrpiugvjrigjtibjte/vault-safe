package com.vaultsemplice.safe;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;

/** Photo viewer: pinch and double tap to zoom, drag to move, swipe to the next photo, tap for the bars. */
final class ZoomImageView extends ImageView {
    interface Listener {
        void onTap();

        void onSwipe(int direction); // +1 next, -1 previous

        void onSwipeDown();
    }

    private final Matrix base = new Matrix();
    private final Matrix user = new Matrix();
    private final Matrix shown = new Matrix();
    private final float[] values = new float[9];
    private final ScaleGestureDetector scaler;
    private final GestureDetector gestures;
    private Bitmap bitmap;
    Listener listener;

    ZoomImageView(Context ctx) {
        super(ctx);
        setScaleType(ScaleType.MATRIX);
        scaler = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float next = scale() * d.getScaleFactor();
                if (next < 0.9f || next > 8f) return true;
                user.postScale(d.getScaleFactor(), d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                apply();
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                if (scale() < 1f) animateTo(1f, getWidth() / 2f, getHeight() / 2f);
            }
        });
        gestures = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (listener != null) listener.onTap();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                animateTo(scale() > 1.2f ? 1f : 2.6f, e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (scale() > 1.01f) {
                    user.postTranslate(-dx, -dy);
                    apply();
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (scale() > 1.01f || e1 == null || listener == null) return false;
                float ddx = e2.getX() - e1.getX();
                float ddy = e2.getY() - e1.getY();
                if (Math.abs(ddx) > Math.abs(ddy) * 1.3f && Math.abs(vx) > 600) {
                    listener.onSwipe(ddx < 0 ? 1 : -1);
                    return true;
                }
                if (ddy > getHeight() * 0.18f && Math.abs(vy) > 900 && Math.abs(ddy) > Math.abs(ddx) * 1.5f) {
                    listener.onSwipeDown();
                    return true;
                }
                return false;
            }
        });
    }

    void setPhoto(Bitmap b) {
        bitmap = b;
        setImageBitmap(b);
        user.reset();
        fit();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        fit();
    }

    private void fit() {
        if (bitmap == null || getWidth() == 0) return;
        base.setRectToRect(new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight()),
            new RectF(0, 0, getWidth(), getHeight()), Matrix.ScaleToFit.CENTER);
        apply();
    }

    private float scale() {
        user.getValues(values);
        return values[Matrix.MSCALE_X];
    }

    private void apply() {
        if (bitmap != null && scale() >= 1f) {
            // keep the photo on screen
            shown.set(base);
            shown.postConcat(user);
            RectF r = new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight());
            shown.mapRect(r);
            float dx = 0;
            float dy = 0;
            if (r.width() <= getWidth()) dx = (getWidth() - r.width()) / 2f - r.left;
            else if (r.left > 0) dx = -r.left;
            else if (r.right < getWidth()) dx = getWidth() - r.right;
            if (r.height() <= getHeight()) dy = (getHeight() - r.height()) / 2f - r.top;
            else if (r.top > 0) dy = -r.top;
            else if (r.bottom < getHeight()) dy = getHeight() - r.bottom;
            user.postTranslate(dx, dy);
        }
        shown.set(base);
        shown.postConcat(user);
        setImageMatrix(shown);
    }

    private void animateTo(float target, float fx, float fy) {
        float start = scale();
        ValueAnimator a = ValueAnimator.ofFloat(start, target);
        a.setDuration(240);
        a.setInterpolator(new DecelerateInterpolator());
        final float[] last = {start};
        a.addUpdateListener(v -> {
            float s = (float) v.getAnimatedValue();
            user.postScale(s / last[0], s / last[0], fx, fy);
            last[0] = s;
            apply();
        });
        a.start();
    }

    boolean zoomed() {
        return scale() > 1.01f;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaler.onTouchEvent(e);
        if (!scaler.isInProgress()) gestures.onTouchEvent(e);
        if (zoomed()) getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }
}
