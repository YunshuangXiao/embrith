/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * kshare - small LAN file server for the Kindle (no Android needed). A phone or computer on the same Wi-Fi opens
 * http://<ip>:<port>/<token>/ (the address is shown as a QR code) and can browse, download, upload, rename, move,
 * create folders and delete inside one root folder. Original code, POSIX only (static musl build, see tools/build.sh).
 *
 * Usage: kshare qr TEXT OUT.png [SCALE]   (writes a QR code, prints the PNG width in px)
 *        kshare --port N --root DIR --token T --page FILE [--name TEXT] [--idle SECONDS] [--reserve MB]
 *   The token is the only secret: every other path answers 404. Plain HTTP, so use it on a trusted network only.
 *   Names starting with "." are hidden, the top level folder "system" is never reachable (also not through symlinks).
 *   Uploads are PUT requests with the file as the body (written to ".name.part", renamed when complete) and are refused
 *   when less than --reserve MB (default 64) would stay free. One process per connection, at most 8 at a time.
 *   --idle: exit when nothing was requested for that many seconds (0 = never).
 */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <netinet/in.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#define MAXCONN 8

static char ROOTREAL[PATH_MAX];
static char TOKEN[64];
static char PFX[80];
static const char *PAGE;
static const char *NAME = "Kindle";   /* shown in the page header (--name) */
static unsigned long long RESERVE = 64ULL << 20;

static struct { volatile int active; volatile time_t last; } *SH;

static void touch_last(void) { SH->last = time(NULL); }

static int send_all(int fd, const char *b, size_t n) {
  while (n) {
    ssize_t w = send(fd, b, n, MSG_NOSIGNAL);
    if (w < 0) { if (errno == EINTR) continue; return -1; }
    b += w; n -= (size_t)w;
  }
  touch_last();
  return 0;
}

static const char *status_text(int c) {
  switch (c) {
    case 100: return "Continue"; case 200: return "OK"; case 201: return "Created"; case 206: return "Partial Content";
    case 301: return "Moved Permanently"; case 400: return "Bad Request"; case 403: return "Forbidden";
    case 404: return "Not Found"; case 405: return "Method Not Allowed"; case 409: return "Conflict";
    case 411: return "Length Required"; case 416: return "Range Not Satisfiable"; case 431: return "Request Header Fields Too Large";
    case 500: return "Internal Server Error"; case 503: return "Service Unavailable"; case 507: return "Insufficient Storage";
    default: return "Error";
  }
}

static void head(int fd, int code, const char *ctype, long long clen, const char *extra) {
  char h[1024];
  int n = snprintf(h, sizeof h, "HTTP/1.1 %d %s\r\nContent-Type: %s\r\n%sConnection: close\r\n", code, status_text(code), ctype,
                   extra && strstr(extra, "Cache-Control:") ? "" : "Cache-Control: no-store\r\n");
  if (clen >= 0) n += snprintf(h + n, sizeof h - (size_t)n, "Content-Length: %lld\r\n", clen);
  if (extra) n += snprintf(h + n, sizeof h - (size_t)n, "%s", extra);
  n += snprintf(h + n, sizeof h - (size_t)n, "\r\n");
  send_all(fd, h, (size_t)n);
}

static void reply(int fd, int code, const char *msg) {
  head(fd, code, "text/plain; charset=utf-8", (long long)strlen(msg), NULL);
  send_all(fd, msg, strlen(msg));
}

/* ---- paths ---- */

static int name_ok(const char *n) {
  size_t l = strlen(n);
  if (!l || l > 240) return 0;
  if (!strcmp(n, ".") || !strcmp(n, "..") || strchr(n, '/')) return 0;
  for (; *n; n++) if ((unsigned char)*n < 32) return 0;
  return 1;
}

/* in: relative path from the client, out: normalized (no leading or trailing slash, "" = root); -1 if refused */
static int norm_rel(const char *in, char *out, size_t osz) {
  size_t o = 0; const char *p = in; int first = 1;
  while (*p == '/') p++;
  while (*p) {
    const char *e = strchr(p, '/');
    size_t l = e ? (size_t)(e - p) : strlen(p);
    char comp[256];
    if (l == 0 || l >= sizeof comp) return -1;
    memcpy(comp, p, l); comp[l] = 0;
    if (!name_ok(comp)) return -1;
    if (first && !strcasecmp(comp, "system")) return -1;
    first = 0;
    if (o + l + 2 > osz) return -1;
    if (o) out[o++] = '/';
    memcpy(out + o, comp, l); o += l;
    if (!e) break;
    p = e + 1;
  }
  out[o] = 0;
  return 0;
}

static void full_path(char *full, size_t sz, const char *rel) {
  snprintf(full, sz, "%s%s%s", ROOTREAL, rel[0] ? "/" : "", rel);
}

