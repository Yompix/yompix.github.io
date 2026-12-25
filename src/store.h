// Пам'ять плати: пристрої, підписи, статистика по днях і годинах, журнал подій.
// Файли у вбудованій пам'яті (розділ 128 КБ). Пишемо в тимчасовий файл і лише потім підміняємо старий — щоб збій живлення нічого не зіпсував.
#pragma once
#include <LittleFS.h>
static bool fsOk = false, migPending = false;
static String tsvClean(const String& s) { String o = s; o.replace("\t", " "); o.replace("\n", " "); o.replace("\r", " "); return o; }
struct Saver {   // пише файл шматками по кілобайту: увесь текст у пам'ять одразу не збираємо
  String path, buf; File f; bool ok; size_t total = 0;
  explicit Saver(const char* p) : path(p) { f = LittleFS.open(path + ".tmp", "w"); ok = (bool)f; buf.reserve(1200); }
  void add(const String& s) { buf += s; if (buf.length() >= 1000) flush(); }
  void flush() { if (ok && buf.length() && f.print(buf) != buf.length()) ok = false; total += buf.length(); buf = ""; delay(4); }   // пауза: під час запису вся плата стоїть, а сторінка чекає
  bool done() {   // записалося все — підміняємо старий файл; ні — лишається старий
    flush(); String tmp = path + ".tmp"; if (f) f.close();
    if (ok) { File t = LittleFS.open(tmp, "r"); ok = t && t.size() == total; if (t) t.close(); }
    if (!ok) { LittleFS.remove(tmp); return false; }
    if (!LittleFS.rename(tmp, path)) { LittleFS.remove(path); return LittleFS.rename(tmp, path); } return true;
  }
};
// читає файл рядками; якщо основного немає, але лишився тимчасовий (збій під час запису) — бере його
template <typename F> static void readLines(const char* path, F fn) {
  if (!fsOk) return;
  File f = LittleFS.open(path, "r"); if (!f) { String tmp = String(path) + ".tmp"; f = LittleFS.open(tmp, "r"); if (!f) return; }
  while (f.available()) { String l = f.readStringUntil('\n'); if (l.length()) fn(l); }
  f.close();
}
static void splitTab(const String& l, String* out, int maxN, int& n) {
  n = 0; int p = 0;
  while (n < maxN) { int e = l.indexOf('\t', p); if (e < 0 || n == maxN - 1) { out[n++] = l.substring(p); break; } out[n++] = l.substring(p, e); p = e + 1; }
}
static long long toLL(const String& s) { return atoll(s.c_str()); }

