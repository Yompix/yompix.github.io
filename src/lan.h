// Пошук пристроїв без роутера Starlink — як у програмі на ПК. Працює, лише коли список від роутера не приходить:
//  • ARP-опитування всієї підмережі (хто відповів — той у мережі, видно MAC та IP).
//  • ARP-пакети, якими пристрої самі обмінюються: у кожному є MAC та IP відправника, тож новачка видно ще до опитування.
// Імена тих, кого роутер не назвав: DHCP-запити нових пристроїв (лише слухаємо, ніколи не відповідаємо), зворотний DNS роутера, mDNS (iPhone, Mac, Linux), NetBIOS (Windows).
// Плата лише питає «хто ти?» — нічого в мережі чи на тарілці не змінює.
#pragma once
#include <lwip/etharp.h>
#include <lwip/netif.h>
#include <lwip/priv/tcpip_priv.h>

struct ArpJob {
  struct tcpip_api_call_data call;   // має бути першим
  uint32_t me = 0; uint32_t ips[8]; int n = 0;
  uint32_t outIp[ARP_TABLE_SIZE]; uint8_t outMac[ARP_TABLE_SIZE][6]; int outN = 0;
};
static struct netif* myNetif(uint32_t me) { for (struct netif* n = netif_list; n; n = n->next) if (ip4_addr_get_u32(netif_ip4_addr(n)) == me) return n; return nullptr; }
// Власна таблиця ARP у платі має лише 10 місць: коли разом відповідають кілька пристроїв, частина відповідей у ній губиться. Тому беремо їх просто з потоку.
struct Heard { uint32_t ip; uint8_t mac[6]; };
static Heard heard[32]; static std::atomic<uint8_t> hIn{0}, hOut{0}; static netif_input_fn realIn = nullptr;
static err_t spyIn(struct pbuf* p, struct netif* nf) {   // кожен прийнятий пакет: свій ARP записуємо, усе інше йде далі як завжди
  const uint8_t* b = (const uint8_t*)p->payload;
  if (scanMode && p->len >= 42 && b[12] == 8 && b[13] == 6) { uint8_t i = hIn, z = (i + 1) & 31; if (z != hOut) { memcpy(heard[i].mac, b + 22, 6); memcpy(&heard[i].ip, b + 28, 4); hIn = z; } }
  return realIn(p, nf);
}
static err_t arpReqCb(struct tcpip_api_call_data* c) {
  ArpJob* j = (ArpJob*)c; struct netif* nf = myNetif(j->me); if (!nf) return ERR_IF;
  if (nf->input != spyIn) { realIn = nf->input; nf->input = spyIn; }
  for (int i = 0; i < j->n; i++) { ip4_addr_t a; ip4_addr_set_u32(&a, j->ips[i]); etharp_request(nf, &a); }
  return ERR_OK;
}
static err_t arpReadCb(struct tcpip_api_call_data* c) {
  ArpJob* j = (ArpJob*)c; j->outN = 0;
  for (size_t i = 0; i < ARP_TABLE_SIZE; i++) {
    ip4_addr_t* ip = nullptr; struct netif* nf = nullptr; struct eth_addr* e = nullptr;
    if (etharp_get_entry(i, &ip, &nf, &e) == 1 && ip && e) { j->outIp[j->outN] = ip4_addr_get_u32(ip); memcpy(j->outMac[j->outN], e->addr, 6); j->outN++; }
  }
  return ERR_OK;
}

// ---------- UDP ----------
static int udpOpen(uint16_t port, bool bcast) {
  int s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP); if (s < 0) return -1;
  int one = 1; setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one); if (bcast) setsockopt(s, SOL_SOCKET, SO_BROADCAST, &one, sizeof one);
  sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(port); a.sin_addr.s_addr = htonl(INADDR_ANY);
  if (bind(s, (sockaddr*)&a, sizeof a) != 0) { close(s); return -1; }
  int fl = fcntl(s, F_GETFL, 0); fcntl(s, F_SETFL, fl | O_NONBLOCK);
  return s;
}
static void udpSend(int s, uint32_t ipNet, uint16_t port, const uint8_t* d, size_t n) {
  if (s < 0) return; sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(port); a.sin_addr.s_addr = ipNet;
  sendto(s, d, n, 0, (sockaddr*)&a, sizeof a);
}

