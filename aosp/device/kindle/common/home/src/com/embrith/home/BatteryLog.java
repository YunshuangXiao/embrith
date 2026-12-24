/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * BatteryLog: 读 Kindle 侧记录的电量历史 (power/sleep.sh batt_hist), 按本地日和小时汇总. */
package com.embrith.home;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;

/**
 * A line is "epoch mark charge_now charge_full" (mark: B session start, A awake, S going to sleep, W woken up). Two lines next to
 * each other make a segment: after S it is sleep, otherwise awake. Drops are percent of the full charge; charging counts as zero.
 */
final class BatteryLog {
    private static final String FILE = "/dev/kindle/embrith/battery/history.txt";
    private static final long MAX_AWAKE_MS = 20L * 60000L;   // awake lines come at least every 10 minutes: a longer gap is missing data

    static final class Day {
        final float[] awake = new float[24], sleep = new float[24];   // percent
        final long[] awakeMs = new long[24], sleepMs = new long[24];

        float drop() {
            float s = 0;
            for (int h = 0; h < 24; h++) s += awake[h] + sleep[h];
            return s;
        }
    }

    private BatteryLog() { }

    /** Local midnight (milliseconds) -> the day. Empty when there is no record yet. */
    static Map<Long, Day> read() {
        Map<Long, Day> days = new HashMap<Long, Day>();
        BufferedReader in = null;
        try {
            in = new BufferedReader(new FileReader(FILE));
            long t0 = 0, q0 = 0;
            String m0 = null, line;
            while ((line = in.readLine()) != null) {
                String[] f = line.split(" ");
                if (f.length < 4) continue;
                long t, q, full;
                try {
                    t = Long.parseLong(f[0]) * 1000L;
                    q = Long.parseLong(f[2]);
                    full = Long.parseLong(f[3]);
                } catch (NumberFormatException x) {
                    continue;
                }
                if (full <= 0) continue;
                if (m0 != null && !"B".equals(f[1]) && t > t0) {
                    boolean asleep = "S".equals(m0);
                    if (asleep || t - t0 <= MAX_AWAKE_MS) add(days, t0, t, Math.max(0, q0 - q) * 100f / full, asleep);
                }
                t0 = t;
                q0 = q;
                m0 = f[1];
            }
        } catch (java.io.IOException x) {
            // no record yet, or the Kindle storage is away (USB)
        } finally {
            if (in != null) try { in.close(); } catch (java.io.IOException x) { }
        }
        return days;
    }

    /** Spreads one segment over the hours it covers, by time. */
    private static void add(Map<Long, Day> days, long from, long to, float drop, boolean asleep) {
        Calendar cal = Calendar.getInstance();
        long a = from;
        while (a < to) {
            long hour = hourStart(a);
            long b = Math.min(to, hour + 3600000L);
            if (b <= a) break;
            cal.setTimeInMillis(a);
            int h = cal.get(Calendar.HOUR_OF_DAY);
            long key = dayStart(a);
            Day d = days.get(key);
            if (d == null) { d = new Day(); days.put(key, d); }
            float part = drop * (b - a) / (to - from);
            if (asleep) { d.sleep[h] += part; d.sleepMs[h] += b - a; }
            else { d.awake[h] += part; d.awakeMs[h] += b - a; }
            a = b;
        }
    }

    static long hourStart(long t) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(t);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    static long dayStart(long t) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(hourStart(t));
        cal.set(Calendar.HOUR_OF_DAY, 0);
        return cal.getTimeInMillis();
    }

    /** The midnights of the last n days, the oldest first, today last. */
    static long[] lastDays(int n) {
        long[] out = new long[n];
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(dayStart(System.currentTimeMillis()));
        for (int i = n - 1; i >= 0; i--) {
            out[i] = cal.getTimeInMillis();
            cal.add(Calendar.DAY_OF_MONTH, -1);
        }
        return out;
    }
}