// ---------- запис (кожен шматок тексту готуємо під mx, а пишемо вже без нього) ----------
static SemaphoreHandle_t saveMx = nullptr; static uint32_t evSaved = 0;   // evSaved — номер зміни журналу, який уже у файлі
static void saveAll() {
  if (!saveMx) return;   // створюється в setup()
  if (xSemaphoreTake(saveMx, pdMS_TO_TICKS(5000)) != pdTRUE) return;
  struct G { ~G() { xSemaphoreGive(saveMx); } } g;
  if (!fsOk || !timeValid()) return;
  struct T { T() { xSemaphoreTake(mx, portMAX_DELAY); } ~T() { xSemaphoreGive(mx); } };
  bool labels; uint32_t ver; { T t; needSave = false; labels = labelsDirty; labelsDirty = false; ver = events.ver; }
  Saver D("/devs.tsv"); Mac k = 0;
  for (bool any = false;; any = true) {
    String o; {
      T t; auto it = any ? devs.upper_bound(k) : devs.begin(); if (it == devs.end()) break;
      const Dev& d = it->second; k = it->first; char nums[220];
      snprintf(nums, sizeof nums, "%u\t%u\t%u\t%u\t%d\t%d\t%lld\t%d\t%.0f\t%.0f\t%d\t%.0f\t%.0f", d.first, d.last, d.onTotal, d.onToday, d.onDay, d.trusted ? 1 : 0, (long long)d.lts, d.day, d.dDown, d.dUp, d.mon, d.mDown, d.mUp);
      o = "D\t" + macKey(k) + "\t" + ipStr(d.ip) + "\t" + tsvClean(d.rname) + "\t" + tsvClean(d.host) + "\t" + tsvClean(d.nick) + "\t" + nums + "\t" + tsvClean(d.given) + "\n";
    }
    D.add(o);
  }
  bool ok = D.done();
  if (labels) {
    Saver R("/remote.tsv"); String key;
    for (bool any = false;; any = true) {
      String o; { T t; auto it = any ? remoteLabels.upper_bound(key) : remoteLabels.begin(); if (it == remoteLabels.end()) break; key = it->first; const RLabel& r = it->second; o = tsvClean(key) + "\t" + tsvClean(r.nick) + "\t" + (r.trusted ? "1" : "0") + "\t" + String((double)r.ts, 0) + "\n"; }
      R.add(o);
    }
    if (!R.done()) labelsDirty = true;
  }
  { Saver Y("/days.tsv"); for (size_t i = 0;; i++) { char b[160]; { T t; if (i >= days.size()) break; const DayRec& r = days[i]; snprintf(b, sizeof b, "%d\t%.0f\t%.0f\t%u\t%u\t%u\t%u\t%.1f\t%u\n", r.d, r.down, r.up, r.maxDev, r.uniq, r.off, r.obs, r.pingSum, r.pingN); } Y.add(b); } Y.done(); }
  { Saver H("/hours.tsv"); for (size_t i = 0;; i++) { char b[120]; { T t; if (i >= hours.size()) break; const HourRec& r = hours[i]; snprintf(b, sizeof b, "%d\t%.0f\t%.0f\t%u\t%.1f\t%u\n", r.h, r.down, r.up, r.devs, r.pingSum, r.pingN); } H.add(b); } H.done(); }
  if (ver != evSaved) {   // журнал: лише коли змінився
    auto line = [](uint32_t t, uint8_t type, const uint8_t* p, size_t z) { return String(t) + "000\t" + String(type) + "\t" + tsvClean(EvLog::text(p, z)) + "\n"; };
    uint32_t t; uint8_t type, p[EVTXT]; size_t z; EvLog::Cur c, from;
    for (int pass = 0; pass < 2; pass++) {   // місця обмаль — спершу прибираємо старий журнал, а якщо й так не вміщається — зберігаємо, скільки вміститься найновіших
      size_t all = LittleFS.totalBytes(), used = LittleFS.usedBytes(), room = all > used + 16384 ? all - used - 16384 : 0, sum = 0; bool fits = true; { T l; c = from = events.last(); }
      for (;;) { T l; if (!events.prev(c, t, type, p, z)) break; if (t > 1000000000) sum += line(t, type, p, z).length(); if (sum > room) { fits = false; break; } from = c; }
      if (fits || pass) break; LittleFS.remove("/events.tsv");
    }
    Saver E("/events.tsv"); for (;;) { String o; { T l; if (!events.next(from, t, type, p, z)) break; if (t > 1000000000) o = line(t, type, p, z); } E.add(o); }
    bool whole; { T l; whole = from.epoch == events.epoch; } if (whole && E.done()) evSaved = ver;   // поки писали, журнал перебудували (подія з телефону стала всередину) — збережемо наступного разу
  }
  if (ok && migPending) { migPending = false; prefs.putBool("mig2", true); }   // старі підписи вже у файлі
}
static bool clearEvents() {   // кнопка «Очистити події»: стираємо і в пам'яті, і у файлі
  if (xSemaphoreTake(saveMx, pdMS_TO_TICKS(15000)) != pdTRUE) return false;   // якраз зберігаємо — дочекаємось, щоб старий журнал не записався наново
  xSemaphoreTake(mx, portMAX_DELAY); events.clear(); evSaved = events.ver; uint32_t at = time(nullptr); if (!at) at = 1; evCleared = at; xSemaphoreGive(mx);
  if (fsOk) { LittleFS.remove("/events.tsv"); LittleFS.remove("/events.tsv.tmp"); }
  prefs.putUInt("evClr", at); xSemaphoreGive(saveMx); return true;
}

