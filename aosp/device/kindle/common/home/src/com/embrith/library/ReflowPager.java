/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ReflowPager: Cuts the reflowed pages of a pdf into screens at the gaps between lines; a screen continues into the next page. */
package com.embrith.library;

import android.graphics.Bitmap;
import android.util.LruCache;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 重排后的 PDF 分屏. 每个原页重排成一条长图 (Strip), 按空白行分成一行行; 一屏从某个位置起按整行往下装, 装不满就接下一原页.
 * 位置是 (原页, 长图里的行号). 往前翻是从当前屏首倒着装, 所以两个方向都不重复, 不漏行.
 */
final class ReflowPager {
    /** 读一个原页的重排结果. */
    interface Loader {
        Strip load(int page) throws IOException;
    }

    /** 一个原页重排出的灰度长图和其中各行的上下边界 [top, end). */
    static final class Strip {
        private static final int INK = 192;   // 比这个暗的像素算有字
        final int w, h, gap;                  // gap: 常见行距, 用在两个原页之间
        final byte[] d;
        final int[] tops, ends;

        Strip(byte[] d, int w, int h) {
            this.d = d;
            this.w = w;
            this.h = h;
            int[] t = new int[h / 2 + 1], e = new int[h / 2 + 1];
            int n = 0, start = -1;
            for (int y = 0; y <= h; y++) {
                boolean ink = false;
                if (y < h) {
                    for (int x = y * w, end = x + w; x < end; x++) {
                        if ((d[x] & 255) < INK) {
                            ink = true;
                            break;
                        }
                    }
                }
                if (ink && start < 0) start = y;
                if (!ink && start >= 0) {
                    t[n] = start;
                    e[n++] = y;
                    start = -1;
                }
            }
            tops = new int[n];
            ends = new int[n];
            System.arraycopy(t, 0, tops, 0, n);
            System.arraycopy(e, 0, ends, 0, n);
            int[] gaps = new int[Math.max(0, n - 1)];
            for (int i = 1; i < n; i++) gaps[i - 1] = tops[i] - ends[i - 1];
            java.util.Arrays.sort(gaps);
            gap = gaps.length == 0 ? 0 : gaps[gaps.length / 2];
        }

        /** 第一个在 y 之后还有内容的行, 没有返回 -1. */
        int lineAfter(int y) {
            for (int i = 0; i < ends.length; i++) if (ends[i] > y) return i;
            return -1;
        }

        /** 最后一个在 y 之前开始的行, 没有返回 -1. */
        int lineBefore(int y) {
            for (int i = tops.length - 1; i >= 0; i--) if (tops[i] < y) return i;
            return -1;
        }
    }

    /** 一屏: 起点 (page, y), 终点 (endPage, endY) 是没显示的第一处; off 是存进阅读记录的页内位置. */
    static final class Screen {
        Bitmap bmp;
        int page, y, off, endPage, endY;
        boolean first, last;
    }

    private static final class Piece {
        final Strip s;
        final int from, to, gap;   // gap: 和上一段之间的空白

        Piece(Strip s, int from, int to, int gap) {
            this.s = s;
            this.from = from;
            this.to = to;
            this.gap = gap;
        }
    }

    private static final int UNIT = 100000;   // off 是长图高度的十万分之几, 版式变了仍大致指向原处

    private final Loader loader;
    private final int count, viewW, viewH, left, top, width, height;
    private final LruCache<Integer, Strip> strips = new LruCache<Integer, Strip>(3);
    private final Object loading = new Object();

    /** margin: 上, 下, 左, 右 (像素). */
    ReflowPager(Loader loader, int count, int viewW, int viewH, int[] margin) {
        this.loader = loader;
        this.count = count;
        this.viewW = viewW;
        this.viewH = viewH;
        top = margin[0];
        left = margin[2];
        width = Math.max(viewW / 2, viewW - margin[2] - margin[3]);
        height = Math.max(viewH / 2, viewH - margin[0] - margin[1]);
    }

    int width() { return width; }

    int height() { return height; }

    void trim() { strips.evictAll(); }

    private Strip strip(int p) throws IOException {
        Strip s = strips.get(p);
        if (s != null) return s;
        synchronized (loading) {
            s = strips.get(p);
            if (s == null) {
                s = loader.load(p);
                strips.put(p, s);
            }
            return s;
        }
    }

    /** 提前排好第 p 页. */
    void warm(int p) throws IOException {
        if (p >= 0 && p < count) strip(p);
    }

    /** 从阅读记录里的位置开始的一屏, 落在行中间时退到行首. */
    Screen at(int page, int off) throws IOException {
        Strip s = strip(page);
        int y = (int) ((long) Math.max(0, Math.min(off, UNIT)) * s.h / UNIT);
        int i = s.lineAfter(y);
        if (i >= 0 && s.tops[i] < y && s.ends[i] - s.tops[i] <= height) y = s.tops[i];
        return forward(page, y);
    }

