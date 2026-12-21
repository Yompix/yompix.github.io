// Пам'ять плати: пристрої, підписи, статистика по днях і годинах, журнал подій.
// Файли у вбудованій пам'яті (розділ 128 КБ). Пишемо в тимчасовий файл і лише потім підміняємо старий — щоб збій живлення нічого не зіпсував.
#pragma once
#include <LittleFS.h>
static bool fsOk = false, migPending = false;
static String tsvClean(const String& s) { String o = s; o.replace("\t", " "); o.replace("\n", " "); o.replace("\r", " "); return o; }
static bool writeFile(const char* path, const String& body) {
  if (!fsOk) return false;
  String tmp = String(path) + ".tmp";
  File f = LittleFS.open(tmp, "w"); if (!f) return false;
  size_t w = f.print(body); f.close();
  if (w != body.length()) { LittleFS.remove(tmp); return false; }
  if (!LittleFS.rename(tmp, path)) { LittleFS.remove(path); if (!LittleFS.rename(tmp, path)) return false; }
  return true;
}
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

// ---------- запис (готуємо текст під mx, пишемо вже без нього) ----------
static SemaphoreHandle_t saveMx = nullptr;
static void saveAll() {
  if (!saveMx) return;   // створюється в setup()
  if (xSemaphoreTake(saveMx, pdMS_TO_TICKS(5000)) != pdTRUE) return;
  struct G { ~G() { xSemaphoreGive(saveMx); } } g;
  if (!fsOk || !timeValid()) return;
  String D, R, Y, H, E; D.reserve(devs.size() * 150);
  xSemaphoreTake(mx, portMAX_DELAY);
  for (auto& [m, d] : devs) {
    char nums[200];
    snprintf(nums, sizeof nums, "%lld\t%lld\t%u\t%u\t%d\t%d\t%lld\t%d\t%.0f\t%.0f\t%d\t%.0f\t%.0f", (long long)d.first, (long long)d.last, d.onTotal, d.onToday, d.onDay, d.trusted ? 1 : 0, (long long)d.lts, d.day, d.dDown, d.dUp, d.mon, d.mDown, d.mUp);
    D += "D\t" + m + "\t" + tsvClean(d.ip) + "\t" + tsvClean(d.rname) + "\t" + tsvClean(d.host) + "\t" + tsvClean(d.nick) + "\t" + nums + "\n";
  }
  for (auto& [k, r] : remoteLabels) R += tsvClean(k) + "\t" + tsvClean(r.nick) + "\t" + (r.trusted ? "1" : "0") + "\t" + String((double)r.ts, 0) + "\n";
  for (auto& r : days) { char b[160]; snprintf(b, sizeof b, "%d\t%.0f\t%.0f\t%u\t%u\t%u\t%u\t%.1f\t%u\n", r.d, r.down, r.up, r.maxDev, r.uniq, r.off, r.obs, r.pingSum, r.pingN); Y += b; }
  for (auto& r : hours) { char b[120]; snprintf(b, sizeof b, "%d\t%.0f\t%.0f\t%u\t%.1f\t%u\n", r.h, r.down, r.up, r.devs, r.pingSum, r.pingN); H += b; }
  for (auto& e : events) if (e.t > 1000000000000LL) E += String((double)e.t, 0) + "\t" + String(e.type) + "\t" + tsvClean(e.text) + "\n";
  needSave = false;
  xSemaphoreGive(mx);
  bool ok = writeFile("/devs.tsv", D); writeFile("/remote.tsv", R); writeFile("/days.tsv", Y); writeFile("/hours.tsv", H); writeFile("/events.tsv", E);
  if (ok && migPending) { migPending = false; prefs.putBool("mig2", true); }   // старі підписи вже у файлі
}

// ---------- читання при запуску ----------
static void loadAll() {
  fsOk = LittleFS.begin(true, "/fs", 5, "spiffs");
  if (!fsOk) return;
  xSemaphoreTake(mx, portMAX_DELAY);
  readLines("/devs.tsv", [](const String& l) {
    String f[19]; int n; splitTab(l, f, 19, n); if (n < 19 || f[0] != "D" || !validMac(f[1])) return;
    Dev& d = devs[f[1]]; d.mac = f[1]; d.ip = f[2]; d.rname = f[3]; d.host = f[4]; d.nick = f[5];
    d.first = toLL(f[6]); d.last = toLL(f[7]); d.onTotal = toLL(f[8]); d.onToday = toLL(f[9]); d.onDay = f[10].toInt(); d.trusted = f[11] == "1"; d.lts = toLL(f[12]);
    d.day = f[13].toInt(); d.dDown = f[14].toDouble(); d.dUp = f[15].toDouble(); d.mon = f[16].toInt(); d.mDown = f[17].toDouble(); d.mUp = f[18].toDouble();
  });
  readLines("/remote.tsv", [](const String& l) { String f[4]; int n; splitTab(l, f, 4, n); if (n < 4 || remoteLabels.size() >= 200) return; RLabel& r = remoteLabels[f[0]]; r.nick = f[1]; r.trusted = f[2] == "1"; r.ts = toLL(f[3]); });
  readLines("/days.tsv", [](const String& l) { String f[9]; int n; splitTab(l, f, 9, n); if (n < 9) return; DayRec r; r.d = f[0].toInt(); r.down = f[1].toDouble(); r.up = f[2].toDouble(); r.maxDev = f[3].toInt(); r.uniq = f[4].toInt(); r.off = toLL(f[5]); r.obs = toLL(f[6]); r.pingSum = f[7].toDouble(); r.pingN = toLL(f[8]); if (r.d && days.size() < 62) days.push_back(r); });
  readLines("/hours.tsv", [](const String& l) { String f[6]; int n; splitTab(l, f, 6, n); if (n < 6) return; HourRec r; r.h = f[0].toInt(); r.down = f[1].toDouble(); r.up = f[2].toDouble(); r.devs = f[3].toInt(); r.pingSum = f[4].toDouble(); r.pingN = toLL(f[5]); if (r.h && hours.size() < 48) hours.push_back(r); });
  readLines("/events.tsv", [](const String& l) { String f[3]; int n; splitTab(l, f, 3, n); if (n < 3) return; events.push_back({ toLL(f[0]), f[1].toInt(), f[2] }); while (events.size() > 400) events.pop_front(); });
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
    String hex = k.substring(1); String mac; for (int i = 0; i < 12; i += 2) { if (i) mac += ':'; mac += hex.substring(i, i + 2); } mac.toUpperCase(); if (!validMac(mac)) continue;
    String v = prefs.getString(k.c_str(), "");
    Dev& d = devs[mac]; d.mac = mac;
    if (k[0] == 'L' && v.length() >= 2) { d.trusted = v[0] == '1'; d.nick = clean(v.substring(2), 80); d.lts = 1; }
    if (k[0] == 'T') { int a = v.indexOf('|'), b = v.indexOf('|', a + 1), c = v.indexOf('|', b + 1); if (a > 0 && b > a && c > b) { d.day = v.substring(0, a).toInt(); d.dDown = v.substring(a + 1, b).toDouble(); d.mon = v.substring(b + 1, c).toInt(); d.mDown = v.substring(c + 1).toDouble(); } }
  }
  if (!keys.empty()) dbEmptyAtBoot = false;
  needSave = true; migPending = true;
  xSemaphoreGive(mx);
}
