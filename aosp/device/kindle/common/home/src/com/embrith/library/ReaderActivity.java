/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ReaderActivity: The text reader: tap zones for previous page, next page and the menus at the top and bottom. */
package com.embrith.library;

import com.embrith.home.Ctl;
import com.embrith.home.Icons;
import com.embrith.home.Prefs;
import com.embrith.home.Ui;
import com.embrith.language.T;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The reader. A tap in the left third of the page = previous page, in the right third = next page, in the middle = the menus: at the top
 * (back, contents, bookmark, bookmarks) and at the bottom (font, size, line spacing, margin, first line indent, jump). The place and the
 * bookmarks are kept per book (see ReadState). The items on the top and bottom line of the page are chosen in the settings (keys rd_top_l,
 * rd_top_r, rd_bot_l, rd_bot_r; values none, title, author, chapter, time, percent, page, battery).
 */
public class ReaderActivity extends Activity {
    static final String EXTRA_PATH = "path";
    private static final float[] LINES = { 1.2f, 1.4f, 1.5f, 1.7f, 2.0f };
    static final int[] MARGINS = { 10, 18, 26, 36, 48 };   // dp, 加减号在这几档之间走
    static final int DEF_MARGIN = 26, MAX_MARGIN = 80;   // dp
    private static final String[] M_DP_KEYS = { "rd_margin_t_dp", "rd_margin_b_dp", "rd_margin_l_dp", "rd_margin_r_dp" };
    private static final String[] M_KEYS = { "rd_margin_t", "rd_margin_b", "rd_margin_l", "rd_margin_r" };   // top, bottom, left, right
    private static final String[] M_NAMES = { "上边距", "下边距", "左边距", "右边距" };
    private static final int MAX_INDENT = 8;   // in half-width characters
    private static final String FONT_DIR = "/dev/kindle/fonts";   // = /mnt/us/fonts on the Kindle

    private static final int P_SIZE = 1, P_LINE = 2, P_INDENT = 4, P_PARA = 5, P_TITLE = 6;
    private static final float[] GAPS = { 0f, 0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f };   // 段间距档位, 单位: 行

