// Starlink Monitor ESP — той самий інтерфейс, що й програма на ПК, але на звичайній платі ESP32 або ESP32-C3.
// Плата сама опитує тарілку (192.168.100.1:9201) і роутер Starlink (:9000), а ви відкриваєте її адресу в браузері.
#include <Arduino.h>
#include <WiFi.h>
#include <WiFiManager.h>
#include <WebServer.h>
#include <Update.h>
#include <Preferences.h>
#include <nvs_flash.h>
#include <esp_partition.h>
#include <ESPmDNS.h>
#include <lwip/sockets.h>
#include <time.h>
#include <vector>
#include <deque>
#include <map>
#include <set>
#include <LittleFS.h>
#include <nvs.h>
#include <fcntl.h>
#include <lwip/etharp.h>
#include <lwip/tcpip.h>
#include <lwip/priv/tcpip_priv.h>
#include <esp_random.h>
#include "page.h"
#include "board.h"

#define FW_VER "ESP-2.6"
static WebServer server(80);
static Preferences prefs;
static SemaphoreHandle_t mx;
static String dishIp = "192.168.100.1", routerIp = "", panelPass = "starlink";
static bool autoGps = false;

// ================= JSON =================
static String js(const String& s) {
  String o = "\""; o.reserve(s.length() + 8);
  for (size_t i = 0; i < s.length(); i++) { char c = s[i]; if (c == '"' || c == '\\') { o += '\\'; o += c; } else if ((uint8_t)c < 0x20) { char b[8]; snprintf(b, 8, "\\u%04x", c); o += b; } else o += c; }
  return o + "\"";
}
static String jn(double v) { if (isnan(v) || isinf(v)) return "0"; char b[24]; snprintf(b, 24, "%.4f", v); return b; }
static const char* jb(bool b) { return b ? "true" : "false"; }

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
static void pv(std::vector<uint8_t>& o, uint64_t v) { while (v >= 0x80) { o.push_back((uint8_t)(v | 0x80)); v >>= 7; } o.push_back((uint8_t)v); }

// ---------- запити до тарілки (ті самі байти, що й у ПК-версії) ----------
static std::vector<uint8_t> frameIt(const std::vector<uint8_t>& r) { std::vector<uint8_t> f = { 0, (uint8_t)(r.size() >> 24), (uint8_t)(r.size() >> 16), (uint8_t)(r.size() >> 8), (uint8_t)r.size() }; f.insert(f.end(), r.begin(), r.end()); return f; }
static std::vector<uint8_t> makeRequest(uint32_t field) { std::vector<uint8_t> r; pv(r, (1 << 3) | 0); pv(r, 1); pv(r, ((uint64_t)field << 3) | 2); pv(r, 0); return frameIt(r); }
static std::vector<uint8_t> makeCmd(uint32_t field, const std::vector<uint8_t>& in) { std::vector<uint8_t> r; pv(r, (1 << 3) | 0); pv(r, 1); pv(r, ((uint64_t)field << 3) | 2); pv(r, in.size()); r.insert(r.end(), in.begin(), in.end()); return frameIt(r); }
static std::vector<uint8_t> makeStow(bool unstow) { std::vector<uint8_t> in; if (unstow) { pv(in, (1 << 3) | 0); pv(in, 1); } return makeCmd(2002, in); }
static std::vector<uint8_t> makeInhibitGps(bool inh) { std::vector<uint8_t> in; pv(in, (1 << 3) | 0); pv(in, inh ? 1 : 0); return makeCmd(2014, in); }
static std::vector<uint8_t> makeInhibitRf(bool on) { std::vector<uint8_t> in; if (on) { pv(in, (1 << 3) | 0); pv(in, 1); } return makeCmd(2026, in); }

static thread_local std::vector<uint8_t> rxbuf;   // окремий буфер для кожного потоку (опитування і вебсервер)
// gRPC-web (тарілка): повертає повідомлення в msg (вказує всередину rxbuf — використати до наступного виклику)
static bool grpcWeb(const std::vector<uint8_t>& body, PB& msg, String& err) {
  WiFiClient c; c.setTimeout(4);
  if (!c.connect(dishIp.c_str(), 9201, 2500)) { err = "немає з'єднання з тарілкою"; return false; }
  c.printf("POST /SpaceX.API.Device.Device/Handle HTTP/1.1\r\nHost: %s:9201\r\nContent-Type: application/grpc-web+proto\r\nX-Grpc-Web: 1\r\nAccept: application/grpc-web+proto\r\nContent-Length: %u\r\nConnection: close\r\n\r\n", dishIp.c_str(), (unsigned)body.size());
  c.write(body.data(), body.size());
  String st = c.readStringUntil('\n'); if (st.indexOf(" 200") < 0) { err = "HTTP " + st.substring(9, 12); return false; }
  bool chunked = false; long clen = -1;
  while (true) { String h = c.readStringUntil('\n'); h.trim(); if (h.isEmpty()) break; h.toLowerCase(); if (h.startsWith("transfer-encoding:") && h.indexOf("chunked") > 0) chunked = true; if (h.startsWith("content-length:")) clen = h.substring(15).toInt(); }
  rxbuf.clear(); uint32_t t0 = millis(); uint8_t buf[1024];
  auto readN = [&](size_t want) { while (want && millis() - t0 < 8000) { int a = c.read(buf, want < sizeof buf ? want : sizeof buf); if (a > 0) { rxbuf.insert(rxbuf.end(), buf, buf + a); want -= a; } else if (!c.connected() && !c.available()) break; else delay(2); } };
  if (chunked) { while (millis() - t0 < 8000) { String l = c.readStringUntil('\n'); long sz = strtol(l.c_str(), nullptr, 16); if (sz <= 0) break; readN(sz); c.readStringUntil('\n'); if (rxbuf.size() > 100000) break; } }
  else if (clen >= 0) readN((size_t)clen); else readN(100000);
  c.stop();
  size_t i = 0; bool ok = false;
  while (i + 5 <= rxbuf.size()) {
    uint8_t flag = rxbuf[i]; uint32_t l = ((uint32_t)rxbuf[i + 1] << 24) | (rxbuf[i + 2] << 16) | (rxbuf[i + 3] << 8) | rxbuf[i + 4]; i += 5; if (l > rxbuf.size() - i) break;
    if (!(flag & 0x80)) { msg.p = rxbuf.data() + i; msg.n = l; ok = true; }
    else if (!ok) { err = String((const char*)rxbuf.data() + i).substring(0, min<uint32_t>(l, 80)); }
    i += l;
  }
  if (!ok && err.isEmpty()) err = "порожня відповідь";
  return ok;
}
// gRPC через HTTP/2 без шифрування (роутер Starlink, порт 9000) — перенесено з ПК-версії
static bool sendAll(int s, const uint8_t* d, size_t n) { size_t o = 0; while (o < n) { int k = send(s, d + o, n - o, 0); if (k <= 0) return false; o += k; } return true; }
static bool recvAll(int s, uint8_t* b, size_t n) { size_t o = 0; while (o < n) { int r = recv(s, b + o, n - o, 0); if (r <= 0) return false; o += r; } return true; }
static void h2frame(std::vector<uint8_t>& o, uint8_t type, uint8_t flags, uint32_t sid, const uint8_t* p, size_t n) {
  uint8_t h[9] = { (uint8_t)(n >> 16), (uint8_t)(n >> 8), (uint8_t)n, type, flags, (uint8_t)((sid >> 24) & 0x7f), (uint8_t)(sid >> 16), (uint8_t)(sid >> 8), (uint8_t)sid };
  o.insert(o.end(), h, h + 9); if (n) o.insert(o.end(), p, p + n);
}
static void hlit(std::vector<uint8_t>& o, const String& k, const String& v) { o.push_back(0); o.push_back(k.length()); o.insert(o.end(), k.begin(), k.end()); o.push_back(v.length()); o.insert(o.end(), v.begin(), v.end()); }
static bool grpcH2c(const String& ip, const std::vector<uint8_t>& fr, PB& msg, String& err) {
  int s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP); if (s < 0) { err = "socket"; return false; }
  timeval tv{ 3, 0 }; setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv); setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof tv);
  sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(9000); inet_pton(AF_INET, ip.c_str(), &a.sin_addr);
  {   // з'єднання з тайм-аутом 2,5 с, щоб «мовчазний» роутер не гальмував опитування тарілки
    int fl = fcntl(s, F_GETFL, 0); fcntl(s, F_SETFL, fl | O_NONBLOCK);
    int r = connect(s, (sockaddr*)&a, sizeof a);
    if (r != 0) {
      fd_set w; FD_ZERO(&w); FD_SET(s, &w); timeval ct{ 2, 500000 }; int e = 0; socklen_t el = sizeof e;
      if (errno != EINPROGRESS || select(s + 1, nullptr, &w, nullptr, &ct) <= 0 || getsockopt(s, SOL_SOCKET, SO_ERROR, &e, &el) != 0 || e) { close(s); err = "порт закритий"; return false; }
    }
    fcntl(s, F_SETFL, fl);
  }
  std::vector<uint8_t> out; const char* pre = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"; out.insert(out.end(), pre, pre + 24);
  h2frame(out, 4, 0, 0, nullptr, 0);
  std::vector<uint8_t> hb; hlit(hb, ":method", "POST"); hlit(hb, ":scheme", "http"); hlit(hb, ":path", "/SpaceX.API.Device.Device/Handle"); hlit(hb, ":authority", ip + ":9000"); hlit(hb, "content-type", "application/grpc"); hlit(hb, "te", "trailers");
  h2frame(out, 1, 0x4, 1, hb.data(), hb.size()); h2frame(out, 0, 0x1, 1, fr.data(), fr.size());
  if (!sendAll(s, out.data(), out.size())) { close(s); err = "send"; return false; }
  rxbuf.clear(); bool done = false; std::vector<uint8_t> p;
  for (int g = 0; g < 300 && !done; g++) {
    uint8_t h[9]; if (!recvAll(s, h, 9)) { err = "немає відповіді"; break; }
    uint32_t len = (h[0] << 16) | (h[1] << 8) | h[2]; uint8_t type = h[3], fl = h[4]; uint32_t sid = ((h[5] & 0x7f) << 24) | (h[6] << 16) | (h[7] << 8) | h[8];
    if (len > 200000) { err = "bad frame"; break; }
    p.resize(len); if (len && !recvAll(s, p.data(), len)) { err = "обрив"; break; }
    std::vector<uint8_t> o;
    if (type == 4 && !(fl & 1)) { h2frame(o, 4, 1, 0, nullptr, 0); sendAll(s, o.data(), o.size()); }
    else if (type == 6 && !(fl & 1)) { h2frame(o, 6, 1, 0, p.data(), p.size()); sendAll(s, o.data(), o.size()); }
    else if (type == 0 && sid == 1) {
      size_t pad = (fl & 0x8) && len ? p[0] : 0, off = (fl & 0x8) ? 1 : 0; if (len > off + pad) rxbuf.insert(rxbuf.end(), p.begin() + off, p.end() - pad);
      if (len) { uint8_t wu[4] = { (uint8_t)(len >> 24), (uint8_t)(len >> 16), (uint8_t)(len >> 8), (uint8_t)len }; h2frame(o, 8, 0, 0, wu, 4); h2frame(o, 8, 0, 1, wu, 4); sendAll(s, o.data(), o.size()); }
      if (fl & 1) done = true;
    }
    else if (type == 1 && sid == 1 && (fl & 1)) done = true;
    else if (type == 3 && sid == 1) { err = "RST_STREAM"; break; }
    else if (type == 7) { err = "GOAWAY"; break; }
  }
  { std::vector<uint8_t> o; uint8_t z[8] = {}; h2frame(o, 7, 0, 0, z, 8); sendAll(s, o.data(), o.size()); }
  close(s);
  size_t i = 0; bool ok = false;
  while (i + 5 <= rxbuf.size()) { uint32_t n = ((uint32_t)rxbuf[i + 1] << 24) | (rxbuf[i + 2] << 16) | (rxbuf[i + 3] << 8) | rxbuf[i + 4]; if (n > rxbuf.size() - i - 5) break; msg.p = rxbuf.data() + i + 5; msg.n = n; ok = true; i += 5 + n; }
  if (!ok && err.isEmpty()) err = rxbuf.empty() ? "порожня відповідь" : "незрозуміла відповідь";
  return ok;
}
static String refusal(bool sent, PB msg, const String& err) {
  if (!sent) return err.isEmpty() ? "немає відповіді" : err;
  PB st = SUB(msg, 2); if (!st.p) return "тарілка відповіла без підтвердження";
  uint64_t code = U64(st, 1); String m = STR(st, 2);
  if (code == 7 || code == 16) return "тарілка дозволяє це лише через застосунок Starlink (потрібен вхід в акаунт)";
  if (code == 12) return "ця тарілка не підтримує таку зміну";
  return "код " + String((unsigned)code) + (m.length() ? ": " + m : "");
}


