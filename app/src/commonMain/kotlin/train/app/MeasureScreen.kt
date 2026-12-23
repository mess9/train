package train.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import train.client.Link
import train.core.BODYFAT
import train.core.BODYFAT_PHOTO
import train.core.BODYWEIGHT
import train.core.FOLD_ABDOMEN
import train.core.FOLD_CHEST
import train.core.FOLD_THIGH
import train.core.ageAt
import train.core.bodyFatJp3
import train.core.Measurement
import train.core.Stats
import train.core.StatsPeriod
import train.core.buckets
import train.core.minutesBy
import train.core.newId
import train.core.smoothed
import train.core.workoutForMeasurement
import train.core.trendPoints
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Clock

// «Замеры» как профиль: период, карта мышц и роза, часы, вес и рост, фото, ручные замеры

private data class MField(val type: String, val label: String, val unit: String, val short: String)

private val mfields = listOf(
    MField(BODYWEIGHT, "Вес тела, кг", "kg", "Вес"),
    MField("waist", "Талия, см", "cm", "Талия"),
    MField("chest", "Грудь, см", "cm", "Грудь"),
    MField("biceps", "Бицепс, см", "cm", "Бицепс"),
)

/** Точка складки и где её брать. */
private data class Fold(val type: String, val label: String, val where: String)

private val folds = listOf(
    Fold(FOLD_CHEST, "Грудь", "наискось, между соском и подмышкой"),
    Fold(FOLD_ABDOMEN, "Живот", "вертикально, 2 см справа от пупка"),
    Fold(FOLD_THIGH, "Бедро", "вертикально, середина спереди"),
)

/** Типы складок — для отметки «записано» на экране итога. */
val foldTypes = folds.map { it.type }.toSet()

fun foldLabel(type: String) = folds.firstOrNull { it.type == type }?.label ?: type

/** Строка дня в «Раньше»: замеры и процент жира. */
private val dayFields = mfields + listOf(MField(BODYFAT, "", "%", "Жир"), MField(BODYFAT_PHOTO, "", "%", "Жир по фото"))

private val fatFields = listOf(
    MField(BODYFAT, "", "%", "Жир по складкам"),
    MField(BODYFAT_PHOTO, "", "%", "Жир по фото"),
)

private fun StatsPeriod.label() = when (this) {
    StatsPeriod.WEEK -> "Неделя"
    StatsPeriod.MONTH -> "Месяц"
    StatsPeriod.QUARTER -> "3 мес"
    StatsPeriod.YEAR -> "Год"
}

