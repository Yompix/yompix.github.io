Исходники Master.exe (окно программы) и Fleshka-Mastera.exe.
Сборка: x86_64-w64-mingw32-windres app.rc -O coff -o app.res && x86_64-w64-mingw32-gcc -municode -mwindows -O2 -s master.c app.res -o Master.exe -lgdi32 -lgdiplus
