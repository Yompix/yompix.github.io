# Пацаны в ударе — Windows

Версия игры «Пацаны в ударе» (yompix) для Windows 10/11.

- `launcher/launcher.c` — маленькая программа-запускатель. Вся игра (один файл `index.html`) лежит внутри exe.
  При запуске она копируется в `%LOCALAPPDATA%\PatsanyVUdare\game\` и открывается отдельным окном в Microsoft Edge
  (или Chrome) со своим профилем, так что игра не трогает данные браузера игрока.
- Без прав администратора, без своих сетевых запросов, ничего не ставит в систему.
- Сборку делает GitHub Actions (`.github/workflows/build.yml`): mingw собирает exe, потом на Windows проверяется запуск
  и делаются скриншоты, потом exe выкладывается в релиз `patsany-windows`.

Скачать: https://github.com/Yompix/yompix.github.io/releases/download/patsany-windows/PatsanyVUdare.exe
