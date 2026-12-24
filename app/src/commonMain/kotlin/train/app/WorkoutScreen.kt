package train.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import train.core.BlockPasses
import train.core.BlockRole
import train.core.LayoutItem
import train.core.addBlock
import train.core.addItem
import train.core.finish
import train.core.hasCooldown
import train.core.last
import train.core.order
import train.core.rate
import train.core.replace
import train.core.restoreOrder

internal sealed interface WSheet {
    data object Tools : WSheet

    data class Menu(val blockId: Uuid, val itemId: Uuid) : WSheet

    /** `itemId` — заменить это упражнение, `null` — добавить в блок. */
    data class Add(val blockId: Uuid, val itemId: Uuid?) : WSheet

    /** Блок, которого нет в плане: ещё круг или заминка — сразу с выбранным упражнением. */
    data class NewBlock(val role: BlockRole) : WSheet

    /** Заметка владельца к упражнению. */
    data class Comment(val blockId: Uuid, val itemId: Uuid) : WSheet

    data class ConfirmFinish(val undone: Int) : WSheet

    /** Какой выполненный подход удалить. */
    data class RemoveSet(val blockId: Uuid, val itemId: Uuid) : WSheet
}

/** Раскрытые карточки — в сохраняемом состоянии экрана: вернулся с «Техники», они раскрыты. */
private val openSaver = listSaver<Set<Uuid>, String>({ it.map(Uuid::toString) }, { it.map(Uuid::parse).toSet() })

private val keysSaver = listSaver<Set<String>, String>({ it.toList() }, { it.toSet() })

private val orderSaver = listSaver<Map<Uuid, List<Uuid>>, String>(
    { order -> order.map { (block, items) -> "$block|${items.joinToString(",")}" } },
    { rows -> rows.associate { row ->
        val (block, items) = row.split('|', limit = 2)
        Uuid.parse(block) to items.split(',').filter(String::isNotEmpty).map(Uuid::parse)
    } },
)

/** Ключ строки подхода: упражнение раскладки и номер. */
internal fun rowKey(item: LayoutItem, setNo: Int) = "${item.id}-$setNo"

/** Подходов в круге, который добавлен на ходу: как обычно в планах. */
private const val EXTRA_PASSES = 3

/** Сколько в круге видна строка подхода, отметка которого закрыла проход. */
private const val RATED_HOLD_MS = 2000L

