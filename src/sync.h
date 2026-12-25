// Синхронізація з застосунком Android (і програмою на ПК) — той самий протокол, що в ПК-версії:
//  • плата слухає порт 47810: GET /hello, POST /sync з кодом у заголовку X-Code;
//  • плата сама знаходить телефони (порт 47812) і ПК (47810) у мережі й надсилає їм свої дані.
// Спільне: імена пристроїв, «моє», трафік, події. Налаштування тарілки (адреси, авто-GPS) плата НЕ приймає — щоб ніхто не змінив їх через мережу.
#pragma once
static String pairCode, pendingPair;   // новий код записує вебсторінка в pendingPair, а застосовує сама задача синхронізації
static String syncInfo = "Ще не синхронізовано";
struct Peer { uint8_t kind = 0; uint32_t probedMs = 0, okMs = 0; uint8_t fails = 0; };   // kind: 0 — нема, 1 — телефон, 2 — ПК / інша плата
static std::map<uint32_t, Peer> peers;
struct Lock { uint8_t fails = 0; uint32_t first = 0, until = 0; };
static std::map<uint32_t, Lock> syncLocks; static uint8_t globalFails = 0; static uint32_t globalFirst = 0, globalUntil = 0;

static bool sameLan(uint32_t ipNet) { uint32_t me = (uint32_t)WiFi.localIP(), mask = (uint32_t)WiFi.subnetMask(); return me && (ipNet & mask) == (me & mask); }

