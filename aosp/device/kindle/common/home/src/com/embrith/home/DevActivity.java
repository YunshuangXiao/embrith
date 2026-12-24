/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * DevActivity: Developer options page: the developer mode master switch, log writing, USB detection and display tuning. */
package com.embrith.home;

import android.app.Activity;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * 高级与兼容性 > 开发者选项. 开发者模式是总开关: 关闭时其余项置灰, 并全部恢复默认值.
 * 值都在 ctl/conf; 默认值与 conf/default.conf, kdispd.c 的 conf_defaults 一致.
 */
public class DevActivity extends Activity {
    private static final String[][] DEFAULTS = {
        { "LOG_FILE", "0" }, { "USB_CHECK", "1" }, { "LOCAL_WFM", "du" }, { "PAGE_WFM", "gc16" }, { "SETTLE_MS", "200" },
        { "FAST_MS", "250" }, { "SCROLL_MS", "900" }, { "UI_PCT", "10" }, { "PAGE_ANIM", "1" }, { "ANIM_DIR", "2" },
        { "ANIM_IMG_PCT", "20" } };

    private static final String DEV_NOTE = "给开发和调试用, 普通使用请保持关闭. 打开后下面的选项才能设置; 关闭时下面的选项全部恢复默认值. 开发者模式下次启动 Embrith 时生效(可以用电源页的重启 Embrith).\n\n"
        + "打开后权限的变化:\n"
        + "1. 安装: 启动时, Kindle 上 embrith 文件夹的 src 里有什么就覆盖安装什么: 不校验文件是否完整, 不比较版本号, 版本更低, 内容缺失或损坏的包也会被装上, 可能导致 Embrith 无法启动. 只覆盖放进 src 的文件, 没放的保持不变. 被替换的文件会保留 .old 副本, 本次安卓启动成功后才删除; 启动不成功, 下次运行时自动还原.\n"
        + "2. 提示: 安装过程中的屏幕提示会多停留几秒, 方便查看.\n\n"
        + "不受影响: 你的设置, 壁纸, 截图和应用数据不会被安装动作改动.\n"
        + "关闭后恢复普通模式: 更新包必须完整, 校验通过, 并且版本号更高才会安装.";

    private Ui.SwitchRow master;
    private final List<View> subs = new ArrayList<View>();
    private final List<Runnable> binds = new ArrayList<Runnable>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout body = Ui.page(this, "开发者选项", null, null, true);
        LinearLayout g = Ui.addGroup(body);
        master = Ui.switchRow(this, "开发者模式", devOn(), new Ui.OnToggle() {
            @Override public void toggled(boolean on) { if (on) askDevRisk(); else turnOff(); }
        });
        Ui.add(g, master);

        Ui.caption(body, "调试");
        g = Ui.addGroup(body);
        toggle(g, "日志写入存储", "LOG_FILE", "0");
        toggle(g, "USB 连接检测", "USB_CHECK", "1");

        Ui.caption(body, "刷新参数");
        g = Ui.addGroup(body);
        choice(g, "局部刷新波形", "LOCAL_WFM", "du", new String[] { "du", "a2", "auto" }, new String[] { "DU", "A2", "自动" },
            "局部小范围变化用的波形. 默认 DU.");
        choice(g, "大区域刷新波形", "PAGE_WFM", "gc16", new String[] { "gc16", "gl16", "reagl" }, new String[] { "GC16", "GL16", "REAGL" },
            "大区域局部刷新和补刷用的波形. 默认 GC16.");
        choice(g, "稳定时间", "SETTLE_MS", "200", new String[] { "100", "200", "400", "800" },
            new String[] { "100 ms", "200 ms", "400 ms", "800 ms" }, "画面停止变化这么久之后补刷. 默认 200 ms.");
        choice(g, "快速刷新窗口", "FAST_MS", "250", new String[] { "150", "250", "400", "600" },
            new String[] { "150 ms", "250 ms", "400 ms", "600 ms" }, "帧间隔小于它时按快速刷新处理. 默认 250 ms.");
        choice(g, "滚动合并窗口", "SCROLL_MS", "900", new String[] { "500", "900", "1500", "2000" },
            new String[] { "500 ms", "900 ms", "1500 ms", "2000 ms" }, "滑动页面时帧间隔小于它按滚动处理. 默认 900 ms.");
        choice(g, "局部更新判定阈值", "UI_PCT", "10", new String[] { "5", "10", "20", "30" },
            new String[] { "5%", "10%", "20%", "30%" }, "变化带不超过屏幕的这个比例算局部更新. 默认 10%.");

