// Малювання екранів Starlink Display (спільне для плати й для попереднього перегляду на ПК)
#pragma once
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <math.h>
#include "fonts.h"

// ---------- дані ----------
struct DishData {
  bool ok = false;          // тарілка відповідає
  int state = 0;            // 1 підключено, 2 немає зв'язку, 3 завантажується
  int cause = 0;            // причина обриву (DishOutage.Cause), 0 — невідома
  float az = 0;             // куди дивиться тарілка, градуси від півночі
  float down = 0, up = 0, ping = 0, drop = 0, obstr = 0, snr = 0;
  bool obsNow = false, stowed = false, heating = false, gpsKnown = false, gpsValid = false, gpsOff = false, swReady = false;   // gpsOff: тарілка не користується GPS
  int gpsSats = 0;
  uint32_t uptime = 0;
  char hw[24] = "", sw[48] = "", alerts[96] = "", err[48] = "";
};
#define HN 150                // історія: 150 точок по 2 с = 5 хв
struct History { float down[HN] = {}, up[HN] = {}, ping[HN] = {}; int n = 0; void add(float d, float u, float p) { memmove(down, down + 1, (HN - 1) * 4); memmove(up, up + 1, (HN - 1) * 4); memmove(ping, ping + 1, (HN - 1) * 4); down[HN - 1] = d; up[HN - 1] = u; ping[HN - 1] = p; if (n < HN) n++; } };
struct SkyMap { int rows = 0, cols = 0, frame = 0; float minEl = 25; bool ok = false; uint8_t v[128 * 128]; int clear = 0, bad = 0, none = 0; };   // v: 255 = не бачила, 0..254 = якість; frame: 2 = карта відносно самої тарілки, інакше північ угорі
struct UiState {
  int page = 0;              // 0 огляд, 1 небо, 2 графік, 3 тарілка, 4 налаштування
  int bright = 80; bool inv = false, flip = false, night = true, led = true;
  bool autoGps = false, gpsBad = false;   // «Авто-GPS» увімкнено; gpsBad — тарілка не виконує команду
  bool wifiOk = false; int rssi = 0; char ip[20] = "", ssid[33] = "", clock[8] = "", dishIp[20] = "192.168.100.1";
  const char* toast = nullptr; uint32_t toastUntil = 0;
};

// ---------- кольори ----------
static inline uint16_t C(uint32_t rgb) { return ((rgb >> 8) & 0xF800) | ((rgb >> 5) & 0x07E0) | ((rgb >> 3) & 0x001F); }
static const uint16_t BG = 0x0000;
#define SURF C(0x121418)
#define RAISE C(0x1B1E23)
#define LINEC C(0x262A31)
#define TEXT C(0xF2F4F5)
#define MUTED C(0x8A9099)
#define ACC C(0x5B9BFF)
#define GREEN C(0x4FD1A5)
#define YEL C(0xF2C14E)
#define RED C(0xFF5C5C)
#define ORANGE C(0xFFA94D)
static inline uint16_t mix565(uint16_t a, uint16_t b, float t) {
  int ar = (a >> 11) & 31, ag = (a >> 5) & 63, ab = a & 31, br = (b >> 11) & 31, bg = (b >> 5) & 63, bb = b & 31;
  return ((int)(ar + (br - ar) * t) << 11) | ((int)(ag + (bg - ag) * t) << 5) | (int)(ab + (bb - ab) * t);
}