// ---------- що віддаємо ----------
struct Shared {   // підписи, події, трафік — рядок за рядком: у пам'яті завжди лише поточний шматок
  int part = 0, n = 0; bool any = false; Mac k = 0; String key; EvLog::Cur cur;
  bool next(String& o) { o = ""; xSemaphoreTake(mx, portMAX_DELAY); while (part < 4 && o.length() < 1000) step(o); xSemaphoreGive(mx); return o.length(); }   // false — це все
  void to(int p) { part = p; any = false; if (p == 2) cur = events.last(); }
  void step(String& o) {
    if (part == 1) {
      auto it = any ? remoteLabels.upper_bound(key) : remoteLabels.begin(); if (it == remoteLabels.end()) return to(2); key = it->first; any = true; const RLabel& r = it->second;
      o += tsvClean(key) + "\t" + tsvClean(r.nick) + "\t" + (r.trusted ? "1" : "0") + "\t" + String((double)r.ts, 0) + "\n";
    } else if (part == 2) {
      uint32_t t; uint8_t type, p[EVTXT]; size_t z; if (n >= 150 || !events.prev(cur, t, type, p, z)) return to(3); if (t < 1000000000) return; n++;
      o += "E\t" + String(t) + "\t" + String(type) + "\t" + tsvClean(EvLog::text(p, z)) + "\n";
    } else {
      auto it = any ? devs.upper_bound(k) : devs.begin(); if (it == devs.end()) return to(part + 1); k = it->first; any = true; const Dev& d = it->second; if (k == myMac) return;
      if (!part) { if (d.lts) o += syncKey(d) + "\t" + tsvClean(d.nick) + "\t" + (d.trusted ? "1" : "0") + "\t" + String((double)d.lts, 0) + "\n"; return; }
      if (d.dDown + d.dUp + d.mDown + d.mUp <= 0) return; char b[120];
      snprintf(b, sizeof b, "\t%d\t%.0f\t%.0f\t%d\t%.0f\t%.0f\n", d.day, d.dDown, d.dUp, d.mon, d.mDown, d.mUp); o += "T\t" + syncKey(d) + b;
    }
  }
};
// ---------- що приймаємо ----------
struct Merge {   // теж по рядку
  std::vector<std::pair<uint64_t, Mac>> idx; int changed = 0, lines = 0;
  static uint64_t hash(const String& s) { uint64_t h = 14695981039346656037ULL; for (size_t i = 0; i < s.length(); i++) h = (h ^ (uint8_t)s[i]) * 1099511628211ULL; return h; }
  Merge() { xSemaphoreTake(mx, portMAX_DELAY); idx.reserve(devs.size()); for (auto& [m, d] : devs) idx.push_back({ hash(syncKey(d)), m }); xSemaphoreGive(mx); }
  Dev* find(const String& k) { uint64_t h = hash(k); for (auto& x : idx) if (x.first == h) { auto it = devs.find(x.second); return it == devs.end() ? nullptr : &it->second; } return nullptr; }
  void line(const String& l) { if (l.length() < 3 || l.length() > 400 || ++lines > 1500) return; xSemaphoreTake(mx, portMAX_DELAY); if (one(l)) { changed++; needSave = true; } xSemaphoreGive(mx); }
  bool one(const String& l) {   // під mx; true — щось змінилося
    String f[8]; int n; int64_t nowS = time(nullptr);
    if (l.startsWith("S\t")) return false;   // налаштування тарілки через мережу не приймаємо
    if (l.startsWith("E\t")) {
      splitTab(l, f, 4, n); if (n < 4) return false; int64_t t = toLL(f[1]); int type = f[2].toInt(); String text = clean(f[3], 200);
      if (t < nowS - 40LL * 86400 || t > nowS + 86400 || type < 1 || type > 6 || !text.length() || text.startsWith("Програму запущено")) return false;
      if (evCleared && (evCleared < 1000000000 || t <= evCleared)) return false;   // ці події тут уже очистили
      return events.merge((uint32_t)t, type, text);
    }
    if (l.startsWith("T\t")) {
      splitTab(l, f, 8, n); Dev* d = n < 8 ? nullptr : find(f[1]); if (!d) return false;
      int day = f[2].toInt(), mon = f[5].toInt(); double dd = f[3].toDouble(), du = f[4].toDouble(), md = f[6].toDouble(), mu = f[7].toDouble();
      if (dd < 0 || du < 0 || md < 0 || mu < 0 || dd > 1e13 || du > 1e13 || md > 1e14 || mu > 1e14) return false;
      int today = ymd(); bool c = false;
      if (day == today) { if (d->day != today) { d->day = today; d->dDown = d->dUp = 0; } if (dd > d->dDown) { d->dDown = dd; c = true; } if (du > d->dUp) { d->dUp = du; c = true; } }
      if (mon == today / 100) { if (d->mon != mon) { d->mon = mon; d->mDown = d->mUp = 0; } if (md > d->mDown) { d->mDown = md; c = true; } if (mu > d->mUp) { d->mUp = mu; c = true; } }
      return c;
    }
    splitTab(l, f, 4, n); if (n < 4 || f[0].indexOf('|') < 0 || f[0].length() > 120) return false;
    int64_t ts = toLL(f[3]); if (ts <= 0 || ts > (nowS + 86400) * 1000LL) return false;
    String nick = clean(f[1], 80); bool tr = f[2] == "1"; Dev* d = find(f[0]);
    if (d) { if (ts <= d->lts) return false; d->nick = nick; d->trusted = tr; d->lts = ts; return true; }
    auto r = remoteLabels.find(f[0]); if (r == remoteLabels.end() ? remoteLabels.size() >= 200 : ts <= r->second.ts) return false;
    RLabel& x = remoteLabels[f[0]]; x.nick = nick; x.trusted = tr; x.ts = ts; labelsDirty = true; return true;
  }
};
static String hhmm() { struct tm t; time_t now = time(nullptr); localtime_r(&now, &t); char b[8]; snprintf(b, 8, "%02d:%02d", t.tm_hour, t.tm_min); return b; }

