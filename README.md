# Starlink Monitor (Android)

Стан тарілки Starlink, швидкість, графіки, підключені пристрої (з роутера Starlink), контроль «чужих» пристроїв, статус і перемикання GPS.

Завантажити APK: https://github.com/Yompix/starlink-monitor/releases/latest/download/StarlinkMonitor.apk

Програма надсилає тарілці/роутеру лише три команди: `get_status` (1004), `wifi_get_clients` (3002) і — тільки після підтвердження — `dish_inhibit_gps` (2014).
