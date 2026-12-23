package train.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import train.core.BODYWEIGHT
import train.core.BlockRole
import train.core.RecordType
import train.core.equipmentSteps
import train.core.Plan
import train.core.Workout
import train.core.PlanStatus
import train.core.finish
import train.core.forgottenEnd
import train.core.monday
import train.core.planStatus
import train.core.snapshot
import train.core.targetShare
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Текущее время, раз в секунду. */
@Composable
fun rememberNow(): Instant {
    val now by produceState(Clock.System.now()) {
        while (true) {
            delay(1000 - Clock.System.now().toEpochMilliseconds() % 1000)
            value = Clock.System.now()
        }
    }
    return now
}

private fun Plan.passes(i: Int) = body.blocks[i].items.maxOfOrNull { it.sets.size } ?: 0

private fun Plan.blocksLine() = body.blocks.mapIndexed { i, b ->
    blockTitle(b.role, b.title, i) + (passes(i).takeIf { it > 1 && b.items.size > 1 }?.let { " × $it" } ?: "")
}.joinToString(" · ")

private fun Plan.stats(): String {
    val ex = body.blocks.sumOf { it.items.size }
    val sets = body.blocks.sumOf { b -> b.items.sumOf { it.sets.size } }
    return "$ex ${plural(ex, "упражнение", "упражнения", "упражнений")} · $sets ${plural(sets, "подход", "подхода", "подходов")}"
}

@Composable
fun Home(app: AppState) {
    val now = rememberNow()
    val today = now.date()
    val s = app.session
    val active = s?.active
    var forgottenDismissed by remember { mutableStateOf(false) }
    val plans = app.cache.plans.filter { it.deletedAt == null }
        .map { it to planStatus(it.date, it.startedAt, today) }

    Page {
        Header(today.long(), "Тренировки") {
            if (app.gear != null) IconBtn(Icon.Dumbbell, { app.go(Screen.Dumbbells) }, color = C.Muted, label = "Гантельбилдер")
            IconBtn(Icon.Gear, { app.go(Screen.Settings) }, color = C.Muted, label = "Настройки")
        }
        StatusTags(app)
        WeekStrip(app, plans, today)
        app.takenNotice?.let { TakenPlaque(it, app::dismissTaken) }

        if (active != null) {
            val end = s.forgottenEnd(now)
            if (end != null && !forgottenDismissed) {
                Gap(12.dp)
                Surface(Modifier.fillMaxWidth(), Color(0xFF1E2414), Color(0xFF3B4A16), 16.dp) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val since = active.startedAt.let { if (it.date() == today) it.clock() else it.date().dayMonth() }
                        Txt("Тренировка с $since не закрыта", T.strong)
                        Txt("Закрыть её временем последней отметки + 5 минут — ${end.clock()}?", T.meta)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Btn("Закрыть", {
                                app.act { finish(end) }
                                wake(false)
                                healthSend(afterWorkout = true)
                                app.go(Screen.Finish)
                            }, Modifier.weight(1f))
                            Btn("Продолжить", { forgottenDismissed = true }, Modifier.weight(1f), Kind.Ghost)
                        }
                    }
                }
            }
            Row(
                Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Lime)
                    .tap { app.go(Screen.Workout) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(C.OnLime))
                Txt("Тренировка идёт · ${hms(now - active.startedAt)}", ts(color = C.OnLime, weight = FontWeight.SemiBold), Modifier.weight(1f))
                Txt("Вернуться", ts(color = C.OnLime, weight = FontWeight.SemiBold).copy(textDecoration = TextDecoration.Underline))
            }
        } else if (s?.workout != null) {
            Row(
                Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Panel)
                    .tap { app.go(Screen.Finish) }.padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Txt("Тренировка завершена — итоги и комментарий", T.strong, Modifier.weight(1f))
                Txt("Открыть", ts(color = C.Lime, weight = FontWeight.Bold))
            }
        }
        if (active == null) app.elsewhere.forEach { ElsewhereRow(it, app.workoutTitle(it), today) { app.requestTake(it) } }

        GroupLabel("Сегодня")
        val todays = plans.filter { it.first.date == today }
        val open = todays.filter { it.second != PlanStatus.STARTED || it.first.id == active?.planId }
        val done = todays.filter { it.second == PlanStatus.STARTED && it.first.id != active?.planId }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            open.forEach { (p, _) -> TodayCard(app, p, p.id == active?.planId) { app.go(Screen.PlanView(p.id)) } }
            done.forEach { (p, _) -> DoneCard(app, p) }
            if (todays.isEmpty()) {
                Txt(if (app.cache.savedAt == null) "Планы ещё не загружены" else "На сегодня плана нет", T.meta)
                if (active == null) Btn("Начать без плана", { app.requestStart(null) }, Modifier.fillMaxWidth(), Kind.Ghost)
            }
        }

        val upcoming = plans.filter { it.first.date > today && it.second == PlanStatus.PLANNED }.sortedBy { it.first.date }.take(6)
        if (upcoming.isNotEmpty()) {
            GroupLabel("Ближайшие")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                upcoming.forEach { (p, _) -> PlanCard(app, p) { app.go(Screen.PlanView(p.id)) } }
            }
        }
        val overdue = plans.filter { it.second == PlanStatus.OVERDUE }.sortedByDescending { it.first.date }.take(6)
        if (overdue.isNotEmpty()) {
            GroupLabel("Просрочено")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                overdue.forEach { (p, _) -> PlanCard(app, p, late = true) { app.go(Screen.PlanView(p.id)) } }
            }
        }
    }
}

