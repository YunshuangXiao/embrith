/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ksync_data.h - the data sync of ksync (included by ksync.c): reading places, bookmarks, reading time, recent books and
 * hand-made book properties under /sdcard/Embrith/library. Original code.
 *
 * Only books that both devices have (same path below /sdcard, inside a chosen folder of the library) take part. The same size
 * means the same version; for another version the reading place and the bookmarks stay as they are.
 *
 * The two sides exchange one text bundle each; both merge with the same rules, so the order does not matter:
 *   B TAB path TAB size                 one book (path below /sdcard), followed by its records
 *   S TAB mtime                         the state file exists; its lines follow as "L TAB line"
 *   U TAB ms TAB title TAB author TAB series TAB index TAB tags      hand-made properties (index "x": reset)
 *   R TAB ms                            opened last
 *   T TAB day TAB ms                    one stay in the reading time log
 * Lines of a state file used here: c= o= p= (current place), f=chunk,off,pct (furthest, only when after the current place),
 * k=ms (furthest was reset), m=chunk,off,text (bookmark), t=chunk,off,ms (added), d=chunk,off,ms (deleted). All other lines
 * stay local.
 */
#include <dirent.h>
#include <strings.h>
#include <sys/file.h>
#include <utime.h>

#define APP_ROOT "/sdcard/"
#define BUNDLE_MAX (8u << 20)
#define SKEW_MAX 300
#define RECENT_MAX 50

static const char *ROOT_;   /* /sdcard of Android as seen from the Kindle side */
static int dial(const char *ip);   /* ksync.c */

/* ---- growable buffers and line lists ---- */

typedef struct { char *p; size_t n, cap; } buf_t;
typedef struct { char **v; size_t n, cap; } list_t;

static void *xrealloc(void *p, size_t n) {
  void *q = realloc(p, n ? n : 1);
  if (!q) { fprintf(stderr, "ksync: out of memory\n"); exit(1); }
  return q;
}

static char *xdup(const char *s) {
  size_t n = strlen(s) + 1;
  return memcpy(xrealloc(NULL, n), s, n);
}

static void buf_add(buf_t *b, const char *s, size_t n) {
  if (b->n + n + 1 > b->cap) {
    b->cap = (b->n + n + 1) * 2;
    b->p = xrealloc(b->p, b->cap);
  }
  memcpy(b->p + b->n, s, n);
  b->n += n;
  b->p[b->n] = 0;
}

static void buf_str(buf_t *b, const char *s) { buf_add(b, s, strlen(s)); }

static void list_add(list_t *l, char *s) {
  if (l->n == l->cap) {
    l->cap = l->cap ? l->cap * 2 : 64;
    l->v = xrealloc(l->v, l->cap * sizeof *l->v);
  }
  l->v[l->n++] = s;
}

static void list_free(list_t *l) {
  size_t i;
  for (i = 0; i < l->n; i++) free(l->v[i]);
  free(l->v);
  memset(l, 0, sizeof *l);
}

static void read_all(const char *p, list_t *out) {
  FILE *f = fopen(p, "r");
  char *line = NULL;
  size_t cap = 0;
  ssize_t n;
  if (!f) return;
  while ((n = getline(&line, &cap, f)) > 0) {
    while (n > 0 && (line[n - 1] == '\n' || line[n - 1] == '\r')) line[--n] = 0;
    if (n) list_add(out, xdup(line));
  }
  free(line);
  fclose(f);
}

/* ---- files of the library ---- */

static void lib_path(char *out, size_t sz, const char *name) { snprintf(out, sz, "%s/Embrith/library%s%s", ROOT_, name[0] ? "/" : "", name); }

/* a new file or folder belongs to the same user as the storage itself, so that Android can write it */
static void own(const char *p, int mode) {
  struct stat st;
  if (stat(ROOT_, &st) == 0 && chown(p, st.st_uid, st.st_gid) != 0) fprintf(stderr, "ksync: chown failed\n");
  chmod(p, (mode_t)mode);
}

static void make_dirs(void) {
  static const char *d[] = { "Embrith", "Embrith/library", "Embrith/library/state" };
  char p[1200];
  int i;
  for (i = 0; i < 3; i++) {
    snprintf(p, sizeof p, "%s/%s", ROOT_, d[i]);
    if (mkdir(p, 0775) == 0) own(p, 0775);
  }
}

