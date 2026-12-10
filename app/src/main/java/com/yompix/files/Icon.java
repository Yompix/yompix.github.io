package com.yompix.files;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Векторні значки, намальовані кодом (працюють на будь-якому Android, без шрифтів-емодзі). */
class Icon extends View {
    String name; int color;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private final Path path = new Path(); private final RectF r = new RectF();

    Icon(Context c, String name, int color) { super(c); this.name = name; this.color = color; }
    void set(String n, int c) { name = n; color = c; invalidate(); }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight(), s = Math.min(w, h), ox = (w - s) / 2, oy = (h - s) / 2;
        cv.save(); cv.translate(ox, oy); cv.scale(s / 24f, s / 24f);
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.9f); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        path.reset();
        switch (name) {
            case "back": path.moveTo(15, 5); path.lineTo(8, 12); path.lineTo(15, 19); cv.drawPath(path, p); break;
            case "close": cv.drawLine(6, 6, 18, 18, p); cv.drawLine(18, 6, 6, 18, p); break;
            case "search": cv.drawCircle(10.5f, 10.5f, 6, p); cv.drawLine(15, 15, 20, 20, p); break;
            case "sort": cv.drawLine(7, 5, 7, 19, p); path.moveTo(4, 8); path.lineTo(7, 5); path.lineTo(10, 8); cv.drawPath(path, p);
                path.reset(); cv.drawLine(17, 5, 17, 19, p); path.moveTo(14, 16); path.lineTo(17, 19); path.lineTo(20, 16); cv.drawPath(path, p); break;
            case "more": p.setStyle(Paint.Style.FILL); cv.drawCircle(12, 5.5f, 1.8f, p); cv.drawCircle(12, 12, 1.8f, p); cv.drawCircle(12, 18.5f, 1.8f, p); break;
            case "grid": r.set(4, 4, 11, 11); cv.drawRoundRect(r, 1.5f, 1.5f, p); r.set(13, 4, 20, 11); cv.drawRoundRect(r, 1.5f, 1.5f, p); r.set(4, 13, 11, 20); cv.drawRoundRect(r, 1.5f, 1.5f, p); r.set(13, 13, 20, 20); cv.drawRoundRect(r, 1.5f, 1.5f, p); break;
            case "list": cv.drawLine(9, 6, 20, 6, p); cv.drawLine(9, 12, 20, 12, p); cv.drawLine(9, 18, 20, 18, p); p.setStyle(Paint.Style.FILL); cv.drawCircle(5, 6, 1.3f, p); cv.drawCircle(5, 12, 1.3f, p); cv.drawCircle(5, 18, 1.3f, p); break;
            case "folder": p.setStyle(Paint.Style.FILL); path.moveTo(2.5f, 6.5f); path.quadTo(2.5f, 4.5f, 4.5f, 4.5f); path.lineTo(9.5f, 4.5f); path.lineTo(11.5f, 6.5f); path.lineTo(19.5f, 6.5f); path.quadTo(21.5f, 6.5f, 21.5f, 8.5f);
                path.lineTo(21.5f, 18); path.quadTo(21.5f, 20, 19.5f, 20); path.lineTo(4.5f, 20); path.quadTo(2.5f, 20, 2.5f, 18); path.close(); cv.drawPath(path, p); break;
            case "copy": r.set(8, 8, 20, 20); cv.drawRoundRect(r, 2, 2, p); path.moveTo(16, 8); path.lineTo(16, 5.5f); path.quadTo(16, 4, 14.5f, 4); path.lineTo(5.5f, 4); path.quadTo(4, 4, 4, 5.5f); path.lineTo(4, 14.5f); path.quadTo(4, 16, 5.5f, 16); path.lineTo(8, 16); cv.drawPath(path, p); break;
            case "cut": cv.drawCircle(6.5f, 17.5f, 2.8f, p); cv.drawCircle(17.5f, 17.5f, 2.8f, p); cv.drawLine(8.5f, 15.5f, 18, 4, p); cv.drawLine(15.5f, 15.5f, 6, 4, p); break;
            case "delete": path.moveTo(4, 7); path.lineTo(20, 7); cv.drawPath(path, p); path.reset(); path.moveTo(6.5f, 7); path.lineTo(7.5f, 20); path.lineTo(16.5f, 20); path.lineTo(17.5f, 7); cv.drawPath(path, p);
                path.reset(); path.moveTo(9.5f, 7); path.lineTo(9.5f, 4.5f); path.lineTo(14.5f, 4.5f); path.lineTo(14.5f, 7); cv.drawPath(path, p); break;
            case "rename": path.moveTo(4, 20); path.lineTo(8, 19); path.lineTo(19, 8); path.lineTo(16, 5); path.lineTo(5, 16); path.close(); cv.drawPath(path, p); break;
            case "share": cv.drawCircle(17, 5.5f, 2.5f, p); cv.drawCircle(6.5f, 12, 2.5f, p); cv.drawCircle(17, 18.5f, 2.5f, p); cv.drawLine(8.7f, 10.8f, 14.8f, 6.8f, p); cv.drawLine(8.7f, 13.2f, 14.8f, 17.2f, p); break;
            case "paste": r.set(5, 5, 19, 21); cv.drawRoundRect(r, 2, 2, p); r.set(9, 3, 15, 7); cv.drawRoundRect(r, 1.5f, 1.5f, p); break;
            case "check": path.moveTo(5, 12.5f); path.lineTo(10, 17.5f); path.lineTo(19.5f, 7); cv.drawPath(path, p); break;
            case "plus": cv.drawLine(12, 5, 12, 19, p); cv.drawLine(5, 12, 19, 12, p); break;
            case "download": cv.drawLine(12, 4, 12, 15, p); path.moveTo(7, 10.5f); path.lineTo(12, 15.5f); path.lineTo(17, 10.5f); cv.drawPath(path, p); cv.drawLine(5, 20, 19, 20, p); break;
            case "image": r.set(3.5f, 5, 20.5f, 19); cv.drawRoundRect(r, 2, 2, p); cv.drawCircle(9, 10, 1.7f, p); path.moveTo(4, 17); path.lineTo(10, 12.5f); path.lineTo(14, 15.5f); path.lineTo(16.5f, 13.5f); path.lineTo(20, 16.5f); cv.drawPath(path, p); break;
            case "video": r.set(3, 6, 15.5f, 18); cv.drawRoundRect(r, 2, 2, p); path.moveTo(15.5f, 10.5f); path.lineTo(21, 7.5f); path.lineTo(21, 16.5f); path.lineTo(15.5f, 13.5f); cv.drawPath(path, p); break;
            case "audio": cv.drawCircle(7.5f, 17.5f, 2.6f, p); cv.drawCircle(17, 15.5f, 2.6f, p); path.moveTo(10.1f, 17.5f); path.lineTo(10.1f, 5.5f); path.lineTo(19.6f, 3.5f); path.lineTo(19.6f, 15.5f); cv.drawPath(path, p); break;
            case "doc": path.moveTo(6, 3.5f); path.lineTo(14, 3.5f); path.lineTo(19, 8.5f); path.lineTo(19, 20.5f); path.lineTo(6, 20.5f); path.close(); cv.drawPath(path, p); cv.drawLine(9, 12, 16, 12, p); cv.drawLine(9, 15.5f, 16, 15.5f, p); break;
            case "zip": r.set(5, 3.5f, 19, 20.5f); cv.drawRoundRect(r, 2, 2, p); for (int i = 0; i < 4; i++) cv.drawLine(11, 5.5f + i * 2.5f, 13, 5.5f + i * 2.5f, p); r.set(10.5f, 15, 13.5f, 18.5f); cv.drawRect(r, p); break;
            case "apk": path.moveTo(6, 10); path.quadTo(12, 3, 18, 10); path.lineTo(18, 19); path.lineTo(6, 19); path.close(); cv.drawPath(path, p); p.setStyle(Paint.Style.FILL); cv.drawCircle(9.5f, 9.5f, 1, p); cv.drawCircle(14.5f, 9.5f, 1, p); break;
            case "new": cv.drawCircle(12, 12, 8, p); cv.drawLine(12, 7.5f, 12, 12, p); cv.drawLine(12, 12, 15.5f, 14, p); break;
            case "apps": for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) { r.set(4 + i * 6, 4 + j * 6, 8.5f + i * 6, 8.5f + j * 6); cv.drawRoundRect(r, 1.3f, 1.3f, p); } break;
            case "big": r.set(4, 13, 8, 20); cv.drawRect(r, p); r.set(10, 9, 14, 20); cv.drawRect(r, p); r.set(16, 4, 20, 20); cv.drawRect(r, p); break;
            case "bin": path.moveTo(5, 7); path.lineTo(19, 7); cv.drawPath(path, p); path.reset(); path.moveTo(6.5f, 7); path.lineTo(7.5f, 20); path.lineTo(16.5f, 20); path.lineTo(17.5f, 7); cv.drawPath(path, p); path.reset();
                path.moveTo(10, 11); path.lineTo(14, 16); path.moveTo(14, 11); path.lineTo(10, 16); cv.drawPath(path, p); break;
            case "pc": r.set(3, 4.5f, 21, 16); cv.drawRoundRect(r, 2, 2, p); cv.drawLine(8, 20, 16, 20, p); cv.drawLine(12, 16, 12, 20, p); break;
            case "star": path.moveTo(12, 3.5f); path.lineTo(14.6f, 9); path.lineTo(20.5f, 9.6f); path.lineTo(16, 13.6f); path.lineTo(17.3f, 19.5f); path.lineTo(12, 16.5f); path.lineTo(6.7f, 19.5f); path.lineTo(8, 13.6f); path.lineTo(3.5f, 9.6f); path.lineTo(9.4f, 9); path.close(); cv.drawPath(path, p); break;
            case "phone": r.set(7, 2.5f, 17, 21.5f); cv.drawRoundRect(r, 2.5f, 2.5f, p); cv.drawLine(11, 18.5f, 13, 18.5f, p); break;
            case "sd": path.moveTo(8, 3); path.lineTo(18, 3); path.lineTo(18, 21); path.lineTo(6, 21); path.lineTo(6, 6); path.close(); cv.drawPath(path, p); cv.drawLine(10, 6, 10, 9, p); cv.drawLine(13, 6, 13, 9, p); cv.drawLine(16, 6, 16, 9, p); break;
            case "info": cv.drawCircle(12, 12, 8.5f, p); cv.drawLine(12, 11, 12, 16.5f, p); p.setStyle(Paint.Style.FILL); cv.drawCircle(12, 7.8f, 1.1f, p); break;
            case "restore": path.moveTo(5, 12); path.quadTo(5, 5, 12, 5); path.quadTo(19, 5, 19, 12); path.quadTo(19, 19, 12, 19); cv.drawPath(path, p); path.reset(); path.moveTo(2.5f, 9.5f); path.lineTo(5, 12.5f); path.lineTo(7.5f, 9.5f); cv.drawPath(path, p); break;
            case "play": p.setStyle(Paint.Style.FILL); path.moveTo(8, 5); path.lineTo(19, 12); path.lineTo(8, 19); path.close(); cv.drawPath(path, p); break;
            case "pause": p.setStyle(Paint.Style.FILL); r.set(7, 5, 10.5f, 19); cv.drawRoundRect(r, 1, 1, p); r.set(13.5f, 5, 17, 19); cv.drawRoundRect(r, 1, 1, p); break;
            case "save": path.moveTo(5, 4); path.lineTo(16, 4); path.lineTo(20, 8); path.lineTo(20, 20); path.lineTo(4, 20); path.lineTo(4, 5); cv.drawPath(path, p); r.set(8, 13, 16, 20); cv.drawRect(r, p); break;
            default: cv.drawCircle(12, 12, 7, p);
        }
        cv.restore();
    }
}
