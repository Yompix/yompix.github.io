package com.yompix.starlinkmonitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/** Графік швидкості: синя область — завантаження, зелена лінія — віддача. */
final class GraphView extends View {
    static boolean dark = false;
    List<float[]> data = new ArrayList<>();   // {down, up} у Мбіт/с
    int cap = 300;
    String title = "", left = "", right = "";
    boolean mini = false;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    GraphView(Context c, boolean mini) { super(c); this.mini = mini; d = c.getResources().getDisplayMetrics().density; }

    void set(List<float[]> data, int cap, String title) { this.data = data == null ? new ArrayList<>() : data; this.cap = cap; this.title = title; invalidate(); }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        p.setStyle(Paint.Style.FILL); p.setColor(dark ? Color.rgb(22,24,28) : mini ? Color.rgb(250,250,252) : Color.WHITE);
        c.drawRect(0, 0, w, h, p);
        float top = mini ? 2 * d : 22 * d, bottom = mini ? h - 2 * d : h - 20 * d, gh = bottom - top;
        float mx = mini ? 0.5f : 1f;
        for (float[] x : data) mx = Math.max(mx, Math.max(x[0], x[1]));
        if (!mini) { float[] st = {1,2,5,10,20,50,100,200,300,500,1000}; for (float s : st) if (s >= mx) { mx = s; break; } }
        if (!mini) {
            p.setColor(dark ? Color.rgb(40,43,50) : Color.rgb(232,234,238)); p.setStrokeWidth(1 * d);
            for (int k = 1; k < 4; k++) { float y = top + gh * k / 4; c.drawLine(0, y, w, y, p); }
        }
        int n = data.size();
        if (n >= 2) {
            float step = w / (float) (cap - 1), x0 = w - step * (n - 1);
            Path area = new Path(); area.moveTo(x0, bottom);
            for (int i = 0; i < n; i++) area.lineTo(x0 + step * i, bottom - gh * Math.min(data.get(i)[0], mx) / mx);
            area.lineTo(x0 + step * (n - 1), bottom); area.close();
            p.setStyle(Paint.Style.FILL); p.setColor(dark ? Color.rgb(22,48,92) : Color.rgb(205,225,250)); c.drawPath(area, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth((mini ? 1.2f : 2f) * d);
            for (int s = 0; s < 2; s++) {
                Path l = new Path();
                for (int i = 0; i < n; i++) { float x = x0 + step * i, y = bottom - gh * Math.min(data.get(i)[s], mx) / mx; if (i == 0) l.moveTo(x, y); else l.lineTo(x, y); }
                p.setColor(s == 0 ? Color.rgb(61,139,253) : Color.rgb(52,199,120)); c.drawPath(l, p);
            }
        }
        if (mini) return;
        p.setStyle(Paint.Style.FILL); p.setTextSize(12 * d); p.setColor(Color.rgb(110,115,125));
        c.drawText((int) mx + " Мбіт/с", 6 * d, 15 * d, p);
        p.setColor(dark ? Color.rgb(230,232,236) : Color.rgb(25,28,35)); float tw = p.measureText(title); c.drawText(title, w - tw - 6 * d, 15 * d, p);
        p.setColor(Color.rgb(110,115,125));
        c.drawText(left, 6 * d, h - 5 * d, p);
        float rw = p.measureText("зараз"); c.drawText("зараз", w - rw - 6 * d, h - 5 * d, p);
        if (n < 2) { String m = "Збираю дані..."; c.drawText(m, (w - p.measureText(m)) / 2, top + gh / 2, p); }
        p.setColor(Color.rgb(61,139,253)); c.drawText("▼ завантаж.", w / 2 - 95 * d, h - 5 * d, p);
        p.setColor(Color.rgb(52,199,120)); c.drawText("▲ віддача", w / 2 + 5 * d, h - 5 * d, p);
    }
}
