/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * BookInfo: One small database for what the library shows again and again: the thumbnail of the cover of a book and how far it was read.
 * The idea (one row per book in a database, a thumbnail kept as a compressed block of pixels, a row that is made again only when a bigger
 * thumbnail is needed) follows the book info cache of the KOReader cover browser plugin; no code of it is used here. */
package com.embrith.library;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * bookinfo: one small row per book (path) with its folder, the time and size of the book (a row of another time or size is not used), when the
 * row was made, has_cover (0 = the book has no cover, not looked for again), want_w (the width the thumbnail was made for), the size of the
 * thumbnail and the bytes it takes. thumb: the pixels of the thumbnail (RGB_565, deflated), one row per path, read only when the picture is
 * needed. The thumbnail is cut to the shape of a frame (3:4) but not rounded: the page scales it to its frame and covers the corners, so a
 * change of the grid needs no new thumbnail; only a frame that needs a wider one does. readprog: one row per book with the time and size of
 * its state file and the percent read, so the state file is parsed again only when it changed.
 * The database lives in the private folder of the app (the cache can be made again, and sqlite does not like the shared storage). It is kept
 * small: rows of books that are gone are dropped (sweep) and, over CAP_BYTES, the thumbnails shown longest ago are dropped (trim).
 */
final class BookInfo {
    /** The narrowest thumbnail made, in pixels: small changes of the grid do not ask for a new one. */
    static final int MIN_W = 360;

    private static final long CAP_BYTES = 100L * 1024 * 1024;   // the thumbnails together; the least recently shown go first
    private static final long TOUCH_MS = 6L * 3600 * 1000;   // the time of use is written at most this often per book
    private static final int MAX_BLOB = 1500 * 1024;            // a cursor window holds about 2 MB per row

    /** A row found: bmp is null when the book is known to have no cover. */
    static final class Row {
        Bitmap bmp;
    }

    private static final class Helper extends SQLiteOpenHelper {
        Helper(Context c) {
            super(c, "bookinfo.db", null, 5);
        }

        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE bookinfo (path TEXT PRIMARY KEY, dir TEXT, mtime INTEGER, size INTEGER, used INTEGER, has_cover INTEGER, want_w INTEGER, thumb_w INTEGER, thumb_h INTEGER, bytes INTEGER)");
            db.execSQL("CREATE INDEX bookinfo_dir ON bookinfo(dir)");
            db.execSQL("CREATE INDEX bookinfo_used ON bookinfo(used)");
            db.execSQL("CREATE TABLE thumb (path TEXT PRIMARY KEY, pix BLOB)");
            db.execSQL("CREATE TABLE readprog (path TEXT PRIMARY KEY, st_mtime INTEGER, st_size INTEGER, pct REAL)");
        }

