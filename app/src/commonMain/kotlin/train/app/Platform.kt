package train.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.HttpClient
import train.core.Storage

// То, чего нет в Compose. PWA — window.bridge из index.html и API браузера (wasmJsMain),
// Android — система (androidMain). Общий код зовёт только эти функции

/** `held` — замок `active-workout` у этой копии приложения, `busy` — у другой (вкладки браузера). */
expect fun lockState(): String

/** Не гасить экран — средствами системы. Общий код зовёт [wake]: он учитывает настройку. */
internal expect fun holdScreen(on: Boolean)

/** Сигнал конца отдыха: два толчка. */
expect fun buzz()

/** Отклик [h]: у PWA — толчки по его длительностям, у Android — свой эффект системы. Новый перебивает идущий. */
internal expect fun vibrate(h: Haptic)

/** Сыграть запись [clip] — имя из [Signal]. */
expect fun beep(clip: String)

/** Анимации выключены в самой системе. Общий код зовёт [reducedMotion]: он учитывает и настройку. */
internal expect fun systemReducedMotion(): Boolean

/** Клавиша плеера, который играет в фоне (Spotify, YouTube Music…). */
enum class MediaKey { Prev, PlayPause, Next }

/** Управлять чужим плеером можно: у APK — медиа-клавиши системы, у браузера такого нет. */
expect val mediaKeys: Boolean

/** Нажать [key] плеера, как кнопкой гарнитуры. */
expect fun mediaKey(key: MediaKey)

/** Сейчас что-то играет: показать «пауза», а не «играть». */
expect fun musicPlaying(): Boolean

/** Высота экранной клавиатуры в dp, 0 — её нет. */
expect fun keyboardHeight(): Int

/** Вход в Cloudflare Access (PWA — страница входа). У APK не зовётся: вместо входа — сервисный токен. */
expect fun openLogin()

/** Перезапустить приложение: новая сборка или сброс. */
expect fun reload()

/** Хеш сборки приложения, `dev` — локальная. Сравнивается с тем, что отдаёт сервер. */
expect fun appBuild(): String

/** Приложение сейчас на экране. */
expect fun pageVisible(): Boolean

/** Открыть камеру (`camera`) или галерею; результат — [photoState] и остальные `photo*`. Только из нажатия. */
expect fun pickPhoto(camera: Boolean)

/** `none`, `picking` (открыт выбор), `busy` (сжимается), `ready`, `error`. */
expect fun photoState(): String

/** Сжатый файл в base64. */
expect fun photoData(): String

expect fun photoType(): String

/** Когда снято, мс эпохи: с камеры — сейчас, из галереи — дата файла. */
expect fun photoTakenAt(): Double

expect fun photoMessage(): String

expect fun photoReset()

/** Системный выбор даты: `current`, `max` — `YYYY-MM-DD`. Выбранное — [takeDate]. Только из нажатия. */
expect fun pickDate(current: String, max: String)

/** Выбранная дата `YYYY-MM-DD` или пусто — ещё не выбрана. */
expect fun takeDate(): String

/** Хранилище телефона: запись синхронная — сессия на диске раньше, чем обновится экран (ADR 0007). */
expect object DeviceStorage : Storage

/** Адрес сервера без `/` на конце. PWA — откуда загружена страница, APK — из ссылки подключения. */
expect fun serverOrigin(): String

/**
 * Адрес сервера и сервисный токен Cloudflare Access задаёт пользователь: у APK их неоткуда взять.
 * У PWA адрес — страница, а Cloudflare пускает по куке после входа ([openLogin]).
 */
expect val serverConfigurable: Boolean

/** Вид устройства для замка тренировки: `apk` или `web` ([train.core.DEVICE_KIND_HEADER]). */
expect val deviceKind: String

/** HTTP-клиент без перехода по редиректам: редирект — вход Cloudflare Access (`Link.ACCESS_LOGIN`). */
expect fun httpClient(): HttpClient

/** Картинка из JPEG/PNG, уменьшенная до [max] px по длинной стороне: полный снимок в памяти не держим. */
expect fun decodeImage(bytes: ByteArray, max: Int = Int.MAX_VALUE): ImageBitmap

/** Дизеринг градиента: без него на тёмном видны ступени. */
expect fun androidx.compose.ui.graphics.Paint.dither()

