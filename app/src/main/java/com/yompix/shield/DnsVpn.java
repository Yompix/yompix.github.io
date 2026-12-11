package com.yompix.shield;

import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Шифрування DNS: усі запити «яка адреса в сайту» йдуть зашифровано (DNS через HTTPS) до Cloudflare.
 *  Через тунель іде ТІЛЬКИ DNS — решта інтернету працює як звичайно, тож нічого не гальмує. */
public class DnsVpn extends VpnService {
    static final String FAKE_DNS = "10.111.222.53";
    static volatile boolean running = false;
    static volatile long queries = 0, failed = 0;
    static volatile String last = "";
    private ParcelFileDescriptor tun;
    private Thread loop;
    private ExecutorService pool;

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && "stop".equals(i.getAction())) { stopAll(); stopSelf(); return START_NOT_STICKY; }
        if (running) return START_STICKY;
        try {
            Builder b = new Builder();
            b.setSession("Захист: шифрування DNS");
            b.addAddress("10.111.222.1", 32);
            b.addDnsServer(FAKE_DNS);
            b.addRoute(FAKE_DNS, 32);          // у тунель потрапляє лише DNS
            b.setMtu(1500);
            tun = b.establish();
            if (tun == null) { stopSelf(); return START_NOT_STICKY; }
        } catch (Exception e) { last = "Не вдалося запустити: " + e.getMessage(); stopSelf(); return START_NOT_STICKY; }
        running = true; queries = 0; failed = 0;
        pool = Executors.newFixedThreadPool(4);
        final FileInputStream in = new FileInputStream(tun.getFileDescriptor());
        final FileOutputStream out = new FileOutputStream(tun.getFileDescriptor());
        loop = new Thread(() -> {
            byte[] buf = new byte[32767];
            while (running) {
                try {
                    int n = in.read(buf); if (n <= 0) { Thread.sleep(20); continue; }
                    final byte[] p = new byte[n]; System.arraycopy(buf, 0, p, 0, n);
                    if ((p[0] >> 4) != 4 || p[9] != 17) continue;              // лише IPv4 / UDP
                    int ihl = (p[0] & 15) * 4; if (n < ihl + 8) continue;
                    int dport = ((p[ihl + 2] & 255) << 8) | (p[ihl + 3] & 255); if (dport != 53) continue;
                    pool.execute(() -> answer(p, ihl, out));
                } catch (Exception e) { if (!running) break; }
            }
        }, "dns-loop");
        loop.start();
        return START_STICKY;
    }

    private void answer(byte[] p, int ihl, FileOutputStream out) {
        int udpLen = ((p[ihl + 4] & 255) << 8) | (p[ihl + 5] & 255);
        int qlen = Math.min(udpLen - 8, p.length - ihl - 8); if (qlen <= 12) return;
        byte[] q = new byte[qlen]; System.arraycopy(p, ihl + 8, q, 0, qlen);
        byte[] r = null;
        String[] servers = MainActivity.safeDns(this) ? new String[]{ "1.1.1.2", "1.0.0.2" } : new String[]{ "1.1.1.1", "1.0.0.1" };
        for (String s : servers) { try { r = doh(s, q); if (r != null) break; } catch (Exception e) { last = e.getClass().getSimpleName(); } }
        if (r == null) { failed++; return; }
        queries++;
        // відповідь назад у тунель: міняємо місцями адреси й порти
        int total = 20 + 8 + r.length; byte[] o = new byte[total];
        o[0] = 0x45; o[2] = (byte) (total >> 8); o[3] = (byte) total; o[6] = 0x40; o[8] = 64; o[9] = 17;
        System.arraycopy(p, 16, o, 12, 4); System.arraycopy(p, 12, o, 16, 4);
        int sum = 0; for (int i = 0; i < 20; i += 2) sum += ((o[i] & 255) << 8) | (o[i + 1] & 255);
        while ((sum >> 16) != 0) sum = (sum & 0xFFFF) + (sum >> 16);
        sum = ~sum; o[10] = (byte) (sum >> 8); o[11] = (byte) sum;
        o[20] = p[ihl + 2]; o[21] = p[ihl + 3]; o[22] = p[ihl]; o[23] = p[ihl + 1];
        int ul = 8 + r.length; o[24] = (byte) (ul >> 8); o[25] = (byte) ul;   // контрольна сума UDP = 0 (для IPv4 дозволено)
        System.arraycopy(r, 0, o, 28, r.length);
        synchronized (this) { try { out.write(o); } catch (IOException ignored) { } }
    }

    static byte[] doh(String ip, byte[] q) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("https://" + ip + "/dns-query").openConnection();
        if (Build.VERSION.SDK_INT < 21 && c instanceof HttpsURLConnection) ((HttpsURLConnection) c).setSSLSocketFactory(Tls12.get());
        c.setConnectTimeout(4000); c.setReadTimeout(5000); c.setDoOutput(true); c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/dns-message"); c.setRequestProperty("Accept", "application/dns-message");
        OutputStream os = c.getOutputStream(); os.write(q); os.close();
        if (c.getResponseCode() != 200) { c.disconnect(); return null; }
        InputStream is = c.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
        while ((n = is.read(b)) > 0) bo.write(b, 0, n); is.close();
        return bo.toByteArray();
    }

    private void stopAll() {
        running = false;
        try { if (tun != null) tun.close(); } catch (IOException ignored) { }
        tun = null; if (pool != null) pool.shutdownNow();
    }
    @Override public void onRevoke() { stopAll(); super.onRevoke(); }
    @Override public void onDestroy() { stopAll(); super.onDestroy(); }

    /** На Android 4.1–4.4 TLS 1.2 є, але вимкнений — вмикаємо, бо без нього Cloudflare не відповість. */
    static final class Tls12 extends SSLSocketFactory {
        private static Tls12 inst; private final SSLSocketFactory d;
        static synchronized SSLSocketFactory get() { if (inst == null) { try { SSLContext x = SSLContext.getInstance("TLSv1.2"); x.init(null, null, null); inst = new Tls12(x.getSocketFactory()); } catch (Exception e) { return HttpsURLConnection.getDefaultSSLSocketFactory(); } } return inst; }
        Tls12(SSLSocketFactory d) { this.d = d; }
        private Socket on(Socket s) { if (s instanceof SSLSocket) ((SSLSocket) s).setEnabledProtocols(new String[]{ "TLSv1.2" }); return s; }
        @Override public String[] getDefaultCipherSuites() { return d.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return d.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String h, int p, boolean a) throws IOException { return on(d.createSocket(s, h, p, a)); }
        @Override public Socket createSocket(String h, int p) throws IOException { return on(d.createSocket(h, p)); }
        @Override public Socket createSocket(String h, int p, InetAddress l, int lp) throws IOException { return on(d.createSocket(h, p, l, lp)); }
        @Override public Socket createSocket(InetAddress h, int p) throws IOException { return on(d.createSocket(h, p)); }
        @Override public Socket createSocket(InetAddress h, int p, InetAddress l, int lp) throws IOException { return on(d.createSocket(h, p, l, lp)); }
    }
}