// ---------- обгортки малювання зі зсувом по Y (екран малюється двома смугами) ----------
static lgfx::LovyanGFX* G = nullptr; static int OY = 0;
static lgfx::VLWfont vf12, vf16, vf22, vf44; static lgfx::PointerWrapper pw12, pw16, pw22, pw44;
static void fontsInit() { pw12.set(F12); vf12.loadFont(&pw12); pw16.set(F16); vf16.loadFont(&pw16); pw22.set(F22); vf22.loadFont(&pw22); pw44.set(F44); vf44.loadFont(&pw44); }
static void FR(int x, int y, int w, int h, uint16_t c) { G->fillRect(x, y - OY, w, h, c); }
static void RR(int x, int y, int w, int h, int r, uint16_t c) { G->fillSmoothRoundRect(x, y - OY, w, h, r, c); }
static void CI(int x, int y, int r, uint16_t c) { G->fillSmoothCircle(x, y - OY, r, c); }
static void LN(float x0, float y0, float x1, float y1, float w, uint16_t c) { G->drawWideLine(x0, y0 - OY, x1, y1 - OY, w, c); }
static void PX(int x, int y, uint16_t c) { G->drawPixel(x, y - OY, c); }
static int Txt(int x, int y, const char* s, const lgfx::VLWfont& f, uint16_t col, int datum = 0) {   // datum: 0 лівий, 1 центр, 2 правий; y — базова лінія
  G->setFont(&f); G->setTextColor(col); G->setTextDatum(datum == 0 ? lgfx::baseline_left : datum == 1 ? lgfx::baseline_center : lgfx::baseline_right);
  return G->drawString(s, x, y - OY);
}
static int TxtW(const char* s, const lgfx::VLWfont& f) { G->setFont(&f); return G->textWidth(s); }
static void arrow(int x, int y, int s, bool down, uint16_t c) {   // стрілка ↓/↑ (у шрифті її немає)
  float d = down ? 1 : -1; LN(x, y - d * s, x, y + d * s * .8f, 2.4f, c);
  LN(x - s * .7f, y + d * s * .15f, x, y + d * s * .9f, 2.4f, c); LN(x + s * .7f, y + d * s * .15f, x, y + d * s * .9f, 2.4f, c);
}
static void fmtSpeed(char* b, size_t n, float v) { if (v >= 100) snprintf(b, n, "%.0f", v); else snprintf(b, n, "%.1f", v); }
static void fmtDur(char* b, size_t n, uint32_t s) { uint32_t d = s / 86400, h = s % 86400 / 3600, m = s % 3600 / 60; if (d) snprintf(b, n, "%u д %u год", (unsigned)d, (unsigned)h); else if (h) snprintf(b, n, "%u год %u хв", (unsigned)h, (unsigned)m); else snprintf(b, n, "%u хв", (unsigned)m); }

// ---------- шапка і вкладки ----------
static const char* causeText(int c) {
  switch (c) { case 2: return "Тарілка складена"; case 3: return "Перегрів тарілки"; case 5: return "Немає супутників"; case 6: return "Перешкода!"; case 7: return "Немає сигналу"; case 8: return "Немає інтернету";
    case 9: return "Тарілка повертається"; case 10: return "Перевірка кабелю"; case 11: return "Режим сну"; case 14: return "Передавач вимкнено"; default: return "Шукає супутники"; }
}
static const char* stateText(const DishData& d) { if (!d.ok) return "Немає тарілки"; if (d.stowed) return "Тарілка складена"; return d.state == 1 ? (d.obsNow ? "Перешкода!" : "Підключено") : d.state == 2 ? causeText(d.cause) : d.state == 3 ? "Завантажується" : "Невідомо"; }
static uint16_t stateColor(const DishData& d) { if (!d.ok) return RED; if (d.state == 1 && !d.obsNow && !d.stowed) return GREEN; return YEL; }
static void drawHeader(const DishData& d, const UiState& u) {
  FR(0, 0, 320, 30, BG);
  uint16_t sc = stateColor(d); CI(14, 15, 5, sc); CI(14, 15, 9, mix565(BG, sc, .18f)); CI(14, 15, 5, sc);
  Txt(28, 20, u.wifiOk ? stateText(d) : "Немає Wi-Fi", vf16, TEXT);
  int x = 312;
  if (u.clock[0]) { Txt(x, 20, u.clock, vf16, MUTED, 2); x -= TxtW(u.clock, vf16) + 10; }
  // Wi-Fi: 3 дуги-стовпчики
  int bars = !u.wifiOk ? 0 : u.rssi > -60 ? 3 : u.rssi > -72 ? 2 : 1;
  for (int i = 0; i < 3; i++) RR(x - 16 + i * 6, 20 - 4 - i * 3, 4, 4 + i * 3, 1, i < bars ? TEXT : LINEC);
}
static const char* TABS[5] = { "Огляд", "Небо", "Графік", "Тарілка", "Ще" };
static void tabIcon(int i, int cx, int cy, uint16_t c) {
  switch (i) {
    case 0: for (int k = 0; k < 4; k++) RR(cx - 7 + (k % 2) * 8, cy - 7 + (k / 2) * 8, 6, 6, 2, c); break;          // плитки
    case 1: G->drawCircle(cx, cy - OY, 7, c); G->drawCircle(cx, cy - OY, 3, c); CI(cx + 3, cy - 3, 2, c); break;  // небо
    case 2: LN(cx - 9, cy + 5, cx - 3, cy - 2, 2, c); LN(cx - 3, cy - 2, cx + 2, cy + 2, 2, c); LN(cx + 2, cy + 2, cx + 9, cy - 7, 2, c); break;
    case 3: RR(cx - 7, cy - 7, 14, 9, 2, c); LN(cx, cy + 2, cx, cy + 6, 2, c); LN(cx - 4, cy + 7, cx + 4, cy + 7, 2, c); break;   // тарілка
    case 4: CI(cx - 7, cy, 2, c); CI(cx, cy, 2, c); CI(cx + 7, cy, 2, c); break;
  }
}
static void drawTabs(const UiState& u) {
  FR(0, 206, 320, 34, BG); FR(0, 206, 320, 1, LINEC);
  for (int i = 0; i < 5; i++) {
    int cx = 32 + i * 64; bool a = u.page == i; uint16_t c = a ? TEXT : MUTED;
    if (a) RR(cx - 26, 209, 52, 29, 9, RAISE);
    tabIcon(i, cx, 216, c); Txt(cx, 237, TABS[i], vf12, c, 1);
  }
}