// ================= стан =================
enum { EV_CONN = 1, EV_OBSTR = 2, EV_DEV = 3, EV_DISH = 4, EV_ROUTER = 5, EV_ALERT = 6 };
struct Ev { int64_t t; int type; String text; };
static std::deque<Ev> events;
static int64_t nowMs() { struct timeval tv; gettimeofday(&tv, nullptr); return (int64_t)tv.tv_sec * 1000 + tv.tv_usec / 1000; }
static bool timeValid() { return time(nullptr) > 1700000000; }
static void addEvent(int type, const String& text) { events.push_back({ nowMs(), type, text }); while (events.size() > 400) events.pop_front(); }   // під mx
struct Snap {
  bool dishOk = false; String state = "Тарілка не відповідає", err; uint32_t uptime = 0; float down = 0, up = 0, ping = 0, drop = 0, obstr = 0, az = 0, el = 0;
  int dis = 0; bool snrOk = false, obsNow = false, gpsInhibit = false, gpsValid = false, gpsKnown = false, stowed = false, swReady = false, heating = false;
  int gpsSats = 0, swState = 0, rebootHour = 0, deferral = 0; String sw, hw, alerts, dishId, diag = "{}";
};
static Snap S;

// ---------- пристрої: усе, що плата знає про кожен пристрій мережі (зберігається у пам'яті плати) ----------
#define OFFLINE_MS 300000UL     // пристрій «у мережі», якщо його бачили за останні 5 хв
#define MAXDEV 160
struct Dev {
  String mac, ip, rname, host, iface;            // rname — ім'я від роутера Starlink, host — з DHCP / mDNS / NetBIOS
  int signal = 0; bool blocked = false;
  float down = -1, up = -1; uint64_t prx = 0, ptx = 0; uint32_t pt = 0;
  uint32_t seenMs = 0, routerMs = 0, nameTryMs = 0; uint8_t nameTries = 0;
  bool newPending = false; uint32_t newAt = 0;
  int64_t first = 0, last = 0; uint32_t onTotal = 0, onToday = 0; int onDay = 0, seenDay = 0;
  String nick; bool trusted = false; int64_t lts = 0;            // підпис («моє», ім'я) і час його зміни (мс)
  int day = 0; double dDown = 0, dUp = 0; int mon = 0; double mDown = 0, mUp = 0;   // трафік пристрою
};
static std::map<String, Dev> devs;               // MAC -> пристрій
struct RLabel { String nick; bool trusted = false; int64_t ts = 0; };
static std::map<String, RLabel> remoteLabels;    // підписи з телефону/ПК для пристроїв, яких плата ще не бачила (ключ синхронізації)
static String routerStatus = "роутер ще не опитано"; static int routerUp = -1; static uint32_t routerOkMs = 0;
static String scanStatus = "сканую мережу…";
static String myMac;
static bool dbEmptyAtBoot = true, learningDone = false;
static volatile bool needSave = false; static uint32_t saveAt = 0;
static volatile bool syncSoon = false;
static int ymd() { if (!timeValid()) return 0; struct tm t; time_t now = time(nullptr); localtime_r(&now, &t); return (t.tm_year + 1900) * 10000 + (t.tm_mon + 1) * 100 + t.tm_mday; }
static int ymdh() { if (!timeValid()) return 0; struct tm t; time_t now = time(nullptr); localtime_r(&now, &t); return ((t.tm_year + 1900) * 10000 + (t.tm_mon + 1) * 100 + t.tm_mday) * 100 + t.tm_hour; }

// ---------- статистика по днях і годинах ----------
struct DayRec { int d = 0; double down = 0, up = 0; uint16_t maxDev = 0, uniq = 0; uint32_t off = 0, obs = 0; double pingSum = 0; uint32_t pingN = 0; };
struct HourRec { int h = 0; double down = 0, up = 0; uint16_t devs = 0; double pingSum = 0; uint32_t pingN = 0; };
static std::deque<DayRec> days; static std::deque<HourRec> hours;
static DayRec dummyDay; static HourRec dummyHour;
static DayRec& dayRec() {   // під mx
  int d = ymd(); if (!d) return dummyDay;
  if (days.empty() || days.back().d != d) { DayRec r; r.d = d; days.push_back(r); while (days.size() > 62) days.pop_front(); }
  return days.back();
}
static HourRec& hourRec() {
  int h = ymdh(); if (!h) return dummyHour;
  if (hours.empty() || hours.back().h != h) { HourRec r; r.h = h; hours.push_back(r); while (hours.size() > 48) hours.pop_front(); }
  return hours.back();
}

