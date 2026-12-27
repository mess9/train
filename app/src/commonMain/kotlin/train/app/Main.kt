package train.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.delay
import train.client.Link
import train.core.DEFAULT_TIMER_PRESETS
import train.core.TRAIN_VERSION
import train.core.parseTimerPresets
import train.core.presetText

@Composable
fun Root() {
    // Экранная клавиатура: весь экран — над ней, листы и прокрутка ведут себя как на меньшем экране
    var keyboard by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            keyboard = keyboardHeight()
            delay(120)
        }
    }
    Box(Modifier.fillMaxSize().background(C.Bg).padding(bottom = keyboard.dp)) {
        // Вторая вкладка ничего не пишет: сессию держит та, у которой замок
        if (lockState() == "busy") {
            LockBusy()
            return@Box
        }
        val scope = rememberCoroutineScope()
        val app = remember { AppState(scope).also { it.start() } }
        if (app.storageBlocked) {
            Txt(app.storageWarning.orEmpty(), T.h1, Modifier.padding(24.dp))
            return@Box
        }
        BackProvider(app.backLayers) {
            val focus = LocalFocusManager.current
            val keyboardController = LocalSoftwareKeyboardController.current
            BackLayer(enabled = keyboard > 0, priority = 10000) {
                keyboardController?.hide()
                focus.clearFocus(force = true)
            }
            if (app.key == null || app.session == null) {
                Connect(app)
                return@BackProvider
            }
            TimerSignals(app)
            val screen = app.screen
            // Состояние экранов в стеке (прокрутка, раскрытые карточки) живёт, пока экран в стеке:
            // вернулся с упражнения — тренировка на том же месте
            val saved = rememberSaveableStateHolder()
            val keys = app.stack.mapIndexed { i, sc -> "$i:$sc" }
            val seen = remember { mutableSetOf<String>() }
            LaunchedEffect(keys) {
                (seen - keys.toSet()).forEach(saved::removeState)
                seen.retainAll(keys.toSet())
                seen += keys
            }
            Column(Modifier.fillMaxSize()) {
                app.storageWarning?.let { Txt("$it Ошибок: ${app.storageErrors}", T.meta, Modifier.padding(12.dp)) }
                Box(Modifier.weight(1f).screenBackground(glow(screen))) {
                    saved.SaveableStateProvider(keys.last()) { when (screen) {
                        Screen.Home -> Home(app)
                        is Screen.PlanView -> PlanView(app, screen.id)
                        Screen.Workout -> WorkoutScreen(app)
                        is Screen.Exercise -> ExerciseScreen(app, screen.exerciseId)
                        Screen.Finish -> Finish(app)
                        Screen.History -> History(app)
                        is Screen.HistoryDetail -> HistoryDetail(app, screen.id)
                        Screen.Measurements -> Measurements(app)
                        Screen.PhotoCompare -> PhotoCompare(app)
                        Screen.Settings -> Settings(app)
                        Screen.Dumbbells -> DumbbellScreen(app)
                    } }
                }
                if (screen == Screen.Home || screen == Screen.History || screen is Screen.HistoryDetail || screen == Screen.Measurements) {
                    NavBar(app, screen)
                }
            }
            // Поверх всего, вместе с нижним меню: иначе тап мимо «В корзину» уводит на другой экран
            PhotoOverlays(app)
            if (app.homeTools) Sheet({ app.homeTools = false }) { ToolsSheet(app) }
            BackPriority(3000) { AskSheet(app) }
        }
    }
}

/**
 * Конец отдыха и ручного таймера — вибрация и звук. Здесь, а не на экране тренировки: сигнал
 * нужен и когда открыт экран упражнения.
 */
@Composable
private fun TimerSignals(app: AppState) {
    val restUntil = app.rest?.until
    LaunchedEffect(restUntil) { signalAt(app, restUntil) }
    val timerUntil = app.tools.timerUntil
    LaunchedEffect(timerUntil) { signalAt(app, timerUntil) }
    // Вне тренировки экран не держит никто: погас — телефон усыпит приложение вместе с сигналом
    val training = app.session?.active != null
    LaunchedEffect(timerUntil, training) {
        if (training) return@LaunchedEffect
        val left = timerUntil?.let { it - Clock.System.now() }
        if (left != null && left.isPositive()) {
            wake(true)
            delay(left)
        }
        wake(false)
    }
}

private suspend fun signalAt(app: AppState, at: Instant?) {
    val left = (at ?: return) - Clock.System.now()
    if (!left.isPositive()) return
    delay(left)
    // Настройку читаем в момент сигнала: выключил во время отдыха — не вибрирует
    if (app.vibration) buzz()
    beep(Signal.finish.random())
}

