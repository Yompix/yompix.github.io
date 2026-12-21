#pragma once
// Різні плати — різні виводи. Решта програми однакова.
#if defined(CONFIG_IDF_TARGET_ESP32C3)
  // ESP32-C3 SuperMini: виводи 0–10, 20, 21. Лампочки на 3, 4, 5 (не «службові» виводи 2, 8, 9).
  #define BOARD_NAME   "ESP32-C3 SuperMini"
  #define OTA_FILE     "StarlinkMonitorESP-C3.bin"
  #define PIN_LED_NET  3
  #define PIN_LED_GPS  4
  #define PIN_LED_BRD  5
  #define PIN_ONBOARD  8      // синій світлодіод на платі, світиться при LOW
  #define ONBOARD_ON   LOW
  #define PIN_BOOT     9      // кнопка BOOT
  #define CORE_NET     0      // у C3 одне ядро
  #define CORE_APP     0
#else
  #define BOARD_NAME   "ESP32"
  #define OTA_FILE     "StarlinkMonitorESP.bin"
  #define PIN_LED_NET  25
  #define PIN_LED_GPS  26
  #define PIN_LED_BRD  27
  #define PIN_ONBOARD  2
  #define ONBOARD_ON   HIGH
  #define PIN_BOOT     0
  #define CORE_NET     0
  #define CORE_APP     1
#endif
static volatile bool ledsOff = false;   // «вимкнути всі лампочки»: світять лише підказки для кнопки BOOT
static inline void onboardLed(bool on, bool force = false) { if (ledsOff && !force) on = false; digitalWrite(PIN_ONBOARD, on ? ONBOARD_ON : !ONBOARD_ON); }
