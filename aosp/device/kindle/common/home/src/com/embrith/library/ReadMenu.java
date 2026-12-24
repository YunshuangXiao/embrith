/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ReadMenu: The menus of every reading page: the header (back, title, bookmark, bookmarks) and the bottom part (a line of text or
 * an open panel, and buttons like the ones of the home bottom bar). Lists and number input are panels too, not dialogs. */
package com.embrith.library;

import com.embrith.home.Frames;
import com.embrith.home.IconButton;
import com.embrith.home.Icons;
import com.embrith.home.Ui;
import com.embrith.language.T;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.text.SpannedString;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 阅读页面的菜单. 用法: 构造, 按底部从左到右的顺序 addButton 和 addPanel, 再 attach 到页面上. 各格式只决定有哪些按钮和行.
 */
final class ReadMenu {
    interface Actions {
        void back();

        void toggleMark();

        void marks();
    }

    /** 一个可以直接输入的整数. */
    interface Number {
        int get();

        void set(int v);
    }

    /** 列表里点了第 which 项. */
    interface Pick {
        void pick(int which);
    }

    /** 数字键盘上确认了一个范围内的整数. */
    interface Entry {
        void enter(int v);
    }

    private static final int GAP = 12;   // dp: 菜单面板里线, 标题, 分组框之间的间距; 分组框到底部按钮是它的两倍

    private final Activity a;
    private final LinearLayout top, bottom;
    private final TextView info;
    private final IconButton markBtn;
    private final List<IconButton> buttons = new ArrayList<IconButton>();
    private final List<Panel> panels = new ArrayList<Panel>();
    private Panel open;

