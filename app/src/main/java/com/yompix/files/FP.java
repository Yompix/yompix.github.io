package com.yompix.files;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;

/** Свій маленький FileProvider: дає іншим застосункам відкрити файл через content://, як вимагає Android 7+. */
public class FP extends ContentProvider {
    static final String AUTH = "com.yompix.files.fp";

    static Uri uri(File f) {
        return new Uri.Builder().scheme("content").authority(AUTH).appendPath("f").appendPath(f.getAbsolutePath()).build();
    }
    private static File file(Uri u) {
        String p = u.getPath(); if (p == null) return null;
        if (p.startsWith("/f/")) p = p.substring(2);
        return new File(p);
    }
    static String mime(File f) {
        String n = f.getName(), ext = n.lastIndexOf('.') >= 0 ? n.substring(n.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.US) : "";
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (m == null && ext.equals("apk")) m = "application/vnd.android.package-archive";
        return m != null ? m : "*/*";
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { File f = file(uri); return f == null ? null : mime(f); }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = file(uri); if (f == null) throw new FileNotFoundException();
        int m = mode.contains("w") ? ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE : ParcelFileDescriptor.MODE_READ_ONLY;
        return ParcelFileDescriptor.open(f, m);
    }
    @Override public Cursor query(Uri uri, String[] proj, String sel, String[] args, String sort) {
        File f = file(uri); if (f == null) return null;
        String[] cols = proj != null ? proj : new String[]{ OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        MatrixCursor c = new MatrixCursor(cols); Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) row[i] = OpenableColumns.DISPLAY_NAME.equals(cols[i]) ? f.getName() : OpenableColumns.SIZE.equals(cols[i]) ? f.length() : null;
        c.addRow(row); return c;
    }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