static int inside(const char *real) {
  size_t n = strlen(ROOTREAL);
  const char *c;
  if (strncmp(real, ROOTREAL, n)) return 0;
  if (real[n] == 0) return 1;
  if (real[n] != '/') return 0;
  c = real + n + 1;
  if (!strncasecmp(c, "system", 6) && (c[6] == 0 || c[6] == '/')) return 0;
  return 1;
}

static int chk_exist(const char *full) {
  char rp[PATH_MAX];
  if (!realpath(full, rp)) return -1;
  return inside(rp) ? 0 : -1;
}

static int chk_parent(const char *full) {
  char t[PATH_MAX * 2], *s;
  snprintf(t, sizeof t, "%s", full);
  s = strrchr(t, '/');
  if (!s) return -1;
  *s = 0;
  return chk_exist(t);
}

/* ---- query strings ---- */

static int hexv(int c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  return -1;
}

static int get_param(const char *q, const char *key, char *out, size_t osz) {
  size_t kl = strlen(key);
  out[0] = 0;
  while (q && *q) {
    if (!strncmp(q, key, kl) && q[kl] == '=') {
      const char *v = q + kl + 1; size_t o = 0;
      while (*v && *v != '&') {
        int c = (unsigned char)*v;
        if (c == '%' && hexv(v[1]) >= 0 && hexv(v[2]) >= 0) { c = hexv(v[1]) * 16 + hexv(v[2]); v += 2; }
        else if (c == '+') c = ' ';
        if (o + 1 >= osz) return -1;
        out[o++] = (char)c; v++;
      }
      out[o] = 0;
      return 0;
    }
    q = strchr(q, '&');
    if (q) q++;
  }
  return 0;
}

static void json_str(FILE *f, const char *s) {
  fputc('"', f);
  for (; *s; s++) {
    unsigned char c = (unsigned char)*s;
    if (c == '"' || c == '\\') { fputc('\\', f); fputc(c, f); }
    else if (c < 32) fprintf(f, "\\u%04x", c);
    else fputc(c, f);
  }
  fputc('"', f);
}

/* ---- handlers ---- */

static void do_page(int fd) {
  FILE *f = fopen(PAGE, "rb");
  char b[4096]; size_t n; struct stat st;
  if (!f || fstat(fileno(f), &st) != 0) { if (f) fclose(f); reply(fd, 500, "page missing\n"); return; }
  head(fd, 200, "text/html; charset=utf-8", (long long)st.st_size, NULL);
  while ((n = fread(b, 1, sizeof b, f)) > 0) if (send_all(fd, b, n) < 0) break;
  fclose(f);
}

static void do_info(int fd) {
  FILE *f; struct statvfs sv; unsigned long long fr = 0;
  if (statvfs(ROOTREAL, &sv) == 0) fr = (unsigned long long)sv.f_bavail * sv.f_frsize;
  head(fd, 200, "application/json; charset=utf-8", -1, NULL);
  f = fdopen(dup(fd), "w");
  if (!f) return;
  fputs("{\"name\":", f); json_str(f, NAME);
  fprintf(f, ",\"free\":%llu}", fr);
  fclose(f);
  touch_last();
}

static void do_ls(int fd, const char *q) {
  char praw[PATH_MAX], rel[PATH_MAX], full[PATH_MAX * 2];
  DIR *d; struct dirent *e; FILE *f; int first = 1;
  if (get_param(q, "p", praw, sizeof praw) || norm_rel(praw, rel, sizeof rel)) { reply(fd, 400, "bad path\n"); return; }
  full_path(full, sizeof full, rel);
  if (chk_exist(full)) { reply(fd, 404, "not found\n"); return; }
  d = opendir(full);
  if (!d) { reply(fd, 404, "not a folder\n"); return; }
  head(fd, 200, "application/json; charset=utf-8", -1, NULL);
  f = fdopen(dup(fd), "w");
  if (!f) { closedir(d); return; }
  fputs("{\"p\":", f); json_str(f, rel); fputs(",\"items\":[", f);
  while ((e = readdir(d))) {
    char child[PATH_MAX * 2 + 300]; struct stat st;
    if (e->d_name[0] == '.') continue;
    if (!rel[0] && !strcasecmp(e->d_name, "system")) continue;
    snprintf(child, sizeof child, "%s/%s", full, e->d_name);
    if (lstat(child, &st) != 0) continue;
    if (!S_ISDIR(st.st_mode) && !S_ISREG(st.st_mode)) continue;
    if (!first) fputc(',', f);
    first = 0;
    fputs("{\"n\":", f); json_str(f, e->d_name);
    fprintf(f, ",\"d\":%d,\"s\":%lld,\"t\":%lld}", S_ISDIR(st.st_mode) ? 1 : 0, (long long)st.st_size, (long long)st.st_mtime);
  }
  fputs("]}", f);
  fclose(f);
  closedir(d);
  touch_last();
}

static void pct_name(const char *s, char *o, size_t osz) {
  size_t n = 0;
  for (; *s && n + 4 < osz; s++) {
    unsigned char c = (unsigned char)*s;
    if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '-' || c == '.' || c == '_' || c == '~') o[n++] = (char)c;
    else n += (size_t)snprintf(o + n, osz - n, "%%%02X", c);
  }
  o[n] = 0;
}

