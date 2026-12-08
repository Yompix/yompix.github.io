package com.yompix.starlinkmonitor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

/** Карта перешкод: синє — чисте небо, червоне — перешкода, сіре — ще немає даних. */
final class ObstructionView extends View {
    private float[] data; private int rows, cols, frame; String msg = "Завантажую карту...";
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    ObstructionView(Context c) { super(c); d = c.getResources().getDisplayMetrics().density; }

    void set(float[] data, int rows, int cols, int frame) { this.data = data; this.rows = rows; this.cols = cols; this.frame = frame; msg = null; invalidate(); }
    void error(String m) { msg = m; invalidate(); }

    @Override protected void onMeasure(int w, int h) { int s = MeasureSpec.getSize(w); setMeasuredDimension(s, s); }

    @Override protected void onDraw(Canvas c) {
        boolean dark = GraphView.dark;
        c.drawColor(dark ? Color.rgb(24,26,31) : Color.WHITE);
        int pad = (int) (26 * d), size = getWidth() - 2 * pad;
        p.setTextSize(14 * d);
        if (data != null && rows > 0 && cols > 0 && data.length == rows * cols) {
            Bitmap b = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
                float v = data[y * cols + x]; int col;
                if (v < 0) col = dark ? Color.rgb(40,43,50) : Color.rgb(225,228,233);
                else { v = Math.min(1f, v); col = Color.rgb((int) (220 + (60 - 220) * v), (int) (50 + (150 - 50) * v), (int) (50 + (235 - 50) * v)); }
                b.setPixel(x, y, col);
            }
            c.drawBitmap(b, new Rect(0, 0, cols, rows), new Rect(pad, pad, pad + size, pad + size), null);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1 * d); p.setColor(Color.GRAY);
            c.drawCircle(pad + size / 2f, pad + size / 2f, size / 2f, p);
            c.drawCircle(pad + size / 2f, pad + size / 2f, size / 4f, p);
            c.drawLine(pad + size / 2f, pad, pad + size / 2f, pad + size, p);
            c.drawLine(pad, pad + size / 2f, pad + size, pad + size / 2f, p);
            p.setStyle(Paint.Style.FILL); p.setColor(dark ? Color.WHITE : Color.BLACK);
            if (frame == 1) {
                c.drawText("Пн", pad + size / 2f - 9 * d, pad - 8 * d, p);
                c.drawText("Пд", pad + size / 2f - 9 * d, pad + size + 18 * d, p);
                c.drawText("Зх", 2 * d, pad + size / 2f + 5 * d, p);
                c.drawText("Сх", pad + size + 3 * d, pad + size / 2f + 5 * d, p);
            } else c.drawText("Орієнтація відносно тарілки", 4 * d, 16 * d, p);
        }
        if (msg != null) { p.setStyle(Paint.Style.FILL); p.setColor(Color.GRAY); c.drawText(msg, pad, pad + size / 2f, p); }
    }
}
