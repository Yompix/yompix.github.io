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
static String sharedLines() {   // під mx
  String o; o.reserve(12000);
  for (auto& [m, d] : devs) { if (!d.lts || m == myMac) continue; o += syncKey(d) + "\t" + tsvClean(d.nick) + "\t" + (d.trusted ? "1" : "0") + "\t" + String((double)d.lts, 0) + "\n"; }
  for (auto& [k, r] : remoteLabels) o += tsvClean(k) + "\t" + tsvClean(r.nick) + "\t" + (r.trusted ? "1" : "0") + "\t" + String((double)r.ts, 0) + "\n";
  int n = 0; for (auto it = events.rbegin(); it != events.rend() && n < 150; ++it) { if (it->t < 1000000000000LL) continue; n++;
    o += "E\t" + String((double)(it->t / 1000), 0) + "\t" + String(it->type) + "\t" + tsvClean(it->text) + "\n"; }
  for (auto& [m, d] : devs) { if (m == myMac || (d.dDown + d.dUp + d.mDown + d.mUp) <= 0) continue; char b[120];
    snprintf(b, sizeof b, "\t%d\t%.0f\t%.0f\t%d\t%.0f\t%.0f\n", d.day, d.dDown, d.dUp, d.mon, d.mDown, d.mUp); o += "T\t" + syncKey(d) + b; }
  return o;
}
// ---------- що приймаємо ----------
static int mergeLines(const String& body) {   // під mx
  int changed = 0; std::map<String, String> byKey; for (auto& [m, d] : devs) byKey[syncKey(d)] = m;
  int64_t nowS = time(nullptr); int lines = 0; int p = 0;
  while (p < (int)body.length() && lines < 1500) {
    int e = body.indexOf('\n', p); if (e < 0) e = body.length(); String l = body.substring(p, e); p = e + 1; lines++;
    if (l.endsWith("\r")) l.remove(l.length() - 1);
    if (l.length() < 3 || l.length() > 400) continue;
    String f[8]; int n;
    if (l.startsWith("E\t")) {
      splitTab(l, f, 4, n); if (n < 4) continue; int64_t t = toLL(f[1]); int type = f[2].toInt(); String text = clean(f[3], 200);
      if (t < nowS - 40LL * 86400 || t > nowS + 86400 || type < 1 || type > 6 || !text.length() || text.startsWith("Програму запущено")) continue;
      int64_t tm = t * 1000; bool dup = false;
      for (auto& x : events) if (x.text == text && llabs(x.t - tm) <= 120000) { dup = true; break; }
      if (dup) continue;
      auto it = events.end(); while (it != events.begin() && (it - 1)->t > tm) --it;
      events.insert(it, Ev{ tm, type, text }); while (events.size() > 400) events.pop_front(); changed++;
      continue;
    }
    if (l.startsWith("S\t")) continue;   // налаштування тарілки через мережу не приймаємо
    if (l.startsWith("T\t")) {
      splitTab(l, f, 8, n); if (n < 8) continue; auto k = byKey.find(f[1]); if (k == byKey.end()) continue;
      Dev& d = devs[k->second]; int day = f[2].toInt(), mon = f[5].toInt(); double dd = f[3].toDouble(), du = f[4].toDouble(), md = f[6].toDouble(), mu = f[7].toDouble();
      if (dd < 0 || du < 0 || md < 0 || mu < 0 || dd > 1e13 || du > 1e13 || md > 1e14 || mu > 1e14) continue;
      int today = ymd(); bool c = false;
      if (day == today) { if (d.day != today) { d.day = today; d.dDown = d.dUp = 0; } if (dd > d.dDown) { d.dDown = dd; c = true; } if (du > d.dUp) { d.dUp = du; c = true; } }
      if (mon == today / 100) { if (d.mon != mon) { d.mon = mon; d.mDown = d.mUp = 0; } if (md > d.mDown) { d.mDown = md; c = true; } if (mu > d.mUp) { d.mUp = mu; c = true; } }
      if (c) changed++;
      continue;
    }
    splitTab(l, f, 4, n); if (n < 4 || f[0].indexOf('|') < 0 || f[0].length() > 120) continue;
    int64_t ts = toLL(f[3]); if (ts <= 0 || ts > (nowS + 86400) * 1000LL) continue;
    String nick = clean(f[1], 80); bool tr = f[2] == "1";
    auto k = byKey.find(f[0]);
    if (k != byKey.end()) { Dev& d = devs[k->second]; if (ts > d.lts) { d.nick = nick; d.trusted = tr; d.lts = ts; changed++; } }
    else { auto r = remoteLabels.find(f[0]); if (r == remoteLabels.end() ? remoteLabels.size() < 200 : ts > r->second.ts) { RLabel& x = remoteLabels[f[0]]; if (ts > x.ts) { x.nick = nick; x.trusted = tr; x.ts = ts; changed++; } } }
  }
  if (changed) needSave = true;
  return changed;
}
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
// простий HTTP-клієнт: повертає код відповіді (0 — немає зв'язку), тіло — у resp (не більше maxBody)
static int httpReq(uint32_t ipNet, uint16_t port, const char* method, const char* path, const String* body, String& resp, size_t maxBody, int connMs) {
  int s = tcpConnect(ipNet, port, connMs); if (s < 0) return 0;
  String h = String(method) + " " + path + " HTTP/1.0\r\nHost: " + ipStr(ipNet) + ":" + String(port) + "\r\nConnection: close\r\n";
  if (body) h += "X-Code: " + pairCode + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + String(body->length()) + "\r\n";
  h += "\r\n";
  if (!sendAll(s, (const uint8_t*)h.c_str(), h.length()) || (body && body->length() && !sendAll(s, (const uint8_t*)body->c_str(), body->length()))) { close(s); return 0; }
  String all; char b[512]; int r; uint32_t t0 = millis();
  while ((r = recv(s, b, sizeof b, 0)) > 0 && millis() - t0 < 8000) { all.concat(b, r); if (all.length() > maxBody + 1024) break; }
  close(s);
  int he = all.indexOf("\r\n\r\n"); if (he < 0 || !all.startsWith("HTTP/")) return 0;
  int code = all.substring(9, 12).toInt(); resp = all.substring(he + 4); return code;
}

