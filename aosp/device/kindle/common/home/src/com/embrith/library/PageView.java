/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * PageView: One page of a chunk of text: the chunk is laid out once, cut into pages by lines, with a line of items
 * at the top and bottom. */
package com.embrith.library;

import com.embrith.home.Ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.LineHeightSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.ReplacementSpan;
import android.view.MotionEvent;
import android.view.View;

import java.util.Arrays;

/**
 * One page of a chunk of text. The chunk is laid out once (StaticLayout) and cut into pages by lines; the view draws the lines of the
 * current page, with a line of items at the top and one at the bottom. A tap in the left third = previous page, in the right third = next page, in the middle = menu;
 * a swipe to the left = next page, a swipe to the right = previous page.
 */
final class PageView extends View {
    static final int LAST = Integer.MAX_VALUE;   // setContent: start at the last page
    private static final int LARGE = 20000;      // 超过这个字数的章节分窗口排版
    private static final int WINDOW = 10000;     // 一个窗口的字数
    private static final int SNAP = 2000;        // 找段落边界时最多多看的字数

    /** 章节中已排版的一段. 页 i 占用行 cut[i] 到 cut[i + 1] - 1. */
    private static final class Win {
        int base;              // layout 的第 0 个字符在章节中的偏移
        int from, to;          // 首页起点和末页终点 (章节偏移)
        StaticLayout layout;
        int[] cut;

        int count() { return cut.length - 1; }

        int start(int p) { return base + layout.getLineStart(cut[p]); }
    }

    interface Listener {
        void left();

        void right();

        void center();
    }

    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint foot = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint head = new TextPaint(Paint.ANTI_ALIAS_FLAG);   // the top line is bold
    private final int tapSlop, swipeMin;
    private int padL, padR, padTop, padBot;
    private int indent;                       // first line indent, in half-width characters (a Chinese character is two)
    private CharSequence text;
    private Win cur, prev, next;             // 当前窗口, 以及前后预排好的窗口
    private int page;                        // 在当前窗口内的页号
    private int want;                         // the character that has to be on the page
    private boolean trimBlank;                // 删除原段间距: 空行压成零高度
    private float paraGap, titleGap;          // 额外的段间距和标题间距, 单位: 行
    private float size = 40f, mult = 1.5f;
    private String topL = "", topR = "", botL = "", botR = "";
    private Listener listener;
    private float downX, downY;

    PageView(Context c) {
        super(c);
        paint.setColor(Color.BLACK);
        paint.linkColor = Color.BLACK;   // 链接文字 (书内目录页): 默认值是全透明
        foot.setColor(Color.BLACK);
        foot.setTextSize(Ui.dp(c, 13));
        head.setColor(Color.BLACK);
        head.setTextSize(Ui.dp(c, 13));
        head.setFakeBoldText(true);
        padL = padR = Ui.dp(c, 26);
        padTop = Ui.dp(c, 40);
        padBot = Ui.dp(c, 44);
        tapSlop = Ui.dp(c, 20);
        swipeMin = Ui.dp(c, 60);
        setBackgroundColor(Color.WHITE);
    }

    void setListener(Listener l) { listener = l; }

    /** The four items around the page: top left, top right, bottom left, bottom right. */
    void setBars(String tl, String tr, String bl, String br) {
        topL = tl;
        topR = tr;
        botL = bl;
        botR = br;
        invalidate();
    }

    /**
     * Text size in pixels, the line spacing factor, the font (null: default), the four margins in pixels (top, bottom, left, right; the text
     * area starts exactly there, the top and bottom lines are drawn at a fixed distance from the screen edge) and the first line indent in
     * half-width characters (a Chinese character is two). The page keeps its first character.
     */
    void setStyle(float px, float lineMult, Typeface tf, int top, int bottom, int left, int right, int indentChars,
                  boolean trim, float gapLines, float titleLines) {
        if (cur != null) want = pageStart();
        trimBlank = trim;
        paraGap = gapLines;
        titleGap = titleLines;
        size = px;
        mult = lineMult;
        paint.setTypeface(tf);
        padL = left;
        padR = right;
        padTop = top;
        padBot = bottom;
        indent = indentChars;
        build();
        place();
        invalidate();
    }