@Composable
private fun NavBar(app: AppState, screen: Screen) {
    Row(Modifier.fillMaxWidth().background(C.Bar).padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 10.dp)) {
        NavBtn(Icon.Home, "Главная", screen == Screen.Home) { app.root(Screen.Home) }
        NavBtn(Icon.History, "История", screen == Screen.History || screen is Screen.HistoryDetail) { app.root(Screen.History) }
        NavBtn(Icon.Ruler, "Замеры", screen == Screen.Measurements) { app.root(Screen.Measurements) }
    }
}

@Composable
private fun RowScope.NavBtn(icon: Icon, label: String, on: Boolean, onClick: () -> Unit) {
    val color = if (on) C.Lime else C.Muted
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(Round.M)).tap(onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Ico(icon, color = color)
        Txt(label, ts(12.sp, color))
    }
}

/** Связь и очередь — в шапке главной; тап ведёт в настройки. */
@Composable
fun StatusTags(app: AppState) {
    val n = app.session?.outbox?.size ?: 0
    val problem = linkText(app.link)
    if (n == 0 && problem == null && !app.paused && app.rejected == null) return
    Row(
        Modifier.padding(top = 10.dp).clip(RoundedCornerShape(Round.S)).tap { app.go(Screen.Settings) },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (problem != null) LateTag(problem)
        if (app.rejected != null) LateTag("запись отвергнута")
        if (app.paused) Tag("пауза отправки")
        if (n > 0) Tag("не отправлено: $n")
    }
}

@Composable
private fun LockBusy() {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Txt("Открыто в другой вкладке", T.title, align = TextAlign.Center)
        Gap(8.dp)
        Txt("Тренировку ведёт одна вкладка. Закройте лишнюю и обновите эту.", T.meta, align = TextAlign.Center)
        Gap(20.dp)
        Btn("Обновить", ::reload)
    }
}

@Composable
private fun Connect(app: AppState) {
    var key by remember { mutableStateOf(app.key.orEmpty()) }
    Page {
        Header("Тренировки", "Подключение")
        if (serverConfigurable) {
            Txt("Ссылку с ключом выдаёт `gym admin key` — вставьте её целиком: https://…/#key=…", T.meta.copy(color = C.Soft))
        } else {
            Txt("Ключ выдаёт `gym admin key` — вставьте его или откройте ссылку из QR-кода.", T.meta.copy(color = C.Soft))
        }
        Gap(16.dp)
        TextArea(key, { key = it }, if (serverConfigurable) "Ссылка с ключом" else "Ключ", singleLine = true, minHeight = 46.dp)
        Gap(12.dp)
        val error = app.connectError ?: if (app.key != null) linkText(app.link) else null
        if (error != null) {
            LateTag(error)
            Gap(12.dp)
        }
        val access = if (serverConfigurable) accessFields() else null
        if (!serverConfigurable && app.link == Link.ACCESS_LOGIN) {
            Btn("Войти в Cloudflare", ::openLogin, Modifier.fillMaxWidth(), Kind.Ghost)
            Gap(8.dp)
        }
        Btn(
            if (app.refreshing) "Подключаю…" else "Подключить",
            { access?.let { (id, secret) -> app.setAccess(id, secret) }; app.connect(key) },
            Modifier.fillMaxWidth(), enabled = !app.refreshing, big = true,
        )
    }
}

/**
 * Сервисный токен Cloudflare Access — у APK вместо входа через браузер (как у CLI).
 * Возвращает введённое: пара Client-Id и Secret; сохраняет вызывающий.
 */
@Composable
private fun accessFields(): Pair<String, String> {
    var id by remember { mutableStateOf(DeviceStorage.read(CF_ID_KEY).orEmpty()) }
    var secret by remember { mutableStateOf(DeviceStorage.read(CF_SECRET_KEY).orEmpty()) }
    Txt("Cloudflare Access — если сервер за ним: сервисный токен, как у CLI.", T.meta)
    Gap(8.dp)
    TextArea(id, { id = it }, "CF-Access-Client-Id", singleLine = true, minHeight = 46.dp)
    Gap(8.dp)
    TextArea(secret, { secret = it }, "CF-Access-Client-Secret", singleLine = true, minHeight = 46.dp)
    Gap(12.dp)
    return id to secret
}