// ---------- сторінка «Огляд» ----------
static void sparkline(int x, int y, int w, int h, const float* v, int n, uint16_t col, float vmax) {
  if (n < 2) return; int first = HN - n;
  float step = (float)w / (HN - 1);
  // заливка під лінією
  for (int i = first; i < HN; i++) {
    float xx = x + i * step, yy = y + h - fminf(1, v[i] / vmax) * h;
    for (int yy2 = (int)yy; yy2 < y + h; yy2++) { float t = (float)(yy2 - yy) / h; PX((int)xx, yy2, mix565(col, BG, .55f + .45f * t)); if (step > 1.5f) PX((int)xx + 1, yy2, mix565(col, BG, .55f + .45f * t)); }
  }
  for (int i = first + 1; i < HN; i++) LN(x + (i - 1) * step, y + h - fminf(1, v[i - 1] / vmax) * h, x + i * step, y + h - fminf(1, v[i] / vmax) * h, 2, col);
}
static void card(int x, int y, int w, int h, const char* label, const char* value, const char* unit, uint16_t vc) {
  RR(x, y, w, h, 10, SURF);
  Txt(x + 10, y + 17, label, vf12, MUTED);
  int vw = Txt(x + 10, y + h - 9, value, vf22, vc);
  Txt(x + 14 + vw, y + h - 9, unit, vf12, MUTED);
}
static void gpsPill(const DishData& d, const UiState& u) {   // видно, що «Авто-GPS» увімкнено
  uint16_t c = d.gpsOff ? GREEN : YEL; const char* t = d.gpsOff || !d.gpsKnown ? "Авто-GPS увімкнено" : u.gpsBad ? "Авто-GPS: не вийшло" : "Авто-GPS: вимикаю…";
  RR(8, 128, TxtW(t, vf12) + 30, 18, 9, mix565(BG, c, .16f)); CI(19, 137, 3, c); Txt(28, 141, t, vf12, c);
}
static void pageOverview(const DishData& d, const History& h, const UiState& u) {
  char b[24];
  // швидкість завантаження — головна цифра
  arrow(20, 64, 9, true, ACC);
  fmtSpeed(b, sizeof b, d.down); int w = Txt(34, 84, d.ok ? b : "—", vf44, TEXT);
  Txt(40 + w, 84, "Мбіт/с", vf12, MUTED);
  arrow(20, 112, 7, false, GREEN);
  fmtSpeed(b, sizeof b, d.up); w = Txt(34, 120, d.ok ? b : "—", vf22, TEXT); Txt(39 + w, 120, "Мбіт/с віддача", vf12, MUTED);
  // картки праворуч
  snprintf(b, sizeof b, "%.0f", d.ping); card(206, 38, 106, 50, "Пінг", d.ok ? b : "—", "мс", d.ping > 80 ? YEL : TEXT);
  snprintf(b, sizeof b, d.obstr * 100 < 10 ? "%.1f" : "%.0f", d.obstr * 100); card(206, 94, 106, 50, "Перешкоди", d.ok ? b : "—", "%", d.obstr > .02f ? YEL : TEXT);
  // графік швидкості за 5 хв
  float vmax = 5; for (int i = HN - h.n; i < HN; i++) vmax = fmaxf(vmax, h.down[i] * 1.15f);
  RR(8, 150, 304, 52, 10, SURF);
  Txt(16, 165, "Завантаження за 5 хв", vf12, MUTED); snprintf(b, sizeof b, "до %.0f", vmax); Txt(304, 165, b, vf12, MUTED, 2);
  sparkline(14, 170, 292, 28, h.down, h.n, ACC, vmax);
  if (!d.ok && d.err[0]) { RR(8, 128, 192, 18, 6, mix565(BG, RED, .2f)); Txt(104, 141, d.err, vf12, RED, 1); }
  else if (u.autoGps) gpsPill(d, u);
}

