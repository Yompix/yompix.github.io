package com.yompix.files;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/** «Доступ з ПК»: проста веб-сторінка у домашній мережі. Лише локальні адреси і лише з кодом доступу. */
final class Web {
    static final int PORT = 8080;
    private static final Charset U = Charset.forName("UTF-8");
    private final File root; final String key; private volatile ServerSocket ss; private volatile boolean run;

    Web(File root) { this.root = root; this.key = String.valueOf(1000 + new java.util.Random().nextInt(9000)); }

    boolean start() {
        try { ss = new ServerSocket(PORT); } catch (IOException e) { return false; }
        run = true;
        new Thread(() -> {
            while (run) {
                try { final Socket c = ss.accept(); new Thread(() -> handle(c)).start(); } catch (IOException e) { if (!run) break; }
            }
        }, "web").start();
        return true;
    }
    void stop() { run = false; try { if (ss != null) ss.close(); } catch (IOException ignored) { } }
    boolean running() { return run; }

    private static boolean lan(Socket c) {
        byte[] a = c.getInetAddress().getAddress(); if (a.length != 4) return false;
        int o1 = a[0] & 255, o2 = a[1] & 255;
        return o1 == 192 && o2 == 168 || o1 == 10 || o1 == 172 && o2 >= 16 && o2 <= 31;
    }
    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }
    private static String enc(String s) { try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; } }
    private static String dec(String s) { try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; } }
    private static String param(String q, String k) {
        if (q == null) return null;
        for (String kv : q.split("&")) { int i = kv.indexOf('='); if (i > 0 && kv.substring(0, i).equals(k)) return dec(kv.substring(i + 1)); }
        return null;
    }
    private File safe(String p) throws IOException {
        File f = p == null || p.isEmpty() ? root : new File(p);
        String rp = root.getCanonicalPath(), fp = f.getCanonicalPath();
        if (!fp.equals(rp) && !fp.startsWith(rp + "/")) return root;   // лише в межах пам'яті телефона
        return f;
    }

    private void handle(Socket c) {
        try (Socket s = c) {
            s.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(s.getInputStream()); OutputStream out = s.getOutputStream();
            String head = readHead(in); if (head == null) return;
            String first = head.split("\r\n")[0]; String[] parts = first.split(" ");
            if (parts.length < 2) return;
            String method = parts[0], target = parts[1], path = target, query = null;
            int qi = target.indexOf('?'); if (qi >= 0) { path = target.substring(0, qi); query = target.substring(qi + 1); }
            if (!lan(s)) { send(out, "403 Forbidden", "text/plain", "Лише з домашньої мережі".getBytes(U), null); return; }
            String cookie = header(head, "cookie"); boolean authed = cookie != null && cookie.contains("fk=" + key);
            String k = param(query, "k");
            if (!authed && key.equals(k)) { authed = true; send(out, "302 Found", "text/plain", new byte[0], "Location: /\r\nSet-Cookie: fk=" + key + "; Path=/; HttpOnly\r\n"); return; }
            if (!authed) { send(out, "401 Unauthorized", "text/html; charset=utf-8", page("Потрібен код", "<p>Відкрийте адресу з кодом, яку показує застосунок «Файли» на телефоні.</p>").getBytes(U), null); return; }

            if (method.equals("GET") && path.equals("/dl")) {
                File f = safe(param(query, "p"));
                if (!f.isFile()) { send(out, "404 Not Found", "text/plain", "Немає файлу".getBytes(U), null); return; }
                String h = "HTTP/1.1 200 OK\r\nContent-Type: " + FP.mime(f).replace("*/*", "application/octet-stream") + "\r\nContent-Length: " + f.length()
                    + "\r\nContent-Disposition: attachment; filename*=UTF-8''" + enc(f.getName()).replace("+", "%20") + "\r\nConnection: close\r\n\r\n";
                out.write(h.getBytes(U));
                try (InputStream fi = new BufferedInputStream(new FileInputStream(f))) { byte[] b = new byte[1 << 16]; int n; while ((n = fi.read(b)) > 0) out.write(b, 0, n); }
                out.flush(); return;
            }
            if (method.equals("POST") && path.equals("/up")) {
                File dir = safe(param(query, "p")); if (!dir.isDirectory()) dir = root;
                String ct = header(head, "content-type"); long len = Long.parseLong(header(head, "content-length") == null ? "0" : header(head, "content-length").trim());
                int bi = ct == null ? -1 : ct.indexOf("boundary=");
                if (bi < 0) { send(out, "400 Bad Request", "text/plain", "Немає файлу".getBytes(U), null); return; }
                String saved = receiveMultipart(in, ("--" + ct.substring(bi + 9).replace("\"", "")).getBytes(U), len, dir);
                send(out, "303 See Other", "text/plain", new byte[0], "Location: /?p=" + enc(dir.getAbsolutePath()) + "&ok=" + enc(saved) + "\r\n");
                return;
            }
            if (method.equals("GET") && path.equals("/mkdir")) {
                File dir = safe(param(query, "p")); String n = param(query, "n");
                if (n != null && !n.trim().isEmpty() && !n.contains("/")) new File(dir, n.trim()).mkdirs();
                send(out, "303 See Other", "text/plain", new byte[0], "Location: /?p=" + enc(dir.getAbsolutePath()) + "\r\n"); return;
            }
            File dir = safe(param(query, "p")); if (!dir.isDirectory()) dir = root;
            send(out, "200 OK", "text/html; charset=utf-8", listing(dir, param(query, "ok")).getBytes(U), null);
        } catch (Exception ignored) { }
    }

    private String listing(File dir, String ok) throws IOException {
        File[] k = dir.listFiles(); if (k == null) k = new File[0];
        Arrays.sort(k, (a, b) -> a.isDirectory() != b.isDirectory() ? (a.isDirectory() ? -1 : 1) : a.getName().compareToIgnoreCase(b.getName()));
        SimpleDateFormat df = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US);
        StringBuilder sb = new StringBuilder();
        String rel = dir.getAbsolutePath().substring(Math.min(dir.getAbsolutePath().length(), root.getAbsolutePath().length()));
        sb.append("<div class=bar><a href='/'>Пам'ять телефона</a>");
        String acc = root.getAbsolutePath();
        for (String part : rel.split("/")) { if (part.isEmpty()) continue; acc += "/" + part; sb.append(" / <a href='/?p=").append(enc(acc)).append("'>").append(esc(part)).append("</a>"); }
        sb.append("</div>");
        if (ok != null) sb.append("<p class=ok>Завантажено: ").append(esc(ok)).append("</p>");
        sb.append("<form class=up method=post enctype='multipart/form-data' action='/up?p=").append(enc(dir.getAbsolutePath())).append("'><input type=file name=f multiple required> <button>Завантажити на телефон</button></form>");
        sb.append("<form class=up action='/mkdir'><input type=hidden name=p value=\"").append(esc(dir.getAbsolutePath())).append("\"><input name=n placeholder='Нова папка'> <button>Створити</button></form>");
        sb.append("<table>");
        if (!dir.getCanonicalPath().equals(root.getCanonicalPath()) && dir.getParentFile() != null) sb.append("<tr><td><a href='/?p=").append(enc(dir.getParentFile().getAbsolutePath())).append("'>⬑ Назад</a></td><td></td><td></td></tr>");
        for (File f : k) {
            if (f.getName().startsWith(".")) continue;
            String p = enc(f.getAbsolutePath());
            if (f.isDirectory()) sb.append("<tr><td>📁 <a href='/?p=").append(p).append("'>").append(esc(f.getName())).append("</a></td><td></td><td>").append(df.format(new Date(f.lastModified()))).append("</td></tr>");
            else sb.append("<tr><td>📄 <a href='/dl?p=").append(p).append("'>").append(esc(f.getName())).append("</a></td><td>").append(Ops.size(f.length())).append("</td><td>").append(df.format(new Date(f.lastModified()))).append("</td></tr>");
        }
        sb.append("</table>");
        return page(dir.getName().isEmpty() ? "Файли" : dir.getName(), sb.toString());
    }
    private static String page(String title, String body) {
        return "<!doctype html><html lang=uk><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>" + esc(title) + " — Файли</title><style>"
            + "body{background:#0b0d10;color:#eef1f4;font:15px/1.5 system-ui,sans-serif;margin:0;padding:22px;max-width:1000px;margin:auto}a{color:#7fb2ff;text-decoration:none}a:hover{text-decoration:underline}"
            + ".bar{font-size:18px;margin-bottom:14px}table{width:100%;border-collapse:collapse}td{padding:9px 8px;border-bottom:1px solid #22262c}td:nth-child(2),td:nth-child(3){color:#8a9099;white-space:nowrap;text-align:right}"
            + ".up{margin:0 0 12px;display:flex;gap:8px;flex-wrap:wrap}input,button{font:inherit;color:inherit;background:#15181d;border:1px solid #2a2f36;border-radius:8px;padding:7px 10px}button{background:#5b9bff;border:0;color:#000;cursor:pointer}.ok{color:#4fd1a5}"
            + "</style><h1 style='font-weight:500;font-size:22px'>Файли · телефон</h1>" + body + "</html>";
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); int c, st = 0;
        while ((c = in.read()) >= 0) { b.write(c); st = (c == '\r' && (st == 0 || st == 2)) ? st + 1 : (c == '\n' && (st == 1 || st == 3)) ? st + 1 : 0; if (st == 4) break; if (b.size() > 16384) return null; }
        return b.size() == 0 ? null : new String(b.toByteArray(), U);
    }
    private static String header(String head, String name) {
        for (String l : head.split("\r\n")) { int i = l.indexOf(':'); if (i > 0 && l.substring(0, i).trim().equalsIgnoreCase(name)) return l.substring(i + 1).trim(); }
        return null;
    }
    private static void send(OutputStream out, String status, String type, byte[] body, String extra) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\n" + (extra == null ? "" : extra) + "Connection: close\r\n\r\n").getBytes(U));
        out.write(body); out.flush();
    }
    /** Розбір multipart/form-data потоком (файли будь-якого розміру), повертає імена збережених файлів */
    private static String receiveMultipart(InputStream in, byte[] boundary, long len, File dir) throws IOException {
        StringBuilder names = new StringBuilder();
        byte[] delim = new byte[boundary.length + 2]; delim[0] = '\r'; delim[1] = '\n'; System.arraycopy(boundary, 0, delim, 2, boundary.length);
        // пропускаємо перший роздільник
        readUntil(in, boundary, null);
        while (true) {
            int a = in.read(), b = in.read(); if (a == '-' && b == '-') break;   // кінець
            String ph = readHead(in); if (ph == null) break;
            String disp = header(ph, "content-disposition"), fn = null;
            if (disp != null) { int i = disp.indexOf("filename=\""); if (i >= 0) { int e = disp.indexOf('"', i + 10); fn = disp.substring(i + 10, e); } }
            if (fn != null) fn = new File(fn.replace('\\', '/')).getName();
            if (fn == null || fn.isEmpty()) { readUntil(in, delim, null); continue; }
            File out = Ops.free(dir, fn);
            try (OutputStream o = new java.io.BufferedOutputStream(new FileOutputStream(out))) { readUntil(in, delim, o); }
            if (names.length() > 0) names.append(", "); names.append(out.getName());
        }
        return names.toString();
    }
    /** Читає до роздільника (потоковий KMP); усе до нього пише в out (якщо є) */
    static void readUntil(InputStream in, byte[] d, OutputStream out) throws IOException {
        int[] f = new int[d.length];
        for (int i = 1, k = 0; i < d.length; i++) { while (k > 0 && d[i] != d[k]) k = f[k - 1]; if (d[i] == d[k]) k++; f[i] = k; }
        int m = 0, c;
        while ((c = in.read()) >= 0) {
            byte x = (byte) c;
            while (m > 0 && x != d[m]) { int nm = f[m - 1]; if (out != null) out.write(d, 0, m - nm); m = nm; }
            if (x == d[m]) { if (++m == d.length) return; }
            else if (out != null) out.write(c);
        }
        if (out != null && m > 0) out.write(d, 0, m);
    }
}
