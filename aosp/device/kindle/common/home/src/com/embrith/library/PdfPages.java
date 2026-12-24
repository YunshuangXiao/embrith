/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * PdfPages: The pages of a pdf file, rendered by MuPDF; reflowed by k2pdfopt.
 * Referenced project: KOReader, AGPL-3.0. Files consulted: frontend/document/koptinterface.lua (the zoom of the source page). */
package com.embrith.library;

import android.graphics.Bitmap;
import android.graphics.RectF;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** PDF 页面源. 文档对象不是线程安全的, 所以方法都是 synchronized. */
final class PdfPages implements ComicSource, ComicToc {
    private static final float NEAR = 1.08f;
    private static final int MAX_PIXELS = 5000000;     // 单页位图上限
    private static final int MAX_SOURCE = 8000000;     // 重排前的灰度页面上限
    private static final int BAND = 1024;              // 灰度页面分条渲染的行数
    private static final int DPI = 300;
    private static final Object REFLOW = new Object();  // k2pdfopt 有静态状态, 同时只能重排一页

    private MuPdf doc;

    PdfPages(File f) throws IOException {
        try {
            doc = new MuPdf(f.getPath());
        } catch (SecurityException e) {
            throw new IOException("加密的 PDF 暂不支持");
        }
    }

    @Override public synchronized int count() { return doc == null ? 0 : doc.count(); }

    /** 目录来自 PDF 自带的书签, 子级按层级缩进. */
    @Override public synchronized List<Object[]> toc() throws IOException {
        List<Object[]> list = new ArrayList<Object[]>();
        if (doc == null) return list;
        for (String line : new String(doc.outline(), "UTF-8").split("\n")) {
            String[] f = line.split("\t", 3);
            if (f.length < 3 || f[2].trim().length() == 0) continue;
            StringBuilder name = new StringBuilder();
            for (int i = Integer.parseInt(f[1]); i > 0; i--) name.append("    ");
            name.append(f[2].trim());
            list.add(new Object[] { name.toString(), Integer.parseInt(f[0]) });
        }
        return list;
    }

    @Override public byte[] read(int i) throws IOException {
        throw new IOException("PDF has no image files");
    }

    /** 第 i 页按页边距裁掉后的位图, 尺寸与 ComicView 的显示尺寸一致. */
    synchronized Bitmap render(int i, int vw, int vh, boolean fitWidth, boolean cover, boolean split, int[] crop) throws IOException {
        if (doc == null) throw new IOException("closed");
        float[] size = doc.size(i);
        float pw = size[0], ph = size[1];
        boolean wide = split && pw > ph * 1.1f;
        RectF r = frame(pw, ph, i, crop);
        float left = r.left, top = r.top, cw = r.width(), ch = r.height();
        if (!cover && split && !wide && cw > ch * 1.1f) {   // 裁边后不能被当成跨页
            float need = cw / 1.1f;
            top = Math.max(0, Math.min(top - (need - ch) / 2f, ph - need));
            ch = need;
        }
        float tw = wide ? 2 * vw : vw;
        float k = fitWidth ? tw / cw : Math.min(tw / cw, vh / ch);
        if (cover) k = scale(tw / cw, vh / ch);
        if (cw * k * ch * k > MAX_PIXELS) k = (float) Math.sqrt(MAX_PIXELS / (cw * ch));
        Bitmap b = draw(i, Math.max(1, Math.round(cw * k)), Math.max(1, Math.round(ch * k)), k, left, top);
        Bitmap c = b.copy(Bitmap.Config.RGB_565, false);
        if (c == null) return b;
        b.recycle();
        return c;
    }

    /** 裁过边的页铺满一屏用的缩放: 取宽高两个方向里大的; 两者相差很小时取小的, 不为一窄条多分一屏. */
    static float scale(float byWidth, float byHeight) {
        float big = Math.max(byWidth, byHeight), small = Math.min(byWidth, byHeight);
        return big > small * NEAR ? big : small;
    }

