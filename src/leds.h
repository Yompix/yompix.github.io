// ---------- три лампочки, кнопка BOOT і сторож плати ----------
// Лампочка 1 — інтернет Starlink, 2 — GPS, 3 — плата працює чи зависла. Виводи — у board.h (ESP32: 25/26/27, C3 SuperMini: 3/4/5).
// Кожна лампочка: «+» через резистор 220–330 Ом до виводу, «−» до GND. Синій світлодіод на самій платі повторює лампочку 3.
#include <esp_task_wdt.h>
static const int LED_NET = PIN_LED_NET, LED_GPS = PIN_LED_GPS, LED_BRD = PIN_LED_BRD;
static volatile bool wipeReq = false;
enum LedMode : uint8_t { L_OFF, L_ON, L_SLOW, L_FAST, L_BEAT };
static volatile uint8_t ledMode[3] = { L_OFF, L_OFF, L_BEAT };
static const char* ledText[3] = { "", "", "" };

static bool ledLevel(uint8_t m, uint32_t t) {
  switch (m) {
    case L_ON: return true;
    case L_SLOW: return (t % 2000) < 1000;            // раз на 2 секунди
    case L_FAST: return (t % 300) < 150;              // часто-часто
    case L_BEAT: return (t % 1000) < 80;              // короткий спалах щосекунди — «серце» плати
    default: return false;
  }
}
static uint32_t staleSec() {   // скільки секунд мовчить найповільніша частина програми
  uint32_t now = millis(), w = 0;
  for (uint32_t h : { (uint32_t)hbNet, (uint32_t)hbLan, (uint32_t)hbSync }) if (h && now - h > w) w = now - h;
  if (hbLoop && now - hbLoop > 420000 && now - hbLoop - 420000 > w) w = now - hbLoop - 420000;   // вебсторінці даємо більше часу (повільні клієнти)
  return w / 1000;
}
static void ledTask(void*) {
  for (int p : { LED_NET, LED_GPS, LED_BRD }) { pinMode(p, OUTPUT); digitalWrite(p, LOW); }
  esp_task_wdt_init(30, true);   // якщо плата намертво зависне на 30 с — апаратний перезапуск
  esp_task_wdt_add(nullptr);
  uint32_t holdFrom = 0, lastState = 0, ackUntil = 0, lastNet = 0; bool resetDone = false, netSeen = false;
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
        if (!wifi || !s.dishOk || !s.gpsKnown) { ledMode[1] = L_OFF; ledText[1] = "не горить: немає даних від тарілки"; }
        else if (s.gpsInhibit) { ledMode[1] = L_SLOW; ledText[1] = "повільно блимає: GPS вимкнено, тарілка його ігнорує"; }
        else if (s.gpsValid) { ledMode[1] = L_ON; ledText[1] = "горить: GPS увімкнений і ловить супутники"; }
        else { ledMode[1] = L_FAST; ledText[1] = "часто блимає: GPS увімкнений, але не ловить (можливо, глушіння)"; }
        xSemaphoreGive(mx);
      }
      uint32_t st = staleSec();
      if (st < 60) { ledMode[2] = L_BEAT; ledText[2] = "коротко спалахує щосекунди: плата працює нормально"; }
      else { ledMode[2] = L_FAST; ledText[2] = "часто блимає: частина програми не відповідає, плата скоро сама перезапуститься"; }
      if (st > 180) {   // щось зависло на 3 хвилини — зберігаємо, що можна, і перезапускаємось
        if (xSemaphoreTake(mx, pdMS_TO_TICKS(2000)) == pdTRUE) { addEvent(EV_ALERT, "Плата перезапускається сама: частина програми зависла"); xSemaphoreGive(mx); saveAll(); }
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
    else if ((int32_t)(ackUntil - t) > 0) lv[0] = lv[1] = lv[2] = true;   // коротке натискання BOOT прийнято — короткий спалах усіх трьох
    else if (ledsOff) lv[0] = lv[1] = lv[2] = false;   // вимкнено в налаштуваннях: темно, але кнопка BOOT показує свої підказки
    else for (int i = 0; i < 3; i++) lv[i] = ledLevel(ledMode[i], t);
    digitalWrite(LED_NET, lv[0]); digitalWrite(LED_GPS, lv[1]); digitalWrite(LED_BRD, lv[2]); onboardLed(lv[2], true);
    vTaskDelay(pdMS_TO_TICKS(25));
  }
}
static String ledsJson() {
  String o = "[";
  for (int i = 0; i < 3; i++) { if (i) o += ","; o += js(ledText[i]); }
  return o + "]";
}
