/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * BarsView: Bar chart shared by the check-in, overview and battery pages: one bar for each value, a label under it and a
 * short text over it. With a marked bar it is black and the others grey; without one the longer bar is the darker one. */
package com.embrith.library;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

import com.embrith.home.Ui;

/**
 * A bar chart. The colors follow the library color (black unless the color display is on). The battery page also gives a fixed
 * height of the bar area, a smallest full height, a text at the right end of the axis and a tap on a bar.
 */
public final class BarsView extends View {
    public interface Pick {
        void pick(int index);
    }

    private String[] labels, tops;
    private long[] values = new long[0];
    private int mark = -1;
    private final int barDp;
    private long full = 1;
    private String end;
    private Pick pick;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    BarsView(Context c, String[] labels, long[] values, String[] tops, int mark) {
        super(c);
        this.barDp = 0;
        set(labels, values, tops, mark);
    }

    /** barDp = height of the bar area; the data comes with set(). */
    public BarsView(Context c, int barDp) {
        super(c);
        this.barDp = barDp;
    }

    /** labels and tops may be null; mark < 0: no bar is marked. */
    public void set(String[] labels, long[] values, String[] tops, int mark) {
        this.labels = labels;
        this.values = values;
        this.tops = tops;
        this.mark = mark;
        invalidate();
    }

    /** The value of a bar of full height, when no value is larger. */
    public void setFull(long full) {
        this.full = Math.max(1, full);
    }

    /** A text at the right end of the label line (an hour axis): all bars then count as one element for the colors. */
    public void setEnd(String s) {
        end = s;
    }

    public void setPick(Pick p) {
        pick = p;
    }

    @Override
    protected void onMeasure(int w, int h) {
        if (barDp == 0) {
            super.onMeasure(w, h);
            return;
        }
        Context c = getContext();
        setMeasuredDimension(MeasureSpec.getSize(w), Ui.dp(c, barDp) + Ui.dp(c, 26) + (pick != null ? Ui.dp(c, 10) : 0));
    }

    @Override
    protected void onDraw(Canvas cv) {
        int n = values.length;
        if (n == 0) return;
        Context c = getContext();
        float w = getWidth();
        float labelH = Ui.dp(c, 24), topH = tops == null ? 0 : Ui.dp(c, 20);
        float base = barDp > 0 ? Ui.dp(c, barDp) : getHeight() - labelH - Ui.dp(c, 2);
        float textY = barDp > 0 ? base + Ui.dp(c, 21) : getHeight() - Ui.dp(c, 5);
        long peak = 1;
        for (long v : values) peak = Math.max(peak, v);
        long max = Math.max(full, peak);
        float cw = w / n, bw = cw * 0.56f;
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < n; i++) {
            float cx = cw * i + cw / 2f;
            float bh = values[i] > 0 ? Math.max(Ui.dp(c, 3), (base - topH) * values[i] / max) : Ui.dp(c, 2);
            int theme = com.embrith.home.Prefs.libAccent(c, end == null ? i : 0);   // the multicolor mode: one palette color per bar
            float depth = 0.3f + 0.7f * values[i] / peak;   // the longer the bar, the deeper the color
            if (mark < 0) paint.setColor(com.embrith.home.Prefs.mix(theme, depth));
            else if (i == mark) paint.setColor(theme);
            else paint.setColor(theme == Color.BLACK ? 0xFF999999 : com.embrith.home.Prefs.mix(theme, depth));
            cv.drawRect(cx - bw / 2f, base - bh, cx + bw / 2f, base, paint);
            paint.setColor(Color.BLACK);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(Ui.dp(c, 12));
            if (tops != null && tops[i].length() > 0) cv.drawText(tops[i], cx, base - bh - Ui.dp(c, 3), paint);
            paint.setTextSize(Ui.dp(c, 14));
            paint.setFakeBoldText(pick != null && i == mark);
            if (labels != null) cv.drawText(labels[i], cx, textY, paint);
            paint.setFakeBoldText(false);
            if (pick != null && i == mark) cv.drawCircle(cx, textY + Ui.dp(c, 9), Ui.dp(c, 3), paint);
        }
        if (barDp > 0) {
            paint.setColor(Ui.LINE);
            cv.drawRect(0, base, w, base + Math.max(1, Ui.dp(c, 1)), paint);
        }
        if (end != null) {
            paint.setColor(Color.BLACK);
            paint.setTextAlign(Paint.Align.RIGHT);
            paint.setTextSize(Ui.dp(c, 14));
            cv.drawText(end, w, textY, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (pick == null) return super.onTouchEvent(e);
        if (e.getActionMasked() == MotionEvent.ACTION_UP && values.length > 0) {
            int i = (int) (e.getX() * values.length / getWidth());
            pick.pick(Math.max(0, Math.min(values.length - 1, i)));
        }
        return true;
    }
}