// ---------- імена ----------
static String tidyName(String n) {
  n = clean(n, 60);
  if (n.endsWith(".")) n.remove(n.length() - 1);
  for (const char* suf : { ".local", ".lan", ".home", ".localdomain", ".domain" }) if (n.endsWith(suf)) { n.remove(n.length() - strlen(suf)); break; }
  if (n.endsWith(".in-addr.arpa") || n.indexOf("in-addr") >= 0) return "";
  if (n.length() > 40) n = n.substring(0, 40);
  return clean(n, 40);
}
static void setHost(uint32_t ipNet, const String& name) {   // під mx
  String n = tidyName(name); if (n.length()) for (auto& [m, d] : devs) if (d.ip == ipNet && online(d)) { d.host = n; return; }
}
// DNS-ім'я (з підтримкою стиснення). Повертає false, якщо пакет зіпсований.
static bool dnsName(const uint8_t* b, size_t n, size_t& off, String& out) {
  out = ""; size_t p = off; bool jumped = false; int guard = 0;
  while (p < n && guard++ < 64) {
    uint8_t l = b[p];
    if (l == 0) { if (!jumped) off = p + 1; return true; }
    if ((l & 0xC0) == 0xC0) { if (p + 1 >= n) return false; size_t q = ((l & 0x3F) << 8) | b[p + 1]; if (!jumped) off = p + 2; jumped = true; if (q >= n) return false; p = q; continue; }
    if (p + 1 + l > n) return false;
    if (out.length()) out += '.'; for (uint8_t i = 0; i < l; i++) out += (char)b[p + 1 + i];
    p += 1 + l; if (out.length() > 255) return false;
  }
  return false;
}
static size_t ptrQuery(uint8_t* q, uint32_t ipNet, uint16_t id, bool qu) {   // запит PTR «d.c.b.a.in-addr.arpa»
  const uint8_t* o = (const uint8_t*)&ipNet; size_t p = 0;
  q[p++] = id >> 8; q[p++] = id & 0xff; q[p++] = qu ? 0 : 1; q[p++] = 0; q[p++] = 0; q[p++] = 1; for (int i = 0; i < 6; i++) q[p++] = 0;
  for (int i = 3; i >= 0; i--) { char t[4]; int l = snprintf(t, 4, "%u", o[i]); q[p++] = l; memcpy(q + p, t, l); p += l; }
  q[p++] = 7; memcpy(q + p, "in-addr", 7); p += 7; q[p++] = 4; memcpy(q + p, "arpa", 4); p += 4; q[p++] = 0;
  q[p++] = 0; q[p++] = 12; q[p++] = qu ? 0x80 : 0; q[p++] = 1;
  return p;
}
static size_t nbstatQuery(uint8_t* q, uint16_t id) {   // NetBIOS: «які в тебе імена?»
  size_t p = 0; q[p++] = id >> 8; q[p++] = id & 0xff; q[p++] = 0; q[p++] = 0; q[p++] = 0; q[p++] = 1; for (int i = 0; i < 6; i++) q[p++] = 0;
  q[p++] = 32; q[p++] = 'C'; q[p++] = 'K'; for (int i = 0; i < 30; i++) q[p++] = 'A'; q[p++] = 0;
  q[p++] = 0; q[p++] = 0x21; q[p++] = 0; q[p++] = 1;
  return p;
}
static uint32_t revIp(const String& qn) {   // «4.3.2.1.in-addr.arpa» -> IP
  int e = qn.indexOf(".in-addr.arpa"); if (e <= 0) return 0; String s = qn.substring(0, e); int a[4], k = 0, p = 0;
  while (k < 4) { int d = s.indexOf('.', p); String x = d < 0 ? s.substring(p) : s.substring(p, d); a[k++] = x.toInt(); if (d < 0) break; p = d + 1; }
  if (k != 4) return 0; IPAddress ip(a[3], a[2], a[1], a[0]); return (uint32_t)ip;
}
static void parseDnsReply(const uint8_t* b, size_t n, uint32_t srcNet) {
  if (n < 12) return; uint16_t qd = (b[4] << 8) | b[5], an = (b[6] << 8) | b[7]; if (!(b[2] & 0x80) || !an) return;
  size_t off = 12; String nm, qip; uint32_t ip = 0;
  for (int i = 0; i < qd; i++) { if (!dnsName(b, n, off, nm)) return; off += 4; ip = revIp(nm); }
  for (int i = 0; i < an && off < n; i++) {
    String rn; if (!dnsName(b, n, off, rn)) return; if (off + 10 > n) return;
    uint16_t type = (b[off] << 8) | b[off + 1]; uint16_t rl = (b[off + 8] << 8) | b[off + 9]; off += 10; if (off + rl > n) return;
    if (type == 12) { size_t o2 = off; String target; if (dnsName(b, n, o2, target)) { uint32_t rip = revIp(rn); if (!rip) rip = ip ? ip : srcNet; xSemaphoreTake(mx, portMAX_DELAY); setHost(rip, target); xSemaphoreGive(mx); return; } }
    off += rl;
  }
}
static void parseNbReply(const uint8_t* b, size_t n, uint32_t srcNet) {
  if (n < 57 || !(b[2] & 0x80)) return; size_t off = 12 + 34 + 10; if (off + 1 > n) return; uint8_t cnt = b[off++];
  for (int i = 0; i < cnt && off + 18 <= n; i++, off += 18) {
    uint8_t suffix = b[off + 15]; uint16_t fl = (b[off + 16] << 8) | b[off + 17];
    if (suffix == 0 && !(fl & 0x8000)) { String nm; for (int k = 0; k < 15; k++) nm += (char)b[off + k]; nm.trim(); xSemaphoreTake(mx, portMAX_DELAY); setHost(srcNet, nm); xSemaphoreGive(mx); return; }
  }
}
// DHCP: нові пристрої кажуть своє ім'я, коли просять адресу. Плата лише читає.
static void parseDhcp(const uint8_t* b, size_t n) {
  if (n < 244 || b[0] != 1 || b[1] != 1 || b[2] != 6) return;
  if (!(b[236] == 99 && b[237] == 130 && b[238] == 83 && b[239] == 99)) return;
  Mac mac = macOf(b + 28); if (!validMac(mac)) return;
  String host; uint32_t reqIp = 0; memcpy(&reqIp, b + 12, 4);   // ciaddr
  size_t p = 240;
  while (p + 2 <= n) { uint8_t o = b[p]; if (o == 255) break; if (o == 0) { p++; continue; } uint8_t l = b[p + 1]; if (p + 2 + l > n) break;
    if (o == 12) { host = ""; for (int i = 0; i < l; i++) host += (char)b[p + 2 + i]; }
    if (o == 50 && l == 4) memcpy(&reqIp, b + p + 2, 4);
    p += 2 + l; }
  uint32_t me = (uint32_t)WiFi.localIP(), mask = (uint32_t)WiFi.subnetMask(); if (reqIp && (reqIp & mask) != (me & mask)) reqIp = 0; String h = tidyName(host);
  xSemaphoreTake(mx, portMAX_DELAY);
  if (scanMode) { Dev& d = fullDev(mac, reqIp, ""); if (h.length()) d.host = h; if (reqIp) d.ip = reqIp; noteSeen(d, millis()); applyRemote(d); }
  else if (h.length()) for (auto& [k, d] : devs) if (k == mac || ((k & HIDDEN) && sameStart(k, mac) && reqIp && d.ip == reqIp)) { d.host = h; break; }   // список веде роутер — беремо звідси лише ім'я
  xSemaphoreGive(mx);
}