/** Тренировку забрали на другом устройстве: что случилось и что пропало — чтобы не стало сюрпризом. */
@Composable
private fun TakenPlaque(n: TakenNotice, onDismiss: () -> Unit) {
    Gap(12.dp)
    Surface(Modifier.fillMaxWidth(), Color(0xFF2A1A14), Color(0xFF5A3420), 16.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt("Тренировку «${n.title}» забрали ${kindText(n.kind)}", T.strong)
            Txt(
                "Дальше её ведёт то устройство, здесь она закрыта. " + if (n.lost > 0) {
                    "Не успели уйти на сервер и пропали: ${n.lost} — отметки и правки этой тренировки отсюда."
                } else {
                    "Всё отмеченное здесь успело дойти до сервера — ничего не пропало."
                },
                T.meta,
            )
            Btn("Понятно", onDismiss, Modifier.fillMaxWidth(), Kind.Ghost)
        }
    }
}

/** Тренировка идёт на другом устройстве: её можно забрать сюда. */
@Composable
private fun ElsewhereRow(w: Workout, title: String, today: kotlinx.datetime.LocalDate, onTake: () -> Unit) {
    val since = w.startedAt.let { if (it.date() == today) it.clock() else it.date().dayMonth() + " " + it.clock() }
    Row(
        Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Panel)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Txt(title, T.strong, maxLines = 1)
            Txt("Идёт ${kindText(w.deviceKind)} с $since", T.meta)
        }
        Btn("Забрать", onTake, kind = Kind.Ghost)
    }
}

/**
 * Вопросы замка поверх экрана: забрать тренировку с другого устройства и начать новую, пока
 * там идёт другая. Неотправленное там пропадёт — лист говорит это до того, как нажать.
 */
