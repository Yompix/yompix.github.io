package com.yompix.starlinkmonitor;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Блокування пристрою на роутері Starlink.
 * 1) читаємо налаштування (wifi_get_config = 3009);
 * 2) записи інших пристроїв повертаємо БАЙТ У БАЙТ, змінюємо лише розклад блокування цільового;
 * 3) записуємо (wifi_set_config = 3001, client_configs = 74, apply_client_configs = 1089).
 * Розклад: WeeklyBlockSchedule(5){ BlockRange(1){ start_minutes(1)=0, end_minutes(2)=10080 } } — увесь тиждень.
 */
final class Block {
    static final class RawF { int fn, wt; long v; byte[] val; byte[] raw; }

    static List<RawF> fields(byte[] s) {
        List<RawF> out = new ArrayList<>(); int[] i = {0};
        while (i[0] < s.length) {
            int st = i[0]; long key = var(s, i);
            RawF f = new RawF(); f.fn = (int) (key >>> 3); f.wt = (int) (key & 7);
            if (f.wt == 0) f.v = var(s, i);
            else if (f.wt == 1) { if (i[0] + 8 > s.length) throw new IllegalArgumentException(); i[0] += 8; }
            else if (f.wt == 5) { if (i[0] + 4 > s.length) throw new IllegalArgumentException(); i[0] += 4; }
            else if (f.wt == 2) { long n = var(s, i); if (n < 0 || i[0] + n > s.length) throw new IllegalArgumentException(); f.val = slice(s, i[0], (int) n); i[0] += (int) n; }
            else throw new IllegalArgumentException("wire type");
            f.raw = slice(s, st, i[0] - st); out.add(f);
        }
        return out;
    }
    private static long var(byte[] s, int[] i) { long o = 0; int sh = 0; while (i[0] < s.length && sh < 64) { int c = s[i[0]++] & 0xff; o |= (long) (c & 0x7f) << sh; if ((c & 0x80) == 0) return o; sh += 7; } throw new IllegalArgumentException("var"); }
    private static byte[] slice(byte[] s, int a, int n) { byte[] b = new byte[n]; System.arraycopy(s, a, b, 0, n); return b; }
    private static RawF first(List<RawF> l, int fn) { for (RawF f : l) if (f.fn == fn) return f; return null; }
    private static void pv(ByteArrayOutputStream o, long v) { while ((v & ~0x7fL) != 0) { o.write((int) ((v & 0x7f) | 0x80)); v >>>= 7; } o.write((int) v); }
    static byte[] fld(int fn, byte[] b) { ByteArrayOutputStream o = new ByteArrayOutputStream(); pv(o, ((long) fn << 3) | 2); pv(o, b.length); o.write(b, 0, b.length); return o.toByteArray(); }
    static byte[] fvar(int fn, long v) { ByteArrayOutputStream o = new ByteArrayOutputStream(); pv(o, (long) fn << 3); pv(o, v); return o.toByteArray(); }
    static byte[] cat(byte[]... parts) { ByteArrayOutputStream o = new ByteArrayOutputStream(); for (byte[] p : parts) o.write(p, 0, p.length); return o.toByteArray(); }
    static byte[] frame(byte[] r) { return cat(new byte[]{ 0, (byte) (r.length >>> 24), (byte) (r.length >>> 16), (byte) (r.length >>> 8), (byte) r.length }, r); }

    static byte[] getConfigRequest() { return frame(cat(fvar(1, 1), fld(3009, new byte[0]))); }
    static byte[] setConfigRequest(byte[] configs) { return frame(cat(fvar(1, 1), fld(3001, fld(1, cat(configs, fvar(1089, 1)))))); }

