// Пошук пристроїв у мережі без роутера Starlink — як у програмі на ПК:
//  • ARP-опитування всієї підмережі (хто відповів — той у мережі, видно MAC та IP);
//  • імена: DHCP-запити нових пристроїв (лише слухаємо, ніколи не відповідаємо), зворотний DNS роутера, mDNS (iPhone, Mac, Linux), NetBIOS (Windows).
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
static err_t arpReqCb(struct tcpip_api_call_data* c) {
  ArpJob* j = (ArpJob*)c; struct netif* nf = myNetif(j->me); if (!nf) return ERR_IF;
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
static String ipStr(uint32_t ipNet) { IPAddress a(ipNet); return a.toString(); }

// ---------- імена ----------
static String tidyName(String n) {
  n = clean(n, 60);
  if (n.endsWith(".")) n.remove(n.length() - 1);
  for (const char* suf : { ".local", ".lan", ".home", ".localdomain", ".domain" }) if (n.endsWith(suf)) { n.remove(n.length() - strlen(suf)); break; }
  if (n.endsWith(".in-addr.arpa") || n.indexOf("in-addr") >= 0) return "";
  if (n.length() > 40) n = n.substring(0, 40);
  return clean(n, 40);
}
static void setHost(uint32_t ipNet, const String& mac, const String& name) {   // під mx
  String n = tidyName(name); if (!n.length()) return;
  if (mac.length()) { auto it = devs.find(mac); if (it != devs.end()) { it->second.host = n; return; } }
  String ip = ipStr(ipNet);
  for (auto& [m, d] : devs) if (d.ip == ip && online(d)) { d.host = n; return; }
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
    if (type == 12) { size_t o2 = off; String target; if (dnsName(b, n, o2, target)) { uint32_t rip = revIp(rn); if (!rip) rip = ip ? ip : srcNet; xSemaphoreTake(mx, portMAX_DELAY); setHost(rip, "", target); xSemaphoreGive(mx); return; } }
    off += rl;
  }
}
static void parseNbReply(const uint8_t* b, size_t n, uint32_t srcNet) {
  if (n < 57 || !(b[2] & 0x80)) return; size_t off = 12 + 34 + 10; if (off + 1 > n) return; uint8_t cnt = b[off++];
  for (int i = 0; i < cnt && off + 18 <= n; i++, off += 18) {
    uint8_t suffix = b[off + 15]; uint16_t fl = (b[off + 16] << 8) | b[off + 17];
    if (suffix == 0 && !(fl & 0x8000)) { String nm; for (int k = 0; k < 15; k++) nm += (char)b[off + k]; nm.trim(); xSemaphoreTake(mx, portMAX_DELAY); setHost(srcNet, "", nm); xSemaphoreGive(mx); return; }
  }
}
// DHCP: нові пристрої кажуть своє ім'я, коли просять адресу. Плата лише читає.
static void parseDhcp(const uint8_t* b, size_t n) {
  if (n < 244 || b[0] != 1 || b[1] != 1 || b[2] != 6) return;
  if (!(b[236] == 99 && b[237] == 130 && b[238] == 83 && b[239] == 99)) return;
  String mac = macStr(b + 28); if (!validMac(mac)) return;
  String host; uint32_t reqIp = 0; memcpy(&reqIp, b + 12, 4);   // ciaddr
  size_t p = 240;
  while (p + 2 <= n) { uint8_t o = b[p]; if (o == 255) break; if (o == 0) { p++; continue; } uint8_t l = b[p + 1]; if (p + 2 + l > n) break;
    if (o == 12) { host = ""; for (int i = 0; i < l; i++) host += (char)b[p + 2 + i]; }
    if (o == 50 && l == 4) memcpy(&reqIp, b + p + 2, 4);
    p += 2 + l; }
  xSemaphoreTake(mx, portMAX_DELAY);
  Dev& d = getDev(mac); String h = tidyName(host); if (h.length()) d.host = h;
  if (reqIp) { uint32_t me = (uint32_t)WiFi.localIP(), mask = (uint32_t)WiFi.subnetMask(); if ((reqIp & mask) == (me & mask)) d.ip = ipStr(reqIp); }
  noteSeen(d); applyRemote(d);
  xSemaphoreGive(mx);
}