/* written through a temporary name; mtime 0 = now */
static int put_file(const char *p, const buf_t *b, time_t mtime) {
  char t[1300];
  FILE *f;
  int ok;
  snprintf(t, sizeof t, "%s.sync", p);
  f = fopen(t, "w");
  if (!f) return -1;
  ok = !b->n || fwrite(b->p, 1, b->n, f) == b->n;
  ok = fflush(f) == 0 && fsync(fileno(f)) == 0 && ok;
  fclose(f);
  own(t, 0664);
  if (mtime) {
    struct utimbuf u = { mtime, mtime };
    utime(t, &u);
  }
  if (ok && rename(t, p) == 0) return 0;
  unlink(t);
  return -1;
}

/* ---- the books of this device ---- */

typedef struct { char *rel; long long size; } book_t;
static book_t *books;
static size_t nbooks, books_cap;

static int is_book(const char *name) {
  static const char *ext[] = { "txt", "epub", "mobi", "azw3", "azw", "kfx", "cbz", "cbt", "cbr", "cb7", "pdf" };
  const char *e = strrchr(name, '.');
  size_t i;
  if (!e) return 0;
  for (i = 0; i < sizeof ext / sizeof ext[0]; i++) if (!strcasecmp(e + 1, ext[i])) return 1;
  return 0;
}

static void walk(const char *rel, int depth) {
  char p[1200], child[1024];
  struct dirent *e;
  struct stat st;
  DIR *d;
  if (depth > 12) return;
  snprintf(p, sizeof p, "%s/%s", ROOT_, rel);
  d = opendir(p);
  if (!d) return;
  while ((e = readdir(d))) {
    size_t l = strlen(e->d_name);
    if (e->d_name[0] == '.' || strpbrk(e->d_name, "\t\r\n") || (l > 4 && !strcasecmp(e->d_name + l - 4, ".sdr"))) continue;
    if (snprintf(child, sizeof child, "%s%s%s", rel, rel[0] ? "/" : "", e->d_name) >= (int)sizeof child) continue;
    snprintf(p, sizeof p, "%s/%s", ROOT_, child);
    if (stat(p, &st) != 0) continue;
    if (S_ISDIR(st.st_mode)) walk(child, depth + 1);
    else if (S_ISREG(st.st_mode) && is_book(e->d_name)) {
      if (nbooks == books_cap) {
        books_cap = books_cap ? books_cap * 2 : 256;
        books = xrealloc(books, books_cap * sizeof *books);
      }
      books[nbooks].rel = xdup(child);
      books[nbooks++].size = (long long)st.st_size;
    }
  }
  closedir(d);
}

static int book_cmp(const void *a, const void *b) { return strcmp(((const book_t *)a)->rel, ((const book_t *)b)->rel); }

static void scan_books(void) {
  list_t folders = { 0 };
  char p[1200];
  size_t i, n = 0;
  for (i = 0; i < nbooks; i++) free(books[i].rel);
  nbooks = 0;
  lib_path(p, sizeof p, "folders.txt");
  read_all(p, &folders);
  for (i = 0; i < folders.n; i++) {
    if (!strcmp(folders.v[i], "#locked") || strstr(folders.v[i], "..")) continue;
    walk(folders.v[i], 0);
  }
  list_free(&folders);
  if (!nbooks) return;
  qsort(books, nbooks, sizeof *books, book_cmp);
  for (i = 1; i < nbooks; i++) {   /* chosen folders may lie inside each other */
    if (strcmp(books[i].rel, books[n].rel)) books[++n] = books[i];
    else free(books[i].rel);
  }
  nbooks = n + 1;
}

static long find_book(const char *rel) {
  book_t k, *f;
  k.rel = (char *)rel;
  f = nbooks ? bsearch(&k, books, nbooks, sizeof *books, book_cmp) : NULL;
  return f ? (long)(f - books) : -1;
}

/* index of the book an app path ("/sdcard/...") names, or -1 */
static long find_app_path(const char *p) {
  return strncmp(p, APP_ROOT, sizeof APP_ROOT - 1) ? -1 : find_book(p + sizeof APP_ROOT - 1);
}

