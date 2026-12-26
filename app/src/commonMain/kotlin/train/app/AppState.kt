package train.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.offsetAt
import kotlinx.serialization.Serializable
import train.client.ApiClient
import train.client.ApiException
import train.client.Link
import train.client.PutResult
import train.client.SendResult
import train.client.linkOf
import train.client.send
import train.client.sync.QueueState
import train.client.sync.QueueSynchronizer
import train.core.BlockRole
import train.core.Comparison
import train.core.DEVICE_APK
import train.core.DEVICE_HEADER
import train.core.DEVICE_KIND_HEADER
import train.core.DEVICE_WEB
import train.core.Exercise
import train.core.ExerciseBest
import train.core.LayoutBlock
import train.core.Me
import train.core.Measurement
import train.core.Plan
import train.core.PlanPut
import train.core.PlanStatus
import train.core.Profile
import train.core.Records
import train.core.ServerInfo
import train.core.Session
import train.core.SetFact
import train.core.StatsPeriod
import train.core.Workout
import train.core.WorkoutBars
import train.core.WorkoutLayout
import train.core.WorkoutVolume
import train.core.accepted
import train.core.bodyweightFor
import train.core.close
import train.core.conflict
import train.core.measure
import train.core.moveItem
import train.core.newId
import train.core.planStatus
import train.core.presets
import train.core.snapshot
import train.core.start
import train.core.taken
import train.core.unsentOf
import train.core.withCompletedWorkout

/** Экраны. Подключение и «открыто в другой вкладке» — не в стеке, их выбирает [App]. */
sealed interface Screen {
    data object Home : Screen

    data class PlanView(val id: Uuid) : Screen

    data object Workout : Screen

    data class Exercise(val exerciseId: Uuid) : Screen

    data object Finish : Screen

    data object History : Screen

    data class HistoryDetail(val id: Uuid) : Screen

    data object Measurements : Screen
    data object PhotoCompare : Screen

    data object Settings : Screen

    /** Гантельбилдер: сборка гантели из набора в профиле. */
    data object Dumbbells : Screen
}

/** Что телефон помнит с прошлой связи (ключ `cache`). Потерять не страшно — подтянется заново. */
@Serializable
data class Cache(
    val me: Me? = null,
    val plans: List<Plan> = emptyList(),
    val exercises: List<Exercise> = emptyList(),
    /** Последние подходы по каждому упражнению справочника. */
    val lastSets: List<SetFact> = emptyList(),
    val workouts: List<Workout> = emptyList(),
    val measurements: List<Measurement> = emptyList(),
    val savedAt: Instant? = null,
    /** Профиль — ради настроек телефона (вибрация); сам профиль правят через `gym profile`. */
    val profile: Profile? = null,
    val records: Records = Records(),
)

const val KEY_KEY = "key"
const val CACHE_KEY = "cache"
const val PAUSE_KEY = "pause"

/** Постоянный ID установки приложения — по нему сервер знает, какое устройство ведёт тренировку. */
const val DEVICE_KEY = "device"

/** Плашка «тренировку забрали» — до «Понятно», и после перезапуска тоже. */
const val TAKEN_KEY = "taken"

/**
 * Тренировку забрали на другом устройстве ([kind] — его вид, если известен); [lost] — сколько
 * неотправленных записей отсюда пропало.
 */
@Serializable
data class TakenNotice(val title: String, val lost: Int, val kind: String? = null)

/** Вопрос поверх экрана: забрать идущую тренировку или начать новую, пока идёт другая. */
sealed interface Ask {
    data class Take(val workout: Workout) : Ask

    data class Start(val plan: Plan?, val other: Workout) : Ask
}

/** Где идёт тренировка — для подписей «идёт в браузере». */
fun kindText(kind: String?): String = when (kind) {
    DEVICE_APK -> "в приложении"
    DEVICE_WEB -> "в браузере"
    else -> "на другом устройстве"
}

/** Адрес сервера и сервисный токен Cloudflare Access — только у APK ([serverConfigurable]). */
const val SERVER_KEY = "server"
const val CF_ID_KEY = "cf_client_id"
const val CF_SECRET_KEY = "cf_client_secret"

