/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * BatteryActivity: 电池用量页 (14 天, 当天 24 小时, 应用和系统活动), 带 item 参数时是单项详情. */
package com.embrith.home;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.embrith.library.BarsView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * The battery drop of a day, split into: sleep (measured), the apps (the drop of the awake part of every hour, shared by the time
 * in front; an estimate) and the rest. Everything is read when the page comes to the front, nothing polls.
 */
public class BatteryActivity extends Activity {
    private static final int DAYS = 14;
    private static final long FULL_DAY = 100 * 100, FULL_HOUR = 3600000L;
    private static final String SLEEP = ":sleep", REST = ":rest";

    private static final class Item {
        String key, name;
        float drop;
        long ms;
        final float[] hourDrop = new float[24];
        final long[] hourMs = new long[24];
    }

    private LinearLayout body;
    private String item;   // null = the overview
    private long day;
    private Map<Long, BatteryLog.Day> days;
    private Map<Long, Map<String, Long>> usage;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        item = getIntent().getStringExtra("item");
        day = getIntent().getLongExtra("day", BatteryLog.dayStart(System.currentTimeMillis()));
        body = Ui.page(this, "电池用量", null, null, true);
    }

    @Override protected void onResume() {
        super.onResume();
        new Thread() {
            @Override public void run() {
                final Map<Long, BatteryLog.Day> d = BatteryLog.read();
                final Map<Long, Map<String, Long>> u = Usage.hours(BatteryActivity.this, System.currentTimeMillis());
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        days = d;
                        usage = u;
                        render();
                    }
                });
            }
        }.start();
    }

    /** The text and the chart of the "电池用量" group on the power settings page; the file is read off the main thread. */
    static void fillSummary(final Activity a, final TextView text, final BarsView chart) {
        new Thread() {
            @Override public void run() {
                final Map<Long, BatteryLog.Day> d = BatteryLog.read();
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        long[] keys = BatteryLog.lastDays(DAYS);
                        float sum = 0;
                        int n = 0;
                        for (long k : keys) {
                            if (d.get(k) != null) { sum += d.get(k).drop(); n++; }
                        }
                        text.setText(n == 0 ? Ui.t(a, "没有记录")
                                : Ui.t(a, "最近 14 天, 平均每天") + " " + percent(sum / n));
                        chart.setFull(FULL_DAY);
                        chart.set(dayLabels(keys), drops(d, keys), null, -1);
                    }
                });
            }
        }.start();
    }

    /** The drops of the days in hundredths of a percent; a full day chart is 100%, more when a day used more than one charge. */
    private static long[] drops(Map<Long, BatteryLog.Day> d, long[] keys) {
        long[] v = new long[keys.length];
        for (int i = 0; i < keys.length; i++) v[i] = d.get(keys[i]) == null ? 0 : hundredths(d.get(keys[i]).drop());
        return v;
    }

    private static long hundredths(float percent) {
        return Math.round(percent * 100.0);
    }

    private static String[] dayLabels(long[] keys) {
        String[] s = new String[keys.length];
        SimpleDateFormat f = new SimpleDateFormat("d", java.util.Locale.US);
        for (int i = 0; i < keys.length; i++) s[i] = f.format(new Date(keys[i]));
        return s;
    }

    private static String percent(float p) {
        if (p > 0 && p < 1) return "<1%";
        return Math.round(p) + "%";
    }

    private String duration(long ms) {
        long m = ms / 60000;
        String g = Ui.gap(this);
        if (m < 60) return m + g + Ui.t(this, "分钟");
        return m / 60 + g + Ui.t(this, "小时") + " " + m % 60 + g + Ui.t(this, "分");
    }

    private String dayName() {
        return new SimpleDateFormat(Ui.t(this, "M月d日 EEEE"), Ui.locale(this)).format(new Date(day));
    }

    private String appName(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString();
        } catch (PackageManager.NameNotFoundException x) {
            return pkg;   // removed since
        }
    }

    /** The apps (largest first), then sleep and the rest. Their drops add up to the drop of the day. */
    private List<Item> items(BatteryLog.Day d) {
        java.util.Map<String, Item> apps = new java.util.HashMap<String, Item>();
        float[] given = new float[24];
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (Map.Entry<Long, Map<String, Long>> en : usage.entrySet()) {
            if (BatteryLog.dayStart(en.getKey()) != day) continue;
            cal.setTimeInMillis(en.getKey());
            int h = cal.get(java.util.Calendar.HOUR_OF_DAY);
            long sum = 0;
            for (long ms : en.getValue().values()) sum += ms;
            long all = Math.max(sum, d.awakeMs[h]);
            for (Map.Entry<String, Long> p : en.getValue().entrySet()) {
                Item it = apps.get(p.getKey());
                if (it == null) { it = new Item(); it.key = p.getKey(); apps.put(it.key, it); }
                float part = all > 0 ? d.awake[h] * p.getValue() / all : 0;
                it.ms += p.getValue();
                it.hourMs[h] += p.getValue();
                it.drop += part;
                it.hourDrop[h] += part;
            }
        }
        List<Item> out = new ArrayList<Item>();
        for (Item it : apps.values()) {
            if (it.ms < 60000) continue;   // under a minute: stays in the rest
            it.name = appName(it.key);
            for (int h = 0; h < 24; h++) given[h] += it.hourDrop[h];
            out.add(it);
        }
        Collections.sort(out, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) {
                int c = Float.compare(b.drop, a.drop);
                return c != 0 ? c : Long.valueOf(b.ms).compareTo(a.ms);
            }
        });
        Item sleep = new Item(), rest = new Item();
        sleep.key = SLEEP;
        sleep.name = "休眠待机";
        rest.key = REST;
        rest.name = "系统与其他";
        long inApps = 0;
        for (Item it : out) inApps += it.ms;
        for (int h = 0; h < 24; h++) {
            sleep.hourDrop[h] = d.sleep[h];
            sleep.hourMs[h] = d.sleepMs[h];
            sleep.drop += d.sleep[h];
            sleep.ms += d.sleepMs[h];
            rest.hourDrop[h] = Math.max(0, d.awake[h] - given[h]);
            rest.drop += rest.hourDrop[h];
            rest.ms += d.awakeMs[h];
        }
        rest.ms = Math.max(0, rest.ms - inApps);
        out.add(sleep);
        out.add(rest);
        return out;
    }

    private void render() {
        body.removeAllViews();
        BatteryLog.Day d = days.get(day);
        if (d == null) d = new BatteryLog.Day();
        if (item == null) overview(d);
        else detail(d);
    }

    private void overview(BatteryLog.Day d) {
        final long[] keys = BatteryLog.lastDays(DAYS);
        int sel = DAYS - 1;
        for (int i = 0; i < DAYS; i++) if (keys[i] == day) sel = i;
        LinearLayout g = Ui.section(this, body, "最近 14 天");
        BarsView week = new BarsView(this, 130);
        week.setPick(new BarsView.Pick() {
            @Override public void pick(int i) {
                day = keys[i];
                render();
            }
        });
        week.setFull(FULL_DAY);
        week.set(dayLabels(keys), drops(days, keys), null, sel);
        g.addView(padded(week));

        g = Ui.section(this, body, dayName(), "屏幕打开时间是未休眠的时间.");
        long[] drop = new long[24], on = new long[24];
        long screen = 0;
        for (int h = 0; h < 24; h++) {
            drop[h] = hundredths(d.awake[h] + d.sleep[h]);
            on[h] = d.awakeMs[h];
            screen += d.awakeMs[h];
        }
        Ui.add(g, Ui.row(this, "电池用量", percent(d.drop()), null));
        Ui.addPlain(g, hourChart(110, drop, 100));
        Ui.add(g, Ui.row(this, "屏幕打开时间", duration(screen), null));
        Ui.addPlain(g, hourChart(90, on, FULL_HOUR));

        List<Item> all = items(d);
        if (all.size() > 2) {
            g = Ui.section(this, body, "应用用量");
            for (int i = 0; i < all.size() - 2; i++) Ui.add(g, itemRow(all.get(i), d.drop(), Ui.t(this, "前台")));
        }
        g = Ui.section(this, body, "系统活动", "百分比为占当天耗电的比例. 应用耗电按前台时段的电量下降估算.");
        Ui.add(g, itemRow(all.get(all.size() - 2), d.drop(), Ui.t(this, "休眠")));
        Ui.add(g, itemRow(all.get(all.size() - 1), d.drop(), Ui.t(this, "亮屏")));
    }

    private View itemRow(final Item it, float total, String what) {
        final float share = total > 0 ? it.drop / total : 0;
        Ui.Row r = Ui.nav(this, it.name, percent(share * 100), new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(BatteryActivity.this, BatteryActivity.class).putExtra("item", it.key).putExtra("day", day));
            }
        });
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        r.removeView(r.label);
        col.addView(r.label);
        col.addView(Ui.text(this, what + " " + duration(it.ms), 14, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 4));
        lp.topMargin = Ui.dp(this, 6);
        col.addView(new Share(this, share), lp);
        r.addView(col, 0, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    private void detail(BatteryLog.Day d) {
        Item it = null;
        for (Item x : items(d)) if (x.key.equals(item)) it = x;
        if (it == null) { finish(); return; }
        boolean app = !SLEEP.equals(it.key) && !REST.equals(it.key);
        float total = d.drop();
        LinearLayout g = Ui.section(this, body, dayName() + " - " + Ui.t(this, it.name), app ? "应用耗电为估算值." : "");
        Ui.add(g, Ui.row(this, "占当天耗电", percent(total > 0 ? it.drop * 100 / total : 0), null));
        Ui.add(g, Ui.row(this, app ? "约用电量 (估算)" : "用电量", percent(it.drop), null));
        Ui.add(g, Ui.row(this, app ? "前台时间" : SLEEP.equals(it.key) ? "休眠时长" : "亮屏时长", duration(it.ms), null));
        String avg = it.ms < 60000 ? "-" : String.format(java.util.Locale.US, "%.1f%%", it.drop * 3600000f / it.ms);
        Ui.add(g, Ui.row(this, "平均每小时", avg, null));

        boolean rest = REST.equals(it.key);
        long[] v = new long[24];
        for (int h = 0; h < 24; h++) v[h] = rest ? hundredths(it.hourDrop[h]) : it.hourMs[h];
        g = Ui.section(this, body, app ? "每小时使用时间" : SLEEP.equals(it.key) ? "每小时休眠时间" : "每小时耗电");
        g.addView(hourChart(150, v, rest ? 100 : FULL_HOUR));
    }

    private View hourChart(int heightDp, long[] v, long full) {
        BarsView c = new BarsView(this, heightDp);
        String[] axis = new String[24];
        for (int h = 0; h < 24; h++) axis[h] = h % 6 == 0 ? String.valueOf(h) : "";
        c.setEnd("24" + Ui.gap(this) + Ui.t(this, "时"));
        c.setFull(full);
        c.set(axis, v, null, -1);
        return padded(c);
    }

    private View padded(View v) {
        LinearLayout box = new LinearLayout(this);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 8));
        box.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    /** The thin share bar under an item. */
    private static final class Share extends View {
        private final Paint paint = new Paint();
        private final float share;

        Share(Context c, float share) {
            super(c);
            this.share = Math.max(0, Math.min(1, share));
        }

        @Override protected void onDraw(Canvas cv) {
            paint.setColor(Color.rgb(0xEC, 0xEC, 0xEC));
            cv.drawRect(0, 0, getWidth(), getHeight(), paint);
            paint.setColor(Color.BLACK);
            cv.drawRect(0, 0, getWidth() * share, getHeight(), paint);
        }
    }
}