        @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {
            db.execSQL("DROP TABLE IF EXISTS bookinfo");
            db.execSQL("DROP TABLE IF EXISTS thumb");
            db.execSQL("DROP TABLE IF EXISTS readprog");
            onCreate(db);
        }
    }

    private static Helper helper;
    private static boolean swept;

    private BookInfo() { }

    private static synchronized SQLiteDatabase db(Context c) {
        if (helper == null) helper = new Helper(c.getApplicationContext());
        return helper.getWritableDatabase();
    }

    /**
     * The row of a book for a frame needing a thumbnail of width w, or null when there is none, the book changed, or the thumbnail was made
     * narrower than w (a bigger one is needed). Quick: one query on the small table, one more for the pixels.
     */
    static Row get(Context c, File f, int w) {
        try {
            SQLiteDatabase d = db(c);
            Cursor q = d.rawQuery("SELECT has_cover, want_w, thumb_w, thumb_h, used FROM bookinfo WHERE path=? AND mtime=? AND size=?",
                new String[] { f.getPath(), String.valueOf(f.lastModified()), String.valueOf(f.length()) });
            int has, want, tw, th;
            long used;
            try {
                if (!q.moveToFirst()) return null;
                has = q.getInt(0);
                want = q.getInt(1);
                tw = q.getInt(2);
                th = q.getInt(3);
                used = q.getLong(4);
            } finally {
                q.close();
            }
            Row r = new Row();
            long now = System.currentTimeMillis();
            if (has != 0) {
                if (want < w) return null;   // made for a narrower frame: a bigger thumbnail is needed
                Cursor p = d.rawQuery("SELECT pix FROM thumb WHERE path=?", new String[] { f.getPath() });
                try {
                    if (!p.moveToFirst()) return null;
                    r.bmp = unpack(p.getBlob(0), tw, th);
                } finally {
                    p.close();
                }
                if (r.bmp == null) return null;   // a damaged block: made again
            }
            if (now - used > TOUCH_MS) {   // shown now: the book is not the first to go when the cache is full (a rare single-row write)
                ContentValues u = new ContentValues();
                u.put("used", now);
                d.update("bookinfo", u, "path=?", new String[] { f.getPath() });
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    /** Keeps the thumbnail (RGB_565) of a book made for width wantW, or (thumb == null) that the book has no cover. Does not recycle thumb. */
    static void put(Context c, File f, int wantW, Bitmap thumb) {
        try {
            byte[] z = null;
            if (thumb != null) {
                z = pack(thumb);
                if (z == null || z.length > MAX_BLOB) return;   // too big for a row: made again next time
            }
            ContentValues v = new ContentValues();
            v.put("path", f.getPath());
            v.put("dir", f.getParent());
            v.put("mtime", f.lastModified());
            v.put("size", f.length());
            v.put("used", System.currentTimeMillis());
            v.put("has_cover", thumb == null ? 0 : 1);
            v.put("want_w", wantW);
            v.put("thumb_w", thumb == null ? 0 : thumb.getWidth());
            v.put("thumb_h", thumb == null ? 0 : thumb.getHeight());
            v.put("bytes", z == null ? 0 : z.length);
            SQLiteDatabase d = db(c);
            d.beginTransaction();
            try {
                d.insertWithOnConflict("bookinfo", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                if (z != null) {
                    ContentValues t = new ContentValues();
                    t.put("path", f.getPath());
                    t.put("pix", z);
                    d.insertWithOnConflict("thumb", null, t, SQLiteDatabase.CONFLICT_REPLACE);
                } else {
                    d.delete("thumb", "path=?", new String[] { f.getPath() });
                }
                d.setTransactionSuccessful();
            } finally {
                d.endTransaction();
            }
        } catch (Exception e) {
            // the cache is only a convenience
        }
    }

    /** Keeps the database small: once per run the rows of books that are gone are dropped, and over CAP_BYTES the thumbnails shown longest ago. Not on the UI thread. */
    static void maintain(Context c) {
        try {
            SQLiteDatabase d = db(c);
            boolean first;
            synchronized (BookInfo.class) {
                first = !swept;
                swept = true;
            }
            if (first) {
                ArrayList<String> gone = new ArrayList<String>();
                Cursor q = d.rawQuery("SELECT path, dir FROM bookinfo", null);
                try {
                    while (q.moveToNext()) {
                        String dir = q.getString(1);   // only when the folder is there: a folder that is not mounted must not empty the cache
                        if (dir != null && new File(dir).isDirectory() && !new File(q.getString(0)).exists()) gone.add(q.getString(0));
                    }
                } finally {
                    q.close();
                }
                drop(d, gone);
            }
            long total = DatabaseUtils.longForQuery(d, "SELECT COALESCE(SUM(bytes), 0) FROM bookinfo", null);
            while (total > CAP_BYTES) {
                ArrayList<String> old = new ArrayList<String>();
                long freed = 0;
                Cursor q = d.rawQuery("SELECT path, bytes FROM bookinfo WHERE bytes > 0 ORDER BY used LIMIT 20", null);
                try {
                    while (q.moveToNext()) {
                        old.add(q.getString(0));
                        freed += q.getLong(1);
                    }
                } finally {
                    q.close();
                }
                if (old.isEmpty()) break;
                drop(d, old);
                total -= freed;
            }
        } catch (Exception e) {
            // the cache is only a convenience
        }
    }

    private static void drop(SQLiteDatabase d, ArrayList<String> paths) {
        if (paths.isEmpty()) return;
        d.beginTransaction();
        try {
            for (String p : paths) {
                String[] a = new String[] { p };
                d.delete("bookinfo", "path=?", a);
                d.delete("thumb", "path=?", a);
                d.delete("readprog", "path=?", a);
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    /** Drops the thumbnail of one book, or its mark of having no cover. */
    static void forget(Context c, File f) {
        try {
            String[] a = new String[] { f.getPath() };
            SQLiteDatabase d = db(c);
            d.delete("bookinfo", "path=?", a);
            d.delete("thumb", "path=?", a);
        } catch (Exception e) {
            // the cache is only a convenience
        }
    }

    /** Drops the kept percent of one book. */
    static void forgetProgress(Context c, File f) {
        try {
            db(c).delete("readprog", "path=?", new String[] { f.getPath() });
        } catch (Exception e) {
            // the cache is only a convenience
        }
    }

    /** Drops every thumbnail. Returns how many books had a row. */
    static int clear(Context c) {
        try {
            SQLiteDatabase d = db(c);
            d.delete("thumb", null, null);
            return d.delete("bookinfo", "1", null);
        } catch (Exception e) {
            return 0;
        }
    }

    /** Drops the marks of the books that had no cover, so that these are tried again. Returns how many. */
    static int forgetNoCover(Context c) {
        try {
            return db(c).delete("bookinfo", "has_cover=0", null);
        } catch (Exception e) {
            return 0;
        }
    }

    /** The percent kept for a book when its state file still has this time and size, else null. */
    static Double progress(Context c, String path, long t, long n) {
        try {
            Cursor q = db(c).rawQuery("SELECT pct FROM readprog WHERE path=? AND st_mtime=? AND st_size=?", new String[] { path, String.valueOf(t), String.valueOf(n) });
            try {
                return q.moveToFirst() ? Double.valueOf(q.getDouble(0)) : null;
            } finally {
                q.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    static void putProgress(Context c, String path, long t, long n, double pct) {
        try {
            ContentValues v = new ContentValues();
            v.put("path", path);
            v.put("st_mtime", t);
            v.put("st_size", n);
            v.put("pct", pct);
            db(c).insertWithOnConflict("readprog", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception e) {
            // the cache is only a convenience
        }
    }

    private static byte[] pack(Bitmap b) {
        if (b.getConfig() != Bitmap.Config.RGB_565) return null;
        ByteBuffer raw = ByteBuffer.allocate(b.getByteCount());
        b.copyPixelsToBuffer(raw);
        Deflater d = new Deflater(Deflater.BEST_SPEED);
        d.setInput(raw.array());
        d.finish();
        ByteArrayOutputStream o = new ByteArrayOutputStream(raw.capacity() / 2);
        byte[] buf = new byte[16384];
        while (!d.finished()) o.write(buf, 0, d.deflate(buf));
        d.end();
        return o.toByteArray();
    }

    private static Bitmap unpack(byte[] z, int w, int h) {
        if (z == null || w <= 0 || h <= 0) return null;
        byte[] raw = new byte[w * h * 2];
        Inflater i = new Inflater();
        try {
            i.setInput(z);
            int n = 0;
            while (n < raw.length && !i.finished()) {
                int k = i.inflate(raw, n, raw.length - n);
                if (k == 0 && (i.needsInput() || i.needsDictionary())) break;
                n += k;
            }
            if (n != raw.length) return null;
        } catch (DataFormatException e) {
            return null;
        } finally {
            i.end();
        }
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        b.copyPixelsFromBuffer(ByteBuffer.wrap(raw));
        return b;
    }
}
