Исходник Fleshka-Mastera.exe — одна программа: находит флешку, берёт свежую версию с GitHub
(ветка master-usb), кладёт её на флешку и открывает окно с меню (внутри работают скрипты из MASTER).
Сборка: x86_64-w64-mingw32-windres app.rc -O coff -o app.res && x86_64-w64-mingw32-gcc -municode -mwindows -O2 -s master.c app.res -o Fleshka-Mastera.exe -lgdi32 -lgdiplus -lurlmon
MASTER\Fleshka-Mastera.new — та же программа: по ней старые флешки сами меняют exe на новый.