        Ui.caption(body, "翻页动画");
        g = Ui.addGroup(body);
        toggle(g, "硬件翻页动画", "PAGE_ANIM", "1");
        choice(g, "翻页动画方向", "ANIM_DIR", "2", new String[] { "0", "1", "2", "3" }, new String[] { "向下", "向上", "向左", "向右" },
            "下一页的动画方向, 上一页相反. 默认向左.");
        choice(g, "图文页免动画阈值", "ANIM_IMG_PCT", "20", new String[] { "0", "10", "20", "40", "60" },
            new String[] { "0%", "10%", "20%", "40%", "60%" }, "图片页和文字页之间翻页时不用动画; 按中间灰像素的占比区分, 0% 表示总是动画. 默认 20%.");

        Ui.note(this, body, "开发者选项", "开发者模式\t关闭时其余选项置灰并恢复默认值.\n\n"
            + "日志写入存储\t调试日志持续写入 embrith 文件夹的 logs 目录, 占用存储和闪存寿命, 不会自动清理; 日志可能含 Wi-Fi 名称和应用包名. 下次启动 Embrith 时生效.\n\n"
            + "USB 连接检测\t关闭后插电脑不显示 USB 页面和弹出按钮, 立即生效.");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private static boolean devOn() { return "1".equals(Ctl.get("DEV_MODE", "0")); }

    private void toggle(LinearLayout g, String label, final String key, final String def) {
        final Ui.SwitchRow r = Ui.switchRow(this, label, "1".equals(Ctl.get(key, def)), new Ui.OnToggle() {
            @Override public void toggled(boolean on) { Ctl.set(key, on ? "1" : "0"); }
        });
        Ui.add(g, r);
        subs.add(r);
        binds.add(new Runnable() { @Override public void run() { r.setOn("1".equals(Ctl.get(key, def))); } });
    }

    private void choice(LinearLayout g, final String label, final String key, final String def, final String[] ids,
                        final String[] text, final String note) {
        final Ui.Row r = Ui.nav(this, label, "", new View.OnClickListener() {
            @Override public void onClick(View v) { ChoiceActivity.open(DevActivity.this, label, ids, text, "ctl", key, def, note); }
        });
        Ui.add(g, r);
        subs.add(r);
        binds.add(new Runnable() {
            @Override public void run() {
                String cur = Ctl.get(key, def);
                int i = ChoiceActivity.indexOf(ids, cur);
                r.setValue(i >= 0 ? text[i] : cur);
            }
        });
    }

    /** 按 ctl/conf 更新各行; 总开关关闭时其余行置灰.  */
    private void refresh() {
        boolean on = devOn();
        master.setOn(on);
        for (Runnable b : binds) b.run();
        for (View v : subs) {
            v.setEnabled(on);
            v.setAlpha(on ? 1f : 0.35f);
        }
    }

    private void turnOff() {
        Ctl.set("DEV_MODE", "0");
        for (String[] d : DEFAULTS) Ctl.set(d[0], d[1]);
        refresh();
    }

    private void askDevRisk() {
        new Ui.Builder(this).setTitle("开发者模式")
            .setMessage(DEV_NOTE)
            .setPositiveButton("我了解, 开启", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { Ctl.set("DEV_MODE", "1"); refresh(); }
            })
            .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { master.setOn(false); }
            })
            .setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override public void onCancel(DialogInterface d) { master.setOn(false); }
            }).show();
    }
}