// ---------- допоміжне ----------
static String clean(const String& s, size_t maxLen) {   // прибирає керівні символи й теги з того, що прийшло з мережі
  String o; o.reserve(s.length());
  for (size_t i = 0; i < s.length() && o.length() < maxLen; i++) { char c = s[i]; if ((uint8_t)c < 0x20 || c == 0x7f || c == '<' || c == '>') continue; o += c; }
  if (o.length() >= maxLen) {   // не різати літеру навпіл
    int n = o.length(), i = n - 1; while (i > 0 && ((uint8_t)o[i] & 0xC0) == 0x80) i--;
    uint8_t lead = o[i]; int need = lead >= 0xF0 ? 4 : lead >= 0xE0 ? 3 : lead >= 0xC0 ? 2 : 1; if (n - i < need) o.remove(i);
  }
  o.trim(); return o;
}
static String lowerU8(const String& s) {   // як toLowerCase у Java: латиниця й кирилиця
  String o; o.reserve(s.length());
  for (size_t i = 0; i < s.length(); i++) {
    uint8_t c = s[i];
    if (c < 0x80) { o += (char)tolower(c); continue; }
    if ((c & 0xE0) == 0xC0 && i + 1 < s.length()) {
      uint16_t u = ((c & 0x1F) << 6) | (s[i + 1] & 0x3F);
      if (u >= 0x410 && u <= 0x42F) u += 0x20; else if (u >= 0x400 && u <= 0x40F) u += 0x50; else if (u == 0x490) u = 0x491;
      o += (char)(0xC0 | (u >> 6)); o += (char)(0x80 | (u & 0x3F)); i++; continue;
    }
    o += (char)c;
  }
  return o;
}
static String syncKey(const Dev& d) {   // той самий ключ, що в застосунку Android і програмі на ПК
  String m = d.mac.substring(0, 8); m.toLowerCase();
  return m + "|" + lowerU8(d.rname.length() ? d.rname : d.ip);
}
static bool online(const Dev& d) { return d.mac == myMac || (d.seenMs && millis() - d.seenMs < OFFLINE_MS); }
static String gwIp();
static String dname(const Dev& d) {
  if (d.nick.length()) return d.nick; if (d.rname.length()) return d.rname; if (d.host.length()) return d.host;
  if (d.mac == myMac) return "Starlink Monitor (ця плата)";
  if (d.ip.length() && d.ip == gwIp()) return "Роутер (шлюз мережі)";
  return "(ім'я невідоме)";
}
static String guessType(const Dev& d) {
  const String& mac = d.mac; String h = d.rname + " " + d.host; h.toLowerCase();
  if (mac == myMac) return "Ця плата (Starlink Monitor ESP)";
  if (d.ip.length() && d.ip == gwIp()) return "Роутер";
  if (h.indexOf("iphone") >= 0) return "iPhone"; if (h.indexOf("ipad") >= 0) return "iPad"; if (h.indexOf("macbook") >= 0 || h.indexOf("imac") >= 0) return "Mac";
  if (h.indexOf("galaxy") >= 0 || h.indexOf("redmi") >= 0 || h.indexOf("poco") >= 0 || h.indexOf("android") >= 0 || h.indexOf("xiaomi") >= 0 || h.indexOf("samsung") >= 0 || h.indexOf("huawei") >= 0 || h.indexOf("oppo") >= 0 || h.indexOf("realme") >= 0) return "Android-телефон";
  if (h.indexOf("desktop") >= 0 || h.indexOf("laptop") >= 0 || h.indexOf("pc") >= 0 || h.indexOf("win") >= 0) return "Комп'ютер"; if (h.indexOf("tv") >= 0) return "Телевізор";
  if (h.indexOf("esp") >= 0) return "Плата ESP";
  unsigned b0 = strtoul(mac.substring(0, 2).c_str(), nullptr, 16); if (b0 & 2) return "Телефон / планшет / ноутбук";
  return "Пристрій";
}
static void applyRemote(Dev& d) {   // під mx: підпис з телефону/ПК, що чекав на цей пристрій
  if (remoteLabels.empty()) return;
  auto it = remoteLabels.find(syncKey(d)); if (it == remoteLabels.end()) return;
  if (it->second.ts > d.lts) { d.nick = it->second.nick; d.trusted = it->second.trusted; d.lts = it->second.ts; needSave = true; }
  remoteLabels.erase(it);
}
static Dev& getDev(const String& mac) {   // під mx
  auto it = devs.find(mac); if (it != devs.end()) return it->second;
  if (devs.size() >= MAXDEV) {   // місце закінчилося: забуваємо найдавніший чужий пристрій без підпису
    auto victim = devs.end();
    for (auto i = devs.begin(); i != devs.end(); ++i) { const Dev& x = i->second; if (online(x) || x.trusted || x.nick.length()) continue; if (victim == devs.end() || x.last < victim->second.last) victim = i; }
    if (victim == devs.end()) for (auto i = devs.begin(); i != devs.end(); ++i) { if (online(i->second) || i->first == myMac) continue; if (victim == devs.end() || i->second.last < victim->second.last) victim = i; }
    if (victim != devs.end()) devs.erase(victim);
  }
  Dev& d = devs[mac]; d.mac = mac;
  if (mac != myMac) { d.newPending = true; d.newAt = millis(); }
  needSave = true;
  return d;
}
static void noteSeen(Dev& d) {   // під mx: пристрій щойно відповів / з'явився у списку роутера
  uint32_t now = millis(); d.seenMs = now ? now : 1;
  if (timeValid()) { int64_t t = time(nullptr); if (!d.first) d.first = t; d.last = t; int td = ymd(); if (d.seenDay != td) { d.seenDay = td; dayRec().uniq++; } }
}
static void addTraffic(Dev& d, double down, double up) {
  int t = ymd(); if (!t) return;
  if (d.day != t) { d.day = t; d.dDown = d.dUp = 0; } if (d.mon != t / 100) { d.mon = t / 100; d.mDown = d.mUp = 0; }
  d.dDown += down; d.dUp += up; d.mDown += down; d.mUp += up;
}
static double todayBytes(const Dev& d) { return d.day == ymd() ? d.dDown + d.dUp : 0; }
static double monthBytes(const Dev& d) { return d.mon == ymd() / 100 ? d.mDown + d.mUp : 0; }
static String normMac(const String& raw) {
  if (raw.length() == 6) { char b[20]; snprintf(b, 20, "%02X:%02X:%02X:%02X:%02X:%02X", (uint8_t)raw[0], (uint8_t)raw[1], (uint8_t)raw[2], (uint8_t)raw[3], (uint8_t)raw[4], (uint8_t)raw[5]); return b; }
  String m = raw; m.toUpperCase(); m.replace("-", ":"); return m;
}
static String macStr(const uint8_t* m) { char b[20]; snprintf(b, 20, "%02X:%02X:%02X:%02X:%02X:%02X", m[0], m[1], m[2], m[3], m[4], m[5]); return b; }
static bool validMac(const String& m) { return m.length() == 17 && m != "00:00:00:00:00:00" && m != "FF:FF:FF:FF:FF:FF" && !(strtoul(m.substring(0, 2).c_str(), nullptr, 16) & 1); }
static String gwIp() { return routerIp.length() ? routerIp : WiFi.gatewayIP().toString(); }


// ---------- опитування тарілки ----------
static void dishEvents(const Snap& s) {
  static bool init = false, prevOk = false, prevObs = false; static int64_t offSince = 0, obsSince = 0, lossSince = 0; static String prevState, prevAlerts, prevSw; static int prevInh = -1, prevValid = -1, prevStow = -1, prevSwState = -1; static bool prevReady = false;
  int64_t now = time(nullptr);
  auto dur = [](int64_t s) { return s < 60 ? String((int)s) + " с" : s < 3600 ? String((int)(s / 60)) + " хв" : String((int)(s / 3600)) + " год " + String((int)(s % 3600 / 60)) + " хв"; };
  if (!init) { init = true; prevOk = s.dishOk; prevState = s.state; prevAlerts = s.alerts; prevObs = s.obsNow; prevInh = s.gpsInhibit; prevValid = s.gpsValid; addEvent(EV_DISH, s.dishOk ? "Плату запущено, тарілка на зв'язку" : "Плату запущено, тарілка не відповідає"); return; }
  if (prevOk && !s.dishOk) { offSince = now; addEvent(EV_CONN, "Тарілка перестала відповідати"); }
  if (!prevOk && s.dishOk) addEvent(EV_CONN, "Тарілка знову відповідає" + (offSince ? " — не було " + dur(now - offSince) : String()));
  if (s.dishOk && prevOk && s.state != prevState) {
    bool wasOk = prevState == "Підключено", isOk = s.state == "Підключено";
    if (wasOk && !isOk) { lossSince = now; addEvent(EV_CONN, "Зв'язок із супутниками пропав: " + s.state); }
    else if (!wasOk && isOk) addEvent(EV_CONN, "Зв'язок із супутниками відновлено" + (lossSince ? " — не було " + dur(now - lossSince) : String()));
    else addEvent(EV_DISH, "Стан тарілки: " + s.state);
  }
  if (s.dishOk) {
    if (!prevObs && s.obsNow) obsSince = now;
    if (prevObs && !s.obsNow && obsSince && now - obsSince >= 3) addEvent(EV_OBSTR, "Перешкода на шляху сигналу тривала " + dur(now - obsSince));
    if (s.alerts != prevAlerts) {
      auto has = [](const String& list, const String& x) { return ("," + list + ",").indexOf(", " + x + ",") >= 0 || ("," + list + ",").indexOf("," + x + ",") >= 0; };
      int p = 0; while (p < (int)s.alerts.length()) { int e = s.alerts.indexOf(", ", p); if (e < 0) e = s.alerts.length(); String x = s.alerts.substring(p, e); if (x.length() && !has(prevAlerts, x)) addEvent(EV_ALERT, "Попередження тарілки: " + x); p = e + 2; }
      p = 0; while (p < (int)prevAlerts.length()) { int e = prevAlerts.indexOf(", ", p); if (e < 0) e = prevAlerts.length(); String x = prevAlerts.substring(p, e); if (x.length() && !has(s.alerts, x)) addEvent(EV_DISH, "Попередження зникло: " + x); p = e + 2; }
    }
    if (prevInh != -1 && (int)s.gpsInhibit != prevInh) addEvent(EV_DISH, s.gpsInhibit ? "GPS вимкнено — тарілка його ігнорує" : "GPS знову увімкнено");
    else if (!s.gpsInhibit && prevValid != -1 && (int)s.gpsValid != prevValid) addEvent(s.gpsValid ? EV_DISH : EV_ALERT, s.gpsValid ? "GPS знову визначає положення" : "GPS втратив фіксацію (можливо, глушіння)");
    if (prevSw.length() && s.sw.length() && s.sw != prevSw) addEvent(EV_DISH, "Прошивку тарілки оновлено: " + prevSw + " → " + s.sw);
    if (prevSwState != -1 && s.swState != prevSwState) { if (s.swState == 2) addEvent(EV_DISH, "Тарілка завантажує оновлення прошивки"); if (s.swState == 8) addEvent(EV_ALERT, "Помилка оновлення прошивки тарілки"); }
    if (s.swReady && !prevReady) addEvent(EV_DISH, "Оновлення прошивки готове до встановлення. Встановиться автоматично у вікно оновлень.");
    if (s.sw.length()) prevSw = s.sw; prevSwState = s.swState; prevReady = s.swReady;
    if (prevStow != -1 && (int)s.stowed != prevStow) addEvent(EV_DISH, s.stowed ? "Тарілку складено" : "Тарілку розкладено"); prevStow = s.stowed;
    prevState = s.state; prevAlerts = s.alerts; prevObs = s.obsNow; prevInh = s.gpsInhibit; prevValid = s.gpsValid;
  }
  prevOk = s.dishOk;
}

static void dishStats(const Snap& s) {   // під mx: щосекундний облік для статистики по днях і годинах
  static uint32_t last = 0; uint32_t now = millis(); float dt = last ? (now - last) / 1000.f : 1; last = now; if (dt > 5) dt = 5;
  if (!timeValid()) return;
  DayRec& d = dayRec(); HourRec& h = hourRec();
  if (s.dishOk) { double dn = s.down * 1e6 / 8 * dt, up = s.up * 1e6 / 8 * dt; d.down += dn; d.up += up; h.down += dn; h.up += up; }
  if (!s.dishOk || s.state != "Підключено") d.off += (uint32_t)lroundf(dt);
  if (s.dishOk && s.obsNow) d.obs += (uint32_t)lroundf(dt);
  if (s.dishOk && s.state == "Підключено" && s.ping > 0 && s.ping < 5000) { d.pingSum += s.ping; d.pingN++; h.pingSum += s.ping; h.pingN++; }
}