/** Сон, пульс, шаги из Health Connect → сервер (ADR 0015): есть только у APK. */
expect val healthSupported: Boolean

/** Для настроек: [lines] — доступ и итог последней отправки, [missing] — не весь доступ выдан. */
data class HealthState(val lines: List<String>, val missing: Boolean)

expect suspend fun healthState(): HealthState

/** Спросить доступ к Health Connect. Только из нажатия. */
expect fun healthAsk()

/** Отправить сейчас; [afterWorkout] — и ещё раз позже: браслет отдаёт пульс тренировки не сразу. */
expect fun healthSend(afterWorkout: Boolean = false)

/** Сеть появилась. */
expect fun onOnline(action: () -> Unit)

/** Приложение вернулось на экран. */
expect fun onVisible(action: () -> Unit)

/**
 * Шаги «назад» системы: у PWA — история браузера (жест «назад» Android закрывает экран, а не
 * сайт), у Android — кнопка «назад». Глубина — номер экрана в стеке [AppState], 0 — главная.
 */
expect object BackStack {
    /** Глубина, на которой стоит система; 0 — если не знает. */
    fun depth(): Int

    /** Согласовать глубину экранов и временных слоёв. Собственные переходы не вызывают [onPop]. */
    fun sync(depth: Int)

    /** Пользователь изменил историю: кнопка/жест «назад», переход по истории браузера. */
    fun onPop(action: () -> Unit)
}

/**
 * Отклик на нажатие: толчок, мс — `on`, `pause`, второй `on2` (0 — одиночный). У разных мест чуть
 * разный, чтобы на ощупь отличать «нажал кнопку» от «отметил подход». Новый толчок перебивает
 * идущий. iPhone браузер не вибрирует.
 */
enum class Haptic(val on: Int, val pause: Int = 0, val on2: Int = 0) {
    /** Кнопка, пункт меню, вкладка. */
    Tick(8),

    /** Фокус в поле ввода. */
    Field(5),

    /** Оценки: лёгко — короткий, норма — дольше, тяжело — двойной. */
    Easy(12),
    Normal(24),
    Hard(18, 50, 18),

    /** Сердечко. */
    Like(10, 40, 22),
    Finish(16, 45, 36),

    /** «Завершить»: тяжёлая пластина дошла до упора. */
    Slam(45, 35, 20),

    /** Снята отметка подхода. */
    Undo(6, 30, 6),

    /** Закрыт проход круга или всё упражнение. */
    Pass(14, 60, 34),
}

/**
 * Отклик на нажатия вообще есть: у APK — да. У PWA нет: короткий `navigator.vibrate` Android
 * глушит, когда в системе выключена вибрация при касании, и браузеру это не обойти, — настройка
 * в PWA неактивна, с подсказкой про приложение.
 */
expect val tapHaptics: Boolean

/** Настройка этого телефона, а не профиля: включена, пока не выключили. */
class PhoneSwitch internal constructor(private val key: String) {
    var on by mutableStateOf(DeviceStorage.read(key) != "off")
        private set

    fun toggle() {
        on = !on
        DeviceStorage.write(key, if (on) "on" else "off")
    }
}

/** Отклик на нажатия. */
val hapticsSwitch = PhoneSwitch("haptics")

/** Украшающие анимации. */
val motionSwitch = PhoneSwitch("motion")

/** Держать экран включённым, пока идёт тренировка или таймер. */
val screenSwitch = PhoneSwitch("screen")

fun haptic(h: Haptic) {
    if (tapHaptics && hapticsSwitch.on) runCatching { vibrate(h) }
}

/** Меньше движения — выключили в приложении или в системе: украшающие анимации не играют. */
fun reducedMotion(): Boolean = !motionSwitch.on || systemReducedMotion()

private var wakeWanted = false

/** Не гасить экран: идёт тренировка или таймер. Выключено в настройках ([screenSwitch]) — гаснет сам. */
fun wake(on: Boolean) {
    wakeWanted = on
    holdScreen(on && screenSwitch.on)
}

/** Переключить удержание экрана — сразу, и посреди тренировки. */
fun toggleScreenHold() {
    screenSwitch.toggle()
    wake(wakeWanted)
}

/** Поставил сердечко — свой толчок, снял — обычный. */
fun likeHaptic(on: Boolean) = haptic(if (on) Haptic.Like else Haptic.Tick)