/* image types the page may show inline (v=1): SVG is left out on purpose (it can carry scripts) */
static const char *img_type(const char *name) {
  const char *x = strrchr(name, '.');
  if (!x) return NULL;
  x++;
  if (!strcasecmp(x, "jpg") || !strcasecmp(x, "jpeg")) return "image/jpeg";
  if (!strcasecmp(x, "png")) return "image/png";
  if (!strcasecmp(x, "gif")) return "image/gif";
  if (!strcasecmp(x, "webp")) return "image/webp";
  if (!strcasecmp(x, "bmp")) return "image/bmp";
  return NULL;
}

static void do_dl(int fd, const char *q, const char *range) {
  char praw[PATH_MAX], rel[PATH_MAX], full[PATH_MAX * 2], enc[800], extra[1100], buf[65536];
  struct stat st; int ffd; long long s = 0, e, left; const char *base; int code = 200;
  if (get_param(q, "p", praw, sizeof praw) || norm_rel(praw, rel, sizeof rel) || !rel[0]) { reply(fd, 400, "bad path\n"); return; }
  full_path(full, sizeof full, rel);
  if (chk_exist(full)) { reply(fd, 404, "not found\n"); return; }
  ffd = open(full, O_RDONLY);
  if (ffd < 0 || fstat(ffd, &st) != 0 || !S_ISREG(st.st_mode)) { if (ffd >= 0) close(ffd); reply(fd, 404, "not a file\n"); return; }
  e = (long long)st.st_size - 1;
  if (range && !strncasecmp(range, "bytes=", 6)) {
    const char *r = range + 6;
    if (*r == '-') { long long n = atoll(r + 1); s = (long long)st.st_size - n; if (s < 0) s = 0; }
    else { s = atoll(r); const char *dash = strchr(r, '-'); if (dash && dash[1]) e = atoll(dash + 1); }
    if (e >= (long long)st.st_size) e = (long long)st.st_size - 1;
    if (s > e || s >= (long long)st.st_size) { close(ffd); head(fd, 416, "text/plain", 0, NULL); return; }
    code = 206;
  }
  base = strrchr(rel, '/'); base = base ? base + 1 : rel;
  pct_name(base, enc, sizeof enc);
  char vv[8]; const char *ctype = "application/octet-stream"; int n;
  if (!get_param(q, "v", vv, sizeof vv) && vv[0] == '1' && img_type(base)) {   /* preview in the page: an image type, shown inline, kept by the browser for a while */
    ctype = img_type(base);
    n = snprintf(extra, sizeof extra, "Accept-Ranges: bytes\r\nContent-Disposition: inline\r\nX-Content-Type-Options: nosniff\r\nCache-Control: private, max-age=600\r\n");
  } else n = snprintf(extra, sizeof extra, "Accept-Ranges: bytes\r\nContent-Disposition: attachment; filename*=UTF-8''%s\r\n", enc);
  if (code == 206) snprintf(extra + n, sizeof extra - (size_t)n, "Content-Range: bytes %lld-%lld/%lld\r\n", s, e, (long long)st.st_size);
  head(fd, code, ctype, e - s + 1, extra);
  lseek(ffd, (off_t)s, SEEK_SET);
  left = e - s + 1;
  while (left > 0) {
    ssize_t r = read(ffd, buf, left < (long long)sizeof buf ? (size_t)left : sizeof buf);
    if (r <= 0) break;
    if (send_all(fd, buf, (size_t)r) < 0) break;
    left -= r;
  }
  close(ffd);
}