static void pollDish() {
  Snap s; PB msg; String err;
  if (grpcWeb(makeRequest(1004), msg, err)) {
    PB st; if (field(msg, 2004, nullptr, &st)) {
      s.dishOk = true; int state = (int)U64(st, 1006); if (!state) state = 1;
      s.state = state == 1 ? "Підключено" : state == 2 ? "Шукає супутники" : state == 3 ? "Завантажується" : "Невідомо";
      s.drop = F0(st, 1003); s.down = F0(st, 1007) / 1e6f; s.up = F0(st, 1008) / 1e6f; s.ping = F0(st, 1009);
      s.uptime = (uint32_t)U64(SUB(st, 2), 1); s.stowed = U64(st, 1010) != 0; s.az = F0(st, 1011); s.el = F0(st, 1012);
      PB gs; s.gpsKnown = true; if (field(st, 1015, nullptr, &gs)) { s.gpsValid = U64(gs, 1) != 0; s.gpsSats = (int)U64(gs, 2); s.gpsInhibit = U64(gs, 4) != 0; }
      s.snrOk = U64(st, 1018) != 0;
      PB ob = SUB(st, 1004); s.obstr = F0(ob, 1); s.obsNow = U64(ob, 5) != 0;
      PB di = SUB(st, 1); s.hw = STR(di, 2); s.sw = STR(di, 3); String id = STR(di, 1), country = STR(di, 4); uint64_t boots = U64(di, 8);
      PB al = SUB(st, 1005);
      static const struct { int f; const char* n; } A[] = { {1,"мотори заклинило"},{2,"вимкнення через перегрів"},{3,"тротлінг через нагрів"},{4,"незвичне місце"},{5,"щогла не вертикальна"},{6,"повільний Ethernet"},{18,"Ethernet лише 100 Мбіт/с"},{10,"перегрів блока живлення"},{16,"слабкий струм моторів"},{17,"сигнал слабший за очікуваний"},{20,"вода в тарілці"},{21,"вода в роутері"},{22,"повільний порт роутера"},{23,"немає Ethernet-з'єднання"},{7,"роумінг"} };
      for (auto& a : A) if (U64(al, a.f)) { if (s.alerts.length()) s.alerts += ", "; s.alerts += a.n; }
      String info; static const struct { int f; const char* n; } I[] = { {9,"працює підігрів (тане сніг)"},{11,"режим енергозбереження"},{8,"чекає встановлення оновлення"},{19,"карту перешкод скинуто"} };
      for (auto& a : I) if (U64(al, a.f)) { if (info.length()) info += ", "; info += a.n; if (a.f == 9) s.heating = true; }
      s.swState = (int)U64(st, 1021); s.swReady = U64(st, 1030) != 0;
      PB cf; bool hasCfg = field(st, 2000, nullptr, &cf); if (hasCfg) { s.rebootHour = (int)U64(cf, 9); s.deferral = U64(cf, 7) ? 1 : 0; }
      // технічні дані для «Діагностики»
      auto en = [](uint64_t v, std::initializer_list<const char*> l) -> String { size_t i = 0; for (auto x : l) { if (i++ == v) return x; } return "код " + String((unsigned)v); };
      auto lim = [](uint64_t v) -> String { switch (v) { case 0: case 1: return "немає"; case 2: return "обмеження тарифу"; case 3: return "ваш ліміт"; case 5: return "перевищено ліміт даних"; case 6: return "низька швидкість за тарифом"; default: return "код " + String((unsigned)v); } };
      uint64_t mob = U64(st, 1017), cos = U64(st, 1020), swu = U64(st, 1021), rr = U64(st, 1032), dl = U64(st, 1044), ul = U64(st, 1045), dis = U64(st, 1024), eth = U64(st, 1016); s.dis = (int)dis;
      s.dishId = id;
      String d = "{\"hw\":" + js(s.hw) + ",\"sw\":" + js(s.sw) + ",\"id\":" + js(id) + ",\"country\":" + js(country) + ",\"bootcount\":" + String((unsigned)boots) + ",\"uptime\":" + String(s.uptime) + ",\"eth\":" + String((unsigned)eth);
      d += ",\"mobility\":" + js(en(mob, { "стаціонарна", "переносна", "мобільна (в русі)" })) + ",\"service\":" + js(en(cos, { "невідомо", "домашній", "бізнес", "бізнес+", "авіація" }));
      d += ",\"update\":" + js(en(swu, { "невідомо", "актуальна", "завантажує", "перевіряє", "записує", "перевіряє після запису", "потрібен перезапуск", "вимкнено", "помилка" }));
      d += ",\"rebootReason\":" + js(en(rr, { "—", "вручну", "втрата зв'язку", "оновлення (одразу)", "оновлення (за розкладом)", "із застосунку", "EMC", "скидання до заводських", "тест", "перегрів / живлення", "збій процесу", "радіочастина не готова", "втрата зв'язку (відкладено)", "оновлення", "збій", "збій", "збій", "збій ядра" }));
      d += ",\"dlLimit\":" + js(lim(dl)) + ",\"ulLimit\":" + js(lim(ul));
      d += ",\"disabled\":" + js(dis <= 1 ? String("ні") : en(dis, { "—", "ні", "немає активного акаунта", "задалеко від адреси", "в океані", "код 5", "країна заблокована", "перевищено дані", "сота вимкнена", "код 9", "роумінг обмежено", "невідоме місце", "акаунт вимкнено", "застаріла версія", "рухається надто швидко", "обмеження над авіацією", "зона заблокована" }));
      d += ",\"snrLow\":" + js(U64(st, 1022) ? "так — сигнал постійно слабкий" : "ні") + ",\"heating\":" + js(s.heating ? "працює" : "не працює");
      if (hasCfg) { d += ",\"snowMelt\":" + js(en(U64(cf, 1), { "авто", "завжди увімкнений", "вимкнений" })) + ",\"powerSave\":" + js(U64(cf, 6) ? "увімкнено" : "вимкнено") + ",\"rebootHour\":" + js(String((int)U64(cf, 9)) + ":00 (UTC)"); }
      d += ",\"alerts\":" + js(s.alerts.length() ? s.alerts : String("немає")) + ",\"info\":" + js(info.length() ? info : String("—")) + ",\"firstSlot\":" + jn(F0(st, 1002)) + "}";
      s.diag = d;
    } else s.err = "незрозуміла відповідь";
  } else s.err = err;
  xSemaphoreTake(mx, portMAX_DELAY); dishEvents(s); dishStats(s); S = s; xSemaphoreGive(mx);
  // авто-GPS: тарілка знову ввімкнула GPS — вимикаємо
  static uint32_t autoAt = 0, autoWait = 0; static int fails = 0;
  if (autoGps && s.dishOk && s.gpsKnown && !s.gpsInhibit && millis() - autoAt >= autoWait) {
    PB m; String e; bool ok = grpcWeb(makeInhibitGps(true), m, e);   // чи справді вимкнувся — видно з наступного опитування
    xSemaphoreTake(mx, portMAX_DELAY);
    if (ok) { fails = 0; autoAt = millis(); autoWait = 20000; addEvent(EV_DISH, "GPS автоматично вимкнено — тарілка знову його увімкнула (перезапуск або оновлення)"); }
    else { fails++; autoAt = millis(); autoWait = fails < 3 ? 30000 : 300000; if (fails == 1) addEvent(EV_ALERT, "Не вдалося автоматично вимкнути GPS — спробую ще"); }
    xSemaphoreGive(mx);
  }
}

// ---------- карта перешкод ----------
static int mapRows = 0, mapCols = 0; static float mapMinEl = 25; static std::vector<int16_t> mapV;   // якість ×1000, -1 = не бачила
static bool pollMap() {
  PB msg; String err; if (!grpcWeb(makeRequest(2008), msg, err)) return false;
  PB m; if (!field(msg, 2008, nullptr, &m)) return false;
  int rows = (int)U64(m, 1), cols = (int)U64(m, 2); float me = F32(m, 4); if (rows <= 0 || cols <= 0 || rows * cols > 40000) return false;
  std::vector<int16_t> v; v.reserve(rows * cols);
  const uint8_t* p = m.p; const uint8_t* e = m.p + m.n; uint32_t f; int wt; uint64_t x; PB b;
  auto put = [&](float y) { v.push_back(isnan(y) || y < 0 ? -1 : (int16_t)constrain((int)(y * 1000), 0, 30000)); };
  while (next(p, e, f, wt, x, b)) if (f == 3) { if (wt == 2) for (size_t i = 0; i + 4 <= b.n; i += 4) { float y; memcpy(&y, b.p + i, 4); put(y); } else if (wt == 5) { uint32_t u = (uint32_t)x; float y; memcpy(&y, &u, 4); put(y); } }
  if ((int)v.size() != rows * cols) return false;
  xSemaphoreTake(mx, portMAX_DELAY); mapRows = rows; mapCols = cols; if (!isnan(me) && me > 0) mapMinEl = me; mapV.swap(v); xSemaphoreGive(mx);
  return true;
}

// ---------- роутер: імена, тип підключення, трафік ----------
static void pollRouter() {
  PB msg; String err; bool ok = false; String src;
  if (grpcH2c(gwIp(), makeRequest(3002), msg, err)) ok = true, src = "роутер Starlink";
  else { String e2; if (grpcWeb(makeRequest(3002), msg, e2)) ok = true, src = "тарілку"; else err += "; тарілка: " + e2; }
  PB wc; if (ok && !field(msg, 3002, nullptr, &wc)) { ok = false; err = "без списку клієнтів"; }
  xSemaphoreTake(mx, portMAX_DELAY);
  uint32_t now = millis();
  if (!ok) {
    routerStatus = "Роутер Starlink не віддає список (" + err + ") — пристрої знаходжу скануванням мережі";
    if (routerUp == 1) addEvent(EV_ROUTER, "Немає зв'язку з роутером Starlink");
    routerUp = 0;
    for (auto& [m, d] : devs) if (d.routerMs && now - d.routerMs > 45000) { d.down = d.up = -1; }
    xSemaphoreGive(mx); return;
  }
  if (routerUp == 0) addEvent(EV_ROUTER, "Зв'язок з роутером Starlink відновлено"); routerUp = 1; routerOkMs = now;
  const uint8_t* p = wc.p; const uint8_t* e = wc.p + wc.n; uint32_t f; int wt; uint64_t v; PB b; int n = 0;
  while (next(p, e, f, wt, v, b)) if (f == 1 && wt == 2) {
    PB c = b; String mac = normMac(STR(c, 2)), ip = clean(STR(c, 3), 40), name = clean(STR(c, 1), 60);
    if (mac.indexOf('X') >= 0 || !validMac(mac)) continue;
    Dev& d = getDev(mac); n++;
    if (ip.length()) d.ip = ip;
    if (name.length()) d.rname = name;
    d.routerMs = now; noteSeen(d); applyRemote(d);
    int swt = 0; uint64_t sv = 0; if (field(c, 4, &sv, nullptr, &swt)) { if (swt == 5) { uint32_t u = (uint32_t)sv; float x; memcpy(&x, &u, 4); d.signal = isnan(x) ? 0 : (int)lroundf(x); } else d.signal = (int)(int32_t)sv; }
    uint64_t ifc = U64(c, 9); d.iface = ifc == 1 ? "Кабель" : ifc == 2 ? "Wi-Fi 2.4 ГГц" : ifc == 3 ? "Wi-Fi 5 ГГц" : ""; d.blocked = U64(c, 42) != 0;
    uint64_t rx = 0, tx = 0; bool hasB = false; PB rs, ts; int w1 = 0, w2 = 0;
    if (field(c, 5, nullptr, &rs, &w1) && field(c, 6, nullptr, &ts, &w2) && w1 == 2 && w2 == 2) { rx = U64(rs, 1); tx = U64(ts, 1); hasB = true; }
    else if (field(c, 13) && field(c, 14)) { rx = U64(c, 13); tx = U64(c, 14); hasB = true; }
    if (hasB && d.pt && rx >= d.prx && tx >= d.ptx && now > d.pt) {
      float dt = (now - d.pt) / 1000.f; double dn = (double)(tx - d.ptx), up = (double)(rx - d.prx);
      if (dt < 120) { d.down = dn * 8.f / dt / 1e6f; d.up = up * 8.f / dt / 1e6f; } else { d.down = d.up = 0; }
      if (dn + up < 5e11) addTraffic(d, dn, up);
    }
    if (hasB) { d.prx = rx; d.ptx = tx; d.pt = now; }
  }
  for (auto& [m, d] : devs) if (d.routerMs != now) { d.down = d.up = -1; d.pt = 0; }
  routerStatus = "✔ Імена отримано через " + src + " (" + String(n) + ")";
  xSemaphoreGive(mx);
}
static volatile uint32_t hbNet = 0, hbLan = 0, hbSync = 0, hbLoop = 0;
static volatile uint32_t bootPressMs = 0, restartReq = 0;   // коротке натискання BOOT; запит на перезапуск   // коли кожна частина програми востаннє «відмітилась»
#include "lan.h"
#include "store.h"
#include "sync.h"
#include "leds.h"

