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
// Клієнти — хто підключений до Wi-Fi
#define MAXDEV 64
#define NAMELEN 48
#define DHN 40                // історія швидкості пристрою: 40 точок по 15 с = 10 хв
enum { SRC_ROUTER = 1, SRC_DISH, SRC_SCAN };   // звідки список: роутер Starlink, тарілка чи знайшли самі
struct Dev {
  uint64_t key = 0, rx = 0, tx = 0, day = 0, mon = 0, hb[2] = {};   // rx/tx — лічильники роутера; day/mon — трафік за день і місяць; hb — байти для наступної точки графіка
  uint32_t ip = 0, seen = 0, at = 0, askAt = 0; float down = -1, up = -1;   // Мбіт/с; -1 — ще невідомо
  char mac[18] = "", name[NAMELEN] = ""; int8_t rssi = 0; uint8_t iface = 0, asks = 0, hn = 0, h[2][DHN] = {};   // iface: 1 кабель, 2 — 2.4 ГГц, 3 і 4 — 5 ГГц
  bool mine = false, blocked = false, self = false, gate = false;            // mine — позначили «моє»; self — сам цей екран; gate — роутер
};
struct DevList { Dev d[MAXDEV]; int n = 0, over = 0; uint8_t src = 0; uint32_t at = 0, took = 0; };   // at — коли востаннє отримали список; over — скільки не влізло
static bool devOn(const DevList& l, const Dev& d, uint32_t now) { return d.seen && (l.src == SRC_SCAN ? (int32_t)(now - d.seen) < 300000 : (int32_t)(d.seen - l.at) >= 0); }   // зараз у мережі
static bool devOwn(const Dev& d) { return d.mine || d.self || d.gate; }
static uint8_t spEnc(float v) { if (v < .01f) return 0; int c = 1 + (int)(50.8f * log10f(v / .01f) + .5f); return c > 255 ? 255 : c; }   // швидкість одним байтом: 0.01…1000 Мбіт/с
static float spDec(uint8_t c) { return c ? .01f * powf(10, (c - 1) / 50.8f) : 0; }
enum { P_HOME, P_DEVS, P_SKY, P_GRAPH, P_DISH, P_SET, PAGES };
struct UiState {
  int page = P_HOME;
  int scroll = 0, scrollMax = 0, unk = 0; uint64_t card = 0; uint32_t sure = 0;   // клієнти: гортання, скільки невідомих, чия картка відкрита, коли перепитали «точно всі?»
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
static void arrow(int x, int y, int s, bool down, uint16_t c, float w = 2.4f) {   // стрілка ↓/↑ (у шрифті її немає)
  float d = down ? 1 : -1; LN(x, y - d * s, x, y + d * s * .8f, w, c);
  LN(x - s * .7f, y + d * s * .15f, x, y + d * s * .9f, w, c); LN(x + s * .7f, y + d * s * .15f, x, y + d * s * .9f, w, c);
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
static const char* TABS[PAGES] = { "Огляд", "Клієнти", "Небо", "Графік", "Тарілка", "Ще" };
static int tabX(int i) { return (2 * i + 1) * 320 / (2 * PAGES); }
static void tabIcon(int i, int cx, int cy, uint16_t c, uint16_t bg) {
  switch (i) {
    case P_HOME: for (int k = 0; k < 4; k++) RR(cx - 7 + (k % 2) * 8, cy - 7 + (k / 2) * 8, 6, 6, 2, c); break;          // плитки
    case P_DEVS: RR(cx - 11, cy - 7, 15, 11, 2, c); FR(cx - 9, cy - 5, 11, 7, bg); FR(cx - 7, cy + 6, 7, 2, c); RR(cx + 5, cy - 4, 7, 12, 2, c); FR(cx + 7, cy - 2, 3, 7, bg); break;   // монітор і телефон
    case P_SKY: G->drawCircle(cx, cy - OY, 7, c); G->drawCircle(cx, cy - OY, 3, c); CI(cx + 3, cy - 3, 2, c); break;  // небо
    case P_GRAPH: LN(cx - 9, cy + 5, cx - 3, cy - 2, 2, c); LN(cx - 3, cy - 2, cx + 2, cy + 2, 2, c); LN(cx + 2, cy + 2, cx + 9, cy - 7, 2, c); break;
    case P_DISH: RR(cx - 7, cy - 7, 14, 9, 2, c); LN(cx, cy + 2, cx, cy + 6, 2, c); LN(cx - 4, cy + 7, cx + 4, cy + 7, 2, c); break;   // тарілка
    case P_SET: CI(cx - 7, cy, 2, c); CI(cx, cy, 2, c); CI(cx + 7, cy, 2, c); break;
  }
}
static void drawTabs(const UiState& u) {
  FR(0, 206, 320, 34, BG); FR(0, 206, 320, 1, LINEC);
  for (int i = 0; i < PAGES; i++) {
    int cx = tabX(i); bool a = u.page == i; uint16_t c = a ? TEXT : MUTED;
    if (a) RR(cx - 25, 209, 51, 29, 9, RAISE);
    tabIcon(i, cx, 216, c, a ? RAISE : BG); Txt(cx, 237, TABS[i], vf12, c, 1);
    if (i == P_DEVS && u.unk) CI(cx + 18, 213, 3, RED);   // у мережі є хтось невідомий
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

// ---------- сторінка «Клієнти»: як «Пристрої» у програмі на ПК ----------
#define LIST_Y 55
#define LIST_B 205
#define ROW 31
static const Btn B_ALL = { 216, 32, 96, 20 }, B_BACK = { 8, 33, 84, 22 }, B_MINE = { 148, 33, 164, 22 };
static uint8_t rowI[MAXDEV]; static uint64_t rowK[MAXDEV]; static int rowN = 0;   // що зараз у списку: номер пристрою і хто це (для дотику)
static void devRows(const DevList& l, UiState& u, uint32_t now) {   // спершу невідомі, далі за IP — як на ПК
  rowN = u.unk = 0;
  for (int i = 0; i < l.n; i++) {
    const Dev& d = l.d[i]; if (!devOn(l, d, now)) continue; bool own = devOwn(d); if (!own) u.unk++; int k = rowN++;
    for (; k > 0; k--) { const Dev& p = l.d[rowI[k - 1]]; bool po = devOwn(p); if (po == own ? p.ip <= d.ip : !po) break; rowI[k] = rowI[k - 1]; } rowI[k] = i;
  }
  for (int k = 0; k < rowN; k++) rowK[k] = l.d[rowI[k]].key;
  int m = rowN * ROW + 17 - (LIST_B - LIST_Y); u.scrollMax = m > 0 ? m : 0; if (u.scroll > u.scrollMax) u.scroll = u.scrollMax;
}
static bool nameHas(const char* s, const char* w) { size_t n = strlen(w); for (; *s; s++) if (!strncasecmp(s, w, n)) return true; return false; }
enum { K_OTHER, K_PHONE, K_LAPTOP, K_PC, K_TV, K_ROUTER, K_SCREEN };
static int devKind(const Dev& d, const char*& t) {   // що це за пристрій — здогадуємось з імені, як на ПК
  static const struct { const char* w; int k; const char* t; } T[] = { {"iphone",K_PHONE,"iPhone"},{"ipad",K_PHONE,"iPad"},{"macbook",K_LAPTOP,"MacBook"},{"imac",K_PC,"Mac"},{"galaxy",K_PHONE,"Android-телефон"},{"redmi",K_PHONE,"Android-телефон"},{"poco",K_PHONE,"Android-телефон"},
    {"android",K_PHONE,"Android-телефон"},{"xiaomi",K_PHONE,"Android-телефон"},{"samsung",K_PHONE,"Android-телефон"},{"huawei",K_PHONE,"Android-телефон"},{"honor",K_PHONE,"Android-телефон"},{"oppo",K_PHONE,"Android-телефон"},{"realme",K_PHONE,"Android-телефон"},{"oneplus",K_PHONE,"Android-телефон"},
    {"pixel",K_PHONE,"Android-телефон"},{"елефон",K_PHONE,"Телефон"},{"ланшет",K_PHONE,"Планшет"},{"laptop",K_LAPTOP,"Ноутбук"},{"оутбук",K_LAPTOP,"Ноутбук"},{"desktop",K_PC,"Комп'ютер"},{"win-",K_PC,"Комп'ютер"},{"tv",K_TV,"Телевізор"},{"router",K_ROUTER,"Роутер"},{"оутер",K_ROUTER,"Роутер"},{"елев",K_TV,"Телевізор"},{"омп'ют",K_PC,"Комп'ютер"},{"омпьют",K_PC,"Комп'ютер"},{"esp",K_OTHER,"Плата ESP"},{"-pc",K_PC,"Комп'ютер"},{"pc-",K_PC,"Комп'ютер"} };
  if (d.self) { t = "Цей екран"; return K_SCREEN; } if (d.gate) { t = "Роутер"; return K_ROUTER; }
  for (auto& x : T) if (nameHas(d.name, x.w)) { t = x.t; return x.k; }
  char c = d.mac[0] ? d.mac[1] : '0'; bool rnd = c == '2' || c == '6' || c == 'A' || c == 'E'; t = rnd ? "Телефон, планшет або ноутбук" : "Невідомо"; return rnd ? K_PHONE : K_OTHER;   // випадкова MAC-адреса — так ховаються телефони й нові ноутбуки
}
static const char* devName(const Dev& d) { return d.self ? "Цей екран" : d.name[0] ? d.name : d.gate ? "Роутер" : "Без імені"; }
static void devIcon(int k, int x, int y, uint16_t c, uint16_t bg) {
  switch (k) {
    case K_PHONE: RR(x - 4, y - 7, 9, 15, 2, c); FR(x - 2, y - 5, 5, 9, bg); break;
    case K_LAPTOP: RR(x - 6, y - 5, 13, 9, 1, c); FR(x - 4, y - 3, 9, 5, bg); FR(x - 8, y + 5, 17, 2, c); break;
    case K_PC: case K_SCREEN: RR(x - 7, y - 6, 15, 10, 1, c); FR(x - 5, y - 4, 11, 6, bg); FR(x - 3, y + 6, 7, 2, c); if (k == K_SCREEN) FR(x - 3, y - 2, 7, 2, ACC); break;
    case K_TV: RR(x - 8, y - 6, 17, 11, 1, c); FR(x - 6, y - 4, 13, 7, bg); FR(x - 5, y + 6, 11, 1, c); break;
    case K_ROUTER: RR(x - 8, y + 1, 17, 6, 2, c); FR(x - 5, y + 3, 2, 2, bg); FR(x - 1, y + 3, 2, 2, bg); FR(x - 5, y - 6, 1, 7, c); FR(x + 5, y - 6, 1, 7, c); break;
    default: CI(x, y, 7, c); CI(x, y, 5, bg); FR(x, y - 3, 1, 4, c); FR(x, y + 3, 1, 1, c);
  }
}
static int TxtCut(int x, int y, const char* s, const lgfx::VLWfont& f, uint16_t col, int w) {   // задовге ім'я закінчуємо трьома крапками
  if (TxtW(s, f) <= w) return Txt(x, y, s, f, col); char b[NAMELEN + 4]; snprintf(b, NAMELEN, "%s", s); int n = strlen(b);
  do { while (n > 0 && ((uint8_t)b[n - 1] & 0xC0) == 0x80) n--; if (n > 0) n--; strcpy(b + n, "…"); } while (n > 0 && TxtW(b, f) > w);
  return Txt(x, y, b, f, col);
}
static void fmtDev(char* b, size_t n, float v) { if (v < 0) snprintf(b, n, "—"); else if (v < .005f) snprintf(b, n, "0"); else snprintf(b, n, v >= 100 ? "%.0f" : v >= 10 ? "%.1f" : "%.2f", v); }
static void fmtIp(char* b, size_t n, uint32_t ip) { snprintf(b, n, "%u.%u.%u.%u", (unsigned)(ip >> 24), (unsigned)(ip >> 16 & 255), (unsigned)(ip >> 8 & 255), (unsigned)(ip & 255)); }
static void fmtGb(char* b, size_t n, uint64_t v) { float g = v / 1e9f; if (g < .001f) snprintf(b, n, "—"); else snprintf(b, n, g < 10 ? "%.2f ГБ" : "%.1f ГБ", g); }
static const char* ifaceText(const Dev& d) { return d.iface == 1 ? "кабель" : d.iface == 2 ? "2.4 ГГц" : d.iface == 3 || d.iface == 4 ? "5 ГГц" : ""; }
static const char* unkWord(int n) { int a = n % 10, b = n % 100; return a == 1 && b != 11 ? "невідомий" : a >= 2 && a <= 4 && (b < 12 || b > 14) ? "невідомі" : "невідомих"; }
static void devRow(const Dev& d, int y, bool speed) {
  bool own = devOwn(d); const char* t; int kind = devKind(d, t), x = 42; char b[48], ip[16]; const char* i = ifaceText(d);
  RR(8, y, 304, ROW - 2, 8, SURF); uint16_t bg = own ? RAISE : mix565(SURF, RED, .22f); RR(11, y + 3, 25, 23, 6, bg); devIcon(kind, 23, y + 14, own ? TEXT : RED, bg);
  TxtCut(x, y + 14, devName(d), vf16, d.name[0] || d.self || d.gate ? TEXT : MUTED, speed ? 208 : 262);
  if (d.blocked) x += Txt(x, y + 26, "заблоковано · ", vf12, YEL); else if (!own) x += Txt(x, y + 26, "невідоме · ", vf12, RED);
  fmtIp(ip, sizeof ip, d.ip); snprintf(b, sizeof b, "%s%s%s", ip, i[0] && !d.blocked ? " · " : "", d.blocked ? "" : i); Txt(x, y + 26, b, vf12, MUTED);
  if (!speed) return; fmtDev(b, sizeof b, d.down); arrow(265, y + 9, 4, true, ACC, 1.3f); Txt(306, y + 13, b, vf12, TEXT, 2); fmtDev(b, sizeof b, d.up); arrow(265, y + 21, 4, false, GREEN, 1.3f); Txt(306, y + 25, b, vf12, MUTED, 2);
}
static void pageCard(const DevList& l, const Dev& d, uint32_t now) {   // подробиці про один пристрій
  char b[64], s[16]; const char* t; devKind(d, t); bool on = devOn(l, d, now), rt = l.src != SRC_SCAN;
  auto row = [](int y, const char* k, const char* v, uint16_t c = TEXT) { Txt(14, y, k, vf12, MUTED); Txt(104, y, v, vf12, c); };
  pill(B_BACK, "", false, true); LN(20, 44, 24, 40, 1.6f, TEXT); LN(20, 44, 24, 48, 1.6f, TEXT); Txt(33, 49, "Список", vf12, TEXT);
  if (!d.self && !d.gate) pill(B_MINE, d.mine ? "Позначити як невідоме" : "Це мій пристрій", !d.mine);
  TxtCut(10, 77, devName(d), vf22, devOwn(d) ? TEXT : RED, 300);
  fmtIp(b, sizeof b, d.ip); row(95, "IP-адреса", b);
  if (!on) snprintf(b, sizeof b, "вже не в мережі"); else if (d.blocked) snprintf(b, sizeof b, "заблоковано"); else if (d.iface == 1) snprintf(b, sizeof b, "кабель"); else if (d.iface) snprintf(b, sizeof b, d.rssi ? "Wi-Fi %s, %d дБм" : "Wi-Fi %s", ifaceText(d), d.rssi); else snprintf(b, sizeof b, "у мережі");
  row(111, "Підключення", b, !on || d.blocked ? YEL : TEXT); row(127, "MAC-адреса", d.mac[0] ? d.mac : "—"); row(143, "Що це", t);
  if (rt) { fmtGb(s, sizeof s, d.day); row(159, "Сьогодні", s); fmtGb(s, sizeof s, d.mon); Txt(176, 159, "За місяць", vf12, MUTED); Txt(248, 159, s, vf12, TEXT); }
  RR(8, 166, 304, 37, 8, SURF); if (!rt) { Txt(160, 188, "Швидкість показує лише роутер Starlink", vf12, MUTED, 1); return; }
  fmtDev(s, sizeof s, on ? d.down : -1); arrow(19, 176, 4, true, ACC, 1.3f); Txt(28, 180, s, vf12, TEXT); fmtDev(s, sizeof s, on ? d.up : -1); arrow(19, 191, 4, false, GREEN, 1.3f); Txt(28, 195, s, vf12, TEXT);
  float vm = 1; for (int k = 0; k < 2; k++) for (int i = DHN - d.hn; i < DHN; i++) vm = fmaxf(vm, spDec(d.h[k][i]) * 1.15f);
  Txt(304, 180, "10 хв", vf12, MUTED, 2); snprintf(s, sizeof s, "до %.0f", vm); Txt(304, 195, s, vf12, MUTED, 2);
  for (int k = 1; k >= 0; k--) for (int i = DHN - d.hn + 1; i < DHN; i++) LN(66 + (i - 1) * 4.7f, 199 - spDec(d.h[k][i - 1]) / vm * 28, 66 + i * 4.7f, 199 - spDec(d.h[k][i]) / vm * 28, 2, k ? GREEN : ACC);
}
static void pageDevs(const DevList& l, const UiState& u, uint32_t now) {
  char b[48]; bool rt = l.src == SRC_ROUTER || l.src == SRC_DISH;
  if (u.card) for (int i = 0; i < l.n; i++) if (l.d[i].key == u.card) return pageCard(l, l.d[i], now);
  if (!l.src) { Txt(160, 116, "Шукаю, хто в мережі…", vf16, TEXT, 1); Txt(160, 136, u.wifiOk ? "Питаю роутер Starlink" : "Спершу треба Wi-Fi", vf12, MUTED, 1); return; }
  int top = LIST_Y > OY ? LIST_Y : OY, bot = LIST_B < OY + G->height() ? LIST_B : OY + G->height();
  if (bot > top) {   // список гортається лише між заголовком і вкладками
    auto clip = [&] { G->setClipRect(0, top - OY, 320, bot - top); };   // бібліотека скидає межі після кожної похилої лінії (стрілки) — ставимо знову
    for (int k = 0; k < rowN; k++) { int y = LIST_Y + k * ROW - u.scroll; if (y + ROW > top && y < bot) { clip(); devRow(l.d[rowI[k]], y, rt); } }
    clip(); Txt(160, LIST_Y + rowN * ROW - u.scroll + 12, l.src == SRC_ROUTER ? "Список від роутера Starlink" : l.src == SRC_DISH ? "Список від тарілки" : "Роутер списку не дає: швидкості не видно", vf12, MUTED, 1);
    if (u.scrollMax) { int h = LIST_B - LIST_Y, s = h * h / (h + u.scrollMax); RR(315, LIST_Y + (h - s) * u.scroll / u.scrollMax, 3, s, 1, MUTED); }
    G->clearClipRect(); FR(0, 26, 320, LIST_Y - 26, BG); FR(0, LIST_B, 320, 1, BG);   // а що встигло вилізти за межі — зафарбовуємо
  }
  snprintf(b, sizeof b, "%d у мережі", rowN + l.over); int x = 12 + Txt(12, 47, b, vf16, TEXT);
  if (rt && now - l.at > 45000 && (int32_t)(now - l.at) > 0) { Txt(x + 8, 47, "роутер мовчить", vf12, YEL); return; }
  if (u.unk) { snprintf(b, sizeof b, "%d %s", u.unk, unkWord(u.unk)); Txt(x + 8, 47, b, vf12, RED); bool q = u.sure; pill(B_ALL, q ? "Точно всі?" : "Усі мої", q); }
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
static void drawAll(const DishData& d, const History& h, const SkyMap& m, const DevList& l, const UiState& u, uint32_t now) {
  FR(0, 0, 320, 240, BG);
  drawHeader(d, u);
  switch (u.page) { case P_HOME: pageOverview(d, h, u); break; case P_DEVS: pageDevs(l, u, now); break; case P_SKY: pageSky(d, m); break; case P_GRAPH: pageGraph(d, h); break; case P_DISH: pageDish(d, u); break; default: pageSettings(u); }
  drawTabs(u);
}