static void do_up(int fd, const char *q, long long clen, const char *have, size_t havelen) {
  char praw[PATH_MAX], rel[PATH_MAX], nm[300], dfull[PATH_MAX * 2], target[PATH_MAX * 2 + 300], part[PATH_MAX * 2 + 300], over[8];
  struct statvfs sv; struct stat st; int ffd; long long got = 0; char buf[65536];
  if (clen < 0) { reply(fd, 411, "length required\n"); return; }
  if (get_param(q, "p", praw, sizeof praw) || norm_rel(praw, rel, sizeof rel)) { reply(fd, 400, "bad path\n"); return; }
  if (get_param(q, "n", nm, sizeof nm) || !name_ok(nm) || nm[0] == '.') { reply(fd, 400, "bad name\n"); return; }
  get_param(q, "o", over, sizeof over);
  full_path(dfull, sizeof dfull, rel);
  if (chk_exist(dfull) || stat(dfull, &st) != 0 || !S_ISDIR(st.st_mode)) { reply(fd, 404, "folder not found\n"); return; }
  snprintf(target, sizeof target, "%s/%s", dfull, nm);
  snprintf(part, sizeof part, "%s/.%s.part", dfull, nm);
  if (lstat(target, &st) == 0 && (over[0] != '1' || !S_ISREG(st.st_mode))) { reply(fd, 409, "exists\n"); return; }
  if (statvfs(dfull, &sv) == 0 && (unsigned long long)clen + RESERVE > (unsigned long long)sv.f_bavail * sv.f_frsize) { reply(fd, 507, "not enough space\n"); return; }
  ffd = open(part, O_WRONLY | O_CREAT | O_TRUNC, 0666);
  if (ffd < 0) { reply(fd, 500, "cannot write\n"); return; }
  if (havelen > (size_t)clen) havelen = (size_t)clen;
  if (havelen && write(ffd, have, havelen) != (ssize_t)havelen) goto fail;
  got = (long long)havelen;
  while (got < clen) {
    size_t want = (clen - got) < (long long)sizeof buf ? (size_t)(clen - got) : sizeof buf;
    ssize_t r = recv(fd, buf, want, 0);
    if (r < 0 && errno == EINTR) continue;
    if (r <= 0) goto fail;
    if (write(ffd, buf, (size_t)r) != r) goto fail;
    got += r;
    touch_last();
  }
  if (close(ffd) != 0) { unlink(part); reply(fd, 500, "write failed\n"); return; }
  if (rename(part, target) != 0) { unlink(part); reply(fd, 500, "rename failed\n"); return; }
  reply(fd, 201, "ok\n");
  return;
fail:
  close(ffd); unlink(part);
  reply(fd, 500, "upload failed\n");
}

static int rmtree(const char *path, int depth) {
  struct stat st;
  if (lstat(path, &st) != 0) return -1;
  if (S_ISDIR(st.st_mode)) {
    DIR *d; struct dirent *e;
    if (depth > 32) return -1;
    d = opendir(path);
    if (!d) return -1;
    while ((e = readdir(d))) {
      char c[PATH_MAX * 2 + 300];
      if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
      snprintf(c, sizeof c, "%s/%s", path, e->d_name);
      if (rmtree(c, depth + 1) != 0) { closedir(d); return -1; }
    }
    closedir(d);
    return rmdir(path);
  }
  return unlink(path);
}

static void do_op(int fd, const char *op, const char *q) {
  char praw[PATH_MAX], rel[PATH_MAX], full[PATH_MAX * 2], nm[300], traw[PATH_MAX], trel[PATH_MAX], tfull[PATH_MAX * 2];
  struct stat st;
  if (get_param(q, "p", praw, sizeof praw) || norm_rel(praw, rel, sizeof rel)) { reply(fd, 400, "bad path\n"); return; }
  full_path(full, sizeof full, rel);
  if (!strcmp(op, "mkdir")) {
    if (get_param(q, "n", nm, sizeof nm) || !name_ok(nm) || nm[0] == '.') { reply(fd, 400, "bad name\n"); return; }
    if (chk_exist(full)) { reply(fd, 404, "folder not found\n"); return; }
    snprintf(tfull, sizeof tfull, "%s/%s", full, nm);
    if (lstat(tfull, &st) == 0) { reply(fd, 409, "exists\n"); return; }
    if (mkdir(tfull, 0777) != 0) { reply(fd, 500, "mkdir failed\n"); return; }
    reply(fd, 201, "ok\n");
  } else if (!strcmp(op, "mv")) {
    if (!rel[0]) { reply(fd, 400, "bad path\n"); return; }
    if (get_param(q, "to", traw, sizeof traw) || norm_rel(traw, trel, sizeof trel) || !trel[0]) { reply(fd, 400, "bad target\n"); return; }
    full_path(tfull, sizeof tfull, trel);
    if (chk_exist(full) || chk_parent(tfull)) { reply(fd, 404, "not found\n"); return; }
    if (lstat(tfull, &st) == 0) { reply(fd, 409, "exists\n"); return; }
    if (rename(full, tfull) != 0) { reply(fd, 500, "rename failed\n"); return; }
    reply(fd, 200, "ok\n");
  } else if (!strcmp(op, "rm")) {
    if (!rel[0]) { reply(fd, 400, "bad path\n"); return; }
    if (chk_exist(full)) { reply(fd, 404, "not found\n"); return; }
    if (rmtree(full, 0) != 0) { reply(fd, 500, "delete failed\n"); return; }
    reply(fd, 200, "ok\n");
  } else reply(fd, 404, "not found\n");
}

/* ---- connection ---- */

static const char *hdr_get(const char *hdrs, const char *name) {
  size_t nl = strlen(name); const char *p = hdrs;
  while ((p = strstr(p, "\r\n"))) {
    p += 2;
    if (!strncasecmp(p, name, nl) && p[nl] == ':') { p += nl + 1; while (*p == ' ') p++; return p; }
  }
  return NULL;
}