// ---------- сервер на порту 47810 ----------
static void syncServe(int c, uint32_t peer) {
  timeval tv{ 3, 0 }; setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv); setsockopt(c, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof tv);
  auto reply = [&](const char* st, const String& body) {
    String h = String("HTTP/1.0 ") + st + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + String(body.length()) + "\r\nConnection: close\r\n\r\n";
    sendAll(c, (const uint8_t*)h.c_str(), h.length()); if (body.length()) sendAll(c, (const uint8_t*)body.c_str(), body.length());
  };
  uint32_t now = millis();
  if (!sameLan(peer)) return reply("403 Forbidden", "");
  if (globalUntil && (int32_t)(globalUntil - now) > 0) return reply("429 Too Many Requests", "");
  Lock& lk = syncLocks[peer]; if (lk.until && (int32_t)(lk.until - now) > 0) return reply("429 Too Many Requests", "");
  String req; char b[512]; int r; int he = -1; long clen = 0;
  uint32_t deadline = millis() + 6000;   // увесь запит — не довше 6 секунд, щоб повільний «співрозмовник» не завісив синхронізацію
  while (req.length() < 2048 && (int32_t)(deadline - millis()) > 0) { r = recv(c, b, sizeof b, 0); if (r <= 0) break; req.concat(b, r); he = req.indexOf("\r\n\r\n"); if (he >= 0) break; }
  if (he < 0) return reply("400 Bad Request", "");
  String hdr = req.substring(0, he); String low = hdr; low.toLowerCase();
  int ci = low.indexOf("\ncontent-length:"); if (ci >= 0) clen = low.substring(ci + 16, low.indexOf('\n', ci + 1) < 0 ? low.length() : low.indexOf('\n', ci + 1)).toInt();
  if (hdr.startsWith("GET /hello")) return reply("200 OK", "STARLINKMON ESP " FW_VER "\n");
  if (!hdr.startsWith("POST /sync")) return reply("404 Not Found", "");
  String code; int xi = low.indexOf("\nx-code:"); if (xi >= 0) { int e = hdr.indexOf('\n', xi + 1); code = hdr.substring(xi + 8, e < 0 ? hdr.length() : e); code.trim(); }
  bool ok = pairCode.length() == 6 && code.length() == 6; uint8_t diff = 0; for (int i = 0; ok && i < 6; i++) diff |= code[i] ^ pairCode[i]; ok = ok && !diff;
  if (!ok) {   // невірний код: 5 спроб з однієї адреси або 20 загалом — пауза 10 хв
    if (!lk.first || now - lk.first > 600000) { lk.first = now; lk.fails = 0; } if (++lk.fails >= 5) lk.until = now + 600000;
    if (!globalFirst || now - globalFirst > 600000) { globalFirst = now; globalFails = 0; } if (++globalFails >= 20) globalUntil = now + 600000;
    if (syncLocks.size() > 32) syncLocks.clear();
    vTaskDelay(pdMS_TO_TICKS(800)); return reply("401 Unauthorized", "");
  }
  if (!timeValid()) return reply("503 Service Unavailable", "");
  if (clen < 0 || clen > 40000 || ESP.getFreeHeap() < 60000) return reply("413 Payload Too Large", "");
  String body = req.substring(he + 4);
  while ((long)body.length() < clen && (int32_t)(deadline - millis()) > 0) { r = recv(c, b, sizeof b, 0); if (r <= 0) break; body.concat(b, r); }
  if ((long)body.length() > clen) body.remove(clen);
  xSemaphoreTake(mx, portMAX_DELAY); int ch = mergeLines(body); body = String(); String out = sharedLines();
  syncInfo = "✔ Синхронізовано з " + ipStr(peer) + " о " + hhmm() + (ch ? ", оновлено " + String(ch) : "");
  Peer& pr = peers[peer]; if (!pr.kind) pr.kind = 1; pr.okMs = millis(); pr.probedMs = millis(); pr.fails = 0;
  xSemaphoreGive(mx);
  reply("200 OK", out);
}