/** Ссылка `https://сервер/#key=…` из `gym admin key --qr` — адрес и ключ; просто ключ — адреса нет. */
fun parseKeyLink(text: String): Pair<String?, String> {
    val t = text.trim()
    val i = t.indexOf("#key=")
    if (i < 0) return null to t
    val origin = t.substring(0, i).trimEnd('/').takeIf { it.startsWith("http://") || it.startsWith("https://") }
    return origin to t.substring(i + "#key=".length).substringBefore('&').trim()
}

class AppState(private val scope: CoroutineScope) {
    private val storage = LocalStorage(DeviceStorage)
    val storageWarning get() = storage.warning
    val storageBlocked get() = storage.blocked
    val storageErrors get() = storage.errors
    private val http = httpClient()

    /** ID установки: создаётся один раз. Переустановка или очистка данных — новое устройство. */
    val deviceId: String = storage.read(DEVICE_KEY) ?: newId().toString().also { storage.write(DEVICE_KEY, it) }
    private val deviceHeaders = mapOf(DEVICE_HEADER to deviceId, DEVICE_KIND_HEADER to deviceKind)

    var key by mutableStateOf(storage.read(KEY_KEY))
        private set
    val api = ApiClient(http, serverOrigin(), key, deviceHeaders)

    /** Клиент с этим ключом: ответ точно относится к нему, даже если ключ тем временем сменили. */
    private fun client(k: String) = ApiClient(http, serverOrigin(), k, deviceHeaders)

    /** Ключ и его пользователь, подтверждённый `/me` в этом запуске: до этого очередь не уходит. */
    private var owner: Pair<String, Uuid>? = null

    var session by mutableStateOf(storage.session())
        private set
    private val data = AppCache(storage) { session }
    val cache get() = data.cache
    private fun saveCache(value: Cache) = data.saveCache(value)
    var link by mutableStateOf(Link.ONLINE)
        private set

    /** Сервер отверг первую запись очереди: дальше не шлём, пока её не убрать. */
    var rejected by mutableStateOf<SendResult.Rejected?>(null)
        private set
    var paused by mutableStateOf(storage.read(PAUSE_KEY) == "1")
        private set
    var refreshing by mutableStateOf(false)
        private set
    var connectError by mutableStateOf<String?>(null)
        private set

    /** Версия сервера и сборка приложения на нём — с последнего обновления данных, не в кэше. */
    var serverInfo by mutableStateOf<ServerInfo?>(null)
        private set

    private val clocks = WorkoutClocks(storage, session?.active != null)
    var rest by clocks::rest
    var tools by clocks::tools
    /** С какой сборки открыть гантельбилдер; экран забирает и обнуляет. */
    var builderPreset: BuilderPreset? = null
    /** Лист таймера и секундомера с главной: поверх нижнего меню, поэтому рисует его Main.kt. */
    var homeTools by mutableStateOf(false)
    /** Перестановка, чью плашку в отдыхе скрыли: упражнение и проход подхода перед ней. */
    var gearHidden by mutableStateOf<Pair<Uuid?, Int>?>(null)

    /** Однократный показ итогов после завершения на этом устройстве. */
    var pendingFinish: Uuid? = null

    /** Подход, отмеченный последним: (упражнение раскладки, номер). Держит строку в свёрнутой карточке. */
    var justRated by mutableStateOf<Pair<Uuid, Int>?>(null)

    private val navigation = AppNavigation {
        val finished = session?.workout?.active == false
        if (finished) leaveFinished(Screen.Home)
        finished
    }
    val stack get() = navigation.stack
    val screen get() = navigation.screen
    val backLayers get() = navigation.backLayers
    fun go(s: Screen) = navigation.go(s)
    fun replace(s: Screen) = navigation.replace(s)
    fun root(s: Screen) = navigation.root(s)
    fun back() = navigation.back()

    /** Состояние замеров переживает переход в историю, настройки и обратно. */
    var measurementPeriod by mutableStateOf(StatsPeriod.MONTH)
    val expandedMeasurements = mutableStateMapOf<String, Boolean>()

