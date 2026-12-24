/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * ksync - multi-device sync for Embrith (no Android needed): finds other devices on the LAN and pairs them into a group
 * with a 6 digit PIN. Original code, POSIX only (static musl build, see tools/build.sh). SHA-256 is written from
 * FIPS 180-4, HMAC from RFC 2104.
 *
 * Usage: ksync serve --dir D --run R --name TEXT   (answers discovery and pairing until R/alive is older than 20 s)
 *        ksync scan  --dir D --run R --name TEXT   (prints "peer=IP|GID|NAME" for every device found, updates the group list)
 *        ksync join  --dir D --run R --name TEXT IP PIN                (exit 0 joined, 3 wrong PIN, 4 PIN expired, 5 no connection)
 *        ksync pin   --dir D --run R               (creates the group key if there is none, writes a new PIN to R/pin)
 *        ksync gid   --dir D                       (prints the group id, "-" when not in a group)
 *        ksync sync  --dir D --run R --name TEXT --root S   (syncs with every device of the group that answers, see ksync_data.h;
 *                     exit 0 done, 5 transfer failed, 6 no device found, 7 the clocks differ)
 *   serve also takes --root S (/sdcard of Android as seen from here): without it sync requests are not answered.
 *   D keeps the device id (D/id), the group key (D/key) and the other devices of the group (D/members, lines "ID|NAME");
 *   R/online lists the ids of the group found by the last pairing or scan. Plain TCP and UDP: someone who records the pairing on the
 *   same network can find the PIN by trying all of them, so pair on a trusted network only.
 */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <fcntl.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#define PORT 8766          /* discovery (UDP) and pairing (TCP) */
#define REPLY_PORT 8767    /* UDP, the scanning device listens here */
#define MAGIC "EMBRITH-SYNC1"
#define PIN_TTL 120
#define PIN_TRIES 5
#define ALIVE_TTL 20
#define NAME_MAX_ 90      /* bytes of a device name on the wire */
#define MEMBERS_MAX 32

static const char *DIR_, *RUN_, *NAME = "Kindle";

/* ---- SHA-256 (FIPS 180-4) and HMAC (RFC 2104) ---- */

typedef struct { uint32_t h[8]; uint8_t b[64]; uint64_t n; } sha_t;

#define ROR(x, n) (((x) >> (n)) | ((x) << (32 - (n))))

static void sha_block(sha_t *s, const uint8_t *p) {
  static const uint32_t K[64] = {
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2 };
  uint32_t w[64], v[8], t1, t2;
  int i;
  for (i = 0; i < 16; i++) w[i] = (uint32_t)p[4 * i] << 24 | (uint32_t)p[4 * i + 1] << 16 | (uint32_t)p[4 * i + 2] << 8 | p[4 * i + 3];
  for (; i < 64; i++)
    w[i] = w[i - 16] + (ROR(w[i - 15], 7) ^ ROR(w[i - 15], 18) ^ (w[i - 15] >> 3)) + w[i - 7] + (ROR(w[i - 2], 17) ^ ROR(w[i - 2], 19) ^ (w[i - 2] >> 10));
  memcpy(v, s->h, sizeof v);
  for (i = 0; i < 64; i++) {
    t1 = v[7] + (ROR(v[4], 6) ^ ROR(v[4], 11) ^ ROR(v[4], 25)) + ((v[4] & v[5]) ^ (~v[4] & v[6])) + K[i] + w[i];
    t2 = (ROR(v[0], 2) ^ ROR(v[0], 13) ^ ROR(v[0], 22)) + ((v[0] & v[1]) ^ (v[0] & v[2]) ^ (v[1] & v[2]));
    memmove(v + 1, v, 7 * sizeof v[0]);
    v[4] += t1;
    v[0] = t1 + t2;
  }
  for (i = 0; i < 8; i++) s->h[i] += v[i];
}

static void sha_init(sha_t *s) {
  static const uint32_t H[8] = { 0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19 };
  memcpy(s->h, H, sizeof H);
  s->n = 0;
}

static void sha_add(sha_t *s, const void *d, size_t l) {
  const uint8_t *p = d;
  while (l--) {
    s->b[s->n++ % 64] = *p++;
    if (s->n % 64 == 0) sha_block(s, s->b);
  }
}

