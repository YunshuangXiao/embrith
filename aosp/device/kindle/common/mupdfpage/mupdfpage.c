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

/* Footnotes of a page that has a text layer: lines in a smaller type than the body, in the lower half, with no body text under them
 * in the same column, from the first line that opens with a note mark. A group taller than a third of the page is left alone. */
#define MAX_LINES 1500

typedef struct {
    fz_rect r;
    float size;
    int first, n;    /* first visible character, number of visible characters */
    int small;
} Line;

static int is_mark(int c)
{
    return (c >= '0' && c <= '9') || c == '*' || c == '[' || c == 0xa7 || c == 0xb6 || c == 0xb9 || c == 0xb2 || c == 0xb3
        || c == 0x2020 || c == 0x2021 || (c >= 0x2070 && c <= 0x2079) || (c >= 0x2460 && c <= 0x2473);
}

static int overlaps(fz_rect a, fz_rect b)
{
    return a.x0 < b.x1 && b.x0 < a.x1;
}

/* out: x0, y0, x1, y1 of each area in points from the corner of the page; returns how many, max at most */
static int find_footnotes(Line *l, int n, fz_rect page, float *out, int max)
{
    int chars[200] = { 0 };    /* characters per type size, in half points */
    int i, j, found = 0, best = 0;
    float body, h = page.y1 - page.y0, top = page.y1;
    for (i = 0; i < n; i++) {
        int s = (int) (l[i].size * 2 + 0.5f);
        if (s > 0 && s < 200) chars[s] += l[i].n;
    }
    for (i = 1; i < 200; i++) if (chars[i] > chars[best]) best = i;
    body = best / 2.0f;
    for (i = 0; i < n; i++) l[i].small = l[i].size <= body * 0.92f && l[i].r.y0 > page.y0 + h / 2;
    for (i = 0; i < n; i++) {
        if (!l[i].small) continue;
        for (j = 0; j < n; j++) {
            /* a page number (a few characters) does not count as body text */
            if (!l[j].small && l[j].n > 5 && l[j].size > body * 0.92f && l[j].r.y0 > l[i].r.y0 && overlaps(l[i].r, l[j].r)) {
                l[i].small = 0;
                break;
            }
        }
    }
    for (i = 0; i < n && found < max; i++) {
        float upper, bottom;
        if (!l[i].small) continue;
        /* from the first marked line of the column downwards */
        for (j = 0; j < n; j++) {
            if (l[j].small && is_mark(l[j].first) && l[j].r.y0 <= l[i].r.y0 + 1 && overlaps(l[i].r, l[j].r)) break;
        }
        if (j == n) continue;
        top = l[j].r.y0;
        bottom = l[i].r.y1;
        if (bottom - top > h / 3) continue;
        /* a marked line also takes the space above it, where the separator rule is, but no other text */
        upper = l[i].r.y0 - 1;
        if (is_mark(l[i].first)) {
            upper = l[i].r.y0 - body;
            for (j = 0; j < n; j++) {
                if (j != i && l[j].r.y0 < l[i].r.y0 && l[j].r.y1 > upper && overlaps(l[i].r, l[j].r)) upper = l[j].r.y1;
            }
        }
        out[found * 4] = l[i].r.x0 - page.x0 - 1;
        out[found * 4 + 1] = upper - page.y0;
        out[found * 4 + 2] = l[i].r.x1 - page.x0 + 1;
        out[found * 4 + 3] = bottom - page.y0 + 1;
        found++;
    }
    return found;
}

#define MAX_AREAS 128

