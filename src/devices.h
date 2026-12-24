// Хто підключений до Wi-Fi — те саме, що вкладка «Пристрої» у програмі на ПК.
//  • Роутер Starlink сам віддає список: імена, адреси, сигнал і лічильники трафіку (gRPC, порт 9000). Не відповів — питаємо тарілку.
//  • Роутер не від Starlink — шукаємо самі: ARP-опитування мережі, а імена — з DHCP, DNS роутера, mDNS і NetBIOS (швидкості тоді не видно).
// Екран лише питає «хто ти?» — нічого в мережі не змінює. Позначки «моє» і трафік зберігаються у пам'яті плати.
#pragma once
#include <fcntl.h>
#include <lwip/sockets.h>
#include <lwip/etharp.h>
#include <lwip/netif.h>
#include <lwip/priv/tcpip_priv.h>

static DevList L; static volatile bool wantDevs = true;   // L — під mx

// ---------- хто є хто ----------
static uint64_t fnv(uint64_t h, const char* s) { while (*s) { h ^= (uint8_t)tolower((uint8_t)*s++); h *= 1099511628211ULL; } return h; }
static bool fullMac(const char* m) { if (strlen(m) != 17 || !strcmp(m, "00:00:00:00:00:00")) return false; for (int i = 0; i < 17; i++) if (i % 3 == 2 ? m[i] != ':' : !isxdigit((uint8_t)m[i])) return false; return true; }
// Роутер може ховати кінець MAC-адреси (AA:BB:CC:XX:XX:XX) — тоді пристрій впізнаємо за її початком та іменем. Молодший біт вільний: у збережених даних там «моє».
static uint64_t devKey(const char* mac, const char* name, uint32_t ip) {
  uint64_t h = 14695981039346656037ULL; if (fullMac(mac)) return fnv(h, mac) & ~1ULL;
  char p[24]; snprintf(p, sizeof p, "%.8s|%08X", mac, (unsigned)(name[0] ? 0 : ip)); return fnv(fnv(h, p), name) & ~1ULL;
}
static void macTxt(char* o, const uint8_t* m) { snprintf(o, 18, "%02X:%02X:%02X:%02X:%02X:%02X", m[0], m[1], m[2], m[3], m[4], m[5]); }
// ім'я з мережі: лишаємо тільки букви, які є в шрифтах екрана (без смайликів, ієрогліфів і керівних символів)
static void tidy(char* o, size_t on, const uint8_t* s, size_t n) {
  size_t k = 0;
  for (size_t i = 0; i < n;) {
    uint32_t c = s[i]; int l = c < 0x80 ? 1 : (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : (c & 0xF8) == 0xF0 ? 4 : 0;
    if (!l || i + l > n) { i++; continue; }
    if (l > 1) { c &= 0xFF >> (l + 1); for (int j = 1; j < l; j++) c = c << 6 | (s[i + j] & 0x3F); } i += l;
    if (c == 0x451) c = 0x435; else if (c == 0x401) c = 0x415; else if (c == 0xA0) c = ' '; else if (c == 0x2BC || c == 0x2018) c = 0x2019;   // ё → е, різні апострофи → один
    bool ok = (c >= 0x20 && c < 0x7F) || (c >= 0x410 && c <= 0x44F) || c == 0x404 || c == 0x406 || c == 0x407 || c == 0x454 || c == 0x456 || c == 0x457 || c == 0x490 || c == 0x491 || c == 0x2019 || c == 0x2013;
    if (!ok || (c == ' ' && (!k || o[k - 1] == ' '))) continue;
    int z = c < 0x80 ? 1 : c < 0x800 ? 2 : 3;
    if (k + z >= on) { while (k + 3 >= on) { do k--; while (((uint8_t)o[k] & 0xC0) == 0x80); } memcpy(o + k, "…", 4); return; }   // не влізло — кінець трьома крапками
    if (z == 1) o[k++] = c; else if (z == 2) { o[k++] = 0xC0 | c >> 6; o[k++] = 0x80 | (c & 0x3F); } else { o[k++] = 0xE0 | c >> 12; o[k++] = 0x80 | (c >> 6 & 0x3F); o[k++] = 0x80 | (c & 0x3F); }
  }
  while (k && o[k - 1] == ' ') k--; o[k] = 0;
}
static Dev* getDev(uint64_t key) {   // під mx; місця немає — забуваємо того, кого не було найдовше (свої — в останню чергу)
  uint32_t now = millis(); Dev* v = nullptr;
  for (int i = 0; i < L.n; i++) if (L.d[i].key == key) return &L.d[i];
  if (L.n < MAXDEV) v = &L.d[L.n++];
  else for (auto& d : L.d) { if (devOn(L, d, now)) continue; uint32_t a = d.seen ? now - d.seen : UINT32_MAX, b = v ? v->seen ? now - v->seen : UINT32_MAX : 0; if (!v || d.mine < v->mine || (d.mine == v->mine && a > b)) v = &d; }
  if (v) { *v = Dev(); v->key = key; } return v;
}

// ---------- пам'ять плати: «моє» і трафік за день та місяць ----------
struct Keep { uint64_t key; uint32_t day, mon; };   // трафік у КБ
static int tDay = 0; static bool keepDirty = false; static uint32_t keepAt = 0;
static void saveDevs() {   // під mx
  std::vector<Keep> k; for (int i = 0; i < L.n; i++) { const Dev& d = L.d[i]; if (d.mine || d.mon) k.push_back({ d.key | (d.mine ? 1 : 0), (uint32_t)min<uint64_t>(d.day >> 10, UINT32_MAX), (uint32_t)min<uint64_t>(d.mon >> 10, UINT32_MAX) }); }
  if (k.empty()) prefs.remove("devs"); else prefs.putBytes("devs", k.data(), k.size() * sizeof(Keep));
  prefs.putInt("tday", tDay); keepDirty = false; keepAt = millis();
}
static void loadDevs() {
  size_t n = prefs.getBytesLength("devs") / sizeof(Keep); tDay = prefs.getInt("tday", 0); if (!n || n > MAXDEV) return;
  std::vector<Keep> k(n); if (prefs.getBytes("devs", k.data(), n * sizeof(Keep)) != n * sizeof(Keep)) return;
  for (auto& x : k) { Dev& d = L.d[L.n++]; d.key = x.key & ~1ULL; d.mine = x.key & 1; d.day = (uint64_t)x.day << 10; d.mon = (uint64_t)x.mon << 10; }
}
static void dayCheck() {   // під mx: новий день — лічильники з нуля
  struct tm t; if (!getLocalTime(&t, 0)) return; int n = (t.tm_year + 1900) * 10000 + (t.tm_mon + 1) * 100 + t.tm_mday; if (n == tDay) return;
  bool m = n / 100 != tDay / 100; for (int i = 0; i < L.n; i++) { L.d[i].day = 0; if (m) L.d[i].mon = 0; } tDay = n; keepDirty = true;
}

// ---------- список від роутера ----------
// gRPC через HTTP/2 без шифрування. Дані йдуть кадрами впереміш зі службовими; Body читає їх як суцільний потік, тож пам'яті треба мало, скільки б пристроїв не було.
struct H2Body : Body {
  uint32_t dl = 0, pad = 0, whole = 0; bool fin = false;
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
      if (our && (type == 3 || (type == 1 && (fl & 1)))) break;                 // відмова або кінець без даних
    }
    end = true; return false;
  }
};
static bool h2Open(uint32_t ip, uint32_t req, WiFiClient& c, H2Body& b, uint32_t& len) {
  if (!c.connect(IPAddress(ip), 9000, 2500)) return false; b.t0 = millis();
  uint8_t o[320]; size_t n = 0, h; const uint8_t* q = (const uint8_t*)&ip; char au[28]; snprintf(au, sizeof au, "%u.%u.%u.%u:9000", q[0], q[1], q[2], q[3]);
  auto put = [&](const void* p, size_t k) { memcpy(o + n, p, k); n += k; }; auto frame = [&](size_t k, uint8_t type, uint8_t flags, uint8_t sid) { uint8_t f[9] = { 0, (uint8_t)(k >> 8), (uint8_t)k, type, flags, 0, 0, 0, sid }; put(f, 9); };
  auto hdr = [&](const char* k, const char* v) { o[n++] = 0; o[n++] = strlen(k); put(k, strlen(k)); o[n++] = strlen(v); put(v, strlen(v)); };
  put("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n", 24); frame(0, 4, 0, 0); h = n; frame(0, 1, 4, 1);
  hdr(":method", "POST"); hdr(":scheme", "http"); hdr(":path", "/SpaceX.API.Device.Device/Handle"); hdr(":authority", au); hdr("content-type", "application/grpc"); hdr("te", "trailers"); o[h + 2] = n - h - 9;
  uint8_t pl[16]; size_t k = reqBytes(pl, req); frame(k + 5, 0, 1, 1); uint8_t g[5] = { 0, 0, 0, 0, (uint8_t)k }; put(g, 5); put(pl, k);
  if (c.write(o, n) != n || !b.read(g, 5) || g[0]) return false;
  len = (uint32_t)g[1] << 24 | (uint32_t)g[2] << 16 | (uint32_t)g[3] << 8 | g[4]; return true;
}
static int overN = 0;   // скільки пристроїв не вмістилось у пам'ять
static void oneClient(PB c, uint32_t now) {   // WifiClient
  char mac[18] = "", nm[NAMELEN], given[NAMELEN], t[20]; PB m, g; unsigned a[4]; field(c, 2, nullptr, &m);
  if (m.n == 6) macTxt(mac, m.p); else { STR(c, 2, mac, sizeof mac); for (char* p = mac; *p; p++) *p = *p == '-' ? ':' : toupper((uint8_t)*p); }
  STR(c, 3, t, sizeof t); if (sscanf(t, "%u.%u.%u.%u", a, a + 1, a + 2, a + 3) != 4) return;   // без IP — порт або застарілий запис: у програмі на ПК їх теж не видно
  uint32_t ip = (a[0] & 255) << 24 | (a[1] & 255) << 16 | (a[2] & 255) << 8 | (a[3] & 255);
  m = SUB(c, 1); g = SUB(c, 31); tidy(nm, sizeof nm, m.p, m.n); tidy(given, sizeof given, g.p, g.n);   // 31 — ім'я, яке дали в застосунку Starlink
  uint64_t v = 0; int w = 0, w1 = 0, w2 = 0; PB rs, ts; bool has = field(c, 5, nullptr, &rs, &w1) && field(c, 6, nullptr, &ts, &w2) && w1 == 2 && w2 == 2; uint64_t rx = U64(rs, 1), tx = U64(ts, 1);
  xSemaphoreTake(mx, portMAX_DELAY);
  Dev* d = getDev(devKey(mac, nm, ip));
  if (!d) overN++;
  else {
    bool dup = d->seen == now;   // роутер іноді віддає той самий пристрій двічі
    if (!dup) { d->seen = now; d->ip = ip; memcpy(d->mac, mac, sizeof mac); if (given[0] || nm[0]) memcpy(d->name, given[0] ? given : nm, NAMELEN); d->iface = (uint8_t)min<uint64_t>(U64(c, 9), 9); d->blocked = U64(c, 42) != 0; d->rssi = 0;
      if (field(c, 4, &v, nullptr, &w)) { float x = w == 5 ? F32(c, 4) : (float)(int32_t)v; d->rssi = (int8_t)constrain((int)lroundf(x), -127, 0); } }
    if (has && (!dup || d->at != now)) {
      float dt = (now - d->at) / 1000.f; uint64_t dn = tx - d->tx, up = rx - d->rx;   // роутер передав = пристрій завантажив
      if (d->at && rx >= d->rx && tx >= d->tx && (dn + up) * 8.f / dt < 5e9f) {       // лічильник скинувся або стрибнув — таке не рахуємо
        d->down = dt < 120 ? dn * 8.f / dt / 1e6f : 0; d->up = dt < 120 ? up * 8.f / dt / 1e6f : 0; if (dt < 120) { d->hb[0] += dn; d->hb[1] += up; }
        if (tDay && dn + up) { d->day += dn + up; d->mon += dn + up; keepDirty = true; }
      } else d->down = d->up = d->at ? 0 : -1;
      d->rx = rx; d->tx = tx; d->at = now;
    } else if (!has && !dup) { d->down = d->up = -1; d->at = 0; }
  }
  xSemaphoreGive(mx);
}
static int readClients(Body& b, uint32_t len, uint32_t now) {   // скільки записів; -1 — відповідь не та або обірвалась
  static std::vector<uint8_t> one; uint32_t end = b.pos + len; uint64_t k, v; int n = -1;
  while (b.pos < end) {
    if (!b.var(k)) return -1; if (k != (3002 << 3 | 2)) { if (!b.skip(k & 7)) return -1; continue; }
    if (!b.var(v)) return -1; uint32_t e = b.pos + (uint32_t)v; if (n < 0) n = 0;
    while (b.pos < e) {   // WifiGetClientsResponse
      if (!b.var(k)) return -1; if (k != (1 << 3 | 2)) { if (!b.skip(k & 7)) return -1; continue; }
      if (!b.var(v)) return -1; if (v > 8000) { if (v > 1000000 || !b.read(nullptr, (uint32_t)v)) return -1; continue; }
      one.resize((size_t)v); if (!b.read(one.data(), (uint32_t)v)) return -1; PB c; c.p = one.data(); c.n = one.size(); oneClient(c, now); n++;
    }
  }
  return n;
}
static bool pollClients() {
  uint32_t now = millis() | 1, len = 0; int n = -1; uint8_t src = SRC_ROUTER; overN = 0;
  { WiFiClient c; H2Body b(c); if (h2Open((uint32_t)WiFi.gatewayIP(), 3002, c, b, len)) n = readClients(b, len, now); }
  if (n <= 0) { char err[48]; WiFiClient c; Body b(c); src = SRC_DISH; overN = 0; if (grpcOpen(3002, c, b, len, err, sizeof err)) n = readClients(b, len, now); }
  if (n <= 0) return false;   // сам екран теж у мережі, тож порожній список — не список
  xSemaphoreTake(mx, portMAX_DELAY); L.src = src; L.at = now; L.over = overN; L.took = millis() - now; xSemaphoreGive(mx); return true;
}
static void devTick() {   // раз на кілька секунд: хто є сам екран і роутер, графік за 10 хв, новий день, збереження
  static uint32_t hAt = 0; uint32_t now = millis(), me = ntohl((uint32_t)WiFi.localIP()), gw = ntohl((uint32_t)WiFi.gatewayIP());
  xSemaphoreTake(mx, portMAX_DELAY);
  bool h = now - hAt >= 15000; float dt = (now - hAt) / 1000.f; if (h) hAt = now;
  for (int i = 0; i < L.n; i++) {
    Dev& d = L.d[i]; if (!d.seen) continue; bool on = devOn(L, d, now); d.self = on && d.ip == me; d.gate = on && d.ip == gw && !d.self;
    if (!on && now - d.seen > 86400000UL) { d.seen = d.at = d.askAt = 0; d.asks = 0; continue; }   // немає понад добу: забуваємо, коли бачили, бо лічильник часу плати згодом піде по колу
    if (h) for (int k = 0; k < 2; k++) { memmove(d.h[k], d.h[k] + 1, DHN - 1); d.h[k][DHN - 1] = spEnc(d.hb[k] * 8.f / dt / 1e6f); d.hb[k] = 0; }
    if (h && d.hn < DHN) d.hn++;
  }
  dayCheck(); if (keepDirty && now - keepAt > 600000) saveDevs();
  xSemaphoreGive(mx);
}