    /** Экранное «Готово» и системная «Назад» одинаково сохраняют завершённый факт. */
    fun leaveFinished(to: Screen) {
        val done = session?.workout?.takeIf { !it.active } ?: return
        rememberSessionRecords()
        act { close() }
        rememberWorkout(done)
        wake(false)
        root(to)
    }

    // Сессия: каждое действие сначала пишется в localStorage

    fun act(change: Session.() -> Session) {
        val s = session ?: return
        val next = s.change()
        if (next == s) return
        storage.saveSession(next)
        session = next
        poke()
    }

    fun startWorkout(plan: Plan?) {
        val s = session ?: return
        if (s.active != null) {
            go(Screen.Workout)
            return
        }
        val layout = plan?.body?.snapshot(::exercise)
            ?: WorkoutLayout(listOf(LayoutBlock(newId(), BlockRole.MAIN, "Тренировка", emptyList())))
        val ids = layout.blocks.flatMap { b -> b.items.map { it.exerciseId } }.toSet()
        val exercises = cache.exercises.filter { it.id in ids }
        val previous = cache.lastSets.filter { it.exerciseId in ids }
        val now = Clock.System.now()
        // Смещение пояса телефона: по нему сервер считает день тренировки
        act { start(plan, layout, exercises, previous, now, TimeZone.currentSystemDefault().offsetAt(now), records = cache.records) }
        session?.workout?.id?.let { loadWorkoutRecords(it) }
        rest = null
        wake(true)
        // На тренировке «назад» ведёт на главную, а не в план; шаг истории есть и без плана
        root(Screen.Workout)
    }

    // Замок тренировки: её ведёт одно устройство (ADR 0007)

    var ask by mutableStateOf<Ask?>(null)
    var takenNotice by mutableStateOf(storage.decode(TAKEN_KEY, TakenNotice.serializer()))
        private set
    var taking by mutableStateOf(false)
        private set
    var takeError by mutableStateOf<String?>(null)

    /** Сколько раз забирали тренировку сюда: обновление, начатое раньше, не видит своего устройства. */
    private var takes = 0

    /** Идущие тренировки, которых нет в этом телефоне: их ведёт другое устройство, можно забрать. */
    val elsewhere: List<Workout> get() = cache.workouts.filter { it.active && it.id != session?.workout?.id }

    /** «Начать тренировку»: идёт другая на другом устройстве — сначала спросить. */
    fun requestStart(plan: Plan?) {
        val other = elsewhere.takeIf { session?.active == null }?.firstOrNull()
        if (other == null) startWorkout(plan) else {
            takeError = null
            ask = Ask.Start(plan, other)
        }
    }

    fun requestTake(w: Workout) {
        takeError = null
        ask = Ask.Take(w)
    }

    fun dismissTaken() {
        takenNotice = null
        storage.remove(TAKEN_KEY)
    }

    /**
     * Забрать идущую тренировку: дальше её ведёт этот телефон, прежнее устройство получит `423`.
     * Только по сети — замок держит сервер. Своё неотправленное по ней, если было, устарело.
     */
    fun takeWorkout(id: Uuid) {
        val k = key ?: return
        if (taking || session?.active != null) return
        taking = true
        takeError = null
        scope.launch {
            try {
                val c = client(k)
                val d = c.takeWorkout(id)
                val ids = d.workout.layout.blocks.flatMap { b -> b.items.map { it.exerciseId } }.toSet() + d.sets.map { it.exerciseId }
                val previous = runCatching { c.lastSets(ids, exclude = id) }
                    .getOrElse { cache.lastSets.filter { it.exerciseId in ids && it.workoutId != id } }
                val records = data.fetchRecords(c, id)
                val s = session
                if (key != k || s == null || s.active != null) return@launch
                takes++
                val next = s.taken(id).copy(workout = d.workout, sets = d.sets, exercises = cache.exercises.filter { it.id in ids }, previous = previous, records = records)
                storage.saveSession(next)
                session = next
                data.remember(d.workout)
                ask = null
                rest = null
                wake(true)
                root(Screen.Workout)
            } catch (e: Throwable) {
                if (key != k) return@launch
                takeError = when {
                    e is ApiException && e.status == 409 -> "Тренировка уже завершена"
                    e is ApiException && e.status == 404 -> "Тренировки больше нет"
                    else -> {
                        link = linkOf(e)
                        if (link == Link.ONLINE) "Сервер не отдал тренировку: ${e.message.orEmpty()}" else "Нет связи с сервером — забрать можно только онлайн"
                    }
                }
                if (e is ApiException && (e.status == 404 || e.status == 409)) refresh()
            } finally {
                taking = false
            }
        }
    }

