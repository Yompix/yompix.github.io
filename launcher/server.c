/* TRIGGERLINE — tiny local server inside the launcher (portable C: Windows Winsock or POSIX for tests).
   1) Local page server on 127.0.0.1: serves the game page (GET /) and the control channel (WebSocket /ctl).
      The control channel accepts only the game page itself (Origin check), so other web pages can't use it.
   2) Room server (only while a room is open) on the LAN: friends connect with WebSocket /?k=SECRET.
      Only private network addresses, a secret key, at most 15 friends, failed tries are limited per address.
   Messages are relayed: friend -> page as "from|id|text", page -> friends with "to|id|text" (id 0 = everyone).
   The server never reads or changes game data: the host's game page decides everything. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <time.h>
#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
typedef SOCKET sock_t;
#define BADSOCK INVALID_SOCKET
#define closesock closesocket
#define SOCKERR WSAGetLastError()
#define WOULDBLOCK(e) ((e) == WSAEWOULDBLOCK)
static void nonblock(sock_t s) { u_long on = 1; ioctlsocket(s, FIONBIO, &on); }
#else
#include <sys/socket.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <arpa/inet.h>
#include <unistd.h>
#include <fcntl.h>
#include <errno.h>
#include <netdb.h>
#include <sys/select.h>
typedef int sock_t;
#define BADSOCK (-1)
#define closesock close
#define SOCKERR errno
#define WOULDBLOCK(e) ((e) == EAGAIN || (e) == EWOULDBLOCK)
static void nonblock(sock_t s) { fcntl(s, F_SETFL, fcntl(s, F_GETFL, 0) | O_NONBLOCK); }
#endif

#define TL_LOCAL_PORT0 27150   /* page server tries 27150..27159 on 127.0.0.1 */
#define TL_ROOM_PORT0 27115    /* room server tries 27115..27122 on the LAN (index goes into the room ID) */
#define MAXC 40
#define MAX_FRIENDS 15
#define IN_MAX_LOCAL (1 << 20)      /* page may send big snapshots */
#define IN_MAX_FRIEND (32 << 10)    /* friends send small inputs */
#define OUT_MAX (8 << 20)           /* a friend that can't keep up is dropped */

enum { K_FREE, K_HTTP, K_CTL, K_FRIEND };
typedef struct {
  sock_t s; int kind; int room; uint32_t ip; int id;
  unsigned char *in; size_t inLen, inCap;
  unsigned char *out; size_t outLen, outOff, outCap;
  const unsigned char *body; size_t bodyLen, bodyOff; /* static page being sent */
  unsigned char *msg; size_t msgLen; int msgOp; /* fragmented message being assembled */
  int closing; time_t born;
} Conn;

static Conn C[MAXC];
static sock_t LS = BADSOCK, RS = BADSOCK; /* local listener, room listener */
static int localPort = 0, roomPortIdx = -1, nextFriend = 1;
static uint32_t roomSecret = 0, roomIp = 0;
static const unsigned char *PAGE = NULL; static size_t PAGE_LEN = 0;
static int wantExit = 0;
static char VERSION_STR[32] = "0.1.0";
static struct { uint32_t ip; int fails; time_t first, banUntil; } FAIL[64];