// ---------- сокети ----------
static int tcpConnect(uint32_t ipNet, uint16_t port, int ms) {
  int s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP); if (s < 0) return -1;
  int fl = fcntl(s, F_GETFL, 0); fcntl(s, F_SETFL, fl | O_NONBLOCK);
  sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(port); a.sin_addr.s_addr = ipNet;
  int r = connect(s, (sockaddr*)&a, sizeof a);
  if (r != 0 && errno != EINPROGRESS) { close(s); return -1; }
  if (r != 0) {
    fd_set w; FD_ZERO(&w); FD_SET(s, &w); timeval tv{ ms / 1000, (ms % 1000) * 1000 };
    if (select(s + 1, nullptr, &w, nullptr, &tv) <= 0) { close(s); return -1; }
    int err = 0; socklen_t el = sizeof err; getsockopt(s, SOL_SOCKET, SO_ERROR, &err, &el); if (err) { close(s); return -1; }
  }
  fcntl(s, F_SETFL, fl & ~O_NONBLOCK);
  timeval tv{ 4, 0 }; setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv); setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof tv);
  return s;
}
static bool sendAll(int s, const char* d, size_t n) { size_t o = 0; while (o < n) { int k = send(s, d + o, n - o, 0); if (k <= 0) return false; o += k; } return true; }
static bool sendAll(int s, const String& t) { return sendAll(s, t.c_str(), t.length()); }
struct LineIn {   // читає із з'єднання по рядку; left — скільки ще має надійти, -1 — до кінця з'єднання
  int s; long left; uint32_t until; int n = 0, i = 0; char b[512];
  LineIn(int s, uint32_t ms) : s(s), left(-1), until(millis() + ms) {}
  bool line(String& o, size_t maxLen = 401) {   // false — більше нічого немає
    o = ""; for (bool any = false;; any = true) {
      if (i >= n) { if (!left || (int32_t)(until - millis()) <= 0) return any; int k = recv(s, b, left > 0 && left < (long)sizeof b ? left : sizeof b, 0); if (k <= 0) return any; n = k; i = 0; if (left > 0) left -= k; }
      char c = b[i++]; if (c == '\n') return true; if (c != '\r' && o.length() < maxLen) o += c;
    }
  }
  bool head(String& first, String& code) {   // перший рядок і заголовки; далі left — довжина тіла
    String l; if (!line(first)) return false; long len = -1; int size = 0;
    while (line(l)) {
      if (!l.length()) { if (len >= 0) { len -= n - i; if (len < 0) { n += len; len = 0; } } left = len; return true; }
      if ((size += l.length()) > 4000) return false; int c = l.indexOf(':'); if (c < 0) continue; String k = l.substring(0, c), v = l.substring(c + 1); k.toLowerCase(); v.trim();
      if (k == "content-length") len = max(0L, v.toInt()); else if (k == "x-code") code = v;
    }
    return false;
  }
};
static bool sendShared(int s, String head) {   // усі спільні дані. Довжину треба назвати наперед, тому спершу рахуємо; якщо поки надсилали, щось змінилося — добиваємо порожніми рядками
  String o; size_t total = 0, sent = 0; { Shared a; while (a.next(o)) total += o.length(); }
  if (!sendAll(s, head + "Content-Length: " + String((unsigned)total) + "\r\n\r\n")) return false;
  Shared b; while (b.next(o) && sent + o.length() <= total) { if (!sendAll(s, o)) return false; sent += o.length(); }
  o = ""; while (o.length() < 128) o += '\n'; for (size_t k; sent < total; sent += k) { k = min<size_t>(total - sent, 128); if (!sendAll(s, o.c_str(), k)) return false; } return true;
}
static bool hello(uint32_t ip, uint16_t port, const char* want) {   // хто там?
  int s = tcpConnect(ip, port, 350); if (s < 0) return false; LineIn in(s, 5000); String l, x;
  bool ok = sendAll(s, "GET /hello HTTP/1.0\r\nHost: " + ipStr(ip) + ":" + String(port) + "\r\nConnection: close\r\n\r\n") && in.head(l, x) && l.startsWith("HTTP/") && l.substring(9, 12) == "200" && in.line(l) && l.startsWith(want); close(s); return ok;
}