// ---------- роутер не від Starlink: шукаємо самі ----------
struct ArpJob { struct tcpip_api_call_data call; uint32_t me = 0, ips[6]; int n = 0; uint32_t outIp[ARP_TABLE_SIZE]; uint8_t outMac[ARP_TABLE_SIZE][6]; int outN = 0; };   // call має бути першим
static err_t arpAsk(struct tcpip_api_call_data* c) {
  ArpJob* j = (ArpJob*)c; struct netif* nf = netif_list; while (nf && ip4_addr_get_u32(netif_ip4_addr(nf)) != j->me) nf = nf->next; if (!nf) return ERR_IF;
  for (int i = 0; i < j->n; i++) { ip4_addr_t a; ip4_addr_set_u32(&a, j->ips[i]); etharp_request(nf, &a); } return ERR_OK;
}
static err_t arpRead(struct tcpip_api_call_data* c) {
  ArpJob* j = (ArpJob*)c; j->outN = 0;
  for (size_t i = 0; i < ARP_TABLE_SIZE; i++) { ip4_addr_t* ip = nullptr; struct netif* nf = nullptr; struct eth_addr* e = nullptr; if (etharp_get_entry(i, &ip, &nf, &e) == 1 && ip && e) { j->outIp[j->outN] = ip4_addr_get_u32(ip); memcpy(j->outMac[j->outN++], e->addr, 6); } }
  return ERR_OK;
}
static int udpOpen(uint16_t port) {
  int s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP); if (s < 0) return -1; int one = 1; setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one); setsockopt(s, SOL_SOCKET, SO_BROADCAST, &one, sizeof one);
  sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(port); a.sin_addr.s_addr = htonl(INADDR_ANY); if (bind(s, (sockaddr*)&a, sizeof a)) { close(s); return -1; }
  fcntl(s, F_SETFL, fcntl(s, F_GETFL, 0) | O_NONBLOCK); return s;
}
static void udpSend(int s, uint32_t ipNet, uint16_t port, const uint8_t* d, size_t n) { sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(port); a.sin_addr.s_addr = ipNet; if (s >= 0) sendto(s, d, n, 0, (sockaddr*)&a, sizeof a); }
static void setName(Dev& d, String n) {   // під mx
  if (n.endsWith(".")) n.remove(n.length() - 1); if (n.indexOf("in-addr") >= 0) return;
  for (const char* s : { ".local", ".lan", ".home", ".localdomain", ".domain" }) if (n.endsWith(s)) { n.remove(n.length() - strlen(s)); break; }
  char t[NAMELEN]; tidy(t, sizeof t, (const uint8_t*)n.c_str(), n.length()); if (t[0]) memcpy(d.name, t, sizeof t);
}
static void nameByIp(uint32_t ipNet, const String& n) { xSemaphoreTake(mx, portMAX_DELAY); for (int i = 0; i < L.n; i++) if (L.d[i].ip == ntohl(ipNet) && devOn(L, L.d[i], millis())) { setName(L.d[i], n); break; } xSemaphoreGive(mx); }
static Dev* seenMac(const uint8_t* m, uint32_t ipNet) {   // під mx
  static const uint8_t z[6] = {}; if ((m[0] & 1) || !memcmp(m, z, 6)) return nullptr; char t[18]; macTxt(t, m); Dev* d = getDev(devKey(t, "", 0)); if (!d) return nullptr;
  memcpy(d->mac, t, sizeof t); if (ipNet) d->ip = ntohl(ipNet); d->seen = millis() | 1; return d;
}
static bool dnsName(const uint8_t* b, size_t n, size_t& off, String& out) {   // ім'я DNS зі стисненням; false — пакет зіпсований
  out = ""; size_t p = off; bool jumped = false; int guard = 0;
  while (p < n && guard++ < 64) {
    uint8_t l = b[p]; if (l == 0) { if (!jumped) off = p + 1; return true; }
    if ((l & 0xC0) == 0xC0) { if (p + 1 >= n) return false; size_t q = ((l & 0x3F) << 8) | b[p + 1]; if (!jumped) off = p + 2; jumped = true; if (q >= n) return false; p = q; continue; }
    if (p + 1 + l > n) return false; if (out.length()) out += '.'; for (uint8_t i = 0; i < l; i++) out += (char)b[p + 1 + i]; p += 1 + l; if (out.length() > 255) return false;
  }
  return false;
}
static size_t ptrQuery(uint8_t* q, uint32_t ipNet, uint16_t id, bool mdns) {   // «d.c.b.a.in-addr.arpa — як тебе звати?»
  const uint8_t* o = (const uint8_t*)&ipNet; memset(q, 0, 12); q[0] = id >> 8; q[1] = id; q[2] = mdns ? 0 : 1; q[5] = 1; size_t p = 12;
  for (int i = 3; i >= 0; i--) { char t[4]; int l = snprintf(t, 4, "%u", o[i]); q[p++] = l; memcpy(q + p, t, l); p += l; }
  memcpy(q + p, "\7in-addr\4arpa\0\0\14", 16); p += 16; q[p++] = mdns ? 0x80 : 0; q[p++] = 1; return p;
}
static size_t nbQuery(uint8_t* q, uint16_t id) { memset(q, 0, 12); q[0] = id >> 8; q[1] = id; q[5] = 1; memcpy(q + 12, "\40CK", 3); memset(q + 15, 'A', 30); memcpy(q + 45, "\0\0\41\0\1", 5); return 50; }   // NetBIOS: «які в тебе імена?»
static uint32_t revIp(const String& q) { unsigned a[4]; return sscanf(q.c_str(), "%u.%u.%u.%u.in-addr", a, a + 1, a + 2, a + 3) == 4 ? (uint32_t)IPAddress(a[3], a[2], a[1], a[0]) : 0; }
static void parseDns(const uint8_t* b, size_t n, uint32_t from) {
  if (n < 12) return; int qd = b[4] << 8 | b[5], an = b[6] << 8 | b[7]; if (!(b[2] & 0x80) || !an) return; size_t off = 12; String s; uint32_t ip = 0;
  for (int i = 0; i < qd; i++) { if (!dnsName(b, n, off, s)) return; off += 4; ip = revIp(s); }
  for (int i = 0; i < an && off < n; i++) {
    if (!dnsName(b, n, off, s) || off + 10 > n) return; int type = b[off] << 8 | b[off + 1]; size_t rl = b[off + 8] << 8 | b[off + 9]; off += 10; if (off + rl > n) return;
    if (type == 12) { uint32_t r = revIp(s); size_t o2 = off; String t; if (dnsName(b, n, o2, t)) return nameByIp(r ? r : ip ? ip : from, t); } off += rl;
  }
}
static void parseNb(const uint8_t* b, size_t n, uint32_t from) {
  if (n < 57 || !(b[2] & 0x80)) return; size_t off = 56; uint8_t cnt = b[off++];
  for (int i = 0; i < cnt && off + 18 <= n; i++, off += 18) if (!b[off + 15] && !(b[off + 16] & 0x80)) { String s; for (int k = 0; k < 15; k++) s += (char)b[off + k]; s.trim(); return nameByIp(from, s); }
}
static void parseDhcp(const uint8_t* b, size_t n) {   // новий пристрій просить адресу і каже своє ім'я. Лише слухаємо.
  if (n < 244 || b[0] != 1 || b[1] != 1 || b[2] != 6 || memcmp(b + 236, "\x63\x82\x53\x63", 4)) return;
  String host; uint32_t ip = 0, me = (uint32_t)WiFi.localIP(), mask = (uint32_t)WiFi.subnetMask(); memcpy(&ip, b + 12, 4);
  for (size_t p = 240; p + 2 <= n && b[p] != 255;) { if (!b[p]) { p++; continue; } uint8_t o = b[p], l = b[p + 1]; if (p + 2 + l > n) break; if (o == 12) { host = ""; for (int i = 0; i < l; i++) host += (char)b[p + 2 + i]; } if (o == 50 && l == 4) memcpy(&ip, b + p + 2, 4); p += 2 + l; }
  xSemaphoreTake(mx, portMAX_DELAY); if (ip && (ip & mask) == (me & mask)) { Dev* d = seenMac(b + 28, ip); if (d) setName(*d, host); } xSemaphoreGive(mx);
}
static int dhS = -1, qS = -1, known = -1; static uint32_t pos = 0, sweepAt = 0, knownAt = 0;
static void scanStart() { pos = 0; known = -1; sweepAt = knownAt = millis(); }
static void scanStop() { if (dhS >= 0) close(dhS); if (qS >= 0) close(qS); dhS = qS = -1; }
static void scanStep() {   // ~0,4 с роботи: 6 адрес запитали — відповіді зібрали. Уся мережа — за 17 с, далі перебір раз на 2 хв, а знайомих — раз на 30 с
  static uint8_t b[600]; static uint16_t id = 1;
  uint32_t me = (uint32_t)WiFi.localIP(), meH = ntohl(me), maskH = ntohl((uint32_t)WiFi.subnetMask()); if (!me) { delay(500); return; }
  if (maskH < 0xFFFFFF00) maskH = 0xFFFFFF00; uint32_t netH = meH & maskH, last = netH | ~maskH; if (dhS < 0) dhS = udpOpen(67); if (qS < 0) qS = udpOpen(0);
  ArpJob j; j.me = me;
  if (pos && (pos & maskH) != netH) pos = 0;   // мережу змінили
  if (!pos && (int32_t)(millis() - sweepAt) >= 0) { pos = netH + 1; sweepAt = millis() + 120000; }
  if (pos) { for (; pos < last && j.n < 6; pos++) if (pos != meH) j.ips[j.n++] = htonl(pos); if (pos >= last) { pos = 0; knownAt = millis() + 30000; } }
  else { if (known < 0 && (int32_t)(millis() - knownAt) >= 0) { known = 0; knownAt = millis() + 30000; }
    if (known >= 0) { xSemaphoreTake(mx, portMAX_DELAY); for (; known < L.n && j.n < 6; known++) { const Dev& d = L.d[known]; if (d.seen && millis() - d.seen < 420000 && (d.ip & maskH) == netH && d.ip != meH) j.ips[j.n++] = htonl(d.ip); } if (known >= L.n) known = -1; xSemaphoreGive(mx); } }
  if (j.n) tcpip_api_call(arpAsk, &j.call);
  for (uint32_t t0 = millis(); millis() - t0 < 380; vTaskDelay(pdMS_TO_TICKS(40))) {
    sockaddr_in f{}; socklen_t fl = sizeof f; int r;
    while (dhS >= 0 && (r = recvfrom(dhS, b, sizeof b, 0, (sockaddr*)&f, &fl)) > 0) { parseDhcp(b, r); fl = sizeof f; }
    while (qS >= 0 && (r = recvfrom(qS, b, sizeof b, 0, (sockaddr*)&f, &fl)) > 0) { int p = ntohs(f.sin_port); if (p == 53 || p == 5353) parseDns(b, r, f.sin_addr.s_addr); else if (p == 137) parseNb(b, r, f.sin_addr.s_addr); fl = sizeof f; }
  }
  tcpip_api_call(arpRead, &j.call); uint32_t ask[3]; int na = 0;
  xSemaphoreTake(mx, portMAX_DELAY);
  for (int i = 0; i < j.outN; i++) { uint32_t h = ntohl(j.outIp[i]); if ((h & maskH) == netH && h != meH && h != last) seenMac(j.outMac[i], j.outIp[i]); }
  { uint8_t m[6]; WiFi.macAddress(m); seenMac(m, me); }   // сам екран
  L.at = millis() | 1;
  for (int i = 0; i < L.n && na < 3; i++) { Dev& d = L.d[i]; if (d.name[0] || d.self || d.gate || !devOn(L, d, millis()) || (d.askAt && (int32_t)(millis() - d.askAt) < (d.asks < 3 ? 120000 : 600000))) continue; d.askAt = millis() | 1; if (d.asks < 255) d.asks++; ask[na++] = htonl(d.ip); }
  xSemaphoreGive(mx); uint32_t g = (uint32_t)WiFi.gatewayIP();
  for (int i = 0; i < na; i++) {
    uint8_t q[80]; if (g && g != ask[i]) udpSend(qS, g, 53, q, ptrQuery(q, ask[i], id++, false));   // роутер може знати ім'я з DHCP
    udpSend(qS, ask[i], 5353, q, ptrQuery(q, ask[i], 0, true));                                     // iPhone, Mac, Linux, Windows 10+
    udpSend(qS, ask[i], 137, q, nbQuery(q, id++));                                                  // Windows
  }
}