    /**
     * Тренировку забрали на другом устройстве: она уходит из телефона вместе с неотправленным —
     * сервер его уже не примет. Плашка на главной объясняет, что произошло. [server] — версия
     * сервера, если её удалось получить: кто ведёт теперь — в подписи и в строке «Забрать».
     */
    private fun onTaken(workoutId: Uuid, server: Workout?) {
        val s = session ?: return
        val w = s.workout?.takeIf { it.id == workoutId }
        val lost = s.unsentOf(workoutId)
        if (w == null && lost == 0) return
        val title = workoutTitle(w ?: cache.workouts.firstOrNull { it.id == workoutId })
        act { taken(workoutId) }
        server?.let(data::remember)
        val notice = TakenNotice(title, lost, server?.deviceKind)
        takenNotice = notice
        storage.encode(TAKEN_KEY, TakenNotice.serializer(), notice)
        if (w != null) {
            rest = null
            wake(false)
            if (stack.any { it == Screen.Workout || it == Screen.Finish }) root(Screen.Home)
        }
    }

    fun exercise(id: Uuid): Exercise? = session?.exercise(id) ?: cache.exercises.firstOrNull { it.id == id }

    /** Кубки производятся из факта и сохранённого прошлого, отдельно не записываются. */
    val workoutRecords: Map<Uuid, ExerciseBest> get() {
        val s = session ?: return emptyMap()
        val w = s.workout ?: return emptyMap()
        return train.core.setRecords(s.sets, (cache.exercises + s.exercises).associateBy { it.id },
            bodyweightFor(w, cache.measurements), (s.records ?: cache.records).without(w.id))
    }

    private fun loadWorkoutRecords(id: Uuid) {
        val k = key ?: return
        scope.launch {
            val best = data.fetchRecords(client(k), id)
            if (key == k && session?.workout?.id == id) act { copy(records = best) }
        }
    }

    /** Закрытый локальный факт — уже прошлое для следующей тренировки, даже без сети. */
    fun rememberSessionRecords() {
        val s = session ?: return
        val w = s.workout ?: return
        val records = (s.records ?: cache.records).without(w.id).withCompletedWorkout(
            w, s.sets, (cache.exercises + s.exercises).associateBy { it.id }, cache.measurements,
        )
        saveCache(cache.copy(records = records))
    }

    fun plan(id: Uuid?): Plan? = id?.let { pid -> cache.plans.firstOrNull { it.id == pid } }

    /**
     * Состояние плана с учётом тренировок на этом устройстве: отметку «начат» план получает от сервера
     * только при следующем обновлении, а сделанным он должен стать сразу, в том числе без связи.
     */
    fun planStatus(p: Plan, today: LocalDate = today()): PlanStatus {
        val own = (listOfNotNull(session?.workout) + cache.workouts).firstOrNull { it.planId == p.id && !it.deleted }
        return planStatus(p.date, p.startedAt ?: own?.startedAt, today)
    }

    fun workoutTitle(w: Workout?): String = plan(w?.planId)?.title ?: "Тренировка"

    // Подключение

    /** Ключ или ссылка `…/#key=…`. У APK ссылка задаёт и сервер; у PWA сервер — страница, адрес из ссылки не нужен. */
    fun connect(newKey: String) {
        val (linkOrigin, k) = parseKeyLink(newKey)
        if (k.isEmpty()) return
        val origin = (if (serverConfigurable) linkOrigin else null) ?: serverOrigin()
        if (origin.isEmpty()) {
            connectError = "Нужна ссылка с адресом сервера: https://…/#key=…"
            return
        }
        connectError = null
        scope.launch {
            // Общий клиент не трогаем, пока ключ не проверен
            val me = runCatching { ApiClient(http, origin, k).me() }.getOrElse { e ->
                link = linkOf(e)
                connectError = linkText(link) ?: (e.message ?: "ошибка")
                return@launch
            }
            if (serverConfigurable) storage.write(SERVER_KEY, origin)
            api.baseUrl = origin
            storage.write(KEY_KEY, k)
            key = k
            api.key = k
            adopt(me, k)
            refresh()
        }
    }