static void sha_end(sha_t *s, uint8_t out[32]) {
  uint64_t bits = s->n * 8;
  uint8_t c = 0x80, len[8];
  int i;
  sha_add(s, &c, 1);
  c = 0;
  while (s->n % 64 != 56) sha_add(s, &c, 1);
  for (i = 0; i < 8; i++) len[i] = (uint8_t)(bits >> (56 - 8 * i));
  sha_add(s, len, 8);
  for (i = 0; i < 32; i++) out[i] = (uint8_t)(s->h[i / 4] >> (24 - 8 * (i % 4)));
}

/* HMAC with the PIN as key over label + both nonces + extra */
static void mac(const char *pin, const char *label, const uint8_t *nc, const uint8_t *ns, const uint8_t *extra, size_t el, uint8_t out[32]) {
  uint8_t k[64], in[32];
  sha_t s;
  size_t l = strlen(pin);
  int i;
  memset(k, 0, sizeof k);
  memcpy(k, pin, l > 64 ? 64 : l);
  for (i = 0; i < 64; i++) k[i] ^= 0x36;
  sha_init(&s); sha_add(&s, k, 64); sha_add(&s, label, strlen(label)); sha_add(&s, nc, 16); sha_add(&s, ns, 16);
  if (el) sha_add(&s, extra, el);
  sha_end(&s, in);
  for (i = 0; i < 64; i++) k[i] ^= 0x36 ^ 0x5c;
  sha_init(&s); sha_add(&s, k, 64); sha_add(&s, in, 32); sha_end(&s, out);
}

/* ---- files ---- */

static void hex(const uint8_t *b, int n, char *out) {
  int i;
  for (i = 0; i < n; i++) sprintf(out + 2 * i, "%02x", b[i]);
  out[2 * n] = 0;
}

static int unhex(const char *s, uint8_t *out, int n) {
  int i;
  unsigned v;
  if (strlen(s) != (size_t)(2 * n) || strspn(s, "0123456789abcdef") != (size_t)(2 * n)) return -1;
  for (i = 0; i < n; i++) { sscanf(s + 2 * i, "%2x", &v); out[i] = (uint8_t)v; }
  return 0;
}

static int rnd(uint8_t *b, size_t n) {
  int fd = open("/dev/urandom", O_RDONLY);
  ssize_t r = fd < 0 ? -1 : read(fd, b, n);
  if (fd >= 0) close(fd);
  return r == (ssize_t)n ? 0 : -1;
}

static void path(char *out, size_t sz, const char *dir, const char *name) { snprintf(out, sz, "%s/%s", dir, name); }

static int read_line(const char *dir, const char *name, char *out, size_t sz) {
  char p[512];
  FILE *f;
  path(p, sizeof p, dir, name);
  out[0] = 0;
  f = fopen(p, "r");
  if (!f) return -1;
  if (!fgets(out, (int)sz, f)) out[0] = 0;
  fclose(f);
  out[strcspn(out, "\r\n")] = 0;
  return out[0] ? 0 : -1;
}

/* written through a temporary name: a lost connection or power never leaves half a file */
static int write_line(const char *dir, const char *name, const char *val) {
  char p[512], t[520];
  int fd, ok;
  path(p, sizeof p, dir, name);
  snprintf(t, sizeof t, "%s.new", p);
  fd = open(t, O_WRONLY | O_CREAT | O_TRUNC, 0600);
  if (fd < 0) return -1;
  ok = write(fd, val, strlen(val)) == (ssize_t)strlen(val) && write(fd, "\n", 1) == 1 && fsync(fd) == 0;
  close(fd);
  return ok && rename(t, p) == 0 ? 0 : -1;
}

static int load_key(uint8_t key[32]) {
  char h[80];
  return read_line(DIR_, "key", h, sizeof h) == 0 && unhex(h, key, 32) == 0 ? 0 : -1;
}

static void group_id(char out[9]) {
  uint8_t key[32], d[32];
  sha_t s;
  if (load_key(key) != 0) { strcpy(out, "-"); return; }
  sha_init(&s); sha_add(&s, key, 32); sha_end(&s, d);
  hex(d, 4, out);
}

static void device_id(char out[17]) {
  uint8_t b[8];
  char h[32];
  if (read_line(DIR_, "id", h, sizeof h) == 0 && strlen(h) == 16) { memcpy(out, h, 17); return; }
  if (rnd(b, 8) != 0) memset(b, 0, 8);
  hex(b, 8, out);
  write_line(DIR_, "id", out);
}