@Composable
fun AskSheet(app: AppState) {
    val a = app.ask ?: return
    val close = { if (!app.taking) app.ask = null }
    Sheet(close, dismissEnabled = !app.taking) {
        val other = when (a) {
            is Ask.Take -> a.workout
            is Ask.Start -> a.other
        }
        val since = other.startedAt.let { if (it.date() == app.today()) it.clock() else it.date().dayMonth() + " " + it.clock() }
        val where = kindText(other.deviceKind)
        val title = app.workoutTitle(other)
        if (a is Ask.Start) {
            Txt("Уже идёт тренировка", ts(17.sp, weight = FontWeight.Bold))
            Txt("«$title» — $where с $since. Забрать её сюда или начать новую? Новая не закроет ту: она так и останется идти там.", ts(14.sp, C.Soft))
        } else {
            Txt("Забрать тренировку сюда?", ts(17.sp, weight = FontWeight.Bold))
            Txt("«$title» идёт $where с $since.", ts(14.sp, C.Soft))
        }
        Txt(
            "Если забрать, дальше её ведёт этот телефон. Отметки, которые там ещё не дошли до сервера, пропадут — там покажется, что тренировку забрали.",
            ts(14.sp, C.Soft),
        )
        app.takeError?.let { Txt(it, ts(14.sp, C.Danger, FontWeight.Medium)) }
        Btn(if (app.taking) "Забираю…" else "Забрать", { app.takeWorkout(other.id) }, Modifier.fillMaxWidth(), enabled = !app.taking)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Отмена", close, Modifier.weight(1f), Kind.Ghost, enabled = !app.taking)
            if (a is Ask.Start) Btn("Начать новую", {
                app.ask = null
                app.startWorkout(a.plan)
            }, Modifier.weight(1f), Kind.Ghost, enabled = !app.taking)
        }
    }
}

/**
 * Подходы плана столбиками: высота — доля от рекорда упражнения, цвет — блок. Круг собран по
 * проходам, остальное — по упражнениям; разминка и заминка — одной группой.
 */
@Composable
private fun PlanBars(app: AppState, p: Plan, modifier: Modifier, end: Boolean = false) {
    val records = app.cache.records
    val exercises = app.cache.exercises
    val bodyweight = app.cache.measurements.filter { it.type == BODYWEIGHT && !it.deleted }.maxByOrNull { it.measuredAt }?.value
    val groups = remember(p, records, exercises, bodyweight) {
        p.body.blocks.flatMapIndexed { i, b ->
            val rows = b.items.map { item ->
                val ex = app.exercise(item.exerciseId)
                item.sets.map { t ->
                    SetBar(targetShare(t, item.recordType ?: ex?.recordType ?: RecordType.WEIGHT_REPS, ex, bodyweight, records).barShare(), b.role.barColor())
                }
            }
            val passes = p.passes(i)
            when {
                b.role != BlockRole.MAIN -> listOf(rows.flatten())
                passes > 1 && rows.size > 1 -> (0 until passes).map { n -> rows.mapNotNull { it.getOrNull(n) } }
                else -> rows
            }
        }
    }
    SetBars(groups, modifier, end = end)
}

/** Неделя с понедельника: сегодня — лаймом, тренировка по плану — штрихом, сделанная — светлее. */
@Composable
private fun WeekStrip(app: AppState, plans: List<Pair<Plan, PlanStatus>>, today: LocalDate) {
    val planned = plans.filter { it.second == PlanStatus.PLANNED }.map { it.first.date }.toSet()
    val done = app.cache.workouts.filter { !it.deleted && it.finishedAt != null }.map { it.date ?: it.startedAt.date() }.toSet()
    Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        repeat(7) { i ->
            val day = today.monday().plus(DatePeriod(days = i))
            val now = day == today
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Txt(day.weekday(), T.meta)
                Txt("${day.day}", ts(17.sp, if (now) C.Lime else C.Text, FontWeight.Bold))
                val dash = when {
                    now -> C.Lime
                    day in done -> C.Muted
                    day in planned -> C.Dash
                    else -> Color.Transparent
                }
                Box(Modifier.width(18.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(dash))
            }
        }
    }
}

@Composable
private fun TodayCard(app: AppState, p: Plan, going: Boolean, onClick: () -> Unit) {
    Surface(Modifier.metalRim(18.dp).fillMaxWidth().tap(onClick), C.Today) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CardTitle(p.title) { if (going) AccentTag("идёт") }
            Txt(p.blocksLine(), ts(14.sp, C.Soft))
            Txt("${p.stats()} · план от агента", T.meta)
            PlanBars(app, p, Modifier.padding(top = 10.dp).fillMaxWidth().height(40.dp))
        }
    }
}

