// ---------- три лампочки, кнопка BOOT і сторож плати ----------
// Лампочка 1 — інтернет Starlink, 2 — GPS, 3 — плата працює чи зависла. Виводи — у board.h (ESP32: 25/26/27, C3 SuperMini: 3/4/5).
// Кожна лампочка: «+» через резистор 220–330 Ом до виводу, «−» до GND. Синій світлодіод на самій платі повторює лампочку 3.
#include <esp_task_wdt.h>
static const int LED_NET = PIN_LED_NET, LED_GPS = PIN_LED_GPS, LED_BRD = PIN_LED_BRD;
static volatile bool wipeReq = false;
enum LedMode : uint8_t { L_OFF, L_ON };
static volatile uint8_t ledMode[3] = { L_OFF, L_OFF, L_ON };
static const char* ledText[3] = { "", "", "" };

static uint32_t staleSec() {   // скільки секунд мовчить найповільніша частина програми
  // спершу читаємо позначки й лише потім час: інакше свіжіша позначка з іншого ядра дала б «мовчить 49 днів» і зайвий перезапуск
  uint32_t hs[3] = { hbNet, hbLan, hbSync }, hl = hbLoop, now = millis(), w = 0;
  for (uint32_t h : hs) if (h && now - h > w) w = now - h;
  if (hl && now - hl > 60000 && now - hl - 60000 > w) w = now - hl - 60000;   // вебсторінці даємо на хвилину більше (повільні відвідувачі)
  return w / 1000;
}
static void ledTask(void*) {
  for (int p : { LED_NET, LED_GPS, LED_BRD }) { pinMode(p, OUTPUT); digitalWrite(p, LOW); }
  esp_task_wdt_init(30, true);   // якщо плата намертво зависне на 30 с — апаратний перезапуск
  esp_task_wdt_add(nullptr);
  uint32_t holdFrom = 0, lastState = 0, ackUntil = 0, lastNet = 0, lastGps = 0, lastMem = 0, lowFrom = 0; bool resetDone = false, netSeen = false, gpsSeen = false;
  for (;;) {
    uint32_t t = millis();
    esp_task_wdt_reset();
    if (t - lastState > 500) {   // раз на пів секунди оновлюємо, що показувати
      lastState = t;
      bool wifi = WiFi.status() == WL_CONNECTED;
      if (xSemaphoreTake(mx, pdMS_TO_TICKS(50)) == pdTRUE) {
        const Snap& s = S;
        // лампочка 1 не блимає ніколи: є інтернет — горить, немає — не горить. Гасне після 10 секунд без інтернету, щоб не мигала від коротких збоїв
        bool net = wifi && s.dishOk && s.dis <= 1 && s.state == "Підключено" && !s.stowed && s.drop < 0.9f;
        if (net) { netSeen = true; lastNet = t; ledMode[0] = L_ON; ledText[0] = "горить: інтернет Starlink працює"; }
        else if (!netSeen || t - lastNet >= 10000) {
          netSeen = false; ledMode[0] = L_OFF;
          ledText[0] = !wifi ? "не горить: плата не підключена до Wi-Fi" : !s.dishOk ? "не горить: тарілка не відповідає"
            : s.dis > 1 ? "не горить: Starlink вимкнув обслуговування (підписка, акаунт або місце)"
            : s.stowed ? "не горить: тарілка складена, інтернету немає" : "не горить: тарілка на зв'язку, але інтернету немає (шукає супутники або перешкода)";
        }
        // лампочка 2 — так само: GPS ловить супутники — горить, інакше ні. Вимкнений GPS гасить її одразу, короткі збої до 10 секунд не помітні
        bool data = wifi && s.dishOk && s.gpsKnown;
        if (data && !s.gpsInhibit && s.gpsValid) { gpsSeen = true; lastGps = t; ledMode[1] = L_ON; ledText[1] = "горить: GPS увімкнений і ловить супутники"; }
        else if (!gpsSeen || t - lastGps >= 10000 || (data && s.gpsInhibit)) {
          gpsSeen = false; ledMode[1] = L_OFF;
          ledText[1] = !data ? "не горить: немає даних від тарілки" : s.gpsInhibit ? "не горить: GPS вимкнено, тарілка його ігнорує" : "не горить: GPS увімкнений, але не ловить (можливо, глушіння)";
        }
        xSemaphoreGive(mx);
      }
      server.upWatch(); uint32_t st = staleSec();
      if (st < 60) { ledMode[2] = L_ON; ledText[2] = "горить: плата працює нормально"; }
      else { ledMode[2] = L_OFF; ledText[2] = "не горить: частина програми не відповідає, плата скоро сама перезапуститься"; }
      if (st > 180) {   // щось зависло на 3 хвилини — зберігаємо, що можна, і перезапускаємось
        if (xSemaphoreTake(mx, pdMS_TO_TICKS(2000)) == pdTRUE) { addEvent(EV_ALERT, "Плата перезапускається сама: частина програми зависла"); xSemaphoreGive(mx); saveAll(); }
        delay(200); ESP.restart();
      }
      // пам'ять майже закінчилася й сама не звільняється — краще зберегти все й перезапуститися зараз, ніж зависнути потім
      if (t - lastMem > 5000) { lastMem = t; if (heap_caps_get_largest_free_block(MALLOC_CAP_8BIT) >= 8000) lowFrom = 0; else if (!lowFrom) lowFrom = t | 1; }
      if (lowFrom && t - lowFrom > 40000) {
        if (xSemaphoreTake(mx, pdMS_TO_TICKS(2000)) == pdTRUE) { addEvent(EV_ALERT, "Плата перезапускається сама: закінчилася пам'ять"); xSemaphoreGive(mx); saveAll(); }
        delay(200); ESP.restart();
      }
    }
    // кнопка BOOT: затиснути на 10 секунд, коли плата вже працює — повне скидання (стирає все, як після нової прошивки)
    bool down = digitalRead(PIN_BOOT) == LOW;
    if (down) { if (!holdFrom) holdFrom = t; if (!resetDone && t - holdFrom >= 10000) { resetDone = true; wipeReq = true; } }
    else { if (holdFrom && !resetDone && t - holdFrom >= 50 && t - holdFrom < 3000) { bootPressMs = t; ackUntil = t + 300; } holdFrom = 0; resetDone = false; }
    bool lv[3];
    if (holdFrom && !resetDone) { bool f = (t % 200) < 100; lv[0] = lv[1] = lv[2] = (t - holdFrom > 2000) && f; }   // тримаєте кнопку — усі три блимають
    else if (resetDone && holdFrom) { lv[0] = lv[1] = lv[2] = true; }                                           // готово — усі три горять, можна відпускати
    else if (ackUntil && ackUntil - t <= 300) lv[0] = lv[1] = lv[2] = true;   // коротке натискання BOOT прийнято — короткий спалах усіх трьох
    else if (ledsOff) lv[0] = lv[1] = lv[2] = false;   // вимкнено в налаштуваннях: темно, але кнопка BOOT показує свої підказки
    else for (int i = 0; i < 3; i++) lv[i] = ledMode[i] == L_ON;   // самі лампочки ніколи не блимають
    digitalWrite(LED_NET, lv[0]); digitalWrite(LED_GPS, lv[1]); digitalWrite(LED_BRD, lv[2]); onboardLed(lv[2], true);
    vTaskDelay(pdMS_TO_TICKS(25));
  }
}
static String ledsJson() {
  String o = "[";
  for (int i = 0; i < 3; i++) { if (i) o += ","; o += js(ledText[i]); }
  return o + "]";
}