    /** Очередь привязана к пользователю: чужой ключ ничего из неё не отправит (ADR 0008). */
    private fun adopt(me: Me, k: String) {
        val s = session
        when {
            s == null || (s.userId != me.userId && s.workout == null && s.outbox.size == 0) -> {
                val fresh = Session(me.userId)
                storage.saveSession(fresh)
                session = fresh
                link = Link.ONLINE
            }
            s.userId != me.userId -> link = Link.OTHER_USER
            else -> if (link == Link.OTHER_USER) link = Link.ONLINE
        }
        saveCache(cache.copy(me = me))
        owner = k to me.userId
        poke()
    }

    /** Сервисный токен Cloudflare Access (APK): пусто — без токена. Действует со следующего запроса. */
    fun setAccess(id: String, secret: String) {
        listOf(CF_ID_KEY to id, CF_SECRET_KEY to secret).forEach { (name, v) ->
            if (v.isBlank()) storage.remove(name) else storage.write(name, v.trim())
        }
    }

    fun forgetKey() {
        storage.remove(KEY_KEY)
        key = null
        api.key = null
        owner = null
    }

    // Справочные данные с сервера

    private var lastRefresh: Instant? = null

    fun refresh(force: Boolean = true) {
        val k = key
        if (k == null || refreshing) return
        val now = Clock.System.now()
        if (!force && lastRefresh?.let { now - it < 30.seconds } == true) return
        lastRefresh = now
        refreshing = true
        val gen = takes
        scope.launch {
            try {
                val c = client(k)
                val me = c.me()
                // Ключ сменили, пока шёл запрос, — ответ про другого пользователя
                if (key != k) return@launch
                adopt(me, k)
                serverInfo = runCatching { c.info() }.getOrNull() ?: serverInfo
                val downloaded = data.download(c, me, now)
                if (key != k) return@launch
                // Тренировку этого телефона на сервере ведёт другое устройство — её забрали
                val mine = session?.workout
                downloaded.workouts.firstOrNull { it.id == mine?.id }?.takeIf { it.device != null && it.device != deviceId && gen == takes }
                    ?.let { onTaken(it.id, it) }
                saveCache(data.withUnsent(downloaded))
                session?.takeIf { it.records == null }?.workout?.id?.let { loadWorkoutRecords(it) }
                if (link != Link.OTHER_USER) link = Link.ONLINE
                poke()
            } catch (e: Throwable) {
                link = linkOf(e)
                if (link == Link.ONLINE) link = Link.SERVER_ERROR
            } finally {
                refreshing = false
            }
        }
    }

    /** Вибрация в конце отдыха и таймера (`Profile.vibration`, по умолчанию выключена). */
    val vibration get() = cache.profile?.vibration == true

    /** Не сохранилась настройка профиля — почему. */
    var profileError by mutableStateOf<String?>(null)
        private set

    /** Включить или выключить вибрацию. */
    fun setVibration(on: Boolean) = updateProfile { it.copy(vibration = on) }

    /** Пресеты таймера, секунды по возрастанию: свои из профиля или по умолчанию. */
    val timerPresets: List<Int> get() = cache.profile.presets

    /** Свои пресеты таймера, уже разобранные и отсортированные; пусто — вернуть по умолчанию. */
    fun setTimerPresets(sec: List<Int>) = updateProfile { it.copy(timerPresets = sec) }

    /** Рост, см: агент видит его рядом с весом тела. `null` — стереть. */
    fun setHeight(cm: Double?) = updateProfile { it.copy(heightCm = cm) }

    /** Дата рождения: возраст для процента жира по складкам. */
    fun setBirthDate(date: LocalDate?) = updateProfile { it.copy(birthDate = date) }

