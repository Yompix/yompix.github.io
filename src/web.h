// Вебсервер, який не зависає через одного відвідувача. Стандартний обслуговує всіх по черзі: поки один під'єднався й мовчить (браузери так роблять «про запас»)
// або завмер посеред завантаження (телефон заснув), решта чекають. Тут плата слухає кількох одразу й бере того, чиє запитання вже надійшло повністю;
// саму сторінку віддає шматками між іншими справами; а хто кілька секунд не забирає відповідь — того від'єднує.
#pragma once
#include <WebServer.h>
#include <lwip/sockets.h>
class Web : public WebServer {
  struct Guest { WiFiClient c; uint32_t at = 0, ask = 0; bool on = false; } guest[4];                      // під'єдналися, запитання ще не було (ask — коли почало надходити)
  struct Big { WiFiClient c; const uint8_t* p = nullptr; size_t left = 0; uint32_t at = 0; } big[2];         // забирають сторінку
  char o[1420]; size_t n = 0; uint32_t reqAt = 0, lim = 10000;                      // відповідь частинами: 6 байтів попереду — під розмір частини
  static bool busy() { return errno == EAGAIN || errno == EWOULDBLOCK || errno == ENOMEM; }
  void pump() {
    uint32_t now = millis();
    for (auto& b : big) if (b.left) {
      int s = b.c.fd(), k = s < 0 ? -1 : lwip_send(s, b.p, b.left < 2800 ? b.left : 2800, MSG_DONTWAIT);
      if (k > 0) { b.p += k; b.left -= k; b.at = now; } else if (s < 0 || !busy() || now - b.at > 8000) b.left = 0;
      if (!b.left) b.c = WiFiClient();
    }
  }
  void take() {   // нові відвідувачі
    for (uint32_t now = millis();;) {
      Guest* f = nullptr; for (auto& x : guest) if (!x.on) { f = &x; break; }
      if (!f) for (auto& x : guest) if (now - x.at > 1500 && !x.c.available() && (!f || now - x.at > now - f->at)) f = &x;   // місця немає — прощаємося з тим, хто мовчить найдовше
      if (!f) break; errno = 0; WiFiClient c = _server.available(); if (!c) break;   // errno = 0: бібліотека судить про з'єднання за старою помилкою, і після одного обірваного прощалася б з усіма, хто прийшов слідом
      for (auto& [k, v] : { std::pair<int, int>{ TCP_KEEPIDLE, 10 }, { TCP_KEEPINTVL, 5 }, { TCP_KEEPCNT, 3 } }) setsockopt(c.fd(), IPPROTO_TCP, k, &v, sizeof v);   // відвідувач зник без слова (вийшов з-під Wi-Fi) — помітимо за 25 секунд, а не за дві години
      f->c = c; f->at = now; f->ask = 0; f->on = true;
    }
  }
  void drop(Guest& x) { x.c = WiFiClient(); x.on = false; }
  bool whole(Guest& x) {   // чи надійшло запитання повністю: стандартний розбір чекав би на решту до 10 секунд, і всі разом із ним
    int all = x.c.available(), k = lwip_recv(x.c.fd(), o, sizeof o - 1, MSG_PEEK | MSG_DONTWAIT); if (k <= 0 || all > k) return true;   // розірвано, або надійшло кількома частинами
    o[k] = 0; char* h = strstr(o, "\r\n\r\n"); if (!h) return false; h[2] = 0; char* p = strcasestr(o, "\r\nContent-Length:"); if (!p) return true;
    long len = atol(p + 17); return len > 4000 || o + k - (h + 4) >= len;   // велике (оновлення плати) приймаємо в міру надходження
  }
 protected:
  size_t _currentClientWrite(const char* d, size_t l) override { return push(d, l); }
  size_t _currentClientWrite_P(PGM_P d, size_t l) override { return push(d, l); }
 public:
  using WebServer::WebServer;
  size_t push(const char* d, size_t l) {   // 3 секунди ніхто не забирає або вся відповідь триває понад 10 секунд — від'єднуємо: на нього чекають інші
    size_t done = 0; uint32_t at = millis(); int s = _currentClient.fd();
    while (done < l && s >= 0) {
      int k = lwip_send(s, d + done, l - done < 2800 ? l - done : 2800, MSG_DONTWAIT); uint32_t now = hbLoop = millis();
      if (k > 0) { done += k; at = now; } else if (!busy() || now - at > 3000) break; else { pump(); take(); delay(3); }   // поки чекаємо, під'єднуємо наступних
      if (now - reqAt > lim) break;
    }
    if (done < l && s >= 0) _currentClient.stop();
    return done;
  }
  // Оновлення плати: якщо файл перестав надходити (телефон заснув), бібліотека чекала б на нього вічно. За 30 секунд обриваємо самі
  volatile uint32_t upAt = 0; volatile int upFd = -1;
  void upMark(bool on) { upFd = on ? _currentClient.fd() : -1; upAt = on ? millis() | 1 : 0; }
  void upWatch() { uint32_t a = upAt; if (a && (int32_t)(millis() - a) > 30000) { upAt = 0; if (upFd >= 0) shutdown(upFd, SHUT_RDWR); } }   // викликає сторож плати (leds.h)
  bool gone() { return _currentClient.fd() < 0; }   // той, хто питав, уже пішов
  void open(const char* tag = nullptr) {   // tag — позначка вмісту: браузер покаже її наступного разу, і якщо нічого не змінилося, відповідь буде коротка
    if (tag) sendHeader("ETag", tag); setContentLength(CONTENT_LENGTH_UNKNOWN); sendHeader("Cache-Control", tag ? "no-cache" : "no-store"); send(200, "application/json; charset=utf-8", ""); n = 0;
  }
  bool same(const char* tag, const char* type) { if (header("If-None-Match") != tag) return false; sendHeader("ETag", tag); sendHeader("Cache-Control", "no-cache"); send(304, type, ""); return true; }
  void flush() {
    if (!n) return; if (!_chunked) { push(o + 6, n); n = 0; return; }
    char h[8]; int k = snprintf(h, sizeof h, "%x\r\n", (unsigned)n); memcpy(o + 6 - k, h, k); memcpy(o + 6 + n, "\r\n", 2); push(o + 6 - k, k + n + 2); n = 0;
  }
  void put(const char* s, size_t l) { while (l) { size_t k = sizeof o - 8 - n; if (k > l) k = l; memcpy(o + 6 + n, s, k); n += k; s += k; l -= k; if (n == sizeof o - 8) flush(); } }
  void put(const char* s) { put(s, strlen(s)); }
  void put(const String& s) { put(s.c_str(), s.length()); }
  void done() { flush(); if (_chunked) { push("0\r\n\r\n", 5); _chunked = false; } }
  void page(const uint8_t* p, size_t len, const char* tag) {   // велика сторінка: віддаємо у фоні; якщо в браузера вже є саме ця — лише кажемо «не змінилася»
    if (same(tag, "text/html; charset=utf-8")) return;
    sendHeader("ETag", tag); sendHeader("Cache-Control", "no-cache"); setContentLength(len); sendHeader("Content-Encoding", "gzip"); send(200, "text/html; charset=utf-8", ""); if (gone()) return;
    Big* f = nullptr; for (auto& b : big) if (!b.left) f = &b; if (!f) for (auto& b : big) if (millis() - b.at > 2000) f = &b;   // обидва місця зайняті — звільняємо те, де ніхто не забирає
    if (!f) { lim = 25000; push((const char*)p, len); return; }
    f->c = _currentClient; f->p = p; f->left = len; f->at = millis(); _currentClient = WiFiClient();
  }
  void handleClient() override {
    pump(); take(); uint32_t now = millis(); Guest* q = nullptr;
    for (auto& x : guest) if (x.on) {
      errno = 0; if (!x.c.available()) { if (now - x.at > 15000 || !x.c.connected()) drop(x); continue; }
      if (!x.ask) x.ask = now | 1;
      if (!whole(x)) { if ((int32_t)(now - x.ask) > 4000) drop(x); } else if (!q || (int32_t)(q->ask - x.ask) > 0) q = &x;   // хто запитав перший
    }
    if (!q) return;
    _currentClient = q->c; drop(*q); reqAt = now; lim = 10000; n = 0; _chunked = false;
    bool upd = lwip_recv(_currentClient.fd(), o, 12, MSG_PEEK | MSG_DONTWAIT) == 12 && !memcmp(o, "POST /update", 12);
    _currentClient.Stream::setTimeout(upd ? 8000 : 1500);   // файл прошивки може надходити з паузами, а звичайне запитання вже тут
    errno = 0; if (_parseRequest(_currentClient)) { _currentClient.setTimeout(HTTP_MAX_SEND_WAIT / 1000); _contentLength = CONTENT_LENGTH_NOT_SET; netOkMs = millis(); _handleRequest(); }
    _currentClient = WiFiClient(); _currentStatus = HC_NONE; _currentUpload.reset(); _currentRaw.reset();
  }
};