// ---------- сторінка «Небо»: карта перешкод згори ----------
static void pageSky(const DishData& d, const SkyMap& m) {
  const int cx = 104, cy = 122, R = 76;
  // фон кола
  CI(cx, cy, R + 3, LINEC); CI(cx, cy, R + 1, C(0x0A0F1A));
  // Карта буває північчю вгору або відносно самої тарілки (frame 2: низ карти — куди дивиться тарілка, правий край — на 90° далі за годинниковою).
  // Другу повертаємо на азимут тарілки — так само робить власна сторінка тарілки.
  bool ut = m.frame == 2; float ca = cosf(d.az * .01745329f), sa = sinf(d.az * .01745329f);
  if (m.ok) {
    for (int y = cy - R; y <= cy + R; y++) {
      if (y - OY < 0 || y - OY >= G->height()) continue;
      for (int x = cx - R; x <= cx + R; x++) {
        float dx = (float)(x - cx) / R, dy = (float)(y - cy) / R, rr = dx * dx + dy * dy; if (rr > 1) continue;
        float gx = ut ? dx * ca + dy * sa : dx, gy = ut ? dx * sa - dy * ca : dy;
        int mx = (int)((gx * .5f + .5f) * (m.cols - 1) + .5f), my = (int)((gy * .5f + .5f) * (m.rows - 1) + .5f);
        uint8_t v = m.v[my * m.cols + mx];
        uint16_t c = v == 255 ? C(0x0E1320) : v < 128 ? mix565(C(0x5A1418), RED, v / 128.f * 0 + .85f) : mix565(C(0x13305E), ACC, (v - 128) / 126.f * .6f + .2f);
        PX(x, y, c);
      }
    }
  } else Txt(cx, cy + 4, "Карта завантажується…", vf12, MUTED, 1);
  // кільця висот, хрест, сторони світу
  G->drawCircle(cx, cy - OY, R * 2 / 3, mix565(BG, TEXT, .18f)); G->drawCircle(cx, cy - OY, R / 3, mix565(BG, TEXT, .18f));
  G->drawFastHLine(cx - R, cy - OY, 2 * R, mix565(BG, TEXT, .14f)); G->drawFastVLine(cx, cy - R - OY, 2 * R, mix565(BG, TEXT, .14f));
  Txt(cx, cy - R - 5, "Пн", vf12, TEXT, 1);
  Txt(cx + R + 6, cy + 4, "Сх", vf12, MUTED); Txt(cx - R - 6, cy + 4, "Зх", vf12, MUTED, 2);
  // тарілка в центрі
  RR(cx - 7, cy - 5, 14, 10, 2, TEXT);
  // легенда
  int tot = m.clear + m.bad + m.none; if (tot < 1) tot = 1;
  int lx = 206; char b[16];
  const char* lab[3] = { "Чисте небо", "Перешкоди", "Не бачила" }; int val[3] = { m.clear, m.bad, m.none }; uint16_t col[3] = { ACC, RED, LINEC };
  for (int i = 0; i < 3; i++) {
    int y = 52 + i * 44; Txt(lx, y, lab[i], vf12, MUTED);
    snprintf(b, sizeof b, "%d%%", (int)roundf(100.f * val[i] / tot)); Txt(312, y, m.ok ? b : "—", vf16, TEXT, 2);
    RR(lx, y + 8, 106, 5, 2, RAISE); if (m.ok) RR(lx, y + 8, (int)fmaxf(4, 106.f * val[i] / tot), 5, 2, col[i]);
  }
  Txt(lx, 190, d.obsNow ? "Зараз щось закриває" : "Зараз чисто", vf12, d.obsNow ? RED : GREEN);
}