// ---------- читання при запуску ----------
static void loadAll() {
  fsOk = LittleFS.begin(true, "/fs", 5, "spiffs");
  if (!fsOk) return;
  xSemaphoreTake(mx, portMAX_DELAY);
  readLines("/devs.tsv", [](const String& l) {
    String f[20]; int n; splitTab(l, f, 20, n); Mac m = n < 19 || f[0] != "D" ? 0 : keyMac(f[1]); if (!validMac(m & ~HIDDEN) || devs.size() >= MAXDEV) return;
    Dev& d = devs[m]; d.mac = m; IPAddress a; if (a.fromString(f[2])) d.ip = (uint32_t)a; d.rname = f[3]; d.host = f[4]; d.nick = f[5]; if (n > 19) d.given = f[19]; if (m & HIDDEN) hiddenKnown = true;
    d.first = toLL(f[6]); d.last = toLL(f[7]); d.onTotal = toLL(f[8]); d.onToday = toLL(f[9]); d.onDay = f[10].toInt(); d.trusted = f[11] == "1"; d.lts = toLL(f[12]);
    d.day = f[13].toInt(); d.dDown = f[14].toDouble(); d.dUp = f[15].toDouble(); d.mon = f[16].toInt(); d.mDown = f[17].toDouble(); d.mUp = f[18].toDouble();
  });
  readLines("/remote.tsv", [](const String& l) { String f[4]; int n; splitTab(l, f, 4, n); if (n < 4 || remoteLabels.size() >= 200) return; RLabel& r = remoteLabels[f[0]]; r.nick = f[1]; r.trusted = f[2] == "1"; r.ts = toLL(f[3]); });
  readLines("/days.tsv", [](const String& l) { String f[9]; int n; splitTab(l, f, 9, n); if (n < 9) return; DayRec r; r.d = f[0].toInt(); r.down = f[1].toDouble(); r.up = f[2].toDouble(); r.maxDev = f[3].toInt(); r.uniq = f[4].toInt(); r.off = toLL(f[5]); r.obs = toLL(f[6]); r.pingSum = f[7].toDouble(); r.pingN = toLL(f[8]); if (r.d && days.size() < 62) days.push_back(r); });
  readLines("/hours.tsv", [](const String& l) { String f[6]; int n; splitTab(l, f, 6, n); if (n < 6) return; HourRec r; r.h = f[0].toInt(); r.down = f[1].toDouble(); r.up = f[2].toDouble(); r.devs = f[3].toInt(); r.pingSum = f[4].toDouble(); r.pingN = toLL(f[5]); if (r.h && hours.size() < 48) hours.push_back(r); });
  evCleared = prefs.getUInt("evClr", 0);
  readLines("/events.tsv", [](const String& l) { String f[3]; int n; splitTab(l, f, 3, n); if (n < 3) return; uint32_t t = toLL(f[0]) / 1000; if (t > evCleared) events.add(t, f[1].toInt(), f[2]); });
  evSaved = events.ver;
  dbEmptyAtBoot = devs.empty();
  xSemaphoreGive(mx);
}
// Підписи з версії 1.0 лежали в NVS (ключі L<mac> і T<mac>) — переносимо один раз.
static void migrateNvs() {
  if (prefs.getBool("mig2", false)) return;
  std::vector<String> keys;
  nvs_iterator_t it = nvs_entry_find("nvs", "smesp", NVS_TYPE_STR);
  while (it) { nvs_entry_info_t info; nvs_entry_info(it, &info); String k = info.key; if ((k[0] == 'L' || k[0] == 'T') && k.length() == 13) keys.push_back(k); it = nvs_entry_next(it); }
  xSemaphoreTake(mx, portMAX_DELAY);
  for (auto& k : keys) {
    String hex = k.substring(1); String mac; for (int i = 0; i < 12; i += 2) { if (i) mac += ':'; mac += hex.substring(i, i + 2); } Mac m = keyMac(mac); if (!validMac(m)) continue;
    String v = prefs.getString(k.c_str(), "");
    Dev& d = devs[m]; d.mac = m;
    if (k[0] == 'L' && v.length() >= 2) { d.trusted = v[0] == '1'; d.nick = clean(v.substring(2), 80); d.lts = 1; }
    if (k[0] == 'T') { int a = v.indexOf('|'), b = v.indexOf('|', a + 1), c = v.indexOf('|', b + 1); if (a > 0 && b > a && c > b) { d.day = v.substring(0, a).toInt(); d.dDown = v.substring(a + 1, b).toDouble(); d.mon = v.substring(b + 1, c).toInt(); d.mDown = v.substring(c + 1).toDouble(); } }
  }
  if (!keys.empty()) dbEmptyAtBoot = false;
  needSave = true; migPending = true;
  xSemaphoreGive(mx);
}
