/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * MuPdf: A pdf document opened with MuPDF (JNI entry of libmupdfpage). */
package com.embrith.library;

import android.graphics.Bitmap;

import java.io.IOException;

/** 一个打开的 PDF. 长度单位是 PDF 点. 本地方法都是 static synchronized: 不同文档之间也不并行. */
final class MuPdf {
    static {
        System.loadLibrary("mupdfpage");
    }

    private long handle;

    /** 需要密码时抛 SecurityException. */
    MuPdf(String path) throws IOException {
        handle = open(path);
    }

    int count() { return handle == 0 ? 0 : count(handle); }

    /** 第 i 页的宽和高. */
    float[] size(int i) throws IOException {
        float[] out = new float[2];
        if (handle == 0 || !size(handle, i, out)) throw new IOException("cannot read page " + (i + 1));
        return out;
    }

    /** 把第 i 页从 (left, top) 开始的部分按每点 k 像素画到 ARGB_8888 位图上, 白底. */
    void render(int i, Bitmap b, float k, float left, float top) throws IOException {
        if (handle == 0 || !render(handle, i, b, k, left, top)) throw new IOException("cannot draw page " + (i + 1));
    }

    void close() {
        if (handle != 0) close(handle);
        handle = 0;
    }

    private static native synchronized long open(String path) throws IOException;

    private static native synchronized int count(long h);

    private static native synchronized boolean size(long h, int i, float[] out);

    private static native synchronized boolean render(long h, int i, Bitmap b, float k, float left, float top);

    private static native synchronized void close(long h);
}
