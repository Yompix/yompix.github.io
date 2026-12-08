# Starlink Monitor (Android)

Стан тарілки Starlink, швидкість, графіки, підключені пристрої (з роутера Starlink), контроль «чужих» пристроїв, статус і перемикання GPS.

Android APK: https://github.com/Yompix/yompix.github.io/releases/download/starlink-monitor/StarlinkMonitor.apk

Windows: https://github.com/Yompix/yompix.github.io/releases/download/starlink-monitor/StarlinkMonitor.exe

Програма надсилає тарілці/роутеру лише три команди: `get_status` (1004), `wifi_get_clients` (3002) і — тільки після підтвердження — `dish_inhibit_gps` (2014).
