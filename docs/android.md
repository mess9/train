# Android: APK, Health Connect, эмулятор

План переноса — `docs/PLAN-android.md`, почему один код с PWA — ADR 0016.

## Код

- `app/androidMain` — `actual` из `Platform.kt` (`Platform.android.kt`, `AndroidHost.kt`); модуль
  `android/` — вход, манифест, подпись.
- `AndroidHost.init` вызывается в `Application.onCreate`, до любого `DeviceStorage`: каталог хранилища
  задаёт он. Activity цепляется через `attach`: лаунчеры фото и «назад» регистрируются до `STARTED`.
- Сон, пульс, шаги из Health Connect шлёт на сервер APK (ADR 0015): `app/.../Health.android.kt`,
  экран — «Настройки» → «Данные с часов». Ночи и дни считает `core/.../Health.kt`, агенту —
  `gym health days` и раздел в `brief`.

## Сборка

- Модуль `android` включается, только если есть `ANDROID_HOME` или `local.properties`; в Jenkins
  его собирает только стадия `apk` в `Dockerfile` (там своё SDK).
- AGP 9 (Kotlin встроенный) объявлен в корне рядом с Kotlin-плагином: из одного
  `build.gradle.kts` модуля — «Could not create an instance of KotlinAndroidTarget». Quarkus — только
  в `server/build.gradle.kts`: в корне он поднимает JAXB до 4, и AGP падает на
  `javax/xml/bind/annotation/XmlSchema`.
- `./gradlew :android:assembleRelease` → `android/build/outputs/apk/release/`. Подпись —
  `train.signing.store`, `storePassword`, `keyAlias` (по умолчанию `train`), `keyPassword` в
  `~/.gradle/gradle.properties`; без них APK неподписанный и не ставится. Плавность мерить только
  на release. `assembleDebug` — `train.app.debug`, ставится рядом с боевой.
- **APK из Jenkins**: стадия `APK` идёт после деплоя и только при изменениях в коде APK (или с
  параметром `APK`). Она собирает `docker build --target apk-out --output type=local,dest=build/apk`
  и выкладывает релиз в Gitea с тегом versionName, оттуда его берёт Obtainium. Локально та же
  команда без `--secret` даёт `android-release-unsigned.apk`. В образе нет `.git`, поэтому
  `versionCode` и коммит передаются через `--build-arg TRAIN_VERSION_CODE/TRAIN_COMMIT`, иначе
  versionCode 1 и APK не встанет поверх установленного. Повтор упавшей сборки — в `docs/build.md`.

## Проверка на эмуляторе

- APK против `preview_start server` (`docs/preview.md`): `adb reverse tcp:7313 tcp:7313` и ссылка
  `http://127.0.0.1:7313/#key=dev-key`. На `10.0.2.2:7313` quarkusDev отвечает 400 (чужой
  `Host`), а HTTP без TLS разрешён только `localhost`/`127.0.0.1` (`network_security_config.xml`).
  `adb input text` кириллицу не вводит; `screencap` — 1080×2400, Read показывает уменьшенным.
- Health Connect выдаёт доступ, только если в манифесте есть экран «зачем данные»
  (`HealthRationaleActivity` и `activity-alias` для Android 14+). Проверка на эмуляторе
  `Medium_Phone_API_37.0`: «Настройки» → «Дать доступ» → два диалога, затем в
  `adb logcat | grep WM-` — `Worker result SUCCESS … HealthWorker`. Данных Health Connect там нет: «отправлено 0».

## Замер расхода на телефоне

- Боевое приложение не трогай: во временной копии репо release-сборка с `applicationIdSuffix = ".perf"`,
  подписью `debug` и `<profileable android:shell="true" />`; сервер — стенд e2e через `adb reverse`.
  Перед установкой спроси владельца, после замера — `adb uninstall` и `adb reverse --remove`.
- Кадры — `dumpsys gfxinfo <пакет> reset`, через 8 с `Total frames rendered`; процессор — разница
  `utime + stime` из `/proc/<pid>/stat` (тик — 10 мс), отдельно `surfaceflinger`. Нажатия — по
  `uiautomator dump`. На кабеле телефон заряжается, ток батареи не показателен.
- Экран 120 Гц: `animate*` и голый `withFrameMillis` дают 120 кадров/с. Ориентир на Galaxy S25, доля
  одного ядра: 120 кадров/с — около 50%, 15 — около 10%, без движения — 2%. Бесконечной анимации нужен
  свой предел кадров, а кадр должен читать только рисунок: чтение в композиции пересобирает экран.

## Выгрузки здоровья

Выгрузка Health Connect (zip с SQLite) — недоверенный файл: отдельная пустая папка, Python
`-I -X utf8` (`-I` игнорирует `PYTHONIOENCODING`). Личное из неё — только в scratchpad.
Сами выгрузки (Health Connect, архив Mi Fitness) хранятся в `import/health/` главной копии:
`/import/*/` в `.gitignore`, `import/` в `.dockerignore`. В worktree их нет. В архиве
Mi Fitness главное — `hlth_center_fitness_data.csv` (Key, Time, Value-JSON; `Sid` — браслет).
