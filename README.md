# Світло Волині

Застосунок для Android 8.0 і новіших версій. Показує графік погодинних відключень у Волинській області, повідомляє про зміни та перевіряє аварійні й ремонтні перерви за адресою.

[Сайт проєкту](https://svitlo-volyni.fearlesstanager32.chatgpt.site) · [Завантажити версію 1.0](https://github.com/stopl1fe/svitlo-volyni/releases/tag/v1.0) · [Telegram](https://t.me/svtilovolyni) · [Написати розробнику](https://t.me/svtilovolyni?direct)

## Як користуватися

1. Завантажте `Volyn-Svitlo-1.0.apk` із [релізу](https://github.com/stopl1fe/svitlo-volyni/releases/tag/v1.0) або [каналу в Telegram](https://t.me/svtilovolyni/6).
2. Звірте [контрольну суму файлу](https://svitlo-volyni.fearlesstanager32.chatgpt.site/#verify), відкрийте його й підтвердьте встановлення. Якщо надавали браузеру дозвіл на встановлення APK, його можна вимкнути.
3. Введіть населений пункт, вулицю та будинок або виберіть підчергу. Для відстеження аварій і ремонтів потрібна адреса.
4. Виберіть адреси для сповіщень і час нагадування. За бажанням додайте віджет на головний екран.

## Перевірка версії 1.0

Пакет `ua.volyn.svitlo` • versionCode `1` • [звіт VirusTotal](https://www.virustotal.com/gui/file/3bd56925380d35eb826429f7f40fc030fbc8dfc15f76da8b9da98d975d16bf31)

| Що перевірити | SHA-256 |
| --- | --- |
| Volyn-Svitlo-1.0.apk | `3bd56925380d35eb826429f7f40fc030fbc8dfc15f76da8b9da98d975d16bf31` |
| Сертифікат підпису | `6954da6b24be18b6d64892ddc35f95cae18eb62eb6d96069ae19e4fc96bb78fd` |

В Android SDK Build Tools підпис можна перевірити командою `apksigner verify --print-certs Volyn-Svitlo-1.0.apk`.

## Джерела та обмеження

Незалежний проєкт. Розробник не представляє ПрАТ «Волиньобленерго». Дані про перерви надходять із [сайту оператора](https://www.energy.volyn.ua/spozhyvacham/perervy-u-elektropostachanni/). Зображення графіків надає `api-voe-poweron.inneti.net`. Застосунок розпізнає кольори в таблиці графіка. Зміна формату джерела може вплинути на розпізнавання.

Фактичний час вимкнення й відновлення може відрізнятися від прогнозу. Для оновлення потрібне інтернет-з’єднання. Android може відкладати фонові перевірки під час енергозбереження.

## Приватність і дозволи

Під час перевірки адреси телефон передає населений пункт і вулицю на сайт оператора через HTTPS. Номер будинку звіряється локально. Можна користуватися лише підчергою. [Політика конфіденційності](https://svitlo-volyni.fearlesstanager32.chatgpt.site/privacy.html)

- INTERNET і ACCESS_NETWORK_STATE потрібні для отримання даних і перевірки доступності мережі.
- RECEIVE_BOOT_COMPLETED відновлює планування після перезапуску пристрою.
- POST_NOTIFICATIONS і SCHEDULE_EXACT_ALARM потрібні для сповіщень і точних нагадувань.

## Збірка з вихідного коду

Відкрийте кореневу папку в Android Studio або використайте PowerShell 7 у Windows із JDK 17, Android SDK Platform 36 і Build Tools 35.0.0. Встановіть змінні середовища `JAVA_HOME` та `ANDROID_HOME`.

```powershell
./build-apk.ps1
```

Скрипт збирає `build/Volyn-Svitlo.apk` і створює окремий тестовий ключ. Ця збірка має інший підпис і не встановлюється поверх релізної. Для тестування використовуйте емулятор або окремий пристрій.

### Перевірка нагадувань

Після збірки в PowerShell виконайте

```powershell
javac -encoding UTF-8 -cp build/classes.jar -d build tests/ScheduleAlarmCheck.java
java -cp "build;build/classes.jar" ua.volyn.svitlo.ScheduleAlarmCheck
```

У `tests/GridCheck.java` є перевірка розпізнавання графіка за PNG розміром 1750 × 2250. Для `tests/IncidentSampleCheck.java` потрібне середовище Android з реалізацією `android.text.Html`. Приклади адрес у тестах вигадані.

Якщо знайшли помилку, вкажіть версію Android, час події та очікуваний результат. Приховайте особисті дані на знімках екрана й не публікуйте домашню адресу в Issues.
