# Проверка в браузере: превью, e2e, отладка

## Сервер превью

- `preview_start` `server` — порт 7313, ключ `dev-key`. База при каждом запуске пустая:
  упражнения и план заводи через API. JSON с кириллицей пиши в файл и шли через `curl --data @file`:
  из аргументов Git Bash кириллица приходит битой.
  Приложение само гасит и поднимает сервер (закрыли панель превью) — данные пропадают молча.
  Отдаёшь превью владельцу потыкать — сначала проверь, что данные на месте.
- Конфигурация `server` в `launch.json` собирает главную папку, а не worktree. Из worktree добавь
  свою временную запись (не коммитить): `cmd /c "set PORT=7314&& <worktree>\gradlew.bat -p
  <worktree> :server:quarkusDev -Ddebug=false"` — порт и отладчик 5005 не конфликтуют с главной.
- Сборка, пересобравшая jar `core` (`:core:jvmTest`, `:server:test`), ломает уже запущенный
  quarkusDev: на каждый запрос «Error restarting Quarkus … Invalid local file header signature»,
  сам он не оживает. Свой — перезапусти; чужой (другой сессии) не трогай, подними свой на 7314 той же записью.
- После правки `app` при запущенном сервере выполни `./gradlew :server:appDist`, затем перезагрузи
  страницу дважды (service worker).
- Замок тренировки (ADR 0007): второе устройство — это запросы с `X-Device` и
  `X-Device-Kind` (`take`, запись подхода — ждать `423`), ID браузера — `localStorage.device`.
  Без заголовка замок не проверяется — так пишут CLI и агент.

## Приложение в превью

- Открывай на `http://127.0.0.1:7313/#key=dev-key`: у `localhost` своё хранилище, там сессия
  от прошлой базы с неотправленным.
- Сессия от прошлой базы и на `127.0.0.1` («ключ другого пользователя», незакрытая тренировка):
  `localStorage.clear()` не хватит, приложение при выгрузке пишет её обратно. Очищай одним
  скриптом: `localStorage.clear(); Storage.prototype.setItem = () => {}; location.reload()`.
- «Открыто в другой вкладке», хотя вкладка одна: замок `active-workout` держит невидимый клиент
  (`await navigator.locks.query()` — чужой `clientId`), «Обновить» и переход не помогают. Открой
  на другом origin (`localhost` ↔ `127.0.0.1`) и очисти его хранилище тем же скриптом.
- Жесты скриптом: холст Compose в shadow root —
  `[...document.querySelectorAll('div')].find(d => d.shadowRoot).shadowRoot.querySelector('canvas')`,
  в него `PointerEvent` `pointerdown`/`pointermove`/`pointerup` (`pointerType: 'touch'`).
  Долгое нажатие — пауза ≥ 700 мс между `down` и первым `move`.
  Клик мышью из `computer` по `tap` срабатывает не всегда — такое касание надёжнее. Координаты
  `clientX/Y` — CSS-пиксели: точку со скриншота умножить на `innerWidth` / ширину кадра скриншота
  (в превью 1024 / 800). Ctrl+A в поле Compose текст не выделяет — стирай Backspace.
- Скрытая панель превью рисует ~3 кадра/с (на телефоне 60): рывок «на один кадр» в ней не
  виден. Сдвиг, который должен попасть в кадр вместе со сменой раскладки, делай в обычном состоянии
  синхронно, а не в `scope.launch { animatable.snapTo }`: корутина приходит кадром позже.
  `requestAnimationFrame` там почти стоит — жди появления DOM через `MutationObserver`.
- Свой жест внутри прокрутки (`Page`) после захвата поглощает **все** события пальца, и без
  сдвига тоже: на непоглощённом событии `verticalScroll` подхватывает жест и сразу едет на весь
  путь от первого касания. `detectDrag*` касания без сдвига пропускают — отсюда рывок списка на
  телефоне, который шлёт такие `pointermove`. В превью ловится `pointermove` с прежними координатами.

## e2e и доступность

- `npx playwright test` из `e2e/` запускай через PowerShell. В Git Bash `cd e2e` падает на хуке
  fnm («can't find the necessary environment variables»), команда после `&&` не идёт, а лог
  остаётся от прошлого прогона.
- e2e находит кнопку-пиктограмму по `contentDescription` (`aria-label`, в `lib.js` — `label`), а
  не по тексту. Без подписи кнопку не найдёт ни тест, ни TalkBack, ни будущий драйвер Android.
- Браузерный мост доступности Compose не стирает текст и `aria-label` удалённого потомка у
  нажимаемого узла: «Не удалось загрузить фото» висит в кнопке и после загрузки картинки, а
  `getByText(...).toHaveCount(0)` считает и такие узлы. Меняющийся текст выноси из `tap`-узла
  либо задавай подпись сам через `clearAndSetSemantics`/`contentDescription` (`PhotoCompare.CompareSlot`, `SetViews`).

## Wasm

- Ошибка Ktor JS при отключённой сети (`Fail to fetch`) может быть `Throwable`, а не
  `Exception`. В сетевом fallback перехватывай `Throwable`, а перед ним отдельно пробрасывай
  `CancellationException`. Необработанная ошибка из фонового `launch` может отменить UI scope:
  canvas застынет, дерево доступности останется от прошлого экрана. Проверка — старт целиком
  офлайн и отсутствие `pageerror` в браузерном тесте.
- Коллекции на Wasm строже JVM: запись `HashMap` (`for ((k, v) in map)`) бросает
  `ConcurrentModificationException`, если карту поменяли уже после того, как запись получена, —
  JVM это прощает. Цикл, пишущий в ту же карту, веди по снимку `map.map { it.key to it.value }`
  (`Gear.pack`). Падение в композиции гасит весь экран. Поэтому расчёты `core`, которые зовёт
  экран, гоняй и под Wasm. По умолчанию браузерные тесты выключены; для разового запуска создай
  `build/enable-wasm-tests.init.gradle`:
  ```groovy
  gradle.projectsEvaluated {
      gradle.rootProject.project(':core').tasks.named('wasmJsBrowserTest') {
          enabled = true
          useKarma { useChromeHeadless() }
      }
  }
  ```
  Затем `./gradlew :core:wasmJsBrowserTest --tests 'train.core.Gear*' --init-script build/enable-wasm-tests.init.gradle`.
  Фильтр включает методы, поэтому нужен `*` в конце: без него задача может закончиться успешно
  с пропуском всех тестов. Проверяй число реально выполненных тестов в `core/build/test-results/wasmJsBrowserTest`.
- Отладка на телефоне, когда превью не воспроизводит баг: временный `<pre>` поверх экрана из
  `js("…")`, кто пишет состояние — `Snapshot.registerGlobalWriteObserver` + `new Error().stack`.
  Имена функций в стеке есть только с `binaryenArgs.add("-g")` у задач `BinaryenExec` в
  `app/build.gradle.kts`; source map оптимизированной сборки покрывает лишь код проекта.