@Composable
fun Measurements(app: AppState) {
    val period = app.measurementPeriod
    val today = app.today()
    val buckets = remember(period, today) { period.buckets(today) }
    val from = buckets.first().from
    LaunchedEffect(from, today) { app.progress.loadStats(from, today) }
    LaunchedEffect(Unit) { app.progress.loadPhotos() }
    val st = app.progress.stats[from to today]
    val all = app.cache.measurements.filterNot { it.deleted }

    Page {
        Header("Тело и прогресс", "Замеры")
        StatusTags(app)
        Gap(6.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatsPeriod.entries.forEach { p ->
                Btn(p.label(), { app.measurementPeriod = p }, Modifier.weight(1f), if (p == period) Kind.ChipOn else Kind.Chip)
            }
        }
        Gap(12.dp)
        if (st == null) {
            Txt(if (app.link == Link.ONLINE) "Считаю сводку…" else "Сводка за период считается на сервере — придёт, когда будет связь", T.meta)
        } else {
            Surface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Txt(minutesText(st.minutes.toLong()), ts(23.sp, weight = FontWeight.Bold))
                    Txt(
                        "${st.workouts} ${plural(st.workouts, "тренировка", "тренировки", "тренировок")} · " +
                            "${st.sets} ${plural(st.sets, "подход", "подхода", "подходов")}",
                        ts(14.sp, C.Muted), Modifier.padding(top = 2.dp),
                    )
                    HoursChart(period, buckets, minutesBy(buckets, st.days))
                    Txt(
                        when (period) {
                            StatsPeriod.WEEK, StatsPeriod.MONTH -> "По дням"
                            StatsPeriod.QUARTER -> "По неделям, с понедельника"
                            StatsPeriod.YEAR -> "По месяцам"
                        } + " · в среднем ${hm((st.minutes.toDouble() / buckets.size).roundToInt())} за " +
                            if (period == StatsPeriod.YEAR) "месяц" else if (period == StatsPeriod.QUARTER) "неделю" else "день",
                        T.small, Modifier.padding(top = 6.dp),
                    )
                    if (st.volumeKg > 0) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Txt("${thousands(st.volumeKg.roundToLong())} кг", T.strong, Modifier.alignByBaseline())
                        Txt("объём", T.meta, Modifier.alignByBaseline())
                    }
                }
            }
            Loads(st)
        }

        Section("Вес")
        WeightCard(all, from, period)
        Section("Тело")
        BodyCard(app, all, from, period)
        Gap(12.dp)
        Height(app)

        Section("Фото прогресса")
        PhotoButtons(app, null)
        Gap(10.dp)
        val photos = app.progress.photos
        if (train.core.comparisonGroups(photos).isNotEmpty()) {
            PhotoPair(app, photos)
            Gap(8.dp)
            Btn("Сравнить фото", { app.go(Screen.PhotoCompare) }, Modifier.fillMaxWidth(), Kind.Ghost)
            Gap(10.dp)
        }
        when {
            photos.isNotEmpty() -> PhotoGallery(app, photos)
            app.progress.photosLoaded -> Txt("Фото ещё нет. Снимок из галереи можно отнести к прошлому дню", T.meta)
            app.link != Link.ONLINE -> Txt("Фото хранятся на сервере — покажу, когда будет связь", T.meta)
        }

        Section("Раньше")
        val days = all.groupBy { it.measuredAt.date() }.entries.sortedByDescending { it.key }.take(12)
        if (days.isEmpty()) Txt("Замеров ещё нет", T.meta)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            days.forEach { (day, ms) ->
                val text = dayFields.mapNotNull { f -> ms.filter { it.type == f.type }.maxByOrNull { it.measuredAt }?.let { "${f.short} ${num(it.value)}${unitRu(f.unit)}" } }
                    .joinToString(" · ")
                val linked = ms.firstNotNullOfOrNull { it.workoutId }
                PlanRow(day.short(), text.ifEmpty { "${ms.size} ${plural(ms.size, "замер", "замера", "замеров")}" }, {
                    if (linked != null) Ico(Icon.Dumbbell, 16.dp, C.Lime)
                }, linked?.takeIf { id -> app.cache.workouts.any { it.id == id } }?.let { id -> { app.go(Screen.HistoryDetail(id)) } })
            }
        }
    }
}

private fun StatsPeriod.inWords() = when (this) {
    StatsPeriod.WEEK -> "за неделю"
    StatsPeriod.MONTH -> "за месяц"
    StatsPeriod.QUARTER -> "за 3 месяца"
    StatsPeriod.YEAR -> "за год"
}

/** «−2 см за месяц»; за период меньше двух точек — «с 3 ноября». */
private fun changeText(delta: Double, unit: String, points: List<Measurement>, inPeriod: Boolean, period: StatsPeriod): String {
    val amount = num(abs(delta))
    val sign = if (amount == "0") "" else if (delta < 0) "−" else "+"
    val since = if (inPeriod) period.inWords() else "с ${points.first().measuredAt.date().dayMonth()}"
    return "$sign$amount${if (unit == "%") " п.п." else unitRu(unit)} $since"
}

