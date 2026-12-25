// Вебсервер, який не зависає через одного відвідувача. Стандартний обслуговує всіх по черзі: поки один під'єднався й мовчить (браузери так роблять «про запас»)
// або завмер посеред завантаження (телефон заснув), решта чекають. Тут плата слухає кількох одразу й бере того, хто вже поставив запитання;
// саму сторінку віддає шматками між іншими справами; а хто кілька секунд не забирає відповідь — того від'єднує.
#pragma once
#include <WebServer.h>
#include <lwip/sockets.h>
class Web : public WebServer {
  struct Guest { WiFiClient c; uint32_t at = 0; bool on = false; } guest[4];                               // під'єдналися, запитання ще не було
  struct Big { WiFiClient c; const uint8_t* p = nullptr; size_t left = 0; uint32_t at = 0; } big[2];         // забирають сторінку
  char o[1420]; size_t n = 0; uint32_t reqAt = 0, lim = 10000;                                                       // відповідь частинами: 6 байтів попереду — під розмір частини
  static bool busy() { return errno == EAGAIN || errno == EWOULDBLOCK || errno == ENOMEM; }
  void pump() {
    uint32_t now = millis();
    for (auto& b : big) if (b.left) {
      int s = b.c.fd(), k = s < 0 ? -1 : lwip_send(s, b.p, b.left < 2800 ? b.left : 2800, MSG_DONTWAIT);
      if (k > 0) { b.p += k; b.left -= k; b.at = now; } else if (s < 0 || !busy() || now - b.at > 8000) b.left = 0;
      if (!b.left) b.c = WiFiClient();
    }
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
      if (k > 0) { done += k; at = now; } else if (!busy() || now - at > 3000) break; else delay(3);
      if (now - reqAt > lim) break;
    }
    if (done < l && s >= 0) _currentClient.stop();
    return done;
  }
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
    pump(); uint32_t now = millis(); Guest* q = nullptr;
    for (;;) {   // нові відвідувачі
      Guest* f = nullptr; for (auto& x : guest) if (!x.on) { f = &x; break; }
      if (!f) for (auto& x : guest) if (now - x.at > 1500 && !x.c.available() && (!f || now - x.at > now - f->at)) f = &x;   // місця немає — прощаємося з тим, хто мовчить найдовше
      if (!f) break; WiFiClient c = _server.available(); if (!c) break; f->c = c; f->at = now; f->on = true;
    }
    for (auto& x : guest) if (x.on) {
      if (x.c.available()) { if (!q || now - x.at > now - q->at) q = &x; } else if (now - x.at > 15000 || !x.c.connected()) { x.c = WiFiClient(); x.on = false; }
    }
    if (!q) return;
    _currentClient = q->c; q->c = WiFiClient(); q->on = false; reqAt = now; lim = 10000; n = 0; _chunked = false;
    if (_parseRequest(_currentClient)) { _currentClient.setTimeout(HTTP_MAX_SEND_WAIT / 1000); _contentLength = CONTENT_LENGTH_NOT_SET; netOkMs = millis(); _handleRequest(); }
    _currentClient = WiFiClient(); _currentStatus = HC_NONE; _currentUpload.reset(); _currentRaw.reset();
  }
};
