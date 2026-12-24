/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ComicActivity: The comic reader (cbz, cbt and others): one image is one page, tap zones turn the page or open
 * the menu. */
package com.embrith.library;

import com.embrith.home.Ctl;
import com.embrith.home.Icons;
import com.embrith.home.Prefs;
import com.embrith.home.Ui;
import com.embrith.language.T;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The comic reader (cbz, cbt; see ComicFiles). One image is one page. A tap in the left third / right third turns the page (the other
 * way round when reading right to left), in the middle opens the menus. Settings (kept for all comics): the direction (cm_rtl), "whole
 * page" or "page width" (cm_fit: page or width; a page that is longer than the screen is read in steps from top to bottom) and
 * "split spreads" (cm_split: a page that is wider than it is high is shown as two halves, the right half first when reading right to
 * left). The place and the bookmarks are kept per book (see ReadState: chunk = page, off = the step in the page).
 */
public class ComicActivity extends Activity {
    private static final int LAST = -1;

    private File book;
    private ComicSource src;
    private ReadState st;
    private ComicView cv;
    private ReadMenu menu;
    private ReadMenu.Panel marginPanel, pagePanel, marksPanel, prefPanel;
    private BookToc bookToc;
    private List<Object[]> tocRead;   // 书里的目录, 读过一次后留着
    private String format;
    private Ui.Row dirRow, fitRow;
    private TextView zoomValue;
    private static final float[] ZOOMS = { 0.6f, 0.8f, 1f, 1.2f, 1.4f, 1.7f };
    private boolean reflow;    // pdf 重排
    private int zoom;          // ZOOMS 的下标
    private static final String[] CROP_NAMES = { "上边距", "下边距", "左边距", "右边距" };
    private static final int MAX_CROP = 30;   // 每边最多裁掉页面的百分之几
    private final TextView[] cropValues = new TextView[4], marginValues = new TextView[4];
    private final int[] margin = new int[4];   // 重排版面页边距 dp: 上, 下, 左, 右
    private final int[] pad = new int[4];     // 原版页面的版面页边距 dp, 顺序同上, 默认不留边
    private ReflowPager pager;                 // 重排分屏; 版式一变就重建
    private ReflowPager.Screen flow;           // 正在显示的一屏
    private int flowOff;                       // 重排时页内位置
    private boolean flowBusy;
    private int gen;           // 版式代数, 旧版式的位图不进缓存 (只在界面线程用)
    private int page, turns, req;
    private volatile String err = "";
    private boolean rtl, fitWidth, split, forward = true;
    private boolean noNotes;   // 重排时不带脚注
    private final LruCache<Integer, Bitmap> cache = new LruCache<Integer, Bitmap>(3);
    private final Set<Integer> loading = new HashSet<Integer>();   // only used on the ui thread
    /** The part of a decoded page that is inside the blank border (see trim); dropped together with the bitmap. */
    private static final Map<Bitmap, Rect> crops = Collections.synchronizedMap(new WeakHashMap<Bitmap, Rect>());
    // 裁过边且原页不是跨页: 裁后即使很宽也不按跨页拆分
    private static final Map<Bitmap, Boolean> singles = Collections.synchronizedMap(new WeakHashMap<Bitmap, Boolean>());

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        book = new File(getIntent().getStringExtra(ReaderActivity.EXTRA_PATH));
        rtl = "1".equals(Prefs.getStr(this, "cm_rtl", "0"));
        fitWidth = "width".equals(Prefs.getStr(this, "cm_fit", "page"));
        split = "1".equals(Prefs.getStr(this, "cm_split", "0"));
        boolean pdf = LibStore.ext(book.getName()).equals("pdf");
        st = ReadState.load(book);   // 菜单按钮要用这本书的设置
        reflow = pdf && st.reflow == 1;
        zoom = st.zoom < 0 ? 2 : Math.min(st.zoom, ZOOMS.length - 1);
        // 上面是旧版本的全局设置和这本 pdf 原有的设置; 默认偏好和这本书自己的设置叠加在上面
        format = pdf ? "pdf" : "comic";
        for (int i = 0; i < 4; i++) margin[i] = ReaderActivity.DEF_MARGIN;
        int oldReflow = st.reflow, oldZoom = st.zoom;
        int[] oldCrop = st.crop.clone();
        readStyle(ReadProfile.resolve(this, format, st.style));
        if (st.style == null) {   // 从没按偏好存过的书: 原来单独设过的项仍然优先于默认偏好
            if (oldReflow >= 0) reflow = pdf && oldReflow == 1;
            if (oldZoom >= 0) zoom = Math.min(oldZoom, ZOOMS.length - 1);
            boolean cut = false;
            for (int v : oldCrop) cut |= v != 0;
            if (cut) System.arraycopy(oldCrop, 0, st.crop, 0, oldCrop.length);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        cv = new ComicView(this);
        if (pdf) cv.setLayerType(View.LAYER_TYPE_SOFTWARE, null);   // 长图会超过纹理尺寸上限
        cv.setListener(new ComicView.Listener() {
            @Override public void left() { if (!hideMenu()) turn(rtl); }
            @Override public void right() { if (!hideMenu()) turn(!rtl); }
            @Override public void center() {
                if (hideMenu()) return;
                showMenu();
                Ctl.put("turn", System.currentTimeMillis() + " c");
            }
        });
        root.addView(cv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        menu = buildMenu();
        menu.attach(root);
        setContentView(root);

        LibStore.touchRecent(book);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final ComicSource s = ComicFiles.open(book);
                    runOnUiThread(new Runnable() {
                        @Override public void run() { opened(s); }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { failed(t); }
                    });
                }
            }
        }).start();
    }

    private void readStyle(Map<String, String> m) {
        if (m.containsKey("rtl")) rtl = "1".equals(m.get("rtl"));
        if (m.containsKey("fit")) fitWidth = "width".equals(m.get("fit"));
        if (m.containsKey("split")) split = "1".equals(m.get("split"));
        if (!format.equals("pdf")) return;
        if (m.containsKey("reflow")) reflow = "1".equals(m.get("reflow"));
        if (m.containsKey("nonotes")) noNotes = "1".equals(m.get("nonotes"));
        try {
            if (m.containsKey("zoom")) zoom = Math.max(0, Math.min(Integer.parseInt(m.get("zoom")), ZOOMS.length - 1));
            String[] p = m.containsKey("crop") ? m.get("crop").split(",") : new String[0];
            if (p.length == 8) for (int i = 0; i < 8; i++) st.crop[i] = Math.max(0, Math.min(Integer.parseInt(p[i]), MAX_CROP));
            for (int i = 0; i < 4; i++) {
                if (m.containsKey("m" + i)) margin[i] = Math.max(0, Math.min(Integer.parseInt(m.get("m" + i)), ReaderActivity.MAX_MARGIN));
                if (m.containsKey("p" + i)) pad[i] = Math.max(0, Math.min(Integer.parseInt(m.get("p" + i)), ReaderActivity.MAX_MARGIN));
            }
        } catch (NumberFormatException e) {
            // a damaged value: skipped
        }
    }

    private String styleSpec() {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("rtl", rtl ? "1" : "0");
        m.put("fit", fitWidth ? "width" : "page");
        m.put("split", split ? "1" : "0");
        if (format.equals("pdf")) {
            m.put("reflow", reflow ? "1" : "0");
            m.put("nonotes", noNotes ? "1" : "0");
            m.put("zoom", String.valueOf(zoom));
            StringBuilder g = new StringBuilder();
            for (int v : st.crop) g.append(g.length() == 0 ? "" : ",").append(v);
            m.put("crop", g.toString());
            for (int i = 0; i < 4; i++) m.put("m" + i, String.valueOf(margin[i]));
            for (int i = 0; i < 4; i++) m.put("p" + i, String.valueOf(pad[i]));
        }
        return ReadProfile.join(m);
    }

    /** 改过的设置只记在这本书上. */
    private void saveStyle() {
        st.style = styleSpec();
        st.save();
    }

    /** 应用一份偏好: 改这本书的设置, 菜单重建后各开关和数值随之更新. */
    private void applyProfile(String spec) {
        readStyle(ReadProfile.parse(spec));
        if (format.equals("pdf")) {
            st.reflow = reflow ? 1 : 0;
            st.zoom = zoom;
        }
        saveStyle();
        FrameLayout root = (FrameLayout) cv.getParent();
        menu.detach(root);
        menu = buildMenu();
        menu.attach(root);
        relayout();
        markLabel();
        bars();
        menu.show();
        menu.open(prefPanel);
        Ui.toast(this, "已应用", false);
    }

    private void failed(Throwable t) {
        String m = t.getMessage();
        Ui.toast(this, m == null || m.length() == 0 ? "打不开这本漫画" : m, true);
        finish();
    }

    private void opened(ComicSource s) {
        src = s;
        if (s.count() == 0) {
            Ui.toast(this, "里面没有图片", false);
            finish();
            return;
        }
        resetPager();
        show(Math.max(0, Math.min(st.chunk, s.count() - 1)), st.off);
    }

    // ------------------------------------------------------------------ pages

    /** The image of page p, scaled down (never up) by a power of two so that it is still as big as the screen needs. null: err says why. */
    private Bitmap decode(int p) {
        err = "";
        if (src instanceof PdfPages) return renderPdf((PdfPages) src, p);
        byte[] d;
        try {
            d = src.read(p);
        } catch (Throwable t) {
            err = T.t(this, "读取失败: ") + t;
            return null;
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(d, 0, d.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) {
            err = T.t(this, "不是能解码的图片 (") + o.outMimeType + ", " + d.length + " " + T.t(this, "字节)");
            return null;
        }
        int vw = getResources().getDisplayMetrics().widthPixels, vh = getResources().getDisplayMetrics().heightPixels;
        boolean wide = split && o.outWidth > o.outHeight * 1.1;
        int tw = wide ? 2 * vw : vw;
        int s = 1;
        while (o.outWidth / (s * 2) >= tw && (fitWidth || o.outHeight / (s * 2) >= vh)) s *= 2;
        for (int tries = 0; tries < 4; tries++, s *= 2) {   // too little memory: again at half the size
            try {
                BitmapFactory.Options f = new BitmapFactory.Options();
                f.inSampleSize = s;
                f.inPreferredConfig = Bitmap.Config.RGB_565;
                Bitmap b = BitmapFactory.decodeByteArray(d, 0, d.length, f);
                if (b != null) {
                    crops.put(b, trim(b, wide));
                    return b;
                }
                err = T.t(this, "解码失败 (") + o.outMimeType + " " + o.outWidth + "x" + o.outHeight + ")";
            } catch (OutOfMemoryError e) {
                err = T.t(this, "内存不够") + " (" + o.outWidth + "x" + o.outHeight + ")";
            } catch (RuntimeException e) {
                err = T.t(ComicActivity.this, "解码出错: ") + e;
            }
        }
        return null;
    }

    /** PDF 页面按屏幕尺寸直接渲染, 按这本书设的页边距裁边 (重排走 ReflowPager). */
    private Bitmap renderPdf(PdfPages pdf, int p) {
        int vw = getResources().getDisplayMetrics().widthPixels, vh = getResources().getDisplayMetrics().heightPixels;
        Rect in = inset();
        try {
            Bitmap b = pdf.render(p, vw - in.left - in.right, vh - in.top - in.bottom, fitWidth, cropped(p), split, st.crop);
            if (cropped(p) && !pdf.spread(p)) singles.put(b, Boolean.TRUE);
            crops.put(b, new Rect(0, 0, b.getWidth(), b.getHeight()));
            return b;
        } catch (OutOfMemoryError e) {
            err = T.t(ComicActivity.this, "内存不够");
        } catch (Throwable t) {
            err = T.t(ComicActivity.this, "解码出错: ") + t;
        }
        return null;
    }

    /** 原版页面四周留出的版面页边距, 像素. */
    private Rect inset() {
        if (!(src instanceof PdfPages)) return new Rect();
        return new Rect(Ui.dp(this, pad[2]), Ui.dp(this, pad[0]), Ui.dp(this, pad[3]), Ui.dp(this, pad[1]));
    }

    /** 第 p 页设了裁边: 裁后的部分按高或宽铺满屏幕, 超出的方向分屏. */
    private boolean cropped(int p) {
        if (!(src instanceof PdfPages)) return false;
        for (int i = (p & 1) * 4, end = i + 4; i < end; i++) if (st.crop[i] != 0) return true;
        return false;
    }

    // ------------------------------------------------------------------ reflow

    private boolean flowing() {
        return reflow && src instanceof PdfPages;
    }

    /** 按当前的版式重建分屏器. */
    private void resetPager() {
        pager = null;
        flow = null;
        flowBusy = false;
        if (!flowing()) return;
        final PdfPages pdf = (PdfPages) src;
        int vw = getResources().getDisplayMetrics().widthPixels, vh = getResources().getDisplayMetrics().heightPixels;
        int[] px = new int[4];
        for (int i = 0; i < 4; i++) px[i] = Ui.dp(this, margin[i]);
        final float source = vw * 2 * ZOOMS[zoom];   // 按屏宽算, 改页边距不改变字号
        final int[] crop = st.crop.clone();
        final boolean skipNotes = noNotes;
        final ReflowPager[] made = new ReflowPager[1];
        made[0] = new ReflowPager(new ReflowPager.Loader() {
            @Override public ReflowPager.Strip load(int p) throws IOException {
                try {
                    return pdf.reflow(p, made[0].width(), made[0].height(), source, crop, skipNotes);
                } catch (OutOfMemoryError e) {
                    made[0].trim();
                    return pdf.reflow(p, made[0].width(), made[0].height(), source, crop, skipNotes);
                }
            }
        }, pdf.count(), vw, vh, px);
        pager = made[0];
    }

    private static final int AT = 0, NEXT = 1, PREV = 2;

    /** 在后台排出一屏再换上, 排版期间旧的一屏留在屏幕上. turned: 翻页 (要记日志和计数). */
    private void compose(final int how, final int p, final int v, final boolean turned) {
        final ReflowPager pg = pager;
        final int token = ++req;
        flowBusy = true;
        new Thread(new Runnable() {
            @Override public void run() {
                ReflowPager.Screen r = null;
                try {
                    r = how == AT ? pg.at(p, v) : how == NEXT ? pg.forward(p, v) : pg.backward(p, v);
                } catch (OutOfMemoryError e) {
                    pg.trim();
                    err = T.t(ComicActivity.this, "内存不够");
                } catch (Throwable t) {
                    err = T.t(ComicActivity.this, "解码出错: ") + t;
                }
                final ReflowPager.Screen done = r;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (token != req || pg != pager) return;
                        flowBusy = false;
                        applyFlow(done, how, p, turned);
                    }
                });
            }
        }).start();
    }

    private void applyFlow(final ReflowPager.Screen r, int how, int asked, boolean turned) {
        if (r == null) {
            flow = null;   // 记下出错的原页, 再翻页可以跳过它
            page = Math.max(0, Math.min(asked, src.count() - 1));
            cv.setMessage(T.t(ComicActivity.this, "这一页打不开: ") + err);
            cv.setPage(null, null, false, rtl, false);
            return;
        }
        flow = r;
        page = r.page;
        cv.setInset(new Rect());   // 重排的页边距已经排在画面里
        cv.setCover(false);
        flowOff = r.off;
        cv.setPage(r.bmp, null, false, rtl, false);
        bars();
        if (turned) {
            Ctl.put("turn", System.currentTimeMillis() + (how == PREV ? " P" : " N"));
            if (++turns % 10 == 0) saveState();
        }
        final ReflowPager pg = pager;
        final int q = how == PREV ? r.page - 1 : r.endPage + 1;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    pg.warm(q);
                } catch (Throwable t) {
                    // 翻到时再报错
                }
            }
        }).start();
    }

    private void turnFlow(boolean next) {
        if (flowBusy) return;
        if (flow == null) {   // 上一屏没排出来: 按原页跳
            int p = page + (next ? 1 : -1);
            if (p >= 0 && p < src.count()) show(p, 0);
            return;
        }
        if (next ? flow.last : flow.first) {
            Ui.toast(this, next ? "已经是最后一页" : "已经是第一页", false);
            return;
        }
        if (next) compose(NEXT, flow.endPage, flow.endY, true);
        else compose(PREV, flow.page, flow.y, true);
    }

    /**
     * The box that holds everything but the blank border of the page (white or black, the colour most of the four edges have), so that the page is
     * drawn from the frame of the first panel to the frame of the last one. Ink that is outside the frame, apart from the picture by a blank gap and only a thin strip (a watermark), does not count as an edge. A spread that is split keeps its full width. If nothing
     * is found, or the box would be under a third of the page, the whole page is used.
     */
    static Rect trim(Bitmap b, boolean keepWidth) {
        int w = b.getWidth(), h = b.getHeight();
        Rect all = new Rect(0, 0, w, h);
        if (w < 32 || h < 32) return all;
        int[] row = new int[w];
        int[] col = new int[h];
        int[] rows = new int[h];
        int light = 0, dark = 0;
        for (int i = 0; i < 4; i++) {   // the four edges: the colour that most of their pixels have is the border
            int n = i < 2 ? w : h;
            if (i == 0) b.getPixels(row, 0, w, 0, 0, w, 1);
            else if (i == 1) b.getPixels(row, 0, w, 0, h - 1, w, 1);
            else b.getPixels(col, 0, 1, i == 2 ? 0 : w - 1, 0, 1, h);
            int[] px = i < 2 ? row : col;
            for (int k = 0; k < n; k += 2) {
                if (lum(px[k]) > 127) light++;
                else dark++;
            }
        }
        int bg = light >= dark ? 255 : 0;
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            int hits = 0;
            for (int x = 0; x < w; x += 2) if (Math.abs(lum(row[x]) - bg) > 64) hits++;
            rows[y] = hits;
        }
        int[] ry = span(rows, h);
        if (ry == null) return all;
        int top = ry[0], bottom = ry[1], left = 0, right = w - 1;
        if (!keepWidth) {
            int[] cols = new int[w];
            for (int y = top; y <= bottom; y += 2) {
                b.getPixels(row, 0, w, 0, y, w, 1);
                for (int x = 0; x < w; x++) if (Math.abs(lum(row[x]) - bg) > 64) cols[x]++;
            }
            int[] rx = span(cols, w);
            if (rx == null) return all;
            left = rx[0];
            right = rx[1];
        }
        left = Math.max(0, left - 1);
        top = Math.max(0, top - 1);
        right = Math.min(w, right + 2);
        bottom = Math.min(h, bottom + 2);
        if ((right - left) * (long) (bottom - top) * 3 < (long) w * h) return all;
        return new Rect(left, top, right, bottom);
    }

    /**
     * From the ink counts of the rows (or columns) of a page: the first and the last index of the part that is the picture. Ink that is
     * apart from the rest by a blank gap and is only a thin strip with little ink (a watermark or a page number outside the frame) is
     * left out. null: no ink.
     */
    private static int[] span(int[] prof, int n) {
        int gap = Math.max(8, n / 60), minLen = n / 12;
        long total = 0;
        for (int i = 0; i < n; i++) total += prof[i];
        if (total == 0) return null;
        ArrayList<int[]> runs = new ArrayList<int[]>();
        int s = -1, e = -1;
        long m = 0;
        for (int i = 0; i <= n; i++) {
            if (i < n && prof[i] >= 3) {
                if (s < 0) s = i;
                e = i;
                m += prof[i];
            } else if (s >= 0 && (i == n || i - e > gap)) {
                runs.add(new int[] {s, e, (int) Math.min(m, Integer.MAX_VALUE)});
                s = -1;
                m = 0;
            }
        }
        if (runs.isEmpty()) return null;
        int first = -1, last = -1;
        int[] best = runs.get(0);
        for (int[] r : runs) {
            if (r[2] > best[2]) best = r;
            if (r[1] - r[0] + 1 >= minLen || r[2] * 20L >= total) {
                if (first < 0) first = r[0];
                last = r[1];
            }
        }
        if (first < 0) return new int[] {best[0], best[1]};
        return new int[] {first, last};
    }

    private static int lum(int c) {
        return (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8;
    }

    /** Show page p, at step unit (LAST: the last step). */
    private void show(final int p, final int unit) {
        page = p;
        if (flowing()) {
            flowOff = unit == LAST ? 0 : unit;
            flow = null;
            cv.setPage(null, null, false, rtl, false);
            cv.setMessage("正在打开...");
            compose(AT, p, flowOff, false);
            return;
        }
        flowOff = 0;
        flow = null;
        final int token = ++req;
        Bitmap b = cache.get(p);
        if (b != null) {
            apply(b, unit);
            return;
        }
        cv.setPage(null, null, false, rtl, fitWidth);
        cv.setMessage("正在打开...");
        final int g = gen;
        new Thread(new Runnable() {
            @Override public void run() {
                final Bitmap d = decode(p);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (d != null && g == gen) cache.put(p, d);
                        if (token == req) apply(d, unit);
                    }
                });
            }
        }).start();
    }

    private void apply(Bitmap b, int unit) {
        if (b == null) cv.setMessage(T.t(ComicActivity.this, "这一页打不开: ") + err);
        cv.setInset(inset());
        cv.setCover(cropped(page));
        cv.setPage(b, b == null ? null : crops.get(b), split && b != null && b.getWidth() > b.getHeight() * 1.1 && !singles.containsKey(b), rtl, fitWidth);
        cv.setUnit(unit == LAST ? cv.units() - 1 : unit);
        bars();
        prefetch();
    }

    /** The next page (the previous one when turning back) is made while the reader looks at this one. */
    private void prefetch() {
        final int q = page + (forward ? 1 : -1);
        if (q < 0 || q >= src.count() || cache.get(q) != null || !loading.add(q)) return;
        final int g = gen;
        new Thread(new Runnable() {
            @Override public void run() {
                final Bitmap d = decode(q);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (g != gen) return;
                        loading.remove(q);
                        if (d != null) cache.put(q, d);
                    }
                });
            }
        }).start();
    }

    private void turn(boolean next) {
        if (src == null) return;
        forward = next;
        if (flowing()) {
            turnFlow(next);
            return;
        }
        if (!cv.step(next)) {
            int p = page + (next ? 1 : -1);
            if (p < 0 || p >= src.count()) {
                Ui.toast(this, next ? "已经是最后一页" : "已经是第一页", false);
                return;
            }
            show(p, next ? 0 : LAST);
        } else {
            bars();
        }
        Ctl.put("turn", System.currentTimeMillis() + (next ? " N" : " P"));
        if (++turns % 10 == 0) saveState();
    }

    private void bars() {
        if (src == null) return;
        String s = String.format(T.t(this, "第 %d / %d 页"), page + 1, src.count());
        if (!flowing() && cv.units() > 1) s += "  (" + (cv.unit() + 1) + " / " + cv.units() + ")";
        menu.setInfo(s);
    }

    private void saveState() {
        if (src == null || st == null) return;
        if (flowing() && flow == null) return;   // 还没排出来, 不覆盖记下的位置
        st.chunk = page;
        st.off = offset();
        st.pct = flowing() && flow.last ? 100 : src.count() > 0 ? 100.0 * (page + 1) / src.count() : -1;
        st.save();
    }

    /** 页内位置: 重排时是长图里的比例, 否则是第几步. */
    private int offset() {
        return flowing() ? flowOff : cv.unit();
    }

    private long shownAt;    // when the book came to the front, for the time spent reading it

    @Override
    protected void onResume() {
        super.onResume();
        shownAt = System.currentTimeMillis();
        ReadTime.markOpen(this, book, shownAt);
    }

    @Override
    protected void onPause() {
        saveState();
        if (shownAt > 0) ReadTime.add(this, book, shownAt, System.currentTimeMillis());
        shownAt = 0;
        ReadTime.clearOpen(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        req++;
        if (src != null) src.close();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (!hideMenu()) finish();
    }

    // ------------------------------------------------------------------ menus

    private void showMenu() {
        markLabel();
        bars();
        menu.show();
    }

    private boolean hideMenu() {
        return menu.hide();
    }

    private void markLabel() {
        menu.setMarked(markHere() != null);
    }

    /** 漫画和 PDF 的菜单; 重排, 字号和页边距只有 PDF 有. */
    private ReadMenu buildMenu() {
        boolean pdf = LibStore.ext(book.getName()).equals("pdf");
        final ReadMenu m = new ReadMenu(this, book.getName(), new ReadMenu.Actions() {
            @Override public void back() { finish(); }
            @Override public void toggleMark() {
                ComicActivity.this.toggleMark();
                markLabel();
                if (menu.isOpen(marksPanel)) showMarks(marksPanel);
            }
            @Override public void marks() { menu.toggle(marksPanel); }
        });
        final ReadMenu.Panel toc = m.addPanel(Icons.LIST, "目录");
        toc.onOpen(new Runnable() {
            @Override public void run() { showToc(m, toc); }
        });
        bookToc = new BookToc(this, m, toc, st, new BookToc.Host() {
            @Override public String at(int chunk, int off) { return String.valueOf(chunk + 1); }
            @Override public boolean reached(int chunk, int off) { return chunk <= page; }
            @Override public int[] here() { return new int[] { page, offset() }; }
            @Override public String defaultName() { return String.format(T.t(ComicActivity.this, "第 %d 页"), page + 1); }
            @Override public void go(int chunk, int off) {
                show(Math.max(0, Math.min(chunk, src.count() - 1)), off);
                Ctl.put("turn", System.currentTimeMillis() + " N");
                hideMenu();
            }
        });
        final ReadMenu.Panel jump = m.addPanel(Icons.JUMP, "跳页");
        jump.onOpen(new Runnable() {
            @Override public void run() { showJump(jump); }
        });
        buildLayout(m.addPanel(Icons.LAYOUT, "版式"), pdf);
        if (pdf) buildMargin(m, m.addPanel(Icons.MARGIN, "页边距"));
        prefPanel = ReadProfile.attach(m, this, format, new ReadProfile.Host() {
            @Override public String spec() { return styleSpec(); }
            @Override public void apply(String spec) { applyProfile(spec); }
            @Override public void followDefault() {
                st.style = "";
                st.save();
            }
        });
        marksPanel = m.addSubPanel("书签", null);
        marksPanel.onOpen(new Runnable() {
            @Override public void run() { showMarks(marksPanel); }
        });
        return m;
    }

    private void buildLayout(ReadMenu.Panel p, boolean pdf) {
        if (pdf) {
            p.addSwitch("重排", reflow, new Ui.OnToggle() {
                @Override public void toggled(boolean on) {
                    reflow = on;
                    st.reflow = reflow ? 1 : 0;
                    saveStyle();
                    flowOff = 0;
                    relayout();
                }
            });
            zoomValue = p.addStep("字号", new View.OnClickListener() {
                @Override public void onClick(View v) { resize(-1); }
            }, new View.OnClickListener() {
                @Override public void onClick(View v) { resize(1); }
            });
            zoomValue.setText(String.valueOf(ZOOMS[zoom]));
            p.addSwitch("重排时隐藏脚注", noNotes, new Ui.OnToggle() {
                @Override public void toggled(boolean on) {
                    noNotes = on;
                    saveStyle();
                    if (flowing()) relayout();
                }
            });
        }
        fitRow = p.addNav("适应", new View.OnClickListener() {
            @Override public void onClick(View v) {
                fitWidth = !fitWidth;
                saveStyle();
                cache.evictAll();
                labels();
                reload();
            }
        });
        p.addSwitch("拆分跨页", split, new Ui.OnToggle() {
            @Override public void toggled(boolean on) {
                split = on;
                saveStyle();
                cache.evictAll();
                reload();
            }
        });
        dirRow = p.addNav("翻页方向", new View.OnClickListener() {
            @Override public void onClick(View v) {
                rtl = !rtl;
                saveStyle();
                labels();
                reload();
            }
        });
        labels();
    }

    /** "页边距" 按钮: 原页裁边 (显示负数); 重排时顶部可切到版面页边距. */
    private void buildMargin(ReadMenu m, ReadMenu.Panel p) {
        marginPanel = p;
        pagePanel = m.addTwin("版面页边距", p);
        final String note = "改动记在本书; 在偏好中可存为默认或自定义";
        p.note(note);
        pagePanel.note(note);
        addMarginTabs(m, p, 0);
        addMarginTabs(m, pagePanel, 1);
        for (int i = 0; i < 4; i++) {
            final int side = i;
            cropValues[i] = p.addStep(CROP_NAMES[i], new View.OnClickListener() {
                @Override public void onClick(View v) { stepCrop(side, 1); }   // 减号: 裁得更多
            }, new View.OnClickListener() {
                @Override public void onClick(View v) { stepCrop(side, -1); }
            });
            m.typable(p, cropValues[i], CROP_NAMES[i], "-", "%", MAX_CROP, new ReadMenu.Number() {
                @Override public int get() { return st.crop[(page & 1) * 4 + side]; }
                @Override public void set(int v) { setCrop(side, v); }
            });
            marginValues[i] = pagePanel.addStep(CROP_NAMES[i], new View.OnClickListener() {
                @Override public void onClick(View v) { stepMargin(side, -1); }
            }, new View.OnClickListener() {
                @Override public void onClick(View v) { stepMargin(side, 1); }
            });
            m.typable(pagePanel, marginValues[i], CROP_NAMES[i], "dp", ReaderActivity.MAX_MARGIN, new ReadMenu.Number() {
                @Override public int get() { return margins()[side]; }
                @Override public void set(int v) { setMargin(side, v); }
            });
            if (side == 1) {   // 上下两行之后
                addLinkSwitch(p, "上下边距相等", ReadState.LINK_CROP_V, 0, true);
                addLinkSwitch(pagePanel, "上下边距相等", ReadState.LINK_PAGE_V, 0, false);
            }
        }
        addLinkSwitch(p, "左右边距相等", ReadState.LINK_CROP_H, 2, true);
        addLinkSwitch(pagePanel, "左右边距相等", ReadState.LINK_PAGE_H, 2, false);
        p.addAction("重置裁边", new View.OnClickListener() {
            @Override public void onClick(View v) { resetCrop(); }
        });
        pagePanel.addAction("重置页边距", new View.OnClickListener() {
            @Override public void onClick(View v) { resetMargin(); }
        });
        p.onOpen(new Runnable() {
            @Override public void run() { refreshCrop(); }
        });
        pagePanel.onOpen(new Runnable() {
            @Override public void run() { refreshMargin(); }
        });
    }

    private void addLinkSwitch(ReadMenu.Panel p, String label, final int bit, final int side, final boolean crop) {
        p.addSwitch(label, (st.link & bit) != 0, new Ui.OnToggle() {
            @Override public void toggled(boolean on) { link(bit, on, side, crop); }
        });
    }

    /** 打开时右边立即取左边的值 (下取上), 之后改任一个另一个跟着变. side: 0 上, 2 左. */
    private void link(int bit, boolean on, int side, boolean crop) {
        st.link = on ? st.link | bit : st.link & ~bit;
        st.save();
        if (!on) return;
        if (crop) setCrop(side, st.crop[(page & 1) * 4 + side]);
        else setMargin(side, margins()[side]);
    }

    private void addMarginTabs(final ReadMenu m, ReadMenu.Panel p, int selected) {
        p.addTabs(new String[] { "原页裁边", "版面页边距" }, selected, new ReadMenu.Pick() {
            @Override public void pick(int which) { m.open(which == 0 ? marginPanel : pagePanel); }
        });
    }

    /** 裁边面板显示当前页所属 (奇数页或偶数页) 的那一组. */
    private void refreshCrop() {
        int odd = (page & 1) * 4;
        marginPanel.setTitle((page & 1) == 0 ? "奇数页裁边" : "偶数页裁边");
        for (int i = 0; i < 4; i++) cropValues[i].setText((st.crop[odd + i] == 0 ? "" : "-") + st.crop[odd + i] + "%");
    }

    /** 版面页边距面板改的那一组: 重排和原版页面分开记. */
    private int[] margins() {
        return flowing() ? margin : pad;
    }

    private void refreshMargin() {
        for (int i = 0; i < 4; i++) marginValues[i].setText(margins()[i] + "dp");
    }

    private void stepMargin(int i, int d) {
        int now = margins()[i], v = now;
        int[] levels = ReaderActivity.MARGINS;
        if (d > 0) {
            for (int k = 0; k < levels.length; k++) if (levels[k] > now) { v = levels[k]; break; }
        } else {
            if (!flowing()) v = 0;   // 原版页面可以减到不留边
            for (int k = levels.length - 1; k >= 0; k--) if (levels[k] < now) { v = levels[k]; break; }
        }
        setMargin(i, v);
    }

    private void setMargin(int i, int v) {
        boolean linked = (st.link & (i < 2 ? ReadState.LINK_PAGE_V : ReadState.LINK_PAGE_H)) != 0;
        int[] m = margins();
        if (v == m[i] && (!linked || v == m[i ^ 1])) return;
        m[i] = v;
        if (linked) m[i ^ 1] = v;   // 0 和 1 是上下, 2 和 3 是左右
        marginChanged();
    }

    private void resetMargin() {
        int[] m = margins();
        int def = flowing() ? ReaderActivity.DEF_MARGIN : 0;
        boolean changed = false;
        for (int i = 0; i < 4; i++) {
            changed |= m[i] != def;
            m[i] = def;
        }
        if (changed) marginChanged();
    }

    private void marginChanged() {
        saveStyle();
        refreshMargin();
        relayout();
    }

    private void stepCrop(int side, int step) {
        int k = (page & 1) * 4 + side;
        setCrop(side, Math.max(0, Math.min(st.crop[k] + step, MAX_CROP)));
    }

    /** 只清当前显示的那一组 (奇数页或偶数页). */
    private void resetCrop() {
        int k = (page & 1) * 4;
        boolean changed = false;
        for (int i = k; i < k + 4; i++) {
            changed |= st.crop[i] != 0;
            st.crop[i] = 0;
        }
        if (!changed) return;
        saveStyle();
        refreshCrop();
        relayout();
    }

    private void setCrop(int side, int c) {
        int k = (page & 1) * 4 + side;
        boolean linked = (st.link & (side < 2 ? ReadState.LINK_CROP_V : ReadState.LINK_CROP_H)) != 0;
        if (c == st.crop[k] && (!linked || c == st.crop[k ^ 1])) return;
        st.crop[k] = c;
        if (linked) st.crop[k ^ 1] = c;
        saveStyle();
        refreshCrop();
        relayout();
    }

    private void resize(int step) {
        int z = Math.max(0, Math.min(zoom + step, ZOOMS.length - 1));
        if (!reflow || z == zoom) return;
        zoom = z;
        st.zoom = zoom;
        saveStyle();
        zoomValue.setText(String.valueOf(ZOOMS[zoom]));
        relayout();
    }

    private void relayout() {
        gen++;
        cache.evictAll();
        loading.clear();
        resetPager();
        reload();
    }

    private void labels() {
        dirRow.setValue(rtl ? "右到左" : "左到右");
        fitRow.setValue(fitWidth ? "适宽" : "整页");
    }

    private void reload() {
        if (src != null) show(page, flowing() ? flowOff : 0);
    }

    private void showJump(ReadMenu.Panel p) {
        if (src == null) return;
        p.keypad("", p.text("当前") + " " + (page + 1) + " / " + src.count(), 1, src.count(), "页码不对", new ReadMenu.Entry() {
            @Override public void enter(int n) {
                show(n - 1, 0);
                Ctl.put("turn", System.currentTimeMillis() + " N");
                hideMenu();
            }
        });
        addFarActions(p);
    }

    /** 跳页面板里的最远位置: 在当前页之后才能跳过去. */
    private void addFarActions(ReadMenu.Panel p) {
        if (src == null || st == null) return;
        saveState();
        final int c = Math.max(0, Math.min(st.farChunk, src.count() - 1)), off = st.farOff;
        if (c > page) {
            p.addAction("跳到最远位置", String.valueOf(c + 1), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    show(c, off);
                    Ctl.put("turn", System.currentTimeMillis() + " N");
                    hideMenu();
                }
            });
        }
        p.addAction("重置最远位置", new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveState();
                st.resetFar();
                Ui.toast(ComicActivity.this, "已重置最远位置", false);
                hideMenu();
            }
        });
    }

    /** The table of contents of a mobi comic or a pdf: read once in a worker thread (the book text is unpacked), then shown as a list. */
    private void showToc(final ReadMenu m, final ReadMenu.Panel p) {
        if (src == null) return;
        if (tocRead != null || !(src instanceof ComicToc)) {
            listToc();
            return;
        }
        final ComicToc t = (ComicToc) src;
        p.message("正在打开...");
        new Thread(new Runnable() {
            @Override public void run() {
                List<Object[]> r;
                try {
                    r = t.toc();
                } catch (Throwable e) {
                    r = null;   // 读失败不记下, 下次再试
                }
                final List<Object[]> list = r;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || src == null) return;
                        tocRead = list;
                        if (m.isOpen(p)) listToc();
                    }
                });
            }
        }).start();
    }

    private void listToc() {
        List<BookToc.Item> items = new ArrayList<BookToc.Item>();
        for (int i = 0; tocRead != null && i < tocRead.size(); i++) {
            items.add(new BookToc.Item((Integer) tocRead.get(i)[1], 0, "", String.valueOf(tocRead.get(i)[0]), i));
        }
        bookToc.show(items);
    }

    private ReadState.Mark markHere() {
        if (st == null) return null;
        for (ReadState.Mark m : st.marks) if (m.chunk == page) return m;
        return null;
    }

    private void toggleMark() {
        if (src == null || st == null) return;
        ReadState.Mark m = markHere();
        if (m != null) {
            st.removeMark(m);
            Ui.toast(this, "已取消这页的书签", false);
        } else {
            st.addMark(new ReadState.Mark(page, offset(), String.format(T.t(this, "第 %d 页"), page + 1)));
            Ui.toast(this, "已加书签", false);
        }
    }

    private void showMarks(ReadMenu.Panel p) {
        if (src == null || st == null) return;
        if (st.marks.isEmpty()) {
            p.message("还没有书签");
            return;
        }
        final ReadState.Mark[] ms = st.marks.toArray(new ReadState.Mark[0]);
        List<String> items = new ArrayList<String>();
        for (ReadState.Mark mark : ms) items.add(mark.text);
        p.list(items, -1, new ReadMenu.Pick() {
            @Override public void pick(int which) {
                show(Math.max(0, Math.min(ms[which].chunk, src.count() - 1)), ms[which].off);
                Ctl.put("turn", System.currentTimeMillis() + " N");
                hideMenu();
            }
        });
    }

    // ------------------------------------------------------------------ the page

    /**
     * Draws one image. A page is cut into steps: the two halves of a spread (when split), and in "page width" mode the parts of a half that
     * is longer than the screen (each part starts 90 percent of a screen height after the one before, so a little of the picture is seen twice).
     */
    static final class ComicView extends View {
        interface Listener {
            void left();

            void right();

            void center();
        }

        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint note = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int tapSlop, swipeMin;
        private Bitmap bmp;
        private Rect crop;
        private Rect inset = new Rect();
        private boolean wide, rtl, fitWidth, cover;
        private boolean across;   // 分屏是横向的 (按高铺满时)
        private int halves = 1, segs = 1, unit;
        private Listener listener;
        private float downX, downY;
        private String message = "正在打开...";

        ComicView(Context c) {
            super(c);
            note.setColor(Color.BLACK);
            note.setTextSize(Ui.dp(c, 16));
            note.setTextAlign(Paint.Align.CENTER);
            tapSlop = Ui.dp(c, 20);
            swipeMin = Ui.dp(c, 60);
            setBackgroundColor(Color.WHITE);
        }

        void setListener(Listener l) { listener = l; }

        void setMessage(String m) {
            message = m;
            invalidate();
        }

        /** 页面四周的留白, 在下一次 setPage 时生效. */
        void setInset(Rect r) { inset = r; }

        /** 裁过边的页: 按高或宽铺满, 同样在下一次 setPage 时生效. */
        void setCover(boolean on) { cover = on; }

        /** 源位图到屏幕的缩放. */
        private float zoomOf(int aw, int ah) {
            float byWidth = aw / (crop.width() / (float) halves), byHeight = ah / (float) crop.height();
            if (cover) return PdfPages.scale(byWidth, byHeight);
            return fitWidth ? byWidth : Math.min(byWidth, byHeight);
        }

        private int areaWidth() { return getWidth() - inset.left - inset.right; }

        private int areaHeight() { return getHeight() - inset.top - inset.bottom; }

        void setPage(Bitmap b, Rect crop, boolean wide, boolean rtl, boolean fitWidth) {
            bmp = b;
            this.crop = b == null ? null : crop != null ? crop : new Rect(0, 0, b.getWidth(), b.getHeight());
            this.wide = wide;
            this.rtl = rtl;
            this.fitWidth = fitWidth;
            unit = 0;
            count();
            invalidate();
        }

        private void count() {
            halves = wide ? 2 : 1;
            segs = 1;
            across = false;
            int aw = areaWidth(), ah = areaHeight();
            if (bmp != null && (fitWidth || cover) && aw > 0 && ah > 0) {
                float scale = zoomOf(aw, ah);
                float sw = crop.width() / (float) halves * scale, sh = crop.height() * scale;
                if (sh > ah * 1.02f) segs = 1 + (int) Math.ceil((sh - ah) / (ah * 0.9f));
                else if (sw > aw * 1.02f) {
                    across = true;
                    segs = 1 + (int) Math.ceil((sw - aw) / (aw * 0.9f));
                }
            }
            unit = Math.max(0, Math.min(unit, halves * segs - 1));
        }

        int units() { return halves * segs; }

        int unit() { return unit; }

        void setUnit(int u) {
            unit = Math.max(0, Math.min(u, units() - 1));
            invalidate();
        }

        /** To the next (or previous) step of the page; false when there is none. */
        boolean step(boolean next) {
            int u = unit + (next ? 1 : -1);
            if (u < 0 || u >= units()) return false;
            unit = u;
            invalidate();
            return true;
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            count();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float vw = getWidth(), vh = getHeight();
            if (bmp == null) {
                float y = vh / 2f, lh = note.getTextSize() * 1.4f;
                String m = message;
                while (m.length() > 0) {
                    int n = Math.max(1, note.breakText(m, true, vw - Ui.dp(getContext(), 40), null));
                    canvas.drawText(m, 0, n, vw / 2f, y, note);
                    m = m.substring(n);
                    y += lh;
                }
                return;
            }
            vw = areaWidth();
            vh = areaHeight();
            int k = unit / segs, seg = unit % segs;
            int half = wide ? (rtl ? 1 - k : k) : 0;
            float hw = crop.width() / (float) halves, bh = crop.height();
            float scale = zoomOf((int) vw, (int) vh);
            float srcLeft = 0, srcTop = 0, srcW = hw, srcH = bh;
            if (segs > 1 && across) {
                int step = rtl ? segs - 1 - seg : seg;
                srcLeft = Math.min(step * vw * 0.9f, hw * scale - vw) / scale;
                srcW = vw / scale;
            } else if (segs > 1) {
                srcTop = Math.min(seg * vh * 0.9f, bh * scale - vh) / scale;
                srcH = vh / scale;
            }
            // 不超过 2% 的超出部分不分屏, 居中显示
            float dw = srcW * scale, dh = srcH * scale;
            float dl = inset.left + (vw - dw) / 2f, dt = inset.top + (segs > 1 && !across ? 0 : (vh - dh) / 2f);
            int sl = crop.left + Math.round(half * hw + srcLeft), st = crop.top + (int) srcTop;
            Rect from = new Rect(sl, st, sl + Math.round(srcW), crop.top + (int) Math.min(bh, srcTop + srcH));
            canvas.drawBitmap(bmp, from, new RectF(dl, dt, dl + dw, dt + dh), paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                    float dx = e.getX() - downX, dy = e.getY() - downY;
                    if (listener != null && Math.abs(dx) >= swipeMin && Math.abs(dx) > 2 * Math.abs(dy)) {
                        if (dx < 0) listener.right();
                        else listener.left();
                        return true;
                    }
                    if (listener != null && Math.abs(e.getX() - downX) < tapSlop && Math.abs(e.getY() - downY) < tapSlop) {
                        float x = e.getX(), w = getWidth();
                        if (x < w / 3) listener.left();
                        else if (x > w * 2 / 3) listener.right();
                        else listener.center();
                    }
                    return true;
                default:
                    return true;
            }
        }
    }
}