/** Вес: сегодняшнее число — металлом, линия — сглаженная: утренние скачки на воде тренд не ломают. */
@Composable
private fun WeightCard(all: List<Measurement>, from: LocalDate, period: StatsPeriod) {
    val (points, inPeriod) = weightPoints(all, from)
    if (points.isEmpty()) {
        Txt("Взвешиваний ещё нет", T.meta)
        return
    }
    val smooth = remember(all) {
        val weights = all.filter { it.type == BODYWEIGHT && it.value.isFinite() }.sortedBy { it.measuredAt }
        weights.map { it.id }.zip(smoothed(weights.map { it.value })).toMap()
    }
    val line = points.map { smooth[it.id] ?: it.value }
    Surface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("${num(points.last().value)} кг", ts(23.sp, weight = FontWeight.Bold).silver(), Modifier.alignByBaseline())
                Txt(
                    if (points.size < 2) "линия появится со вторым взвешиванием"
                    else "сглаженный ${num((line.last() * 10).roundToInt() / 10.0)} · " +
                        changeText(((line.last() - line.first()) * 10).roundToInt() / 10.0, "kg", points, inPeriod, period).replace(" кг", ""),
                    T.meta, Modifier.alignByBaseline(),
                )
            }
            if (points.size < 2) return@Column
            Gap(8.dp)
            WeightChart(points, line)
            Txt("● после тренировки, ○ отдельно, линия — сглаженный вес", T.small, Modifier.padding(top = 4.dp))
        }
    }
}

/**
 * Замеры одной карточкой: последнее значение, изменение, ход и поле для нового — в строке. Тап по
 * строке раскрывает график. Жир — ниже: его считают складки или пишет агент по фото.
 */
@Composable
private fun BodyCard(app: AppState, all: List<Measurement>, from: LocalDate, period: StatsPeriod) {
    var values by remember { mutableStateOf(mapOf<String, String>()) }
    var saved by remember { mutableStateOf(false) }
    var folding by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            mfields.forEach { f ->
                BodyRow(app, f, all, from, period) {
                    val last = all.filter { it.type == f.type }.maxByOrNull { it.measuredAt }
                    NumField(
                        values[f.type].orEmpty(), { values = values + (f.type to it); saved = false },
                        Modifier.width(84.dp).height(46.dp).semantics { contentDescription = "${f.short}, новое значение" },
                        decimal = true, placeholder = last?.let { num(it.value) } ?: "—", unit = unitRu(f.unit).trim(),
                    )
                }
            }
            val ready = mfields.mapNotNull { f -> parseNum(values[f.type].orEmpty())?.takeIf { it > 0 }?.let { f to it } }
            // Замер сразу после тренировки — её замер: вес тела в её объёме, агент видит их рядом
            val workout = workoutForMeasurement(app.cache.workouts + listOfNotNull(app.session?.workout), Clock.System.now())
            if (workout != null && ready.isNotEmpty()) Txt("Привяжется к тренировке, которая только что закончилась", T.small, Modifier.padding(vertical = 6.dp))
            Btn(if (saved) "Записано" else "Записать", {
                val at = Clock.System.now()
                val w = workoutForMeasurement(app.cache.workouts + listOfNotNull(app.session?.workout), at)
                app.saveMeasurements(ready.map { (f, v) -> Measurement(newId(), f.type, v, f.unit, at, workoutId = w) })
                values = emptyMap()
                saved = true
            }, Modifier.padding(top = 6.dp, bottom = 12.dp).fillMaxWidth(), enabled = ready.isNotEmpty())
            RowLine()
            BodyRow(app, fatFields[0], all, from, period) {
                Btn(if (folding) "Скрыть" else "Складки", { folding = !folding }, kind = Kind.Ghost)
            }
            if (folding) {
                Folds(app, all)
                Gap(12.dp)
            }
            if (all.any { it.type == BODYFAT_PHOTO }) BodyRow(app, fatFields[1], all, from, period) {}
        }
    }
}