    /**
     * Поменять профиль: сразу на экране, потом на сервере. Профиль меняется целиком, поэтому
     * сначала свежая его версия — имя и оборудование из `gym profile` не затираются. Сервер не
     * принял — настройка возвращается.
     */
    private fun updateProfile(change: (Profile) -> Profile) {
        val k = key ?: return
        val before = cache.profile
        profileError = null
        saveCache(cache.copy(profile = change(before ?: Profile())))
        scope.launch {
            try {
                val c = client(k)
                val saved = c.putProfile(change(c.profile()))
                if (key == k) saveCache(cache.copy(profile = saved))
            } catch (e: Throwable) {
                if (key != k) return@launch
                saveCache(cache.copy(profile = before))
                profileError = "Не сохранилось: " + (linkText(linkOf(e)) ?: e.message ?: "ошибка сервера")
            }
        }
    }

    /** Не сохранился новый порядок упражнений в плане — почему. Экран плана гасит при уходе. */
    var planError by mutableStateOf<String?>(null)

    /** Планы, чей порядок сейчас уходит на сервер, и их версия до правок телефона. */
    private val planSaves = HashMap<Uuid, Plan>()

    private fun putPlanCache(p: Plan) = saveCache(cache.copy(plans = cache.plans.map { if (it.id == p.id) p else it }))

    /**
     * Переставить упражнение в блоке плана: сразу на экране, потом новой версией на сервере.
     * В кэше `version` — версия сервера, от неё и идёт правка. Перестановки подряд уходят по
     * одной: пока ждём ответа, следующая копится в кэше и уходит поверх принятой версии.
     */
    fun movePlanItem(planId: Uuid, blockId: Uuid, from: Int, to: Int) {
        val k = key ?: return
        val plan = plan(planId) ?: return
        val body = plan.body.moveItem(blockId, from, to)
        if (body == plan.body) return
        planError = null
        putPlanCache(plan.copy(body = body))
        if (planId in planSaves) return
        planSaves[planId] = plan
        scope.launch { savePlan(planId, k) }
    }

    /**
     * Отправлять порядок, пока кэш не совпадёт с принятым. Агент успел поменять план — берём его
     * версию, порядок не сохраняется. Нет связи — план возвращается к версии сервера.
     */
    private suspend fun savePlan(id: Uuid, k: String) {
        try {
            while (true) {
                val p = plan(id) ?: return
                val r = client(k).putPlan(id, PlanPut(p.date, p.title, p.body, baseVersion = p.version))
                if (key != k) return
                when (r) {
                    is PutResult.Accepted -> {
                        planSaves[id] = r.record
                        val now = plan(id) ?: return
                        if (now.body == r.record.body) return putPlanCache(r.record)
                        // Пока шёл запрос, переставили ещё — та же правка поверх новой версии
                        putPlanCache(r.record.copy(body = now.body))
                    }
                    is PutResult.Conflict -> {
                        putPlanCache(r.current)
                        planError = if (r.current.startedAt != null) "План уже начат — порядок не меняется"
                        else "Агент успел поправить план — порядок не сохранён, вот новая версия"
                        return
                    }
                }
            }
        } catch (e: Throwable) {
            if (key != k) return
            planSaves[id]?.let(::putPlanCache)
            planError = "Порядок не сохранился: " + (linkText(linkOf(e)) ?: e.message ?: "ошибка сервера")
        } finally {
            planSaves.remove(id)
        }
    }

    /** Замер виден в «Раньше» сразу, ещё до отправки; исправленный заменяет прежний. */
    fun rememberMeasurements(ms: List<Measurement>) {
        val ids = ms.map { it.id }.toSet()
        saveCache(cache.copy(measurements = ms + cache.measurements.filterNot { it.id in ids }))
    }

    /** Замер — в очередь и сразу на экран. */
    fun saveMeasurements(ms: List<Measurement>) {
        if (ms.isEmpty()) return
        act { ms.fold(this) { s, m -> s.measure(m) } }
        rememberMeasurements(ms)
    }

