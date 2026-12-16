/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * GuideActivity: The first-run guide (opened once by the desktop, and from Settings > System). */
package com.embrith.home;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Six pages: a picture drawn by GuideView, a title and a few lines. "guide_seen" is written when the guide opens, so it comes up once. */
public class GuideActivity extends Activity {
    static final String SEEN = "guide_seen";
    private static final String[] TITLES = { "屏幕边缘手势", "左上角长按", "两指截图", "添加书库文件夹", "安装 apk", "更多", "彩色显示" };
    private static final String[] BODIES = {
        "手指贴着屏幕上边或下边开始, 向屏幕里面滑出一段.\n上边左半往下滑: 刷新屏幕. 上边右半往下滑: 下拉面板.\n下边左半往上滑: 回到桌面. 下边右半往上滑: 返回.",
        "单指按住屏幕左上角不动 3 秒, 弹出菜单: 重启 Embrith, 退出 Embrith, 重启 Kindle, 还有 设置 和 取消.\n安卓没有响应时, 再过约 4 秒会自动退出 Embrith, 回到 Kindle (不会关机).",
        "两根手指同时短按屏幕对角的两个角, 屏幕闪一下就是截好了.\n截图保存在 Kindle 存储的 embrith/screenshots 文件夹里.",
        "安卓里的应用 (包括书库) 默认只能访问安卓自己的存储, 看不到 Kindle 的文件夹, 要先共享.\n1. 把书放进 Kindle 存储里的文件夹.\n2. 设置 > 系统 > 共享文件夹, 选中放书的文件夹 (只读共享给安卓), 重启 Embrith 后生效.\n3. 设置 > 书库 > 书库位置 > 选择文件夹, 在 Kindle 文件夹下选放书的文件夹.\n4. 回到书库页, 点书开始阅读.",
        "1. 用 USB 把 apk 拷到 Kindle 存储的任意位置.\n2. 设置 > 系统 > 安装应用, 选中 apk.\n3. 由 Kindle 侧静默安装, 一般要一两分钟.\n装好的应用默认也看不到 Kindle 的文件夹, 需要读取时先在 设置 > 系统 > 共享文件夹 里共享.",
        "单指, 双指的点按和滑动等手势, 可以在 设置 > 个性化 > 手势 里自定义, 也可以一键恢复默认.\n想再看这份说明: 设置 > 系统 > 使用说明.",
        "这台设备是彩色屏幕. 打开彩色显示后, 才会用到色彩方案和主题色; 关闭则显示为灰度.\n选择后立即生效, 以后也可以在 设置 > 显示 里修改." };

    private int idx;
    private int[] order;   // page ids in the order shown; the color page (id 6) only when the panel is a color panel
    private LinearLayout colorBox;
    private GuideView pic;
    private TextView count, title, body;
    private Ui.FlatButton prev, next;

    /** again: opened from Settings (the top button says close, not skip). */
    static void open(Context c, boolean again) {
        c.startActivity(new Intent(c, GuideActivity.class).putExtra("again", again));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Prefs.putStr(this, SEEN, "1");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(android.graphics.Color.WHITE);
        root.addView(Ui.header(this, "", null), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, Ui.HEADER_DP)));
        int side = Ui.dp(this, 16);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(side, 0, side, 0);
        count = Ui.text(this, "", 17, false);
        top.addView(count, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Ui.FlatButton skip = Ui.button(this, getIntent().getBooleanExtra("again", false) ? "关闭" : "跳过");
        skip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        top.addView(skip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        order = "1".equals(Ctl.text("color_supported")) ? new int[] { 0, 1, 2, 3, 4, 6, 5 } : new int[] { 0, 1, 2, 3, 4, 5 };
        pic = new GuideView(this);
        root.addView(pic, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        colorBox = new LinearLayout(this);
        colorBox.setOrientation(LinearLayout.VERTICAL);
        colorBox.setGravity(Gravity.CENTER_VERTICAL);
        colorBox.setPadding(side, 0, side, 0);
        colorBox.setVisibility(View.GONE);
        root.addView(colorBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        title = Ui.text(this, "", 22, true);
        title.setPadding(side, Ui.dp(this, 8), side, Ui.dp(this, 4));
        root.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        body = Ui.text(this, "", 17, false);
        body.setLineSpacing(Ui.dp(this, 4), 1f);
        body.setPadding(side, 0, side, Ui.dp(this, 8));
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(side, 0, side, Ui.dp(this, 16));
        prev = Ui.button(this, "上一页");
        next = Ui.button(this, "下一页");
        prev.setBackground(Ui.outline(this));
        next.setBackground(Ui.outline(this));
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { show(idx - 1); }
        });
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (idx >= order.length - 1) finish(); else show(idx + 1);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = Ui.dp(this, 8);
        bar.addView(prev, lp);
        bar.addView(next, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        show(0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (colorBox != null && order[idx] == 6) fillColor();   // back from the choice or theme color page
    }

    private void show(int i) {
        idx = i;
        int id = order[i];
        boolean color = id == 6;
        count.setText((i + 1) + " / " + order.length);
        title.setText(Ui.t(this, TITLES[id]));
        body.setText(Ui.t(this, BODIES[id]));
        pic.setPage(id);
        pic.setVisibility(color ? View.GONE : View.VISIBLE);
        colorBox.setVisibility(color ? View.VISIBLE : View.GONE);
        if (color) fillColor();
        prev.setVisibility(i == 0 ? View.INVISIBLE : View.VISIBLE);
        next.setText(i == order.length - 1 ? "完成" : "下一页");
    }

    /** The color page: the same switch, style choice and theme color page as Settings > Display (Ctl keys COLOR and COLOR_STYLE). */
    private void fillColor() {
        colorBox.removeAllViews();
        LinearLayout g = Ui.group(this);
        Ui.add(g, Ui.switchRow(this, "彩色显示", "1".equals(Ctl.get("COLOR", "0")), new Ui.OnToggle() {
            @Override public void toggled(boolean on) { Ctl.set("COLOR", on ? "1" : "0"); }
        }));
        java.util.List<String> st = Ctl.lines("color_styles");
        if (st != null && !st.isEmpty()) {
            final String[] ids = new String[st.size()];
            final String[] text = new String[st.size()];
            for (int k = 0; k < ids.length; k++) {
                String[] kv = st.get(k).split("\t", 2);
                ids[k] = kv[0].trim();
                text[k] = kv.length > 1 ? kv[1].trim() : ids[k];
            }
            int cur = ChoiceActivity.indexOf(ids, Ctl.get("COLOR_STYLE", ids[0]));
            Ui.add(g, Ui.nav(this, "色彩方案", text[cur >= 0 ? cur : 0], new View.OnClickListener() {
                @Override public void onClick(View v) {
                    ChoiceActivity.open(GuideActivity.this, "色彩方案", ids, text, "ctl", "COLOR_STYLE", ids[0], "选中后立即生效; 只在开启彩色显示时有效");
                }
            }));
        }
        Ui.add(g, Ui.nav(this, "主题色", "", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(GuideActivity.this, AccentActivity.class)); }
        }));
        colorBox.addView(g, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
}
