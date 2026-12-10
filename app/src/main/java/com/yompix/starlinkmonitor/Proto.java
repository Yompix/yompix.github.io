package com.yompix.starlinkmonitor;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Мінімальний protobuf: розбір у поля та побудова запитів Starlink. */
final class Proto {
    static final java.nio.charset.Charset UTF8 = java.nio.charset.Charset.forName("UTF-8"), ASCII = java.nio.charset.Charset.forName("US-ASCII");
    static final class F { int wt; long v; byte[] b; }
    final Map<Integer, List<F>> m = new HashMap<>();

    static Proto parse(byte[] s) {
        Proto p = new Proto();
        if (s == null) return p;
        int[] i = {0};
        try {
            while (i[0] < s.length) {
                long key = var(s, i);
                F f = new F(); f.wt = (int) (key & 7); int fn = (int) (key >>> 3);
                if (f.wt == 0) f.v = var(s, i);
                else if (f.wt == 1) { f.v = ByteBuffer.wrap(s, i[0], 8).order(ByteOrder.LITTLE_ENDIAN).getLong(); i[0] += 8; }
                else if (f.wt == 5) { f.v = ByteBuffer.wrap(s, i[0], 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xffffffffL; i[0] += 4; }
                else if (f.wt == 2) { int n = (int) var(s, i); if (n < 0 || i[0] + n > s.length) break; f.b = new byte[n]; System.arraycopy(s, i[0], f.b, 0, n); i[0] += n; }
                else break;
                { List<F> l = p.m.get(fn); if (l == null) { l = new ArrayList<>(); p.m.put(fn, l); } l.add(f); }
            }
        } catch (RuntimeException ignored) { }
        return p;
    }
    private static long var(byte[] s, int[] i) {
        long out = 0; int sh = 0;
        while (i[0] < s.length && sh < 64) { int c = s[i[0]++] & 0xff; out |= (long) (c & 0x7f) << sh; if ((c & 0x80) == 0) return out; sh += 7; }
        throw new RuntimeException("var");
    }
    F get(int f) { List<F> l = m.get(f); return l == null || l.isEmpty() ? null : l.get(0); }
    List<F> all(int f) { List<F> l = m.get(f); return l == null ? new ArrayList<>() : l; }
    boolean has(int f) { return get(f) != null; }
    Proto msg(int f) { F x = get(f); return x != null && x.wt == 2 ? parse(x.b) : null; }
    long u(int f) { F x = get(f); return x == null ? 0 : x.v; }
    float fl(int f) { F x = get(f); return x == null ? Float.NaN : Float.intBitsToFloat((int) x.v); }
    String s(int f) { F x = get(f); return x == null || x.b == null ? "" : new String(x.b, UTF8); }
    byte[] bytes(int f) { F x = get(f); return x == null ? null : x.b; }

    // ---------- запити ----------
    // БЕЗПЕКА: дозволені лише get_status (1004), wifi_get_clients (3002), dish_get_obstruction_map (2008) і dish_inhibit_gps (2014).
    // (1001 = reboot — ніколи не надсилається.) Номери звірено з описами протоколу, отриманими з самої тарілки.
    static final int REQ_GET_STATUS = 1004, REQ_WIFI_GET_CLIENTS = 3002, REQ_INHIBIT_GPS = 2014, REQ_OBSTRUCTION_MAP = 2008;

    private static void putVar(ByteArrayOutputStream o, long v) { while ((v & ~0x7fL) != 0) { o.write((int) ((v & 0x7f) | 0x80)); v >>>= 7; } o.write((int) v); }
    private static byte[] frame(byte[] r) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0); o.write(r.length >>> 24); o.write(r.length >>> 16); o.write(r.length >>> 8); o.write(r.length);
        o.write(r, 0, r.length); return o.toByteArray();
    }
    static byte[] request(int field) {
        if (field != REQ_GET_STATUS && field != REQ_WIFI_GET_CLIENTS && field != REQ_OBSTRUCTION_MAP) throw new IllegalArgumentException("заборонена команда");
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        putVar(r, (1 << 3)); putVar(r, 1);
        putVar(r, ((long) field << 3) | 2); putVar(r, 0);
        return frame(r.toByteArray());
    }
    // Загальний запит Request { id=1, <field> = <inner> }
    static byte[] cmd(int field, byte[] inner) {
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        putVar(r, (1 << 3)); putVar(r, 1);
        putVar(r, ((long) field << 3) | 2); putVar(r, inner.length); r.write(inner, 0, inner.length);
        return frame(r.toByteArray());
    }
    // Перезавантаження: reboot = 1001 {}. Лише кнопкою з подвійним підтвердженням.
    static final int REQ_REBOOT = 1001;
    static byte[] reboot() { return cmd(REQ_REBOOT, new byte[0]); }
    // Випромінювання: dish_inhibit_rf = 2026 { inhibit_rf(1) }. Лише з подвійним підтвердженням.
    static final int REQ_INHIBIT_RF = 2026;
    static byte[] inhibitRf(boolean on) { return cmd(REQ_INHIBIT_RF, on ? new byte[]{ 0x08, 0x01 } : new byte[0]); }
    // Налаштування тарілки: dish_set_config = 2010 { dish_config(1) = { поле, apply_поле = true } }
    static final int REQ_SET_CONFIG = 2010;
    private static byte[] setCfg(int field, long value) {
        ByteArrayOutputStream c = new ByteArrayOutputStream();
        if (value != 0) { putVar(c, ((long) field << 3)); putVar(c, value); }
        putVar(c, ((long) (field * 1000 + 1) << 3)); putVar(c, 1);
        byte[] cb = c.toByteArray(); ByteArrayOutputStream in = new ByteArrayOutputStream();
        putVar(in, (1 << 3) | 2); putVar(in, cb.length); in.write(cb, 0, cb.length);
        return cmd(REQ_SET_CONFIG, in.toByteArray());
    }
    static byte[] setUpdateHour(int h) { return setCfg(9, h); }          // swupdate_reboot_hour = 9, apply = 9001
    static byte[] setDeferral(boolean on) { return setCfg(7, on ? 1 : 0); }  // swupdate_three_day_deferral_enabled = 7, apply = 7001
    static byte[] inhibitGps(boolean inhibit) {
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        putVar(r, (1 << 3)); putVar(r, 1);
        putVar(r, ((long) REQ_INHIBIT_GPS << 3) | 2); putVar(r, 2);
        putVar(r, (1 << 3)); putVar(r, inhibit ? 1 : 0);
        return frame(r.toByteArray());
    }
    // Скласти / розкласти тарілку: dish_stow = 2002 { unstow(1) }. Лише після підтвердження користувача.
    static final int REQ_STOW = 2002;
    static byte[] stow(boolean unstow) {
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        putVar(r, (1 << 3)); putVar(r, 1);
        putVar(r, ((long) REQ_STOW << 3) | 2);
        if (unstow) { putVar(r, 2); putVar(r, (1 << 3)); putVar(r, 1); } else putVar(r, 0);
        return frame(r.toByteArray());
    }
    /** Витягнути перше повідомлення з gRPC-кадрів (5 байт префікса). */
    static byte[] unframe(byte[] data) {
        int i = 0;
        while (data != null && i + 5 <= data.length) {
            int flag = data[i] & 0xff;
            int n = ((data[i + 1] & 0xff) << 24) | ((data[i + 2] & 0xff) << 16) | ((data[i + 3] & 0xff) << 8) | (data[i + 4] & 0xff);
            if (n < 0 || i + 5 + n > data.length) break;
            if ((flag & 0x80) == 0) { byte[] m = new byte[n]; System.arraycopy(data, i + 5, m, 0, n); return m; }
            i += 5 + n;
        }
        return null;
    }
}