/* ---------- SHA-1 + base64 (for the WebSocket handshake) ---------- */
typedef struct { uint32_t h[5]; uint64_t n; unsigned char b[64]; size_t bl; } sha1;
#define ROL(v, s) (((v) << (s)) | ((v) >> (32 - (s))))
static void sha1_blk(sha1 *c, const unsigned char *p) {
  uint32_t w[80], a, b, cc, d, e, t; int i;
  for (i = 0; i < 16; i++) w[i] = (uint32_t)p[i * 4] << 24 | (uint32_t)p[i * 4 + 1] << 16 | (uint32_t)p[i * 4 + 2] << 8 | p[i * 4 + 3];
  for (i = 16; i < 80; i++) w[i] = ROL(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
  a = c->h[0]; b = c->h[1]; cc = c->h[2]; d = c->h[3]; e = c->h[4];
  for (i = 0; i < 80; i++) {
    uint32_t f, k;
    if (i < 20) { f = (b & cc) | (~b & d); k = 0x5A827999; } else if (i < 40) { f = b ^ cc ^ d; k = 0x6ED9EBA1; }
    else if (i < 60) { f = (b & cc) | (b & d) | (cc & d); k = 0x8F1BBCDC; } else { f = b ^ cc ^ d; k = 0xCA62C1D6; }
    t = ROL(a, 5) + f + e + k + w[i]; e = d; d = cc; cc = ROL(b, 30); b = a; a = t;
  }
  c->h[0] += a; c->h[1] += b; c->h[2] += cc; c->h[3] += d; c->h[4] += e;
}
static void sha1_init(sha1 *c) { c->h[0] = 0x67452301; c->h[1] = 0xEFCDAB89; c->h[2] = 0x98BADCFE; c->h[3] = 0x10325476; c->h[4] = 0xC3D2E1F0; c->n = 0; c->bl = 0; }
static void sha1_add(sha1 *c, const void *d, size_t n) { const unsigned char *p = d; c->n += n; while (n--) { c->b[c->bl++] = *p++; if (c->bl == 64) { sha1_blk(c, c->b); c->bl = 0; } } }
static void sha1_end(sha1 *c, unsigned char out[20]) {
  uint64_t bits = c->n * 8; unsigned char pad = 0x80, z = 0; int i;
  sha1_add(c, &pad, 1); while (c->bl != 56) sha1_add(c, &z, 1);
  unsigned char L[8]; for (i = 0; i < 8; i++) L[i] = (unsigned char)(bits >> (56 - i * 8)); sha1_add(c, L, 8);
  for (i = 0; i < 20; i++) out[i] = (unsigned char)(c->h[i / 4] >> (24 - (i % 4) * 8));
}
static void b64(const unsigned char *in, size_t n, char *out) {
  static const char *T = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; size_t i, o = 0;
  for (i = 0; i + 2 < n; i += 3) { uint32_t v = in[i] << 16 | in[i + 1] << 8 | in[i + 2]; out[o++] = T[v >> 18]; out[o++] = T[(v >> 12) & 63]; out[o++] = T[(v >> 6) & 63]; out[o++] = T[v & 63]; }
  if (n - i == 1) { uint32_t v = in[i] << 16; out[o++] = T[v >> 18]; out[o++] = T[(v >> 12) & 63]; out[o++] = '='; out[o++] = '='; }
  else if (n - i == 2) { uint32_t v = in[i] << 16 | in[i + 1] << 8; out[o++] = T[v >> 18]; out[o++] = T[(v >> 12) & 63]; out[o++] = T[(v >> 6) & 63]; out[o++] = '='; }
  out[o] = 0;
}

/* ---------- random numbers from the system ---------- */
#ifdef _WIN32
typedef BOOLEAN (WINAPI *RtlGenRandomFn)(PVOID, ULONG);
static uint32_t rnd32(void) {
  static RtlGenRandomFn f = NULL; uint32_t v = 0;
  if (!f) { HMODULE h = LoadLibraryW(L"advapi32.dll"); if (h) f = (RtlGenRandomFn)(void *)GetProcAddress(h, "SystemFunction036"); }
  if (!f || !f(&v, sizeof v)) { LARGE_INTEGER q; QueryPerformanceCounter(&q); v = (uint32_t)q.QuadPart ^ (uint32_t)GetTickCount() * 2654435761u; }
  return v;
}
#else
static uint32_t rnd32(void) { uint32_t v = 0; FILE *f = fopen("/dev/urandom", "rb"); if (f) { if (fread(&v, 1, 4, f) != 4) v = (uint32_t)time(NULL); fclose(f); } return v; }
#endif

/* ---------- addresses ---------- */
static int isPrivate(uint32_t ip) { /* ip in host order */
  return (ip >> 24) == 10 || (ip >> 20) == (172 << 4 | 1) || (ip >> 16) == (192 << 8 | 168) || (ip >> 22) == (100 << 2 | 1) ||
         (ip >> 16) == (169 << 8 | 254) || (ip >> 24) == 127 || (ip >> 24) == 25 || (ip >> 24) == 26 || (ip >> 8) == (192u << 16 | 2); /* 192.0.2.0/24: reserved test range */
}
/* the LAN address other computers reach us at: the one used for the default route */
static uint32_t lanIp(void) {
  uint32_t best = 0; sock_t u = socket(AF_INET, SOCK_DGRAM, 0);
  if (u != BADSOCK) {
    struct sockaddr_in a; memset(&a, 0, sizeof a); a.sin_family = AF_INET; a.sin_port = htons(53); a.sin_addr.s_addr = htonl(0x08080808); /* no packet is sent */
    if (connect(u, (struct sockaddr *)&a, sizeof a) == 0) { struct sockaddr_in me; socklen_t l = sizeof me; if (getsockname(u, (struct sockaddr *)&me, &l) == 0) best = ntohl(me.sin_addr.s_addr); }
    closesock(u);
  }
  if (best && isPrivate(best) && (best >> 24) != 127) return best;
  /* no default route (Wi-Fi without internet): take the first private address of this computer */
  char hn[256]; struct addrinfo hint, *res = NULL, *p; memset(&hint, 0, sizeof hint); hint.ai_family = AF_INET;
  if (gethostname(hn, sizeof hn) == 0 && getaddrinfo(hn, NULL, &hint, &res) == 0) {
    for (p = res; p; p = p->ai_next) { uint32_t ip = ntohl(((struct sockaddr_in *)p->ai_addr)->sin_addr.s_addr); if (isPrivate(ip) && (ip >> 24) != 127) { best = ip; break; } }
    freeaddrinfo(res);
  }
  return best && isPrivate(best) && (best >> 24) != 127 ? best : 0;
}
static int banned(uint32_t ip) { time_t now = time(NULL); for (int i = 0; i < 64; i++) if (FAIL[i].ip == ip && FAIL[i].banUntil > now) return 1; return 0; }
static void failed(uint32_t ip) {
  time_t now = time(NULL); int slot = -1, old = 0;
  for (int i = 0; i < 64; i++) { if (FAIL[i].ip == ip) { slot = i; break; } if (FAIL[i].first < FAIL[old].first) old = i; }
  if (slot < 0) { slot = old; FAIL[slot].ip = ip; FAIL[slot].fails = 0; FAIL[slot].first = now; FAIL[slot].banUntil = 0; }
  if (now - FAIL[slot].first > 60) { FAIL[slot].fails = 0; FAIL[slot].first = now; }
  if (++FAIL[slot].fails >= 5) FAIL[slot].banUntil = now + 60;
}

/* ---------- connections ---------- */
static void dropConn(Conn *c);
static int grow(unsigned char **b, size_t *cap, size_t need) {
  if (need <= *cap) return 1;
  size_t n = *cap ? *cap : 4096; while (n < need) n *= 2;
  unsigned char *p = realloc(*b, n); if (!p) return 0; *b = p; *cap = n; return 1;
}
static void queue(Conn *c, const void *d, size_t n) {
  if (c->closing) return;
  if (c->outLen - c->outOff + n > OUT_MAX) { c->closing = 2; return; }
  if (c->outOff && c->outOff == c->outLen) c->outOff = c->outLen = 0;
  if (c->outOff > (1 << 20)) { memmove(c->out, c->out + c->outOff, c->outLen - c->outOff); c->outLen -= c->outOff; c->outOff = 0; }
  if (!grow(&c->out, &c->outCap, c->outLen + n)) { c->closing = 2; return; }
  memcpy(c->out + c->outLen, d, n); c->outLen += n;
}
static void wsSend(Conn *c, int op, const void *d, size_t n) {
  unsigned char h[10]; size_t hl = 2; h[0] = (unsigned char)(0x80 | op);
  if (n < 126) h[1] = (unsigned char)n; else if (n < 65536) { h[1] = 126; h[2] = (unsigned char)(n >> 8); h[3] = (unsigned char)n; hl = 4; }
  else { h[1] = 127; for (int i = 0; i < 8; i++) h[2 + i] = (unsigned char)((uint64_t)n >> (56 - i * 8)); hl = 10; }
  queue(c, h, hl); queue(c, d, n);
}
static void wsText(Conn *c, const char *s) { wsSend(c, 1, s, strlen(s)); }
static Conn *ctl(void) { for (int i = 0; i < MAXC; i++) if (C[i].kind == K_CTL && !C[i].closing) return &C[i]; return NULL; }
static int friends(void) { int n = 0; for (int i = 0; i < MAXC; i++) if (C[i].kind == K_FRIEND && !C[i].closing) n++; return n; }

static void closeRoom(void) {
  for (int i = 0; i < MAXC; i++) if (C[i].s != BADSOCK && C[i].room) { if (C[i].kind == K_FRIEND) { unsigned char cl[2] = { 0x0F, 0xA0 }; wsSend(&C[i], 8, cl, 2); C[i].closing = 1; } else dropConn(&C[i]); }
  if (RS != BADSOCK) { closesock(RS); RS = BADSOCK; }
  roomPortIdx = -1; roomSecret = 0;
}
static int openRoom(void) {
  closeRoom();
  roomIp = lanIp(); if (!roomIp) return -1;
  for (int k = 0; k < 8; k++) {
    sock_t s = socket(AF_INET, SOCK_STREAM, 0); if (s == BADSOCK) return -2;
    struct sockaddr_in a; memset(&a, 0, sizeof a); a.sin_family = AF_INET; a.sin_port = htons((unsigned short)(TL_ROOM_PORT0 + k)); a.sin_addr.s_addr = htonl(INADDR_ANY);
#ifdef _WIN32
    BOOL ex = TRUE; setsockopt(s, SOL_SOCKET, SO_EXCLUSIVEADDRUSE, (const char *)&ex, sizeof ex);
#endif
    if (bind(s, (struct sockaddr *)&a, sizeof a) == 0 && listen(s, 16) == 0) { nonblock(s); RS = s; roomPortIdx = k; break; }
    closesock(s);
  }
  if (RS == BADSOCK) return -3;
  roomSecret = rnd32() & 0x3FFFFFFF; if (!roomSecret) roomSecret = 1;
  nextFriend = 1;
  return 0;
}

static void dropConn(Conn *c) {
  if (c->s == BADSOCK) return;
  if (c->kind == K_FRIEND) { Conn *p = ctl(); if (p) { char m[32]; snprintf(m, sizeof m, "leave|%d", c->id); wsText(p, m); } }
  if (c->kind == K_CTL) closeRoom(); /* page closed or reloaded: the room ends with it */
  closesock(c->s); free(c->in); free(c->out); free(c->msg);
  memset(c, 0, sizeof *c); c->s = BADSOCK; c->kind = K_FREE;
}

static const char *hdr(const char *req, const char *name, char *out, size_t cap) {
  size_t nl = strlen(name); const char *p = req;
  while ((p = strstr(p, "\r\n")) != NULL) {
    p += 2; if (!*p || (p[0] == '\r' && p[1] == '\n')) break;
#ifdef _WIN32
    if (_strnicmp(p, name, nl) == 0 && p[nl] == ':') {
#else
    if (strncasecmp(p, name, nl) == 0 && p[nl] == ':') {
#endif
      p += nl + 1; while (*p == ' ') p++; size_t i = 0; while (p[i] && p[i] != '\r' && i + 1 < cap) { out[i] = p[i]; i++; } out[i] = 0; return out;
    }
  }
  return NULL;
}
static void httpReply(Conn *c, const char *status, const char *type, const char *extra, size_t bodyLen) {
  char h[512]; int n = snprintf(h, sizeof h, "HTTP/1.1 %s\r\nContent-Type: %s\r\nContent-Length: %lu\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n%s\r\n", status, type, (unsigned long)bodyLen, extra ? extra : "");
  queue(c, h, (size_t)n);
}
static void notFound(Conn *c) { httpReply(c, "404 Not Found", "text/plain", NULL, 9); queue(c, "not found", 9); c->closing = 1; }

static int upgrade(Conn *c, const char *req) {
  char key[128], up[64], ver[16];
  if (!hdr(req, "Upgrade", up, sizeof up) || !hdr(req, "Sec-WebSocket-Key", key, sizeof key) || !hdr(req, "Sec-WebSocket-Version", ver, sizeof ver)) return 0;
  char cat[200]; snprintf(cat, sizeof cat, "%s258EAFA5-E914-47DA-95CA-C5AB0DC85B11", key);
  unsigned char dg[20]; sha1 s; sha1_init(&s); sha1_add(&s, cat, strlen(cat)); sha1_end(&s, dg);
  char acc[40]; b64(dg, 20, acc);
  char h[256]; int n = snprintf(h, sizeof h, "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: %s\r\n\r\n", acc);
  queue(c, h, (size_t)n); return 1;
}

/* a full HTTP request arrived */
static void onRequest(Conn *c, char *req) {
  char path[256] = { 0 }; if (sscanf(req, "GET %255s HTTP/1.", path) != 1) { notFound(c); return; }
  if (!c->room) {
    /* local page server: only our own page may use it (blocks other sites and DNS tricks) */
    char *qm = strchr(path, '?'); if (qm) *qm = 0; /* "/?diag=menu" is the page too */
    char host[128], origin[160], want[64];
    snprintf(want, sizeof want, "127.0.0.1:%d", localPort);
    if (!hdr(req, "Host", host, sizeof host) || strcmp(host, want) != 0) { notFound(c); return; }
    if (strcmp(path, "/") == 0 || strcmp(path, "/index.html") == 0) {
      httpReply(c, "200 OK", "text/html; charset=utf-8", "Content-Security-Policy: frame-ancestors 'none'\r\n", PAGE_LEN);
      c->body = PAGE; c->bodyLen = PAGE_LEN; c->bodyOff = 0; c->closing = 1; return;
    }
    if (strcmp(path, "/ctl") == 0) {
      char wantO[64]; snprintf(wantO, sizeof wantO, "http://127.0.0.1:%d", localPort);
      if (!hdr(req, "Origin", origin, sizeof origin) || strcmp(origin, wantO) != 0) { notFound(c); return; }
      Conn *old = ctl(); if (old) dropConn(old); /* page reloaded: the new one takes over */
      if (!upgrade(c, req)) { notFound(c); return; }
      c->kind = K_CTL; char m[64]; snprintf(m, sizeof m, "hello|%s", VERSION_STR); wsText(c, m); return;
    }
    notFound(c); return;
  }
  /* room server: friends on the LAN */
  if (!isPrivate(c->ip) || banned(c->ip)) { notFound(c); return; }
  char *q = strstr(path, "?k="); uint32_t k = q ? (uint32_t)strtoul(q + 3, NULL, 10) : 0;
  volatile uint32_t diff = k ^ roomSecret; /* no early exit on the secret */
  if (!roomSecret || diff != 0 || strncmp(path, "/?k=", 4) != 0) { failed(c->ip); notFound(c); return; }
  if (friends() >= MAX_FRIENDS || !ctl()) { httpReply(c, "503 Service Unavailable", "text/plain", NULL, 4); queue(c, "full", 4); c->closing = 1; return; }
  if (!upgrade(c, req)) { notFound(c); return; }
  c->kind = K_FRIEND; c->id = nextFriend++;
  char ipS[32]; snprintf(ipS, sizeof ipS, "%u.%u.%u.%u", c->ip >> 24, (c->ip >> 16) & 255, (c->ip >> 8) & 255, c->ip & 255);
  char m[64]; snprintf(m, sizeof m, "join|%d|%s", c->id, ipS); wsText(ctl(), m);
}

/* a whole WebSocket text message arrived */
static void onMessage(Conn *c, char *m, size_t n) {
  if (c->kind == K_FRIEND) {
    Conn *p = ctl(); if (!p) { c->closing = 1; return; }
    char pre[24]; int pl = snprintf(pre, sizeof pre, "from|%d|", c->id);
    /* one frame: header + prefix + text */
    size_t total = (size_t)pl + n; unsigned char h[10]; size_t hl = 2; h[0] = 0x81;
    if (total < 126) h[1] = (unsigned char)total; else if (total < 65536) { h[1] = 126; h[2] = (unsigned char)(total >> 8); h[3] = (unsigned char)total; hl = 4; }
    else { h[1] = 127; for (int i = 0; i < 8; i++) h[2 + i] = (unsigned char)((uint64_t)total >> (56 - i * 8)); hl = 10; }
    queue(p, h, hl); queue(p, pre, (size_t)pl); queue(p, m, n); return;
  }
  /* control channel from the game page */
  if (n >= 3 && memcmp(m, "to|", 3) == 0) {
    char *bar = memchr(m + 3, '|', n - 3); if (!bar) return;
    int id = atoi(m + 3); size_t off = (size_t)(bar + 1 - m);
    for (int i = 0; i < MAXC; i++) if (C[i].kind == K_FRIEND && !C[i].closing && (id == 0 || C[i].id == id)) wsSend(&C[i], 1, m + off, n - off);
  } else if (n == 4 && memcmp(m, "host", 4) == 0) {
    int r = openRoom(); char out[96];
    if (r == 0) snprintf(out, sizeof out, "hosted|%u.%u.%u.%u|%d|%u", roomIp >> 24, (roomIp >> 16) & 255, (roomIp >> 8) & 255, roomIp & 255, roomPortIdx, roomSecret);
    else snprintf(out, sizeof out, "hosterr|%d", r);
    wsText(c, out);
  } else if (n == 5 && memcmp(m, "close", 5) == 0) closeRoom();
  else if (n > 5 && memcmp(m, "kick|", 5) == 0) { int id = atoi(m + 5); for (int i = 0; i < MAXC; i++) if (C[i].kind == K_FRIEND && C[i].id == id) { unsigned char cl[2] = { 0x0F, 0xA1 }; wsSend(&C[i], 8, cl, 2); C[i].closing = 1; } }
  else if (n == 4 && memcmp(m, "exit", 4) == 0) wantExit = 1;
  else if (n == 4 && memcmp(m, "ping", 4) == 0) wsText(c, "pong");
}

/* parse WebSocket frames in the input buffer */
static void wsParse(Conn *c) {
  size_t maxIn = c->kind == K_CTL ? IN_MAX_LOCAL : IN_MAX_FRIEND;
  for (;;) {
    unsigned char *b = c->in; size_t n = c->inLen; if (n < 2) return;
    int fin = b[0] & 0x80, op = b[0] & 15, masked = b[1] & 0x80; uint64_t len = b[1] & 127; size_t hl = 2;
    if (!masked) { c->closing = 2; return; } /* browsers always mask */
    if (len == 126) { if (n < 4) return; len = (uint64_t)b[2] << 8 | b[3]; hl = 4; }
    else if (len == 127) { if (n < 10) return; len = 0; for (int i = 0; i < 8; i++) len = len << 8 | b[2 + i]; hl = 10; }
    if (len > maxIn) { c->closing = 2; return; }
    if (n < hl + 4 + len) return;
    unsigned char *mk = b + hl, *p = b + hl + 4;
    for (uint64_t i = 0; i < len; i++) p[i] ^= mk[i & 3];
    if (op == 8) { wsSend(c, 8, p, len > 125 ? 0 : (size_t)len); c->closing = 1; }
    else if (op == 9) wsSend(c, 10, p, (size_t)len);
    else if (op == 1 || op == 2 || op == 0) {
      if (op != 0) { c->msgLen = 0; c->msgOp = op; }
      if (c->msgLen + len > maxIn) { c->closing = 2; return; }
      unsigned char *nm = realloc(c->msg, c->msgLen + (size_t)len + 1); if (!nm) { c->closing = 2; return; }
      c->msg = nm; memcpy(c->msg + c->msgLen, p, (size_t)len); c->msgLen += (size_t)len;
      if (c->msgLen > maxIn) { c->closing = 2; return; }
      if (fin) { c->msg[c->msgLen] = 0; if (c->msgOp == 1) onMessage(c, (char *)c->msg, c->msgLen); c->msgLen = 0; }
    }
    size_t used = hl + 4 + (size_t)len; memmove(c->in, c->in + used, c->inLen - used); c->inLen -= used;
    if (c->closing) return;
  }
}

static void onReadable(Conn *c) {
  size_t maxIn = c->kind == K_CTL ? IN_MAX_LOCAL + 16 : c->kind == K_FRIEND ? IN_MAX_FRIEND + 16 : 8192;
  for (;;) {
    if (!grow(&c->in, &c->inCap, c->inLen + 65536)) { c->closing = 2; return; }
    int r = recv(c->s, (char *)c->in + c->inLen, 65536, 0);
    if (r == 0) { c->closing = 2; return; }
    if (r < 0) { int e = SOCKERR; if (!WOULDBLOCK(e)) c->closing = 2; break; }
    c->inLen += (size_t)r;
    if (c->inLen > maxIn + 65536) { c->closing = 2; return; }
  }
  if (c->kind == K_HTTP) {
    if (c->inLen > 8192) { c->closing = 2; return; }
    if (!grow(&c->in, &c->inCap, c->inLen + 1)) { c->closing = 2; return; }
    c->in[c->inLen] = 0; char *end = strstr((char *)c->in, "\r\n\r\n"); if (!end) return;
    size_t reqLen = (size_t)(end + 4 - (char *)c->in);
    char *req = malloc(reqLen + 1); if (!req) { c->closing = 2; return; } memcpy(req, c->in, reqLen); req[reqLen] = 0;
    memmove(c->in, c->in + reqLen, c->inLen - reqLen); c->inLen -= reqLen;
    onRequest(c, req); free(req);
    if (c->kind == K_HTTP) return;
  }
  if (c->kind == K_CTL || c->kind == K_FRIEND) wsParse(c);
}

static void onWritable(Conn *c) {
  while (c->outOff < c->outLen) {
    int r = send(c->s, (const char *)c->out + c->outOff, (int)(c->outLen - c->outOff > 1 << 20 ? 1 << 20 : c->outLen - c->outOff), 0);
    if (r <= 0) { int e = SOCKERR; if (r < 0 && WOULDBLOCK(e)) return; c->closing = 2; return; }
    c->outOff += (size_t)r;
  }
  c->outOff = c->outLen = 0;
  while (c->body && c->bodyOff < c->bodyLen) {
    size_t left = c->bodyLen - c->bodyOff;
    int r = send(c->s, (const char *)c->body + c->bodyOff, (int)(left > 1 << 20 ? 1 << 20 : left), 0);
    if (r <= 0) { int e = SOCKERR; if (r < 0 && WOULDBLOCK(e)) return; c->closing = 2; return; }
    c->bodyOff += (size_t)r;
  }
}

static void acceptOn(sock_t L, int room) {
  for (;;) {
    struct sockaddr_in a; socklen_t al = sizeof a; sock_t s = accept(L, (struct sockaddr *)&a, &al);
    if (s == BADSOCK) return;
    uint32_t ip = ntohl(a.sin_addr.s_addr);
    if (room && (!isPrivate(ip) || banned(ip))) { closesock(s); continue; }
    int slot = -1; for (int i = 0; i < MAXC; i++) if (C[i].kind == K_FREE) { slot = i; break; }
    if (slot < 0) { closesock(s); continue; }
    nonblock(s); int one = 1; setsockopt(s, IPPROTO_TCP, TCP_NODELAY, (const char *)&one, sizeof one);
    Conn *c = &C[slot]; memset(c, 0, sizeof *c); c->s = s; c->kind = K_HTTP; c->room = room; c->ip = ip; c->born = time(NULL);
  }
}

/* start the local page server; returns the port or 0 */
static int tl_server_start(const unsigned char *page, size_t len, const char *version) {
  PAGE = page; PAGE_LEN = len; if (version) snprintf(VERSION_STR, sizeof VERSION_STR, "%s", version);
  for (int i = 0; i < MAXC; i++) { C[i].s = BADSOCK; C[i].kind = K_FREE; }
  for (int k = 0; k < 10; k++) {
    sock_t s = socket(AF_INET, SOCK_STREAM, 0); if (s == BADSOCK) return 0;
    struct sockaddr_in a; memset(&a, 0, sizeof a); a.sin_family = AF_INET; a.sin_port = htons((unsigned short)(TL_LOCAL_PORT0 + k)); a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
#ifdef _WIN32
    BOOL ex = TRUE; setsockopt(s, SOL_SOCKET, SO_EXCLUSIVEADDRUSE, (const char *)&ex, sizeof ex);
#endif
    if (bind(s, (struct sockaddr *)&a, sizeof a) == 0 && listen(s, 16) == 0) { nonblock(s); LS = s; localPort = TL_LOCAL_PORT0 + k; return localPort; }
    closesock(s);
  }
  return 0;
}

/* one step of the server loop: waits up to ms milliseconds. returns 1 when the page asked to exit */
static int tl_server_poll(int ms) {
  fd_set rf, wf; FD_ZERO(&rf); FD_ZERO(&wf); sock_t mx = LS;
  FD_SET(LS, &rf); if (RS != BADSOCK) { FD_SET(RS, &rf); if (RS > mx) mx = RS; }
  time_t now = time(NULL);
  for (int i = 0; i < MAXC; i++) {
    Conn *c = &C[i]; if (c->kind == K_FREE) continue;
    if (c->closing == 2 || (c->closing == 1 && c->outOff >= c->outLen && (!c->body || c->bodyOff >= c->bodyLen)) || (c->kind == K_HTTP && !c->body && now - c->born > 10)) { dropConn(c); continue; }
    FD_SET(c->s, &rf); if (c->outOff < c->outLen || (c->body && c->bodyOff < c->bodyLen)) FD_SET(c->s, &wf);
    if (c->s > mx) mx = c->s;
  }
  struct timeval tv; tv.tv_sec = ms / 1000; tv.tv_usec = (ms % 1000) * 1000;
  int r = select((int)mx + 1, &rf, &wf, NULL, &tv);
  if (r > 0) {
    if (FD_ISSET(LS, &rf)) acceptOn(LS, 0);
    if (RS != BADSOCK && FD_ISSET(RS, &rf)) acceptOn(RS, 1);
    for (int i = 0; i < MAXC; i++) {
      Conn *c = &C[i]; if (c->kind == K_FREE) continue;
      if (FD_ISSET(c->s, &rf)) onReadable(c);
      if (c->kind != K_FREE && FD_ISSET(c->s, &wf)) onWritable(c);
    }
    /* try to send what was queued during reading */
    for (int i = 0; i < MAXC; i++) if (C[i].kind != K_FREE && (C[i].outOff < C[i].outLen)) onWritable(&C[i]);
  }
  return wantExit;
}
