/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * mupdfpage: JNI entry of libmupdfpage (class com.embrith.library.MuPdf). Opens a pdf with MuPDF and draws a part of a page
 * into an ARGB_8888 bitmap. MuPDF is AGPL-3.0. Referenced project: KOReader, AGPL-3.0. File consulted:
 * base/thirdparty/mupdf/CMakeLists.txt (version and build options).
 * The Java methods are static synchronized: no MuPDF locks are needed. */
#include <jni.h>
#include <stdlib.h>
#include <unistd.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <mupdf/fitz.h>

#define LOG(...) __android_log_print(ANDROID_LOG_WARN, "mupdfpage", __VA_ARGS__)
#define STORE (32 << 20)    /* cache of decoded images and glyphs */
#define CJK_FONT "/system/fonts/NotoSansCJK-Regular.ttc"

typedef struct {
    fz_context *ctx;
    fz_document *doc;
} Doc;

/* Pdf files that do not embed their CJK fonts: use the system font. The faces of the collection are ja, ko, zh-cn, zh-tw. */
static fz_font *load_cjk(fz_context *ctx, const char *name, int ordering, int serif)
{
    int index = ordering == FZ_ADOBE_CNS ? 3 : ordering == FZ_ADOBE_GB ? 2 : ordering == FZ_ADOBE_KOREA ? 1 : 0;
    fz_font *font = NULL;
    fz_var(font);
    if (access(CJK_FONT, R_OK) != 0) return NULL;
    fz_try(ctx) font = fz_new_font_from_file(ctx, NULL, CJK_FONT, index, 0);
    fz_catch(ctx) fz_report_error(ctx);
    return font;
}

static void fail(JNIEnv *env, const char *cls, const char *msg)
{
    (*env)->ThrowNew(env, (*env)->FindClass(env, cls), msg);
}

JNIEXPORT jlong JNICALL Java_com_embrith_library_MuPdf_open(JNIEnv *env, jclass cls, jstring jpath)
{
    Doc *d = calloc(1, sizeof(Doc));
    const char *path;
    int locked = 0;
    if (!d || !(d->ctx = fz_new_context(NULL, NULL, STORE))) {
        free(d);
        fail(env, "java/io/IOException", "out of memory");
        return 0;
    }
    path = (*env)->GetStringUTFChars(env, jpath, NULL);
    fz_var(locked);
    fz_try(d->ctx) {
        fz_register_document_handlers(d->ctx);
        fz_install_load_system_font_funcs(d->ctx, NULL, load_cjk, NULL);
        d->doc = fz_open_document(d->ctx, path);
        locked = fz_needs_password(d->ctx, d->doc) && !fz_authenticate_password(d->ctx, d->doc, "");
    }
    fz_catch(d->ctx) {
        LOG("open: %s", fz_caught_message(d->ctx));
        d->doc = NULL;
    }
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if (d->doc && !locked) return (jlong) (intptr_t) d;
    if (d->doc) fz_drop_document(d->ctx, d->doc);
    fz_drop_context(d->ctx);
    free(d);
    fail(env, locked ? "java/lang/SecurityException" : "java/io/IOException", "cannot open the pdf");
    return 0;
}

JNIEXPORT jint JNICALL Java_com_embrith_library_MuPdf_count(JNIEnv *env, jclass cls, jlong h)
{
    Doc *d = (Doc *) (intptr_t) h;
    int n = 0;
    fz_var(n);
    fz_try(d->ctx) n = fz_count_pages(d->ctx, d->doc);
    fz_catch(d->ctx) LOG("count: %s", fz_caught_message(d->ctx));
    return n;
}

/* out: width and height of the page in points */
JNIEXPORT jboolean JNICALL Java_com_embrith_library_MuPdf_size(JNIEnv *env, jclass cls, jlong h, jint i, jfloatArray out)
{
    Doc *d = (Doc *) (intptr_t) h;
    fz_page *page = NULL;
    jfloat v[2] = { 0, 0 };
    int ok = 0;
    fz_var(page);
    fz_var(ok);
    fz_try(d->ctx) {
        fz_rect r;
        page = fz_load_page(d->ctx, d->doc, i);
        r = fz_bound_page(d->ctx, page);
        v[0] = r.x1 - r.x0;
        v[1] = r.y1 - r.y0;
        ok = 1;
    }
    fz_always(d->ctx) fz_drop_page(d->ctx, page);
    fz_catch(d->ctx) LOG("page %d: %s", i, fz_caught_message(d->ctx));
    if (ok) (*env)->SetFloatArrayRegion(env, out, 0, 2, v);
    return ok;
}

/* The point (left, top) of the page lands on the corner of the bitmap; k is pixels per point. The background is white. */
JNIEXPORT jboolean JNICALL Java_com_embrith_library_MuPdf_render(JNIEnv *env, jclass cls, jlong h, jint i, jobject bitmap,
        jfloat k, jfloat left, jfloat top)
{
    Doc *d = (Doc *) (intptr_t) h;
    AndroidBitmapInfo info;
    void *pixels;
    fz_page *page = NULL;
    fz_pixmap *pix = NULL;
    fz_device *dev = NULL;
    int ok = 0;
    if (AndroidBitmap_getInfo(env, bitmap, &info) < 0 || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return 0;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0) return 0;
    fz_var(page);
    fz_var(pix);
    fz_var(dev);
    fz_var(ok);
    fz_try(d->ctx) {
        fz_rect r;
        fz_matrix m;
        page = fz_load_page(d->ctx, d->doc, i);
        r = fz_bound_page(d->ctx, page);
        m = fz_concat(fz_translate(-r.x0 - left, -r.y0 - top), fz_scale(k, k));
        pix = fz_new_pixmap_with_data(d->ctx, fz_device_rgb(d->ctx), info.width, info.height, NULL, 1, info.stride, pixels);
        fz_clear_pixmap_with_value(d->ctx, pix, 255);
        dev = fz_new_draw_device(d->ctx, fz_identity, pix);
        fz_run_page(d->ctx, page, dev, m, NULL);
        fz_close_device(d->ctx, dev);
        ok = 1;
    }
    fz_always(d->ctx) {
        fz_drop_device(d->ctx, dev);
        fz_drop_pixmap(d->ctx, pix);
        fz_drop_page(d->ctx, page);
    }
    fz_catch(d->ctx) LOG("render %d: %s", i, fz_caught_message(d->ctx));
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok;
}

JNIEXPORT void JNICALL Java_com_embrith_library_MuPdf_close(JNIEnv *env, jclass cls, jlong h)
{
    Doc *d = (Doc *) (intptr_t) h;
    fz_drop_document(d->ctx, d->doc);
    fz_drop_context(d->ctx);
    free(d);
}