static volatile bool needMap = false;
static void netTask(void*) {
  uint32_t lastRouter = 0, lastSave = millis(); bool timeFixed = false;
  for (;;) {
    uint32_t t0 = millis(); hbNet = t0;
    if (!timeFixed && timeValid()) {   // години з'явилися: події, записані до цього, отримують справжній час
      timeFixed = true; int64_t boot = nowMs() - millis();
      xSemaphoreTake(mx, portMAX_DELAY); for (auto& e : events) if (e.t < 1000000000000LL) e.t += boot; xSemaphoreGive(mx);
    }
    if (WiFi.status() == WL_CONNECTED) {
      pollDish();
      if (millis() - lastRouter > 15000 || lastRouter == 0) { pollRouter(); lastRouter = millis(); }
      if (needMap) { pollMap(); needMap = false; }
    }
    // у пам'ять плати: раз на 15 хв, а після зміни підписів — за пів хвилини
    if (needSave && !saveAt) saveAt = millis() + 30000;
    if (timeValid() && (millis() - lastSave > 900000 || (saveAt && (int32_t)(millis() - saveAt) >= 0))) { saveAll(); lastSave = millis(); saveAt = 0; }
    int32_t wait = 1000 - (int32_t)(millis() - t0); vTaskDelay(pdMS_TO_TICKS(wait > 100 ? wait : 100));
  }
}

// ================= безпека панелі =================
static bool weakPass() { return panelPass.length() < 6 || panelPass == "starlink" || panelPass == "admin" || panelPass == "123456" || panelPass == "12345678" || panelPass == "password"; }
struct AuthFail { uint8_t n = 0; uint32_t first = 0, until = 0; };
static std::map<uint32_t, AuthFail> authFails;
static bool hostOk(const String& h) {   // захист від «DNS rebinding»: чужий сайт під своєю назвою не отримає доступу
  String x = h; int c = x.lastIndexOf(':'); if (c >= 0) x = x.substring(0, c); x.toLowerCase(); if (!x.length()) return true;
  bool lit = true; for (size_t i = 0; i < x.length(); i++) if (!isdigit((uint8_t)x[i]) && x[i] != '.') lit = false;
  if (lit || x.indexOf('.') < 0) return true;
  for (const char* s : { ".local", ".lan", ".home", ".home.arpa", ".localdomain", ".internal" }) if (x.endsWith(s)) return true;
  return false;
}
static bool sameSite(const String& url, const String& host) { return url.startsWith("http://" + host + "/") || url == "http://" + host; }
static const char* FORGOT = "<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width\"><body style=\"background:#000;color:#eee;font:16px sans-serif;padding:20px;max-width:520px\"><h3>Потрібен пароль панелі</h3><p>Логін: <b>admin</b>.</p><p><b>Забули пароль?</b> Підійдіть до плати й затисніть кнопку <b>BOOT</b> на 10 секунд (плата має бути ввімкнена). Коли всі три лампочки загоряться, відпустіть. <b>Плата зітре все</b>: Wi-Fi, пароль, код синхронізації, налаштування, імена пристроїв і статистику. Потім підключіться до мережі «Starlink-Monitor», налаштуйте Wi-Fi знову й увійдіть зі стандартним паролем <b>starlink</b>.</p><p>Скинути пароль можна лише кнопкою на самій платі — через мережу це неможливо.</p><p><a style=\"color:#5b9bff\" href=\"/\">Спробувати знову</a></p>";
static bool guard() {   // пароль панелі + захист від запитів з чужих сайтів + пауза після багатьох невдалих входів
  uint32_t ip = (uint32_t)server.client().remoteIP(), now = millis();
  auto it = authFails.find(ip); if (it != authFails.end() && it->second.until && it->second.until - now <= 600000) { server.send(429, "text/plain; charset=utf-8", "Забагато невдалих спроб входу. Зачекайте 10 хвилин."); return false; }
  String host = server.header("Host");
  if (!hostOk(host)) { server.send(403, "text/plain", "forbidden host"); return false; }
  if (panelPass.length() && !server.authenticate("admin", panelPass.c_str())) {
    if (server.hasHeader("Authorization")) { AuthFail& a = authFails[ip]; if (!a.first || now - a.first > 600000) { a.first = now; a.n = 0; } if (++a.n >= 10) a.until = now + 600000; if (authFails.size() > 32) authFails.clear(); }
    server.requestAuthentication(BASIC_AUTH, "Starlink Monitor", FORGOT); return false;
  }
  String org = server.header("Origin"), ref = server.header("Referer");
  if (org.length() && org != "http://" + host) { server.send(403, "text/plain", "forbidden"); return false; }
  if (!org.length() && ref.length() && !sameSite(ref, host)) { server.send(403, "text/plain", "forbidden"); return false; }
  return true;
}
// Поки пароль стандартний (нова плата або пароль скинули), змінити пароль, адреси й код синхронізації можна лише після
// короткого натискання кнопки BOOT на самій платі (діє 5 хвилин) — інакше будь-хто в мережі встиг би «забрати» плату собі.
static bool ownerNear() { return bootPressMs && millis() - bootPressMs < 300000; }
static const char* NEEDBOOT = "Натисніть коротко кнопку BOOT на платі й за 5 хвилин збережіть новий пароль. Так плата знає, що це ви, а не хтось у мережі.";
static const char* DENY = "Спершу змініть пароль панелі (червона смуга вгорі сторінки). Зі стандартним паролем будь-хто в мережі Starlink міг би керувати тарілкою.";

