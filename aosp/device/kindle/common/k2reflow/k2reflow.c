/* SPDX-License-Identifier: AGPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * k2reflow: JNI wrapper around k2pdfopt for the reader (com.embrith.library.K2Reflow).
 * Referenced project: KOReader, AGPL-3.0. Files consulted: base/ffi/koptcontext.lua, frontend/document/koptinterface.lua */
#include <jni.h>
#include <string.h>
#include "context.h"
#include "koptreflow.h"

JNIEXPORT jbyteArray JNICALL Java_com_embrith_library_K2Reflow_reflow(JNIEnv *env, jclass cls, jbyteArray gray, jint w, jint h,
        jint dev_width, jint dev_height, jint dpi, jintArray size)
{
    KOPTContext kc;
    jbyteArray out = NULL;
    jint wh[2];
    int i;

    if (w <= 0 || h <= 0 || (*env)->GetArrayLength(env, gray) < (jlong) w * h) return NULL;
    memset(&kc, 0, sizeof(kc));
    kc.trim = 1;
    kc.wrap = 1;
    kc.white_threshold = -1;
    kc.indent = 1;
    kc.columns = 2;
    kc.dev_dpi = dpi;
    kc.dev_width = kc.page_width = dev_width;
    kc.dev_height = kc.page_height = dev_height;
    kc.justification = -1;
    kc.margin = 0.06;
    kc.quality = 1;
    kc.contrast = 1;
    kc.defect_size = 1;
    kc.line_spacing = 1.2;
    kc.word_spacing = 0.05;
    kc.cjkchar = 1;

    bmp_init(&kc.src);
    bmp_init(&kc.dst);
    wrectmaps_init(&kc.rectmaps);
    kc.src.width = w;
    kc.src.height = h;
    kc.src.bpp = 8;
    for (i = 0; i < 256; i++) kc.src.red[i] = kc.src.green[i] = kc.src.blue[i] = i;
    if (!bmp_alloc(&kc.src)) goto end;
    for (i = 0; i < h; i++)
        (*env)->GetByteArrayRegion(env, gray, i * w, w, (jbyte *) bmp_rowptr_from_top(&kc.src, i));

    k2pdfopt_reflow_bmp(&kc);

    if (kc.dst.bpp != 8 || kc.dst.width <= 0 || kc.dst.height <= 0) goto end;
    out = (*env)->NewByteArray(env, kc.dst.width * kc.dst.height);
    if (out == NULL) goto end;
    for (i = 0; i < kc.dst.height; i++)
        (*env)->SetByteArrayRegion(env, out, i * kc.dst.width, kc.dst.width, (const jbyte *) bmp_rowptr_from_top(&kc.dst, i));
    wh[0] = kc.dst.width;
    wh[1] = kc.dst.height;
    (*env)->SetIntArrayRegion(env, size, 0, 2, wh);
end:
    wrectmaps_free(&kc.rectmaps);
    bmp_free(&kc.src);
    bmp_free(&kc.dst);
    return out;
}