    static byte[] wifiConfigFrom(byte[] resp, int respField) {
        RawF r = first(fields(resp), respField); if (r == null) return null;
        RawF c = first(fields(r.val), 1); return c == null ? new byte[0] : c.val;
    }
    private static boolean isTarget(List<RawF> cc, long clientId, String mac) {
        RawF id = first(cc, 1), m = first(cc, 2);
        return (clientId != 0 && id != null && id.v == clientId) || (mac != null && !mac.isEmpty() && m != null && mac.equals(new String(m.val, StandardCharsets.UTF_8)));
    }
    /** Новий список client_configs або null, якщо міняти нічого не треба. */
    static byte[] buildClientConfigs(byte[] wifiConfig, long clientId, String mac, boolean block) {
        byte[] schedule = fld(5, fld(1, cat(fvar(1, 0), fvar(2, 10080))));
        boolean found = false, changed = false;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (RawF f : fields(wifiConfig)) {
            if (f.fn != 74 || f.wt != 2) continue;
            List<RawF> cc = fields(f.val);
            if (!isTarget(cc, clientId, mac)) { out.write(f.raw, 0, f.raw.length); continue; }   // чужий запис — байт у байт
            found = true;
            boolean had = first(cc, 5) != null;
            ByteArrayOutputStream rb = new ByteArrayOutputStream();
            for (RawF x : cc) if (x.fn != 5) rb.write(x.raw, 0, x.raw.length);
            if (block) rb.write(schedule, 0, schedule.length);
            if (block != had) changed = true;
            byte[] e = fld(74, rb.toByteArray()); out.write(e, 0, e.length);
        }
        if (!found && block) {
            byte[] id = clientId != 0 ? fvar(1, clientId) : new byte[0];
            byte[] m = mac != null && !mac.isEmpty() ? fld(2, mac.getBytes(StandardCharsets.UTF_8)) : new byte[0];
            if (id.length + m.length == 0) throw new IllegalArgumentException("немає ідентифікатора пристрою");
            byte[] e = fld(74, cat(id, m, schedule)); out.write(e, 0, e.length); changed = true;
        }
        return changed ? out.toByteArray() : null;
    }
    static int isBlockedIn(byte[] wifiConfig, long clientId, String mac) {
        for (RawF f : fields(wifiConfig)) { if (f.fn != 74) continue; List<RawF> cc = fields(f.val); if (isTarget(cc, clientId, mac)) return first(cc, 5) != null ? 1 : 0; }
        return 0;
    }

    /** Виконати блокування через роутер (gateway:9000). Повертає текст для користувача. */
    static String apply(String gw, long clientId, boolean block) {
        if (clientId == 0) return "Роутер не повідомив ідентифікатор цього пристрою — блокування неможливе.";
        byte[] wc;
        try { wc = wifiConfigFrom(Net.grpcH2c(gw, 9000, getConfigRequest()), 3009); }
        catch (Exception e) { return "Не вдалося прочитати налаштування роутера (" + e.getMessage() + "). Нічого не змінено."; }
        if (wc == null) return "Роутер не віддав налаштування. Нічого не змінено.";
        byte[] cfgs;
        try { cfgs = buildClientConfigs(wc, clientId, null, block); }
        catch (Exception e) { return "Нічого не змінено: незрозумілі налаштування роутера."; }
        if (cfgs == null) return block ? "Пристрій уже заблокований." : "Пристрій і так не заблокований.";
        byte[] resp;
        try { resp = Net.grpcH2c(gw, 9000, setConfigRequest(cfgs)); }
        catch (Exception e) { return "Роутер не дозволив змінити налаштування (" + e.getMessage() + "). Схоже, для цього потрібен вхід в акаунт — скористайтеся застосунком Starlink. Нічого не змінено."; }
        try {
            byte[] up = wifiConfigFrom(resp, 3001);
            if (up != null && isBlockedIn(up, clientId, null) == (block ? 1 : 0))
                return block ? "Готово: пристрій заблоковано. Він не матиме інтернету, поки ви його не розблокуєте." : "Готово: пристрій розблоковано.";
        } catch (Exception ignored) { }
        return "Роутер прийняв команду, але не підтвердив зміну. Перевірте стан пристрою за хвилину.";
    }
}