// ================= відповіді інтерфейсу (той самий формат, що в ПК-версії) =================
static String stateJson() {
  xSemaphoreTake(mx, portMAX_DELAY);
  Snap& s = S; String o; o.reserve(6144);
  o = "{\"dishOk\":" + String(jb(s.dishOk)) + ",\"state\":" + js(s.dishOk ? s.state : String("Тарілка не відповідає")) + ",\"uptime\":" + String(s.uptime) + ",\"down\":" + jn(s.down) + ",\"up\":" + jn(s.up) + ",\"ping\":" + jn(s.ping) + ",\"drop\":" + jn(s.drop);
  o += ",\"snrOk\":" + String(jb(s.snrOk)) + ",\"obstr\":" + jn(s.obstr) + ",\"obstructedNow\":" + jb(s.obsNow) + ",\"gpsInhibit\":" + jb(s.gpsInhibit) + ",\"gpsValid\":" + jb(s.gpsValid) + ",\"gpsSats\":" + String(s.gpsSats);
  o += ",\"ver\":\"" FW_VER "\",\"swState\":" + String(s.swState) + ",\"swReady\":" + jb(s.swReady) + ",\"rebootHour\":" + String(s.rebootHour) + ",\"deferral\":" + String(s.deferral) + ",\"sw\":" + js(s.sw);
  o += ",\"newVer\":\"\",\"updNotes\":\"\",\"cfgLocked\":false,\"checkUpd\":false,\"autoGps\":" + String(jb(autoGps)) + ",\"stowed\":" + jb(s.stowed) + ",\"az\":" + jn(s.az) + ",\"el\":" + jn(s.el);
  o += ",\"alerts\":" + js(s.alerts) + ",\"syncStatus\":" + js(routerStatus + " · " + scanStatus) + ",\"pairCode\":" + js(pairCode) + ",\"syncInfo\":" + js(syncInfo) + ",\"weakPass\":" + jb(weakPass()) + ",\"leds\":" + ledsJson() + ",\"ledsOff\":" + String(jb(ledsOff)) + ",\"board\":\"" BOARD_NAME "\",\"pins\":[" + String(PIN_LED_NET) + "," + String(PIN_LED_GPS) + "," + String(PIN_LED_BRD) + "]" + ",\"known\":" + String(devs.size()) + ",\"devices\":[";
  double today = 0; bool first = true;
  for (auto& [mac, d] : devs) {
    if (!online(d)) continue;
    double tb = todayBytes(d); today += tb;
    String conn = d.iface.length() ? d.iface + (d.signal ? ", " + String(d.signal) + " дБм" : "") : (mac == myMac ? "ця плата" : routerUp == 1 ? "у мережі (не через Wi-Fi роутера)" : "у мережі");
    if (!first) o += ","; first = false;
    o += "{\"key\":" + js(mac) + ",\"name\":" + js(dname(d)) + ",\"nick\":" + js(d.nick) + ",\"ip\":" + js(d.ip) + ",\"conn\":" + js(conn) + ",\"mac\":" + js(mac) + ",\"type\":" + js(guessType(d)) +
      ",\"trusted\":" + jb(d.trusted || mac == myMac) + ",\"down\":" + jn(d.down) + ",\"up\":" + jn(d.up) + ",\"today\":" + jn(tb) + ",\"month\":" + jn(monthBytes(d)) + ",\"blocked\":" + jb(d.blocked) + "}";
  }
  o += "],\"todayBytes\":" + jn(today) + "}";
  xSemaphoreGive(mx);
  return o;
}
static String eventsJson(int maxN) {
  xSemaphoreTake(mx, portMAX_DELAY); String o = "["; int n = 0;
  for (auto it = events.rbegin(); it != events.rend() && n < maxN; ++it, ++n) { if (n) o += ","; o += "{\"t\":" + String((double)(it->t / 1000), 0) + ",\"type\":" + String(it->type) + ",\"text\":" + js(it->text) + "}"; }
  xSemaphoreGive(mx); return o + "]";
}
// статистика: віддаємо частинами, щоб не тримати все в пам'яті одразу
static void sendStats() {
  server.setContentLength(CONTENT_LENGTH_UNKNOWN); server.sendHeader("Cache-Control", "no-store"); server.send(200, "application/json; charset=utf-8", "");
  std::vector<String> keys;
  xSemaphoreTake(mx, portMAX_DELAY);
  keys.reserve(devs.size()); for (auto& [m, d] : devs) keys.push_back(m);
  String o = "{\"now\":" + String((double)time(nullptr), 0) + ",\"ver\":\"" FW_VER "\",\"router\":" + js(routerStatus) + ",\"scan\":" + js(scanStatus) + ",\"sync\":" + js(syncInfo) +
    ",\"lastSweep\":" + String(lastSweepMs ? (millis() - lastSweepMs) / 1000 : 0) + ",\"fsUsed\":" + String(fsOk ? (unsigned)LittleFS.usedBytes() : 0) + ",\"fsTotal\":" + String(fsOk ? (unsigned)LittleFS.totalBytes() : 0) + ",\"heap\":" + String(ESP.getFreeHeap()) + ",\"days\":[";
  bool f = true;
  for (auto& r : days) { char b[200]; snprintf(b, sizeof b, "%s{\"d\":%d,\"down\":%.0f,\"up\":%.0f,\"maxDev\":%u,\"uniq\":%u,\"off\":%u,\"obs\":%u,\"ping\":%.1f}", f ? "" : ",", r.d, r.down, r.up, r.maxDev, r.uniq, r.off, r.obs, r.pingN ? r.pingSum / r.pingN : 0.0); o += b; f = false; }
  o += "],\"hours\":["; f = true;
  for (auto& r : hours) { char b[160]; snprintf(b, sizeof b, "%s{\"h\":%d,\"down\":%.0f,\"up\":%.0f,\"devs\":%u,\"ping\":%.1f}", f ? "" : ",", r.h, r.down, r.up, r.devs, r.pingN ? r.pingSum / r.pingN : 0.0); o += b; f = false; }
  o += "],\"devices\":[";
  xSemaphoreGive(mx);
  server.sendContent(o);
  f = true;
  for (size_t i = 0; i < keys.size(); i += 15) {
    String c; c.reserve(6000);
    xSemaphoreTake(mx, portMAX_DELAY);
    for (size_t k = i; k < keys.size() && k < i + 15; k++) {
      auto it = devs.find(keys[k]); if (it == devs.end()) continue; Dev& d = it->second; int td = ymd();
      char nums[260];
      snprintf(nums, sizeof nums, ",\"online\":%s,\"first\":%lld,\"last\":%lld,\"onToday\":%u,\"onTotal\":%u,\"today\":%.0f,\"month\":%.0f,\"dDown\":%.0f,\"dUp\":%.0f,\"mDown\":%.0f,\"mUp\":%.0f,\"trusted\":%s}",
        jb(online(d)), (long long)d.first, (long long)d.last, d.onDay == td ? d.onToday : 0, d.onTotal, todayBytes(d), monthBytes(d), d.day == td ? d.dDown : 0.0, d.day == td ? d.dUp : 0.0, d.mon == td / 100 ? d.mDown : 0.0, d.mon == td / 100 ? d.mUp : 0.0, jb(d.trusted || d.mac == myMac));
      c += String(f ? "" : ",") + "{\"mac\":" + js(d.mac) + ",\"ip\":" + js(d.ip) + ",\"name\":" + js(dname(d)) + ",\"nick\":" + js(d.nick) + ",\"rname\":" + js(d.rname) + ",\"host\":" + js(d.host) + ",\"type\":" + js(guessType(d)) + nums;
      f = false;
    }
    xSemaphoreGive(mx);
    server.sendContent(c);
  }
  server.sendContent("]}"); server.sendContent("");
}
static std::vector<String> args() {   // тіло POST: значення через «&», закодовані encodeURIComponent
  std::vector<String> r; String b = server.arg("plain"); int p = 0;
  auto dec = [](const String& s) { String o; for (size_t i = 0; i < s.length(); i++) { if (s[i] == '%' && i + 2 < s.length()) { o += (char)strtol(s.substring(i + 1, i + 3).c_str(), nullptr, 16); i += 2; } else o += s[i]; } return o; };
  if (!b.length() || b.length() > 2000) return r;
  while (r.size() < 8) { int e = b.indexOf('&', p); if (e < 0) { r.push_back(dec(b.substring(p))); break; } r.push_back(dec(b.substring(p, e))); p = e + 1; }
  return r;
}
static void sendJson(const String& s) { server.sendHeader("Cache-Control", "no-store"); server.send(200, "application/json; charset=utf-8", s); }
static String newPairCode() { char b[8]; snprintf(b, 8, "%06u", (unsigned)(esp_random() % 1000000)); return b; }
static void handleApi() {
  if (!guard()) return;
  String path = server.uri();
  // Усе, що щось змінює або надсилає тарілці команду, — лише POST. Посилання чи картинка з чужого сайту вміють тільки GET,
  // а параметр ?plain=… інакше потрапив би в args() так само, як тіло POST.
  bool readOnly = path == "/api/state" || path == "/api/events" || path == "/api/diag" || path == "/api/export" || path == "/api/ips";
  if (server.method() != HTTP_POST && !(readOnly && server.method() == HTTP_GET)) { server.send(405, "text/plain", "method not allowed"); return; }
  auto a = args();
  auto okJson = [](bool ok, const String& err) { return String("{\"ok\":") + jb(ok) + ",\"err\":" + js(err) + "}"; };
  auto denied = [&](const String& base) { String s = base; return "{\"denied\":" + js(DENY) + "," + s.substring(1); };
  if (path == "/api/state") return sendJson(stateJson());
  if (path == "/api/events") return sendJson(eventsJson(400));
  if (path == "/api/stats") return sendStats();
  if (path == "/api/diag") { xSemaphoreTake(mx, portMAX_DELAY); String d = S.diag; xSemaphoreGive(mx); return sendJson(d); }
  if (path == "/api/requestSky") {
    pollMap();
    xSemaphoreTake(mx, portMAX_DELAY);
    if (mapV.empty()) { xSemaphoreGive(mx); return sendJson("{}"); }
    std::vector<int16_t> mv = mapV; int rows = mapRows, cols = mapCols; float me = mapMinEl;
    xSemaphoreGive(mx);
    server.setContentLength(CONTENT_LENGTH_UNKNOWN); server.sendHeader("Cache-Control", "no-store"); server.send(200, "application/json; charset=utf-8", "");
    server.sendContent("{\"rows\":" + String(rows) + ",\"cols\":" + String(cols) + ",\"frame\":0,\"minEl\":" + jn(me) + ",\"snr\":[");
    String chunk; chunk.reserve(2200);
    for (size_t i = 0; i < mv.size(); i++) { if (i) chunk += ','; int16_t v = mv[i]; if (v < 0) chunk += "-1"; else { char b[12]; snprintf(b, 12, "%.2f", v / 1000.f); chunk += b; } if (chunk.length() > 2000) { server.sendContent(chunk); chunk = ""; } }
    chunk += "]}"; server.sendContent(chunk); server.sendContent("");
    return;
  }
  if (path == "/api/export") {
    xSemaphoreTake(mx, portMAX_DELAY); String d = S.diag, id = S.dishId; xSemaphoreGive(mx);
    // на сторінці номер тарілки повний, а у звіті, який пересилають іншим людям, лишається скороченим
    if (id.length() > 8) d.replace(js(id), js(id.substring(0, 4) + "…" + id.substring(id.length() - 4)));
    struct tm t; char ts[32] = ""; if (getLocalTime(&t, 0)) strftime(ts, sizeof ts, "%Y-%m-%d %H:%M:%S", &t);
    return sendJson("{\"app\":\"Starlink Monitor " FW_VER "\",\"time\":\"" + String(ts) + "\",\"diag\":" + d + ",\"state\":" + stateJson() + ",\"events\":" + eventsJson(200) + "}");
  }
  if (path == "/api/ips") return sendJson("{\"dish\":" + js(dishIp) + ",\"router\":" + js(routerIp) + "}");
  if (path == "/api/setIps" && a.size() >= 2) {
    if (weakPass() && !ownerNear()) return sendJson("{\"ok\":false,\"denied\":" + js(NEEDBOOT) + "}");
    auto okIp = [](const String& v) { IPAddress x; return v.isEmpty() || (v.length() <= 15 && x.fromString(v)); };
    if (!okIp(a[0]) || !okIp(a[1])) return sendJson("{\"ok\":false}");
    // адреси читають кілька частин програми одночасно, тому нові адреси вступають у силу після перезапуску плати
    prefs.putString("dishIp", a[0]); prefs.putString("routerIp", a[1]); restartReq = millis(); return sendJson("{\"ok\":true,\"toast\":\"Адреси збережено. Плата перезапуститься за кілька секунд.\"}");
  }
  String opts = "{\"autostart\":false,\"closeToTray\":false,\"autoGps\":" + String(jb(autoGps)) + ",\"ledsOff\":" + jb(ledsOff) + "}";
  if (path == "/api/options") return sendJson(opts);
  if (path == "/api/setOption" && a.size() >= 2) {
    if (a[0] == "autoGps") {
      bool want = a[1] == "true";
      if (want && weakPass()) return sendJson(denied(opts));
      autoGps = want; prefs.putBool("autoGps", autoGps); xSemaphoreTake(mx, portMAX_DELAY); addEvent(EV_DISH, autoGps ? "Увімкнено авто-GPS: плата сама вимикатиме GPS, якщо тарілка його ввімкне" : "Авто-GPS вимкнено"); xSemaphoreGive(mx);
    }
    if (a[0] == "ledsOff") {   // лампочки: зі стандартним паролем чужий у мережі міг би їх увімкнути, тож потрібен свій пароль або BOOT
      if (weakPass() && !ownerNear()) return sendJson("{\"denied\":" + js("Поки на панелі стандартний пароль, лампочки можна вмикати й вимикати лише після короткого натискання кнопки BOOT на платі (діє 5 хвилин). Або спершу задайте свій пароль.") + "," + opts.substring(1));
      bool want = a[1] == "true";
      if (want != ledsOff) { ledsOff = want; prefs.putBool("ledsOff", ledsOff); xSemaphoreTake(mx, portMAX_DELAY); addEvent(EV_DISH, ledsOff ? "Лампочки на платі вимкнено" : "Лампочки на платі знову працюють"); xSemaphoreGive(mx); }
    }
    return sendJson("{\"autostart\":false,\"closeToTray\":false,\"autoGps\":" + String(jb(autoGps)) + ",\"ledsOff\":" + jb(ledsOff) + "}");
  }
  if (path == "/api/setLabel" && a.size() >= 3) {
    xSemaphoreTake(mx, portMAX_DELAY);
    auto it = devs.find(a[0]);
    if (it != devs.end()) { Dev& d = it->second; d.nick = clean(a[1], 80); d.trusted = a[2] == "true"; d.lts = nowMs(); needSave = true; syncSoon = true; }
    xSemaphoreGive(mx); return sendJson(stateJson());
  }
  if (path == "/api/trustAll") { xSemaphoreTake(mx, portMAX_DELAY); int64_t t = nowMs(); for (auto& [m, d] : devs) if (online(d) && !d.trusted) { d.trusted = true; d.lts = t; } needSave = true; syncSoon = true; xSemaphoreGive(mx); return sendJson(stateJson()); }
  if (path == "/api/setPass" && a.size() >= 2) {
    if (weakPass() && !ownerNear()) return sendJson(okJson(false, NEEDBOOT));
    String p = a[0]; bool ok = p == a[1] && p.length() >= 8 && p.length() <= 32 && p != "starlink" && p != "12345678" && p != "password";
    for (size_t i = 0; ok && i < p.length(); i++) if ((uint8_t)p[i] < 0x21 || (uint8_t)p[i] > 0x7e) ok = false;
    if (!ok) return sendJson(okJson(false, "Пароль: від 8 до 32 символів, латинські літери, цифри або знаки, без пробілів; обидва поля однакові"));
    panelPass = p; prefs.putString("pass", panelPass); xSemaphoreTake(mx, portMAX_DELAY); addEvent(EV_DISH, "Пароль панелі змінено"); xSemaphoreGive(mx);
    return sendJson(okJson(true, ""));
  }
  if (path == "/api/setPairCode" && a.size() >= 1) {
    String c = a[0]; c.trim(); if (c == "new") c = newPairCode();
    bool ok = c.length() == 6; for (size_t i = 0; ok && i < 6; i++) if (!isdigit((uint8_t)c[i])) ok = false;
    if (!ok) return sendJson(okJson(false, "Код — 6 цифр"));
    if (weakPass() && !ownerNear()) return sendJson(okJson(false, NEEDBOOT));
    prefs.putString("pair", c); xSemaphoreTake(mx, portMAX_DELAY); pendingPair = c; syncInfo = "Код змінено — чекаю на телефон"; syncSoon = true; xSemaphoreGive(mx);
    return sendJson(okJson(true, ""));
  }
  if (path == "/api/stow" && a.size()) {
    if (weakPass()) return sendJson(denied(stateJson()));
    bool unstow = a[0] == "unstow"; PB m; String err; bool ok = grpcWeb(makeStow(unstow), m, err) && field(m, 2002);
    xSemaphoreTake(mx, portMAX_DELAY); addEvent(EV_DISH, ok ? (unstow ? "Команда: розкласти тарілку" : "Команда: скласти тарілку") : "Тарілка не прийняла команду " + String(unstow ? "«розкласти»" : "«скласти»") + (err.length() ? " (" + err + ")" : "")); xSemaphoreGive(mx);
    String s = stateJson(); s = "{\"toast\":" + js(ok ? (unstow ? "Тарілка розкладається. Це займе до хвилини." : "Тарілка складається. Інтернет пропаде, доки ви її не розкладете.") : "Тарілка не прийняла команду. Можливо, ваша модель не вміє складатися сама.") + "," + s.substring(1);
    return sendJson(s);
  }
  if (path == "/api/reboot" && a.size()) {   // кнопка з подвійним підтвердженням в інтерфейсі
    if (weakPass()) return sendJson("{\"ok\":false,\"err\":\"спершу змініть пароль панелі\",\"denied\":" + js(DENY) + "}");
    bool router = a[0] == "router"; PB m; String err; std::vector<uint8_t> b = makeCmd(1001, {});
    bool ok = router ? grpcH2c(gwIp(), b, m, err) : grpcWeb(b, m, err);
    xSemaphoreTake(mx, portMAX_DELAY); addEvent(EV_DISH, ok ? (router ? "Команда: перезавантажити роутер" : "Команда: перезавантажити тарілку") : String("Не вдалося перезавантажити ") + (router ? "роутер" : "тарілку") + (err.length() ? " (" + err + ")" : "")); xSemaphoreGive(mx);
    return sendJson(okJson(ok, err));
  }
  if (path == "/api/inhibitRf" && a.size()) {   // теж із подвійним підтвердженням
    if (weakPass()) return sendJson("{\"ok\":false,\"err\":\"спершу змініть пароль панелі\",\"denied\":" + js(DENY) + "}");
    bool on = a[0] == "true"; PB m; String err; bool sent = grpcWeb(makeInhibitRf(on), m, err), ok = sent && field(m, 2026);
    if (!ok) err = refusal(sent, m, err);
    xSemaphoreTake(mx, portMAX_DELAY); addEvent(EV_DISH, ok ? (on ? "Випромінювання тарілки вимкнено (Inhibit RF)" : "Випромінювання тарілки увімкнено") : "Тарілка не прийняла команду Inhibit RF" + (err.length() ? " (" + err + ")" : String())); xSemaphoreGive(mx);
    return sendJson(okJson(ok, err));
  }
  if (path == "/api/setGps" && a.size()) {
    if (weakPass()) return sendJson(denied(stateJson()));
    bool want = a[0] == "true"; if (!want && autoGps) { autoGps = false; prefs.putBool("autoGps", false); }
    PB m; String err; bool ok = grpcWeb(makeInhibitGps(want), m, err); String s = stateJson();
    if (!ok) s = "{\"toast\":" + js("Тарілка не прийняла команду GPS" + (err.length() ? " (" + err + ")" : String(""))) + "," + s.substring(1);
    return sendJson(s);
  }
  if (path == "/api/checkDishUpdate") {
    PB m; String err; String out = "{\"ok\":false}";
    if (grpcWeb(makeRequest(1004), m, err)) { PB st; if (field(m, 2004, nullptr, &st)) out = "{\"ok\":true,\"sw\":" + js(STR(SUB(st, 1), 3)) + ",\"swState\":" + String((unsigned)U64(st, 1021)) + ",\"swReady\":" + jb(U64(st, 1030) != 0) + "}"; }
    return sendJson(out);
  }
  if (path == "/api/speedResult" && a.size() >= 3) { xSemaphoreTake(mx, portMAX_DELAY); addEvent(EV_CONN, "Тест швидкості: ↓ " + clean(a[0], 10) + "  ↑ " + clean(a[1], 10) + " Мбіт/с, затримка " + clean(a[2], 10) + " мс"); xSemaphoreGive(mx); return sendJson("{\"ok\":true}"); }
  sendJson(stateJson());
}