static void handle(int fd) {
  char buf[16384], method[16], target[4096], range[96], *he = NULL, *q, *path;
  size_t len = 0; long long clen = -1; const char *h, *rest;
  struct timeval tv = { 20, 0 };
  setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
  setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof tv);
  while (!he) {
    ssize_t r;
    if (len >= sizeof buf - 1) { reply(fd, 431, "headers too large\n"); return; }
    r = recv(fd, buf + len, sizeof buf - 1 - len, 0);
    if (r < 0 && errno == EINTR) continue;
    if (r <= 0) return;
    len += (size_t)r; buf[len] = 0;
    he = strstr(buf, "\r\n\r\n");
  }
  if (sscanf(buf, "%15s %4095s", method, target) != 2) { reply(fd, 400, "bad request\n"); return; }
  if ((h = hdr_get(buf, "Content-Length"))) clen = atoll(h);
  range[0] = 0;
  if ((h = hdr_get(buf, "Range"))) { size_t i = 0; while (h[i] && h[i] != '\r' && i < sizeof range - 1) { range[i] = h[i]; i++; } range[i] = 0; }
  if (strncmp(target, PFX, strlen(PFX))) {
    size_t pl = strlen(PFX) - 1;
    if (!strncmp(target, PFX, pl) && target[pl] == 0) { head(fd, 301, "text/plain", 0, NULL); return; }
    reply(fd, 404, "not found\n"); return;
  }
  rest = target + strlen(PFX);
  path = strdup(rest);
  if (!path) return;
  q = strchr(path, '?');
  if (q) *q++ = 0;
  if (!strcmp(method, "GET") && (!*path || !strcmp(path, "index.html"))) do_page(fd);
  else if (!strcmp(method, "GET") && !strcmp(path, "api/ls")) do_ls(fd, q);
  else if (!strcmp(method, "GET") && !strcmp(path, "api/info")) do_info(fd);
  else if (!strcmp(method, "GET") && !strcmp(path, "dl")) do_dl(fd, q, range[0] ? range : NULL);
  else if (!strcmp(method, "PUT") && !strcmp(path, "up")) {
    h = hdr_get(buf, "Expect");
    if (h && !strncasecmp(h, "100-continue", 12)) send_all(fd, "HTTP/1.1 100 Continue\r\n\r\n", 25);
    do_up(fd, q, clen, he + 4, len - (size_t)(he + 4 - buf));
  }
  else if (!strcmp(method, "POST") && !strncmp(path, "api/", 4)) do_op(fd, path + 4, q);
  else reply(fd, 404, "not found\n");
  free(path);
}


/* ---- QR code (subcommand "qr"): byte mode, error correction M, versions 1 to 6, written as a grayscale PNG ----
 * Written from the QR Code specification (ISO/IEC 18004): no third-party code. */

static unsigned char gmul(unsigned char a, unsigned char b) {
  unsigned char r = 0;
  while (b) { if (b & 1) r ^= a; a = (unsigned char)((a << 1) ^ ((a & 0x80) ? 0x1D : 0)); b >>= 1; }
  return r;
}

static void rs_gen(int deg, unsigned char *g) {
  unsigned char root = 1; int i, j;
  memset(g, 0, (size_t)deg); g[deg - 1] = 1;
  for (i = 0; i < deg; i++) {
    for (j = 0; j < deg; j++) { g[j] = gmul(g[j], root); if (j + 1 < deg) g[j] ^= g[j + 1]; }
    root = gmul(root, 2);
  }
}

static void rs_rem(const unsigned char *d, int n, const unsigned char *g, int deg, unsigned char *r) {
  int i, j;
  memset(r, 0, (size_t)deg);
  for (i = 0; i < n; i++) {
    unsigned char f = d[i] ^ r[0];
    memmove(r, r + 1, (size_t)deg - 1); r[deg - 1] = 0;
    for (j = 0; j < deg; j++) r[j] ^= gmul(g[j], f);
  }
}

static const int Q_DATA[7] = { 0, 16, 28, 44, 64, 86, 108 };   /* data codewords, level M */
static const int Q_EC[7] = { 0, 10, 16, 26, 18, 24, 16 };      /* error correction codewords per block */
static const int Q_BLK[7] = { 0, 1, 1, 1, 2, 2, 4 };           /* blocks (all of the same size) */
static const int Q_ALN[7] = { 0, 0, 18, 22, 26, 30, 34 };      /* alignment pattern centre */

#define QMAX 41
static unsigned char QM[QMAX][QMAX], QF[QMAX][QMAX];   /* modules (1 = dark) and function-pattern flags */
static int QS;

static void qset(int x, int y, int v) { QM[y][x] = (unsigned char)v; QF[y][x] = 1; }

static void q_format(int mask) {
  int data = mask, rem = data, i, bits;   /* level M = 00 */
  for (i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >> 9) * 0x537);
  bits = ((data << 10) | rem) ^ 0x5412;
  for (i = 0; i <= 5; i++) qset(8, i, (bits >> i) & 1);
  qset(8, 7, (bits >> 6) & 1); qset(8, 8, (bits >> 7) & 1); qset(7, 8, (bits >> 8) & 1);
  for (i = 9; i < 15; i++) qset(14 - i, 8, (bits >> i) & 1);
  for (i = 0; i < 8; i++) qset(QS - 1 - i, 8, (bits >> i) & 1);
  for (i = 8; i < 15; i++) qset(8, QS - 15 + i, (bits >> i) & 1);
  qset(8, QS - 8, 1);
}