/* Java's String.hashCode of "/sdcard/<rel>" (over UTF-16 units): the name of the state file */
static uint32_t java_hash(const char *rel) {
  uint32_t h = 0;
  const char *part[2] = { APP_ROOT, rel };
  int k;
  for (k = 0; k < 2; k++) {
    const unsigned char *s = (const unsigned char *)part[k];
    while (*s) {
      uint32_t c = *s++;
      int more = c >= 0xf0 ? 3 : c >= 0xe0 ? 2 : c >= 0xc0 ? 1 : 0;
      if (more) c &= 0x3f >> more;
      while (more-- && (*s & 0xc0) == 0x80) c = c << 6 | (*s++ & 0x3f);
      if (c >= 0x10000) {
        c -= 0x10000;
        h = h * 31 + (0xd800 + (c >> 10));
        c = 0xdc00 + (c & 0x3ff);
      }
      h = h * 31 + c;
    }
  }
  return h;
}

static void state_path(char *out, size_t sz, const char *rel) {
  char name[32];
  snprintf(name, sizeof name, "state/%x.txt", (unsigned)java_hash(rel));
  lib_path(out, sz, name);
}

/* ---- state files ---- */

typedef struct { long c, o; } pos_t;
typedef struct { pos_t at; long long add, del; char *text; } mark_t;
typedef struct {
  int have;
  time_t mtime;
  pos_t cur, far;
  char pct[16], farpct[16];
  long long reset;
  mark_t *m;
  size_t nm, cap;
  list_t other;
} state_t;

static int pos_cmp(pos_t a, pos_t b) { return a.c != b.c ? (a.c < b.c ? -1 : 1) : a.o != b.o ? (a.o < b.o ? -1 : 1) : 0; }

static mark_t *mark_at(state_t *s, pos_t at) {
  size_t i;
  mark_t *m;
  for (i = 0; i < s->nm; i++) if (!pos_cmp(s->m[i].at, at)) return &s->m[i];
  if (s->nm == s->cap) {
    s->cap = s->cap ? s->cap * 2 : 16;
    s->m = xrealloc(s->m, s->cap * sizeof *s->m);
  }
  m = &s->m[s->nm++];
  memset(m, 0, sizeof *m);
  m->at = at;
  return m;
}

static void state_free(state_t *s) {
  size_t i;
  for (i = 0; i < s->nm; i++) free(s->m[i].text);
  free(s->m);
  list_free(&s->other);
}

static void state_parse(state_t *s, const list_t *lines) {
  size_t i;
  int hasf = 0;
  for (i = 0; i < lines->n; i++) {
    const char *l = lines->v[i];
    pos_t at;
    long long v;
    int n = 0;
    if (!strncmp(l, "c=", 2)) s->cur.c = strtol(l + 2, NULL, 10);
    else if (!strncmp(l, "o=", 2)) s->cur.o = strtol(l + 2, NULL, 10);
    else if (!strncmp(l, "p=", 2)) snprintf(s->pct, sizeof s->pct, "%s", l + 2);
    else if (!strncmp(l, "k=", 2)) s->reset = strtoll(l + 2, NULL, 10);
    else if (sscanf(l, "f=%ld,%ld,%15s", &s->far.c, &s->far.o, s->farpct) >= 2) hasf = 1;
    else if (sscanf(l, "m=%ld,%ld,%n", &at.c, &at.o, &n) == 2 && n) {
      mark_t *m = mark_at(s, at);
      free(m->text);
      m->text = xdup(l + n);
    } else if (sscanf(l, "t=%ld,%ld,%lld", &at.c, &at.o, &v) == 3) mark_at(s, at)->add = v;
    else if (sscanf(l, "d=%ld,%ld,%lld", &at.c, &at.o, &v) == 3) mark_at(s, at)->del = v;
    else list_add(&s->other, xdup(l));
  }
  if (!hasf || pos_cmp(s->far, s->cur) < 0) {
    s->far = s->cur;
    memcpy(s->farpct, s->pct, sizeof s->farpct);
  }
}