@Composable
fun WorkoutScreen(app: AppState) {
    val s = app.session
    val w = s?.active
    if (w == null) {
        LaunchedEffect(Unit) { app.root(Screen.Home) }
        return
    }
    // При отметке подхода секундный тик ещё старый: свежий рекорд показываем в этом же кадре.
    val now = maxOf(rememberNow(), Clock.System.now())
    val records = app.workoutRecords.keys
    var open by rememberSaveable(stateSaver = openSaver) { mutableStateOf(setOf<Uuid>()) }
    // Выполненные подходы, открытые для правки: строка снова с полями и оценками
    var editing by rememberSaveable(stateSaver = keysSaver) { mutableStateOf(setOf<String>()) }
    var reorder by rememberSaveable { mutableStateOf(false) }
    // Порядок до перестановки — для «Отмены»; стрелки двигают сразу, «Закрепить» оставляет как есть
    var orderBefore by rememberSaveable(stateSaver = orderSaver) { mutableStateOf(emptyMap()) }
    var sheet by remember { mutableStateOf<WSheet?>(null) }

    fun endReorder(keep: Boolean) {
        val before = orderBefore
        if (!keep && before.isNotEmpty()) {
            haptic(Haptic.Undo)
            app.act { restoreOrder(before) }
        }
        orderBefore = emptyMap()
        reorder = false
    }
    BackLayer(enabled = editing.isNotEmpty(), priority = 10) { editing = emptySet() }
    BackLayer(enabled = reorder, priority = 20) { endReorder(keep = false) }

    // Сигнал конца отдыха и таймера — в Main.kt: он нужен и на «Технике»
    val rest = app.rest

    fun finishNow() {
        app.act { finish(Clock.System.now()) }
        app.rest = null
        wake(false)
        // Пульс тренировки — к разбору: браслет уже отдал его телефону или отдаст скоро
        healthSend(afterWorkout = true)
        app.pendingFinish = w.id
        app.replace(Screen.Finish)
    }

    val passes = s.passes()
    val tints = tints(w.layout.blocks.map { it.role })
    // Текущее упражнение — одно на экран: до него дошёл проход первого незаконченного блока
    val current = passes.firstOrNull { it.items.isNotEmpty() && !it.finished }?.let { bp -> bp.items.firstOrNull { bp.next(it)?.setNo == bp.currentPass }?.id }
    // Сборки по ходу тренировки: что на грифах перед следующим неотмеченным подходом
    val gear = app.gear
    val gearRun = remember(w.layout, gear, s.sets, s.previous) { app.gearRun(w.layout, s) }
    val nextGear = gearRun?.next(passes)?.let { gearRun.moments[it] }

    // В круге отмеченный подход, закрывший проход, держится над следующим недолго — видно, что
    // отметка прошла, — и карточка сворачивается, как остальные: на экране только текущий проход
    val justRated = app.justRated
    LaunchedEffect(justRated) {
        if (justRated == null || passes.none { bp -> bp.circuit && bp.items.any { it.id == justRated.first } }) return@LaunchedEffect
        delay(RATED_HOLD_MS)
        if (app.justRated == justRated) app.justRated = null
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // Шапка. Где можно управлять плеером (APK), его кнопки и таймер — второй строкой: в одну не влезут
            val n = s.outbox.size
            val queue: @Composable () -> Unit = {
                if (n > 0 || app.paused) Box(Modifier.clip(RoundedCornerShape(8.dp)).tap { app.go(Screen.Settings) }) {
                    Tag(if (app.paused) "пауза · $n" else "в очереди · $n")
                }
            }
            val timer: @Composable () -> Unit = {
                // Гантельбилдер — рядом с таймером: какие блины навесить на вес подхода
                // Точка — перед следующим подходом надо переставить; гантельбилдер откроется на его сборке
                if (gear != null) Box {
                    IconBtn(Icon.Dumbbell, { app.openBuilder(nextGear?.let { gearRun.preset(it) }) }, label = "Гантельбилдер")
                    if (nextGear?.step != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 7.dp)) { Dot(C.Lime, size = 9.dp) }
                }
                IconBtn(Icon.Timer, { sheet = WSheet.Tools }, label = "Таймер и секундомер")
            }
            Column(Modifier.fillMaxWidth().background(C.Bar.copy(alpha = 0.69f))) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconBtn(Icon.Down, { app.root(Screen.Home) }, label = "Свернуть тренировку")
                    Column(Modifier.weight(1f)) {
                        Txt(app.workoutTitle(w), ts(13.sp, C.Muted, FontWeight.Medium), maxLines = 1)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Txt(hms(now - w.startedAt), ts(22.sp, weight = FontWeight.Bold))
                            if (!mediaKeys) queue()
                        }
                    }
                    if (!mediaKeys) timer()
                    Btn("Завершить", {
                        val undone = undoneCount(passes)
                        if (undone > 0) sheet = WSheet.ConfirmFinish(undone) else finishNow()
                    })
                }
                if (mediaKeys) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(Modifier.weight(1f)) { queue() }
                        Player(now)
                        Box(Modifier.width(8.dp))
                        timer()
                    }
                }
                SetsProgress(passes, tints)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Снизу место под плашку «Закрепить»: стрелки последней карточки не под ней
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = if (reorder) 88.dp else 28.dp)) {
                    if (reorder) {
                        Row(
                            Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.Panel).padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Txt("Режим порядка: стрелки двигают упражнение в блоке", T.strong, Modifier.weight(1f))
                        }
                    }
                    passes.forEachIndexed { i, bp ->
                        val b = bp.block
                        val title = blockTitle(b.role, b.title, i)
                        val circuit = bp.passCount > 1 && bp.items.size > 1
                        val sub = when {
                            bp.items.isNotEmpty() && bp.finished -> "готово"
                            circuit -> "× ${bp.passCount} · проход ${bp.currentPass} из ${bp.passCount}"
                            else -> ""
                        }
                        BlockDivider(title, sub, tints[i], top = 14.dp, bottom = 8.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            bp.items.forEachIndexed { pos, item ->
                                ExerciseCard(
                                    app, bp, item, tints[i],
                                    recordIds = records,
                                    now = now,
                                    expanded = item.id in open && !reorder,
                                    reorder = reorder,
                                    current = item.id == current && !reorder,
                                    first = pos == 0,
                                    last = pos == bp.items.lastIndex,
                                    editing = editing,
                                    onEdit = { key -> editing = if (key in editing) editing - key else editing + key },
                                    onToggle = { open = if (item.id in open) open - item.id else open + item.id },
                                    onMenu = { sheet = WSheet.Menu(b.id, item.id) },
                                    onRate = { row, r ->
                                        editing = editing - rowKey(item, row.setNo)
                                        rate(app, b, item, row, r)
                                    },
                                )
                            }
                            if (!reorder) AddButton("+ упражнение в «$title»") { sheet = WSheet.Add(b.id, null) }
                        }
                    }
                    if (!reorder) {
                        // Незапланированное: ещё круг (встаёт перед заминкой) и заминка, если её нет в плане
                        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f)) { AddButton("+ круг") { sheet = WSheet.NewBlock(BlockRole.MAIN) } }
                            if (!s.hasCooldown) Box(Modifier.weight(1f)) { AddButton("+ заминка") { sheet = WSheet.NewBlock(BlockRole.COOLDOWN) } }
                        }
                    }
                }
                if (reorder) ReorderBar(Modifier.align(Alignment.BottomEnd), onCancel = { endReorder(keep = false) }, onKeep = { endReorder(keep = true) })
            }

            if (rest != null) {
                // Отдых перед подходом, где надо переставить, — на это время и плашка: что снять, что надеть.
                // Скрытая ✕ не возвращается до следующей перестановки, таймер остаётся
                val change = nextGear?.takeIf { it.step != null && it.need.itemId to it.need.pass != app.gearHidden }
                if (change != null) Column(Modifier.fillMaxWidth().background(C.Bar)) {
                    val b = change.need.block
                    Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) {
                        ChangePlate(app, gearRun, change, blockTitle(w.layout.blocks[b].role, w.layout.blocks[b].title, b), tints[b]) {
                            app.gearHidden = change.need.itemId to change.need.pass
                        }
                    }
                }
                RestBar(app, rest, now)
            }
        }

        when (val sh = sheet) {
            null -> {}
            WSheet.Tools -> Sheet({ sheet = null }) { ToolsSheet(app) }
            is WSheet.Menu -> {
                val b = s.block(sh.blockId)
                val item = b?.items?.firstOrNull { it.id == sh.itemId }
                if (b == null || item == null) {
                    sheet = null
                } else {
                    Sheet({ sheet = null }) {
                        MenuSheet(
                            app, b, item,
                            expanded = item.id in open,
                            onClose = { sheet = it },
                            onReorder = { orderBefore = app.session?.order.orEmpty(); reorder = true; sheet = null },
                            onExpand = { on -> open = if (on) open + item.id else open - item.id },
                        )
                    }
                }
            }
            is WSheet.Add -> Sheet({ sheet = null }) {
                AddSheet(app, if (sh.itemId == null) "Добавить упражнение" else "Заменить на…") { ex, prev ->
                    app.act { if (sh.itemId == null) addItem(sh.blockId, ex, prev) else replace(sh.blockId, sh.itemId, ex, prev) }
                    sheet = null
                }
            }
            is WSheet.NewBlock -> Sheet({ sheet = null }) {
                val cool = sh.role == BlockRole.COOLDOWN
                AddSheet(app, if (cool) "Заминка: первое упражнение" else "Новый круг: первое упражнение") { ex, prev ->
                    // Заминка — один подход растяжки; круг — три прохода, остальные упражнения подстроятся
                    app.act { addBlock(sh.role, ex, prev, sets = if (cool) 1 else EXTRA_PASSES) }
                    sheet = null
                }
            }
            is WSheet.Comment -> {
                val b = s.block(sh.blockId)
                val item = b?.items?.firstOrNull { it.id == sh.itemId }
                if (b == null || item == null) {
                    sheet = null
                } else {
                    Sheet({ sheet = null }) { CommentSheet(app, b, item) { sheet = null } }
                }
            }
            is WSheet.RemoveSet -> {
                val b = s.block(sh.blockId)
                val item = b?.items?.firstOrNull { it.id == sh.itemId }
                val rows = if (b == null || item == null) emptyList() else BlockPasses(b, s.sets).rows(item)
                if (b == null || item == null || rows.isEmpty()) {
                    sheet = null
                } else {
                    Sheet({ sheet = null }) { RemoveSetSheet(app, b, item, rows) { sheet = null } }
                }
            }
            is WSheet.ConfirmFinish -> Sheet({ sheet = null }) {
                Txt("Завершить тренировку?", ts(17.sp, weight = FontWeight.Bold))
                Txt(
                    "Не отмечено ${sh.undone} ${plural(sh.undone, "подход", "подхода", "подходов")} — в разборе они будут пропущенными.",
                    ts(14.sp, C.Soft),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("Продолжить", { sheet = null }, Modifier.weight(1f), Kind.Ghost)
                    Btn("Завершить", { sheet = null; finishNow() }, Modifier.weight(1f))
                }
            }
        }
    }
}

private fun undoneCount(passes: List<BlockPasses>) = passes.sumOf { bp -> bp.items.sumOf { item -> bp.rows(item).count { !it.done } } }
