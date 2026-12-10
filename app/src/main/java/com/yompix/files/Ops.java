package com.yompix.files;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Операції з файлами: копіювання, переміщення, видалення, архіви, розміри. Без інтерфейсу. */
final class Ops {
    interface Progress { boolean step(String name, long done, long total); }   // false = скасувати

    static String size(long b) {
        if (b < 1024) return b + " Б";
        double k = b / 1024.0; if (k < 1024) return String.format(Locale.US, "%.0f КБ", k);
        double m = k / 1024.0; if (m < 1024) return String.format(Locale.US, m < 10 ? "%.1f МБ" : "%.0f МБ", m);
        return String.format(Locale.US, "%.2f ГБ", m / 1024.0);
    }
    static String ext(File f) { String n = f.getName(); int i = n.lastIndexOf('.'); return i > 0 ? n.substring(i + 1).toLowerCase(Locale.US) : ""; }

    static long totalSize(File f) {
        if (f.isFile()) return f.length();
        long s = 0; File[] k = f.listFiles(); if (k != null) for (File x : k) s += totalSize(x); return s;
    }
    static int[] count(File f) {   // {файлів, папок}
        int[] r = { 0, 0 }; File[] k = f.listFiles(); if (k == null) return r;
        for (File x : k) { if (x.isDirectory()) { r[1]++; int[] c = count(x); r[0] += c[0]; r[1] += c[1]; } else r[0]++; }
        return r;
    }
    /** Вільне ім'я в папці: «фото.jpg» → «фото (2).jpg» */
    static File free(File dir, String name) {
        File f = new File(dir, name); if (!f.exists()) return f;
        String base = name, e = ""; int i = name.lastIndexOf('.');
        if (i > 0) { base = name.substring(0, i); e = name.substring(i); }
        for (int n = 2; ; n++) { f = new File(dir, base + " (" + n + ")" + e); if (!f.exists()) return f; }
    }

    static void copyStream(InputStream in, OutputStream out, String name, long[] done, long total, Progress p) throws IOException {
        byte[] buf = new byte[1 << 16]; int n;
        while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); done[0] += n; if (p != null && !p.step(name, done[0], total)) throw new IOException("Скасовано"); }
    }
    static void copy(File src, File dst, long[] done, long total, Progress p) throws IOException {
        if (src.isDirectory()) {
            if (dst.getAbsolutePath().startsWith(src.getAbsolutePath() + "/")) throw new IOException("Не можна копіювати папку саму в себе");
            if (!dst.exists() && !dst.mkdirs()) throw new IOException("Не вдалося створити " + dst.getName());
            File[] k = src.listFiles(); if (k != null) for (File x : k) copy(x, new File(dst, x.getName()), done, total, p);
        } else {
            try (InputStream in = new BufferedInputStream(new FileInputStream(src)); OutputStream out = new BufferedOutputStream(new FileOutputStream(dst))) {
                copyStream(in, out, src.getName(), done, total, p);
            }
            dst.setLastModified(src.lastModified());
        }
    }
    static void move(File src, File dst, long[] done, long total, Progress p) throws IOException {
        if (src.renameTo(dst)) { done[0] += totalSize(dst); if (p != null) p.step(src.getName(), done[0], total); return; }
        copy(src, dst, done, total, p);   // інший диск — копіюємо і видаляємо
        if (!delete(src)) throw new IOException("Скопійовано, але не вдалося видалити оригінал " + src.getName());
    }
    static boolean delete(File f) {
        if (f.isDirectory()) { File[] k = f.listFiles(); if (k != null) for (File x : k) delete(x); }
        return f.delete() || !f.exists();
    }

    // ---------- архіви ----------
    static void zip(List<File> items, File out, Progress p) throws IOException {
        long total = 0; for (File f : items) total += totalSize(f);
        long[] done = { 0 };
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            for (File f : items) zipAdd(z, f, f.getName(), done, total, p);
        }
    }
    private static void zipAdd(ZipOutputStream z, File f, String name, long[] done, long total, Progress p) throws IOException {
        if (f.isDirectory()) {
            z.putNextEntry(new ZipEntry(name + "/")); z.closeEntry();
            File[] k = f.listFiles(); if (k != null) for (File x : k) zipAdd(z, x, name + "/" + x.getName(), done, total, p);
        } else {
            ZipEntry e = new ZipEntry(name); e.setTime(f.lastModified()); z.putNextEntry(e);
            try (InputStream in = new BufferedInputStream(new FileInputStream(f))) { copyStream(in, z, f.getName(), done, total, p); }
            z.closeEntry();
        }
    }
    static void unzip(File zip, File dir, Progress p) throws IOException {
        long total = zip.length(); long[] done = { 0 };
        String root = dir.getCanonicalPath() + File.separator;
        try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry e; byte[] buf = new byte[1 << 16];
            while ((e = z.getNextEntry()) != null) {
                File out = new File(dir, e.getName());
                if (!out.getCanonicalPath().startsWith(root) && !out.getCanonicalPath().equals(dir.getCanonicalPath())) continue;   // захист від «../» в архіві
                if (e.isDirectory()) { out.mkdirs(); continue; }
                File par = out.getParentFile(); if (par != null) par.mkdirs();
                try (OutputStream o = new BufferedOutputStream(new FileOutputStream(out))) {
                    int n; while ((n = z.read(buf)) > 0) { o.write(buf, 0, n); done[0] += n / 2; if (p != null && !p.step(e.getName(), Math.min(done[0], total), total)) throw new IOException("Скасовано"); }
                }
                if (e.getTime() > 0) out.setLastModified(e.getTime());
            }
        }
    }
    static List<String> zipList(File zip) {
        List<String> r = new ArrayList<>();
        try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry e; while ((e = z.getNextEntry()) != null && r.size() < 2000) r.add(e.getName() + (e.isDirectory() ? "" : "  ·  " + size(Math.max(0, e.getSize()))));
        } catch (IOException ignored) { }
        return r;
    }

    static String md5(File f) {
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            MessageDigest md = MessageDigest.getInstance("MD5"); byte[] buf = new byte[1 << 16]; int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder(); for (byte b : md.digest()) sb.append(String.format("%02x", b)); return sb.toString();
        } catch (Exception e) { return "—"; }
    }

    /** Пошук за назвою (рекурсивно), до max результатів */
    static void search(File dir, String q, List<File> out, int max, boolean hidden, int depth) {
        if (out.size() >= max || depth > 25) return;
        File[] k = dir.listFiles(); if (k == null) return;
        for (File x : k) {
            if (!hidden && x.getName().startsWith(".")) continue;
            if (x.getName().toLowerCase(Locale.getDefault()).contains(q)) { out.add(x); if (out.size() >= max) return; }
            if (x.isDirectory()) search(x, q, out, max, hidden, depth + 1);
        }
    }
    /** Усі файли (для категорій і аналізу), з фільтром за розширенням або часом */
    interface Filter { boolean ok(File f); }
    static void walk(File dir, Filter f, List<File> out, int max, int depth) {
        if (out.size() >= max || depth > 25) return;
        File[] k = dir.listFiles(); if (k == null) return;
        for (File x : k) {
            if (x.getName().startsWith(".")) continue;
            if (x.isDirectory()) { if (!x.getName().equals("Android")) walk(x, f, out, max, depth + 1); }
            else if (f.ok(x)) { out.add(x); if (out.size() >= max) return; }
        }
    }
}