static long age(const char *dir, const char *name) {
  char p[512];
  struct stat st;
  path(p, sizeof p, dir, name);
  return stat(p, &st) == 0 ? (long)(time(NULL) - st.st_mtime) : -1;
}

/* a device name goes into "peer=IP|GID|NAME" lines: no control characters and no "|" */
static void clean_name(char *s) {
  for (; *s; s++) if ((unsigned char)*s < 32 || *s == '|') *s = ' ';
}

/* ---- group list ---- */

/* Puts id into the list file dir/file (lines "ID|NAME" or "ID"), or takes it out when line is NULL. Written through a
 * temporary name with the pid in it: the server and a scan may write at the same time. */
static void list_set(const char *dir, const char *file, const char *id, const char *line) {
  char p[512], t[560], buf[MEMBERS_MAX][128], l[128];
  int n = 0, i;
  FILE *f;
  path(p, sizeof p, dir, file);
  snprintf(t, sizeof t, "%s.%ld", p, (long)getpid());
  f = fopen(p, "r");
  if (f) {
    while (n < MEMBERS_MAX && fgets(l, sizeof l, f)) {
      l[strcspn(l, "\r\n")] = 0;
      if (!l[0] || (!strncmp(l, id, 16) && (l[16] == '|' || l[16] == 0))) continue;
      strcpy(buf[n++], l);
    }
    fclose(f);
  }
  if (line && n < MEMBERS_MAX) snprintf(buf[n++], sizeof buf[0], "%s", line);
  f = fopen(t, "w");
  if (!f) return;
  for (i = 0; i < n; i++) fprintf(f, "%s\n", buf[i]);
  if (fclose(f) == 0) rename(t, p); else unlink(t);
}

static void member_add(const char *id, const char *name) {
  char l[128];
  snprintf(l, sizeof l, "%s|%s", id, name);
  list_set(DIR_, "members", id, l);
  list_set(RUN_, "online", id, id);
}

static void forget_members(void) {
  char p[512];
  path(p, sizeof p, DIR_, "members");
  unlink(p);
  path(p, sizeof p, RUN_, "online");
  unlink(p);
}

/* ---- sockets ---- */

static void timeouts(int fd) {
  struct timeval tv = { 5, 0 };
  setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
  setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof tv);
}

static int put_line(int fd, const char *s) {
  char b[256];
  int n = snprintf(b, sizeof b, "%s\n", s);
  return send(fd, b, (size_t)n, MSG_NOSIGNAL) == n ? 0 : -1;
}

static int get_line(int fd, char *out, size_t sz) {
  size_t o = 0;
  char c;
  while (o + 1 < sz) {
    if (recv(fd, &c, 1, 0) != 1) return -1;
    if (c == '\n') { out[o] = 0; return 0; }
    out[o++] = c;
  }
  return -1;
}

static int bind_port(int type, int port) {
  struct sockaddr_in a;
  int fd = socket(AF_INET, type, 0), one = 1;
  if (fd < 0) return -1;
  setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
  memset(&a, 0, sizeof a);
  a.sin_family = AF_INET;
  a.sin_port = htons((unsigned short)port);
  a.sin_addr.s_addr = htonl(INADDR_ANY);
  if (bind(fd, (struct sockaddr *)&a, sizeof a) != 0) { close(fd); return -1; }
  return fd;
}

#include "ksync_data.h"

/* ---- serve ---- */

static void answer_who(int us) {
  char m[256], r[256], id[17], gid[9], peer[17], pgid[9], pname[NAME_MAX_ + 1];
  int k, off = 0;
  static char last[17];
  struct sockaddr_in from;
  socklen_t fl = sizeof from;
  ssize_t n = recvfrom(us, m, sizeof m - 1, 0, (struct sockaddr *)&from, &fl);
  if (n <= 0) return;
  m[n] = 0;
  k = sscanf(m, MAGIC " WHO %16s %8s %n", peer, pgid, &off);
  if (k < 1) return;
  device_id(id);
  if (!strcmp(peer, id)) return;
  group_id(gid);
  if (k == 2 && off) {   /* the asking device: kept when it is in this group, so both sides learn each other */
    snprintf(pname, sizeof pname, "%s", m + off);
    clean_name(pname);
    if (gid[0] != '-' && !strcmp(pgid, gid)) member_add(peer, pname);
    else list_set(DIR_, "members", peer, NULL);
    if (strcmp(last, peer)) {   /* one scan sends several packets: logged once per device */
      strcpy(last, peer);
      fprintf(stderr, "ksync: asked by a device, %s group\n", !strcmp(pgid, gid) ? "same" : "other");
    }
  }
  snprintf(r, sizeof r, MAGIC " HERE %s %s %s", id, gid, NAME);
  sendto(us, r, strlen(r), 0, (struct sockaddr *)&from, fl);
}