// ---------- робота ----------
static uint32_t lastSweepMs = 0; static int dhS = -1, qS = -1;
static void listenNames() {   // відповіді «мене звати…» і DHCP-запити, що вже надійшли
  static uint8_t buf[600]; sockaddr_in from{}; socklen_t fl = sizeof from; int r;
  if (dhS < 0) dhS = udpOpen(67, true); if (qS < 0) qS = udpOpen(0, false);
  while (dhS >= 0 && (r = recvfrom(dhS, buf, sizeof buf, 0, (sockaddr*)&from, &fl)) > 0) { parseDhcp(buf, r); fl = sizeof from; }
  while (qS >= 0 && (r = recvfrom(qS, buf, sizeof buf, 0, (sockaddr*)&from, &fl)) > 0) {
    uint16_t sp = ntohs(from.sin_port);
    if (sp == 53 || sp == 5353) parseDnsReply(buf, r, from.sin_addr.s_addr); else if (sp == 137) parseNbReply(buf, r, from.sin_addr.s_addr);
    fl = sizeof from;
  }
}
static void askNames() {   // питаємо імена в тих, хто без імені (кожного не частіше ніж раз на 10 хв, на початку — раз на 2 хв)
  static uint16_t qid = 1; uint32_t ip[3]; int nq = 0;
  xSemaphoreTake(mx, portMAX_DELAY);
  for (auto& [m, d] : devs) {
    if (nq >= 3) break;
    if (m == myMac || isGate(d) || !online(d) || d.rname.length() || d.given.length() || d.host.length() || !d.ip) continue;
    if (d.nameTryMs && millis() - d.nameTryMs < (d.nameTries < 3 ? 120000UL : 600000UL)) continue;
    d.nameTryMs = millis() | 1; if (d.nameTries < 255) d.nameTries++; ip[nq++] = d.ip;
  }
  xSemaphoreGive(mx);
  uint32_t gw = (uint32_t)WiFi.gatewayIP();
  for (int i = 0; i < nq; i++) {
    uint8_t q[80]; size_t l;
    if (gw && gw != ip[i]) { l = ptrQuery(q, ip[i], qid++, false); udpSend(qS, gw, 53, q, l); }   // роутер може знати ім'я з DHCP
    l = ptrQuery(q, ip[i], 0, true); udpSend(qS, ip[i], 5353, q, l);                              // mDNS (iPhone, Mac, Linux, Windows 10+)
    l = nbstatQuery(q, qid++); udpSend(qS, ip[i], 137, q, l);                                     // NetBIOS (Windows)
  }
}
static uint32_t scanPos = 0, sweepAt = 0, knownAt = 0; static Mac knownKey = 0; static bool knownOn = false;
static void scanStart() { scanPos = 0; knownOn = false; sweepAt = knownAt = millis(); lastSweepMs = 0; hOut = hIn.load(); }
static void scanStep() {   // ~0,4 с: 6 адрес запитали — відповіді зібрали. Уся мережа — за 17 с, далі перебір раз на 2 хв, а знайомих — раз на 30 с
  uint32_t me = (uint32_t)WiFi.localIP(), meH = ntohl(me), maskH = ntohl((uint32_t)WiFi.subnetMask()); if (maskH < 0xFFFFFF00) maskH = 0xFFFFFF00;   // більше ніж /24 не скануємо
  uint32_t netH = meH & maskH, bcH = netH | ~maskH; ArpJob j; j.me = me;
  if (scanPos && (scanPos & maskH) != netH) scanPos = 0;   // мережу змінили
  if (!scanPos && (int32_t)(millis() - sweepAt) >= 0) { scanPos = netH + 1; sweepAt = millis() + 120000; }
  if (scanPos) { for (; scanPos < bcH && j.n < 6; scanPos++) if (scanPos != meH) j.ips[j.n++] = htonl(scanPos); if (scanPos >= bcH) { scanPos = 0; lastSweepMs = millis() | 1; knownAt = millis() + 30000; } }
  else {
    if (!knownOn && (int32_t)(millis() - knownAt) >= 0) { knownOn = true; knownKey = 0; knownAt = millis() + 30000; }
    if (knownOn) { xSemaphoreTake(mx, portMAX_DELAY); auto it = devs.upper_bound(knownKey);
      for (; it != devs.end() && j.n < 6; ++it) { const Dev& d = it->second; knownKey = it->first; if (it->first != myMac && d.seenMs && (int32_t)(millis() - d.seenMs) < OFFLINE_MS + 120000 && (ntohl(d.ip) & maskH) == netH) j.ips[j.n++] = d.ip; }
      if (it == devs.end()) knownOn = false; xSemaphoreGive(mx); }
  }
  tcpip_api_call(arpReqCb, &j.call);
  for (uint32_t t0 = millis(); millis() - t0 < 380; vTaskDelay(pdMS_TO_TICKS(40))) {
    listenNames();
    while (hOut != hIn) {   // хто озвався
      Heard h = heard[hOut]; hOut = (hOut + 1) & 31; uint32_t ipH = ntohl(h.ip); Mac mac = macOf(h.mac); if ((ipH & maskH) != netH || ipH == netH || ipH == meH || ipH == bcH || !validMac(mac) || mac == myMac) continue;
      xSemaphoreTake(mx, portMAX_DELAY);
      bool known = devs.count(mac); Dev& d = fullDev(mac, h.ip, ""); bool moved = d.ip != h.ip; d.ip = h.ip; noteSeen(d, millis()); if (!known || (moved && !d.rname.length())) applyRemote(d);
      xSemaphoreGive(mx); netOkMs = millis();
    }
  }
}
static void tick(uint32_t dt) {   // раз на 10 с — облік часу в мережі, нові пристрої
  uint32_t me = (uint32_t)WiFi.localIP(), gw = (uint32_t)WiFi.gatewayIP(); ArpJob j; j.me = me; tcpip_api_call(arpReadCb, &j.call);
  xSemaphoreTake(mx, portMAX_DELAY);
  uint32_t now = millis(); Dev& self = getDev(myMac); self.ip = me; self.newPending = false; noteSeen(self, now);
  for (int i = 0; i < j.outN; i++) if (j.outIp[i] == gw && gw != me) { Mac mac = macOf(j.outMac[i]); if (validMac(mac)) { gateMac = mac; Dev& g = fullDev(mac, gw, ""); g.ip = gw; noteSeen(g, now); } }
  int td = ymd(), cnt = 0, total = 0;
  bool learning = dbEmptyAtBoot && now < 600000;
  for (auto& [m, d] : devs) {
    total++;
    if (online(d)) { cnt++; if (td) { if (d.onDay != td) { d.onDay = td; d.onToday = 0; } d.onToday += dt; d.onTotal += dt; } }
    else if (d.seenMs && (int32_t)(now - d.seenMs) > 86400000) { d.seenMs = d.nameTryMs = 0; d.nameTries = 0; d.down = d.up = -1; }   // немає понад добу: забуваємо, коли бачили, бо лічильник часу плати згодом піде по колу
    if (d.pt && now - d.pt > 86400000) d.pt = 0;
    if (d.newPending && !learning && (d.nick.length() || d.rname.length() || d.given.length() || d.host.length() || now - d.newAt > 90000)) {
      d.newPending = false;
      if (!d.trusted && online(d)) addEvent(EV_DEV, "Новий пристрій у мережі: " + dname(d) + (d.ip ? " (" + ipStr(d.ip) + ")" : "") + " · " + macTxt(d.mac));
    }
    if (learning) d.newPending = false;
  }
  if (dbEmptyAtBoot && !learning && !learningDone) { learningDone = true; addEvent(EV_DEV, "Плата вивчила мережу: знайдено " + String(total) + " пристроїв. Далі повідомлятиму про нові."); }
  if (td) { DayRec& r = dayRec(); if (cnt > r.maxDev) r.maxDev = cnt; HourRec& h = hourRec(); if (cnt > h.devs) h.devs = cnt; }
  scanStatus = (scanMode ? "Сканування мережі: " : "у мережі: ") + String(cnt) + (scanMode ? " у мережі" : "") + (scanMode && !lastSweepMs ? " (перший перебір триває)" : "");
  xSemaphoreGive(mx);
}
static void lanTask(void*) {
  uint32_t polledAt = 0, okAt = millis(), tickAt = millis() - 7000, namesAt = 0; int fails = 0;
  for (;;) {
    hbLan = millis();
    if (WiFi.status() != WL_CONNECTED || !(uint32_t)WiFi.localIP()) { polledAt = 0; fails = 0; okAt = millis(); vTaskDelay(pdMS_TO_TICKS(1000)); continue; }
    // список: сторінка відкрита — кожні 3 с, ні — раз на 15 с, після невдачі — за 5 с. Поки шукаємо самі — перевіряємо, чи не ожив роутер
    uint32_t now = millis(); bool watched = uiAt && (int32_t)(now - uiAt) < 10000;
    if (!polledAt || now - polledAt >= (scanMode ? (fails < 12 ? 15000 : 60000) : fails ? 5000 : watched ? 3000 : 15000)) {
      String err; bool was = scanMode, ok = pollClients(err); polledAt = millis() | 1;
      if (ok) { okAt = polledAt; fails = 0; }
      else {
        fails++; uint32_t quiet = millis() - okAt;
        xSemaphoreTake(mx, portMAX_DELAY);
        if (!scanMode && fails > 1 && (!listAt || quiet > 180000)) { scanMode = true; scanStart(); for (auto& [m, d] : devs) { d.iface = 0; d.signal = 0; d.down = d.up = -1; } }   // як під'єднаний і який сигнал — знав лише роутер
        if (listAt && quiet > 45000) { if (routerUp == 1) { routerUp = 0; addEvent(EV_ROUTER, "Немає зв'язку з роутером Starlink"); } for (auto& [m, d] : devs) if ((int32_t)(millis() - d.pt) > 45000) d.down = d.up = -1; }
        if (scanMode) routerStatus = "Роутер Starlink не віддає список (" + err + ") — шукаю пристрої скануванням мережі"; else if (listAt && quiet > 45000) routerStatus = "Роутер Starlink мовчить " + durTxt(quiet / 1000) + " — показую останній список";
        xSemaphoreGive(mx);
      }
      if (scanMode != was) { uint32_t dt = (millis() - tickAt) / 1000; tickAt = millis(); tick(dt); }   // тепер список веде хтось інший — перерахувати одразу
    }
    if (scanMode) scanStep(); else { listenNames(); vTaskDelay(pdMS_TO_TICKS(150)); }
    if (millis() - namesAt >= 1000) { namesAt = millis(); askNames(); }
    if (millis() - tickAt >= 10000) { uint32_t dt = (millis() - tickAt) / 1000; if (dt > 60) dt = 60; tickAt = millis(); tick(dt); }
  }
}