    /** Show a new chunk, with character off (or LAST) on the page. */
    void setContent(CharSequence t, int off) {
        text = t;
        want = off;
        build();
        place();
        invalidate();
    }

    int textLength() { return text == null ? 0 : text.length(); }

    /** 分窗口排版时, 页号和总页数只在窗口内有效, 不对外显示. */
    boolean windowed() { return text != null && text.length() > LARGE; }

    int page() { return page; }

    int pageCount() { return cur == null ? 0 : cur.count(); }

    int pageStart() { return cur == null ? 0 : cur.start(page); }

    int pageEnd() {
        if (cur == null) return 0;
        return page + 1 < cur.count() ? cur.start(page + 1) : cur.to;
    }

    /** The first characters of the page, for the name of a bookmark. */
    String snippet(int max) {
        if (text == null) return "";
        int a = pageStart();
        int b = Math.min(text.length(), a + max);
        return text.subSequence(a, b).toString().replace('\n', ' ').replace('\r', ' ').trim();
    }

    boolean nextPage() {
        if (cur == null) return false;
        if (page + 1 < cur.count()) {
            page++;
        } else {
            if (cur.to >= text.length()) return false;
            Win w = next != null ? next : forward(cur.to, cur.to);
            if (w == null) return false;
            prev = cur;
            cur = w;
            next = null;
            page = 0;
        }
        invalidate();
        return true;
    }

    boolean prevPage() {
        if (cur == null) return false;
        if (page > 0) {
            page--;
        } else {
            if (cur.from <= 0) return false;
            Win w = prev != null ? prev : backward(cur.from);
            if (w == null) return false;
            next = cur;
            cur = w;
            prev = null;
            page = w.count() - 1;
        }
        invalidate();
        return true;
    }

    private boolean ready() {
        return text != null && getWidth() - padL - padR > 0 && getHeight() - padTop - padBot > 0;
    }

