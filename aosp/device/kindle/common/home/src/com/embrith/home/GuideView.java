/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * GuideView: The pictures of the first-run guide, drawn with the canvas (no image files). */
package com.embrith.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** One picture per guide page: edge swipes, the top left hold, the two-finger screenshot, and two flow charts. */
public class GuideView extends View {
    private static final int GRAY = Color.rgb(0xDD, 0xDD, 0xDD);
    private static final String[][] FLOW = {
        null, null, null,
        { "把书放进 Kindle 存储的文件夹", "设置 > 系统 > 共享文件夹", "设置 > 书库 > 选择文件夹", "在书库里点书阅读" },
        { "用 USB 把 apk 拷到 Kindle 存储", "设置 > 系统 > 安装应用", "选中 apk, 等一两分钟" },
        { "设置 > 个性化 > 手势", "设置 > 系统 > 使用说明" } };

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int page;

    public GuideView(Context c) {
        super(c);
        line.setStyle(Paint.Style.STROKE);
        line.setColor(Color.BLACK);
        line.setStrokeWidth(Ui.dp(c, 2));
        line.setStrokeCap(Paint.Cap.ROUND);
        fill.setStyle(Paint.Style.FILL);
        txt.setColor(Color.BLACK);
        txt.setTextAlign(Paint.Align.CENTER);
    }

