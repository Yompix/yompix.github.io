// Starlink Display — окремий екранчик Starlink на платі ESP32-2432S028 («жовта плата» 2.8")
// Підключається до Wi-Fi Starlink і сам читає тарілку (192.168.100.1:9201, лише ЧИТАННЯ — нічого не змінює).
#include <Arduino.h>
#include <WiFi.h>
#include <WiFiManager.h>
#include <WebServer.h>
#include <Update.h>
#include <Preferences.h>
#include <ESPmDNS.h>
#include <time.h>
#include <vector>
#define LGFX_USE_V1
#include <LovyanGFX.hpp>
#include "ui.h"

#define FW_VER "1.0"

// ---------- плата: екран ILI9341 (HSPI), сенсор XPT2046 (окрема шина), підсвітка GPIO21 ----------
class LGFX : public lgfx::LGFX_Device {
  lgfx::Panel_ILI9341 _panel; lgfx::Bus_SPI _bus; lgfx::Light_PWM _light; lgfx::Touch_XPT2046 _touch;
public:
  LGFX() {
    { auto c = _bus.config(); c.spi_host = HSPI_HOST; c.spi_mode = 0; c.freq_write = 40000000; c.freq_read = 16000000; c.spi_3wire = false; c.use_lock = true;
      c.dma_channel = SPI_DMA_CH_AUTO; c.pin_sclk = 14; c.pin_mosi = 13; c.pin_miso = 12; c.pin_dc = 2; _bus.config(c); _panel.setBus(&_bus); }
    { auto c = _panel.config(); c.pin_cs = 15; c.pin_rst = -1; c.pin_busy = -1; c.panel_width = 240; c.panel_height = 320; c.offset_x = 0; c.offset_y = 0;
      c.offset_rotation = 0; c.dummy_read_pixel = 8; c.dummy_read_bits = 1; c.readable = true; c.invert = false; c.rgb_order = false; c.dlen_16bit = false; c.bus_shared = false; _panel.config(c); }
    { auto c = _light.config(); c.pin_bl = 21; c.invert = false; c.freq = 12000; c.pwm_channel = 7; _light.config(c); _panel.setLight(&_light); }
    { auto c = _touch.config(); c.x_min = 200; c.x_max = 3800; c.y_min = 240; c.y_max = 3800; c.pin_int = 36; c.bus_shared = false; c.offset_rotation = 0;
      c.spi_host = VSPI_HOST; c.freq = 1000000; c.pin_sclk = 25; c.pin_mosi = 32; c.pin_miso = 39; c.pin_cs = 33; _touch.config(c); _panel.setTouch(&_touch); }
    setPanel(&_panel);
  }
};
static LGFX lcd;
static lgfx::LGFX_Sprite strip(&lcd);
static int stripH = 120;

static DishData D; static History H; static SkyMap M; static UiState U;
static SemaphoreHandle_t mx;
static Preferences prefs;
static WebServer server(80);
static volatile bool wantMap = true;

// ---------- малювання смугами (повний кадр не влазить у пам'ять) ----------
template <class F> static void render(F fn) {
  for (int y = 0; y < 240; y += stripH) { G = &strip; OY = y; strip.fillScreen(BG); fn(); strip.pushSprite(0, y); }
}
static void applyDisplay() {
  lcd.setRotation(U.flip ? 3 : 1); lcd.invertDisplay(U.inv);
  int b = U.bright; struct tm t; if (U.night && getLocalTime(&t, 0) && (t.tm_hour >= 22 || t.tm_hour < 7)) b = b / 4;
  lcd.setBrightness(map(constrain(b, 3, 100), 0, 100, 0, 255));
}
static void saveSettings() { prefs.putInt("bright", U.bright); prefs.putBool("inv", U.inv); prefs.putBool("flip", U.flip); prefs.putBool("night", U.night); prefs.putBool("led", U.led); }
static void led(uint16_t col) {   // RGB-світлодіод на звороті (активний нулем), ледь-ледь
  int r = U.led && col == RED ? 30 : U.led && col == YEL ? 25 : 0, g = U.led && col == GREEN ? 8 : U.led && col == YEL ? 10 : 0;
  analogWrite(4, 255 - r); analogWrite(16, 255 - g); analogWrite(17, 255);
}

