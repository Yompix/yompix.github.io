package com.yompix.starlinkmonitor;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;


/** Транспорт: gRPC-web (тарілка, порт 9201) і gRPC по HTTP/2 без TLS (роутер, порт 9000). */
final class Net {
    // адреса тарілки; можна змінити в налаштуваннях (свій роутер / Bypass)
    static volatile String DISH = "192.168.100.1";
    static volatile String ROUTER = "";   // порожньо = шлюз Wi-Fi
    /** Мережа Wi-Fi: усі запити до тарілки/роутера/ПК йдуть саме через неї, навіть коли ввімкнено мобільний інтернет. */
    /** Тип android.net.Network є лише з Android 5.0, тому зберігаємо як Object і чіпаємо тільки там, де він існує. */
    static volatile Object wifi;
    static java.net.URLConnection open(URL u) throws java.io.IOException { Object w = wifi; return w != null && android.os.Build.VERSION.SDK_INT >= 21 ? Api21.open(w, u) : u.openConnection(); }
    static Socket socket() throws java.io.IOException { Object w = wifi; return w != null && android.os.Build.VERSION.SDK_INT >= 21 ? Api21.socket(w) : new Socket(); }
    @android.annotation.TargetApi(21) static final class Api21 {
        static java.net.URLConnection open(Object w, URL u) throws java.io.IOException { return ((android.net.Network) w).openConnection(u); }
        static Socket socket(Object w) throws java.io.IOException { return ((android.net.Network) w).getSocketFactory().createSocket(); }
    }

    static byte[] grpcWeb(String host, int port, byte[] body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) open(new URL("http://" + host + ":" + port + "/SpaceX.API.Device.Device/Handle"));
        c.setConnectTimeout(2500); c.setReadTimeout(3500);
        c.setRequestMethod("POST"); c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/grpc-web+proto");
        c.setRequestProperty("Accept", "application/grpc-web+proto");
        c.setRequestProperty("X-Grpc-Web", "1");
        try (OutputStream o = c.getOutputStream()) { o.write(body); }
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);
        byte[] data = readAll(c.getInputStream());
        c.disconnect();
        byte[] msg = Proto.unframe(data);
        if (msg == null) throw new Exception("порожня відповідь");
        return msg;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        in.close(); return o.toByteArray();
    }

    // ---------- HTTP/2 (h2c) ----------
    private static byte[] frame(int type, int flags, int stream, byte[] p) {
        int n = p.length; byte[] f = new byte[9 + n];
        f[0] = (byte) (n >>> 16); f[1] = (byte) (n >>> 8); f[2] = (byte) n; f[3] = (byte) type; f[4] = (byte) flags;
        f[5] = (byte) ((stream >>> 24) & 0x7f); f[6] = (byte) (stream >>> 16); f[7] = (byte) (stream >>> 8); f[8] = (byte) stream;
        System.arraycopy(p, 0, f, 9, n); return f;
    }
    private static void lit(ByteArrayOutputStream o, String k, String v) {
        byte[] kb = k.getBytes(Proto.ASCII), vb = v.getBytes(Proto.ASCII);
        o.write(0); o.write(kb.length); o.write(kb, 0, kb.length); o.write(vb.length); o.write(vb, 0, vb.length);
    }
    static byte[] grpcH2c(String host, int port, byte[] grpcFrame) throws Exception {
        try (Socket s = socket()) {
            s.connect(new InetSocketAddress(host, port), 2500);
            s.setSoTimeout(3500);
            OutputStream out = s.getOutputStream();
            DataInputStream in = new DataInputStream(s.getInputStream());
            ByteArrayOutputStream hb = new ByteArrayOutputStream();
            lit(hb, ":method", "POST"); lit(hb, ":scheme", "http");
            lit(hb, ":path", "/SpaceX.API.Device.Device/Handle"); lit(hb, ":authority", host + ":" + port);
            lit(hb, "content-type", "application/grpc"); lit(hb, "te", "trailers");
            ByteArrayOutputStream req = new ByteArrayOutputStream();
            byte[] pre = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".getBytes(Proto.ASCII);
            req.write(pre, 0, pre.length);
            byte[] f1 = frame(4, 0, 0, new byte[0]); req.write(f1, 0, f1.length);
            byte[] f2 = frame(1, 4, 1, hb.toByteArray()); req.write(f2, 0, f2.length);
            byte[] f3 = frame(0, 1, 1, grpcFrame); req.write(f3, 0, f3.length);
            out.write(req.toByteArray()); out.flush();
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            boolean done = false;
            for (int guard = 0; guard < 200 && !done; guard++) {
                byte[] h = new byte[9]; in.readFully(h);
                int len = ((h[0] & 0xff) << 16) | ((h[1] & 0xff) << 8) | (h[2] & 0xff);
                int type = h[3] & 0xff, flags = h[4] & 0xff;
                int sid = ((h[5] & 0x7f) << 24) | ((h[6] & 0xff) << 16) | ((h[7] & 0xff) << 8) | (h[8] & 0xff);
                byte[] p = new byte[len]; in.readFully(p);
                if (type == 4 && (flags & 1) == 0) { out.write(frame(4, 1, 0, new byte[0])); out.flush(); }
                else if (type == 6 && (flags & 1) == 0) { out.write(frame(6, 1, 0, p)); out.flush(); }
                else if (type == 0 && sid == 1) {
                    int off = 0, pad = 0;
                    if ((flags & 8) != 0 && len > 0) { pad = p[0] & 0xff; off = 1; }
                    data.write(p, off, len - off - pad);
                    if (len > 0) {
                        byte[] wu = { (byte) (len >>> 24), (byte) (len >>> 16), (byte) (len >>> 8), (byte) len };
                        out.write(frame(8, 0, 0, wu)); out.write(frame(8, 0, 1, wu)); out.flush();
                    }
                    if ((flags & 1) != 0) done = true;
                }
                else if (type == 1 && sid == 1 && (flags & 1) != 0) done = true;
                else if (type == 3 && sid == 1) throw new Exception("RST_STREAM");
                else if (type == 7) throw new Exception("GOAWAY");
            }
            try { out.write(frame(7, 0, 0, new byte[8])); out.flush(); } catch (Exception ignored) { }
            byte[] msg = Proto.unframe(data.toByteArray());
            if (msg == null) throw new Exception("порожня відповідь");
            return msg;
        }
    }
}
