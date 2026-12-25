// Розмова з тарілкою (gRPC-web, порт 9201) і роутером Starlink (gRPC через HTTP/2, порт 9000).
// Відповіді читаємо потоком, невеликими шматками: карта перешкод — це 60 КБ, список клієнтів — десятки кілобайтів, і цілком у пам'ять плати вони можуть не вміститися.
#pragma once

// ================= protobuf =================
struct PB { const uint8_t* p = nullptr; size_t n = 0; };
static bool varint(const uint8_t*& p, const uint8_t* e, uint64_t& v) { v = 0; int s = 0; while (p < e && s < 64) { uint8_t b = *p++; v |= (uint64_t)(b & 0x7F) << s; if (!(b & 0x80)) return true; s += 7; } return false; }
static bool next(const uint8_t*& p, const uint8_t* e, uint32_t& f, int& wt, uint64_t& v, PB& b) {
  if (p >= e) return false; uint64_t k; if (!varint(p, e, k)) return false; f = (uint32_t)(k >> 3); wt = k & 7;
  switch (wt) {
    case 0: return varint(p, e, v);
    case 1: if (p + 8 > e) return false; memcpy(&v, p, 8); p += 8; return true;
    case 2: { uint64_t l; if (!varint(p, e, l) || l > (uint64_t)(e - p)) return false; b.p = p; b.n = (size_t)l; p += l; return true; }
    case 5: { if (p + 4 > e) return false; uint32_t x; memcpy(&x, p, 4); v = x; p += 4; return true; }
    default: return false;
  }
}
static bool field(PB m, uint32_t want, uint64_t* v = nullptr, PB* sub = nullptr, int* wto = nullptr) {
  const uint8_t* p = m.p; const uint8_t* e = m.p + m.n; uint32_t f; int wt; uint64_t x = 0; PB b; bool found = false;
  while (next(p, e, f, wt, x, b)) if (f == want) { if (v) *v = x; if (sub) *sub = b; if (wto) *wto = wt; found = true; }
  return found;
}
static uint64_t U64(PB m, uint32_t f) { uint64_t v = 0; field(m, f, &v); return v; }
static float F32(PB m, uint32_t f) { uint64_t v; if (!field(m, f, &v)) return NAN; uint32_t u = (uint32_t)v; float x; memcpy(&x, &u, 4); return x; }
static float F0(PB m, uint32_t f) { float x = F32(m, f); return isnan(x) ? 0 : x; }
static PB SUB(PB m, uint32_t f) { PB s; field(m, f, nullptr, &s); return s; }
static String STR(PB m, uint32_t f) { PB s; if (!field(m, f, nullptr, &s)) return ""; String o; o.reserve(s.n); for (size_t i = 0; i < s.n; i++) o += (char)s.p[i]; return o; }

// ================= відповідь як потік байтів =================
struct Body {
  WiFiClient& c; bool chunked = false, end = false; long left = -1; uint32_t t0 = millis(), lim = 8000, pos = 0; int n = 0, i = 0; uint8_t buf[512];
  explicit Body(WiFiClient& x) : c(x) {}
  virtual bool fill() {
    if (end) return false;
    if (chunked && left <= 0) { if (left == 0) c.readStringUntil('\n'); String l = c.readStringUntil('\n'); left = strtol(l.c_str(), nullptr, 16); }
    if (left != 0 && !(chunked && left < 0)) while (millis() - t0 < lim) {
      int a = c.read(buf, left > 0 && left < (long)sizeof buf ? left : sizeof buf);
      if (a > 0) { n = a; i = 0; if (left > 0) left -= a; return true; }
      if (!c.connected() && !c.available()) break; delay(2);
    }
    end = true; return false;
  }
  int get() { if (i >= n && !fill()) return -1; pos++; return buf[i++]; }
  bool read(void* d, uint32_t k) { uint8_t* o = (uint8_t*)d; while (k--) { int b = get(); if (b < 0) return false; if (o) *o++ = (uint8_t)b; } return true; }   // d = nullptr — пропустити
  bool var(uint64_t& v) { v = 0; for (int s = 0; s < 64; s += 7) { int b = get(); if (b < 0) return false; v |= (uint64_t)(b & 0x7F) << s; if (!(b & 0x80)) return true; } return false; }
  bool skip(int wt) { uint64_t v; switch (wt) { case 0: return var(v); case 1: return read(nullptr, 8); case 2: return var(v) && v < 1000000 && read(nullptr, (uint32_t)v); case 5: return read(nullptr, 4); default: return false; } }
};
// Request{ id: 1, <req>: {} } або { 1: arg }: 1004 — стан, 2008 — карта, 3002 — клієнти роутера, 1001 — перезавантажити, 2002 — скласти (1 — розкласти), 2014 — ігнорувати GPS (1/0), 2026 — не випромінювати (1)
static size_t reqBytes(uint8_t* pl, uint32_t req, int arg) {
  size_t n = 0; auto pv = [&](uint64_t v) { while (v >= 0x80) { pl[n++] = (uint8_t)(v | 0x80); v >>= 7; } pl[n++] = (uint8_t)v; };
  pv((1 << 3) | 0); pv(1); pv(((uint64_t)req << 3) | 2); if (arg < 0) pv(0); else { pv(2); pv((1 << 3) | 0); pv(arg); } return n;
}

