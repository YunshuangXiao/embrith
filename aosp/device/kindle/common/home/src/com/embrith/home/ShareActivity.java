/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ShareActivity: Shows the QR code and the address of the LAN file sharing (Settings, Network, Embrith sharing). */
package com.embrith.home;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Map;

/** 扫码访问: 二维码由主机侧生成 (ctl/share_qr.png), 地址来自状态里的 SHARE_URL. */
public class ShareActivity extends Activity {
    private final Handler handler = new Handler();
    private LinearLayout box;
    private String shown = "";
    private boolean alive;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            Ctl.request("status_req");
            handler.postDelayed(new Runnable() { @Override public void run() { if (alive) refresh(); } }, 800);
            handler.postDelayed(this, 3000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout body = Ui.page(this, "扫码访问", null);
        box = Ui.addGroup(body);
    }

    @Override
    protected void onResume() {
        super.onResume();
        alive = true;
        shown = "";
        refresh();
        handler.postDelayed(tick, 500);
    }

    @Override
    protected void onPause() {
        alive = false;
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    private void hint(String title, String text) {
        TextView h = Ui.text(this, title, 19, true);
        h.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 4));
        box.addView(h);
        TextView t = Ui.text(this, text, 16, false);
        t.setLineSpacing(Ui.dp(this, 4), 1f);
        t.setPadding(Ui.dp(this, 18), Ui.dp(this, 4), Ui.dp(this, 18), Ui.dp(this, 16));
        box.addView(t);
    }

    private void refresh() {
        Map<String, String> st = Ctl.status();
        String on = st.get("SHARE");
        String url = st.get("SHARE_URL");
        if (url == null) url = "";
        String key;
        if (!"1".equals(on)) key = "off";
        else if (url.length() == 0) key = "nowifi";
        else key = url + "|" + new java.io.File(Ctl.DIR, "share_qr.png").lastModified();
        if (key.equals(shown)) return;
        Bitmap bmp = null;
        if (key.charAt(0) == 'h') bmp = BitmapFactory.decodeFile(Ctl.DIR + "/share_qr.png");
        if (key.charAt(0) == 'h' && bmp == null) { if (!"wait".equals(shown)) { shown = "wait"; box.removeAllViews(); hint(Ui.t(this, "正在生成二维码..."), ""); } return; }
        shown = key;
        box.removeAllViews();
        if (key.equals("off")) {
            hint(Ui.t(this, "文件共享未开启"), Ui.t(this, "请先在 设置 > 网络 > Embrith 共享 里打开局域网文件共享."));
        } else if (key.equals("nowifi")) {
            hint(Ui.t(this, "Kindle 没有连接 Wi-Fi"), Ui.t(this, "请先在 设置 > 网络 > Embrith 共享 里打开局域网文件共享."));
        } else {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bmp);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 8));
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            box.addView(iv, lp);
            TextView u = Ui.text(this, url, 15, false);
            u.setGravity(Gravity.CENTER);
            u.setPadding(Ui.dp(this, 18), Ui.dp(this, 4), Ui.dp(this, 18), Ui.dp(this, 8));
            box.addView(u);
            TextView t = Ui.text(this, Ui.t(this, "手机连同一个 Wi-Fi 后扫描二维码, 在浏览器里管理文件."), 16, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(this, 18), Ui.dp(this, 4), Ui.dp(this, 18), Ui.dp(this, 16));
            box.addView(t);
        }
    }
}
