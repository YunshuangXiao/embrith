/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * SleepLog: The periods in which the Kindle slept, kept so that the screen time does not count them. */
package com.embrith.home;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * While the Kindle sleeps the container is frozen, so an app that was in front does not always get its "moved to background" event
 * before that. The wall clock keeps running, and the whole sleep would count as time in front. StatusService records when the sleep
 * began (ctl/sleeping) and ended (ctl/wake), and the screen time takes these periods out.
 * Stored in the preference "sleep_log" as "start-end,start-end,start-": a last entry without an end is a sleep that is still going on.
 */
public final class SleepLog {
    private static final String KEY = "sleep_log";
    private static final long KEEP_MS = 9L * 86400000L;

    private SleepLog() { }

    private static List<long[]> load(Context c) {
        List<long[]> l = new ArrayList<long[]>();
        String s = Prefs.getStr(c, KEY, "");
        for (String part : s.split(",")) {
            int i = part.indexOf('-');
            if (i <= 0) continue;
            try {
                long a = Long.parseLong(part.substring(0, i));
                String e = part.substring(i + 1);
                l.add(new long[] { a, e.length() == 0 ? 0 : Long.parseLong(e) });   // 0: not ended yet
            } catch (NumberFormatException x) {
                // a damaged entry is dropped
            }
        }
        return l;
    }

    private static void save(Context c, List<long[]> l, long now) {
        StringBuilder sb = new StringBuilder();
        for (long[] p : l) {
            if (p[1] != 0 && p[1] < now - KEEP_MS) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(p[0]).append('-').append(p[1] == 0 ? "" : String.valueOf(p[1]));
        }
        Prefs.putStr(c, KEY, sb.toString());
    }

    /** The Kindle goes to sleep at time t (ignored while a sleep is still open). */
    public static synchronized void begin(Context c, long t) {
        List<long[]> l = load(c);
        if (!l.isEmpty() && l.get(l.size() - 1)[1] == 0) return;
        l.add(new long[] { t, 0 });
        save(c, l, t);
    }

    /** The Kindle wakes up at time t (ignored when no sleep is open). */
    public static synchronized void end(Context c, long t) {
        List<long[]> l = load(c);
        if (l.isEmpty() || l.get(l.size() - 1)[1] != 0) return;
        l.get(l.size() - 1)[1] = t < l.get(l.size() - 1)[0] ? l.get(l.size() - 1)[0] : t;
        save(c, l, t);
    }

    /** A period that is already over (the time between the end of Android and its next start). */
    public static synchronized void addClosed(Context c, long a, long b) {
        if (b <= a) return;
        List<long[]> l = load(c);
        l.add(new long[] { a, b });
        save(c, l, b);
    }

    /**
     * The sleeps the host wrote itself (sleep.sh sleep_leave): one line "start end" in epoch seconds in /dev/kdisp/sleeps, because
     * the frozen container cannot take part in the going to sleep.
     */
    private static void loadHost(List<long[]> l) {
        File f = new File(new File(Ctl.DIR).getParentFile(), "sleeps");
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] p = line.trim().split(" ");
                    if (p.length != 2) continue;
                    try {
                        long a = Long.parseLong(p[0]) * 1000L, b = Long.parseLong(p[1]) * 1000L;
                        if (b > a) l.add(new long[] { a, b });
                    } catch (NumberFormatException x) {
                        // a damaged line is dropped
                    }
                }
            } finally {
                r.close();
            }
        } catch (java.io.IOException x) {
            // no file: the host has not recorded a sleep
        }
    }

    /**
     * The token of a repair of the old totals: the content of /dev/kdisp/repair (empty: no repair asked). The screen time is rebuilt once
     * for each new token, from the events and the sleeps known by then.
     */
    public static String repairToken() {
        File f = new File(new File(Ctl.DIR).getParentFile(), "repair");
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            try {
                String s = r.readLine();
                return s == null ? "" : s.trim();
            } finally {
                r.close();
            }
        } catch (java.io.IOException x) {
            return "";
        }
    }

    /** The periods as {start, end}, sorted and without overlap; a sleep that is still going on ends at "now". */
    public static synchronized long[][] periods(Context c, long now) {
        List<long[]> stored = load(c);
        List<long[]> host = new ArrayList<long[]>();
        loadHost(host);
        boolean added = false;
        for (long[] h : host) {   // keep the host periods in the preference: the file in /var/tmp can be lost
            boolean have = false;
            for (long[] s : stored) {
                if (s[0] == h[0] && s[1] == h[1]) { have = true; break; }
            }
            if (!have) { stored.add(h); added = true; }
        }
        if (added) save(c, stored, now);
        List<long[]> l = new ArrayList<long[]>();
        for (long[] p : stored) l.add(new long[] { p[0], p[1] == 0 ? now : p[1] });
        long[][] all = l.toArray(new long[l.size()][]);
        Arrays.sort(all, new Comparator<long[]>() {
            @Override public int compare(long[] x, long[] y) { return x[0] < y[0] ? -1 : (x[0] > y[0] ? 1 : 0); }
        });
        List<long[]> out = new ArrayList<long[]>();
        for (long[] p : all) {   // the same sleep can be known twice (host file and a launcher record): join what overlaps
            if (!out.isEmpty() && p[0] <= out.get(out.size() - 1)[1]) {
                if (p[1] > out.get(out.size() - 1)[1]) out.get(out.size() - 1)[1] = p[1];
            } else {
                out.add(p);
            }
        }
        return out.toArray(new long[out.size()][]);
    }
}