// ================= тарілка =================
// надсилає запит і доходить до початку повідомлення; len — його довжина; arg -1 — без параметра
static bool grpcOpen(uint32_t req, WiFiClient& c, Body& b, uint32_t& len, String& err, int arg = -1) {
  c.setTimeout(4);
  if (!c.connect(dishIp.c_str(), 9201, 2500)) { err = "немає з'єднання з тарілкою"; return false; }
  uint8_t pl[16]; size_t n = reqBytes(pl, req, arg); uint8_t fr[24] = { 0, 0, 0, 0, (uint8_t)n }; memcpy(fr + 5, pl, n);
  c.printf("POST /SpaceX.API.Device.Device/Handle HTTP/1.1\r\nHost: %s:9201\r\nContent-Type: application/grpc-web+proto\r\nX-Grpc-Web: 1\r\nAccept: application/grpc-web+proto\r\nContent-Length: %u\r\nConnection: close\r\n\r\n", dishIp.c_str(), (unsigned)(n + 5));
  c.write(fr, n + 5);
  String st = c.readStringUntil('\n'); if (st.indexOf(" 200") < 0) { err = st.length() > 9 ? "HTTP " + st.substring(9, 12) : String("тарілка не відповіла"); return false; }
  while (true) { String h = c.readStringUntil('\n'); h.trim(); if (h.isEmpty()) break; h.toLowerCase(); if (h.startsWith("transfer-encoding:") && h.indexOf("chunked") > 0) b.chunked = true; if (h.startsWith("content-length:")) b.left = h.substring(15).toInt(); }
  if (b.chunked) b.left = -1;
  b.t0 = millis();
  for (;;) {   // кадри gRPC-web: [прапорець][довжина, 4 байти][дані]
    uint8_t h[5]; if (!b.read(h, 5)) break;
    len = (uint32_t)h[1] << 24 | (uint32_t)h[2] << 16 | (uint32_t)h[3] << 8 | h[4]; if (!(h[0] & 0x80)) return true;
    char t[81]; uint32_t k = len < 80 ? len : 80; if (!b.read(t, k)) break; t[k] = 0; err = t; err.trim(); if (!b.read(nullptr, len - k)) break;   // замість даних — пояснення відмови
  }
  if (err.isEmpty()) err = "порожня відповідь"; return false;
}
static bool grpc(uint32_t req, std::vector<uint8_t>& mem, PB& msg, String& err, int arg = -1) {   // невелика відповідь цілком; msg вказує всередину mem
  WiFiClient c; Body b(c); uint32_t len = 0; if (!grpcOpen(req, c, b, len, err, arg)) return false;
  if (len > 16384) { err = "незрозуміла відповідь"; return false; }
  mem.resize(len); if (!b.read(mem.data(), len)) { err = "відповідь обірвалась"; return false; }
  msg.p = mem.data(); msg.n = len; return true;
}

