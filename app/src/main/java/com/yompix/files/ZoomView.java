package com.yompix.files;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/** Перегляд фото: масштаб двома пальцями, подвійний дотик, перетягування, гортання вліво/вправо. */
class ZoomView extends View {
    interface Swipe { void go(int dir); }
    private Bitmap bmp; private final Matrix m = new Matrix(); private float scale = 1, base = 1, tx, ty;
    private final ScaleGestureDetector sg; private final GestureDetector gd; Swipe swipe;

    ZoomView(Context c) {
        super(c);
        sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float ns = Math.max(1f, Math.min(8f, scale * d.getScaleFactor())), f = ns / scale;
                tx = d.getFocusX() - (d.getFocusX() - tx) * f; ty = d.getFocusY() - (d.getFocusY() - ty) * f; scale = ns; clamp(); invalidate(); return true;
            }
        });
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (scale > 1.05f) reset(); else { float ns = 2.5f; tx = e.getX() - (e.getX() - tx) * ns; ty = e.getY() - (e.getY() - ty) * ns; scale = ns; clamp(); }
                invalidate(); return true;
            }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (scale > 1.05f) { tx -= dx; ty -= dy; clamp(); invalidate(); } return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (scale <= 1.05f && swipe != null && a != null && Math.abs(vx) > Math.abs(vy) * 1.5f && Math.abs(vx) > 800) { swipe.go(vx < 0 ? 1 : -1); return true; }
                return false;
            }
        });
    }
    void set(Bitmap b) { bmp = b; reset(); invalidate(); }
    private void reset() {
        scale = 1; if (bmp == null || getWidth() == 0) return;
        base = Math.min(getWidth() / (float) bmp.getWidth(), getHeight() / (float) bmp.getHeight());
        tx = (getWidth() - bmp.getWidth() * base) / 2; ty = (getHeight() - bmp.getHeight() * base) / 2;
    }
    private void clamp() {
        if (bmp == null) return;
        float w = bmp.getWidth() * base * scale, h = bmp.getHeight() * base * scale;
        tx = w <= getWidth() ? (getWidth() - w) / 2 : Math.min(0, Math.max(getWidth() - w, tx));
        ty = h <= getHeight() ? (getHeight() - h) / 2 : Math.min(0, Math.max(getHeight() - h, ty));
    }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { reset(); }
    @Override protected void onDraw(Canvas c) {
        if (bmp == null) return;
        m.reset(); m.postScale(base * scale, base * scale); m.postTranslate(tx, ty); c.drawBitmap(bmp, m, null);
    }
    @Override public boolean onTouchEvent(MotionEvent e) { sg.onTouchEvent(e); gd.onTouchEvent(e); return true; }
}