static void state_load(state_t *s, const char *rel) {
  char p[1200];
  struct stat st;
  list_t lines = { 0 };
  memset(s, 0, sizeof *s);
  state_path(p, sizeof p, rel);
  if (stat(p, &st) != 0) return;
  s->have = 1;
  s->mtime = st.st_mtime;
  read_all(p, &lines);
  state_parse(s, &lines);
  list_free(&lines);
}

static void state_text(const state_t *s, buf_t *b) {
  char l[160];
  size_t i;
  snprintf(l, sizeof l, "c=%ld\no=%ld\n", s->cur.c, s->cur.o);
  buf_str(b, l);
  if (s->pct[0]) { snprintf(l, sizeof l, "p=%s\n", s->pct); buf_str(b, l); }
  for (i = 0; i < s->other.n; i++) { buf_str(b, s->other.v[i]); buf_str(b, "\n"); }
  if (pos_cmp(s->far, s->cur) > 0) {
    snprintf(l, sizeof l, "f=%ld,%ld,%s\n", s->far.c, s->far.o, s->farpct);
    buf_str(b, l);
  }
  if (s->reset) { snprintf(l, sizeof l, "k=%lld\n", s->reset); buf_str(b, l); }
  for (i = 0; i < s->nm; i++) {
    const mark_t *m = &s->m[i];
    if (m->text && (!m->del || m->add > m->del)) {
      snprintf(l, sizeof l, "m=%ld,%ld,", m->at.c, m->at.o);
      buf_str(b, l); buf_str(b, m->text); buf_str(b, "\n");
    }
    if (m->add) { snprintf(l, sizeof l, "t=%ld,%ld,%lld\n", m->at.c, m->at.o, m->add); buf_str(b, l); }
    if (m->del) { snprintf(l, sizeof l, "d=%ld,%ld,%lld\n", m->at.c, m->at.o, m->del); buf_str(b, l); }
  }
}

/* r into l (both of the same version of the book); 1 when the file was written */
static int state_merge(const char *rel, state_t *r) {
  state_t l;
  buf_t was = { 0 }, now = { 0 };
  char p[1200];
  time_t mtime;
  size_t i;
  int wrote = 0;
  state_load(&l, rel);
  if (l.have) state_text(&l, &was);
  mtime = l.mtime;
  if (!l.have) {
    l.cur = r->cur; l.far = r->far; l.reset = r->reset; mtime = r->mtime;
    memcpy(l.pct, r->pct, sizeof l.pct);
    memcpy(l.farpct, r->farpct, sizeof l.farpct);
  } else {
    int newer = r->mtime > l.mtime;
    pos_t lcur = l.cur;
    char lpct[16];
    memcpy(lpct, l.pct, sizeof lpct);
    if (newer) {
      l.cur = r->cur;
      memcpy(l.pct, r->pct, sizeof l.pct);
      mtime = r->mtime;
    }
    if (r->reset == l.reset) {
      if (pos_cmp(r->far, l.far) > 0) { l.far = r->far; memcpy(l.farpct, r->farpct, sizeof l.farpct); }
    } else if (r->reset > l.reset) {   /* reset there: the furthest place here counts only if it was read after that */
      l.far = r->far;
      memcpy(l.farpct, r->farpct, sizeof l.farpct);
      if ((long long)l.mtime * 1000 > r->reset && pos_cmp(lcur, l.far) > 0) { l.far = lcur; memcpy(l.farpct, lpct, sizeof l.farpct); }
      l.reset = r->reset;
    } else if ((long long)r->mtime * 1000 > l.reset && pos_cmp(r->cur, l.far) > 0) {
      l.far = r->cur;
      memcpy(l.farpct, r->pct, sizeof l.farpct);
    }
  }
  if (pos_cmp(l.cur, l.far) > 0) { l.far = l.cur; memcpy(l.farpct, l.pct, sizeof l.farpct); }
  for (i = 0; i < r->nm; i++) {
    mark_t *a = &r->m[i], *m = mark_at(&l, a->at);
    if (a->text && (!m->text || a->add > m->add)) { free(m->text); m->text = xdup(a->text); }
    if (a->add > m->add) m->add = a->add;
    if (a->del > m->del) m->del = a->del;
  }
  state_text(&l, &now);
  if (!l.have || strcmp(was.p, now.p)) {
    state_path(p, sizeof p, rel);
    wrote = put_file(p, &now, mtime) == 0;
  }
  free(was.p);
  free(now.p);
  state_free(&l);
  return wrote;
}

