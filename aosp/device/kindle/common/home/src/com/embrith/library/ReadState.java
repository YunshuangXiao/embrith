/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ReadState: Where the reader stopped in a book, its bookmarks and table of contents changes, kept per book under library/state. */
package com.embrith.library;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where the reader stopped in a book, and its bookmarks: /sdcard/Embrith/library/state/&lt;hash of the path&gt;.txt, lines "c=chunk", "o=offset",
 * "m=chunk,offset,text" (one per bookmark), "r=0|1" and "z=index" (pdf only: reflow on, size step),
 * "g=8 numbers" (pdf only: page margins cut off, percent of the page; top,bottom,left,right of odd pages, then of even pages),
 * "s=layout settings of this book" (see ReadProfile; empty = follow the default preference),
 * "e=bits" (pdf only: the margins that are kept equal, see LINK_*),
 * table of contents changes (see BookToc; the book file is never changed, not synced to other devices):
 * "n=chunk,offset,name" (entry added), "x=index,name" (entry of the book renamed), "y=index" (entry of the book deleted).
 * For the data sync (host/src/ksync_data.h): "f=chunk,offset,percent" (the furthest place, only when after the current one),
 * "k=ms" (the furthest place was reset), "t=chunk,offset,ms" (bookmark added), "d=chunk,offset,ms" (bookmark deleted).
 */
final class ReadState {
    static final class Mark {
        final int chunk, off;
        final String text;

        Mark(int chunk, int off, String text) {
            this.chunk = chunk;
            this.off = off;
            this.text = text;
        }
    }

    /** 读者加的目录条目. */
    static final class TocAdd {
        final int chunk, off;
        String name;

        TocAdd(int chunk, int off, String name) {
            this.chunk = chunk;
            this.off = off;
            this.name = name;
        }
    }

    // 边距相等的开关: 原页裁边的上下, 左右, 版面页边距的上下, 左右
    static final int LINK_CROP_V = 1, LINK_CROP_H = 2, LINK_PAGE_V = 4, LINK_PAGE_H = 8;

    private static final File DIR = new File(LibStore.DIR, "state");

    int chunk, off;
    double pct = -1;   // how far the reader is in the book, 0..100; -1 = not known (the book was last read before this was kept)
    int reflow = -1, zoom = -1;   // pdf 重排开关和字号档位, -1 = 这本书没设过
    final int[] crop = new int[8];   // pdf 页边距占页面的百分比: 奇数页 上, 下, 左, 右, 然后偶数页
    final List<Mark> marks = new ArrayList<Mark>();
    int link;   // LINK_* 的组合
    final List<TocAdd> tocAdded = new ArrayList<TocAdd>();
    final Map<Integer, String> tocNames = new HashMap<Integer, String>();   // 原目录的序号 -> 改后的名称
    final Set<Integer> tocGone = new HashSet<Integer>();   // 删掉的原目录序号
    String style;   // 这本书自己的版式设置 (见 ReadProfile); null = 从没设过, "" = 跟随默认偏好
    int farChunk, farOff;   // 最远位置, 不在当前位置之后时等于当前位置
    double farPct = -1;
    private long farReset;   // 上次重置最远位置的时间
    private final Map<String, Long> added = new HashMap<String, Long>(), deleted = new HashMap<String, Long>();   // "chunk,off" -> ms
    private final File file;

    private ReadState(File file) {
        this.file = file;
    }

    /** True when the book was opened before (the state file exists). */
    static boolean opened(File book) {
        return new File(DIR, Integer.toHexString(book.getPath().hashCode()) + ".txt").isFile();
    }

    /**
     * The progress of a book for its badge: -2 when it was never opened, -1 when the percent is not known, else 0..100. The state file is
     * parsed once and again only when its time or size changed (BookInfo keeps the answer).
     */
    static double progress(Context c, File book) {
        File s = new File(DIR, Integer.toHexString(book.getPath().hashCode()) + ".txt");
        long t = s.lastModified(), n = s.length();
        if (t == 0) return -2;
        Double kept = BookInfo.progress(c, book.getPath(), t, n);
        if (kept != null) return kept.doubleValue();
        double p = load(book).pct;
        BookInfo.putProgress(c, book.getPath(), t, n, p);
        return p;
    }

    static ReadState load(File book) {
        return read(new File(DIR, Integer.toHexString(book.getPath().hashCode()) + ".txt"));
    }