static const char UPD[] PROGMEM = R"HTML(<!doctype html><html lang="uk"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Оновлення</title>
<style>body{margin:0;background:#000;color:#f2f4f5;font:15px system-ui,sans-serif}main{max-width:520px;margin:auto;padding:18px}button{background:#f2f4f5;color:#000;border:0;border-radius:20px;padding:10px 18px;font-size:15px}a{color:#5b9bff}</style></head>
<body><main><h2>Оновити прошивку плати</h2><p>Ця плата: <b>)HTML" BOARD_NAME R"HTML(</b>. Оберіть файл <b>)HTML" OTA_FILE R"HTML(</b>. Не вимикайте живлення, доки плата не перезапуститься. Підписи й статистика збережуться.</p>
<form method="POST" action="/update" enctype="multipart/form-data"><input type="file" name="f" accept=".bin"><br><br><button>Оновити</button></form><p><a href="/">← Назад</a></p></main></body></html>)HTML";
static const char UPD_WEAK[] PROGMEM = R"HTML(<!doctype html><html lang="uk"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Оновлення</title>
<style>body{margin:0;background:#000;color:#f2f4f5;font:15px system-ui,sans-serif}main{max-width:520px;margin:auto;padding:18px}a{color:#5b9bff}</style></head>
<body><main><h2>Спершу змініть пароль панелі</h2><p>Зі стандартним паролем будь-хто в мережі Starlink міг би залити на плату свою прошивку. Відкрийте головну сторінку — вгорі червона смуга з формою зміни пароля.</p><p><a href="/">← На головну</a></p></main></body></html>)HTML";

// Повне скидання: стирає все, що плата запам'ятала (Wi-Fi, пароль, код, налаштування, пристрої, статистику, події). Сама прошивка лишається.
// Виконується на самому початку запуску, поки жодна частина програми ще нічого не пише. Позначка "wipe" лежить у NVS, а NVS стираємо останнім:
// якщо посеред стирання зникне живлення, наступний запуск доведе справу до кінця.
static void factoryWipe() {
  prefs.end();
  const esp_partition_t* p = esp_partition_find_first(ESP_PARTITION_TYPE_DATA, ESP_PARTITION_SUBTYPE_DATA_SPIFFS, "spiffs");
  bool ok = !p || esp_partition_erase_range(p, 0, p->size) == ESP_OK;
  if (ok) { nvs_flash_deinit(); ok = nvs_flash_erase() == ESP_OK; }
  Serial.println(ok ? "Повне скидання виконано" : "Повне скидання не вдалося");
  if (ok) { delay(100); ESP.restart(); }
  nvs_flash_init(); prefs.begin("smesp", false);   // не вдалося — працюємо далі, наступний запуск спробує ще раз
}