// ---------- сервер на порту 47810 ----------
static void syncServe(int c, uint32_t peer) {
  timeval tv{ 3, 0 }; setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv); setsockopt(c, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof tv);
  auto head = [](const char* st) { return String("HTTP/1.0 ") + st + "\r\nContent-Type: text/plain; charset=utf-8\r\nConnection: close\r\n"; };
  auto reply = [&](const char* st, const String& body) { sendAll(c, head(st) + "Content-Length: " + String(body.length()) + "\r\n\r\n" + body); };
  uint32_t now = millis();
  if (!sameLan(peer)) return reply("403 Forbidden", "");
  if (globalUntil && globalUntil - now <= 600000) return reply("429 Too Many Requests", "");
  Lock& lk = syncLocks[peer]; if (lk.until && lk.until - now <= 600000) return reply("429 Too Many Requests", "");
  LineIn in(c, 6000); String first, code, l;   // увесь запит — не довше 6 секунд, щоб повільний «співрозмовник» не завісив синхронізацію
  if (!in.head(first, code)) return reply("400 Bad Request", "");
  if (first.startsWith("GET /hello")) return reply("200 OK", "STARLINKMON ESP " FW_VER "\n");
  if (!first.startsWith("POST /sync")) return reply("404 Not Found", "");
  bool ok = pairCode.length() == 6 && code.length() == 6; uint8_t diff = 0; for (int i = 0; ok && i < 6; i++) diff |= code[i] ^ pairCode[i]; ok = ok && !diff;
  if (!ok) {   // невірний код: 5 спроб з однієї адреси або 20 загалом — пауза 10 хв
    if (!lk.first || now - lk.first > 600000) { lk.first = now; lk.fails = 0; } if (++lk.fails >= 5) lk.until = now + 600000;
    if (!globalFirst || now - globalFirst > 600000) { globalFirst = now; globalFails = 0; } if (++globalFails >= 20) globalUntil = now + 600000;
    if (syncLocks.size() > 32) syncLocks.clear();
    vTaskDelay(pdMS_TO_TICKS(800)); return reply("401 Unauthorized", "");
  }
  if (!timeValid()) return reply("503 Service Unavailable", "");
  if (in.left > 100000) return reply("413 Payload Too Large", "");
  Merge m; if (in.left < 0) in.left = 0; while (in.line(l)) m.line(l);
  xSemaphoreTake(mx, portMAX_DELAY);
  syncInfo = "✔ Синхронізовано з " + ipStr(peer) + " о " + hhmm() + (m.changed ? ", оновлено " + String(m.changed) : "");
  Peer& pr = peers[peer]; if (!pr.kind) pr.kind = 1; pr.okMs = millis(); pr.probedMs = millis(); pr.fails = 0;
  xSemaphoreGive(mx);
  sendShared(c, head("200 OK"));
}

