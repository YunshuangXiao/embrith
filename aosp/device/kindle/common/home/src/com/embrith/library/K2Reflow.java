/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * K2Reflow: JNI entry of libk2reflow (k2pdfopt). */
package com.embrith.library;

/** k2pdfopt 重排: 输入一页 8 位灰度图, 返回屏幕宽度的长图, size 返回它的宽高. 不是线程安全的. */
final class K2Reflow {
    static {
        System.loadLibrary("k2reflow");
    }

    private K2Reflow() { }

    static native byte[] reflow(byte[] gray, int w, int h, int devWidth, int devHeight, int dpi, int[] size);
}