// ---------- плата сама шукає телефони й ПК і надсилає їм дані ----------
static void syncPush() {
  if (!timeValid() || pairCode.length() != 6) return;
  std::vector<uint32_t> cand;
  xSemaphoreTake(mx, portMAX_DELAY);
  for (auto& [m, d] : devs) { if (m == myMac || !online(d) || !d.ip.length()) continue; IPAddress a; if (a.fromString(d.ip) && sameLan((uint32_t)a)) cand.push_back((uint32_t)a); }
  xSemaphoreGive(mx);
  uint32_t gw = (uint32_t)WiFi.gatewayIP(); int probes = 0;
  for (uint32_t ip : cand) {
    if (ip == gw) continue;
    Peer& p = peers[ip];
    if (p.kind == 0 && p.probedMs && millis() - p.probedMs < 600000) continue;   // перевіряли нещодавно — там нічого
    if (p.kind && p.fails >= 3 && millis() - p.probedMs < 600000) continue;       // не відповідає — спробуємо пізніше
    if (p.kind == 0 || (p.fails >= 3)) {
      if (probes >= 8) continue; probes++; p.probedMs = millis(); String r;
      if (httpReq(ip, 47812, "GET", "/hello", nullptr, r, 256, 350) == 200 && r.startsWith("SMPHONE")) { p.kind = 1; p.fails = 0; }
      else if (httpReq(ip, 47810, "GET", "/hello", nullptr, r, 256, 350) == 200 && r.startsWith("STARLINKMON")) { p.kind = 2; p.fails = 0; }
      else { p.kind = 0; continue; }
    }
    xSemaphoreTake(mx, portMAX_DELAY); String body = sharedLines(); xSemaphoreGive(mx);
    String resp; int code = httpReq(ip, p.kind == 1 ? 47812 : 47810, "POST", "/sync", &body, resp, 60000, 700); body = String();
    if (code == 200) {
      xSemaphoreTake(mx, portMAX_DELAY); int ch = mergeLines(resp);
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