/** Сверху — за чем заходят: отправка с часов, связь. Ключи и отладка — внизу, под раскрытием. */
@Composable
private fun Settings(app: AppState) {
    Page {
        BackLink("Назад", app::back)
        Txt("Настройки", T.h1)

        app.rejected?.let { r ->
            Section("Отвергнутая запись")
            Txt("Сервер ответил ${r.status}: ${r.message}. Пока запись в очереди, остальные не уходят.", T.meta.copy(color = C.Soft))
            Gap(10.dp)
            Btn("Убрать её из очереди", app::dropRejected, Modifier.fillMaxWidth(), Kind.Ghost)
        }

        if (healthSupported) HealthSection()

        Section("Связь")
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(app.cache.me?.let { me -> me.name?.let { "$it · ${me.email}" } ?: me.email } ?: "Пользователь неизвестен", T.strong)
                Txt("Связь: " + (linkText(app.link) ?: "есть"), T.meta)
                Txt("Не отправлено: ${app.session?.outbox?.size ?: 0}" + if (app.paused) " · отправка на паузе" else "", T.meta)
                app.cache.savedAt?.let { Txt("Данные с сервера: ${it.date().dayMonth()}, ${it.clock()}", T.meta) }
            }
        }
        if (!serverConfigurable && app.link == Link.ACCESS_LOGIN) {
            Gap(10.dp)
            Btn("Войти в Cloudflare", ::openLogin, Modifier.fillMaxWidth(), Kind.Ghost)
        }
        Gap(10.dp)
        Btn(if (app.refreshing) "Обновляю…" else "Обновить данные", { app.refresh() }, Modifier.fillMaxWidth(), Kind.Ghost, enabled = !app.refreshing)

        BatterySection(app)
        TimerPresets(app)
        ConnectionSection(app)

        Section("Версия")
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val mine = appBuild()
                val info = app.serverInfo
                if (serverConfigurable) {
                    // APK обновляется сам по себе, сборку PWA на сервере с ним не сравнить
                    Txt("Приложение: APK $mine", T.meta)
                } else {
                    // Версия проекта общая (ADR 0009): приложение с сервера той же сборки — та же версия с коммитом
                    val version = info?.takeIf { it.app == mine }?.version ?: TRAIN_VERSION
                    Txt("Приложение: $version · ${mine.take(8)}", T.meta)
                }
                Txt("Сервер: " + (info?.let { i -> listOfNotNull(i.version, i.build?.let { "сборка $it" }).joinToString(" · ") } ?: "нет данных"), T.meta)
                val served = info?.app
                if (!serverConfigurable && served != null && served != mine) {
                    Txt("На сервере приложение ${served.take(8)}. Закройте приложение и откройте снова.", T.meta.copy(color = C.Lime))
                }
            }
        }
    }
}

/** Что расходует батарею на тренировке — выключателями. Вибрация — в профиле, остальное — на этом телефоне. */
@Composable
private fun BatterySection(app: AppState) {
    Section("Экономия батареи")
    Txt("Выключи лишнее — телефон проживёт дольше.", T.meta)
    Gap(10.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val system = systemReducedMotion()
        CheckRow(
            "Анимации",
            if (system) "Выключены в настройках телефона" else "Блик на текущем упражнении, маятник секундомера, движение блинов",
            on = motionSwitch.on && !system,
            enabled = !system,
        ) { motionSwitch.toggle() }
        CheckRow(
            "Не гасить экран",
            if (screenSwitch.on) "На тренировке и пока идёт таймер" else "Экран гаснет сам. Погас — конец отдыха и таймера может не прозвучать",
            screenSwitch.on,
        ) { toggleScreenHold() }
        CheckRow(
            "Вибрация в конце отдыха",
            "И таймера — два коротких толчка. Звук будет и без неё" + if (tapHaptics) "" else ". На iPhone браузер не вибрирует",
            app.vibration,
        ) {
            val on = !app.vibration
            app.setVibration(on)
            // Показать, какой она будет: тап — жест пользователя, браузер разрешает вибрацию
            if (on) buzz()
        }
        if (tapHaptics) {
            CheckRow("Отклик на нажатия", "Короткий толчок на кнопках и оценках, у каждой оценки свой", hapticsSwitch.on) {
                hapticsSwitch.toggle()
                haptic(Haptic.Normal)
            }
        } else {
            CheckRow(
                "Отклик на нажатия",
                "Работает в приложении для Android. Браузеру короткие толчки на оценках система глушит",
                on = false,
                enabled = false,
            ) {}
        }
        app.profileError?.let { LateTag(it) }
    }
}