    private static ReadState read(File file) {
        ReadState s = new ReadState(file);
        boolean far = false;
        for (String line : LibStore.readLines(s.file)) {
            try {
                if (line.startsWith("c=")) {
                    s.chunk = Integer.parseInt(line.substring(2));
                } else if (line.startsWith("o=")) {
                    s.off = Integer.parseInt(line.substring(2));
                } else if (line.startsWith("p=")) {
                    s.pct = Double.parseDouble(line.substring(2));
                } else if (line.startsWith("r=")) {
                    s.reflow = Integer.parseInt(line.substring(2));
                } else if (line.startsWith("s=")) {
                    s.style = line.substring(2);
                } else if (line.startsWith("e=")) {
                    s.link = Integer.parseInt(line.substring(2));
                } else if (line.startsWith("n=")) {
                    String[] p = line.substring(2).split(",", 3);
                    if (p.length == 3) s.tocAdded.add(new TocAdd(Integer.parseInt(p[0]), Integer.parseInt(p[1]), p[2]));
                } else if (line.startsWith("x=")) {
                    String[] p = line.substring(2).split(",", 2);
                    if (p.length == 2) s.tocNames.put(Integer.parseInt(p[0]), p[1]);
                } else if (line.startsWith("y=")) {
                    s.tocGone.add(Integer.parseInt(line.substring(2)));
                } else if (line.startsWith("z=")) {
                    s.zoom = Integer.parseInt(line.substring(2));
                } else if (line.startsWith("g=")) {
                    String[] p = line.substring(2).split(",");
                    if (p.length == 8) for (int i = 0; i < 8; i++) s.crop[i] = Integer.parseInt(p[i]);
                } else if (line.startsWith("m=")) {
                    String[] p = line.substring(2).split(",", 3);
                    if (p.length == 3) s.marks.add(new Mark(Integer.parseInt(p[0]), Integer.parseInt(p[1]), p[2]));
                } else if (line.startsWith("f=")) {
                    String[] p = line.substring(2).split(",", 3);
                    if (p.length >= 2) {
                        s.farChunk = Integer.parseInt(p[0]);
                        s.farOff = Integer.parseInt(p[1]);
                        if (p.length == 3 && p[2].length() > 0) s.farPct = Double.parseDouble(p[2]);
                        far = true;
                    }
                } else if (line.startsWith("k=")) {
                    s.farReset = Long.parseLong(line.substring(2));
                } else if (line.startsWith("t=") || line.startsWith("d=")) {
                    String[] p = line.substring(2).split(",");
                    if (p.length == 3) (line.startsWith("t=") ? s.added : s.deleted).put(p[0] + "," + p[1], Long.parseLong(p[2]));
                }
            } catch (NumberFormatException e) {
                // a damaged line: skipped
            }
        }
        if (!far || !after(s.farChunk, s.farOff, s.chunk, s.off)) s.toCurrent();
        return s;
    }

    private static boolean after(int c1, int o1, int c2, int o2) {
        return c1 > c2 || (c1 == c2 && o1 > o2);
    }

    private void toCurrent() {
        farChunk = chunk;
        farOff = off;
        farPct = pct;
    }

    /** 阅读器打开期间同步可能改过文件: 写之前取回最远位置和书签, 当前位置和版式仍以内存为准. */
    private void merge() {
        if (!file.isFile()) return;
        ReadState d = read(file);
        if (d.farReset > farReset || (d.farReset == farReset && after(d.farChunk, d.farOff, farChunk, farOff))) {
            farChunk = d.farChunk;
            farOff = d.farOff;
            farPct = d.farPct;
            farReset = d.farReset;
        }
        marks.clear();
        marks.addAll(d.marks);
        added.clear();
        added.putAll(d.added);
        deleted.clear();
        deleted.putAll(d.deleted);
    }

    void save() {
        merge();
        if (!after(farChunk, farOff, chunk, off)) toCurrent();
        write();
    }

    /** 最远位置 = 当前位置, 记下时间以便同步到其它设备. */
    void resetFar() {
        merge();
        toCurrent();
        farReset = System.currentTimeMillis();
        write();
    }

    void addMark(Mark m) {
        merge();
        String key = m.chunk + "," + m.off;
        Long del = deleted.get(key);
        added.put(key, Math.max(System.currentTimeMillis(), del == null ? 0 : del + 1));
        marks.add(m);
        write();
    }

    void removeMark(Mark m) {
        merge();
        String key = m.chunk + "," + m.off;
        Long add = added.get(key);
        deleted.put(key, Math.max(System.currentTimeMillis(), add == null ? 0 : add + 1));
        for (int i = marks.size() - 1; i >= 0; i--) if (marks.get(i).chunk == m.chunk && marks.get(i).off == m.off) marks.remove(i);
        write();
    }

    private void write() {
        try {
            DIR.mkdirs();
            File tmp = new File(file.getPath() + ".app");
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            try {
                w.write("c=" + chunk + "\n");
                w.write("o=" + off + "\n");
                if (pct >= 0) w.write("p=" + String.format(java.util.Locale.US, "%.2f", pct) + "\n");
                if (reflow >= 0) w.write("r=" + reflow + "\n");
                if (zoom >= 0) w.write("z=" + zoom + "\n");
                if (style != null) w.write("s=" + style + "\n");
                StringBuilder g = new StringBuilder();
                int any = 0;
                for (int v : crop) {
                    any |= v;
                    g.append(g.length() == 0 ? "" : ",").append(v);
                }
                if (any != 0) w.write("g=" + g + "\n");
                if (after(farChunk, farOff, chunk, off)) {
                    w.write("f=" + farChunk + "," + farOff + "," + (farPct < 0 ? "" : String.format(java.util.Locale.US, "%.2f", farPct)) + "\n");
                }
                if (farReset > 0) w.write("k=" + farReset + "\n");
                if (link != 0) w.write("e=" + link + "\n");
                for (TocAdd t : tocAdded) w.write("n=" + t.chunk + "," + t.off + "," + t.name.replace('\n', ' ').replace('\r', ' ') + "\n");
                for (Map.Entry<Integer, String> e : tocNames.entrySet()) w.write("x=" + e.getKey() + "," + e.getValue().replace('\n', ' ').replace('\r', ' ') + "\n");
                for (Integer i : tocGone) w.write("y=" + i + "\n");
                for (Mark m : marks) w.write("m=" + m.chunk + "," + m.off + "," + m.text.replace('\n', ' ').replace('\r', ' ') + "\n");
                for (Map.Entry<String, Long> e : added.entrySet()) w.write("t=" + e.getKey() + "," + e.getValue() + "\n");
                for (Map.Entry<String, Long> e : deleted.entrySet()) w.write("d=" + e.getKey() + "," + e.getValue() + "\n");
            } finally {
                w.close();
            }
            tmp.renameTo(file);
        } catch (IOException e) {
            // the place is only a convenience
        }
    }
}