@Composable
private fun BodyRow(app: AppState, field: MField, all: List<Measurement>, from: LocalDate, period: StatsPeriod, action: @Composable () -> Unit) {
    val (points, inPeriod) = trendPoints(all, field.type, from, TimeZone.currentSystemDefault())
    // График веса — своя карточка выше
    val chart = points.isNotEmpty() && field.type != BODYWEIGHT
    val expanded = chart && app.expandedMeasurements[field.type] == true
    val latest = points.lastOrNull()?.let { "${num(it.value)}${unitRu(field.unit)}" }
    val change = when (points.size) {
        0 -> "замеров ещё нет"
        1 -> "Один замер — линия появится со вторым"
        else -> changeText(points.last().value - points.first().value, field.unit, points, inPeriod, period)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.weight(1f).heightIn(min = 64.dp).then(
                if (!chart) Modifier else Modifier.clip(RoundedCornerShape(8.dp)).tap { app.expandedMeasurements[field.type] = !expanded }.semantics {
                    contentDescription = "Тренд: ${field.short}, $latest, $change"
                    stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто"
                },
            ).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Txt(listOfNotNull(field.short, latest?.replace(' ', '\u00A0')).joinToString(" "), T.strong)
                Txt(change, T.meta)
            }
            if (chart && points.size > 1) Sparkline(points.map { it.value }, Modifier.width(62.dp).height(26.dp))
        }
        action()
    }
    if (expanded) LineChart(
        points.map { ChartPoint(it.measuredAt, it.value, it.workoutId != null) },
        unitRu(field.unit).trim(), Modifier.padding(bottom = 10.dp), title = "График: ${field.short}",
    )
}

/** Карта мышц и роза: по подходам — вспомогательная мышца получает полподхода. */
@Composable
private fun Loads(st: Stats) {
    Section("Нагрузка по мышцам")
    if (st.sets == 0) {
        Txt("За период подходов нет", T.meta)
        return
    }
    Surface(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) { BodyMap(st) } }
    val top = st.regions.filter { it.sets > 0 }.sortedByDescending { it.sets }.take(6)
    Txt(top.joinToString(" · ") { "${it.region.label()} ${sets(it.sets)}" }, ts(13.sp, C.Soft), Modifier.padding(top = 8.dp))
    Txt("Каждая мышца отдельно, цвет — от самой нагруженной", T.small, Modifier.padding(top = 4.dp))
    Section("По частям тела")
    Surface(Modifier.fillMaxWidth()) { Column(Modifier.padding(horizontal = 10.dp, vertical = 14.dp)) { Rose(st) } }
    Txt("Подход засчитан части тела один раз, сколько бы её мышц ни работало", T.small, Modifier.padding(top = 4.dp))
}

@Composable
private fun Height(app: AppState) {
    val cm = app.cache.profile?.heightCm
    var value by remember(cm) { mutableStateOf(cm?.let(::num).orEmpty()) }
    val parsed = parseNum(value)?.takeIf { it in 50.0..260.0 }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Txt("Рост", T.strong)
            Txt("В профиле: агент видит его рядом с весом", T.small)
        }
        NumField(value, { value = it }, Modifier.width(84.dp).height(46.dp), decimal = true, placeholder = "—", unit = "см")
        Btn(if (parsed != null && parsed == cm) "Есть" else "Записать", { app.setHeight(parsed) }, Modifier.width(122.dp), enabled = parsed != null && parsed != cm)
    }
    app.profileError?.let {
        Gap(6.dp)
        LateTag(it)
    }
}

/**
 * Три складки калипером и процент по ним. Процент сохраняется отдельным замером вместе со
 * складками: агент видит и сырые миллиметры, и число. Оценку по фото пишет агент (`bodyfat_photo`).
 */