    /** 排版章节的 [a, b), 缩进只加在从 a 之后 (含 a) 开始的段落上. */
    private Win layoutPart(int a, int b) {
        paint.setTextSize(size);
        CharSequence part = a == 0 && b == text.length() ? text : text.subSequence(a, b);
        CharSequence src = part;
        if (indent > 0 || trimBlank || paraGap > 0 || titleGap > 0) {
            SpannableString sp = new SpannableString(part);
            int n = part.length(), s = 0;
            boolean partial = a > 0 && text.charAt(a - 1) != '\n';   // 窗口从段落中间开始: 这一段不缩进
            boolean open = b < text.length() && text.charAt(b - 1) != '\n';   // 窗口在段落中间结束: 末段不加间距
            boolean first = a == 0;   // 还在章节开头的标题里
            float lineH = paint.getFontSpacing();
            while (s < n) {
                int e = s;
                while (e < n && part.charAt(e) != '\n') e++;
                int end = Math.min(n, e + 1);
                if (e == n && end == n && open) end = -1;
                int stop = end < 0 ? n : end;
                int t = s;
                while (t < e && isBlank(part.charAt(t))) t++;   // the blanks the text starts the paragraph with: the indent of the setting replaces them
                if (indent > 0 && !partial) {
                    if (t > s) sp.setSpan(new NoWidth(), s, t, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if (e > s) sp.setSpan(new LeadingMarginSpan.Standard((int) (indent * size / 2), 0), s, stop, Spanned.SPAN_PARAGRAPH);
                }
                if (t == e && !partial) {
                    if (trimBlank && stop > s) sp.setSpan(new Collapse(), s, stop, Spanned.SPAN_PARAGRAPH);
                } else {
                    boolean title = first && isTitle(part, t, e);
                    // 标题间距 = 标题的段后间隔 (最后一个标题行), 段间距只管正文段落, 两者互不影响
                    boolean last = title && !nextIsTitle(part, stop);
                    first = title && !last;
                    int gap = Math.round((last ? titleGap : paraGap) * lineH);
                    if (gap > 0 && end >= 0 && stop > s) sp.setSpan(new Gap(stop, gap), s, stop, Spanned.SPAN_PARAGRAPH);
                }
                partial = false;
                s = stop;
            }
            src = sp;
        }
        Win w = new Win();
        w.base = a;
        w.layout = new StaticLayout(src, paint, getWidth() - padL - padR, Layout.Alignment.ALIGN_NORMAL, mult, 0f, false);
        return w;
    }

    /** 整段 [s, e) 带标题样式 (TXT 的标题行, 或 html 的 h1 到 h6). */
    private static boolean isTitle(CharSequence part, int s, int e) {
        if (!(part instanceof Spanned)) return false;
        Spanned sp = (Spanned) part;
        for (MetricAffectingSpan m : sp.getSpans(s, e, MetricAffectingSpan.class)) {
            boolean head = m instanceof TxtSource.Bold || m instanceof RelativeSizeSpan
                || m instanceof StyleSpan && (((StyleSpan) m).getStyle() & Typeface.BOLD) != 0;
            if (head && sp.getSpanStart(m) <= s && sp.getSpanEnd(m) >= e) return true;
        }
        return false;
    }

    /** 从 s 起的下一个非空段落是否也是标题; 后面没有正文时也算是, 不加标题间距. */
    private static boolean nextIsTitle(CharSequence part, int s) {
        int n = part.length();
        while (s < n) {
            int e = s;
            while (e < n && part.charAt(e) != '\n') e++;
            int t = s;
            while (t < e && isBlank(part.charAt(t))) t++;
            if (t < e) return isTitle(part, t, e);
            s = e + 1;
        }
        return true;
    }

    /** 可用的行数: 窗口不到章节末尾时, 去掉结尾换行产生的空行. */
    private int lines(Win w, int b) {
        int n = w.layout.getLineCount();
        if (b < text.length() && n > 1 && w.layout.getLineStart(n - 1) >= b - w.base) n--;
        return n;
    }

    /** 从行 line 起向下分页, 返回各页首行和结束行. */
    private int[] pagesDown(StaticLayout l, int line, int n) {
        int h = getHeight() - padTop - padBot;
        int[] cut = new int[n + 1];
        int cnt = 0;
        while (line < n) {
            cut[cnt++] = line;
            int top = l.getLineTop(line);
            int end = l.getLineForVertical(top + h);
            if (l.getLineBottom(end) > top + h) end--;
            if (end < line) end = line;
            line = Math.min(n, end + 1);
        }
        cut[cnt++] = n;
        return Arrays.copyOf(cut, cnt);
    }

    /** 从末行起向上分页, 保证末页正好停在窗口结尾. */
    private int[] pagesUp(StaticLayout l, int n) {
        int h = getHeight() - padTop - padBot;
        int[] rev = new int[n + 1];
        int cnt = 0, end = n;
        rev[cnt++] = n;
        while (end > 0) {
            int bottom = l.getLineBottom(end - 1);
            int s = end - 1;
            while (s > 0 && bottom - l.getLineTop(s - 1) <= h) s--;
            rev[cnt++] = s;
            end = s;
        }
        int[] cut = new int[cnt];
        for (int i = 0; i < cnt; i++) cut[i] = rev[cnt - 1 - i];
        return cut;
    }

    /** 向后的窗口: 从 a 排版, 首页从含字符 off 的行开始. 不完整的末页丢弃, 留给下一个窗口. */
    private Win forward(int a, int off) {
        if (!ready()) return null;
        int len = text.length(), b = len;
        boolean whole = true;   // b 是段落或章节的结尾
        if (windowed() && len - off > WINDOW) {
            int e = off + WINDOW;
            int stop = Math.min(len, e + SNAP);
            while (e < stop && text.charAt(e) != '\n') e++;
            whole = e >= len || text.charAt(e) == '\n';
            b = Math.min(len, whole ? e + 1 : e);
            if (b < len && Character.isLowSurrogate(text.charAt(b))) b++;
        }
        Win w = layoutPart(a, b);
        int n = lines(w, b);
        int line = w.layout.getLineForOffset(Math.max(0, Math.min(off, len) - a));
        int[] cut = pagesDown(w.layout, Math.min(line, Math.max(0, n - 1)), n);
        int keep = cut.length - 1;
        if (b < len && keep > 1) {
            // 段落中间截断且末页只有一行时, 上一页的断行可能受影响, 多丢一页
            boolean one = cut[keep] - cut[keep - 1] < 2;
            keep--;
            if (!whole && one && keep > 1) keep--;
        }
        w.to = keep == cut.length - 1 ? b : a + w.layout.getLineStart(cut[keep]);
        w.cut = Arrays.copyOf(cut, keep + 1);
        w.from = w.start(0);
        return w;
    }

    /** 向前的窗口: 正好停在字符 end 之前. */
    private Win backward(int end) {
        if (!ready()) return null;
        int a = Math.max(0, end - WINDOW);
        if (a > 0) {
            int s = a, stop = Math.max(0, a - SNAP);
            while (s > stop && text.charAt(s - 1) != '\n') s--;
            if (s == 0 || text.charAt(s - 1) == '\n') a = s;
            if (a > 0 && Character.isLowSurrogate(text.charAt(a))) a--;
        }
        Win w = layoutPart(a, end);
        int n = lines(w, end);
        int[] cut = a == 0 ? pagesDown(w.layout, 0, n) : pagesUp(w.layout, n);
        // 顶部那页可能不完整, 丢弃后由更前面的窗口排
        if (a > 0 && cut.length > 2) cut = Arrays.copyOfRange(cut, 1, cut.length);
        w.cut = cut;
        w.from = w.start(0);
        w.to = end;
        return w;
    }

    private void build() {
        removeCallbacks(prefetch);
        cur = prev = next = null;
    }

    private void place() {
        page = 0;
        if (!ready()) return;
        int len = text.length();
        if (windowed()) {
            if (want == LAST) {
                cur = backward(len);
                page = cur.count() - 1;
                return;
            }
            int off = Math.max(0, Math.min(want, len - 1));
            int a = off, stop = Math.max(0, off - SNAP);
            while (a > stop && text.charAt(a - 1) != '\n') a--;
            if (a > 0 && Character.isLowSurrogate(text.charAt(a))) a--;
            cur = forward(a, off);
            return;
        }
        cur = forward(0, 0);
        if (want == LAST) {
            page = cur.count() - 1;
            return;
        }
        int line = cur.layout.getLineForOffset(Math.max(0, Math.min(want, len)));
        for (int p = 0; p < cur.count(); p++) {
            if (cur.cut[p] <= line) page = p;
            else break;
        }
    }

    /** 剩余页数不超过 10% (至少 2 页) 时, 在当前页画完后预排相邻窗口. */
    private final Runnable prefetch = new Runnable() {
        @Override public void run() {
            if (cur == null || !windowed()) return;
            int near = Math.max(2, cur.count() / 10);
            if (next == null && cur.to < text.length() && cur.count() - 1 - page <= near) next = forward(cur.to, cur.to);
            if (prev == null && cur.from > 0 && page <= near) prev = backward(cur.from);
        }
    };

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        build();
        place();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (cur == null) {
            if (text == null) {
                foot.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("正在打开...", getWidth() / 2f, getHeight() / 2f, foot);
            }
            return;
        }
        StaticLayout layout = cur.layout;
        int start = cur.cut[page];
        int endLine = Math.max(start, cur.cut[page + 1] - 1);
        int top = layout.getLineTop(start), bottom = layout.getLineBottom(endLine);
        canvas.save();
        canvas.clipRect(padL, padTop, getWidth() - padR, padTop + (bottom - top));
        canvas.translate(padL, padTop - top);
        layout.draw(canvas);
        canvas.restore();
        bar(canvas, head, topL, topR, Ui.dp(getContext(), 18));
        bar(canvas, foot, botL, botR, getHeight() - Ui.dp(getContext(), 10));
        if (windowed()) {
            removeCallbacks(prefetch);
            post(prefetch);
        }
    }

