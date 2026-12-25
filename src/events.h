// Журнал подій. Один суцільний шматок пам'яті, виділений під час запуску: скільки б подій не сталося, більше пам'яті він не займе.
// Українські й російські літери лежать тут по одному байту замість двох, тож уміщається близько 400 подій.
#pragma once
enum { EV_CONN = 1, EV_OBSTR = 2, EV_DEV = 3, EV_DISH = 4, EV_ROUTER = 5, EV_ALERT = 6 };
#define EVMAX 400
#define EVBUF 26000
#define EVTXT 200      // найдовший текст події в журналі (у стиснутому вигляді)
struct EvLog {         // усе — під mx
  uint8_t* b = nullptr; size_t n = 0; int cnt = 0;   // запис: [час, 4 байти][тип][довжина][текст][довжина]
  uint32_t base = 0, epoch = 0, ver = 0;             // скільки байтів уже відкинуто спереду; журнал перебудовано; номер зміни (для сторінки)
  struct Cur { uint32_t pos, epoch; };               // місце в журналі, яке не збивається, коли з'являються нові події
  void begin() { b = (uint8_t*)malloc(EVBUF); if (!b) ESP.restart(); }
  static size_t pack(uint8_t* o, const char* s) {
    size_t k = 0;
    while (*s) {
      uint8_t c = *s; int l = c < 0x80 ? 1 : (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : (c & 0xF8) == 0xF0 ? 4 : 0;
      for (int j = 1; j < l; j++) if (((uint8_t)s[j] & 0xC0) != 0x80) { l = 0; break; }
      if (!l) { s++; continue; }   // обрізана літера
      uint16_t u = l == 2 ? (c & 0x1F) << 6 | (s[1] & 0x3F) : 0; size_t z = l == 1 || (u >= 0x400 && u < 0x480) ? 1 : l + 1; if (k + z > EVTXT) break;
      if (l == 1) o[k++] = c < 0x20 ? ' ' : c; else if (z == 1) o[k++] = 0x80 | (u - 0x400); else { o[k++] = 1; memcpy(o + k, s, l); k += l; }   // 1 — далі символ як є
      s += l;
    }
    return k;
  }
  static String text(const uint8_t* p, size_t k) {
    String o; o.reserve(k * 2);
    for (size_t i = 0; i < k; i++) {
      uint8_t c = p[i];
      if (c >= 0x80) { uint16_t u = 0x400 + (c & 0x7F); o += (char)(0xC0 | u >> 6); o += (char)(0x80 | (u & 0x3F)); }
      else if (c != 1) o += (char)c;
      else { uint8_t h = i + 1 < k ? p[i + 1] : 0; int l = (h & 0xE0) == 0xC0 ? 2 : (h & 0xF0) == 0xE0 ? 3 : 4; for (int j = 1; j <= l && i + j < k; j++) o += (char)p[i + j]; i += l; }
    }
    return o;
  }
  size_t room(size_t need) {   // звільняє місце, відкидаючи найдавніші; повертає, скільки байтів відкинуто
    size_t k = 0; int c = cnt; while (c && (n - k + need > EVBUF || c >= EVMAX)) { k += b[k + 5] + 7; c--; }
    if (k) { memmove(b, b + k, n - k); n -= k; base += k; cnt = c; } return k;
  }
  void put(size_t at, uint32_t t, uint8_t type, const uint8_t* p, uint8_t k) {
    size_t z = k + 7; if (at < n) { memmove(b + at + z, b + at, n - at); epoch++; }
    uint8_t* r = b + at; memcpy(r, &t, 4); r[4] = type; r[5] = k; memcpy(r + 6, p, k); r[6 + k] = k; n += z; cnt++; ver++;
  }
  void add(uint32_t t, uint8_t type, const String& s) { uint8_t p[EVTXT]; size_t k = pack(p, s.c_str()); room(k + 7); put(n, t, type, p, k); }
  bool merge(uint32_t t, uint8_t type, const String& s) {   // подія з телефону чи ПК: на своє місце за часом; false — така вже є або задавня
    uint8_t p[EVTXT]; size_t k = pack(p, s.c_str());
    for (size_t i = 0; i < n; i += b[i + 5] + 7) { uint32_t x; memcpy(&x, b + i, 4); if (b[i + 5] == k && (x > t ? x - t : t - x) <= 120 && !memcmp(b + i + 6, p, k)) return false; }
    size_t at = n; while (at) { size_t q = at - b[at - 1] - 7; uint32_t x; memcpy(&x, b + q, 4); if (x <= t) break; at = q; }
    if (!at && cnt && (n + k + 7 > EVBUF || cnt >= EVMAX)) return false;
    size_t cut = room(k + 7); put(at > cut ? at - cut : 0, t, type, p, k); return true;
  }
  void clear() { n = 0; cnt = 0; epoch++; ver++; }
  void fixTime(uint32_t boot) { for (size_t i = 0; i < n; i += b[i + 5] + 7) { uint32_t t; memcpy(&t, b + i, 4); if (t < 1000000000) { t += boot; memcpy(b + i, &t, 4); ver++; } } }   // записано до того, як з'явився час
  Cur first() const { return { base, epoch }; }
  Cur last() const { return { base + (uint32_t)n, epoch }; }
  bool prev(Cur& c, uint32_t& t, uint8_t& type, uint8_t* p, size_t& k) {   // від нових до давніх; p — EVTXT байтів
    int32_t e = (int32_t)(c.pos - base); if (c.epoch != epoch || e <= 0) return false; k = b[e - 1]; size_t q = e - k - 7; memcpy(&t, b + q, 4); type = b[q + 4]; memcpy(p, b + q + 6, k); c.pos -= k + 7; return true;
  }
  bool next(Cur& c, uint32_t& t, uint8_t& type, uint8_t* p, size_t& k) {   // від давніх до нових
    if (c.epoch != epoch) return false; int32_t q = (int32_t)(c.pos - base); if (q < 0) { q = 0; c.pos = base; } if ((size_t)q >= n) return false; k = b[q + 5]; memcpy(&t, b + q, 4); type = b[q + 4]; memcpy(p, b + q + 6, k); c.pos += k + 7; return true;
  }
};
static EvLog events;
static uint32_t evCleared = 0;   // коли журнал очистили кнопкою: давніші події з телефону чи ПК назад не беремо. Менше 1000000000 — секунди від запуску, бо годинник тоді ще не йшов
