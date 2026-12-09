# CLI: сбои, правки мимо CLI, скрипты

Читай, когда `gym` ведёт себя не так, как описано в `SKILL.md`, когда нужно то, чего CLI не умеет,
или когда пишешь скрипт поверх его вывода.

## Сборка CLI

- В `brief` нет раздела «сон и восстановление», `gym health` отвечает «no such command» — значит,
  `installDist` старше репо. Пересобери `./gradlew :cli:installDist`: без этого сон молча выпадает
  из разбора.
- Свежий `installDist` с новыми командами ходит в эндпоинты, которых на проде до деплоя
  нет (404). Такие команды проверяй на `preview_start server` (`docs/preview.md`).

## Аргументы и кодировки

- `java.exe` на Windows отдаёт `main` аргументы в cp1251: ✓ × → ♥ стали бы `?` без ошибки. `gym`
  берёт исходные через `GetCommandLineW` (`cli/.../WinArgs.kt`); если не вышло, в stderr будет
  предупреждение про каждый аргумент с «?». Видишь его — пиши значки словами или передавай через
  JSON-файл. Кириллица в аргументах доходит из PowerShell (`gym.bat`).
- Python в консоли: `PYTHONIOENCODING=utf-8`, иначе cp1251 падает на эмодзи из импорта.
  ID из `$(python …)` приходят с `\r` — цикл по ID веди внутри Python (`gym.bat` через
  `subprocess`).

## Чего CLI не умеет

`gym api METHOD путь [файл] [--sync]` — любой эндпоинт с ключом из конфига; путь — без ведущего `/`:
Git Bash превращает `/profile` в `C:/Program Files/Git/profile`, и сервер отвечает 404. Исправить подход:
`gym workout get <id> --json` → правка подхода в файле → `gym api PUT workouts/<id>/sets/<setId>
set.json --sync`; в корзину — `deleted: true` в тренировке (`workouts/<id>`); `DELETE` стирает
насовсем.

## Фото

Фото с телефона (≈1126×2000) Read не открывает — уменьши копию в scratchpad:
`ImageOps.exif_transpose`, `thumbnail((800, 800))`.
