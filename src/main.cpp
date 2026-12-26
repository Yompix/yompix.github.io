// Starlink Display — окремий екранчик Starlink на «жовтих платах» ESP32-2432S028 (2.8") і ESP32-2432S024 (2.4", збирається з -DBOARD_24)
// Підключається до Wi-Fi Starlink і сам читає тарілку (192.168.100.1:9201).
// Тільки читає. Єдиний виняток — «Авто-GPS» (вимкнено, доки не ввімкнуть у «Ще»): тоді вимикає на тарілці GPS.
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

#define FW_VER "1.3"

// ---------- плата: екран 240x320 (HSPI), сенсор, підсвітка ----------
// Плата 2.8": сенсор XPT2046 на окремій шині, підсвітка GPIO21. Плата 2.4": підсвітка GPIO27, а сенсор буває різний (див. findTouch).
#ifdef BOARD_24
#define BIN_NAME "StarlinkDisplay-2.4.bin"
#define PIN_BL 27
enum { TCH_NONE, TCH_BUS, TCH_OWN, TCH_CAP };   // сенсор: немає; XPT2046 на шині екрана; XPT2046 на своїй шині; ємнісний CST820
#else
#define BIN_NAME "StarlinkDisplay.bin"
#define PIN_BL 21
#endif
// «Жовті плати» продають із двома різними екранами: ILI9341 (старіші, один USB) і ST7789 (новіші, два USB). Команди в них різні:
// якщо переплутати, картинка розсипається на смуги й міняються кольори. Тому під час запуску питаємо в самого екрана, хто він.
enum { SCR_ILI = 1, SCR_ST = 2 };
#define SCR_CS 15
#define TCH_CS 33
class LGFX : public lgfx::LGFX_Device {
  lgfx::Panel_ILI9341 _ili; lgfx::Panel_ST7789 _st; lgfx::Bus_SPI _bus; lgfx::Light_PWM _light; lgfx::Touch_XPT2046 _touch;
  template <class P> void use(P& p) {
    auto c = p.config(); c.pin_cs = SCR_CS; c.pin_rst = -1; c.pin_busy = -1; c.panel_width = 240; c.panel_height = 320; c.bus_shared = false; p.config(c);
    p.setBus(&_bus); p.setLight(&_light); p.setTouch(&_touch); setPanel(&p);
#ifdef BOARD_24
    if (tch == TCH_CAP) p.setTouch(&_cap); else if (tch == TCH_NONE) p.setTouch(nullptr);   // без сенсора порожню лінію не слухаємо: завади скидалися б на дотики
#endif
  }
#ifdef BOARD_24
  lgfx::Touch_CST816S _cap;   // CST820 розмовляє так само, як CST816S
  // Чи є на цій шині XPT2046? Без натиску він завжди відповідає однаково: Z1 ≈ 0, Z2 ≈ 4095. Порожня лінія на обидва питання каже те саме.
  static bool xptHere(int host) {
    alignas(4) uint8_t d[52] = {}; for (int i = 0; i < 16; i++) d[i * 3] = i & 1 ? 0xC1 : 0xB1; d[48] = 0x80;
    lgfx::spi::beginTransaction(host, 1000000, 0); digitalWrite(TCH_CS, LOW); lgfx::spi::readBytes(host, d, sizeof d); digitalWrite(TCH_CS, HIGH); lgfx::spi::endTransaction(host);
    int n = 0; auto z = [&](int i) { return (d[i * 3 + 1] << 8 | d[i * 3 + 2]) >> 3; };
    for (int i = 0; i < 16; i += 2) n += z(i + 1) < 4096 && z(i + 1) > z(i) + 500;
    return n > 6;
  }
  // Зовні плати 2.4" не відрізнити: S024R — XPT2046 на одній шині з екраном, S024C — ємнісний CST820, S024N — без сенсора,
  // у деяких клонів — XPT2046 на своїй шині, як на платі 2.8". Тому питаємо самі мікросхеми.
  static int findTouch() {
    if (xptHere(HSPI_HOST)) return TCH_BUS;
    // CST820 засинає за кілька секунд і тоді мовчить, доки його не торкнуться. Тому скидаємо, питаємо одразу й просимо більше не спати (0xFE)
    pinMode(25, OUTPUT); digitalWrite(25, LOW); delay(10); digitalWrite(25, HIGH); lgfx::i2c::init(0, TCH_CS, 32).has_value();
    uint8_t reg = 0xA7, v = 0;
    for (int i = 0; i < 15; i++) { delay(20); if (lgfx::i2c::transactionWriteRead(0, 0x15, &reg, 1, &v, 1).has_value()) { lgfx::i2c::writeRegister8(0, 0x15, 0xFE, 1).has_value(); return TCH_CAP; } }
    lgfx::i2c::release(0).has_value(); pinMode(TCH_CS, OUTPUT); digitalWrite(TCH_CS, HIGH);
    lgfx::spi::init(VSPI_HOST, 25, 39, 32).has_value(); if (xptHere(VSPI_HOST)) return TCH_OWN;
    lgfx::spi::release(VSPI_HOST); pinMode(25, OUTPUT); digitalWrite(25, HIGH); return TCH_NONE;
  }
#endif
  static uint32_t readReg(lgfx::IBus& b, uint8_t cmd) {
    b.beginTransaction(); digitalWrite(SCR_CS, HIGH); b.writeCommand(0, 8); b.wait();
    digitalWrite(SCR_CS, LOW); b.writeCommand(cmd, 8); b.beginRead(1); uint32_t r = 0; for (int i = 0; i < 4; i++) r |= (uint32_t)(b.readData(8) & 0xFF) << (i * 8);
    b.endTransaction(); digitalWrite(SCR_CS, HIGH); return r;
  }
public:
  uint32_t id = 0, stat = 0; int type = 0;
#ifdef BOARD_24
  int tch = TCH_NONE;
  const char* touchName() const { return tch == TCH_NONE ? "немає" : tch == TCH_CAP ? "CST820" : "XPT2046"; }
#endif
  LGFX() {
    { auto c = _bus.config(); c.spi_host = HSPI_HOST; c.spi_mode = 0; c.freq_write = 40000000; c.freq_read = 16000000; c.spi_3wire = false; c.use_lock = true;
      c.dma_channel = SPI_DMA_CH_AUTO; c.pin_sclk = 14; c.pin_mosi = 13; c.pin_miso = 12; c.pin_dc = 2; _bus.config(c); }
    { auto c = _light.config(); c.pin_bl = PIN_BL; c.invert = false; c.freq = 12000; c.pwm_channel = 7; _light.config(c); }
    { auto c = _touch.config(); c.x_min = 300; c.x_max = 3900; c.y_min = 3700; c.y_max = 200; c.pin_int = 36; c.bus_shared = false; c.offset_rotation = 0;
      c.spi_host = VSPI_HOST; c.freq = 1000000; c.pin_sclk = 25; c.pin_mosi = 32; c.pin_miso = 39; c.pin_cs = TCH_CS; _touch.config(c); }
  }
  // хто відповідає: SCR_ILI, SCR_ST або 0 (мовчить). Заразом скидає регістри екрана — після оновлення по Wi-Fi там лишаються старі.
  int detect() {
    pinMode(SCR_CS, OUTPUT); digitalWrite(SCR_CS, HIGH);
#ifdef BOARD_24
    pinMode(TCH_CS, OUTPUT); digitalWrite(TCH_CS, HIGH);   // сенсор на тій самій шині має мовчати, поки відповідає екран
#endif
    lgfx::Bus_SPI b; auto c = b.config(); c.spi_host = HSPI_HOST; c.spi_mode = 0; c.freq_write = 8000000; c.freq_read = 8000000; c.spi_3wire = false; c.use_lock = true;
    c.dma_channel = 0; c.pin_sclk = 14; c.pin_mosi = 13; c.pin_miso = 12; c.pin_dc = 2; b.config(c); b.init();
    int t = 0;
    for (int i = 0; i < 3 && !t; i++) { if (i) delay(50); id = readReg(b, 0x04); stat = readReg(b, 0x09); t = (id & 0xFF) == 0x85 ? SCR_ST : (id & 0xFF) == 0 && (stat & 0xFFFFFF) ? SCR_ILI : 0; }
    b.beginTransaction(); digitalWrite(SCR_CS, LOW); b.writeCommand(0x01, 8); b.wait(); b.endTransaction(); digitalWrite(SCR_CS, HIGH); delay(150);
#ifdef BOARD_24
    tch = findTouch();
#endif
    b.release(); return t;
  }
  void select(int t) {
    type = t; auto c = _touch.config(); c.offset_rotation = t == SCR_ILI ? 0 : 2;
#ifdef BOARD_24
    c.pin_int = -1; if (tch != TCH_OWN) { c.spi_host = HSPI_HOST; c.bus_shared = true; c.pin_sclk = 14; c.pin_mosi = 13; c.pin_miso = 12; }
    auto k = _cap.config(); k.x_min = 0; k.x_max = 239; k.y_min = 0; k.y_max = 319; k.bus_shared = false; k.offset_rotation = t == SCR_ILI ? 2 : 0;
    k.i2c_port = 0; k.i2c_addr = 0x15; k.pin_sda = 33; k.pin_scl = 32; k.pin_rst = -1; k.pin_int = -1; k.freq = 400000; _cap.config(k);
#endif
    _touch.config(c); if (t == SCR_ILI) use(_ili); else use(_st);
  }
  const char* name() const { return type == SCR_ILI ? "ILI9341" : "ST7789"; }
};
static LGFX lcd;
static lgfx::LGFX_Sprite strip(&lcd);
static int stripH = 60;   // висота смуги: 60 рядків — це 38 КБ пам'яті. Смуга 120 малює лише на ~10% швидше, а пам'ять потрібна мережі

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
static void saveSettings() { prefs.putInt("bright", U.bright); prefs.putBool("inv", U.inv); prefs.putBool("flip", U.flip); prefs.putBool("night", U.night); prefs.putBool("led", U.led); prefs.putBool("agps", U.autoGps); }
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
    case 2: { uint64_t l; if (!varint(p, e, l) || l > (uint64_t)(e - p)) return false; b.p = p; b.n = (size_t)l; p += l; return true; }
    case 5: { if (p + 4 > e) return false; uint32_t x; memcpy(&x, p, 4); v = x; p += 4; return true; }
    default: return false;
  }
}
static bool field(PB m, uint32_t want, uint64_t* v = nullptr, PB* sub = nullptr, int* w = nullptr) {
  const uint8_t* p = m.p; const uint8_t* e = m.p + m.n; uint32_t f; int wt; uint64_t x = 0; PB b; bool found = false;
  while (next(p, e, f, wt, x, b)) if (f == want) { if (v) *v = x; if (sub) *sub = b; if (w) *w = wt; found = true; }   // останнє значення (як у protobuf)
  return found;
}
static uint64_t U64(PB m, uint32_t f) { uint64_t v = 0; field(m, f, &v); return v; }
static float F32(PB m, uint32_t f) { uint64_t v; if (!field(m, f, &v)) return 0; uint32_t u = (uint32_t)v; float x; memcpy(&x, &u, 4); return isnan(x) ? 0 : x; }
static PB SUB(PB m, uint32_t f) { PB s; field(m, f, nullptr, &s); return s; }
static void STR(PB m, uint32_t f, char* out, size_t n) { PB s; out[0] = 0; if (field(m, f, nullptr, &s)) { size_t l = s.n < n - 1 ? s.n : n - 1; memcpy(out, s.p, l); out[l] = 0; } }

