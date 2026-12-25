// Хто підключений: список веде роутер Starlink (gRPC, порт 9000) — імена, адреси, сигнал і лічильники трафіку; не відповів — питаємо тарілку.
// «У мережі» — ті, хто є в останньому списку. Роутер замовк — ще 3 хвилини показуємо останній список, а потім шукаємо пристрої самі (lan.h).
#pragma once

// Роутер може ховати кінець MAC-адреси (AA:BB:CC:XX:XX:XX). Тоді пристрій впізнаємо за початком адреси та іменем — так само, як застосунок Android і програма на ПК.
static Mac readMac(PB m, bool& hidden) {
  hidden = false; if (m.n == 6) return macOf(m.p); Mac r = 0; int k = 0;
  for (; k < 6 && m.p; k++) { size_t i = k * 3; if (i + 2 > m.n || !isxdigit(m.p[i]) || !isxdigit(m.p[i + 1])) break; char h[3] = { (char)m.p[i], (char)m.p[i + 1], 0 }; r = r << 8 | strtoul(h, nullptr, 16); }
  if (k == 6) return r; hidden = true; return k < 3 ? 0 : (r >> (8 * (k - 3)) & 0xFEFFFF) << 24;
}
static bool sameStart(Mac a, Mac b) { return !(((a ^ b) & ~HIDDEN) >> 24); }
static int32_t agoSec(const Dev& d) {   // скільки секунд тому бачили пристрій
  if (d.seenMs) return (int32_t)(millis() - d.seenMs) / 1000; if (!d.last) return INT32_MAX; if (!timeValid()) return 3600;
  int64_t a = (int64_t)time(nullptr) - d.last; return a < 0 ? 0 : a > INT32_MAX ? INT32_MAX : (int32_t)a;
}
static Dev& fullDev(Mac mac, uint32_t ip, const String& name) {   // під mx: відома вся адреса. Якщо досі знали лише її початок — це той самий пристрій, запис переходить на повну адресу
  if (!devs.count(mac)) for (auto it = devs.begin(); it != devs.end(); ++it) {
    const Dev& d = it->second; if (!(it->first & HIDDEN) || !sameStart(it->first, mac)) continue;
    if (!(ip && d.ip == ip && agoSec(d) < 600) && !(name.length() && lowerU8(d.rname) == lowerU8(name))) continue;
    auto n = devs.extract(it); n.key() = mac; n.mapped().mac = mac; devs.insert(std::move(n)); needSave = true; break;
  }
  return getDev(mac);
}
static Dev& clientDev(Mac mac, bool hidden, const String& name, uint32_t ip, uint32_t now) {   // під mx: чий це запис у списку
  if (ip == (uint32_t)WiFi.localIP()) return getDev(myMac); if (!hidden) return fullDev(mac, ip, name);
  String ln = lowerU8(name); Dev* best = nullptr; int top = 0;
  for (auto& [k, d] : devs) {
    if (k == myMac || !sameStart(k, mac)) continue; bool ipOk = d.ip == ip; if (d.seenMs == now && !ipOk) continue;   // уже зустрівся в цьому списку під іншою IP — це не він
    bool nameOk = ln.length() && lowerU8(d.rname.length() ? d.rname : d.host) == ln; int32_t ago = agoSec(d);
    if (!nameOk && !(ipOk && ago < (ln.length() && d.rname.length() ? 60 : 172800))) continue;   // та сама IP: ім'я щойно змінили або роутер його ще не знає
    int sc = nameOk * 4 + ipOk * 2 + (ago < 60) + 1; if (sc > top) { top = sc; best = &d; }
  }
  if (best) return *best;
  String id = ln.length() ? ln : ipStr(ip); Mac key;
  for (;; id += "+") { uint32_t h = 2166136261u; for (size_t i = 0; i < id.length(); i++) h = (h ^ (uint8_t)id[i]) * 16777619u; key = (mac & ~0xFFFFFFULL) | HIDDEN | ((h ^ h >> 24) & 0xFFFFFF); if (!devs.count(key)) break; }   // такий підпис уже зайнятий — беремо інший
  Dev& d = getDev(key); if (!hiddenKnown) d.newPending = false; return d;   // плата вперше бачить такий список — це не нові пристрої, просто раніше роутера не розуміла
}
static bool hiddenNow = false;   // у списку є сховані адреси
static void oneClient(PB c, uint32_t now) {   // WifiClient
  bool hidden; Mac mac = readMac(SUB(c, 2), hidden); if (!hidden && !validMac(mac)) return; if (hidden) hiddenNow = true;
  unsigned a[4]; String t = STR(c, 3); if (sscanf(t.c_str(), "%u.%u.%u.%u", a, a + 1, a + 2, a + 3) != 4) return;   // без IP — порт або застарілий запис
  uint32_t ip = (uint32_t)IPAddress(a[0], a[1], a[2], a[3]); if (!ip) return;
  String name = clean(STR(c, 1), 60), given = clean(STR(c, 31), 60);   // 31 — ім'я, яке дали в застосунку Starlink
  uint64_t v = 0, rx = 0, tx = 0; int w = 0, w1 = 0, w2 = 0; PB rs, ts; bool has = field(c, 5, nullptr, &rs, &w1) && field(c, 6, nullptr, &ts, &w2) && w1 == 2 && w2 == 2;
  bool old = !has; if (has) { rx = U64(rs, 1); tx = U64(ts, 1); } else has = field(c, 13, &rx, nullptr, &w1) && field(c, 14, &tx, nullptr, &w2) && !w1 && !w2;   // 13 і 14 — лічильники старих прошивок (у нових там інше)
  xSemaphoreTake(mx, portMAX_DELAY);
  Dev& d = clientDev(mac, hidden, name, ip, now); bool dup = d.seenMs == now;   // роутер іноді віддає той самий пристрій двічі
  if (!dup) {
    d.ip = ip; if (name.length()) d.rname = name; d.given = given; d.iface = (uint8_t)min<uint64_t>(U64(c, 9), 9); d.blocked = U64(c, 42) != 0; d.signal = 0;
    if (field(c, 4, &v, nullptr, &w)) { float x = w == 5 ? F0(c, 4) : (float)(int32_t)v; d.signal = (int8_t)constrain((int)lroundf(x), -127, 0); }
    noteSeen(d, now); applyRemote(d);
  }
  if (has && (!dup || d.pt != now)) {
    float dt = (now - d.pt) / 1000.f; uint64_t dn = tx - d.ptx, up = rx - d.prx;   // роутер передав = пристрій завантажив
    if (d.pt && old == d.oldCnt && rx >= d.prx && tx >= d.ptx && (dn + up) * 8.f / dt < 5e9f) {   // лічильник скинувся або стрибнув — таке не рахуємо
      d.down = dt < 120 ? dn * 8.f / dt / 1e6f : 0; d.up = dt < 120 ? up * 8.f / dt / 1e6f : 0; addTraffic(d, (double)dn, (double)up);
    } else d.down = d.up = d.pt ? 0 : -1;
    d.prx = rx; d.ptx = tx; d.pt = now; d.oldCnt = old;
  } else if (!has && !dup) { d.down = d.up = -1; d.pt = 0; }
  xSemaphoreGive(mx);
}
static int readClients(Body& b, uint32_t len, uint32_t now) {   // скільки записів; -1 — відповідь не та або обірвалась. У пам'яті — лише один запис, скільки б пристроїв не було
  uint32_t end = b.pos + len; uint64_t k, v; int n = -1;
  while (b.pos < end) {
    if (!b.var(k)) return -1; if (k != (3002 << 3 | 2)) { if (!b.skip(k & 7)) return -1; continue; }
    if (!b.var(v)) return -1; uint32_t e = b.pos + (uint32_t)v; if (n < 0) n = 0;
    while (b.pos < e) {   // WifiGetClientsResponse
      if (!b.var(k)) return -1; if (k != (1 << 3 | 2)) { if (!b.skip(k & 7)) return -1; continue; }
      if (!b.var(v) || v > 1000000) return -1; uint8_t* one = v <= 8000 ? (uint8_t*)malloc((size_t)v + 1) : nullptr;
      bool ok = b.read(one, (uint32_t)v); if (ok && one) { PB c; c.p = one; c.n = (size_t)v; oneClient(c, now); } free(one); if (!ok) return -1; n++;
    }
  }
  return n;
}
static bool pollClients(String& err) {
  uint32_t now = millis() | 1, len = 0; int n = -1; String e2; bool viaDish = false;
  { WiFiClient c; H2Body b(c); if (h2Open(gwNum(), 3002, c, b, len, err)) { n = readClients(b, len, now); if (n <= 0) err = n ? "відповідь обірвалась" : "порожній список"; } }
  if (n <= 0) { WiFiClient c; Body b(c); viaDish = true; if (grpcOpen(3002, c, b, len, e2)) { n = readClients(b, len, now); if (n <= 0) e2 = "без списку"; } }
  if (n <= 0) { err += "; тарілка: " + e2; return false; }   // плата теж у мережі, тож порожній список — не список
  xSemaphoreTake(mx, portMAX_DELAY);
  if (routerUp == 0) addEvent(EV_ROUTER, "Зв'язок з роутером Starlink відновлено"); routerUp = 1; listAt = now; scanMode = false; netOkMs = millis();
  if (hiddenNow) hiddenKnown = true;
  routerStatus = String("✔ Список пристроїв дає ") + (viaDish ? "тарілка" : "роутер Starlink") + " (" + String(n) + ")";
  xSemaphoreGive(mx); return true;
}