// ---------- сторінка «Графік» ----------
static void graph(int x, int y, int w, int h, const float* a, const float* b2, int n, uint16_t ca, uint16_t cb, float vmax, const char* title, const char* now) {
  RR(x, y, w, h, 10, SURF);
  Txt(x + 10, y + 17, title, vf12, MUTED); Txt(x + w - 10, y + 17, now, vf12, TEXT, 2);
  int gx = x + 10, gy = y + 24, gw = w - 20, gh = h - 32;
  for (int k = 1; k < 3; k++) G->drawFastHLine(gx, gy + gh * k / 3 - OY, gw, LINEC);
  if (n < 2) return; float step = (float)gw / (HN - 1);
  for (int i = HN - n + 1; i < HN; i++) {
    LN(gx + (i - 1) * step, gy + gh - fminf(1, a[i - 1] / vmax) * gh, gx + i * step, gy + gh - fminf(1, a[i] / vmax) * gh, 2, ca);
    if (b2) LN(gx + (i - 1) * step, gy + gh - fminf(1, b2[i - 1] / vmax) * gh, gx + i * step, gy + gh - fminf(1, b2[i] / vmax) * gh, 1.6f, cb);
  }
}
static void pageGraph(const DishData& d, const History& h) {
  float vm = 5, pm = 60; for (int i = HN - h.n; i < HN; i++) { vm = fmaxf(vm, fmaxf(h.down[i], h.up[i]) * 1.15f); pm = fmaxf(pm, h.ping[i] * 1.15f); }
  char b[48], s1[12], s2[12]; fmtSpeed(s1, 12, d.down); fmtSpeed(s2, 12, d.up);
  snprintf(b, sizeof b, "%s / %s Мбіт/с", s1, s2);
  graph(8, 36, 304, 94, h.down, h.up, h.n, ACC, GREEN, vm, "Швидкість, 5 хв", b);
  snprintf(b, sizeof b, "%.0f мс", d.ping);
  graph(8, 136, 304, 66, h.ping, nullptr, h.n, ORANGE, 0, pm, "Пінг", b);
}

// ---------- сторінка «Тарілка» ----------
static void kv(int y, const char* k, const char* v, uint16_t vc = TEXT) { Txt(14, y, k, vf12, MUTED); Txt(118, y, v, vf12, vc); }
static void pageDish(const DishData& d, const UiState& u) {
  RR(8, 36, 304, 166, 10, SURF);
  char b[64]; int y = 54;
  kv(y, "Стан", stateText(d), stateColor(d)); y += 18;
  fmtDur(b, sizeof b, d.uptime); kv(y, "Час роботи", d.ok ? b : "—"); y += 18;
  kv(y, "Модель", d.hw[0] ? d.hw : "—"); y += 18;
  kv(y, "Прошивка", d.sw[0] ? d.sw : "—"); y += 18;
  if (d.gpsOff) snprintf(b, sizeof b, u.autoGps ? "вимкнено · Авто-GPS" : "вимкнено"); else if (d.gpsValid) snprintf(b, sizeof b, "є фіксація, %d супутників", d.gpsSats); else snprintf(b, sizeof b, "немає фіксації");
  kv(y, "GPS", d.ok ? b : "—", d.gpsOff && u.autoGps ? GREEN : d.gpsValid ? TEXT : YEL); y += 18;
  kv(y, "Підігрів (сніг)", d.heating ? "працює" : "вимкнений"); y += 18;
  kv(y, "Попередження", d.alerts[0] ? d.alerts : "немає", d.alerts[0] ? YEL : GREEN); y += 18;
  snprintf(b, sizeof b, "%s · %d дБм", u.ssid, u.rssi); kv(y, "Wi-Fi екрана", u.wifiOk ? b : "немає", u.wifiOk ? TEXT : RED); y += 18;
  snprintf(b, sizeof b, "http://%s", u.ip); kv(y, "У браузері", u.ip[0] ? b : "—", ACC);
}