    ReadMenu(Activity activity, String title, final Actions act) {
        a = activity;

        top = box();
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(4), 0, dp(8), 0);
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        IconButton back = new IconButton(a, Icons.CHEVRON_LEFT, "", false, 24, 16);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.back(); }
        });
        row.addView(back, w);
        TextView name = Ui.text(a, title, 18, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        markBtn = new IconButton(a, Icons.BOOKMARK_PLUS, "添加书签", false, 24, 16);
        markBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.toggleMark(); }
        });
        row.addView(markBtn, w);
        IconButton marks = new IconButton(a, Icons.BOOKMARK, "书签", false, 24, 16);
        marks.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.marks(); }
        });
        row.addView(marks, w);
        top.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        top.addView(Ui.line(a));

        bottom = box();
        bottom.addView(Ui.line(a));
        info = Ui.text(a, "", 14, false);
        info.setGravity(Gravity.CENTER);
        info.setPadding(0, dp(GAP), 0, dp(GAP - 6));   // 底部按钮自身上方有 6dp 内边距
        bottom.addView(info, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private int dp(float v) { return Ui.dp(a, v); }

    private LinearLayout box() {
        LinearLayout b = new LinearLayout(a);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackgroundColor(Color.WHITE);
        b.setClickable(true);   // 菜单的空白处不翻页
        b.setVisibility(View.GONE);
        return b;
    }

    private IconButton dockButton(int icon, String text) {
        IconButton b = new IconButton(a, icon, text, true, 28, 12);
        b.setPadding(b.getPaddingLeft(), b.getPaddingTop(), b.getPaddingRight(), IconButton.dotRoom(a));
        buttons.add(b);
        return b;
    }

    /** 底部的一个直接执行动作的按钮. */
    void addButton(int icon, String text, View.OnClickListener l) {
        dockButton(icon, text).setOnClickListener(l);
    }

    /** 底部的一个按钮和它打开的面板; 再点一次收起. 面板小标题默认和按钮文字相同. */
    Panel addPanel(int icon, String text) {
        final Panel p = new Panel(text, dockButton(icon, text));
        panels.add(p);
        bottom.addView(p.box);
        p.button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPanel(open == p ? null : p); }
        });
        return p;
    }

    /** 没有自己底部按钮的面板 (书签, 字体, 数字键盘); parent 不为 null 时它的按钮保持选中, 点它回到 parent. */
    Panel addSubPanel(String title, Panel parent) {
        Panel p = new Panel(title, parent == null ? null : parent.button);
        panels.add(p);
        bottom.addView(p.box);
        return p;
    }

    /** 和 of 共用一个底部按钮的另一页面板. */
    Panel addTwin(String title, Panel of) {
        Panel p = new Panel(title, of.button);
        panels.add(p);
        bottom.addView(p.box);
        return p;
    }

    /** 打开面板; 已经打开就收起. */
    void toggle(Panel p) {
        showPanel(open == p ? null : p);
    }

    void open(Panel p) {
        showPanel(p);
    }

    boolean isOpen(Panel p) {
        return open == p;
    }

    /** 排好底部按钮, 把菜单加到页面上 (隐藏状态). */
    void attach(FrameLayout root) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Frames.edge(a), 0, Frames.edge(a), 0);
        for (IconButton b : buttons) {   // 两端的按钮贴页边距, 按钮之间间隔相等
            if (row.getChildCount() > 0) row.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
            row.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        bottom.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bottom.setPadding(0, 0, 0, dp(Frames.barBottomDp(a)));
        root.addView(top, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        root.addView(bottom, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    /** 从页面上撤下, 用于重建菜单. */
    void detach(FrameLayout root) {
        root.removeView(top);
        root.removeView(bottom);
    }

    void show() {
        showPanel(null);
        top.setVisibility(View.VISIBLE);
        bottom.setVisibility(View.VISIBLE);
    }

    /** 返回 false 表示菜单本来就没显示. */
    boolean hide() {
        if (top.getVisibility() != View.VISIBLE) return false;
        top.setVisibility(View.GONE);
        bottom.setVisibility(View.GONE);
        return true;
    }

    void setMarked(boolean marked) {
        markBtn.setLabel(marked ? "取消书签" : "添加书签");
        markBtn.setIcon(marked ? Icons.BOOKMARK_MINUS : Icons.BOOKMARK_PLUS);
    }

    /** 没有打开面板时显示的一行字 (页码或进度). */
    void setInfo(String s) {
        info.setText(s);
    }

    private void showPanel(Panel p) {
        open = p;
        info.setVisibility(p == null ? View.VISIBLE : View.GONE);
        for (Panel q : panels) {
            boolean on = q == p;
            if (on && q.onOpen != null) q.onOpen.run();
            q.box.setVisibility(on ? View.VISIBLE : View.GONE);
        }
        for (IconButton b : buttons) {
            boolean on = p != null && p.button == b;
            b.setBold(on);
            b.setDot(on);
        }
    }

    /** 按住时变淡, 和设置页一样. */
    private void pressable(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) Ui.fade(v, true);
                else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) Ui.fade(v, false);
                return false;
            }
        });
    }

    /** 让数值可以点开数字键盘输入 0 到 max; 数值加下划线表示可点. */
    void typable(final Panel owner, TextView value, String title, final String unit, final int max, final Number n) {
        typable(owner, value, title, "", unit, max, n);
    }

    /** sign 显示在数值前面 (裁边用 "-"), 输入的仍是正数. */
    void typable(final Panel owner, TextView value, String title, final String sign, final String unit, final int max, final Number n) {
        final Panel pad = addSubPanel(title, owner);
        value.getPaint().setUnderlineText(true);
        value.setMinHeight(dp(52));
        pressable(value);
        value.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                pad.sign = sign;
                pad.keypad(" " + unit, (n.get() == 0 ? "" : sign) + n.get() + " " + unit, 0, max, "好", "超出范围", new Entry() {
                    @Override public void enter(int x) {
                        n.set(x);
                        showPanel(owner);
                    }
                });
                showPanel(pad);
            }
        });
    }

    /** 按页滑动的列表: 高度最多半屏多一点, 放不下时右边常驻一条滑动条 (系统自带的在墨水屏上太淡). */
    private static final class MenuList extends ListView {
        private final Paint paint = new Paint();

        MenuList(Context c) {
            super(c);
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(View.OVER_SCROLL_NEVER);
            setSelector(new ColorDrawable(Color.TRANSPARENT));
            setCacheColorHint(Color.TRANSPARENT);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int cap = getResources().getDisplayMetrics().heightPixels * 55 / 100;
            if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED) cap = Math.min(cap, MeasureSpec.getSize(heightSpec));
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
        }

        @Override
        public void draw(Canvas canvas) {
            super.draw(canvas);
            int range = computeVerticalScrollRange(), extent = computeVerticalScrollExtent();
            if (range <= extent) return;
            float inset = Ui.dp(getContext(), 6), w = Ui.dp(getContext(), 4);
            float track = getHeight() - 2 * inset;
            float h = Math.max(Ui.dp(getContext(), 24), track * extent / range);
            float y = inset + (track - h) * computeVerticalScrollOffset() / (range - extent);
            float x = getWidth() - inset - w;
            paint.setColor(Color.rgb(0xCC, 0xCC, 0xCC));
            canvas.drawRect(x + w / 2 - 0.5f, inset, x + w / 2 + 0.5f, inset + track, paint);
            paint.setColor(Color.BLACK);
            canvas.drawRect(x, y, x + w, y + h, paint);
        }
    }

    /** 按住的那一行变淡. */
    private View.OnTouchListener fadeRows(final ListView list) {
        return new View.OnTouchListener() {
            private View cur;

            @Override public boolean onTouch(View v, MotionEvent e) {
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    int pos = list.pointToPosition((int) e.getX(), (int) e.getY());
                    cur = pos < 0 ? null : list.getChildAt(pos - list.getFirstVisiblePosition());
                    if (cur != null) Ui.fade(cur, true);
                } else if ((act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) && cur != null) {
                    Ui.fade(cur, false);
                    cur = null;
                }
                return false;
            }
        };
    }

    /** 列表的一行; 当前项加粗并带圆点. 书里的文字不经过语言表, 所以用 SpannedString. */
    private View listRow(String text, boolean current) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(18), dp(8), dp(18), dp(8));
        TextView t = Ui.text(a, "", 18, current);
        t.setText(new SpannedString(text));
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (current) {
            View dot = new View(a);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(Color.BLACK);
            dot.setBackground(d);
            row.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        }
        return row;
    }

    /** 键盘里的一格. */
    private TextView key(String label, int sp, View.OnClickListener l) {
        TextView t = Ui.text(a, label, sp, false);
        t.setGravity(Gravity.CENTER);
        pressable(t);
        t.setOnClickListener(l);
        return t;
    }

    private View keyLine(int w, int h) {
        View v = new View(a);
        v.setBackgroundColor(Color.rgb(0xCC, 0xCC, 0xCC));
        v.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        return v;
    }

    /** 面板顶部的切换项连同它下面的分隔线. */
    static final class TabBar {
        private final LinearLayout group;
        private final View row;

        private TabBar(LinearLayout group, View row) {
            this.group = group;
            this.row = row;
        }

        void setVisible(boolean on) {
            int i = group.indexOfChild(row), v = on ? View.VISIBLE : View.GONE;
            row.setVisibility(v);
            if (i + 1 < group.getChildCount()) group.getChildAt(i + 1).setVisibility(v);
        }
    }

    /** 一个面板: 小标题和设置页那样的圆角分组. */
    final class Panel {
        private final LinearLayout box, group;
        private final TextView title;
        private final IconButton button;
        private Runnable onOpen;
        private String sign = "";   // 数字键盘里数值前面的符号

        private Panel(String text, IconButton b) {
            button = b;
            box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(0, 0, 0, dp(2 * GAP - 6));
            title = Ui.text(a, text, 15, false);
            title.setIncludeFontPadding(false);
            title.setPadding(dp(34), dp(GAP), dp(34), 0);
            box.addView(title);
            group = Ui.addGroup(box);
            ((LinearLayout.LayoutParams) group.getLayoutParams()).setMargins(dp(16), dp(GAP), dp(16), 0);
            box.setVisibility(View.GONE);
        }

        /** 子面板: 小标题换成带返回箭头的按钮. */
        private Panel(String text, final Panel parent) {
            this(text, parent.button);
            box.removeView(title);
            IconButton head = new IconButton(a, Icons.CHEVRON_LEFT, text, false, 16, 15);
            head.setPadding(dp(34), dp(GAP), dp(34), dp(GAP));
            head.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showPanel(parent); }
            });
            box.addView(head, 0, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ((LinearLayout.LayoutParams) group.getLayoutParams()).topMargin = 0;
        }

        void setTitle(String s) {
            title.setText(s);
        }

        /** 每次打开面板前执行, 用来刷新数值. */
        void onOpen(Runnable r) {
            onOpen = r;
        }

        /** 菜单面板里的行比设置页矮一些, 给页面多留地方. */
        private void add(View row) {
            row.setMinimumHeight(dp(56));
            Ui.add(group, row);
        }

        void addSwitch(String label, boolean on, Ui.OnToggle cb) {
            add(Ui.switchRow(a, label, on, cb));
        }

        /** 整个面板只显示一句话. */
        void message(String s) {
            group.removeAllViews();
            TextView t = Ui.text(a, s, 18, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(18), 0, dp(18), 0);
            add(t);
        }

        /** 整个面板换成一个列表, 打开时停在 current (没有当前项传 -1). */
        void list(final List<String> items, final int current, final Pick cb) {
            group.removeAllViews();
            ListView list = new MenuList(a);
            list.setDivider(new InsetDrawable(new ColorDrawable(Color.rgb(0xEC, 0xEC, 0xEC)), dp(16), 0, dp(16), 0));
            list.setDividerHeight(Math.max(1, dp(1)));
            list.setAdapter(new BaseAdapter() {
                @Override public int getCount() { return items.size(); }
                @Override public Object getItem(int i) { return items.get(i); }
                @Override public long getItemId(int i) { return i; }
                @Override public View getView(int i, View old, ViewGroup parent) { return listRow(items.get(i), i == current); }
            });
            list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                @Override public void onItemClick(AdapterView<?> parent, View v, int i, long id) { cb.pick(i); }
            });
            if (current > 0) list.setSelectionFromTop(current, dp(52));
            list.setOnTouchListener(new Ui.PageSwipe(list, fadeRows(list)));   // 和弹窗里的列表一样: 上下滑一次翻一页
            group.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        /** 整个面板换成数字键盘, 输入 min 到 max 的整数. */
        void keypad(final String suffix, String hint, final int min, final int max, String ok, final String error, final Entry entry) {
            group.removeAllViews();
            final StringBuilder digits = new StringBuilder();
            LinearLayout head = new LinearLayout(a);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setMinimumHeight(dp(56));
            head.setPadding(dp(18), 0, dp(18), 0);
            final TextView value = Ui.text(a, sign + "_" + suffix, 24, true);
            head.addView(value, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView note = Ui.text(a, "", 15, false);
            note.setText(hint);
            head.addView(note);
            group.addView(head);
            String[] keys = { "1", "2", "3", "4", "5", "6", "7", "8", "9", "删除", "0", ok };
            LinearLayout row = null;
            for (int i = 0; i < keys.length; i++) {
                if (i % 3 == 0) {
                    group.addView(keyLine(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
                    row = new LinearLayout(a);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    group.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
                } else {
                    row.addView(keyLine(Math.max(1, dp(1)), ViewGroup.LayoutParams.MATCH_PARENT));
                }
                final int k = i;
                final String label = keys[i];
                TextView t = key(label, k == 9 || k == 11 ? 17 : 20, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (k == 11) {
                            int n = digits.length() == 0 ? -1 : Integer.parseInt(digits.toString());
                            if (n < min || n > max) Ui.toast(a, error, true);
                            else entry.enter(n);
                            return;
                        }
                        if (k == 9) {
                            if (digits.length() > 0) digits.setLength(digits.length() - 1);
                        } else if (digits.length() < String.valueOf(max).length()) {
                            digits.append(label);
                        }
                        value.setText(sign + (digits.length() == 0 ? "_" : digits.toString()) + suffix);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (k == 11) {
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(Color.BLACK);
                    bg.setCornerRadius(dp(8));
                    t.setBackground(bg);
                    t.setTextColor(Color.WHITE);
                    lp.setMargins(dp(6), dp(6), dp(6), dp(6));
                }
                row.addView(t, lp);
            }
        }

        /** 当前语言的文字, 用于拼接出的提示. */
        String text(String zh) {
            return T.t(a, zh);
        }

        /** 右侧带值和 > 的行. */
        Ui.Row addNav(String label, View.OnClickListener l) {
            Ui.Row r = Ui.nav(a, label, "", l);
            add(r);
            return r;
        }

        /** 名称, 圆形减号, 数值, 圆形加号; 返回数值的文字框. */
        TextView addStep(String label, View.OnClickListener minus, View.OnClickListener plus) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(18), 0, dp(4), 0);
            row.addView(Ui.text(a, label, 18, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView value = Ui.text(a, "", 18, false);
            value.setGravity(Gravity.CENTER);
            row.addView(roundButton(Icons.MINUS, minus), new LinearLayout.LayoutParams(dp(52), dp(52)));
            row.addView(value, new LinearLayout.LayoutParams(dp(68), ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(roundButton(Icons.PLUS, plus), new LinearLayout.LayoutParams(dp(52), dp(52)));
            add(row);
            return value;
        }

        /** 小标题右边的一行小字. */
        void note(String s) {
            int at = box.indexOfChild(title);
            box.removeView(title);
            LinearLayout head = new LinearLayout(a);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView n = Ui.text(a, s, 12, false);
            n.setPadding(0, dp(GAP), dp(34), 0);
            head.addView(n);
            box.addView(head, at);
        }

        /** 分组顶部的一排切换项, 选中的是黑底白字. 返回值用来显示或隐藏这一排. */
        TabBar addTabs(String[] labels, int selected, final Pick cb) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < labels.length; i++) {
                final int k = i;
                TextView t = key(labels[i], 17, new View.OnClickListener() {
                    @Override public void onClick(View v) { cb.pick(k); }
                });
                if (i == selected) {
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(Color.BLACK);
                    bg.setCornerRadius(dp(8));
                    t.setBackground(bg);
                    t.setTextColor(Color.WHITE);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
                lp.setMargins(dp(8), dp(6), dp(8), dp(6));
                row.addView(t, lp);
            }
            add(row);
            return new TabBar(group, row);
        }

        /** 单独一行的动作, 如重置. */
        void addAction(String label, View.OnClickListener l) {
            add(Ui.row(a, label, "", l));
        }

        /** 直径 36dp 的圆框按钮, 可点区域 52dp. */
        private IconButton roundButton(int icon, View.OnClickListener l) {
            IconButton b = new IconButton(a, icon, "", false, 20, 12);
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(Color.TRANSPARENT);
            ring.setStroke(dp(1.5f), Ui.LINE);
            b.setBackground(new InsetDrawable(ring, dp(8)));
            b.setPadding(0, 0, 0, 0);
            b.setGravity(Gravity.CENTER);
            b.setOnClickListener(l);
            return b;
        }
    }
}
