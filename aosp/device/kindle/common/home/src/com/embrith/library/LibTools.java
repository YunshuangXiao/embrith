/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * LibTools: Upkeep actions of the library for the settings page: clear the recent list, clear the cover cache. */
package com.embrith.library;

import android.content.Context;

import java.io.File;

/** Upkeep actions of the library for the settings page: clear the recent list, clear the cover cache. */
public final class LibTools {
    private LibTools() { }

    /** Forgets which books were opened recently (reading places and bookmarks are kept). */
    public static void clearRecent() {
        new File(LibStore.DIR, "recent.tsv").delete();
    }

    /** Deletes the cover cache (files and grid thumbnails); the covers are made again when a grid is shown. Returns how many went. */
    public static int clearCovers(Context c) {
        int n = 0;
        File[] fs = new File(LibStore.DIR, "covers").listFiles();
        if (fs != null) for (File f : fs) if (f.delete()) n++;
        return Math.max(n, BookInfo.clear(c));
    }

    /** Deletes only the marks of the books that had no cover (.none), so that these are tried again; the covers that exist are kept. Returns how many marks went. */
    public static int fixCovers(Context c) {
        int n = 0;
        File[] fs = new File(LibStore.DIR, "covers").listFiles();
        if (fs != null) for (File f : fs) if (f.getName().endsWith(".none") && f.delete()) n++;
        return Math.max(n, BookInfo.forgetNoCover(c));
    }
}