static bool otaOk = false, otaWrongBoard = false;
void setup() {
  Serial.begin(115200);
  mx = xSemaphoreCreateMutex(); saveMx = xSemaphoreCreateMutex();
  prefs.begin("smesp", false);
  if (prefs.getBool("wipe", false)) factoryWipe();
  dishIp = prefs.getString("dishIp", ""); if (!dishIp.length()) dishIp = "192.168.100.1";
  routerIp = prefs.getString("routerIp", ""); panelPass = prefs.getString("pass", "starlink"); autoGps = prefs.getBool("autoGps", false); ledsOff = prefs.getBool("ledsOff", false);
  pairCode = prefs.getString("pair", ""); if (pairCode.length() != 6) { pairCode = newPairCode(); prefs.putString("pair", pairCode); }
  pinMode(PIN_ONBOARD, OUTPUT); onboardLed(true);   // синій світлодіод на платі: світиться, поки налаштовуємо
  loadAll(); migrateNvs();

#if defined(CONFIG_IDF_TARGET_ESP32C3)
  // У багатьох платах C3 SuperMini слабка антена: на повній потужності вони часто не можуть підключитися.
  // Якщо підключитися не вдалося, наступного разу пробуємо зниженою потужністю, і навпаки; вдалий варіант запам'ятовується.
  static bool lowTx; lowTx = prefs.getBool("lowTx", false);
  WiFi.onEvent([](WiFiEvent_t, WiFiEventInfo_t) { if (lowTx) WiFi.setTxPower(WIFI_POWER_8_5dBm); }, ARDUINO_EVENT_WIFI_STA_START);
#endif
  WiFi.mode(WIFI_STA); WiFi.setHostname("starlink");
#if defined(CONFIG_IDF_TARGET_ESP32C3)
  if (lowTx) WiFi.setTxPower(WIFI_POWER_8_5dBm);
#endif
  WiFiManager wm; wm.setTitle("Starlink Monitor");
  // Налаштування Wi-Fi відкривається, лише коли мережі ще немає або коли його попросили кнопкою BOOT.
  // Затиснута BOOT у момент увімкнення переводить ESP32 у режим прошивки, тому чекаємо натискання вже після старту:
  // перші 3 секунди синій світлодіод часто блимає — якщо в цей час затиснути BOOT на 5 секунд, відкриється налаштування Wi-Fi.
  // Якщо роутер просто ще не ввімкнувся (наприклад, після відключення світла), плата не відкриває відкриту точку доступу,
  // а чекає й пробує знову — так ніхто сторонній не підключиться до неї й не переналаштує.
  pinMode(PIN_BOOT, INPUT_PULLUP); bool held = false;
  // якщо лампочки вимкнено, блимаємо лише після ввімкнення живлення, а не після кожного автоматичного перезапуску
  bool hint = !ledsOff || esp_reset_reason() == ESP_RST_POWERON;
  for (uint32_t t0 = millis(); millis() - t0 < 3000;) {
    onboardLed((millis() / 100) % 2, hint);   // ці 3 секунди блимає завжди: інакше не видно, коли тиснути BOOT
    if (digitalRead(PIN_BOOT) == LOW) { uint32_t h = millis(); while (digitalRead(PIN_BOOT) == LOW && millis() - h < 5000) { onboardLed((millis() / 400) % 2, hint); delay(20); } held = millis() - h >= 5000; break; }
    delay(20);
  }
  onboardLed(true);
  bool saved = wm.getWiFiIsSaved(), portal = !saved || held;
  wm.setEnableConfigPortal(portal); wm.setConfigPortalTimeout(portal && saved ? 600 : 0); wm.setConnectTimeout(30); wm.setConnectRetries(3);
  WiFiManagerParameter pp("pass", "Новий пароль панелі (логін admin), від 8 символів. Залиште порожнім, щоб не змінювати", "", 32);
  wm.addParameter(&pp);
  auto takePass = [&] { String v = pp.getValue(); bool ok = v.length() >= 8 && v.length() <= 32 && v != "starlink"; for (size_t i = 0; ok && i < v.length(); i++) if ((uint8_t)v[i] < 0x21 || (uint8_t)v[i] > 0x7e) ok = false; if (ok) { panelPass = v; prefs.putString("pass", panelPass); } };
  wm.setSaveParamsCallback(takePass);
  // у режимі налаштування Wi-Fi вимикаємо вбудоване в WiFiManager оновлення прошивки й стирання — це лише для налаштування мережі
  wm.setShowInfoUpdate(false); wm.setShowInfoErase(false);
  wm.setWebServerCallback([&wm] { for (const char* u : { "/update", "/u", "/erase" }) wm.server->on(u, [&wm] { wm.server->send(403, "text/plain", "forbidden"); }); });
#if defined(CONFIG_IDF_TARGET_ESP32C3)
  // У багатьох платах C3 SuperMini слабка антена: на повній потужності вони часто не можуть підключитися.
  // Якщо підключитися не вдалося, наступного разу пробуємо зниженою потужністю, і навпаки; вдалий варіант запам'ятовується.
  if (!wm.autoConnect("Starlink-Monitor")) { if (saved && !portal) prefs.putBool("lowTx", !lowTx); delay(portal ? 1000 : 20000); ESP.restart(); }
#else
  if (!wm.autoConnect("Starlink-Monitor")) { delay(portal ? 1000 : 20000); ESP.restart(); }   // роутера ще немає — за 20 секунд спробуємо знову
#endif   // роутера ще немає — за 20 секунд спробуємо знову
  takePass();
  WiFi.setAutoReconnect(true); WiFi.setSleep(false);
  myMac = WiFi.macAddress(); myMac.toUpperCase();
  MDNS.begin("starlink"); MDNS.addService("http", "tcp", 80);
  configTzTime("EET-2EEST,M3.5.0/3,M10.5.0/4", "pool.ntp.org", "time.google.com");
  const char* hk[] = { "Origin", "Host", "Referer" }; server.collectHeaders(hk, 3);
  server.on("/", [] { if (!guard()) return; server.sendHeader("Content-Encoding", "gzip"); server.sendHeader("Cache-Control", "no-cache"); server.send_P(200, "text/html; charset=utf-8", (const char*)PAGE_GZ, PAGE_GZ_LEN); });
  server.on("/update", HTTP_GET, [] { if (!guard()) return; server.send(200, "text/html; charset=utf-8", FPSTR(weakPass() ? UPD_WEAK : UPD)); });
  server.on("/update", HTTP_POST, [] {
      if (!guard()) { if (Update.isRunning()) Update.abort(); return; }
      if (!otaOk) { if (Update.isRunning()) Update.abort(); server.send(403, "text/html; charset=utf-8", otaWrongBoard ? "<meta charset=utf-8>Цей файл для іншої плати. Для " BOARD_NAME " потрібен " OTA_FILE ". Нічого не змінено." : "<meta charset=utf-8>Оновлення не дозволено: спершу змініть пароль панелі"); otaWrongBoard = false; return; }
      bool ok = !Update.hasError() && Update.isFinished();
      server.send(200, "text/html; charset=utf-8", ok ? "<meta charset=utf-8><body style='background:#000;color:#fff;font:16px sans-serif;padding:20px'>Готово! Плата перезапускається…" : "<meta charset=utf-8>Помилка оновлення: файл не підходить або пошкоджений");
      if (ok) { saveAll(); delay(800); ESP.restart(); } },
    [] {
      HTTPUpload& up = server.upload();
      if (up.status == UPLOAD_FILE_START) {   // пароль, свій сайт, не стандартний пароль — інакше нічого не пишемо
        String host = server.header("Host"), org = server.header("Origin"), ref = server.header("Referer");
        uint32_t rip = (uint32_t)server.client().remoteIP(); auto lf = authFails.find(rip); bool locked = lf != authFails.end() && lf->second.until && lf->second.until - millis() <= 600000;
        otaOk = !locked && !weakPass() && hostOk(host) && server.authenticate("admin", panelPass.c_str()) && (org.length() ? org == "http://" + host : (!ref.length() || sameSite(ref, host)));
        otaWrongBoard = false; if (otaOk) Update.begin(UPDATE_SIZE_UNKNOWN);
      } else if (!otaOk) return;
      else if (up.status == UPLOAD_FILE_WRITE) {
        // файл для іншої плати (ESP32 замість C3 чи навпаки) не пишемо взагалі
        if (up.totalSize == 0 && (up.currentSize < 16 || up.buf[0] != 0xE9 || (up.buf[12] | (up.buf[13] << 8)) != CONFIG_IDF_FIRMWARE_CHIP_ID)) { otaOk = false; otaWrongBoard = true; Update.abort(); return; }
        Update.write(up.buf, up.currentSize); hbLoop = millis();
      }
      else if (up.status == UPLOAD_FILE_END) Update.end(true);
      else if (up.status == UPLOAD_FILE_ABORTED) Update.abort();
    });
  server.onNotFound([] { if (server.uri().startsWith("/api/")) handleApi(); else server.send(404, "text/plain", "404"); });
  server.begin();
  onboardLed(false);
  Serial.printf("\nStarlink Monitor ESP: http://%s/  (або http://starlink.local/)\n", WiFi.localIP().toString().c_str());
  xTaskCreatePinnedToCore(netTask, "net", 12288, nullptr, 1, nullptr, CORE_NET);
  xTaskCreatePinnedToCore(lanTask, "lan", 8192, nullptr, 1, nullptr, CORE_NET);
  xTaskCreatePinnedToCore(syncTask, "sync", 8192, nullptr, 1, nullptr, CORE_APP);
  xTaskCreatePinnedToCore(ledTask, "leds", 8192, nullptr, 2, nullptr, CORE_APP);
}
void loop() {
  hbLoop = millis();
  server.handleClient();
  // кнопку BOOT тримали 10 секунд — повне скидання. Чекаємо, поки її відпустять: перезапуск із затиснутою BOOT може перевести плату в режим прошивки
  if (wipeReq && digitalRead(PIN_BOOT) == HIGH) {
    wipeReq = false;
    if (prefs.putBool("wipe", true)) { delay(300); ESP.restart(); }   // без saveAll(): зберігати вже нічого
    factoryWipe();   // позначку записати не вдалося (пам'ять налаштувань повна) — стираємо одразу
  }
  if (restartReq && millis() - restartReq > 1500) { saveAll(); delay(300); ESP.restart(); }
  delay(2);
}