// ---------- protobuf: мінімальний читач ----------
struct PB { const uint8_t* p = nullptr; size_t n = 0; };
static bool varint(const uint8_t*& p, const uint8_t* e, uint64_t& v) { v = 0; int s = 0; while (p < e && s < 64) { uint8_t b = *p++; v |= (uint64_t)(b & 0x7F) << s; if (!(b & 0x80)) return true; s += 7; } return false; }
// перебирає поля; повертає false наприкінці
static bool next(const uint8_t*& p, const uint8_t* e, uint32_t& f, int& wt, uint64_t& v, PB& b) {
  if (p >= e) return false; uint64_t k; if (!varint(p, e, k)) return false; f = (uint32_t)(k >> 3); wt = k & 7;
  switch (wt) {
    case 0: return varint(p, e, v);
    case 1: if (p + 8 > e) return false; memcpy(&v, p, 8); p += 8; return true;
    case 2: { uint64_t l; if (!varint(p, e, l) || p + l > e) return false; b.p = p; b.n = (size_t)l; p += l; return true; }
    case 5: { if (p + 4 > e) return false; uint32_t x; memcpy(&x, p, 4); v = x; p += 4; return true; }
    default: return false;
  }
}
static bool field(PB m, uint32_t want, uint64_t* v = nullptr, PB* sub = nullptr) {
  const uint8_t* p = m.p; const uint8_t* e = m.p + m.n; uint32_t f; int wt; uint64_t x = 0; PB b; bool found = false;
  while (next(p, e, f, wt, x, b)) if (f == want) { if (v) *v = x; if (sub) *sub = b; found = true; }   // останнє значення (як у protobuf)
  return found;
}
static uint64_t U64(PB m, uint32_t f) { uint64_t v = 0; field(m, f, &v); return v; }
static float F32(PB m, uint32_t f) { uint64_t v; if (!field(m, f, &v)) return 0; uint32_t u = (uint32_t)v; float x; memcpy(&x, &u, 4); return isnan(x) ? 0 : x; }
static PB SUB(PB m, uint32_t f) { PB s; field(m, f, nullptr, &s); return s; }
static void STR(PB m, uint32_t f, char* out, size_t n) { PB s; out[0] = 0; if (field(m, f, nullptr, &s)) { size_t l = s.n < n - 1 ? s.n : n - 1; memcpy(out, s.p, l); out[l] = 0; } }

// ---------- gRPC-web до тарілки ----------
static std::vector<uint8_t> rx;
static bool grpc(uint32_t req, PB& msg, char* err, size_t en) {
  WiFiClient c; c.setTimeout(4);
  if (!c.connect(U.dishIp, 9201, 2500)) { snprintf(err, en, "Немає зв'язку з тарілкою"); return false; }
  uint8_t pl[16]; size_t n = 0; auto pv = [&](uint64_t v) { while (v >= 0x80) { pl[n++] = (uint8_t)(v | 0x80); v >>= 7; } pl[n++] = (uint8_t)v; };
  pv((1 << 3) | 0); pv(1); pv(((uint64_t)req << 3) | 2); pv(0);   // Request{ id: 1, <req>: {} }
  uint8_t fr[24] = { 0, 0, 0, 0, (uint8_t)n }; memcpy(fr + 5, pl, n);
  c.printf("POST /SpaceX.API.Device.Device/Handle HTTP/1.1\r\nHost: %s:9201\r\nContent-Type: application/grpc-web+proto\r\nX-Grpc-Web: 1\r\nAccept: application/grpc-web+proto\r\nContent-Length: %u\r\nConnection: close\r\n\r\n", U.dishIp, (unsigned)(n + 5));
  c.write(fr, n + 5);
  // заголовки
  String st = c.readStringUntil('\n'); if (st.indexOf(" 200") < 0) { snprintf(err, en, "Тарілка: %s", st.substring(9, 30).c_str()); return false; }
  bool chunked = false; long clen = -1;
  while (true) { String h = c.readStringUntil('\n'); h.trim(); if (h.isEmpty()) break; h.toLowerCase(); if (h.startsWith("transfer-encoding:") && h.indexOf("chunked") > 0) chunked = true; if (h.startsWith("content-length:")) clen = h.substring(15).toInt(); }
  rx.clear(); uint32_t t0 = millis(); uint8_t buf[1024];
  auto readN = [&](size_t want) { while (want && millis() - t0 < 8000) { int a = c.read(buf, want < sizeof buf ? want : sizeof buf); if (a > 0) { rx.insert(rx.end(), buf, buf + a); want -= a; } else if (!c.connected() && !c.available()) break; else delay(2); } };
  if (chunked) { while (millis() - t0 < 8000) { String l = c.readStringUntil('\n'); long sz = strtol(l.c_str(), nullptr, 16); if (sz <= 0) break; readN(sz); c.readStringUntil('\n'); if (rx.size() > 90000) break; } }
  else if (clen >= 0) readN((size_t)clen);
  else readN(90000);
  c.stop();
  // кадри gRPC-web: [прапорець][довжина 4 байти][дані]
  size_t i = 0;
  while (i + 5 <= rx.size()) {
    uint8_t flag = rx[i]; uint32_t l = ((uint32_t)rx[i + 1] << 24) | (rx[i + 2] << 16) | (rx[i + 3] << 8) | rx[i + 4]; i += 5; if (i + l > rx.size()) break;
    if (!(flag & 0x80)) { msg.p = rx.data() + i; msg.n = l; return true; }
    i += l;
  }
  snprintf(err, en, "Незрозуміла відповідь"); return false;
}