    /** Закрытая тренировка — в историю до следующего обновления. */
    fun rememberWorkout(w: Workout) = saveCache(cache.copy(workouts = listOf(w) + cache.workouts.filterNot { it.id == w.id }))

    // Отправка очереди

    private val queueSync = QueueSynchronizer(
        state = { QueueState(key, session?.userId, session?.outbox?.next(), owner, paused, rejected != null) },
        identify = { client(it).me() },
        send = { k, pending -> client(k).send(pending) },
        onOwner = ::adopt,
        onLink = { link = it },
        onResult = { k, pending, result ->
            when (result) {
                is SendResult.Accepted -> {
                    act { accepted(pending, result.server) }
                    data.remember(result.server)
                    link = Link.ONLINE
                }
                is SendResult.Conflict -> {
                    act { conflict(result.server, result.serverOp) }
                    data.remember(result.server)
                    link = Link.ONLINE
                }
                is SendResult.Rejected -> {
                    rejected = result
                    link = Link.ONLINE
                }
                is SendResult.Taken -> {
                    // Имя устройства необязательно; отмена запроса должна остановить корутину.
                    val server = try {
                        client(k).workout(result.workoutId).workout
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                    if (key == k) {
                        onTaken(result.workoutId, server)
                        link = Link.ONLINE
                    }
                }
                is SendResult.Failed -> Unit // Повтор и состояние связи обрабатывает отправитель.
            }
        },
    )

    fun poke() {
        queueSync.poke()
    }

    fun pauseSending(on: Boolean) {
        paused = on
        storage.write(PAUSE_KEY, if (on) "1" else "0")
        poke()
    }

    /** Убрать из очереди запись, которую сервер отверг: иначе за ней встанет всё остальное. */
    fun dropRejected() {
        if (rejected == null) return
        rejected = null
        act { copy(outbox = outbox.copy(pending = outbox.pending.drop(1))) }
        poke()
    }

    // Картинки: с ключом через HTTP-клиент, в памяти на время работы; на диске их держит service worker

    val images = mutableStateMapOf<String, ImageBitmap?>()

    fun image(mediaKey: String) {
        val name = "$mediaKey.jpg"
        if (name in images) return
        images[name] = null
        scope.launch {
            runCatching { decodeImage(api.media(name)) }
                .onSuccess { images[name] = it }
                .onFailure { images.remove(name) }
        }
    }

    /** Серверный прогресс: замеры, фото и история упражнений. */
    val progress = Progress(scope, api, { link = it }) { id -> session?.outbox?.pending?.any { it.record is Workout && it.record.id == id } == true }

    // История: разбор с сервера, в памяти

    val comparisons = mutableStateMapOf<Uuid, Comparison>()
    val comparisonWorkouts = mutableStateMapOf<Uuid, Workout>()
    val comparisonLoading = mutableStateMapOf<Uuid, Boolean>()
    val comparisonErrors = mutableStateMapOf<Uuid, String>()

    internal fun afterHistoryEdit(w: Workout) {
        comparisonWorkouts[w.id] = w
        if (cache.workouts.any { it.id == w.id }) data.remember(w)
        comparisons.remove(w.id)
        volumes.remove(w.id)
        bars.remove(w.id)
        loadComparison(w.id)
        loadVolumes()
        refresh()
    }

    fun loadComparison(id: Uuid) {
        if (comparisonLoading[id] == true || (id in comparisons && (id in comparisonWorkouts || cache.workouts.any { it.id == id }))) return
        comparisonLoading[id] = true
        comparisonErrors.remove(id)
        scope.launch {
            try {
                // История упражнения шире 120-дневного кэша списка тренировок.
                if (cache.workouts.none { it.id == id } && id !in comparisonWorkouts)
                    comparisonWorkouts[id] = api.workout(id).workout
                comparisons[id] = api.compare(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                link = linkOf(e)
                comparisonErrors[id] = if (e is ApiException && e.status == 404) "Тренировка не найдена"
                    else "Не удалось загрузить разбор — проверь связь и повтори"
            } finally {
                comparisonLoading[id] = false
            }
        }
    }

    /** Объём тренировок для списка истории: считает сервер, у телефона нет всех подходов. */
    val volumes = mutableStateMapOf<Uuid, WorkoutVolume>()

    /** Подходы тренировок столбиками — для списка истории, оттуда же. */
    val bars = mutableStateMapOf<Uuid, WorkoutBars>()

    fun loadVolumes() {
        val k = key ?: return
        scope.launch {
            // Сервер без этого запроса (старая сборка) — список просто без объёма
            runCatching { client(k).volumes(Clock.System.now().date().minus(DatePeriod(days = 365)), null) }
                .onSuccess { vs -> if (key == k) volumes.putAll(vs.associateBy { it.workoutId }) }
        }
        scope.launch {
            runCatching { client(k).bars(Clock.System.now().date().minus(DatePeriod(days = 365)), null) }
                .onSuccess { bs -> if (key == k) bars.putAll(bs.associateBy { it.workoutId }) }
        }
    }

    /** Тренировка ждёт отправки — она сама или её подходы: стирать нельзя, очередь её воскресит. */
    fun unsent(workoutId: Uuid): Boolean = session?.outbox?.pending.orEmpty().any {
        val r = it.record
        (r is Workout && r.id == workoutId) || (r is SetFact && r.workoutId == workoutId)
    }

    /** Идёт удаление; `erasing` и `eraseError` — для листа подтверждения. */
    var erasing by mutableStateOf(false)
        private set
    var eraseError by mutableStateOf<String?>(null)

    /**
     * Стереть тренировку насовсем — и на сервере (подходы, их версии), мимо корзины. Только по
     * сети: в очередь не ставится, иначе пришлось бы держать тренировку в истории до отправки.
     */
    fun eraseWorkout(id: Uuid, onDone: () -> Unit) {
        val k = key ?: return
        if (erasing) return
        if (unsent(id)) {
            eraseError = "Тренировка ещё не отправлена на сервер — дождись отправки и попробуй снова"
            return
        }
        erasing = true
        eraseError = null
        scope.launch {
            try {
                client(k).eraseWorkout(id)
                forget(id)
                onDone()
                refresh()
            } catch (e: Throwable) {
                // Уже стёрта (с другого телефона) — всё равно убрать отсюда
                if (e is ApiException && e.status == 404) {
                    forget(id)
                    onDone()
                } else {
                    link = linkOf(e)
                    eraseError = if (link == Link.ONLINE) "Сервер не удалил: ${e.message.orEmpty()}" else "Нет связи с сервером — удалить можно только онлайн"
                }
            } finally {
                erasing = false
            }
        }
    }

    /** Стёртую тренировку — из истории, разбора и объёмов; замеры и фото остаются без привязки. */
    private fun forget(id: Uuid) {
        comparisons.remove(id)
        comparisonWorkouts.remove(id)
        comparisonErrors.remove(id)
        volumes.remove(id)
        bars.remove(id)
        saveCache(
            cache.copy(
                workouts = cache.workouts.filterNot { it.id == id },
                measurements = cache.measurements.map { if (it.workoutId == id) it.copy(workoutId = null) else it },
            ),
        )
        progress.unlinkWorkout(id)
    }

    fun start() {
        if (storage.blocked) return
        BackStack.sync(0)
        BackStack.onPop { navigation.onPop() }
        onOnline { poke(); refresh(force = false); progress.retry() }
        onVisible {
            poke()
            refresh(force = false)
        }
        scope.launch { queueSync.run() }
        if (session?.active != null) {
            wake(true)
            go(Screen.Workout)
        } else if (session?.workout != null) {
            go(Screen.Finish)
        }
        refresh()
    }

    fun today(): LocalDate = Clock.System.now().date()
}

fun linkText(link: Link): String? = when (link) {
    Link.ONLINE -> null
    Link.OFFLINE -> "офлайн"
    Link.ACCESS_LOGIN -> if (serverConfigurable) "Cloudflare не пускает — проверьте сервисный токен" else "нужен вход в Cloudflare"
    Link.KEY_REJECTED -> "ключ не принят"
    Link.SERVER_ERROR -> "ошибка сервера"
    Link.OTHER_USER -> "ключ другого пользователя"
}