static void q_finder(int cx, int cy) {
  int dx, dy;
  for (dy = -4; dy <= 4; dy++) for (dx = -4; dx <= 4; dx++) {
    int x = cx + dx, y = cy + dy, d = abs(dx) > abs(dy) ? abs(dx) : abs(dy);
    if (x < 0 || y < 0 || x >= QS || y >= QS) continue;
    qset(x, y, d != 2 && d != 4);
  }
}

static int q_mask_bit(int m, int x, int y) {
  switch (m) {
    case 0: return (x + y) % 2 == 0;
    case 1: return y % 2 == 0;
    case 2: return x % 3 == 0;
    case 3: return (x + y) % 3 == 0;
    case 4: return (x / 3 + y / 2) % 2 == 0;
    case 5: return x * y % 2 + x * y % 3 == 0;
    case 6: return (x * y % 2 + x * y % 3) % 2 == 0;
    default: return ((x + y) % 2 + x * y % 3) % 2 == 0;
  }
}

static int q_penalty(void) {
  int x, y, k, p = 0, dark = 0;
  for (y = 0; y < QS; y++) for (x = 0; x < QS; x++) dark += QM[y][x];
  for (k = 0; k < 2; k++) {
    for (y = 0; y < QS; y++) {
      int run = 1, w = 0;   /* w: bit history for the finder-like pattern */
      for (x = 0; x < QS; x++) {
        int v = k ? QM[x][y] : QM[y][x];
        if (x > 0) {
          int pv = k ? QM[x - 1][y] : QM[y][x - 1];
          if (v == pv) { run++; if (run == 5) p += 3; else if (run > 5) p++; } else run = 1;
        }
        w = ((w << 1) | v) & 0x7FF;
        if (x >= 10 && (w == 0x05D || w == 0x5D0)) p += 40;
      }
    }
  }
  for (y = 0; y + 1 < QS; y++) for (x = 0; x + 1 < QS; x++)
    if (QM[y][x] == QM[y][x + 1] && QM[y][x] == QM[y + 1][x] && QM[y][x] == QM[y + 1][x + 1]) p += 3;
  { int t = QS * QS, d = dark * 100 / t; int dev = d > 50 ? d - 50 : 50 - d; p += (dev / 5) * 10; }
  return p;
}

/* encode text, return the module count (QS) or 0 if it does not fit */
static int qr_make(const char *text) {
  int n = (int)strlen(text), ver, i, j, b, bit, x, y, up, best = 0, bestp = 1 << 30, m, pk;
  unsigned char cw[200], blk[4][108], ecb[4][26], g[26], fin[200];
  int nd, ne, nb, bl, bits = 0, pos = 0;
  for (ver = 1; ver <= 6; ver++) if (n <= Q_DATA[ver] - 2) break;
  if (ver > 6) return 0;
  nd = Q_DATA[ver]; ne = Q_EC[ver]; nb = Q_BLK[ver]; bl = nd / nb;
  memset(cw, 0, sizeof cw);
#define PUT(v, cnt) do { for (pk = (cnt) - 1; pk >= 0; pk--) { if (((v) >> pk) & 1) cw[bits >> 3] |= (unsigned char)(0x80 >> (bits & 7)); bits++; } } while (0)
  PUT(4, 4); PUT(n, 8);
  for (i = 0; i < n; i++) { int c = (unsigned char)text[i]; PUT(c, 8); }
  bits += 4 > nd * 8 - bits ? nd * 8 - bits : 4;
  bits = (bits + 7) & ~7;
  for (b = 0; bits < nd * 8; b ^= 1) { cw[bits >> 3] = b ? 0x11 : 0xEC; bits += 8; }
#undef PUT
  rs_gen(ne, g);
  for (b = 0; b < nb; b++) { memcpy(blk[b], cw + b * bl, (size_t)bl); rs_rem(blk[b], bl, g, ne, ecb[b]); }
  for (i = 0; i < bl; i++) for (b = 0; b < nb; b++) fin[pos++] = blk[b][i];
  for (i = 0; i < ne; i++) for (b = 0; b < nb; b++) fin[pos++] = ecb[b][i];
  QS = 17 + 4 * ver;
  memset(QM, 0, sizeof QM); memset(QF, 0, sizeof QF);
  for (i = 0; i < QS; i++) { qset(6, i, i % 2 == 0); qset(i, 6, i % 2 == 0); }
  q_finder(3, 3); q_finder(QS - 4, 3); q_finder(3, QS - 4);
  if (ver >= 2) {
    int c = Q_ALN[ver], dx, dy;
    for (dy = -2; dy <= 2; dy++) for (dx = -2; dx <= 2; dx++) { int d = abs(dx) > abs(dy) ? abs(dx) : abs(dy); qset(c + dx, c + dy, d != 1); }
  }
  q_format(0);   /* reserves the format areas */
  bit = 0; up = 1;
  for (x = QS - 1; x > 0; x -= 2) {
    if (x == 6) x--;
    for (j = 0; j < QS; j++) {
      y = up ? QS - 1 - j : j;
      for (i = 0; i < 2; i++) {
        int xx = x - i;
        if (QF[y][xx]) continue;
        QM[y][xx] = bit < pos * 8 ? (unsigned char)((fin[bit >> 3] >> (7 - (bit & 7))) & 1) : 0;
        bit++;
      }
    }
    up = !up;
  }
  for (m = 0; m < 8; m++) {
    int p;
    for (y = 0; y < QS; y++) for (x = 0; x < QS; x++) if (!QF[y][x] && q_mask_bit(m, x, y)) QM[y][x] ^= 1;
    q_format(m);
    p = q_penalty();
    if (p < bestp) { bestp = p; best = m; }
    for (y = 0; y < QS; y++) for (x = 0; x < QS; x++) if (!QF[y][x] && q_mask_bit(m, x, y)) QM[y][x] ^= 1;
  }
  for (y = 0; y < QS; y++) for (x = 0; x < QS; x++) if (!QF[y][x] && q_mask_bit(best, x, y)) QM[y][x] ^= 1;
  q_format(best);
  return QS;
}