static void answer_join(int c) {
  static char last_pin[16];
  static int fails;
  char line[256], pin[16], h1[65], h2[65], p[512], nch[33], peer[17], pname[NAME_MAX_ + 1], id[17];
  uint8_t nc[16], ns[16], want[32], got[32], key[32], enc[32];
  long a;
  int i, off = 0;
  timeouts(c);
  if (get_line(c, line, sizeof line) != 0) return;
  if (!strncmp(line, "SYNC ", 5)) { answer_sync(c, line); return; }
  if (sscanf(line, "JOIN %32s %16s %n", nch, peer, &off) < 2 || !off || unhex(nch, nc, 16) != 0) return;
  snprintf(pname, sizeof pname, "%s", line + off);
  clean_name(pname);
  a = age(RUN_, "pin");
  if (a < 0 || a > PIN_TTL || read_line(RUN_, "pin", pin, sizeof pin) != 0 || load_key(key) != 0) { put_line(c, "ERR expired"); return; }
  if (strncmp(pin, last_pin, sizeof last_pin - 1)) { snprintf(last_pin, sizeof last_pin, "%s", pin); fails = 0; }
  if (rnd(ns, 16) != 0) return;
  hex(ns, 16, h1);
  snprintf(line, sizeof line, "NONCE %s", h1);
  if (put_line(c, line) != 0) return;
  if (get_line(c, line, sizeof line) != 0 || strncmp(line, "PROOF ", 6) || unhex(line + 6, got, 32) != 0) return;
  mac(pin, "join", nc, ns, NULL, 0, want);
  path(p, sizeof p, RUN_, "pin");
  if (memcmp(got, want, 32)) {
    if (++fails >= PIN_TRIES) unlink(p);
    put_line(c, "ERR badpin");
    return;
  }
  mac(pin, "key", nc, ns, NULL, 0, enc);
  for (i = 0; i < 32; i++) enc[i] ^= key[i];
  mac(pin, "mac", nc, ns, enc, 32, want);
  hex(enc, 32, h1);
  hex(want, 32, h2);
  device_id(id);
  snprintf(line, sizeof line, "KEY %s %s %s %s", h1, h2, id, NAME);
  if (put_line(c, line) != 0) return;
  unlink(p);   /* one PIN adds one device */
  member_add(peer, pname);
  fprintf(stderr, "ksync: a device joined\n");
}

static int do_serve(void) {
  int ts = bind_port(SOCK_STREAM, PORT), us = bind_port(SOCK_DGRAM, PORT);
  if (ts < 0 || us < 0 || listen(ts, 4) != 0) { fprintf(stderr, "ksync: port %d is in use\n", PORT); return 1; }
  for (;;) {
    struct pollfd p[2] = { { ts, POLLIN, 0 }, { us, POLLIN, 0 } };
    long a;
    if (poll(p, 2, 2000) > 0) {
      if (p[1].revents & POLLIN) answer_who(us);
      if (p[0].revents & POLLIN) {
        int c = accept(ts, NULL, NULL);
        if (c >= 0) { answer_join(c); close(c); }
      }
    }
    a = age(RUN_, "alive");
    if (a < 0 || a > ALIVE_TTL) return 0;
  }
}

/* ---- scan ---- */