// ---------- сторінка «Ще» (налаштування) ----------
struct Btn { int x, y, w, h; };
static const Btn B_GPS = { 252, 34, 60, 26 }, B_MINUS = { 196, 64, 40, 26 }, B_PLUS = { 272, 64, 40, 26 }, B_NIGHT = { 252, 94, 60, 26 }, B_INV = { 252, 124, 60, 26 }, B_FLIP = { 252, 154, 60, 26 }, B_CAL = { 8, 184, 96, 20 }, B_WIFI = { 112, 184, 96, 20 }, B_LED = { 216, 184, 96, 20 };
static bool hit(const Btn& b, int x, int y) { return x >= b.x - 4 && x < b.x + b.w + 4 && y >= b.y - 2 && y < b.y + b.h + 2; }
static void pill(const Btn& b, const char* t, bool on, bool primary = false) {
  RR(b.x, b.y, b.w, b.h, b.h / 2, primary ? RAISE : on ? ACC : RAISE);
  Txt(b.x + b.w / 2, b.y + b.h / 2 + 5, t, b.h < 24 ? vf12 : vf16, on && !primary ? 0x0000 : TEXT, 1);
}
static void pageSettings(const UiState& u) {
  char b[40];
  int w = Txt(12, 52, "Авто-GPS", vf16, TEXT); Txt(20 + w, 52, "сам вимикає GPS", vf12, MUTED); pill(B_GPS, u.autoGps ? "так" : "ні", u.autoGps);
  Txt(12, 82, "Яскравість", vf16, TEXT);
  pill(B_MINUS, "–", false, true); snprintf(b, sizeof b, "%d%%", u.bright); Txt(254, 82, b, vf16, TEXT, 1); pill(B_PLUS, "+", false, true);
  Txt(12, 112, "Тьмяніше вночі (22–7)", vf16, TEXT); pill(B_NIGHT, u.night ? "так" : "ні", u.night);
  w = Txt(12, 142, "Інверсія кольорів", vf16, TEXT); Txt(20 + w, 142, "якщо негатив", vf12, MUTED); pill(B_INV, u.inv ? "так" : "ні", u.inv);
  Txt(12, 172, "Перевернути екран", vf16, TEXT); pill(B_FLIP, u.flip ? "так" : "ні", u.flip);
  pill(B_CAL, "Калібрувати", false, true); pill(B_WIFI, "Інший Wi-Fi", false, true); pill(B_LED, u.led ? "Лампочка: так" : "Лампочка: ні", false, true);
}

// ---------- екран налаштування Wi-Fi (перший запуск) ----------
static void drawSetup(const char* ap) {
  FR(0, 0, 320, 240, BG);
  Txt(16, 34, "Підключимо до Wi-Fi", vf22, TEXT);
  Txt(16, 62, "1. На телефоні підключіться до мережі", vf12, MUTED);
  Txt(26, 82, ap, vf16, ACC);
  Txt(16, 104, "2. Відкриється сторінка (або зайдіть", vf12, MUTED);
  Txt(26, 122, "на 192.168.4.1) — оберіть Wi-Fi", vf12, MUTED);
  Txt(26, 140, "Starlink і введіть пароль", vf12, MUTED);
  Txt(16, 168, "3. Далі екран усе зробить сам", vf12, MUTED);
}

// ---------- заставка ----------
static void drawSplash(const char* line) {
  FR(0, 0, 320, 240, BG);
  CI(160, 92, 34, mix565(BG, ACC, .18f)); RR(140, 78, 40, 26, 5, TEXT); LN(160, 104, 160, 116, 3, TEXT); LN(150, 118, 170, 118, 3, TEXT);
  Txt(160, 158, "Starlink Display", vf22, TEXT, 1);
  Txt(160, 180, line, vf12, MUTED, 1);
  Txt(160, 228, "yompix · t.me/yompixgames", vf12, mix565(BG, MUTED, .7f), 1);
}
static void drawMsg(const char* title, const char* l1, const char* l2) {
  FR(0, 0, 320, 240, BG); Txt(160, 100, title, vf22, TEXT, 1); Txt(160, 128, l1, vf12, MUTED, 1); Txt(160, 146, l2, vf12, MUTED, 1);
}

// ---------- увесь екран ----------
static void drawAll(const DishData& d, const History& h, const SkyMap& m, const UiState& u) {
  FR(0, 0, 320, 240, BG);
  drawHeader(d, u);
  switch (u.page) { case 0: pageOverview(d, h, u); break; case 1: pageSky(d, m); break; case 2: pageGraph(d, h); break; case 3: pageDish(d, u); break; default: pageSettings(u); }
  drawTabs(u);
}