JNIEXPORT jint JNICALL Java_com_embrith_library_MuPdf_footnotes(JNIEnv *env, jclass cls, jlong h, jint i, jfloatArray out)
{
    Doc *d = (Doc *) (intptr_t) h;
    fz_page *page = NULL;
    fz_stext_page *text = NULL;
    Line *lines = malloc(MAX_LINES * sizeof(Line));
    float areas[MAX_AREAS * 4];
    int max = (*env)->GetArrayLength(env, out) / 4, found = 0;
    if (!lines) return 0;
    if (max > MAX_AREAS) max = MAX_AREAS;
    fz_var(page);
    fz_var(text);
    fz_var(found);
    fz_try(d->ctx) {
        fz_stext_block *b;
        fz_stext_line *line;
        fz_stext_char *c;
        fz_rect r;
        int n = 0;
        page = fz_load_page(d->ctx, d->doc, i);
        r = fz_bound_page(d->ctx, page);
        text = fz_new_stext_page_from_page(d->ctx, page, NULL);
        for (b = text->first_block; b; b = b->next) {
            if (b->type != FZ_STEXT_BLOCK_TEXT) continue;
            for (line = b->u.t.first_line; line && n < MAX_LINES; line = line->next) {
                Line *l = &lines[n];
                float sum = 0;
                l->r = line->bbox;
                l->first = 0;
                l->n = 0;
                for (c = line->first_char; c; c = c->next) {
                    if (c->c == ' ' || c->c == 0xa0 || c->c == 0x3000) continue;
                    if (!l->n) l->first = c->c;
                    sum += c->size;
                    l->n++;
                }
                if (!l->n) continue;
                l->size = sum / l->n;
                n++;
            }
        }
        found = find_footnotes(lines, n, r, areas, max);
    }
    fz_always(d->ctx) {
        fz_drop_stext_page(d->ctx, text);
        fz_drop_page(d->ctx, page);
    }
    fz_catch(d->ctx) LOG("text %d: %s", i, fz_caught_message(d->ctx));
    free(lines);
    if (found) (*env)->SetFloatArrayRegion(env, out, 0, found * 4, areas);
    return found;
}

/* The bookmarks of the pdf as utf-8 lines "page TAB level TAB title", in reading order. Entries that lead outside are left out. */
#define MAX_ENTRIES 3000
#define MAX_DEPTH 6

static void walk(fz_context *ctx, fz_document *doc, fz_outline *o, int level, fz_buffer *buf, int *left)
{
    for (; o && *left > 0; o = o->next) {
        int page = fz_page_number_from_location(ctx, doc, o->page);
        const char *s;
        if (page < 0 && o->uri) page = fz_page_number_from_location(ctx, doc, fz_resolve_link(ctx, doc, o->uri, NULL, NULL));
        if (page >= 0 && o->title) {
            fz_append_printf(ctx, buf, "%d\t%d\t", page, level);
            for (s = o->title; *s; s++) fz_append_byte(ctx, buf, (unsigned char) *s < 32 ? ' ' : *s);
            fz_append_byte(ctx, buf, '\n');
            (*left)--;
        }
        if (level < MAX_DEPTH) walk(ctx, doc, o->down, level + 1, buf, left);
    }
}

JNIEXPORT jbyteArray JNICALL Java_com_embrith_library_MuPdf_outline(JNIEnv *env, jclass cls, jlong h)
{
    Doc *d = (Doc *) (intptr_t) h;
    fz_outline *root = NULL;
    fz_buffer *buf = NULL;
    jbyteArray out = NULL;
    int left = MAX_ENTRIES;
    fz_var(root);
    fz_var(buf);
    fz_var(out);
    fz_try(d->ctx) {
        unsigned char *data;
        size_t n;
        buf = fz_new_buffer(d->ctx, 1024);
        root = fz_load_outline(d->ctx, d->doc);
        walk(d->ctx, d->doc, root, 0, buf, &left);
        n = fz_buffer_storage(d->ctx, buf, &data);
        out = (*env)->NewByteArray(env, n);
        if (out) (*env)->SetByteArrayRegion(env, out, 0, n, (const jbyte *) data);
    }
    fz_always(d->ctx) {
        fz_drop_outline(d->ctx, root);
        fz_drop_buffer(d->ctx, buf);
    }
    fz_catch(d->ctx) LOG("outline: %s", fz_caught_message(d->ctx));
    return out;
}

JNIEXPORT void JNICALL Java_com_embrith_library_MuPdf_close(JNIEnv *env, jclass cls, jlong h)
{
    Doc *d = (Doc *) (intptr_t) h;
    fz_drop_document(d->ctx, d->doc);
    fz_drop_context(d->ctx);
    free(d);
}