static void send_who(int us, const char *msg) {
  struct ifaddrs *list, *i;
  struct sockaddr_in a;
  memset(&a, 0, sizeof a);
  a.sin_family = AF_INET;
  a.sin_port = htons(PORT);
  a.sin_addr.s_addr = htonl(INADDR_BROADCAST);
  sendto(us, msg, strlen(msg), 0, (struct sockaddr *)&a, sizeof a);
  if (getifaddrs(&list) != 0) return;
  for (i = list; i; i = i->ifa_next) {
    if (!i->ifa_addr || i->ifa_addr->sa_family != AF_INET || !(i->ifa_flags & IFF_BROADCAST) || !i->ifa_broadaddr) continue;
    a.sin_addr = ((struct sockaddr_in *)i->ifa_broadaddr)->sin_addr;
    sendto(us, msg, strlen(msg), 0, (struct sockaddr *)&a, sizeof a);
  }
  freeifaddrs(list);
}

static long long now_ms(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return (long long)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

static char mate_ip[MEMBERS_MAX][INET_ADDRSTRLEN];   /* devices of the group found by the last scan */
static int mates;

static int do_scan(FILE *out) {
  int us = bind_port(SOCK_DGRAM, REPLY_PORT), one = 1, n = 0, sent = 0, i;
  char id[17], msg[256], seen[32][17], mine[9], online[512];
  long long t0 = now_ms(), el;
  if (us < 0) return 1;
  setsockopt(us, SOL_SOCKET, SO_BROADCAST, &one, sizeof one);
  device_id(id);
  group_id(mine);
  path(online, sizeof online, RUN_, "online");
  unlink(online);
  mates = 0;
  snprintf(msg, sizeof msg, MAGIC " WHO %s %s %s", id, mine, NAME);
  while ((el = now_ms() - t0) < 3000) {
    struct pollfd p = { us, POLLIN, 0 };
    char r[256], pid[17], gid[9];
    struct sockaddr_in from;
    socklen_t fl = sizeof from;
    ssize_t len;
    int off = 0;
    if (sent < 3 && el >= sent * 1000) { send_who(us, msg); sent++; }
    if (poll(&p, 1, 200) <= 0) continue;
    len = recvfrom(us, r, sizeof r - 1, 0, (struct sockaddr *)&from, &fl);
    if (len <= 0) continue;
    r[len] = 0;
    if (sscanf(r, MAGIC " HERE %16s %8s %n", pid, gid, &off) < 2 || !off || !strcmp(pid, id)) continue;
    for (i = 0; i < n && strcmp(seen[i], pid); i++) {}
    if (i < n || n >= 32) continue;
    strcpy(seen[n++], pid);
    clean_name(r + off);
    if (strlen(r + off) > NAME_MAX_) r[off + NAME_MAX_] = 0;
    if (mine[0] != '-' && !strcmp(gid, mine)) {
      member_add(pid, r + off);
      if (mates < MEMBERS_MAX) snprintf(mate_ip[mates++], sizeof mate_ip[0], "%s", inet_ntoa(from.sin_addr));
    } else list_set(DIR_, "members", pid, NULL);   /* it left the group or joined another one */
    if (out) fprintf(out, "peer=%s|%s|%s\n", inet_ntoa(from.sin_addr), gid, r + off);
  }
  close(us);
  fprintf(stderr, "ksync: scan found %d device(s)\n", n);
  return 0;
}

/* ---- join ---- */

static int dial(const char *ip) {
  struct sockaddr_in a;
  int fd, fl, err = 0;
  socklen_t el = sizeof err;
  struct pollfd p;
  memset(&a, 0, sizeof a);
  a.sin_family = AF_INET;
  a.sin_port = htons(PORT);
  if (inet_pton(AF_INET, ip, &a.sin_addr) != 1) return -1;
  fd = socket(AF_INET, SOCK_STREAM, 0);
  if (fd < 0) return -1;
  fl = fcntl(fd, F_GETFL, 0);
  fcntl(fd, F_SETFL, fl | O_NONBLOCK);
  connect(fd, (struct sockaddr *)&a, sizeof a);
  p.fd = fd; p.events = POLLOUT;
  if (poll(&p, 1, 4000) <= 0 || getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &el) != 0 || err) { close(fd); return -1; }
  fcntl(fd, F_SETFL, fl);
  timeouts(fd);
  return fd;
}