static unsigned crc_tab[256];
static unsigned crc32_upd(unsigned c, const unsigned char *b, size_t n) {
  size_t i;
  if (!crc_tab[1]) { unsigned k, j; for (k = 0; k < 256; k++) { unsigned v = k; for (j = 0; j < 8; j++) v = (v & 1) ? 0xEDB88320u ^ (v >> 1) : v >> 1; crc_tab[k] = v; } }
  for (i = 0; i < n; i++) c = crc_tab[(c ^ b[i]) & 255] ^ (c >> 8);
  return c;
}

static void png_chunk(FILE *f, const char *type, const unsigned char *d, size_t n) {
  unsigned char h[8]; unsigned c;
  h[0] = (unsigned char)(n >> 24); h[1] = (unsigned char)(n >> 16); h[2] = (unsigned char)(n >> 8); h[3] = (unsigned char)n;
  memcpy(h + 4, type, 4);
  fwrite(h, 1, 8, f);
  if (n) fwrite(d, 1, n, f);
  c = crc32_upd(0xFFFFFFFFu, (const unsigned char *)type, 4);
  c = crc32_upd(c, d, n) ^ 0xFFFFFFFFu;
  h[0] = (unsigned char)(c >> 24); h[1] = (unsigned char)(c >> 16); h[2] = (unsigned char)(c >> 8); h[3] = (unsigned char)c;
  fwrite(h, 1, 4, f);
}

/* the QR code (4 modules quiet zone, scale px per module) as an 8-bit grayscale PNG with stored (uncompressed) deflate blocks */
static int qr_png(const char *text, const char *out, int scale) {
  int n = qr_make(text), w, x, y, sx, sy; size_t raw, o = 0, i;
  unsigned char *img, *z, ihdr[13]; unsigned a = 1, bb = 0; FILE *f;
  if (!n) return -1;
  w = (n + 8) * scale; raw = (size_t)(w + 1) * (size_t)w;
  img = malloc(raw); z = malloc(raw + raw / 65535 * 5 + 64);
  if (!img || !z) { free(img); free(z); return -1; }
  for (y = 0; y < w; y++) {
    img[(size_t)y * (size_t)(w + 1)] = 0;
    for (x = 0; x < w; x++) {
      int mx = x / scale - 4, my = y / scale - 4, dark = (mx >= 0 && my >= 0 && mx < n && my < n) ? QM[my][mx] : 0;
      img[(size_t)y * (size_t)(w + 1) + 1 + (size_t)x] = dark ? 0 : 255;
    }
  }
  (void)sx; (void)sy;
  z[o++] = 0x78; z[o++] = 0x01;
  for (i = 0; i < raw; ) {
    size_t l = raw - i > 65535 ? 65535 : raw - i;
    z[o++] = (i + l == raw) ? 1 : 0;
    z[o++] = (unsigned char)l; z[o++] = (unsigned char)(l >> 8); z[o++] = (unsigned char)~l; z[o++] = (unsigned char)(~l >> 8);
    memcpy(z + o, img + i, l); o += l; i += l;
  }
  for (i = 0; i < raw; i++) { a = (a + img[i]) % 65521; bb = (bb + a) % 65521; }
  z[o++] = (unsigned char)(bb >> 8); z[o++] = (unsigned char)bb; z[o++] = (unsigned char)(a >> 8); z[o++] = (unsigned char)a;
  f = fopen(out, "wb");
  if (!f) { free(img); free(z); return -1; }
  fwrite("\x89PNG\r\n\x1a\n", 1, 8, f);
  ihdr[0] = (unsigned char)(w >> 24); ihdr[1] = (unsigned char)(w >> 16); ihdr[2] = (unsigned char)(w >> 8); ihdr[3] = (unsigned char)w;
  memcpy(ihdr + 4, ihdr, 4);
  ihdr[8] = 8; ihdr[9] = 0; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  png_chunk(f, "IHDR", ihdr, 13); png_chunk(f, "IDAT", z, o); png_chunk(f, "IEND", NULL, 0);
  fclose(f); free(img); free(z);
  return w;
}

