/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * Keypad: The number keypad of the reading menu and of the settings dialogs (no input method keyboard). */
package com.embrith.home;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 左边当前值, 右边输入值, 下面 4 行键: 第 10 格删一位 (叉), 第 12 格确认 (对钩). */
public final class Keypad {
    /** 已输入的数字显示成什么. */
    public interface Show { String of(String digits); }

    /** 点了对钩; 返回 false 表示输入无效 (弹窗保持打开). */
    public interface Done { boolean done(String digits); }

    private Keypad() { }

    public static void fill(Context c, LinearLayout box, String hint, final int maxLen, final Show show, final Done ok) {
        final StringBuilder digits = new StringBuilder();
        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Ui.dp(c, 56));
        head.setPadding(Ui.dp(c, 18), 0, Ui.dp(c, 18), 0);
        TextView note = Ui.text(c, "", 15, false);
        note.setText(hint);
        head.addView(note, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView value = Ui.text(c, show.of(""), 24, true);
        head.addView(value);
        box.addView(head);
        int thin = Math.max(1, Ui.dp(c, 1));
        LinearLayout row = null;
        for (int i = 0; i < 12; i++) {
            if (i % 3 == 0) {
                box.addView(line(c), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, thin));
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                box.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 48)));
            } else {
                row.addView(line(c), new LinearLayout.LayoutParams(thin, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            final int k = i;
            final String label = k == 10 ? "0" : String.valueOf(k + 1);
            View key;
            if (k == 9 || k == 11) {
                IconButton b = new IconButton(c, k == 9 ? Icons.CLOSE : Icons.CHECK, "", false, 22, 12);
                b.setGravity(Gravity.CENTER);
                key = b;
            } else {
                TextView t = Ui.text(c, label, 20, false);
                t.setGravity(Gravity.CENTER);
                t.setOnTouchListener(new View.OnTouchListener() {
                    @Override public boolean onTouch(View v, MotionEvent e) {
                        int act = e.getActionMasked();
                        if (act == MotionEvent.ACTION_DOWN) Ui.fade(v, true);
                        else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) Ui.fade(v, false);
                        return false;
                    }
                });
                key = t;
            }
            key.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (k == 11) {
                        ok.done(digits.toString());
                        return;
                    }
                    if (k == 9) {
                        if (digits.length() > 0) digits.setLength(digits.length() - 1);
                    } else if (digits.length() < maxLen) {
                        digits.append(label);
                    }
                    value.setText(show.of(digits.toString()));
                }
            });
            row.addView(key, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
    }

    private static View line(Context c) {
        View v = new View(c);
        v.setBackgroundColor(Color.rgb(0xCC, 0xCC, 0xCC));
        return v;
    }

    /** 带键盘的弹窗, 底部只有 "取消". message 和 above (键盘上方的控件) 可为 null. */
    static void dialog(Activity a, CharSequence title, String message, View above, String hint, int maxLen, Show show, final Done ok) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        if (above != null) box.addView(above);
        final AlertDialog[] d = new AlertDialog[1];
        fill(a, box, hint, maxLen, show, new Done() {
            @Override public boolean done(String digits) {
                if (!ok.done(digits)) return false;
                d[0].dismiss();
                return true;
            }
        });
        Ui.Builder b = new Ui.Builder(a);
        b.setTitle(title);
        if (message != null) b.setMessage(message);
        b.setView(box);
        b.setNegativeButton("取消", null);
        d[0] = b.show();
    }

    /** 没输入时显示 "_". */
    static final Show PLAIN = new Show() {
        @Override public String of(String digits) { return digits.length() == 0 ? "_" : digits; }
    };

    /** 固定 n 位的占位显示; colon 大于 0 时在第 colon 位后加冒号. */
    static Show slots(final int n, final int colon) {
        return new Show() {
            @Override public String of(String digits) {
                StringBuilder s = new StringBuilder();
                for (int i = 0; i < n; i++) {
                    if (i > 0) s.append(i == colon ? " : " : " ");
                    s.append(i < digits.length() ? digits.charAt(i) : '_');
                }
                return s.toString();
            }
        };
    }

    /** 输入的数字; 没输入返回 -1. */
    static int number(String digits) {
        return digits.length() == 0 ? -1 : Integer.parseInt(digits);
    }
}