static int do_join(const char *ip, const char *pin) {
  char line[256], h[65], h1[65], h2[65], id[17], peer[17], pname[NAME_MAX_ + 1], old[9], now[9];
  uint8_t nc[16], ns[16], m[32], enc[32], got[32], key[32];
  int fd, i, off = 0;
  if (rnd(nc, 16) != 0 || (fd = dial(ip)) < 0) return 5;
  hex(nc, 16, h);
  device_id(id);
  snprintf(line, sizeof line, "JOIN %s %s %s", h, id, NAME);
  if (put_line(fd, line) != 0 || get_line(fd, line, sizeof line) != 0) return 5;
  if (!strcmp(line, "ERR expired")) return 4;
  if (strncmp(line, "NONCE ", 6) || unhex(line + 6, ns, 16) != 0) return 5;
  mac(pin, "join", nc, ns, NULL, 0, m);
  hex(m, 32, h);
  snprintf(line, sizeof line, "PROOF %s", h);
  if (put_line(fd, line) != 0 || get_line(fd, line, sizeof line) != 0) return 5;
  if (!strcmp(line, "ERR badpin")) return 3;
  if (sscanf(line, "KEY %64s %64s %16s %n", h1, h2, peer, &off) < 3 || !off || unhex(h1, enc, 32) != 0 || unhex(h2, got, 32) != 0) return 5;
  mac(pin, "mac", nc, ns, enc, 32, m);
  if (memcmp(m, got, 32)) return 3;
  mac(pin, "key", nc, ns, NULL, 0, key);
  for (i = 0; i < 32; i++) key[i] ^= enc[i];
  hex(key, 32, h);
  close(fd);
  snprintf(pname, sizeof pname, "%s", line + off);
  clean_name(pname);
  group_id(old);
  if (write_line(DIR_, "key", h) != 0) return 1;
  group_id(now);
  if (strcmp(old, now)) forget_members();   /* another group: the old list does not count */
  member_add(peer, pname);
  fprintf(stderr, "ksync: joined a group\n");
  return 0;
}

static int do_sync(void) {
  int i, ok = 0, rc = 6;
  if (do_scan(NULL) != 0) return 5;
  for (i = 0; i < mates; i++) {
    int r = sync_with(mate_ip[i]);
    if (r == 0) ok++;
    else if (rc != 7) rc = r == 7 ? 7 : 5;
  }
  fprintf(stderr, "ksync: synced with %d of %d device(s)\n", ok, mates);
  return rc == 7 ? 7 : ok ? 0 : rc;
}

static int do_pin(void) {
  uint8_t b[32];
  char h[65], pin[8];
  uint32_t v;
  if (load_key(b) != 0) {
    forget_members();
    if (rnd(b, 32) != 0) return 1;
    hex(b, 32, h);
    if (write_line(DIR_, "key", h) != 0) return 1;
  }
  if (rnd((uint8_t *)&v, sizeof v) != 0) return 1;
  snprintf(pin, sizeof pin, "%06u", (unsigned)(v % 1000000u));
  return write_line(RUN_, "pin", pin) == 0 ? 0 : 1;
}

int main(int argc, char **argv) {
  const char *cmd = argc > 1 ? argv[1] : "";
  char gid[9];
  static char name[NAME_MAX_ + 1];
  int i = 2;
  for (; i + 1 < argc && !strncmp(argv[i], "--", 2); i += 2) {
    if (!strcmp(argv[i], "--dir")) DIR_ = argv[i + 1];
    else if (!strcmp(argv[i], "--run")) RUN_ = argv[i + 1];
    else if (!strcmp(argv[i], "--name")) NAME = argv[i + 1];
    else if (!strcmp(argv[i], "--root")) ROOT_ = argv[i + 1];
  }
  snprintf(name, sizeof name, "%s", NAME);
  clean_name(name);
  NAME = name;
  signal(SIGPIPE, SIG_IGN);
  if (DIR_ && RUN_ && !strcmp(cmd, "serve")) return do_serve();
  if (DIR_ && RUN_ && !strcmp(cmd, "scan")) return do_scan(stdout);
  if (DIR_ && RUN_ && ROOT_ && !strcmp(cmd, "sync")) return do_sync();
  if (DIR_ && RUN_ && !strcmp(cmd, "join") && i + 1 < argc) return do_join(argv[i], argv[i + 1]);
  if (DIR_ && RUN_ && !strcmp(cmd, "pin")) return do_pin();
  if (DIR_ && !strcmp(cmd, "gid")) { group_id(gid); puts(gid); return 0; }
  fprintf(stderr, "usage: ksync serve|scan|join|pin|gid|sync --dir D [--run R] [--name TEXT] [--root S] [IP PIN]\n");
  return 2;
}