/* ---- the other files ---- */

/* splits line at tabs into at most max fields (the line is changed); returns the count */
static int split(char *line, char **f, int max) {
  int n = 0;
  f[n++] = line;
  while (n < max && (line = strchr(line, '\t'))) {
    *line++ = 0;
    f[n++] = line;
  }
  return n;
}

typedef struct { long long t; char *path; } recent_t;

static int recent_cmp(const void *a, const void *b) {
  long long x = ((const recent_t *)a)->t, y = ((const recent_t *)b)->t;
  return x < y ? -1 : x > y;
}

typedef struct { long book; long long t; } opened_t;

static void merge_recent(const opened_t *r, size_t nr) {
  list_t lines = { 0 };
  recent_t *v;
  size_t n = 0, i, j;
  buf_t out = { 0 };
  char p[1200], full[1100], num[32];
  int changed = 0;
  if (!nr) return;
  lib_path(p, sizeof p, "recent.tsv");
  read_all(p, &lines);
  v = xrealloc(NULL, (lines.n + nr) * sizeof *v);
  for (i = 0; i < lines.n; i++) {
    char *tab = strchr(lines.v[i], '\t');
    if (!tab) continue;
    v[n].t = strtoll(lines.v[i], NULL, 10);
    v[n++].path = xdup(tab + 1);
  }
  for (i = 0; i < nr; i++) {
    snprintf(full, sizeof full, APP_ROOT "%s", books[r[i].book].rel);
    for (j = 0; j < n && strcmp(v[j].path, full); j++) {}
    if (j == n) { v[n].t = 0; v[n++].path = xdup(full); }
    if (r[i].t > v[j].t) { v[j].t = r[i].t; changed = 1; }
  }
  if (changed) {
    qsort(v, n, sizeof *v, recent_cmp);
    for (i = n > RECENT_MAX ? n - RECENT_MAX : 0; i < n; i++) {
      snprintf(num, sizeof num, "%lld\t", v[i].t);
      buf_str(&out, num); buf_str(&out, v[i].path); buf_str(&out, "\n");
    }
    put_file(p, &out, 0);
  }
  for (i = 0; i < n; i++) free(v[i].path);
  free(v);
  free(out.p);
  list_free(&lines);
}

/* r: lines "path TAB title TAB author TAB series TAB index TAB tags TAB ms"; the newer edit wins */
static void merge_meta(list_t *r) {
  list_t lines = { 0 };
  buf_t out = { 0 };
  char p[1200];
  size_t i, j;
  int changed = 0;
  if (!r->n) return;
  lib_path(p, sizeof p, "meta-user.tsv");
  read_all(p, &lines);
  for (i = 0; i < r->n; i++) {
    size_t key = strcspn(r->v[i], "\t") + 1;
    const char *rt = strrchr(r->v[i], '\t');
    for (j = 0; j < lines.n && strncmp(lines.v[j], r->v[i], key); j++) {}
    if (j < lines.n) {
      char *c = xdup(lines.v[j]), *f[7];
      long long lt = split(c, f, 7) == 7 ? strtoll(f[6], NULL, 10) : 0;
      free(c);
      if (strtoll(rt + 1, NULL, 10) <= lt) continue;
      free(lines.v[j]);
      lines.v[j] = xdup(r->v[i]);
    } else list_add(&lines, xdup(r->v[i]));
    changed = 1;
  }
  if (changed) {
    for (j = 0; j < lines.n; j++) { buf_str(&out, lines.v[j]); buf_str(&out, "\n"); }
    if (put_file(p, &out, 0) == 0) {
      lib_path(p, sizeof p, "meta.tsv");   /* only a cache, it holds the old values: built again by the library */
      unlink(p);
    }
  }
  free(out.p);
  list_free(&lines);
}

static int str_cmp(const void *a, const void *b) { return strcmp(*(char *const *)a, *(char *const *)b); }