// ---------- gRPC-web до тарілки ----------
// Відповідь читаємо потоком: карта перешкод важить ~60 КБ, а найбільший вільний шматок пам'яті менший (поруч буфер екрана).
struct Body {
  WiFiClient& c; bool chunked = false, end = false; long left = -1; uint32_t t0 = millis(), pos = 0; int n = 0, i = 0; uint8_t buf[512];
  explicit Body(WiFiClient& x) : c(x) {}
  virtual bool fill() {
    if (end) return false;
    if (chunked && left <= 0) { if (left == 0) c.readStringUntil('\n'); String l = c.readStringUntil('\n'); left = strtol(l.c_str(), nullptr, 16); }
    if (left != 0 && !(chunked && left < 0)) while (millis() - t0 < 8000) {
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
static size_t reqBytes(uint8_t* pl, uint32_t req, int arg = -1) {   // Request{ id: 1, <req>: {} або { 1: arg } }
  size_t n = 0; auto pv = [&](uint64_t v) { while (v >= 0x80) { pl[n++] = (uint8_t)(v | 0x80); v >>= 7; } pl[n++] = (uint8_t)v; };
  pv((1 << 3) | 0); pv(1); pv(((uint64_t)req << 3) | 2); if (arg < 0) pv(0); else { pv(2); pv((1 << 3) | 0); pv(arg); } return n;
}
// надсилає запит і доходить до кадру з даними; len — довжина повідомлення; arg 0/1 — команда «ні/так», -1 — просто запит
static bool grpcOpen(uint32_t req, WiFiClient& c, Body& b, uint32_t& len, char* err, size_t en, int arg = -1) {
  c.setTimeout(4);
  if (!c.connect(U.dishIp, 9201, 2500)) { snprintf(err, en, "Немає зв'язку з тарілкою"); return false; }
  uint8_t pl[16]; size_t n = reqBytes(pl, req, arg);
  uint8_t fr[24] = { 0, 0, 0, 0, (uint8_t)n }; memcpy(fr + 5, pl, n);
  c.printf("POST /SpaceX.API.Device.Device/Handle HTTP/1.1\r\nHost: %s:9201\r\nContent-Type: application/grpc-web+proto\r\nX-Grpc-Web: 1\r\nAccept: application/grpc-web+proto\r\nContent-Length: %u\r\nConnection: close\r\n\r\n", U.dishIp, (unsigned)(n + 5));
  c.write(fr, n + 5);
  // заголовки
  String st = c.readStringUntil('\n'); if (st.indexOf(" 200") < 0) { snprintf(err, en, "Тарілка: %s", st.length() > 9 ? st.substring(9, 30).c_str() : "не відповіла"); return false; }
  while (true) { String h = c.readStringUntil('\n'); h.trim(); if (h.isEmpty()) break; h.toLowerCase(); if (h.startsWith("transfer-encoding:") && h.indexOf("chunked") > 0) b.chunked = true; if (h.startsWith("content-length:")) b.left = h.substring(15).toInt(); }
  if (b.chunked) b.left = -1;
  b.t0 = millis();
  // кадри gRPC-web: [прапорець][довжина 4 байти][дані]
  for (;;) {
    uint8_t h[5]; if (!b.read(h, 5)) break;
    len = ((uint32_t)h[1] << 24) | ((uint32_t)h[2] << 16) | ((uint32_t)h[3] << 8) | h[4]; if (!(h[0] & 0x80)) return true;
    if (!b.read(nullptr, len)) break;
  }
  snprintf(err, en, "Незрозуміла відповідь"); return false;
}
static std::vector<uint8_t> rx;
static bool grpc(uint32_t req, PB& msg, char* err, size_t en, int arg = -1) {   // невелика відповідь цілком
  WiFiClient c; Body b(c); uint32_t len = 0; if (!grpcOpen(req, c, b, len, err, en, arg)) return false;
  if (len <= 16384) { rx.resize(len); if (b.read(rx.data(), len)) { msg.p = rx.data(); msg.n = len; return true; } }
  snprintf(err, en, "Незрозуміла відповідь"); return false;
}

static void pollStatus() {
  PB msg; char err[48]; DishData d;
  if (grpc(1004, msg, err, sizeof err)) {
    PB st; if (field(msg, 2004, nullptr, &st)) {
      d.ok = true; d.state = (int)U64(st, 1006);   // старі прошивки тарілки; нові замість цього шлють причину обриву (1014)
      PB out; if (!d.state) { if (field(st, 1014, nullptr, &out)) { d.cause = (int)U64(out, 1); d.state = d.cause == 1 ? 3 : 2; } else d.state = 1; }
      d.snr = F32(st, 1001); d.drop = F32(st, 1003); d.down = F32(st, 1007) / 1e6f; d.up = F32(st, 1008) / 1e6f; d.ping = F32(st, 1009);
      d.uptime = (uint32_t)U64(SUB(st, 2), 1); d.stowed = U64(st, 1010) != 0; PB al2 = SUB(st, 1027); d.az = al2.n ? F32(al2, 4) : F32(st, 1011);
      PB gps; d.gpsKnown = field(st, 1015, nullptr, &gps); d.gpsValid = U64(gps, 1) != 0; d.gpsSats = (int)U64(gps, 2); d.gpsOff = U64(gps, 4) != 0;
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
  WiFiClient c; Body b(c); uint32_t len = 0; char err[48]; if (!grpcOpen(2008, c, b, len, err, sizeof err)) return;
  static SkyMap t; t.rows = t.cols = t.frame = 0; t.minEl = 25; t.clear = t.bad = t.none = 0;
  int k = 0; uint64_t key, v; uint32_t end = b.pos + len;
  auto put = [&](float x) { if (k < (int)sizeof t.v) t.v[k] = x < 0 || isnan(x) ? 255 : (uint8_t)constrain((int)(x * 254), 0, 254); k++; };
  while (b.pos < end) {
    if (!b.var(key)) return;
    if ((key >> 3) != 2008 || (key & 7) != 2) { if (!b.skip(key & 7)) return; continue; }
    if (!b.var(v)) return; uint32_t e = b.pos + (uint32_t)v;
    while (b.pos < e) {   // DishGetObstructionMapResponse
      if (!b.var(key)) return; uint32_t f = (uint32_t)(key >> 3); int wt = key & 7; float x;
      if (wt == 0) { if (!b.var(v)) return; int q = v > 1000 ? 1000 : (int)v; if (f == 1) t.rows = q; else if (f == 2) t.cols = q; else if (f == 6) t.frame = q; }
      else if (wt == 5) { if (!b.read(&x, 4)) return; if (f == 3) put(x); else if (f == 4 && x > 0) t.minEl = x; }
      else if (wt == 2 && f == 3) { if (!b.var(v)) return; for (uint32_t j = 0; j + 4 <= v; j += 4) { if (!b.read(&x, 4)) return; put(x); } }
      else if (!b.skip(wt)) return;
    }
  }
  if (t.rows <= 0 || t.cols <= 0 || k > (int)sizeof t.v || k != t.rows * t.cols) return;
  for (int j = 0; j < k; j++) {
    float dx = (j % t.cols - t.cols / 2.f) / (t.cols / 2.f), dy = (j / t.cols - t.rows / 2.f) / (t.rows / 2.f); if (dx * dx + dy * dy > 1) continue;
    if (t.v[j] == 255) t.none++; else if (t.v[j] < 127) t.bad++; else t.clear++;
  }
  t.ok = true; xSemaphoreTake(mx, portMAX_DELAY); M = t; xSemaphoreGive(mx);
}
// ---------- «Авто-GPS» ----------
// Те саме, що в інших програмах Starlink Monitor: після кожного перезапуску тарілка знову вмикає GPS, а екран одразу його вимикає.
// Коли режим вимикають, GPS повертаємо — але тільки якщо вимикали його ми (gpsme).
static void autoGpsStep(const DishData& d) {
  static uint32_t at = 0, wait = 0; static int tries = 0; static bool prev = false, mine = prefs.getBool("gpsme", false);
  bool on = U.autoGps; if (on != prev) { prev = on; tries = 0; wait = 0; }   // щойно перемкнули — діємо одразу
  if (!d.ok || !d.gpsKnown) return;
  if (!on && mine && !d.gpsOff) { mine = false; prefs.remove("gpsme"); }
  if (on ? d.gpsOff : !mine) { tries = 0; wait = 0; U.gpsBad = false; return; }   // усе вже так, як треба
  if (millis() - at < wait) return;
  U.gpsBad = tries > 0;   // команду вже надсилали, а нічого не змінилося
  if (on && !mine) { mine = true; prefs.putBool("gpsme", true); }
  PB m; char err[48]; grpc(2014, m, err, sizeof err, on ? 1 : 0);   // чи подіяло — видно з наступного опитування
  at = millis(); wait = ++tries < 4 ? 15000 : 300000;
}
static void netTask(void*) {
  uint32_t lastMap = 0;
  for (;;) {
    if (WiFi.status() == WL_CONNECTED) {
      pollStatus(); autoGpsStep(D);
      if (wantMap || millis() - lastMap > (U.page == P_SKY ? 60000UL : 300000UL)) { pollMap(); lastMap = millis(); wantMap = false; }
    } else { xSemaphoreTake(mx, portMAX_DELAY); D.ok = false; snprintf(D.err, sizeof D.err, "Немає Wi-Fi"); xSemaphoreGive(mx); }
    vTaskDelay(pdMS_TO_TICKS(2000));
  }
}

#include "devices.h"

// ---------- сторінка в браузері ----------
static const char PAGE[] PROGMEM = R"HTML(<!doctype html><html lang="uk"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Starlink Display</title>
<style>body{margin:0;background:#000;color:#f2f4f5;font:15px system-ui,sans-serif}main{max-width:560px;margin:auto;padding:18px}h1{font-size:22px;font-weight:600;margin:6px 0 14px}
.g{display:grid;grid-template-columns:1fr 1fr;gap:10px}.c{background:#121418;border-radius:14px;padding:14px}.l{color:#8a9099;font-size:13px}.v{font-size:30px;font-weight:500;margin-top:4px}.u{font-size:13px;color:#8a9099}
.s{display:flex;align-items:center;gap:8px;margin-bottom:12px}.d{width:10px;height:10px;border-radius:50%}a{color:#5b9bff}.f{color:#555b63;font-size:12px;margin-top:22px}</style></head>
<body><main><h1>Starlink Display</h1><div class="s"><span class="d" id="dot"></span><span id="st">…</span></div>
<div class="g"><div class="c"><div class="l">Завантаження</div><div class="v" id="dn">—</div><div class="u">Мбіт/с</div></div><div class="c"><div class="l">Віддача</div><div class="v" id="up">—</div><div class="u">Мбіт/с</div></div>
<div class="c"><div class="l">Пінг</div><div class="v" id="pg">—</div><div class="u">мс</div></div><div class="c"><div class="l">Перешкоди</div><div class="v" id="ob">—</div><div class="u">%</div></div></div>
<p class="l" id="info"></p><p><a href="/update">Оновити прошивку екрана</a></p><div class="f">Starlink Display __VER__ · екран __SCR__ · yompix · <a href="https://t.me/yompixgames">t.me/yompixgames</a></div></main>
<script>async function t(){try{const r=await fetch('/api');const j=await r.json();
st.textContent=j.state;dot.style.background=j.color;dn.textContent=j.ok?j.down.toFixed(1):'—';up.textContent=j.ok?j.up.toFixed(1):'—';pg.textContent=j.ok?Math.round(j.ping):'—';ob.textContent=j.ok?(j.obstr*100).toFixed(1):'—';
info.textContent=(j.hw?('Тарілка '+j.hw+' · прошивка '+j.sw):'')+(j.alerts?(' · Попередження: '+j.alerts):'')}catch(e){}}t();setInterval(t,2000)</script></body></html>)HTML";
static const char UPD[] PROGMEM = R"HTML(<!doctype html><html lang="uk"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Оновлення</title>
<style>body{margin:0;background:#000;color:#f2f4f5;font:15px system-ui,sans-serif}main{max-width:520px;margin:auto;padding:18px}button{background:#f2f4f5;color:#000;border:0;border-radius:20px;padding:10px 18px;font-size:15px}</style></head>
<body><main><h2>Оновити прошивку</h2><p>Оберіть файл <b>)HTML" BIN_NAME R"HTML(</b>. Не вимикайте живлення, доки екран не перезапуститься.</p>
<form method="POST" action="/update" enctype="multipart/form-data"><input type="file" name="f" accept=".bin"><br><br><button>Оновити</button></form></main></body></html>)HTML";
#ifdef BOARD_24
#define ABOUT String(lcd.name()) + " · сенсор: " + lcd.touchName()
#define API_BOARD ",\"board\":\"2.4\",\"touch\":\"" + lcd.touchName() + "\""
// Файли для плат 2.4" і 2.8" схожі, але з чужим екран темний. Свій упізнаємо за назвою файла: вона є всередині самої прошивки.
static bool ownFw = false;
static void ownFwStart() { ownFw = false; }
static void ownFwScan(const uint8_t* p, size_t n) { static const char w[] = BIN_NAME; static size_t k = 0; for (; n--; p++) { k = *p == w[k] ? k + 1 : *p == w[0]; if (!w[k]) { ownFw = true; k = 0; } } }
#else
#define ABOUT lcd.name()
#define API_BOARD
static const bool ownFw = true; static void ownFwStart() {} static void ownFwScan(const uint8_t*, size_t) {}
#endif
static void webSetup() {
  server.on("/", [] { String p = FPSTR(PAGE); p.replace("__VER__", FW_VER); p.replace("__SCR__", ABOUT); server.send(200, "text/html; charset=utf-8", p); });
  server.on("/api", [] {
    xSemaphoreTake(mx, portMAX_DELAY); DishData d = D; int cn = rowN + L.over, cs = L.src; uint32_t ct = L.took; xSemaphoreGive(mx);
    char col[8]; uint16_t c = stateColor(d); snprintf(col, sizeof col, "%s", c == GREEN ? "#4fd1a5" : c == YEL ? "#f2c14e" : "#ff5c5c");
    String j = "{\"ok\":" + String(d.ok ? "true" : "false") + ",\"state\":\"" + stateText(d) + "\",\"color\":\"" + col + "\",\"down\":" + String(d.down, 2) + ",\"up\":" + String(d.up, 2) + ",\"ping\":" + String(d.ping, 1) +
      ",\"obstr\":" + String(d.obstr, 4) + ",\"uptime\":" + String(d.uptime) + ",\"hw\":\"" + d.hw + "\",\"sw\":\"" + d.sw + "\",\"alerts\":\"" + d.alerts + "\",\"ver\":\"" FW_VER "\",\"screen\":\"" + lcd.name() + "\"" API_BOARD ",\"clients\":" + String(cn) + ",\"unknown\":" + String(U.unk) + ",\"clientsFrom\":" + String(cs) + ",\"clientsMs\":" + String(ct) + ",\"heap\":" + String(heap_caps_get_free_size(MALLOC_CAP_8BIT)) + ",\"heapMin\":" + String(heap_caps_get_minimum_free_size(MALLOC_CAP_8BIT)) + "}";
    server.send(200, "application/json; charset=utf-8", j); });
  server.on("/update", HTTP_GET, [] { server.send(200, "text/html; charset=utf-8", FPSTR(UPD)); });
  server.on("/update", HTTP_POST, [] { bool ok = !Update.hasError(); server.send(200, "text/html; charset=utf-8", ok ? "<meta charset=utf-8><body style='background:#000;color:#fff;font:16px sans-serif;padding:20px'>Готово! Екран перезапускається…" : ownFw ? "<meta charset=utf-8>Помилка оновлення" : "<meta charset=utf-8>Це файл для іншої плати. Потрібен " BIN_NAME); delay(800); if (ok) ESP.restart(); },
    [] { HTTPUpload& up = server.upload();
      if (up.status == UPLOAD_FILE_START) { render([] { drawMsg("Оновлення…", "Не вимикайте живлення", ""); }); Update.begin(UPDATE_SIZE_UNKNOWN); ownFwStart(); }
      else if (up.status == UPLOAD_FILE_WRITE) { ownFwScan(up.buf, up.currentSize); Update.write(up.buf, up.currentSize); }
      else if (up.status == UPLOAD_FILE_END) { if (ownFw) Update.end(true); else Update.abort(); } });
  server.begin();
}

// ---------- дотики ----------
static const char* calKey() { return lcd.type == SCR_ILI ? "cal" : "cal2"; }   // у кожного екрана своє калібрування
static void calibrate() {
  render([] { drawMsg("Калібрування дотику", "Торкніться екрана, щоб почати,", "а потім — стрілок у кутах по черзі"); });
  int32_t x, y; uint32_t t0 = millis();
  while (!lcd.getTouchRaw(&x, &y)) { if (millis() - t0 > 40000) return; delay(20); }   // ніхто не торкається — не зупиняємо запуск, лишаємо як було
  while (lcd.getTouchRaw(&x, &y)) delay(20);
  delay(300); prefs.remove("recal");
  uint16_t cal[8]; lcd.fillScreen(BG); lcd.calibrateTouch(cal, TFT_WHITE, TFT_BLACK, 18);
  prefs.putBytes(calKey(), cal, sizeof cal); lcd.setTouchCalibrate(cal);
}
static bool touching = false, drag = false; static int tx0, ty0, tx1, ty1, scr0; static uint32_t lastDraw = 0, touchAt = 0, downAt = 0; static bool dirty = true;
static void go(int p) { U.page = p; U.card = 0; U.sure = 0; U.scroll = 0; if (p == P_SKY) wantMap = true; if (p == P_DEVS) wantDevs = true; dirty = true; }
static void devTap(int x, int y) {   // «Клієнти»
  dirty = true; xSemaphoreTake(mx, portMAX_DELAY);
  if (U.card) {
    if (y < 60 && x < B_BACK.x + B_BACK.w + 16) U.card = 0;
    else if (y < 60 && x > B_MINE.x - 16) for (int i = 0; i < L.n; i++) if (L.d[i].key == U.card) { L.d[i].mine = !L.d[i].mine; saveDevs(); break; }
  } else if (y < LIST_Y) {   // «Усі мої»: перепитуємо, бо серед них може бути чужий
    if (U.unk && x > B_ALL.x - 12) { if (U.sure) { for (int k = 0; k < rowN; k++) for (int i = 0; i < L.n; i++) if (L.d[i].key == rowK[k] && !devOwn(L.d[i])) L.d[i].mine = true; saveDevs(); U.sure = 0; } else U.sure = millis() | 1; }
  } else { int k = (y - LIST_Y + U.scroll) / ROW; U.sure = 0; if (L.src && k < rowN) U.card = rowK[k]; }
  xSemaphoreGive(mx);
}
static void onTap(int x, int y) {
  if (y >= 206) { int p = constrain(x * PAGES / 320, 0, PAGES - 1); if (p != U.page || U.card) go(p); return; }
  if (U.page == P_DEVS) return devTap(x, y);
  if (U.page != P_SET) return;
  if (hit(B_MINUS, x, y)) U.bright = max(5, U.bright - 10);
  else if (hit(B_PLUS, x, y)) U.bright = min(100, U.bright + 10);
  else if (hit(B_GPS, x, y)) U.autoGps = !U.autoGps;
  else if (hit(B_NIGHT, x, y)) U.night = !U.night;
  else if (hit(B_INV, x, y)) U.inv = !U.inv;
  else if (hit(B_FLIP, x, y)) U.flip = !U.flip;
  else if (hit(B_LED, x, y)) U.led = !U.led;
  else if (hit(B_CAL, x, y)) { calibrate(); }
  else if (hit(B_WIFI, x, y)) { render([] { drawMsg("Інший Wi-Fi", "Екран перезапуститься і створить", "мережу Starlink-Display"); }); delay(1500); prefs.remove("netok"); WiFiManager wm; wm.resetSettings(); ESP.restart(); }
  else return;
  saveSettings(); applyDisplay(); dirty = true;
}
static void touchLoop() {
  int32_t x, y;
  if (lcd.getTouch(&x, &y)) {
    touchAt = millis(); if (!touching) { touching = true; drag = false; downAt = touchAt; scr0 = U.scroll; }
    if (touchAt - downAt < 40) { tx0 = x; ty0 = y; }   // поки палець притискається, перші покази неточні
    tx1 = x; ty1 = y; int dx = abs(tx1 - tx0), dy = ty1 - ty0;
    if (U.page == P_DEVS && !U.card && ty0 >= LIST_Y && ty0 < 206 && (drag || (abs(dy) > 11 && abs(dy) > dx))) { drag = true; int s = constrain(scr0 - dy, 0, U.scrollMax); if (s != U.scroll) { U.scroll = s; dirty = true; } }   // список їде за пальцем
  } else if (touching && millis() - touchAt > 40) {   // палець справді забрали, а не притиснули слабше
    touching = false; if (drag) return; int dx = tx1 - tx0, dy = ty1 - ty0;
    if (abs(dx) > 60 && abs(dy) < 45 && ty0 < 206) go((U.page + (dx < 0 ? 1 : PAGES - 1)) % PAGES);   // гортання вкладок
    else onTap(tx0, ty0);
  }
}

// ---------- кнопка BOOT на звороті ----------
// Коротко — заново калібрувати дотик (на платі без сенсора — наступна вкладка). Тримати 2 с і відпустити — інший тип екрана (якщо картинка розсипана на смуги).
#ifdef BOARD_24
static volatile bool bootPage = false;
#endif
static void bootTask(void*) {
  uint32_t t0 = 0;
  for (;;) {
    vTaskDelay(pdMS_TO_TICKS(20));
    if (digitalRead(0) == LOW) { if (!t0) t0 = millis() | 1; continue; }
    if (!t0) continue;
    uint32_t held = millis() - t0; t0 = 0; if (held < 100) continue;
#ifdef BOARD_24
    if (held < 2000 && lcd.tch == TCH_NONE) { bootPage = true; continue; }
#endif
    if (held >= 2000) prefs.putUChar("scr", lcd.type == SCR_ILI ? SCR_ST : SCR_ILI); else prefs.putBool("recal", true);
    delay(100); ESP.restart();
  }
}

// ---------- запуск ----------
void setup() {
  Serial.begin(115200);
  pinMode(0, INPUT_PULLUP); pinMode(4, OUTPUT); pinMode(16, OUTPUT); pinMode(17, OUTPUT); digitalWrite(4, HIGH); digitalWrite(16, HIGH); digitalWrite(17, HIGH);
  mx = xSemaphoreCreateMutex();
  prefs.begin("sd", false);
  U.bright = prefs.getInt("bright", 80); U.inv = prefs.getBool("inv", false); U.flip = prefs.getBool("flip", false); U.night = prefs.getBool("night", true); U.led = prefs.getBool("led", true); U.autoGps = prefs.getBool("agps", false);
  int found = lcd.detect(), forced = prefs.getUChar("scr", 0);   // forced — вибрали кнопкою BOOT
#ifdef BOARD_24
  // Сенсор, що вже колись відповідав, пам'ятаємо: якщо цього разу він проспав запитання, дотик однаково працюватиме
  { int was = prefs.getUChar("tch", TCH_NONE); if (lcd.tch == TCH_NONE) lcd.tch = was; else if (lcd.tch != was) prefs.putUChar("tch", lcd.tch); }
#endif
  lcd.select(forced ? forced : found ? found : SCR_ST);          // екран не назвався — беремо ST7789: з його командами картинка ціла на обох
  Serial.printf("Екран: %s (%s), відповідь %06X / %06X\n", lcd.name(), forced ? "вибрано кнопкою" : found ? "впізнано" : "не впізнано", (unsigned)(lcd.id & 0xFFFFFF), (unsigned)(lcd.stat & 0xFFFFFF));
  lcd.init(); applyDisplay(); fontsInit();
#ifdef BOARD_24
  Serial.printf("Сенсор: %s\n", lcd.touchName());
  if (lcd.tch == TCH_OWN) ledcAttachPin(21, 7);   // з таким сенсором бувають і плати, де підсвітка на GPIO21, як у 2.8" — світимо обома
  const bool hasTouch = lcd.tch != TCH_NONE, askCal = lcd.tch != TCH_CAP;   // ємнісний сенсор калібрувати не треба
#else
  const bool hasTouch = true, askCal = true;
#endif
  xTaskCreatePinnedToCore(bootTask, "boot", 3072, nullptr, 1, nullptr, 0);
  strip.setColorDepth(16);
  if (!strip.createSprite(320, stripH)) { stripH = 30; strip.createSprite(320, stripH); }
  render([] { drawSplash("Запускаюсь…"); });
  uint16_t cal[8]; bool have = hasTouch && prefs.getBytes(calKey(), cal, sizeof cal) == sizeof cal; if (have) lcd.setTouchCalibrate(cal);
  if (hasTouch && ((askCal && !have) || prefs.getBool("recal", false))) calibrate();

  render([] { drawSplash("Підключаюсь до Wi-Fi…"); });
  WiFi.mode(WIFI_STA); WiFi.setHostname("starlink-display"); WiFi.setAutoReconnect(true);
  { WiFiManager wm;
    if (prefs.getBool("netok", false) && wm.getWiFiIsSaved()) {   // ця мережа вже працювала: після вимкнення світла роутер вмикається довше за екран, тому не відкриваємо налаштування, а чекаємо на неї
      WiFi.begin(); for (uint32_t t0 = millis(); WiFi.status() != WL_CONNECTED && millis() - t0 < 10000;) delay(100);
    } else {
      wm.setTitle("Starlink Display"); wm.setConfigPortalTimeout(0); wm.setConnectTimeout(20);
      wm.setAPCallback([](WiFiManager*) { render([] { drawSetup("Starlink-Display"); }); });
      if (wm.autoConnect("Starlink-Display")) prefs.putBool("netok", true);
    } }
  configTzTime("EET-2EEST,M3.5.0/3,M10.5.0/4", "pool.ntp.org", "time.google.com");
  webSetup();
  loadDevs();
  xTaskCreatePinnedToCore(netTask, "net", 8192, nullptr, 1, nullptr, 0);
  xTaskCreatePinnedToCore(devTask, "devs", 8192, nullptr, 1, nullptr, 0);
}

void loop() {
  server.handleClient();
  touchLoop();
#ifdef BOARD_24
  if (bootPage) { bootPage = false; go((U.page + 1) % PAGES); }
#endif
  uint32_t now = millis();
  static uint32_t netAt = 0; static bool online = false; bool up = WiFi.status() == WL_CONNECTED; if (up && !online) MDNS.begin("starlink-display"); online = up;
  if (up) netAt = now;
  else if (now - netAt > 30000) { netAt = now; WiFi.disconnect(); WiFi.begin(); }   // мережі немає — пробуємо знову кожні 30 с
  if (dirty || now - lastDraw > 1000) {
    U.wifiOk = WiFi.status() == WL_CONNECTED; U.rssi = WiFi.RSSI();
    snprintf(U.ip, sizeof U.ip, "%s", U.wifiOk ? WiFi.localIP().toString().c_str() : ""); snprintf(U.ssid, sizeof U.ssid, "%s", WiFi.SSID().c_str());
    struct tm t = {}; if (getLocalTime(&t, 0)) strftime(U.clock, sizeof U.clock, "%H:%M", &t); else U.clock[0] = 0;
    static int lastMin = -1; if (t.tm_min != lastMin) { lastMin = t.tm_min; applyDisplay(); }   // нічна яскравість
    if (U.sure && (int32_t)(now - U.sure) > 4000) U.sure = 0;
    xSemaphoreTake(mx, portMAX_DELAY); static DishData d; static History h; d = D; h = H; devRows(L, U, now); bool hold = U.page == P_DEVS || (U.page == P_SKY && M.ok);   // ці сторінки малюємо просто з спільних даних: копія зайняла б забагато пам'яті
    if (!hold) xSemaphoreGive(mx);
    render([&] { drawAll(d, h, M, L, U, now); });
    if (hold) xSemaphoreGive(mx);
    led(stateColor(d));
    dirty = false; lastDraw = now;
  }
  delay(10);
}