static void pollStatus() {
  PB msg; char err[48]; DishData d;
  if (grpc(1004, msg, err, sizeof err)) {
    PB st; if (field(msg, 2004, nullptr, &st)) {
      d.ok = true; d.state = (int)U64(st, 1006); if (!d.state) d.state = 1;
      d.snr = F32(st, 1001); d.drop = F32(st, 1003); d.down = F32(st, 1007) / 1e6f; d.up = F32(st, 1008) / 1e6f; d.ping = F32(st, 1009);
      d.uptime = (uint32_t)U64(SUB(st, 2), 1); d.stowed = U64(st, 1010) != 0;
      PB gps = SUB(st, 1015); d.gpsValid = U64(gps, 1) != 0; d.gpsSats = (int)U64(gps, 2);
      PB ob = SUB(st, 1004); d.obstr = F32(ob, 1); d.obsNow = U64(ob, 5) != 0;
      PB di = SUB(st, 1); STR(di, 2, d.hw, sizeof d.hw); STR(di, 3, d.sw, sizeof d.sw);
      PB al = SUB(st, 1005);
      static const struct { int f; const char* n; } A[] = { {1,"мотори"},{2,"перегрів"},{3,"нагрів"},{5,"щогла"},{6,"Ethernet"},{10,"живлення"},{17,"слабкий сигнал"},{20,"вода"},{23,"немає Ethernet"},{7,"роумінг"} };
      for (auto& a : A) if (U64(al, a.f)) { size_t l = strlen(d.alerts); snprintf(d.alerts + l, sizeof d.alerts - l, "%s%s", l ? ", " : "", a.n); }
      d.heating = U64(al, 9) != 0; d.swReady = U64(st, 1030) != 0;
    } else snprintf(d.err, sizeof d.err, "Незрозуміла відповідь");
  } else snprintf(d.err, sizeof d.err, "%s", err);
  xSemaphoreTake(mx, portMAX_DELAY); D = d; if (d.ok) H.add(d.down, d.up, d.ping); xSemaphoreGive(mx);
}
static void pollMap() {
  PB msg; char err[48]; if (!grpc(2008, msg, err, sizeof err)) return;
  PB m; if (!field(msg, 2008, nullptr, &m)) return;
  int rows = (int)U64(m, 1), cols = (int)U64(m, 2); float me = F32(m, 4); if (rows <= 0 || cols <= 0 || rows > 128 || cols > 128) return;
  static SkyMap t; t.rows = rows; t.cols = cols; t.minEl = me > 0 ? me : 25; t.clear = t.bad = t.none = 0;
  int k = 0; const uint8_t* p = m.p; const uint8_t* e = m.p + m.n; uint32_t f; int wt; uint64_t v; PB b;
  auto put = [&](float x) { if (k >= rows * cols) return; int y = k / cols, xx = k % cols; float dx = (xx - cols / 2.f) / (cols / 2.f), dy = (y - rows / 2.f) / (rows / 2.f); bool in = dx * dx + dy * dy <= 1;
    uint8_t q = x < 0 || isnan(x) ? 255 : (uint8_t)constrain((int)(x * 254), 0, 254); t.v[k++] = q;
    if (in) { if (q == 255) t.none++; else if (q < 127) t.bad++; else t.clear++; } };
  while (next(p, e, f, wt, v, b)) if (f == 3) {
    if (wt == 2) for (size_t i = 0; i + 4 <= b.n; i += 4) { float x; memcpy(&x, b.p + i, 4); put(x); }
    else if (wt == 5) { uint32_t u = (uint32_t)v; float x; memcpy(&x, &u, 4); put(x); }
  }
  if (k != rows * cols) return;
  t.ok = true; xSemaphoreTake(mx, portMAX_DELAY); M = t; xSemaphoreGive(mx);
}
static void netTask(void*) {
  uint32_t lastMap = 0;
  for (;;) {
    if (WiFi.status() == WL_CONNECTED) {
      pollStatus();
      if (wantMap || millis() - lastMap > (U.page == 1 ? 60000UL : 300000UL)) { pollMap(); lastMap = millis(); wantMap = false; }
    } else { xSemaphoreTake(mx, portMAX_DELAY); D.ok = false; snprintf(D.err, sizeof D.err, "Немає Wi-Fi"); xSemaphoreGive(mx); }
    vTaskDelay(pdMS_TO_TICKS(2000));
  }
}