static void on_term(int s) { (void)s; _exit(0); }

int main(int argc, char **argv) {
  if (argc >= 4 && !strcmp(argv[1], "qr")) {   /* kshare qr TEXT OUT.png [SCALE]: prints the width of the PNG in px */
    int sc = argc > 4 ? atoi(argv[4]) : 12, w;
    if (sc < 1 || sc > 40) sc = 12;
    w = qr_png(argv[2], argv[3], sc);
    if (w < 0) { fprintf(stderr, "kshare: cannot make the QR code (text too long or file error)\n"); return 1; }
    printf("%d\n", w);
    return 0;
  }
  int port = 0, i, ls, one = 1; long idle = 0; const char *root = NULL;
  struct sockaddr_in a; struct sigaction sa;
  for (i = 1; i + 1 < argc; i += 2) {
    if (!strcmp(argv[i], "--port")) port = atoi(argv[i + 1]);
    else if (!strcmp(argv[i], "--root")) root = argv[i + 1];
    else if (!strcmp(argv[i], "--token")) snprintf(TOKEN, sizeof TOKEN, "%s", argv[i + 1]);
    else if (!strcmp(argv[i], "--page")) PAGE = argv[i + 1];
    else if (!strcmp(argv[i], "--name")) NAME = argv[i + 1];
    else if (!strcmp(argv[i], "--idle")) idle = atol(argv[i + 1]);
    else if (!strcmp(argv[i], "--reserve")) RESERVE = (unsigned long long)atol(argv[i + 1]) << 20;
    else { fprintf(stderr, "kshare: unknown option %s\n", argv[i]); return 2; }
  }
  if (port <= 0 || port > 65535 || !root || !PAGE || strlen(TOKEN) < 8) { fprintf(stderr, "usage: kshare --port N --root DIR --token T(>=8 chars) --page FILE [--name TEXT] [--idle S] [--reserve MB]\n"); return 2; }
  for (i = 0; TOKEN[i]; i++) if (!((TOKEN[i] >= '0' && TOKEN[i] <= '9') || (TOKEN[i] >= 'a' && TOKEN[i] <= 'z') || (TOKEN[i] >= 'A' && TOKEN[i] <= 'Z'))) { fprintf(stderr, "kshare: token must be alphanumeric\n"); return 2; }
  if (!realpath(root, ROOTREAL)) { fprintf(stderr, "kshare: bad root %s\n", root); return 2; }
  snprintf(PFX, sizeof PFX, "/%s/", TOKEN);
  SH = mmap(NULL, sizeof *SH, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
  if (SH == MAP_FAILED) return 1;
  touch_last();
  signal(SIGPIPE, SIG_IGN);
  memset(&sa, 0, sizeof sa); sa.sa_handler = SIG_IGN; sa.sa_flags = SA_NOCLDWAIT; sigaction(SIGCHLD, &sa, NULL);
  signal(SIGTERM, on_term);
  ls = socket(AF_INET, SOCK_STREAM, 0);
  setsockopt(ls, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
  memset(&a, 0, sizeof a); a.sin_family = AF_INET; a.sin_port = htons((unsigned short)port); a.sin_addr.s_addr = htonl(INADDR_ANY);
  if (bind(ls, (struct sockaddr *)&a, sizeof a) != 0 || listen(ls, 16) != 0) { fprintf(stderr, "kshare: cannot listen on port %d: %s\n", port, strerror(errno)); return 1; }
  fprintf(stderr, "kshare: listening on port %d, root %s\n", port, ROOTREAL);
  for (;;) {
    struct pollfd p = { ls, POLLIN, 0 };
    int r = poll(&p, 1, 5000);
    if (r > 0) {
      int c = accept(ls, NULL, NULL);
      if (c < 0) continue;
      touch_last();
      if (SH->active >= MAXCONN) { reply(c, 503, "busy\n"); close(c); continue; }
      __sync_fetch_and_add(&SH->active, 1);
      pid_t pid = fork();
      if (pid == 0) { close(ls); handle(c); close(c); __sync_fetch_and_sub(&SH->active, 1); _exit(0); }
      if (pid < 0) __sync_fetch_and_sub(&SH->active, 1);
      close(c);
    }
    if (idle > 0 && SH->active == 0 && time(NULL) - SH->last > idle) { fprintf(stderr, "kshare: idle, exit\n"); return 0; }
  }
}