    /** A line with one item at the left and one at the right; a long item is cut with "..." at its end. */
    private void bar(Canvas canvas, TextPaint foot, String l, String r, float y) {
        float w = getWidth() - padL - padR, gap = Ui.dp(getContext(), 12);
        foot.setTextAlign(Paint.Align.LEFT);
        CharSequence rs = TextUtils.ellipsize(r, foot, w * 0.45f, TextUtils.TruncateAt.END);
        float rw = rs.length() == 0 ? 0 : foot.measureText(rs, 0, rs.length());
        CharSequence ls = TextUtils.ellipsize(l, foot, Math.max(0f, w - rw - gap), TextUtils.TruncateAt.END);
        canvas.drawText(ls, 0, ls.length(), padL, y, foot);
        canvas.drawText(rs, 0, rs.length(), getWidth() - padR - rw, y, foot);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (listener != null && Math.abs(e.getX() - downX) < tapSlop && Math.abs(e.getY() - downY) < tapSlop) {
                    float x = e.getX(), w = getWidth();
                    if (x < w / 3) listener.left();
                    else if (x > w * 2 / 3) listener.right();
                    else listener.center();
                } else if (listener != null) {
                    // a swipe: finger to the left = next page, finger to the right = previous page
                    float dx = e.getX() - downX, dy = e.getY() - downY;
                    if (Math.abs(dx) >= swipeMin && Math.abs(dx) > 2 * Math.abs(dy)) {
                        if (dx < 0) listener.right();
                        else listener.left();
                    }
                }
                return true;
            default:
                return true;
        }
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t' || c == '\u3000' || c == '\u00a0';
    }

    /** 空行不占高度, 字符仍在, 偏移不变. */
    private static final class Collapse implements LineHeightSpan {
        @Override public void chooseHeight(CharSequence t, int start, int end, int spanstartv, int v, Paint.FontMetricsInt fm) {
            fm.top = fm.ascent = fm.descent = fm.bottom = 0;
        }
    }

    /** 在段落的最后一行下面加高. */
    private static final class Gap implements LineHeightSpan {
        private final int paraEnd, px;

        Gap(int paraEnd, int px) {
            this.paraEnd = paraEnd;
            this.px = px;
        }

        @Override public void chooseHeight(CharSequence t, int start, int end, int spanstartv, int v, Paint.FontMetricsInt fm) {
            if (end < paraEnd) return;
            fm.descent += px;
            fm.bottom += px;
        }
    }

    /** Takes no room and draws nothing: the characters stay in the text (so every offset in it stays the same) but are not seen. */
    private static final class NoWidth extends ReplacementSpan {
        @Override public int getSize(Paint p, CharSequence t, int start, int end, Paint.FontMetricsInt fm) {
            // StaticLayout 复用同一个 fm: 不重新取值会带上一行加过的段间距和标题间距
            if (fm != null) p.getFontMetricsInt(fm);
            return 0;
        }

        @Override public void draw(Canvas c, CharSequence t, int start, int end, float x, int top, int y, int bottom, Paint p) { }
    }
}