/* r: lines "day TAB ms TAB path" of the other device; the ones missing here are appended (a line that is there n times counts n times) */
static void merge_log(list_t *r) {
  list_t lines = { 0 };
  buf_t out = { 0 };
  char p[1200];
  size_t i = 0, j = 0;
  int fd;
  if (!r->n) return;
  lib_path(p, sizeof p, "readlog.tsv");
  read_all(p, &lines);
  if (lines.n) qsort(lines.v, lines.n, sizeof *lines.v, str_cmp);
  qsort(r->v, r->n, sizeof *r->v, str_cmp);
  for (i = 0; i < r->n; i++) {
    while (j < lines.n && strcmp(lines.v[j], r->v[i]) < 0) j++;
    if (j < lines.n && !strcmp(lines.v[j], r->v[i])) { j++; continue; }
    buf_str(&out, r->v[i]); buf_str(&out, "\n");
  }
  if (out.n) {
    fd = open(p, O_WRONLY | O_APPEND | O_CREAT, 0664);
    if (fd >= 0) {
      if (write(fd, out.p, out.n) != (ssize_t)out.n) fprintf(stderr, "ksync: the reading time was not written\n");
      close(fd);
      own(p, 0664);
    }
  }
  free(out.p);
  list_free(&lines);
}

/* ---- the bundle ---- */

static void build_bundle(buf_t *out) {
  list_t recent = { 0 }, meta = { 0 }, log = { 0 };
  buf_t *extra;
  char p[1200], l[1200];
  size_t i;
  scan_books();
  buf_add(out, "", 0);
  if (!nbooks) return;
  extra = calloc(nbooks, sizeof *extra);
  if (!extra) exit(1);
  lib_path(p, sizeof p, "meta-user.tsv");
  read_all(p, &meta);
  for (i = 0; i < meta.n; i++) {
    char *f[7];
    long b;
    int n = split(meta.v[i], f, 7);
    if (n < 6 || (b = find_app_path(f[0])) < 0) continue;
    snprintf(l, sizeof l, "U\t%s\t", n == 7 ? f[6] : "0");
    buf_str(&extra[b], l);
    for (n = 1; n < 6; n++) { buf_str(&extra[b], f[n]); buf_str(&extra[b], n < 5 ? "\t" : "\n"); }
  }
  lib_path(p, sizeof p, "recent.tsv");
  read_all(p, &recent);
  for (i = 0; i < recent.n; i++) {
    char *tab = strchr(recent.v[i], '\t');
    long b;
    if (!tab || (b = find_app_path(tab + 1)) < 0) continue;
    snprintf(l, sizeof l, "R\t%lld\n", strtoll(recent.v[i], NULL, 10));
    buf_str(&extra[b], l);
  }
  lib_path(p, sizeof p, "readlog.tsv");
  read_all(p, &log);
  for (i = 0; i < log.n; i++) {
    char *f[3];
    long b;
    if (split(log.v[i], f, 3) != 3 || strlen(f[0]) != 8 || (b = find_app_path(f[2])) < 0) continue;
    snprintf(l, sizeof l, "T\t%s\t%lld\n", f[0], strtoll(f[1], NULL, 10));
    buf_str(&extra[b], l);
  }
  for (i = 0; i < nbooks; i++) {
    state_t s;
    state_load(&s, books[i].rel);
    if (s.have || extra[i].n) {
      snprintf(l, sizeof l, "B\t%s\t%lld\n", books[i].rel, books[i].size);
      buf_str(out, l);
      if (s.have) {
        buf_t t = { 0 };
        char *line, *end;
        snprintf(l, sizeof l, "S\t%lld\n", (long long)s.mtime);
        buf_str(out, l);
        state_text(&s, &t);
        for (line = t.p; (end = strchr(line, '\n')); line = end + 1) {
          buf_str(out, "L\t");
          buf_add(out, line, (size_t)(end - line + 1));
        }
        free(t.p);
      }
      if (extra[i].n) buf_add(out, extra[i].p, extra[i].n);
    }
    state_free(&s);
    free(extra[i].p);
  }
  free(extra);
  list_free(&recent);
  list_free(&meta);
  list_free(&log);
}