// ---------- задача сканування ----------
static uint32_t lastSweepMs = 0; static int lastSweepFound = 0;
static void lanTask(void*) {
  int dh = -1, qs = -1; uint8_t buf[600];
  uint32_t nextSweep = millis() + 8000, nextRefresh = 0, lastTick = millis();
  std::vector<uint32_t> queue; bool sweeping = false; int sweepFound = 0; uint16_t qid = 1;
  for (;;) {
    hbLan = millis();
    if (WiFi.status() != WL_CONNECTED) { vTaskDelay(pdMS_TO_TICKS(1000)); continue; }
    if (dh < 0) dh = udpOpen(67, true);
    if (qs < 0) qs = udpOpen(0, false);
    uint32_t me = (uint32_t)WiFi.localIP(), mask = (uint32_t)WiFi.subnetMask();
    if (!me) { vTaskDelay(pdMS_TO_TICKS(1000)); continue; }
    uint32_t meH = ntohl(me), maskH = ntohl(mask); if (maskH < 0xFFFFFF00) maskH = 0xFFFFFF00;   // більше ніж /24 не скануємо
    uint32_t netH = meH & maskH, bcH = netH | ~maskH;

    // 1) черга ARP-запитів: повний перебір раз на 2 хв, а між ними — лише ті, хто вже в мережі
    if (queue.empty()) {
      if (sweeping) { sweeping = false; lastSweepMs = millis(); lastSweepFound = sweepFound; }
      if ((int32_t)(millis() - nextSweep) >= 0) {
        for (uint32_t h = netH + 1; h < bcH; h++) if (h != meH) queue.push_back(htonl(h));
        sweeping = true; sweepFound = 0; nextSweep = millis() + 120000;
      } else if ((int32_t)(millis() - nextRefresh) >= 0) {
        xSemaphoreTake(mx, portMAX_DELAY);
        for (auto& [m, d] : devs) if (m != myMac && d.ip.length() && d.seenMs && millis() - d.seenMs < OFFLINE_MS + 120000) { IPAddress a; if (a.fromString(d.ip) && (ntohl((uint32_t)a) & maskH) == netH) queue.push_back((uint32_t)a); }
        xSemaphoreGive(mx);
        nextRefresh = millis() + 30000;
      }
    }
    if (!queue.empty()) {
      ArpJob j; j.me = me; while (j.n < 6 && !queue.empty()) { j.ips[j.n++] = queue.back(); queue.pop_back(); }
      tcpip_api_call(arpReqCb, &j.call);
    }
    // 2) поки чекаємо відповідей — слухаємо DHCP і відповіді про імена
    uint32_t w0 = millis();
    do {
      sockaddr_in from{}; socklen_t fl = sizeof from; int r;
      while (dh >= 0 && (r = recvfrom(dh, buf, sizeof buf, 0, (sockaddr*)&from, &fl)) > 0) { parseDhcp(buf, r); fl = sizeof from; }
      while (qs >= 0 && (r = recvfrom(qs, buf, sizeof buf, 0, (sockaddr*)&from, &fl)) > 0) {
        uint16_t sp = ntohs(from.sin_port);
        if (sp == 53 || sp == 5353) parseDnsReply(buf, r, from.sin_addr.s_addr); else if (sp == 137) parseNbReply(buf, r, from.sin_addr.s_addr);
        fl = sizeof from;
      }
      vTaskDelay(pdMS_TO_TICKS(40));
    } while (millis() - w0 < 380);
    // 3) читаємо таблицю ARP: усі, хто відповів
    { ArpJob j; j.me = me; tcpip_api_call(arpReadCb, &j.call);
      xSemaphoreTake(mx, portMAX_DELAY);
      for (int i = 0; i < j.outN; i++) {
        uint32_t ipH = ntohl(j.outIp[i]); if ((ipH & maskH) != netH || ipH == meH || ipH == bcH) continue;
        String mac = macStr(j.outMac[i]); if (!validMac(mac)) continue;
        bool known = devs.count(mac); Dev& d = getDev(mac); String ip = ipStr(j.outIp[i]);
        if (d.ip != ip) { d.ip = ip; if (!d.rname.length()) applyRemote(d); }
        if (!known || !d.seenMs || millis() - d.seenMs > 30000) sweepFound++;
        noteSeen(d); if (!known) applyRemote(d);
      }
      xSemaphoreGive(mx); }
    // 4) питаємо імена в тих, хто без імені (кожного не частіше ніж раз на 10 хв)
    { struct Q { uint32_t ip; } qq[3]; int nq = 0;
      xSemaphoreTake(mx, portMAX_DELAY);
      for (auto& [m, d] : devs) {
        if (nq >= 3) break;
        if (m == myMac || !online(d) || d.rname.length() || d.host.length() || !d.ip.length()) continue;
        if (d.nameTryMs && millis() - d.nameTryMs < (d.nameTries < 3 ? 120000UL : 600000UL)) continue;
        IPAddress a; if (!a.fromString(d.ip)) continue; d.nameTryMs = millis(); if (d.nameTries < 255) d.nameTries++; qq[nq++].ip = (uint32_t)a;
      }
      xSemaphoreGive(mx);
      uint32_t gw = (uint32_t)WiFi.gatewayIP();
      for (int i = 0; i < nq; i++) {
        uint8_t q[80]; size_t l;
        if (gw && gw != qq[i].ip) { l = ptrQuery(q, qq[i].ip, qid++, false); udpSend(qs, gw, 53, q, l); }   // роутер може знати ім'я з DHCP
        l = ptrQuery(q, qq[i].ip, 0, true); udpSend(qs, qq[i].ip, 5353, q, l);                                 // mDNS (iPhone, Mac, Linux, Windows 10+)
        l = nbstatQuery(q, qid++); udpSend(qs, qq[i].ip, 137, q, l);                                           // NetBIOS (Windows)
      }
    }
    // 5) раз на 10 с — облік часу в мережі, нові пристрої
    if (millis() - lastTick >= 10000) {
      uint32_t dt = (millis() - lastTick) / 1000; if (dt > 60) dt = 60; lastTick = millis();
      xSemaphoreTake(mx, portMAX_DELAY);
      Dev& self = getDev(myMac); self.ip = WiFi.localIP().toString(); self.newPending = false; noteSeen(self);
      int td = ymd(), cnt = 0, total = 0;
      bool learning = dbEmptyAtBoot && millis() < 600000;
      for (auto& [m, d] : devs) {
        total++;
        if (online(d)) { cnt++; if (td) { if (d.onDay != td) { d.onDay = td; d.onToday = 0; } d.onToday += dt; d.onTotal += dt; } }
        if (d.newPending && !learning && (d.nick.length() || d.rname.length() || d.host.length() || millis() - d.newAt > 90000)) {
          d.newPending = false;
          if (!d.trusted && online(d)) addEvent(EV_DEV, "Новий пристрій у мережі: " + dname(d) + (d.ip.length() ? " (" + d.ip + ")" : "") + " · " + d.mac);
        }
        if (learning) d.newPending = false;
      }
      if (dbEmptyAtBoot && !learning && !learningDone) { learningDone = true; addEvent(EV_DEV, "Плата вивчила мережу: знайдено " + String(total) + " пристроїв. Далі повідомлятиму про нові."); }
      if (td) { DayRec& r = dayRec(); if (cnt > r.maxDev) r.maxDev = cnt; HourRec& h = hourRec(); if (cnt > h.devs) h.devs = cnt; }
      scanStatus = "Сканування мережі: " + String(cnt) + " у мережі" + (lastSweepMs ? "" : " (перший перебір триває)");
      xSemaphoreGive(mx);
    }
  }
}