// ---------- сторінка в браузері ----------
static const char PAGE[] PROGMEM = R"HTML(<!doctype html><html lang="uk"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Starlink Display</title>
<style>body{margin:0;background:#000;color:#f2f4f5;font:15px system-ui,sans-serif}main{max-width:560px;margin:auto;padding:18px}h1{font-size:22px;font-weight:600;margin:6px 0 14px}
.g{display:grid;grid-template-columns:1fr 1fr;gap:10px}.c{background:#121418;border-radius:14px;padding:14px}.l{color:#8a9099;font-size:13px}.v{font-size:30px;font-weight:500;margin-top:4px}.u{font-size:13px;color:#8a9099}
.s{display:flex;align-items:center;gap:8px;margin-bottom:12px}.d{width:10px;height:10px;border-radius:50%}a{color:#5b9bff}.f{color:#555b63;font-size:12px;margin-top:22px}</style></head>
<body><main><h1>Starlink Display</h1><div class="s"><span class="d" id="dot"></span><span id="st">…</span></div>
<div class="g"><div class="c"><div class="l">Завантаження</div><div class="v" id="dn">—</div><div class="u">Мбіт/с</div></div><div class="c"><div class="l">Віддача</div><div class="v" id="up">—</div><div class="u">Мбіт/с</div></div>
<div class="c"><div class="l">Пінг</div><div class="v" id="pg">—</div><div class="u">мс</div></div><div class="c"><div class="l">Перешкоди</div><div class="v" id="ob">—</div><div class="u">%</div></div></div>
<p class="l" id="info"></p><p><a href="/update">Оновити прошивку екрана</a></p><div class="f">Starlink Display __VER__ · yompix · <a href="https://t.me/yompixgames">t.me/yompixgames</a></div></main>
<script>async function t(){try{const r=await fetch('/api');const j=await r.json();
st.textContent=j.state;dot.style.background=j.color;dn.textContent=j.ok?j.down.toFixed(1):'—';up.textContent=j.ok?j.up.toFixed(1):'—';pg.textContent=j.ok?Math.round(j.ping):'—';ob.textContent=j.ok?(j.obstr*100).toFixed(1):'—';
info.textContent=(j.hw?('Тарілка '+j.hw+' · прошивка '+j.sw):'')+(j.alerts?(' · Попередження: '+j.alerts):'')}catch(e){}}t();setInterval(t,2000)</script></body></html>)HTML";
static const char UPD[] PROGMEM = R"HTML(<!doctype html><html lang="uk"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Оновлення</title>
<style>body{margin:0;background:#000;color:#f2f4f5;font:15px system-ui,sans-serif}main{max-width:520px;margin:auto;padding:18px}button{background:#f2f4f5;color:#000;border:0;border-radius:20px;padding:10px 18px;font-size:15px}</style></head>
<body><main><h2>Оновити прошивку</h2><p>Оберіть файл <b>StarlinkDisplay.bin</b>. Не вимикайте живлення, доки екран не перезапуститься.</p>
<form method="POST" action="/update" enctype="multipart/form-data"><input type="file" name="f" accept=".bin"><br><br><button>Оновити</button></form></main></body></html>)HTML";
static void webSetup() {
  server.on("/", [] { String p = FPSTR(PAGE); p.replace("__VER__", FW_VER); server.send(200, "text/html; charset=utf-8", p); });
  server.on("/api", [] {
    xSemaphoreTake(mx, portMAX_DELAY); DishData d = D; xSemaphoreGive(mx);
    char col[8]; uint16_t c = stateColor(d); snprintf(col, sizeof col, "%s", c == GREEN ? "#4fd1a5" : c == YEL ? "#f2c14e" : "#ff5c5c");
    String j = "{\"ok\":" + String(d.ok ? "true" : "false") + ",\"state\":\"" + stateText(d) + "\",\"color\":\"" + col + "\",\"down\":" + String(d.down, 2) + ",\"up\":" + String(d.up, 2) + ",\"ping\":" + String(d.ping, 1) +
      ",\"obstr\":" + String(d.obstr, 4) + ",\"uptime\":" + String(d.uptime) + ",\"hw\":\"" + d.hw + "\",\"sw\":\"" + d.sw + "\",\"alerts\":\"" + d.alerts + "\"}";
    server.send(200, "application/json; charset=utf-8", j); });
  server.on("/update", HTTP_GET, [] { server.send(200, "text/html; charset=utf-8", FPSTR(UPD)); });
  server.on("/update", HTTP_POST, [] { bool ok = !Update.hasError(); server.send(200, "text/html; charset=utf-8", ok ? "<meta charset=utf-8><body style='background:#000;color:#fff;font:16px sans-serif;padding:20px'>Готово! Екран перезапускається…" : "<meta charset=utf-8>Помилка оновлення"); delay(800); if (ok) ESP.restart(); },
    [] { HTTPUpload& up = server.upload();
      if (up.status == UPLOAD_FILE_START) { render([] { drawMsg("Оновлення…", "Не вимикайте живлення", ""); }); Update.begin(UPDATE_SIZE_UNKNOWN); }
      else if (up.status == UPLOAD_FILE_WRITE) Update.write(up.buf, up.currentSize);
      else if (up.status == UPLOAD_FILE_END) Update.end(true); });
  server.begin();
}

// ---------- дотики ----------
static void calibrate() {
  render([] { drawMsg("Калібрування дотику", "Торкайтеся стилусом стрілок у кутах", "по черзі"); }); delay(1800);
  uint16_t cal[8]; lcd.fillScreen(BG); lcd.calibrateTouch(cal, TFT_WHITE, TFT_BLACK, 18);
  prefs.putBytes("cal", cal, sizeof cal); lcd.setTouchCalibrate(cal);
}
static bool touching = false; static int tx0, ty0, tx1, ty1; static uint32_t lastDraw = 0; static bool dirty = true;
static void onTap(int x, int y) {
  if (y >= 204) { int p = constrain(x / 64, 0, 4); if (p != U.page) { U.page = p; if (p == 1) wantMap = true; dirty = true; } return; }
  if (U.page != 4) return;
  if (hit(B_MINUS, x, y)) U.bright = max(5, U.bright - 10);
  else if (hit(B_PLUS, x, y)) U.bright = min(100, U.bright + 10);
  else if (hit(B_NIGHT, x, y)) U.night = !U.night;
  else if (hit(B_INV, x, y)) U.inv = !U.inv;
  else if (hit(B_FLIP, x, y)) U.flip = !U.flip;
  else if (hit(B_LED, x, y)) U.led = !U.led;
  else if (hit(B_CAL, x, y)) { calibrate(); }
  else if (hit(B_WIFI, x, y)) { render([] { drawMsg("Інший Wi-Fi", "Екран перезапуститься і створить", "мережу Starlink-Display"); }); delay(1500); WiFiManager wm; wm.resetSettings(); ESP.restart(); }
  else return;
  saveSettings(); applyDisplay(); dirty = true;
}
static void touchLoop() {
  int32_t x, y;
  if (lcd.getTouch(&x, &y)) { if (!touching) { touching = true; tx0 = x; ty0 = y; } tx1 = x; ty1 = y; }
  else if (touching) {
    touching = false; int dx = tx1 - tx0, dy = ty1 - ty0;
    if (abs(dx) > 60 && abs(dy) < 45 && ty0 < 204) { U.page = (U.page + (dx < 0 ? 1 : 4)) % 5; if (U.page == 1) wantMap = true; dirty = true; }   // гортання
    else onTap(tx0, ty0);
  }
}

// ---------- запуск ----------
void setup() {
  Serial.begin(115200);
  pinMode(0, INPUT_PULLUP); pinMode(4, OUTPUT); pinMode(16, OUTPUT); pinMode(17, OUTPUT); digitalWrite(4, HIGH); digitalWrite(16, HIGH); digitalWrite(17, HIGH);
  mx = xSemaphoreCreateMutex();
  prefs.begin("sd", false);
  U.bright = prefs.getInt("bright", 80); U.inv = prefs.getBool("inv", false); U.flip = prefs.getBool("flip", false); U.night = prefs.getBool("night", true); U.led = prefs.getBool("led", true);
  if (digitalRead(0) == LOW) { U.inv = !U.inv; prefs.putBool("inv", U.inv); }   // кнопка BOOT при ввімкненні — перемкнути інверсію
  lcd.init(); applyDisplay(); fontsInit();
  strip.setColorDepth(16);
  if (!strip.createSprite(320, 120)) { stripH = 60; if (!strip.createSprite(320, 60)) { stripH = 30; strip.createSprite(320, 30); } }
  render([] { drawSplash("Запускаюсь…"); });
  uint16_t cal[8]; if (prefs.getBytes("cal", cal, sizeof cal) == sizeof cal) lcd.setTouchCalibrate(cal); else calibrate();

  WiFi.mode(WIFI_STA); WiFi.setHostname("starlink-display");
  WiFiManager wm; wm.setTitle("Starlink Display"); wm.setConfigPortalTimeout(0); wm.setConnectTimeout(20);
  wm.setAPCallback([](WiFiManager*) { render([] { drawSetup("Starlink-Display"); }); });
  render([] { drawSplash("Підключаюсь до Wi-Fi…"); });
  wm.autoConnect("Starlink-Display");
  WiFi.setAutoReconnect(true);
  MDNS.begin("starlink-display");
  configTzTime("EET-2EEST,M3.5.0/3,M10.5.0/4", "pool.ntp.org", "time.google.com");
  webSetup();
  xTaskCreatePinnedToCore(netTask, "net", 8192, nullptr, 1, nullptr, 0);
}

void loop() {
  server.handleClient();
  touchLoop();
  uint32_t now = millis();
  if (dirty || now - lastDraw > 1000) {
    U.wifiOk = WiFi.status() == WL_CONNECTED; U.rssi = WiFi.RSSI();
    snprintf(U.ip, sizeof U.ip, "%s", U.wifiOk ? WiFi.localIP().toString().c_str() : ""); snprintf(U.ssid, sizeof U.ssid, "%s", WiFi.SSID().c_str());
    struct tm t = {}; if (getLocalTime(&t, 0)) strftime(U.clock, sizeof U.clock, "%H:%M", &t); else U.clock[0] = 0;
    static int lastMin = -1; if (t.tm_min != lastMin) { lastMin = t.tm_min; applyDisplay(); }   // нічна яскравість
    xSemaphoreTake(mx, portMAX_DELAY); static DishData d; static History h; d = D; h = H; bool mapOk = M.ok; xSemaphoreGive(mx);
    if (U.page == 1 && mapOk) { xSemaphoreTake(mx, portMAX_DELAY); render([&] { drawAll(d, h, M, U); }); xSemaphoreGive(mx); }
    else render([&] { drawAll(d, h, M, U); });
    led(stateColor(d));
    dirty = false; lastDraw = now;
  }
  delay(10);
}