// ---------- задача ----------
static void devTask(void*) {
  uint32_t nextPoll = 0, okAt = millis(), tickAt = 0; int fails = 0;
  for (;;) {
    if (WiFi.status() != WL_CONNECTED) { nextPoll = okAt = millis(); fails = 0; vTaskDelay(pdMS_TO_TICKS(500)); continue; }
    if (wantDevs || (int32_t)(millis() - nextPoll) >= 0) {
      wantDevs = false; bool ok = pollClients(), scan = L.src == SRC_SCAN; uint32_t now = millis();
      if (ok) { okAt = now; fails = 0; if (scan) scanStop(); }
      else if (++fails >= 2 && !scan && (!L.src || now - okAt > 180000)) { xSemaphoreTake(mx, portMAX_DELAY); L.src = SRC_SCAN; L.over = 0; for (int i = 0; i < L.n; i++) { Dev& d = L.d[i]; d.seen = d.at = 0; d.down = d.up = -1; } xSemaphoreGive(mx); scanStart(); scan = true; }
      nextPoll = millis() + (ok ? U.page == P_DEVS ? 3000 : 15000 : scan ? (fails < 12 ? 15000 : 60000) : 5000);
    }
    if (millis() - tickAt > 2000) { tickAt = millis(); devTick(); }
    if (L.src == SRC_SCAN) scanStep(); else vTaskDelay(pdMS_TO_TICKS(150));
  }
}