/** Ключ, токен и пауза отправки: нужны раз в полгода, поэтому свёрнуты. Есть что чинить — открыты сразу. */
@Composable
private fun ConnectionSection(app: AppState) {
    var open by remember { mutableStateOf(app.paused || app.link == Link.KEY_REJECTED || (serverConfigurable && app.link == Link.ACCESS_LOGIN)) }
    var key by remember { mutableStateOf("") }
    Gap(18.dp)
    Expander(if (serverConfigurable) "Сервер и ключи" else "Ключ", open, { open = !open }, T.sec)
    if (!open) return
    if (serverConfigurable) {
        Gap(4.dp)
        Txt("Сервер: " + serverOrigin().ifEmpty { "не задан" }, T.meta)
        Gap(10.dp)
        val access = accessFields()
        Btn("Сохранить токен", { app.setAccess(access.first, access.second); app.refresh() }, Modifier.fillMaxWidth(), Kind.Ghost)
        Gap(20.dp)
    }
    Txt(
        (if (serverConfigurable) "Ключ или ссылка с ключом: ссылка сменит и сервер. " else "") +
            "Новый ключ заменит текущий. Очередь привязана к пользователю: с ключом другого она не отправится.",
        T.meta,
    )
    Gap(10.dp)
    TextArea(key, { key = it }, "Новый ключ", singleLine = true, minHeight = 46.dp)
    app.connectError?.let {
        Gap(8.dp)
        LateTag(it)
    }
    Gap(10.dp)
    Btn("Сменить ключ", { app.connect(key); key = "" }, Modifier.fillMaxWidth(), Kind.Ghost, enabled = key.isNotBlank())
    Gap(20.dp)
    CheckRow("Пауза отправки", "Для проверки: отметки копятся в очереди и не уходят на сервер", app.paused) { app.pauseSending(!app.paused) }
}

/**
 * Health Connect → сервер (ADR 0015): «Отправить сейчас», доступ и итог последней отправки.
 * Итог пишет фоновая задача — перечитываем, пока экран открыт.
 */
@Composable
private fun HealthSection() {
    var state by remember { mutableStateOf<HealthState?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            state = healthState()
            delay(2000)
        }
    }
    Section("Данные с часов")
    val st = state
    if (st?.missing == true) Btn("Дать доступ", ::healthAsk, Modifier.fillMaxWidth())
    else Btn("Отправить сейчас", { healthSend() }, Modifier.fillMaxWidth())
    Gap(10.dp)
    st?.let {
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                it.lines.forEach { line -> Txt(line, T.meta) }
            }
        }
        Gap(10.dp)
        // Доступ не весь — что разрешено, всё равно уходит
        if (it.missing) {
            Btn("Отправить сейчас", { healthSend() }, Modifier.fillMaxWidth(), Kind.Ghost)
            Gap(10.dp)
        }
    }
    Txt(
        "Сон, шаги и пульс из Health Connect. Сами уходят раз в 8 часов и после тренировки. " +
            "Пульс тренировки будет, если запустить её на часах.",
        T.meta,
    )
}

/**
 * Времена на кнопках таймера. Правка — текстом, по одному на строку: так
 * быстрее, чем кнопками добавлять и убирать. Сохраняются по возрастанию в профиле на сервере.
 */
@Composable
private fun TimerPresets(app: AppState) {
    var text by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val own = app.cache.profile?.timerPresets.orEmpty().isNotEmpty()
    Section("Таймер")
    Txt("Времена на кнопках таймера — общие для всех устройств.", T.meta)
    Gap(10.dp)
    val editing = text
    if (editing == null) {
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Txt(app.timerPresets.joinToString(" · ") { presetText(it) }, T.strong)
                Txt(if (own) "Свои" else "По умолчанию", T.meta)
            }
        }
        Gap(10.dp)
        Btn("Изменить времена", { text = app.timerPresets.joinToString("\n") { presetText(it) }; error = null }, Modifier.fillMaxWidth(), Kind.Ghost)
    } else {
        Txt("По одному на строку: минуты:секунды или секунды — 1:10, 35, 5:00. Порядок любой: отсортируются сами.", T.meta)
        Gap(8.dp)
        TextArea(editing, { text = it; error = null }, "1:00", minHeight = 160.dp)
        error?.let {
            Gap(8.dp)
            LateTag(it)
        }
        Gap(10.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Отмена", { text = null }, Modifier.weight(1f), Kind.Ghost)
            Btn("Сохранить", {
                parseTimerPresets(editing).fold(
                    { app.setTimerPresets(if (it == DEFAULT_TIMER_PRESETS) emptyList() else it); text = null },
                    { error = it.message },
                )
            }, Modifier.weight(1f))
        }
        if (own) {
            Gap(8.dp)
            Btn("Вернуть по умолчанию", { app.setTimerPresets(emptyList()); text = null }, Modifier.fillMaxWidth(), Kind.Ghost)
        }
    }
}

@Composable
private fun CheckRow(title: String, sub: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Round.M)).background(C.Panel)
            .then(if (enabled) Modifier.tap(onClick) else Modifier.alpha(0.5f)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, T.strong)
            Txt(sub, T.meta)
        }
        Box(
            Modifier.size(22.dp).clip(RoundedCornerShape(Round.S))
                .then(if (on) Modifier.background(C.Lime) else Modifier.border(2.dp, C.Dash, RoundedCornerShape(Round.S))),
        )
    }
}
