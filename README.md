# TRIGGERLINE — Windows

Шутер от первого лица TRIGGERLINE (yompix) для Windows 10/11.

- `launcher/launcher.c` — запускатель. Вся игра (один файл `index.html`) лежит внутри exe. Он поднимает маленький
  сервер на 127.0.0.1 и открывает игру отдельным окном в Microsoft Edge (или Chrome) со своим профилем.
- `launcher/server.c` — этот сервер: отдаёт страницу игры и делает комнаты для игры по одной Wi-Fi
  (номер комнаты из 13 символов = адрес в сети + порт + секретный ключ). Пускает только свою страницу игры
  и только друзей из локальной сети с верным ключом; после 5 неверных ключей адрес блокируется на минуту.
- Без прав администратора, ничего не ставит в систему. Windows один раз спросит про доступ к сети при создании комнаты.
- Сборку делает GitHub Actions (`.github/workflows/build.yml`): mingw собирает exe, потом на Windows проверяются
  сервер и комнаты, делаются скриншоты игры в Edge, потом exe выкладывается в релиз `triggerline-windows`.

Скачать: https://github.com/Yompix/yompix.github.io/releases/download/triggerline-windows/TRIGGERLINE.exe