    /** 第 i 页本身是不是横向的跨页 (与裁边无关). */
    synchronized boolean spread(int i) throws IOException {
        if (doc == null) throw new IOException("closed");
        float[] size = doc.size(i);
        return size[0] > size[1] * 1.1f;
    }

    /** 第 i 页按页边距裁掉后的范围, 单位是 PDF 点. crop: 奇数页 上, 下, 左, 右 (百分比), 然后偶数页. */
    private static RectF frame(float pw, float ph, int i, int[] crop) {
        int o = (i & 1) * 4;
        return new RectF(pw * crop[o + 2] / 100f, ph * crop[o] / 100f, pw * (100 - crop[o + 3]) / 100f, ph * (100 - crop[o + 1]) / 100f);
    }

    /** 第 i 页重排成 width 宽的长图. height 是一屏版面的高, source 是原页渲染的像素宽 (越大字越大). */
    ReflowPager.Strip reflow(int i, int width, int height, float source, int[] crop, boolean noNotes) throws IOException {
        synchronized (REFLOW) {
            int[] in = new int[2], out = new int[2];
            byte[] page = gray(i, source, crop, noNotes, in);
            if (blank(page)) return new ReflowPager.Strip(new byte[0], width, 0);
            byte[] d = K2Reflow.reflow(page, in[0], in[1], width, height, DPI, out);
            if (d == null) throw new IOException("reflow failed");
            return new ReflowPager.Strip(d, out[0], out[1]);
        }
    }

    private static boolean blank(byte[] gray) {
        for (byte v : gray) if ((v & 255) < 192) return false;
        return true;
    }

    /** 第 i 页裁边后的部分按 width 像素宽渲染成 8 位灰度, size 返回宽高. */
    private synchronized byte[] gray(int i, float width, int[] crop, boolean noNotes, int[] size) throws IOException {
        if (doc == null) throw new IOException("closed");
        float[] page = doc.size(i);
        RectF r = frame(page[0], page[1], i, crop);
        float k = width / Math.max(r.width(), page[0] / 2f);   // 内容很窄的页不过度放大
        if (r.width() * k * r.height() * k > MAX_SOURCE) k = (float) Math.sqrt(MAX_SOURCE / (r.width() * r.height()));
        int w = Math.max(1, (int) (r.width() * k)), h = Math.max(1, (int) (r.height() * k));
        byte[] d = new byte[w * h];
        Bitmap b = Bitmap.createBitmap(w, Math.min(h, BAND), Bitmap.Config.ARGB_8888);
        int[] px = new int[w];
        for (int top = 0; top < h; top += BAND) {
            doc.render(i, b, k, r.left, r.top + top / k);
            for (int y = 0; y < BAND && top + y < h; y++) {
                b.getPixels(px, 0, w, 0, y, w, 1);
                for (int x = 0; x < w; x++) {
                    int c = px[x];
                    d[(top + y) * w + x] = (byte) ((((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8);
                }
            }
        }
        b.recycle();
        if (noNotes) erase(d, w, h, doc.footnotes(i), k, r.left, r.top);
        size[0] = w;
        size[1] = h;
        return d;
    }

    /** 把灰度图上的这些区域 (页面上的点坐标) 涂白. */
    private static void erase(byte[] d, int w, int h, float[] areas, float k, float left, float top) {
        for (int a = 0; a < areas.length; a += 4) {
            int x0 = Math.max(0, (int) ((areas[a] - left) * k)), x1 = Math.min(w, (int) Math.ceil((areas[a + 2] - left) * k));
            int y0 = Math.max(0, (int) ((areas[a + 1] - top) * k)), y1 = Math.min(h, (int) Math.ceil((areas[a + 3] - top) * k));
            for (int y = y0; y < y1 && x0 < x1; y++) java.util.Arrays.fill(d, y * w + x0, y * w + x1, (byte) 255);
        }
    }

    private Bitmap draw(int i, int w, int h, float k, float left, float top) throws IOException {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        doc.render(i, b, k, left, top);
        return b;
    }

    @Override public synchronized void close() {
        if (doc != null) doc.close();
        doc = null;
    }
}