    private File book;
    private BookSource src;
    private ReadState st;
    private PageView pv;
    private ReadMenu menu;
    private ReadMenu.Panel marksPanel, prefPanel;
    private BookToc bookToc;
    private String format;
    private Ui.Row fontRow;
    private TextView sizeValue, lineValue, indentValue, paraValue, titleValue;
    private boolean trimBlank;
    private int paraIdx, titleIdx;
    private int chunkIdx;
    private long[] prefix;   // prefix[i] = the sizes of chunks 0..i-1
    private int turns;
    private int sizeSp, lineIdx, indent;
    private final int[] margin = new int[4];   // dp: top, bottom, left, right
    private final TextView[] marginVal = new TextView[4];
    private String fontName;
    private Typeface face;
    private final String[] slot = new String[4];   // top left, top right, bottom left, bottom right

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        book = new File(getIntent().getStringExtra(EXTRA_PATH));
        sizeSp = parse(Prefs.getStr(this, "rd_size", "20"), 20, 12, 48);
        lineIdx = parse(Prefs.getStr(this, "rd_line", "2"), 2, 0, LINES.length - 1);
        int oldMargin = parse(Prefs.getStr(this, "rd_margin", "2"), 2, 0, MARGINS.length - 1);   // the single margin of older versions
        for (int i = 0; i < 4; i++) {
            int level = parse(Prefs.getStr(this, M_KEYS[i], String.valueOf(oldMargin)), oldMargin, 0, MARGINS.length - 1);   // 旧版本存的是档位
            margin[i] = parse(Prefs.getStr(this, M_DP_KEYS[i], String.valueOf(MARGINS[level])), MARGINS[level], 0, MAX_MARGIN);
        }
        int oldIndent = parse(Prefs.getStr(this, "rd_indent", "0"), 0, 0, 4) * 2;   // older versions counted Chinese characters
        indent = parse(Prefs.getStr(this, "rd_indent_c", String.valueOf(oldIndent)), oldIndent, 0, MAX_INDENT);
        trimBlank = "1".equals(Prefs.getStr(this, "rd_trim", "0"));
        paraIdx = parse(Prefs.getStr(this, "rd_pgap", "0"), 0, 0, GAPS.length - 1);
        titleIdx = parse(Prefs.getStr(this, "rd_tgap", "0"), 0, 0, GAPS.length - 1);
        fontName = Prefs.getStr(this, "rd_font", "");
        // 上面读到的是旧版本的全局设置, 作为底值; 再叠加本格式的默认偏好和这本书自己的设置
        format = formatOf(book);
        st = ReadState.load(book);
        readStyle(ReadProfile.resolve(this, format, st.style));
        face = loadFont(fontName);
        slot[0] = Prefs.getStr(this, "rd_top_l", "title");
        slot[1] = Prefs.getStr(this, "rd_top_r", "time");
        slot[2] = Prefs.getStr(this, "rd_bot_l", "percent");
        slot[3] = Prefs.getStr(this, "rd_bot_r", "page");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        pv = new PageView(this);
        setPvStyle();
        pv.setListener(new PageView.Listener() {
            @Override public void left() { if (!hideMenu()) turn(false); }
            @Override public void right() { if (!hideMenu()) turn(true); }
            @Override public void center() {
                if (hideMenu()) return;
                showMenu();
                Ctl.put("turn", System.currentTimeMillis() + " c");
            }
        });
        root.addView(pv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        menu = buildMenu();
        menu.attach(root);
        setContentView(root);

        LibStore.touchRecent(book);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final BookSource s = open(book);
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

    private static int parse(String s, int def, int min, int max) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(s)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private float px(int sp) {
        return sp * getResources().getDisplayMetrics().scaledDensity;
    }

    private static Typeface loadFont(String name) {
        if (name == null || name.length() == 0) return null;
        try {
            return Typeface.createFromFile(new File(FONT_DIR, name));
        } catch (RuntimeException e) {
            return null;   // the file is gone or damaged: the default font
        }
    }

    /** 偏好按格式分开: txt, epub, mobi (含 azw, azw3), kfx. */
    private static String formatOf(File f) {
        String ext = LibStore.ext(f.getName());
        if (ext.equals("kfx") || (ext.equals("azw") && KfxSource.sniff(f))) return "kfx";
        return ext.equals("azw") || ext.equals("azw3") || ext.equals("prc") ? "mobi" : ext;
    }

    private void readStyle(Map<String, String> m) {
        sizeSp = parse(m.get("size"), sizeSp, 12, 48);
        lineIdx = parse(m.get("line"), lineIdx, 0, LINES.length - 1);
        indent = parse(m.get("indent"), indent, 0, MAX_INDENT);
        if (m.containsKey("trim")) trimBlank = "1".equals(m.get("trim"));
        paraIdx = parse(m.get("pgap"), paraIdx, 0, GAPS.length - 1);
        titleIdx = parse(m.get("tgap"), titleIdx, 0, GAPS.length - 1);
        if (m.containsKey("font")) fontName = m.get("font");
        for (int i = 0; i < 4; i++) margin[i] = parse(m.get("m" + i), margin[i], 0, MAX_MARGIN);
    }

    private String styleSpec() {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("size", String.valueOf(sizeSp));
        m.put("line", String.valueOf(lineIdx));
        m.put("indent", String.valueOf(indent));
        m.put("trim", trimBlank ? "1" : "0");
        m.put("pgap", String.valueOf(paraIdx));
        m.put("tgap", String.valueOf(titleIdx));
        m.put("font", fontName);
        for (int i = 0; i < 4; i++) m.put("m" + i, String.valueOf(margin[i]));
        return ReadProfile.join(m);
    }

    /** 改过的设置只记在这本书上. */
    private void saveStyle() {
        st.style = styleSpec();
        st.save();
    }

    private BookSource open(File f) throws Exception {
        String ext = LibStore.ext(f.getName());
        if (ext.equals("txt")) return new TxtSource(f, Prefs.getStr(this, "txt_regex", ""));
        if (ext.equals("epub")) return new EpubSource(f);
        if (ext.equals("kfx") || (ext.equals("azw") && KfxSource.sniff(f))) return new KfxSource(f);
        if (ext.equals("mobi") || ext.equals("azw") || ext.equals("azw3")) return new MobiSource(f);
        throw new java.io.IOException(T.t(this, "这个格式的阅读还没有实现: ") + ext);
    }

    private void failed(Throwable t) {
        String m = t.getMessage();
        Ui.toast(this, m == null || m.length() == 0 ? "打不开这本书" : m, true);
        finish();
    }

    private void opened(BookSource s) {
        src = s;
        int n = s.count();
        if (n == 0) {
            Ui.toast(this, "这本书是空的", false);
            finish();
            return;
        }
        prefix = new long[n + 1];
        for (int i = 0; i < n; i++) prefix[i + 1] = prefix[i] + Math.max(1, s.weight(i));
        load(Math.max(0, Math.min(st.chunk, n - 1)), st.off, 0);
    }

    /** Show chunk c with character off on the page (off &lt; 0: frac of the way into the chunk, PageView.LAST: the last page). */
    private void load(int c, int off, double frac) {
        chunkIdx = c;
        try {
            CharSequence t = src.chunk(c);
            pv.setContent(t, off >= 0 || off == PageView.LAST ? off : (int) (frac * t.length()));
        } catch (java.io.IOException e) {
            failed(e);
            return;
        }
        bars();
    }

    private double percent() {
        int len = Math.max(1, pv.textLength());
        double f = Math.min(1.0, (double) pv.pageStart() / len);
        return 100.0 * (prefix[chunkIdx] + Math.max(1, src.weight(chunkIdx)) * f) / prefix[prefix.length - 1];
    }

    // ------------------------------------------------------------------ the items around the page

    private void bars() {
        pv.setBars(item(slot[0]), item(slot[1]), item(slot[2]), item(slot[3]));
        menu.setInfo(item("percent"));
    }

    private String item(String id) {
        if (id == null) return "";
        switch (id) {
            case "title": {
                String t = src.bookTitle();
                if (t != null && t.length() > 0) return t;
                String n = book.getName();
                int dot = n.lastIndexOf('.');
                return dot > 0 ? n.substring(0, dot) : n;
            }
            case "author": {
                String a = src.author();
                return a == null ? "" : a;
            }
            case "chapter": {
                String c = src.chapterTitle(chunkIdx);
                return c == null ? "" : c;
            }
            case "time":
                return new SimpleDateFormat("1".equals(Prefs.getStr(this, "clock24", "1")) ? "HH:mm" : "h:mm", Locale.US).format(new Date());
            case "percent":
                return String.format(Locale.US, "%.1f%%", percent());
            case "page":
                if (!pv.windowed()) return (pv.page() + 1) + " / " + pv.pageCount();
                // 超大章节不显示页码, 改显示百分比 (别处已显示时留空)
                return Arrays.asList(slot).contains("percent") ? "" : String.format(Locale.US, "%.1f%%", percent());
            case "battery": {
                Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                int level = b == null ? -1 : b.getIntExtra("level", -1), scale = b == null ? 100 : b.getIntExtra("scale", 100);
                return level < 0 || scale <= 0 ? "" : (100 * level / scale) + "%";
            }
            default:
                return "";
        }
    }

    // ------------------------------------------------------------------ turning pages

    private void showMenu() {
        markLabel();
        menu.show();
    }

    private boolean hideMenu() {
        return menu.hide();
    }

    private void markLabel() {
        menu.setMarked(markHere() != null);
    }

    private void turn(boolean next) {
        if (src == null) return;
        boolean ok = next ? pv.nextPage() : pv.prevPage();
        if (!ok) {
            int c = chunkIdx + (next ? 1 : -1);
            if (c < 0 || c >= src.count()) {
                Ui.toast(this, next ? "已经是最后一页" : "已经是第一页", false);
                return;
            }
            load(c, next ? 0 : PageView.LAST, 0);
        }
        Ctl.put("turn", System.currentTimeMillis() + (next ? " N" : " P"));
        bars();
        if (++turns % 10 == 0) saveState();
    }

    private void saveState() {
        if (src == null || st == null) return;
        st.chunk = chunkIdx;
        st.off = pv.pageStart();
        st.pct = Math.max(0, Math.min(100, percent()));
        st.save();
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
        if (src != null) src.close();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (!hideMenu()) finish();
    }

    // ------------------------------------------------------------------ menus

    /** 文字阅读页的菜单. */
    private ReadMenu buildMenu() {
        final ReadMenu m = new ReadMenu(this, book.getName(), new ReadMenu.Actions() {
            @Override public void back() { finish(); }
            @Override public void toggleMark() {
                ReaderActivity.this.toggleMark();
                markLabel();
                if (menu.isOpen(marksPanel)) showMarks(menu, marksPanel);
            }
            @Override public void marks() { menu.toggle(marksPanel); }
        });
        final ReadMenu.Panel toc = m.addPanel(Icons.LIST, "目录");
        toc.onOpen(new Runnable() {
            @Override public void run() { showToc(toc); }
        });
        bookToc = new BookToc(this, m, toc, st, new BookToc.Host() {
            @Override public String at(int chunk, int off) { return placeText(chunk, off); }
            @Override public boolean reached(int chunk, int off) { return chunk < chunkIdx || (chunk == chunkIdx && off < pv.pageEnd()); }
            @Override public int[] here() { return new int[] { chunkIdx, pv.pageStart() }; }
            @Override public String defaultName() { return placeText(chunkIdx, pv.pageStart()); }
            @Override public void go(int chunk, int off) {
                load(Math.max(0, Math.min(chunk, src.count() - 1)), off, 0);
                Ctl.put("turn", System.currentTimeMillis() + " N");
                hideMenu();
            }
        });
        final ReadMenu.Panel jump = m.addPanel(Icons.JUMP, "进度");
        jump.onOpen(new Runnable() {
            @Override public void run() { showJump(jump); }
        });
        ReadMenu.Panel layout = m.addPanel(Icons.LAYOUT, "版式");
        buildLayout(m, layout);
        buildParagraph(m, layout);
        buildMargin(m, m.addPanel(Icons.MARGIN, "页边距"));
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
            @Override public void run() { showMarks(m, marksPanel); }
        });
        refreshValues();
        return m;
    }

    /** 应用一份偏好: 改这本书的设置, 菜单重建后各开关和数值随之更新. */
    private void applyProfile(String spec) {
        readStyle(ReadProfile.parse(spec));
        face = loadFont(fontName);
        saveStyle();
        FrameLayout root = (FrameLayout) pv.getParent();
        menu.detach(root);
        menu = buildMenu();
        menu.attach(root);
        applyStyle();
        markLabel();
        menu.show();
        menu.open(prefPanel);
        Ui.toast(this, "已应用", false);
    }

    private void buildLayout(final ReadMenu m, ReadMenu.Panel p) {
        final ReadMenu.Panel fonts = m.addSubPanel("字体", p);
        final ReadMenu.Panel layout = p;
        fonts.onOpen(new Runnable() {
            @Override public void run() { showFonts(m, fonts, layout); }
        });
        fontRow = p.addNav("字体", new View.OnClickListener() {
            @Override public void onClick(View v) { m.open(fonts); }
        });
        sizeValue = addStyleStep(p, "字号", P_SIZE);
        lineValue = addStyleStep(p, "行距", P_LINE);
    }

    /** 版式 > 段落: 首行缩进和段间距. */
    private void buildParagraph(final ReadMenu m, ReadMenu.Panel layout) {
        final ReadMenu.Panel p = m.addSubPanel("版式 / 段落", layout);
        layout.addNav("段落", new View.OnClickListener() {
            @Override public void onClick(View v) { m.open(p); }
        });
        indentValue = addStyleStep(p, "首行缩进", P_INDENT);
        p.addSwitch("删除原段间距", trimBlank, new Ui.OnToggle() {
            @Override public void toggled(boolean on) {
                trimBlank = on;
                saveStyle();
                applyStyle();
            }
        });
        paraValue = addStyleStep(p, "段间距", P_PARA);
        titleValue = addStyleStep(p, "标题间距", P_TITLE);
    }

    private String gapText(int i) {
        if (i == 0) return "无";
        String num = String.valueOf(GAPS[i]);
        if (num.endsWith(".0")) num = num.substring(0, num.length() - 2);
        return num + " " + T.t(this, "行");
    }

    private TextView addStyleStep(ReadMenu.Panel p, String label, final int what) {
        return p.addStep(label, new View.OnClickListener() {
            @Override public void onClick(View v) { step(what, -1); }
        }, new View.OnClickListener() {
            @Override public void onClick(View v) { step(what, 1); }
        });
    }

    private void buildMargin(ReadMenu m, ReadMenu.Panel p) {
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            marginVal[i] = p.addStep(M_NAMES[i], new View.OnClickListener() {
                @Override public void onClick(View v) { stepMargin(idx, -1); }
            }, new View.OnClickListener() {
                @Override public void onClick(View v) { stepMargin(idx, 1); }
            });
            m.typable(p, marginVal[i], M_NAMES[i], "dp", MAX_MARGIN, new ReadMenu.Number() {
                @Override public int get() { return margin[idx]; }
                @Override public void set(int v) { setMargin(idx, v); }
            });
        }
        p.addAction("重置页边距", new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean changed = false;
                for (int i = 0; i < 4; i++) changed |= putMargin(i, DEF_MARGIN);
                if (!changed) return;
                saveStyle();
                refreshValues();
                applyStyle();
            }
        });
    }

    private void refreshValues() {
        fontRow.setValue(fontName.length() == 0 ? "系统默认" : fontName);
        sizeValue.setText(String.valueOf(sizeSp));
        lineValue.setText(String.valueOf(LINES[lineIdx]));
        indentValue.setText(indent == 0 ? "无" : indent + " " + T.t(this, "字符"));
        for (int i = 0; i < 4; i++) marginVal[i].setText(String.valueOf(margin[i]));
        paraValue.setText(gapText(paraIdx));
        titleValue.setText(gapText(titleIdx));
    }

    private void step(int what, int d) {
        switch (what) {
            case P_SIZE:
                sizeSp = Math.max(12, Math.min(48, sizeSp + 2 * d));
                saveStyle();
                break;
            case P_LINE:
                lineIdx = Math.max(0, Math.min(LINES.length - 1, lineIdx + d));
                saveStyle();
                break;
            case P_INDENT:
                indent = Math.max(0, Math.min(MAX_INDENT, indent + d));
                saveStyle();
                break;
            case P_PARA:
                paraIdx = Math.max(0, Math.min(GAPS.length - 1, paraIdx + d));
                saveStyle();
                break;
            case P_TITLE:
                titleIdx = Math.max(0, Math.min(GAPS.length - 1, titleIdx + d));
                saveStyle();
                break;
            default:
                return;
        }
        refreshValues();
        applyStyle();
    }

    private int marginPx(int i) { return Ui.dp(this, margin[i]); }

    private void setPvStyle() {
        pv.setStyle(px(sizeSp), LINES[lineIdx], face, marginPx(0), marginPx(1), marginPx(2), marginPx(3), indent,
                trimBlank, GAPS[paraIdx], GAPS[titleIdx]);
    }

    /** 加减号: 到下一个 (上一个) 档位; 已经在最外侧档位之外时不变. */
    private void stepMargin(int i, int d) {
        int v = margin[i];
        if (d > 0) {
            for (int k = 0; k < MARGINS.length; k++) if (MARGINS[k] > margin[i]) { v = MARGINS[k]; break; }
        } else {
            for (int k = MARGINS.length - 1; k >= 0; k--) if (MARGINS[k] < margin[i]) { v = MARGINS[k]; break; }
        }
        setMargin(i, v);
    }

    private boolean putMargin(int i, int v) {
        if (v == margin[i]) return false;
        margin[i] = v;
        return true;
    }

    private void setMargin(int i, int v) {
        if (!putMargin(i, v)) return;
        saveStyle();
        refreshValues();
        applyStyle();
    }

    private void applyStyle() {
        setPvStyle();
        if (src != null) bars();
    }

    private void showFonts(final ReadMenu m, ReadMenu.Panel p, final ReadMenu.Panel back) {
        final List<String> ids = new ArrayList<String>();
        ids.add("");
        File[] fs = new File(FONT_DIR).listFiles();
        if (fs != null) {
            Arrays.sort(fs);
            for (File f : fs) {
                String n = f.getName().toLowerCase(Locale.US);
                if (f.isFile() && (!n.startsWith(".") || Prefs.showHidden(this)) && (n.endsWith(".ttf") || n.endsWith(".otf"))) ids.add(f.getName());
            }
        }
        List<String> items = new ArrayList<String>();
        for (String id : ids) items.add(id.length() == 0 ? p.text("系统默认") : id);
        p.list(items, ids.indexOf(fontName), new ReadMenu.Pick() {
            @Override public void pick(int which) {
                fontName = ids.get(which);
                saveStyle();
                face = loadFont(fontName);
                refreshValues();
                applyStyle();
                m.open(back);
            }
        });
    }

    /** 书里的目录: 每节一项. 一节都没有名字时当作没有目录. */
    private void showToc(ReadMenu.Panel p) {
        if (src == null) return;
        int n = src.count();
        boolean named = false;
        for (int i = 0; i < n && !named; i++) named = src.chapterTitle(i) != null && src.chapterTitle(i).length() > 0;
        List<BookToc.Item> items = new ArrayList<BookToc.Item>();
        for (int i = 0; named && i < n; i++) {
            String t = src.chapterTitle(i);
            items.add(new BookToc.Item(i, 0, src.chapterLevel(i) > 0 ? "\u3000\u3000" : "",
                    t == null || t.length() == 0 ? String.format(T.t(this, "第 %d 段"), i + 1) : t, i));
        }
        bookToc.show(items);
    }

    /** 目录右侧显示的位置: 全书的百分比. */
    private String placeText(int chunk, int off) {
        int c = Math.max(0, Math.min(chunk, src.count() - 1));
        long w = Math.max(1, src.weight(c));
        return String.format(Locale.US, "%.0f%%", 100.0 * (prefix[c] + Math.min(off, w)) / prefix[prefix.length - 1]);
    }

    private void showJump(ReadMenu.Panel p) {
        if (src == null) return;
        p.keypad(" %", p.text("当前") + " " + item("percent"), 0, 100, "超出范围", new ReadMenu.Entry() {
            @Override public void enter(int pct) {
                long target = prefix[prefix.length - 1] * pct / 100;
                int c = 0;
                while (c + 1 < src.count() && prefix[c + 1] <= target) c++;
                double frac = pct >= 100 ? 0.999 : (double) (target - prefix[c]) / Math.max(1, src.weight(c));
                load(c, -1, frac);
                Ctl.put("turn", System.currentTimeMillis() + " N");
                hideMenu();
            }
        });
        addFarActions(p);
    }

    /** 进度面板里的最远位置: 在本页之后才能跳过去. */
    private void addFarActions(ReadMenu.Panel p) {
        if (src == null || st == null) return;
        saveState();
        final int c = Math.max(0, Math.min(st.farChunk, src.count() - 1)), off = st.farOff;
        if (c > chunkIdx || (c == chunkIdx && off >= pv.pageEnd())) {
            String at = st.farPct < 0 ? "" : String.format(Locale.US, "%.1f%%", st.farPct);
            p.addAction("跳到最远位置", at, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    load(c, off, 0);
                    Ctl.put("turn", System.currentTimeMillis() + " N");
                    hideMenu();
                }
            });
        }
        p.addAction("重置最远位置", new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveState();
                st.resetFar();
                Ui.toast(ReaderActivity.this, "已重置最远位置", false);
                hideMenu();
            }
        });
    }

    private ReadState.Mark markHere() {
        if (st == null) return null;
        int a = pv.pageStart(), b = pv.pageEnd();
        for (ReadState.Mark m : st.marks) if (m.chunk == chunkIdx && m.off >= a && m.off < b) return m;
        return null;
    }

    private void toggleMark() {
        if (src == null || st == null) return;
        ReadState.Mark m = markHere();
        if (m != null) {
            st.removeMark(m);
            Ui.toast(this, "已取消这页的书签", false);
        } else {
            st.addMark(new ReadState.Mark(chunkIdx, pv.pageStart(), pv.snippet(24)));
            Ui.toast(this, "已加书签", false);
        }
    }

    private void showMarks(ReadMenu m, ReadMenu.Panel p) {
        if (src == null || st == null) return;
        if (st.marks.isEmpty()) {
            p.message("还没有书签");
            return;
        }
        final ReadState.Mark[] ms = st.marks.toArray(new ReadState.Mark[0]);
        List<String> items = new ArrayList<String>();
        for (int i = 0; i < ms.length; i++) {
            double pct = 100.0 * prefix[ms[i].chunk] / prefix[prefix.length - 1];   // where its section starts
            items.add(String.format(Locale.US, "%.0f%%  ", pct) + (ms[i].text.length() == 0 ? p.text("(空白)") : ms[i].text));
        }
        p.list(items, -1, new ReadMenu.Pick() {
            @Override public void pick(int which) {
                load(ms[which].chunk, ms[which].off, 0);
                Ctl.put("turn", System.currentTimeMillis() + " N");
                hideMenu();
            }
        });
    }
}