/* Merges a bundle of another device into the files here (data is changed); returns the number of books both have. */
static int apply_bundle(char *data) {
  list_t lines = { 0 }, meta = { 0 }, log = { 0 };
  opened_t *op = NULL;
  size_t nop = 0, opcap = 0;
  long b = -1;
  int same = 0, have = 0, shared = 0, written = 0;
  time_t mtime = 0;
  char *line, *next, l[1400];
  scan_books();
  make_dirs();
  for (line = data; ; line = next) {
    next = line && *line ? strchr(line, '\n') : NULL;
    if (next) *next++ = 0;
    if (!line || !*line || line[0] == 'B') {   /* the book before is complete */
      if (b >= 0 && have && same) {
        state_t r;
        memset(&r, 0, sizeof r);
        r.have = 1;
        r.mtime = mtime;
        state_parse(&r, &lines);
        written += state_merge(books[b].rel, &r);
        state_free(&r);
      }
      list_free(&lines);
      have = 0;
      b = -1;
      if (!line || !*line) break;
    }
    if (line[0] == 'B' && line[1] == '\t') {
      char *f[3];
      if (split(line, f, 3) != 3) continue;
      b = find_book(f[1]);
      if (b < 0) continue;
      same = books[b].size == strtoll(f[2], NULL, 10);
      shared++;
    } else if (b < 0 || line[1] != '\t') {
      continue;
    } else if (line[0] == 'S') {
      have = 1;
      mtime = (time_t)strtoll(line + 2, NULL, 10);
    } else if (line[0] == 'L') {
      list_add(&lines, xdup(line + 2));
    } else if (line[0] == 'R') {
      if (nop == opcap) {
        opcap = opcap ? opcap * 2 : 64;
        op = xrealloc(op, opcap * sizeof *op);
      }
      op[nop].book = b;
      op[nop++].t = strtoll(line + 2, NULL, 10);
    } else if (line[0] == 'T') {
      char *f[3];
      if (split(line, f, 3) != 3 || strlen(f[1]) != 8) continue;
      snprintf(l, sizeof l, "%s\t%lld\t" APP_ROOT "%s", f[1], strtoll(f[2], NULL, 10), books[b].rel);
      list_add(&log, xdup(l));
    } else if (line[0] == 'U') {
      char *f[7];
      if (split(line, f, 7) != 7) continue;
      snprintf(l, sizeof l, APP_ROOT "%s\t%s\t%s\t%s\t%s\t%s\t%lld", books[b].rel, f[2], f[3], f[4], f[5], f[6], strtoll(f[1], NULL, 10));
      list_add(&meta, xdup(l));
    }
  }
  merge_recent(op, nop);
  merge_meta(&meta);
  merge_log(&log);
  free(op);
  list_free(&meta);
  list_free(&log);
  fprintf(stderr, "ksync: %d shared book(s), %d reading place(s) updated\n", shared, written);
  return shared;
}

/* ---- transfer ---- */

static int lib_lock(void) {
  char p[512];
  int fd;
  path(p, sizeof p, RUN_, "lock");
  fd = open(p, O_RDWR | O_CREAT, 0600);
  if (fd >= 0) flock(fd, LOCK_EX);
  return fd;
}

static int put_data(int fd, const char *key, const char *label, const uint8_t *nc, const uint8_t *ns, const buf_t *b) {
  uint8_t m[32];
  char h[65], line[128];
  size_t o = 0;
  if (b->n > BUNDLE_MAX) return -1;
  mac(key, label, nc, ns, (const uint8_t *)b->p, b->n, m);
  hex(m, 32, h);
  snprintf(line, sizeof line, "DATA %lu %s", (unsigned long)b->n, h);
  if (put_line(fd, line) != 0) return -1;
  while (o < b->n) {
    ssize_t n = send(fd, b->p + o, b->n - o, MSG_NOSIGNAL);
    if (n <= 0) return -1;
    o += (size_t)n;
  }
  return 0;
}