@Composable
fun Folds(app: AppState, all: List<Measurement>) {
    BirthDate(app)
    Gap(12.dp)
    var values by remember { mutableStateOf(folds.associate { it.type to "" }) }
    var saved by remember { mutableStateOf(false) }
    Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        folds.forEach { f ->
            val last = all.filter { it.type == f.type }.maxByOrNull { it.measuredAt }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(f.label, ts(13.sp, C.Muted, FontWeight.Medium))
                NumField(
                    values.getValue(f.type),
                    { values = values + (f.type to it); saved = false },
                    Modifier.fillMaxWidth().height(48.dp),
                    decimal = true,
                    placeholder = last?.let { num(it.value) } ?: "—",
                    style = ts(18.sp, weight = FontWeight.SemiBold),
                    unit = "мм",
                )
            }
        }
    }
    folds.forEach { Txt("${it.label} — ${it.where}", T.small) }
    Txt("Правая сторона. Складку держи пальцами, калипер на 1 см ниже, читай через 1–2 с. По 2–3 раза на точку — среднее", T.small, Modifier.padding(top = 4.dp))
    val mm = folds.map { f -> parseNum(values.getValue(f.type))?.takeIf { it > 0 } }
    val birth = app.cache.profile?.birthDate
    val pct = if (mm.all { it != null } && birth != null) bodyFatJp3(mm[0]!!, mm[1]!!, mm[2]!!, ageAt(birth, app.today())) else null
    Gap(10.dp)
    if (pct != null) Txt("≈ ${num(pct)} % по формуле Джексона–Поллока", T.strong)
    else if (mm.all { it != null }) Txt("Укажи дату рождения — без возраста формула не считает. Складки сохранятся и так", T.meta)
    if (mm.any { it != null && it < 3 }) {
        Gap(6.dp)
        LateTag("Меньше 3 мм бывает редко — похоже, в складку попала только кожа. Перемерь")
    }
    val last = listOf(BODYFAT, BODYFAT_PHOTO).mapNotNull { t -> all.filter { it.type == t }.maxByOrNull { it.measuredAt } }
    if (last.isNotEmpty()) Txt(
        "Последний: " + last.joinToString(" · ") {
            "${num(it.value)} % ${if (it.type == BODYFAT) "по складкам" else "по фото"}, ${it.measuredAt.date().short()}"
        },
        T.small, Modifier.padding(top = 4.dp),
    )
    Gap(10.dp)
    val ready = folds.zip(mm).mapNotNull { (f, v) -> v?.let { f to it } }
    Btn(if (saved) "Сохранено" else "Сохранить складки", {
        val at = Clock.System.now()
        val w = workoutForMeasurement(app.cache.workouts + listOfNotNull(app.session?.workout), at)
        app.saveMeasurements(
            ready.map { (f, v) -> Measurement(newId(), f.type, v, "mm", at, workoutId = w) } +
                listOfNotNull(pct?.let { Measurement(newId(), BODYFAT, it, "%", at, workoutId = w) }),
        )
        values = folds.associate { it.type to "" }
        saved = true
    }, Modifier.fillMaxWidth(), big = true, enabled = ready.isNotEmpty())
}

/** Дата рождения — системным выбором даты; ответ приходит строкой в bridge. */
@Composable
private fun BirthDate(app: AppState) {
    val birth = app.cache.profile?.birthDate
    var picking by remember { mutableStateOf(false) }
    if (picking) LaunchedEffect(Unit) {
        repeat(600) {
            val s = takeDate()
            if (s.isNotEmpty()) {
                runCatching { LocalDate.parse(s) }.getOrNull()?.takeIf { it != birth }?.let { app.setBirthDate(it) }
                picking = false
                return@LaunchedEffect
            }
            delay(200)
        }
        picking = false
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Txt("Дата рождения", T.strong)
            Txt("Для формулы по складкам", T.small)
        }
        Btn(
            birth?.let { "${it.dayMonth()} ${it.year}" } ?: "Указать",
            { picking = true; pickDate((birth ?: LocalDate(1990, 1, 1)).toString(), app.today().toString()) },
            Modifier.widthIn(min = 122.dp),
            kind = if (birth != null) Kind.Ghost else Kind.Primary,
        )
    }
}
