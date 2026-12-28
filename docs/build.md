# Сборка, тесты, деплой

## Локально

- **Docker запущен**: без него не стартуют `:server:test` и `quarkusDev` (Postgres из Dev
  Services). Если демона нет, запусти `Start-Process "C:\Program Files\Docker\Docker\Docker Desktop.exe"`
  и дождись, пока ответит `docker info`.
- Тесты: `./gradlew :core:jvmTest :client:jvmTest :cli:test`, сервер — `:server:test --tests …`,
  приложение — `:app:compileKotlinWasmJs :app:compileAndroidMain`. Итог смотри по `BUILD`/`^e:` или по XML в
  `*/build/test-results`: с `-q` вывод пустой и при успехе, и когда тесты не запускались.
- Общий код `app` собирай под оба таргета: JVM ловит то, что wasm пропускает. Пример —
  `var paused` с `private set` рядом с `fun setPaused(…)`: «Platform declaration clash» только в
  `compileAndroidMain`.
- Сборка Android-модуля, APK и AGP — в `docs/android.md`.

## Jenkins

- Пуш в `main` = деплой: вебхук Gitea → Jenkins.
- **В Jenkins только core, client, cli** — внутри
  `docker buildx build --target test --output type=cacheonly .`: результат остаётся в кэше
  BuildKit без отдельного образа, чтобы тестовые сборки не заполняли SSD. `server:test`
  там не идёт (нужен Docker в Docker): серверные тесты гоняй локально перед пушем. Коммит без
  файлов из `COPY` в `Dockerfile` (доки, `docs/`) берёт сборку и тесты из кэша слоёв.
  Исключение — skill `gym` (`SKILL.md`, `body.md`, `catalog.md`): он открыт в `.dockerignore` и
  копируется в стадию `build`, потому что сервер отдаёт его агентам через MCP (ADR 0020), а CLI-тест
  сверяет пример плана. Правка skill пересобирает образ; новый файл методики добавь в
  `.dockerignore`, `server/build.gradle.kts` и темы `guide`.
- У `app` Android-таргет (`com.android.kotlin.multiplatform.library`), а в Docker-сборке SDK нет, и
  это нормально: AGP настраивает модуль без SDK, падает только Android-задача. Серверу и
  `server:appDist` нужен лишь wasm.
- Jenkins упал на `FROM eclipse-temurin` («failed to fetch anonymous token … network is
  unreachable», IPv6-адрес `auth.docker.io`) — это сеть хоста, а не код. Повторяй через «Build
  with Parameters» с `APK`: `changeset` берёт только коммиты с прошлой сборки, даже упавшей, и
  без галки повтор задеплоит сервер, а APK пропустит.
- Jenkins упал на `docker push localhost:5000/…` («server gave HTTP response to HTTPS client») —
  это настройка Docker на хосте, а не код: с 29.10 `localhost:5000` должен быть явно в
  `insecure-registries` файла `/etc/docker/daemon.json`. После правки — `systemctl reload docker`
  и повтор сборки с `APK`.

## Диагностика синхронизации

Логи `train.http` содержат метод, ресурс, операцию и статус. В `train.sync` для 409 и 423
есть тип и ID записи. Тела запросов и ключи в эти логи не попадают.

По умолчанию доступ к `/q/metrics` закрыт. Для сбора Prometheus сначала закрой этот путь
на внешнем прокси, затем задай `TRAIN_METRICS_POLICY=permit` во внутренней сети.
Счётчик `train_sync_total` учитывает исход обработки записи до фиксации транзакции.
Число операций за последний час по типу и исходу даёт запрос PromQL
`sum by (entity, result) (increase(train_sync_total[1h]))`.
Повторы имеют метку `retry`, конфликты версий — `conflict`, блокировки устройства — `locked`.