    /** 从 (page, y) 往下装一屏. */
    Screen forward(int page, int y) throws IOException {
        List<Piece> pieces = new ArrayList<Piece>();
        int used = 0, p = page, from = y, startPage = -1, startY = 0, endPage = count, endY = 0;
        fill:
        while (p < count) {
            Strip s = strip(p);
            int i = s.lineAfter(from), prev = -1;
            for (; i >= 0 && i < s.tops.length; i++) {
                int a = Math.max(s.tops[i], from), h = s.ends[i] - a;
                int gap = used == 0 ? 0 : prev >= 0 ? s.tops[i] - prev : s.gap;
                if (used + gap + h > height) {
                    if (used == 0) {   // 一张比屏幕高的图: 只能切开
                        pieces.add(new Piece(s, a, a + height, 0));
                        startPage = p;
                        startY = a;
                        endPage = p;
                        endY = a + height;
                    } else {
                        endPage = p;
                        endY = a;
                    }
                    break fill;
                }
                if (used == 0) {
                    startPage = p;
                    startY = a;
                }
                pieces.add(new Piece(s, a, s.ends[i], gap));
                used += gap + h;
                prev = s.ends[i];
            }
            p++;
            from = 0;
        }
        if (startPage < 0) {
            startPage = Math.min(page, count - 1);
            startY = page < count ? y : 0;
        }
        return screen(pieces, startPage, startY, endPage, endY);
    }

    /** 到 (page, y) 为止往上装一屏; 装到了开头还有空, 就从开头正着排. */
    Screen backward(int page, int y) throws IOException {
        List<Piece> pieces = new ArrayList<Piece>();
        int used = 0, p = page, to = y, startPage = 0, startY = 0, laterGap = 0;
        if (p >= count) {
            p = count - 1;
            to = Integer.MAX_VALUE;
        }
        boolean full = false;
        fill:
        while (p >= 0) {
            Strip s = strip(p);
            int i = s.lineBefore(to), next = -1;
            for (; i >= 0; i--) {
                int b = Math.min(s.ends[i], to), h = b - s.tops[i];
                int gap = used == 0 ? 0 : next >= 0 ? next - s.ends[i] : laterGap;
                if (used + gap + h > height) {
                    if (used == 0) {
                        pieces.add(new Piece(s, b - height, b, 0));
                        startPage = p;
                        startY = b - height;
                    }
                    full = true;
                    break fill;
                }
                if (!pieces.isEmpty()) {   // 空白记在排在下面的那一段上
                    Piece below = pieces.get(pieces.size() - 1);
                    pieces.set(pieces.size() - 1, new Piece(below.s, below.from, below.to, gap));
                }
                pieces.add(new Piece(s, s.tops[i], b, 0));
                used += gap + h;
                next = s.tops[i];
                startPage = p;
                startY = s.tops[i];
            }
            if (next >= 0) laterGap = s.gap;
            p--;
            to = Integer.MAX_VALUE;
        }
        if (!full) {   // 到了开头: 正着排一屏; 它够不到当前位置时 (开头附近有大图) 仍用倒装的这一屏, 以免漏掉中间部分
            Screen f = forward(0, 0);
            if (f.endPage > page || (f.endPage == page && f.endY >= y)) return f;
        }
        List<Piece> down = new ArrayList<Piece>();
        for (int i = pieces.size() - 1; i >= 0; i--) down.add(pieces.get(i));
        return screen(down, startPage, startY, page, y);
    }

    private Screen screen(List<Piece> pieces, int page, int y, int endPage, int endY) throws IOException {
        Screen r = new Screen();
        r.page = page;
        r.y = y;
        r.endPage = endPage;
        r.endY = endY;
        Strip s = strip(page);
        r.off = s.h == 0 ? 0 : (int) (((long) y * UNIT + s.h - 1) / s.h);
        r.first = atStart(page, y);
        r.last = atEnd(endPage, endY);
        r.bmp = Bitmap.createBitmap(viewW, viewH, Bitmap.Config.RGB_565);
        r.bmp.eraseColor(0xFFFFFFFF);
        int[] px = new int[width];
        int dy = top, limit = Math.min(viewH, top + height);
        for (Piece c : pieces) {
            dy += c.gap;
            int w = Math.min(Math.min(c.s.w, width), viewW - left);
            for (int row = c.from; row < c.to && row < c.s.h && dy < limit; row++, dy++) {
                for (int x = 0; x < w; x++) px[x] = 0xFF000000 | (c.s.d[row * c.s.w + x] & 255) * 0x010101;
                r.bmp.setPixels(px, 0, width, left, dy, w, 1);
            }
        }
        return r;
    }

    /** (page, y) 之前没有内容了. */
    private boolean atStart(int page, int y) throws IOException {
        for (int p = page; p >= 0; p--) {
            Strip s = strip(p);
            if (s.lineBefore(p == page ? y : Integer.MAX_VALUE) >= 0) return false;
        }
        return true;
    }

    /** (page, y) 起没有内容了. */
    private boolean atEnd(int page, int y) throws IOException {
        for (int p = page; p < count; p++) {
            Strip s = strip(p);
            if (s.lineAfter(p == page ? y : 0) >= 0) return false;
        }
        return true;
    }
}