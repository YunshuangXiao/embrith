/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * SyncActivity: Pairing of the devices that sync with each other (Settings, Network, Multi-device sync). */
package com.embrith.home;

import android.app.Activity;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/** 组网页: 请求写 ctl/sync_req, 页面打开期间用 ctl/sync_keep 续期, 结果从 ctl/sync 读 (sync-toggle.sh). */
public class SyncActivity extends Activity {
    private final Handler handler = new Handler();
    private LinearLayout box;
    private String shown = "";
    private String lastMsg = "";
    private boolean alive;
    private boolean refreshed;   // 打开页面后已扫描过一次小组设备
    private int ticks;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            if (ticks++ % 3 == 0) Ctl.request("sync_keep");
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout body = Ui.page(this, "多设备同步", null);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        body.addView(box);
    }

    @Override
    protected void onResume() {
        super.onResume();
        alive = true;
        shown = "";
        lastMsg = "";
        ticks = 1;   // open 本身会续期
        refreshed = false;
        Ctl.remove("sync");   // 旧结果不当作本次的
        Ctl.put("sync_req", "open");
        handler.postDelayed(tick, 500);
    }

    @Override
    protected void onPause() {
        alive = false;
        handler.removeCallbacksAndMessages(null);
        Ctl.put("sync_req", "hide");   // 同步后的 2 分钟监听不随页面关闭
        super.onPause();
    }

    private void refresh() {
        List<String> lines = Ctl.lines("sync");
        if (lines == null) lines = new ArrayList<String>();
        StringBuilder key = new StringBuilder("k");
        for (String l : lines) key.append(l).append('\n');
        if (key.toString().equals(shown)) return;
        shown = key.toString();

        String gid = "-", pin = "", busy = "", msg = "", self = "";
        List<String[]> mates = new ArrayList<String[]>();
        List<String[]> peers = new ArrayList<String[]>();
        for (String l : lines) {
            int i = l.indexOf('=');
            if (i < 0) continue;
            String k = l.substring(0, i), v = l.substring(i + 1);
            if (k.equals("gid")) gid = v;
            else if (k.equals("pin")) pin = v;
            else if (k.equals("busy")) busy = v;
            else if (k.equals("msg")) msg = v;
            else if (k.equals("self")) self = v;
            else if (k.equals("mate")) {
                String[] p = v.split("\\|", 2);
                if (p.length == 2) mates.add(p);
            }
            else if (k.equals("peer")) {
                String[] p = v.split("\\|", 3);
                if (p.length == 3) peers.add(p);
            }
        }
        final boolean member = !gid.equals("-");
        final boolean syncing = busy.equals("sync");
        if (member && !refreshed && !syncing) { refreshed = true; Ctl.put("sync_req", "refresh"); }

        box.removeAllViews();
        LinearLayout g = Ui.addGroup(box);
        Ui.add(g, Ui.row(this, "组网状态", member ? Ui.t(this, "已组网") + " " + gid : "未组网", null));
        Ui.add(g, Ui.row(this, "显示配对码", pin, new View.OnClickListener() {
            @Override public void onClick(View v) { Ctl.put("sync_req", "pin"); }
        }));
        Ui.add(g, Ui.row(this, "扫描设备", busy.equals("scan") ? "扫描中..." : "", new View.OnClickListener() {
            @Override public void onClick(View v) { Ctl.put("sync_req", "scan"); }
        }));
        if (member) Ui.add(g, Ui.row(this, "同步", syncing ? "同步中..." : "", new View.OnClickListener() {
            @Override public void onClick(View v) { Ctl.put("sync_req", "sync"); }
        }));
        if (member) Ui.add(g, Ui.row(this, "退出组网", "", new View.OnClickListener() {
            @Override public void onClick(View v) { askLeave(); }
        }));

        if (member) {
            Ui.caption(box, "小组设备");
            LinearLayout devs = Ui.addGroup(box);
            Ui.add(devs, Ui.row(this, self, "本机", null));
            for (String[] m : mates) Ui.add(devs, Ui.row(this, m[1], m[0].equals("1") ? "在线" : "未发现", null));
        }

        List<String[]> others = new ArrayList<String[]>();   // 组内设备已在上面列出
        for (String[] p : peers) if (!member || !p[1].equals(gid)) others.add(p);
        if (!others.isEmpty()) {
            Ui.caption(box, "可加入的设备");
            LinearLayout list = Ui.addGroup(box);
            for (final String[] p : others) {
                Ui.add(list, Ui.row(this, p[2], p[0], new View.OnClickListener() {
                    @Override public void onClick(View v) { askPin(p[0], p[2]); }
                }));
            }
        }
        Ui.note(this, box, "多设备同步", "组网方法\t两台设备连同一个 Wi-Fi 并都打开本页. 一台点\"显示配对码\", 另一台点\"扫描设备\", 选中它后输入配对码. 配对码 2 分钟内有效, 只能用一次.\n\n"
            + "同步\t在任一设备上点\"同步\", 与已打开本页或刚点过\"同步\"的组内设备双向合并阅读位置, 书签, 阅读时长, 最近阅读和书籍属性. 只处理两台都有的书, 不传书.\n\n"
            + "小组设备\t打开本页时查找一次组内设备. 对方也打开本页时显示为在线.\n\n"
            + "安全说明\t传输没有加密, 配对时同一网络里抓包的人可以算出配对码, 只在可信的网络里配对.");

        if (!msg.equals(lastMsg)) {
            lastMsg = msg;
            String text = message(msg.split(" ")[0]);
            if (text != null) Ui.toast(this, text, true);
        }
    }

    private static String message(String code) {
        if (code.equals("nonet")) return "未联网";
        if (code.equals("none")) return "没有找到设备";
        if (code.equals("joined")) return "组网成功";
        if (code.equals("badpin")) return "配对码不正确";
        if (code.equals("expired")) return "配对码已失效, 请在对方设备上重新显示";
        if (code.equals("noconnect")) return "连接不上对方设备";
        if (code.equals("fail")) return "操作失败";
        if (code.equals("synced")) return "同步完成";
        if (code.equals("nopeer")) return "没有在线的组内设备, 对方需打开本页";
        if (code.equals("clock")) return "两台设备时间相差超过 5 分钟, 未同步";
        if (code.equals("syncfail")) return "同步失败";
        return null;
    }

    private void askPin(final String ip, String name) {
        final EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_NUMBER);
        in.setHint(Ui.t(this, "对方设备显示的 6 位配对码"));
        new Ui.Builder(this).setTitle(name).setView(in)
            .setPositiveButton("好", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    String pin = in.getText().toString().trim();
                    if (pin.matches("\\d{6}")) Ctl.putSecret("sync_req", "join " + ip + " " + pin);
                    else Ui.toast(SyncActivity.this, "配对码是 6 位数字", true);
                }
            })
            .setNegativeButton("取消", null).show();
    }

    private void askLeave() {
        new Ui.Builder(this).setTitle("退出组网")
            .setMessage("退出后本机不再与组内设备同步, 再次加入需要重新配对.")
            .setPositiveButton("退出组网", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { Ctl.put("sync_req", "leave"); }
            })
            .setNegativeButton("取消", null).show();
    }
}
