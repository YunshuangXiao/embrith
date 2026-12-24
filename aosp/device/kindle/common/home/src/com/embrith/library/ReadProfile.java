/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ReadProfile: Reading preferences per format (the default and named ones) and the "偏好" panels of the reading menus. */
package com.embrith.library;

import com.embrith.home.Icons;
import com.embrith.home.Prefs;
import com.embrith.home.Ui;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 版式和页边距按格式分开保存. 一份设置 (spec) 是用 tab 分隔的 "键=值"; 每个格式在 Prefs 的 "pf_格式" 里存若干行 "名称 tab spec",
 * 名称为空的那行是默认偏好. 一本书自己改过的设置记在 ReadState.style 里.
 */
final class ReadProfile {
    /** 阅读页提供当前设置, 并应用选中的偏好. */
    interface Host {
        String spec();

        void apply(String spec);

        /** 当前设置已存为默认: 这本书改为跟随默认. */
        void followDefault();
    }

    private static final int NAME_MAX = 20;

    private ReadProfile() { }

    static String join(Map<String, String> m) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (b.length() > 0) b.append('\t');
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    static Map<String, String> parse(String spec) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (spec == null) return m;
        for (String kv : spec.split("\t")) {
            int i = kv.indexOf('=');
            if (i > 0) m.put(kv.substring(0, i), kv.substring(i + 1));
        }
        return m;
    }

    private static Map<String, String> load(Context c, String format) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (String line : Prefs.getStr(c, "pf_" + format, "").split("\n")) {
            int i = line.indexOf('\t');
            if (i >= 0) m.put(line.substring(0, i), line.substring(i + 1));
        }
        return m;
    }

    private static void store(Context c, String format, Map<String, String> m) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) b.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        Prefs.putStr(c, "pf_" + format, b.toString());
    }

    /** 打开书时要覆盖上去的设置: 该格式的默认偏好, 再叠加这本书自己的. */
    static Map<String, String> resolve(Context c, String format, String own) {
        Map<String, String> m = parse(load(c, format).get(""));
        m.putAll(parse(own));
        return m;
    }

    private static List<String> names(Context c, String format) {
        List<String> out = new ArrayList<String>(load(c, format).keySet());
        out.remove("");
        return out;
    }

    /** 在菜单里加 "偏好" 按钮和它的面板. 返回偏好面板. */
    static ReadMenu.Panel attach(final ReadMenu m, final Activity a, final String format, final Host host) {
        final ReadMenu.Panel main = m.addPanel(Icons.SETTINGS, "偏好");
        final ReadMenu.Panel list = m.addSubPanel("自定义偏好", main);
        final ReadMenu.Panel one = m.addSubPanel("自定义偏好", list);
        final String[] sel = { "" };
        main.setTitle(main.text("偏好") + " - " + (format.equals("comic") ? main.text("漫画") : format.toUpperCase(Locale.US)));
        main.addNav("自定义偏好", new View.OnClickListener() {
            @Override public void onClick(View v) { m.open(list); }
        });
        main.addAction("保存为自定义", new View.OnClickListener() {
            @Override public void onClick(View v) {
                ask(a, "保存为自定义", "", new Named() {
                    @Override public void named(String name) {
                        Map<String, String> all = load(a, format);
                        if (all.containsKey(name)) {
                            Ui.toast(a, "名称已存在", true);
                            return;
                        }
                        all.put(name, host.spec());
                        store(a, format, all);
                        Ui.toast(a, "已保存", false);
                    }
                });
            }
        });
        main.addAction("保存为默认偏好", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Map<String, String> all = load(a, format);
                all.put("", host.spec());
                store(a, format, all);
                host.followDefault();
                Ui.toast(a, "已保存为默认偏好", false);
            }
        });
        list.onOpen(new Runnable() {
            @Override public void run() {
                final List<String> ns = names(a, format);
                if (ns.isEmpty()) {
                    list.message("还没有自定义偏好");
                    return;
                }
                list.list(ns, -1, new ReadMenu.Pick() {
                    @Override public void pick(int which) {
                        sel[0] = ns.get(which);
                        one.setTitle(sel[0]);
                        m.open(one);
                    }
                });
            }
        });
        one.addAction("应用", new View.OnClickListener() {
            @Override public void onClick(View v) {
                String spec = load(a, format).get(sel[0]);
                if (spec != null) host.apply(spec);
            }
        });
        one.addAction("用当前设置覆盖", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Map<String, String> all = load(a, format);
                all.put(sel[0], host.spec());
                store(a, format, all);
                Ui.toast(a, "已覆盖", false);
                m.open(list);
            }
        });
        one.addAction("重命名", new View.OnClickListener() {
            @Override public void onClick(View v) {
                ask(a, "重命名", sel[0], new Named() {
                    @Override public void named(String name) {
                        if (name.equals(sel[0])) return;
                        Map<String, String> all = load(a, format);
                        if (all.containsKey(name)) {
                            Ui.toast(a, "名称已存在", true);
                            return;
                        }
                        Map<String, String> out = new LinkedHashMap<String, String>();   // 保持原来的顺序
                        for (Map.Entry<String, String> e : all.entrySet()) out.put(e.getKey().equals(sel[0]) ? name : e.getKey(), e.getValue());
                        store(a, format, out);
                        m.open(list);
                    }
                });
            }
        });
        one.addAction("删除", new View.OnClickListener() {
            @Override public void onClick(View v) {
                new Ui.Builder(a)
                    .setTitle("删除这个偏好?")
                    .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            Map<String, String> all = load(a, format);
                            all.remove(sel[0]);
                            store(a, format, all);
                            m.open(list);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            }
        });
        return main;
    }

    interface Named {
        void named(String name);
    }

    private static void ask(Activity a, String title, String old, Named cb) {
        ask(a, title, old, "好", NAME_MAX, cb);
    }

    /** 输入一个名称: ok 是确认键的文字, max 是最多保留的字数. */
    static void ask(final Activity a, String title, String old, String ok, final int max, final Named cb) {
        final EditText input = new EditText(a);
        input.setSingleLine(true);
        input.setHint("名称");
        input.setText(old);
        input.setSelectAllOnFocus(true);
        new Ui.Builder(a)
            .setTitle(title)
            .setView(input)
            .setPositiveButton(ok, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) {
                    String s = input.getText().toString().replace('\t', ' ').replace('\n', ' ').trim();
                    if (s.length() > max) s = s.substring(0, max);
                    if (s.length() == 0) Ui.toast(a, "请输入名称", true);
                    else cb.named(s);
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }
}