/* the data of the other side, checked against its MAC; free() it */
static char *get_data(int fd, const char *key, const char *label, const uint8_t *nc, const uint8_t *ns) {
  uint8_t m[32], got[32];
  char line[256], h[65], *d;
  unsigned long n;
  size_t o = 0;
  if (get_line(fd, line, sizeof line) != 0 || sscanf(line, "DATA %lu %64s", &n, h) != 2 || n > BUNDLE_MAX || unhex(h, got, 32) != 0) return NULL;
  d = xrealloc(NULL, n + 1);
  while (o < n) {
    ssize_t r = recv(fd, d + o, n - o, 0);
    if (r <= 0) { free(d); return NULL; }
    o += (size_t)r;
  }
  d[n] = 0;
  mac(key, label, nc, ns, (const uint8_t *)d, n, m);
  if (memcmp(m, got, 32)) { free(d); return NULL; }
  return d;
}

static void long_wait(int fd) {   /* the other side reads and writes the whole library before it answers */
  struct timeval tv = { 60, 0 };
  setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
}

/* line: "SYNC nonce id time" of a device that says it is in this group */
static void answer_sync(int c, const char *req) {
  char key[80], line[256], nch[33], peer[17], h[65], *data;
  uint8_t nc[16], ns[16], want[32], got[32];
  long long t;
  buf_t mine = { 0 };
  int lock;
  if (!ROOT_ || sscanf(req, "SYNC %32s %16s %lld", nch, peer, &t) != 3 || unhex(nch, nc, 16) != 0) return;
  if (read_line(DIR_, "key", key, sizeof key) != 0) { put_line(c, "ERR group"); return; }
  if (llabs(t - (long long)time(NULL)) > SKEW_MAX) { put_line(c, "ERR clock"); return; }
  if (rnd(ns, 16) != 0) return;
  hex(ns, 16, h);
  snprintf(line, sizeof line, "NONCE %s", h);
  if (put_line(c, line) != 0 || get_line(c, line, sizeof line) != 0 || strncmp(line, "PROOF ", 6) || unhex(line + 6, got, 32) != 0) return;
  mac(key, "sync", nc, ns, NULL, 0, want);
  if (memcmp(got, want, 32)) { put_line(c, "ERR group"); return; }
  if (put_line(c, "OK") != 0 || !(data = get_data(c, key, "data-c", nc, ns))) return;
  lock = lib_lock();
  apply_bundle(data);
  build_bundle(&mine);
  if (lock >= 0) close(lock);
  put_data(c, key, "data-s", nc, ns, &mine);
  free(data);
  free(mine.p);
}

/* 0 done, 5 no connection or a broken transfer, 7 the clocks differ, 8 not in the same group */
static int sync_with(const char *ip) {
  char key[80], id[17], line[256], h[65], *data;
  uint8_t nc[16], ns[16], m[32];
  buf_t mine = { 0 };
  int fd, lock, rc = 5;
  if (read_line(DIR_, "key", key, sizeof key) != 0) return 8;
  if (rnd(nc, 16) != 0 || (fd = dial(ip)) < 0) return 5;
  device_id(id);
  hex(nc, 16, h);
  snprintf(line, sizeof line, "SYNC %s %s %lld", h, id, (long long)time(NULL));
  if (put_line(fd, line) != 0 || get_line(fd, line, sizeof line) != 0) goto out;
  if (!strcmp(line, "ERR clock")) { rc = 7; goto out; }
  if (!strcmp(line, "ERR group")) { rc = 8; goto out; }
  if (strncmp(line, "NONCE ", 6) || unhex(line + 6, ns, 16) != 0) goto out;
  mac(key, "sync", nc, ns, NULL, 0, m);
  hex(m, 32, h);
  snprintf(line, sizeof line, "PROOF %s", h);
  if (put_line(fd, line) != 0 || get_line(fd, line, sizeof line) != 0) goto out;
  if (!strcmp(line, "ERR group")) { rc = 8; goto out; }
  if (strcmp(line, "OK")) goto out;
  lock = lib_lock();
  build_bundle(&mine);
  if (lock >= 0) close(lock);
  long_wait(fd);
  if (put_data(fd, key, "data-c", nc, ns, &mine) != 0 || !(data = get_data(fd, key, "data-s", nc, ns))) goto out;
  lock = lib_lock();
  apply_bundle(data);
  if (lock >= 0) close(lock);
  free(data);
  rc = 0;
out:
  free(mine.p);
  close(fd);
  return rc;
}