// ================= роутер Starlink =================
// gRPC через HTTP/2 без шифрування. Дані йдуть кадрами впереміш зі службовими; Body читає їх як суцільний потік, тож пам'яті треба мало, скільки б пристроїв не було.
struct H2Body : Body {
  uint32_t dl = 0, pad = 0, whole = 0; bool fin = false, refused = false;
  explicit H2Body(WiFiClient& x) : Body(x) {}
  bool raw(uint8_t* d, uint32_t k) { while (k && millis() - t0 < 8000) { int a = c.read(d, k); if (a > 0) { d += a; k -= a; } else if (!c.connected() && !c.available()) return false; else delay(2); } return !k; }
  bool drop(uint32_t k) { uint8_t x[32]; while (k) { uint32_t z = k < sizeof x ? k : sizeof x; if (!raw(x, z)) return false; k -= z; } return true; }
  void send(uint8_t type, uint8_t flags, const uint8_t* p, uint8_t k) { uint8_t f[17] = { 0, 0, k, type, flags }; if (k) memcpy(f + 9, p, k); c.write(f, 9 + k); }
  bool frameDone() {   // кадр прочитано: дозволяємо роутеру слати далі
    if (pad && !drop(pad)) return false; if (fin || !whole) return true;
    uint8_t w[4] = { 0, (uint8_t)(whole >> 16), (uint8_t)(whole >> 8), (uint8_t)whole }, f[26] = { 0, 0, 4, 8, 0, 0, 0, 0, 0 }; memcpy(f + 9, w, 4); memcpy(f + 13, f, 13); f[21] = 1; c.write(f, 26); return true;
  }
  bool fill() override {
    uint8_t h[9];
    while (!end) {
      if (dl) { n = dl < sizeof buf ? dl : sizeof buf; i = 0; if (!raw(buf, n)) { n = 0; break; } dl -= n; if (!dl && !frameDone()) end = true; return true; }
      if (fin || !raw(h, 9)) break;
      uint32_t len = (uint32_t)h[0] << 16 | h[1] << 8 | h[2]; uint8_t type = h[3], fl = h[4]; bool our = h[8] == 1 && !h[7] && !h[6] && !(h[5] & 0x7F);
      if (type == 0 && our) {   // дані
        whole = dl = len; pad = 0; if ((fl & 8) && len) { uint8_t p; if (!raw(&p, 1)) break; pad = p; if (len < 1u + p) break; dl = len - 1 - p; }
        fin = fl & 1; if (!dl && !frameDone()) break; continue;
      }
      if (type == 6 && len == 8) { uint8_t p[8]; if (!raw(p, 8)) break; if (!(fl & 1)) send(6, 1, p, 8); continue; }   // «чи ти тут?»
      if (len > 100000 || !drop(len)) break;
      if (type == 4 && !(fl & 1)) send(4, 1, nullptr, 0);                       // налаштування — підтверджуємо
      if (our && (type == 3 || (type == 1 && (fl & 1)))) { refused = true; break; }   // відмова або кінець без даних
    }
    end = true; return false;
  }
};
static bool h2Open(uint32_t ip, uint32_t req, WiFiClient& c, H2Body& b, uint32_t& len, String& err) {
  if (!c.connect(IPAddress(ip), 9000, 2500)) { err = "порт закритий"; return false; } b.t0 = millis();
  uint8_t o[320]; size_t n = 0, h; const uint8_t* q = (const uint8_t*)&ip; char au[28]; snprintf(au, sizeof au, "%u.%u.%u.%u:9000", q[0], q[1], q[2], q[3]);
  auto put = [&](const void* p, size_t k) { memcpy(o + n, p, k); n += k; }; auto frame = [&](size_t k, uint8_t type, uint8_t flags, uint8_t sid) { uint8_t f[9] = { 0, (uint8_t)(k >> 8), (uint8_t)k, type, flags, 0, 0, 0, sid }; put(f, 9); };
  auto hdr = [&](const char* k, const char* v) { o[n++] = 0; o[n++] = strlen(k); put(k, strlen(k)); o[n++] = strlen(v); put(v, strlen(v)); };
  put("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n", 24); frame(0, 4, 0, 0); h = n; frame(0, 1, 4, 1);
  hdr(":method", "POST"); hdr(":scheme", "http"); hdr(":path", "/SpaceX.API.Device.Device/Handle"); hdr(":authority", au); hdr("content-type", "application/grpc"); hdr("te", "trailers"); o[h + 2] = n - h - 9;
  uint8_t pl[16]; size_t k = reqBytes(pl, req, -1); frame(k + 5, 0, 1, 1); uint8_t g[5] = { 0, 0, 0, 0, (uint8_t)k }; put(g, 5); put(pl, k);
  if (c.write(o, n) != n || !b.read(g, 5) || g[0]) { err = b.refused ? "роутер відмовив" : b.pos ? "незрозуміла відповідь" : "немає відповіді"; return false; }
  len = (uint32_t)g[1] << 24 | (uint32_t)g[2] << 16 | (uint32_t)g[3] << 8 | g[4]; return true;
}