@Composable
private fun DoneCard(app: AppState, p: Plan) {
    val w = app.cache.workouts.firstOrNull { it.planId == p.id }
    val minutes = w?.finishedAt?.let { ((it - w.startedAt).inWholeMinutes).toInt() }
    Surface(Modifier.fillMaxWidth().then(if (w != null) Modifier.tap { app.go(Screen.HistoryDetail(w.id)) } else Modifier), radius = 18.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CardTitle(p.title) {
                // Начата на другом устройстве и идёт там — забрать её можно строкой выше
                if (w?.active == true) Tag("идёт ${kindText(w.deviceKind)}")
                else if (w?.finishedAt == null) Tag("не закончена") else AccentTag("выполнено")
            }
            val sub = if (w?.active == true) "начата в ${w.startedAt.clock()}, ещё не закончена"
            else (minutes?.let { "$it мин · " } ?: "") + "агент проанализирует и предложит следующие"
            Txt(sub, T.meta)
        }
    }
}

/** Заголовок карточки «Сегодня»: название пишет агент, длина любая — до трёх строк, метка справа сверху. */
@Composable
private fun CardTitle(title: String?, tag: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Txt(title ?: "Тренировка", ts(23.sp, weight = FontWeight.Bold), Modifier.weight(1f), maxLines = 3)
        Box(Modifier.padding(top = 5.dp)) { tag() }
    }
}

/**
 * Карточка будущего или просроченного плана: название — его пишет агент, длина любая, — дата и
 * состав или, у просроченного, метка; справа подходы столбиками.
 */
@Composable
private fun PlanCard(app: AppState, p: Plan, late: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Panel).tap(onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt(p.title ?: "Тренировка", T.strong, maxLines = 2)
            val sets = p.body.blocks.sumOf { b -> b.items.sumOf { it.sets.size } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(p.date.short() + if (late) "" else " · $sets ${plural(sets, "подход", "подхода", "подходов")}", T.meta, maxLines = 1)
                if (late) LateTag("ждёт агента")
            }
        }
        PlanBars(app, p, Modifier.width(84.dp).height(26.dp), end = true)
    }
}