    void setPage(int p) {
        page = p;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), pad = Ui.dp(getContext(), 8);
        if (page >= 3) { flow(c, FLOW[page], page < 5, w, h, pad); return; }
        // the screen outline: 3:4, as large as fits
        float rw = Math.min(w - 2 * pad, (h - 2 * pad) * 0.75f), rh = rw / 0.75f;
        float l = (w - rw) / 2, t = (h - rh) / 2;
        RectF scr = new RectF(l, t, l + rw, t + rh);
        line.setPathEffect(null);
        c.drawRoundRect(scr, rw * 0.03f, rw * 0.03f, line);
        float cz = Math.min(rw * 0.22f, rh * 0.165f);   // the corner zone, 280 px of the 1272 x 1696 panel
        if (page == 0) edges(c, l, t, rw, rh);
        else if (page == 1) corner(c, l, t, rw, rh, cz);
        else shot(c, l, t, rw, rh, cz);
    }

    private void label(Canvas c, String s, float x, float y, float size, boolean bold) {
        txt.setTextSize(size);
        txt.setFakeBoldText(bold);
        c.drawText(Ui.t(getContext(), s), x, y + size * 0.35f, txt);
    }

    private void arrow(Canvas c, float x1, float y1, float x2, float y2) {
        line.setPathEffect(null);
        c.drawLine(x1, y1, x2, y2, line);
        float a = Ui.dp(getContext(), 10), dir = y2 >= y1 ? -1 : 1;
        c.drawLine(x2, y2, x2 - a, y2 + dir * a, line);
        c.drawLine(x2, y2, x2 + a, y2 + dir * a, line);
    }

    private void zone(Canvas c, RectF r, boolean dashed) {
        fill.setColor(GRAY);
        c.drawRect(r, fill);
        line.setPathEffect(dashed ? new DashPathEffect(new float[] { Ui.dp(getContext(), 6), Ui.dp(getContext(), 5) }, 0) : null);
        c.drawRect(r, line);
        line.setPathEffect(null);
    }

    private void finger(Canvas c, float x, float y, float r) {
        fill.setColor(Color.BLACK);
        c.drawCircle(x, y, r, fill);
    }

    /** Page 1: the four fixed edge swipes. */
    private void edges(Canvas c, float l, float t, float rw, float rh) {
        float zh = rh * 0.05f, ts = rw * 0.06f, len = rh * 0.16f, cx1 = l + rw * 0.25f, cx2 = l + rw * 0.75f;
        zone(c, new RectF(l, t, l + rw / 2, t + zh), true);
        zone(c, new RectF(l + rw / 2, t, l + rw, t + zh), true);
        zone(c, new RectF(l, t + rh - zh, l + rw / 2, t + rh), true);
        zone(c, new RectF(l + rw / 2, t + rh - zh, l + rw, t + rh), true);
        arrow(c, cx1, t + zh, cx1, t + zh + len);
        arrow(c, cx2, t + zh, cx2, t + zh + len);
        arrow(c, cx1, t + rh - zh, cx1, t + rh - zh - len);
        arrow(c, cx2, t + rh - zh, cx2, t + rh - zh - len);
        label(c, "刷新屏幕", cx1, t + zh + len + ts * 1.2f, ts, true);
        label(c, "下拉面板", cx2, t + zh + len + ts * 1.2f, ts, true);
        label(c, "回到桌面", cx1, t + rh - zh - len - ts * 1.2f, ts, true);
        label(c, "返回", cx2, t + rh - zh - len - ts * 1.2f, ts, true);
    }

    /** Page 2: hold the top left corner; the menu that opens. */
    private void corner(Canvas c, float l, float t, float rw, float rh, float cz) {
        RectF z = new RectF(l, t, l + cz, t + cz);
        zone(c, z, false);
        finger(c, z.centerX(), z.centerY(), rw * 0.035f);
        label(c, "按住 3 秒", l + cz + rw * 0.2f, t + cz / 2, rw * 0.06f, true);
        float mw = rw * 0.72f, mh = rh * 0.36f, mx = l + (rw - mw) / 2, my = t + rh * 0.34f, ts = rw * 0.05f;
        c.drawRoundRect(new RectF(mx, my, mx + mw, my + mh), ts, ts, line);
        float row = mh / 6f, cx = mx + mw / 2;
        label(c, "Embrith", cx, my + row * 0.6f, ts, true);
        label(c, "重启 Embrith", cx, my + row * 1.7f, ts, false);
        label(c, "退出 Embrith", cx, my + row * 2.7f, ts, false);
        label(c, "重启 Kindle", cx, my + row * 3.7f, ts, false);
        c.drawLine(mx, my + row * 4.3f, mx + mw, my + row * 4.3f, line);
        label(c, "设置", mx + mw * 0.25f, my + row * 5.2f, ts, false);
        label(c, "取消", mx + mw * 0.75f, my + row * 5.2f, ts, false);
    }

    /** Page 3: two fingers on two diagonal corners. */
    private void shot(Canvas c, float l, float t, float rw, float rh, float cz) {
        RectF tl = new RectF(l, t, l + cz, t + cz), br = new RectF(l + rw - cz, t + rh - cz, l + rw, t + rh);
        RectF tr = new RectF(l + rw - cz, t, l + rw, t + cz), bl = new RectF(l, t + rh - cz, l + cz, t + rh);
        zone(c, tl, false);
        zone(c, br, false);
        zone(c, tr, true);
        zone(c, bl, true);
        float r = rw * 0.035f;
        finger(c, tl.centerX(), tl.centerY(), r);
        finger(c, br.centerX(), br.centerY(), r);
        float ts = rw * 0.06f, cx = l + rw / 2, cy = t + rh / 2;
        label(c, "两指同时短按", cx, cy - ts, ts, true);
        label(c, "左上 + 右下", cx, cy + ts * 0.6f, ts, false);
        label(c, "或 右上 + 左下", cx, cy + ts * 1.9f, ts, false);
    }

    /** Pages 4 to 6: boxes in a column, with arrows between them when asked. */
    private void flow(Canvas c, String[] boxes, boolean arrows, float w, float h, float pad) {
        int n = boxes.length;
        float bw = w - 2 * pad - Ui.dp(getContext(), 24), bh = Math.min(Ui.dp(getContext(), 64), (h - 2 * pad) / (n * 2f));
        float gap = n > 1 ? Math.min(Ui.dp(getContext(), 48), (h - 2 * pad - n * bh) / (n - 1)) : 0;
        float y = (h - (n * bh + (n - 1) * gap)) / 2, x = (w - bw) / 2;
        line.setPathEffect(null);
        for (int i = 0; i < n; i++) {
            c.drawRoundRect(new RectF(x, y, x + bw, y + bh), Ui.dp(getContext(), 8), Ui.dp(getContext(), 8), line);
            String s = Ui.t(getContext(), boxes[i]);
            float size = Ui.dp(getContext(), 20);
            txt.setFakeBoldText(false);
            txt.setTextSize(size);
            while (size > Ui.dp(getContext(), 12) && txt.measureText(s) > bw - Ui.dp(getContext(), 16)) { size -= 1; txt.setTextSize(size); }
            c.drawText(s, x + bw / 2, y + bh / 2 + size * 0.35f, txt);
            if (arrows && i < n - 1) arrow(c, w / 2, y + bh, w / 2, y + bh + gap);
            y += bh + gap;
        }
    }
}