// ---------- плата сама шукає телефони й ПК і надсилає їм дані ----------
static int syncWith(uint32_t ip, uint16_t port, int& changed) {   // код відповіді; 0 — немає зв'язку
  int s = tcpConnect(ip, port, 700); if (s < 0) return 0; int code = 0; String l, x;
  if (sendShared(s, "POST /sync HTTP/1.0\r\nHost: " + ipStr(ip) + ":" + String(port) + "\r\nConnection: close\r\nX-Code: " + pairCode + "\r\nContent-Type: text/plain; charset=utf-8\r\n")) {
    LineIn in(s, 8000); if (in.head(l, x) && l.startsWith("HTTP/")) { code = l.substring(9, 12).toInt(); if (code == 200) { Merge m; while (in.line(l)) m.line(l); changed = m.changed; } }
  }
  close(s); return code;
}
static void syncPush() {
  if (!timeValid() || pairCode.length() != 6) return;
  std::vector<uint32_t> cand; uint32_t gw = (uint32_t)WiFi.gatewayIP(); int probes = 0;
  xSemaphoreTake(mx, portMAX_DELAY); for (auto& [m, d] : devs) if (m != myMac && d.ip && d.ip != gw && online(d) && sameLan(d.ip)) cand.push_back(d.ip); xSemaphoreGive(mx);
  for (uint32_t ip : cand) {
    hbSync = millis(); Peer& p = peers[ip];
    if (p.kind == 0 && p.probedMs && millis() - p.probedMs < 600000) continue;   // перевіряли нещодавно — там нічого
    if (p.kind && p.fails >= 3 && millis() - p.probedMs < 600000) continue;       // не відповідає — спробуємо пізніше
    if (p.kind == 0 || (p.fails >= 3)) {
      if (probes >= 8) continue; probes++; p.probedMs = millis();
      if (hello(ip, 47812, "SMPHONE")) { p.kind = 1; p.fails = 0; }
      else if (hello(ip, 47810, "STARLINKMON")) { p.kind = 2; p.fails = 0; }
      else { p.kind = 0; continue; }
    }
    int ch = 0, code = syncWith(ip, p.kind == 1 ? 47812 : 47810, ch);
    if (code == 200) {
      xSemaphoreTake(mx, portMAX_DELAY);
      syncInfo = String("✔ Синхронізовано з ") + (p.kind == 1 ? "телефоном " : "ПК ") + ipStr(ip) + " о " + hhmm() + (ch ? ", оновлено " + String(ch) : "");
      xSemaphoreGive(mx); p.okMs = millis(); p.fails = 0;
    } else {
      p.fails++; p.probedMs = millis();
      if (code == 401) { xSemaphoreTake(mx, portMAX_DELAY); syncInfo = String("Код не підходить для ") + (p.kind == 1 ? "телефона " : "ПК ") + ipStr(ip) + ": введіть на ньому код плати (або в платі — його код)"; xSemaphoreGive(mx); p.fails = 3; }
    }
  }
  if (peers.size() > 64) { for (auto it = peers.begin(); it != peers.end();) { if (!it->second.kind) it = peers.erase(it); else ++it; } }
}
static void syncTask(void*) {
  int ls = -1; uint32_t nextPush = millis() + 30000;
  for (;;) {
    hbSync = millis();
    xSemaphoreTake(mx, portMAX_DELAY); if (pendingPair.length()) { pairCode = pendingPair; pendingPair = ""; peers.clear(); } xSemaphoreGive(mx);
    if (WiFi.status() != WL_CONNECTED) { vTaskDelay(pdMS_TO_TICKS(1000)); continue; }
    if (ls < 0) {
      ls = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
      if (ls >= 0) { int one = 1; setsockopt(ls, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one); sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(47810); a.sin_addr.s_addr = htonl(INADDR_ANY);
        if (bind(ls, (sockaddr*)&a, sizeof a) != 0 || listen(ls, 2) != 0) { close(ls); ls = -1; vTaskDelay(pdMS_TO_TICKS(5000)); continue; } }
    }
    fd_set rd; FD_ZERO(&rd); FD_SET(ls, &rd); timeval tv{ 1, 0 };
    if (select(ls + 1, &rd, nullptr, nullptr, &tv) > 0) {
      sockaddr_in from{}; socklen_t fl = sizeof from; int c = accept(ls, (sockaddr*)&from, &fl);
      if (c >= 0) { syncServe(c, from.sin_addr.s_addr); shutdown(c, SHUT_RDWR); close(c); }
    }
    if (syncSoon && (int32_t)(nextPush - millis()) > 5000) { nextPush = millis() + 5000; syncSoon = false; }
    if ((int32_t)(millis() - nextPush) >= 0) { syncPush(); nextPush = millis() + 60000; }
  }
}
