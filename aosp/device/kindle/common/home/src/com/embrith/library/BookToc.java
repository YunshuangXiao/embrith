/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * BookToc: The contents panel of both readers: the entries of the book with the changes of the reader (add, rename, delete). */
package com.embrith.library;

import com.embrith.home.Ui;

import android.app.Activity;
import android.content.DialogInterface;
import android.text.SpannedString;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 目录面板. 点一项跳转, 长按一项重命名或删除. 改动只记在 ReadState 里, 不改书文件:
 * 原目录的条目按序号记重命名和删除, 读者加的条目记位置和名称.
 */
final class BookToc {
    /** 各阅读器提供的位置信息. */
    interface Host {
        /** 条目右侧显示的位置. */
        String at(int chunk, int off);

        /** 这个位置在当前页或之前. */
        boolean reached(int chunk, int off);

        /** 当前页的 {chunk, off}. */
        int[] here();

        String defaultName();

        void go(int chunk, int off);
    }

    static final class Item {
        final int chunk, off, id;            // id: 在原目录里的序号, 读者加的是 -1
        final String indent, name;
        final ReadState.TocAdd add;          // 读者加的条目, 原目录的是 null

        Item(int chunk, int off, String indent, String name, int id) {
            this(chunk, off, indent, name, id, null);
        }

        private Item(int chunk, int off, String indent, String name, int id, ReadState.TocAdd add) {
            this.chunk = chunk;
            this.off = off;
            this.indent = indent;
            this.name = name;
            this.id = id;
            this.add = add;
        }
    }

    private static final int NAME_MAX = 60;

    private final Activity a;
    private final ReadMenu menu;
    private final ReadMenu.Panel panel, edit;
    private final ReadState st;
    private final Host host;
    private Item chosen;   // 长按的条目

    BookToc(Activity a, ReadMenu menu, ReadMenu.Panel panel, ReadState st, Host host) {
        this.a = a;
        this.menu = menu;
        this.panel = panel;
        this.st = st;
        this.host = host;
        edit = menu.addSubPanel("目录", panel);
        edit.addAction("重命名", new View.OnClickListener() {
            @Override public void onClick(View v) { rename(); }
        });
        edit.addAction("删除", new View.OnClickListener() {
            @Override public void onClick(View v) { delete(); }
        });
    }

    /** 原目录加上改动: 保持原来的顺序, 加的条目插在第一个位置比它靠后的条目前面. */
    static List<Item> merge(List<Item> book, ReadState st) {
        List<Item> out = new ArrayList<Item>();
        for (Item i : book) {
            if (st.tocGone.contains(i.id)) continue;
            String name = st.tocNames.get(i.id);
            out.add(name == null ? i : new Item(i.chunk, i.off, i.indent, name, i.id));
        }
        for (ReadState.TocAdd t : st.tocAdded) {
            int k = 0;
            while (k < out.size() && (out.get(k).chunk < t.chunk || (out.get(k).chunk == t.chunk && out.get(k).off <= t.off))) k++;
            out.add(k, new Item(t.chunk, t.off, "", t.name, -1, t));
        }
        return out;
    }

    /** 用书里的目录 (可以为空) 填充面板. */
    void show(List<Item> book) {
        final List<Item> items = merge(book, st);
        boolean restore = !book.isEmpty() && !(st.tocAdded.isEmpty() && st.tocNames.isEmpty() && st.tocGone.isEmpty());
        boolean create = book.isEmpty() && st.tocAdded.isEmpty();
        if (items.isEmpty()) {
            panel.message("这本书没有目录");
        } else {
            List<String> names = new ArrayList<String>(), places = new ArrayList<String>();
            int current = -1;
            for (int i = 0; i < items.size(); i++) {
                Item t = items.get(i);
                if (host.reached(t.chunk, t.off)) current = i;
                names.add(t.indent + t.name);
                places.add(host.at(t.chunk, t.off));
            }
            panel.list(names, places, current, new ReadMenu.Pick() {
                @Override public void pick(int which) { host.go(items.get(which).chunk, items.get(which).off); }
            }, new ReadMenu.Pick() {
                @Override public void pick(int which) {
                    chosen = items.get(which);
                    edit.setTitle(new SpannedString(chosen.name));
                    menu.open(edit);
                }
            }, restore ? 2 : 1);
        }
        panel.addAction(create ? "创建目录" : "添加当前页", new View.OnClickListener() {
            @Override public void onClick(View v) { add(); }
        });
        if (restore) {
            panel.addAction("恢复原目录", new View.OnClickListener() {
                @Override public void onClick(View v) { restore(); }
            });
        }
    }

    /** 保存改动并回到目录. */
    private void changed() {
        st.save();
        menu.open(panel);
    }

    private void add() {
        final int[] at = host.here();
        ReadProfile.ask(a, "添加目录条目", host.defaultName(), "确认", NAME_MAX, new ReadProfile.Named() {
            @Override public void named(String name) {
                for (ReadState.TocAdd t : st.tocAdded) {
                    if (t.chunk == at[0] && t.off == at[1]) {   // 同一位置再加一次: 改名
                        t.name = name;
                        changed();
                        return;
                    }
                }
                st.tocAdded.add(new ReadState.TocAdd(at[0], at[1], name));
                changed();
            }
        });
    }

    private void rename() {
        final Item t = chosen;
        ReadProfile.ask(a, "重命名", t.name, "确认", NAME_MAX, new ReadProfile.Named() {
            @Override public void named(String name) {
                if (t.add != null) t.add.name = name;
                else st.tocNames.put(t.id, name);
                changed();
            }
        });
    }

    private void delete() {
        final Item t = chosen;
        confirm("删除这个条目?", "删除", new Runnable() {
            @Override public void run() {
                if (t.add != null) {
                    st.tocAdded.remove(t.add);
                } else {
                    st.tocGone.add(t.id);
                    st.tocNames.remove(t.id);
                }
                changed();
            }
        });
    }

    private void restore() {
        confirm("丢弃对目录的全部改动?", "确认", new Runnable() {
            @Override public void run() {
                st.tocAdded.clear();
                st.tocNames.clear();
                st.tocGone.clear();
                changed();
            }
        });
    }

    private void confirm(String title, String ok, final Runnable yes) {
        new Ui.Builder(a)
            .setTitle(title)
            .setPositiveButton(ok, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int which) { yes.run(); }
            })
            .setNegativeButton("取消", null)
            .show();
    }
}