@Composable
fun PlanRow(date: String, title: String, trailing: @Composable () -> Unit, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Panel)
            .then(if (onClick != null) Modifier.tap(onClick) else Modifier).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Txt(date, ts(13.sp, C.Muted, FontWeight.Medium), Modifier.width(76.dp))
        Txt(title, T.strong, Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun BlockDivider(title: String, sub: String, tint: Tint, top: Dp = 22.dp, bottom: Dp = 10.dp) {
    Row(Modifier.fillMaxWidth().padding(top = top, bottom = bottom), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Txt(title, T.sec.copy(color = tint.tint))
        if (sub.isNotEmpty()) Txt(sub, T.meta)
    }
}

@Composable
fun PlanView(app: AppState, id: Uuid) {
    val p = app.plan(id)
    val today = app.today()
    Page {
        BackLink("Назад", app::back)
        if (p == null) {
            Txt("План не найден", T.h1)
            return@Page
        }
        val status = planStatus(p.date, p.startedAt, today)
        val whenText = if (p.date == today) "Сегодня" else p.date.short()
        Txt("$whenText · план от агента", T.kicker)
        Txt(p.title ?: "Тренировка", T.h1, Modifier.padding(top = 2.dp))
        p.body.note?.takeIf { it.isNotBlank() }?.let {
            Gap(12.dp)
            Surface(Modifier.fillMaxWidth(), C.Panel, radius = 12.dp) {
                NoteText(it, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp))
            }
        }
        val layout = remember(p) { p.body.snapshot(app::exercise) }
        val tints = tints(layout.blocks.map { it.role })
        // Эквип есть — сборки гантелей считаются здесь же по свежему эквипу и рисуются. Шаги тренера,
        // что их не повторяют (турник, доска, коврик, свои правки), — текстом, как были
        val gear = app.gear
        val run = remember(layout, gear) { app.gearRun(layout) }
        val other = remember(p, run) {
            val mine = run?.let { r -> r.gear.equipmentSteps(r.plan).map { it.setup }.toSet() }.orEmpty()
            p.body.equipment.filterNot { it.setup in mine }
        }
        if (run != null) {
            Gap(12.dp)
            AssemblyCard(app, run, layout.blocks.mapIndexed { i, b -> blockTitle(b.role, b.title, i) }, tints)
        }
        if (other.isNotEmpty()) {
            Gap(12.dp)
            Surface(Modifier.fillMaxWidth(), C.Panel, radius = 12.dp) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Начальная расстановка — шаг без упражнения и подписи (или с подписью «Начало»)
                    val changes = other.count { it.label { "" } != "Начало" }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Txt("Оборудование" + if (changes > 0) " · $changes ${plural(changes, "смена", "смены", "смен")}" else "", T.strong, Modifier.weight(1f))
                        if (gear != null && run == null) Txt("Гантельбилдер", ts(14.sp, C.Lime), Modifier.tap { app.go(Screen.Dumbbells) })
                    }
                    other.forEach { step ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Txt(step.label { app.exercise(it)?.nameRu }, T.kicker)
                            NoteText(step.setup, Modifier.fillMaxWidth().padding(start = 12.dp))
                        }
                    }
                }
            }
        }
        // Порядок внутри блока меняется, пока план не начат: потом он заморожен
        val active = app.session?.active
        val movable = app.key != null && status != PlanStatus.STARTED && active?.planId != p.id
        if (movable && layout.blocks.any { it.items.size > 1 }) {
            Txt("Порядок в блоке — подержи карточку и перетащи", T.small, Modifier.padding(top = 10.dp))
        }
        app.planError?.let { Txt(it, ts(13.sp, C.Danger), Modifier.padding(top = 10.dp)) }
        DisposableEffect(id) { onDispose { app.planError = null } }
        layout.blocks.forEachIndexed { i, b ->
            val passes = b.items.maxOfOrNull { it.sets.size } ?: 0
            val circuit = passes > 1 && b.items.size > 1
            val sub = if (circuit) "× $passes ${plural(passes, "проход", "прохода", "проходов")}" + (b.restAfterPassSec?.let { " · отдых $it с" } ?: "") else ""
            BlockDivider(blockTitle(b.role, b.title, i), sub, tints[i])
            ReorderColumn(b.items, { it.id }, 6.dp, movable && b.items.size > 1, { from, to -> app.movePlanItem(p.id, b.id, from, to) }) { item, lifted ->
                val ex = app.exercise(item.exerciseId)
                Surface(Modifier.fillMaxWidth(), tints[i].card, if (lifted) tints[i].tint else tints[i].line, 12.dp) {
                    Row(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Thumb(app, ex, tints[i], 40.dp, Modifier.exerciseLink(app, item.exerciseId, ex?.nameRu))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Txt(ex?.nameRu ?: "Упражнение не в справочнике", T.strong, Modifier.exerciseLink(app, item.exerciseId, ex?.nameRu))
                            Txt(planTarget(b, item, if (circuit) passes else 1, ex?.implements ?: 1), T.meta)
                            run?.let { r -> AssemblyTag(app, r, item.id, tints[i]) }
                            item.note?.let { Txt(it, T.small) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        when {
            active != null -> Btn(if (active.planId == p.id) "Вернуться к тренировке" else "Идёт другая тренировка — вернуться", { app.go(Screen.Workout) }, Modifier.fillMaxWidth(), big = true)
            status == PlanStatus.STARTED -> {
                val going = app.elsewhere.firstOrNull { it.planId == p.id }
                if (going != null) Btn("Идёт ${kindText(going.deviceKind)} — забрать сюда", { app.requestTake(going) }, Modifier.fillMaxWidth(), big = true)
                else Txt("Тренировка по этому плану уже была", T.meta)
            }
            else -> Btn("Начать тренировку", { app.requestStart(p) }, Modifier.fillMaxWidth(), big = true)
        }
    }
}
