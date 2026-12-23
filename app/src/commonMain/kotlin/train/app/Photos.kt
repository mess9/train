package train.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import train.core.Photo
import train.core.comparisonGroups
import kotlin.time.Instant
import kotlin.uuid.Uuid

// Фото прогресса: камера и галерея телефона, лист перед загрузкой, сетка и просмотр

val poses = listOf("front" to "Спереди", "side" to "Сбоку", "back" to "Сзади")

private const val PHOTO_COLUMNS = 3
private const val GALLERY_ROWS = 3
private const val PHOTO_ASPECT_RATIO = 0.8f
private val photoGap = 6.dp

fun poseLabel(pose: String?): String? = pose?.let { p -> poses.firstOrNull { it.first == p }?.second ?: p }

/** Полдень того дня по часам телефона: фото задним числом без времени. */
fun LocalDate.noon(): Instant = atTime(12, 0).toInstant(TimeZone.currentSystemDefault())

/** Снять или выбрать фото. [workoutId] — фото этой тренировки. */
@Composable
fun PhotoButtons(app: AppState, workoutId: Uuid?) {
    val p = app.progress
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PhotoBtn(Icon.Camera, "Камера", Modifier.weight(1f)) { p.pick(camera = true, workoutId) }
        PhotoBtn(Icon.Image, "Из галереи", Modifier.weight(1f)) { p.pick(camera = false, workoutId) }
    }
    when (p.picking) {
        Picking.Waiting -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt("Жду фото…", T.meta, Modifier.weight(1f))
            Txt("Отмена", ts(13.sp, C.Muted, FontWeight.SemiBold), Modifier.clip(RoundedCornerShape(8.dp)).tap(p::stopPicking).padding(6.dp))
        }
        Picking.Compressing -> Txt("Сжимаю фото…", T.meta, Modifier.padding(top = 8.dp))
        Picking.None -> p.pickError?.let { Txt(it, ts(13.sp, C.Danger), Modifier.padding(top = 8.dp)) }
    }
}

@Composable
private fun PhotoBtn(icon: Icon, label: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.tactile(C.Key, onClick = onClick).padding(vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ico(icon, 20.dp)
        Txt(label, ts(14.sp, C.Text, FontWeight.SemiBold))
    }
}

/** Миниатюры в сетку по 3; тап — на весь экран. */
@Composable
fun PhotoGrid(app: AppState, photos: List<Photo>, columns: Int = PHOTO_COLUMNS) {
    Column(verticalArrangement = Arrangement.spacedBy(photoGap)) {
        photos.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(photoGap)) {
                row.forEach { PhotoTile(app, it, Modifier.weight(1f)) }
                repeat(columns - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/** Галерея замеров: три ряда с собственной прокруткой, справа — переходы к месяцам съёмки. */
@Composable
fun PhotoGallery(app: AppState, photos: List<Photo>) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    val galleryWidth = Modifier.widthIn(max = 420.dp).fillMaxWidth()
    Row(
        galleryWidth.clip(RoundedCornerShape(14.dp)).background(C.Panel)
            .tap { expanded = !expanded }
            .semantics {
                role = Role.Button
                stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто"
            }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Ico(Icon.Image, 20.dp, C.Lime)
        Txt("Галерея · ${photos.size} фото", T.strong, Modifier.weight(1f))
        Ico(if (expanded) Icon.Up else Icon.Down, 18.dp, C.Muted)
    }
    if (!expanded) return

    val months = remember(photos) {
        buildList<PhotoMonth> {
            photos.forEachIndexed { index, photo ->
                val date = photo.takenAt.date()
                val month = LocalDate(date.year, date.month, 1)
                if (lastOrNull()?.date != month) add(PhotoMonth(month, index))
            }
        }
    }
    val showTimeline = photos.size > PHOTO_COLUMNS * GALLERY_ROWS && months.size > 1
    val timelineWidth = 52.dp
    val timelineGap = 8.dp
    Gap(8.dp)
    BoxWithConstraints(galleryWidth) {
        val gridWidth = if (showTimeline) maxWidth - timelineWidth - timelineGap else maxWidth
        val tileHeight = (gridWidth - photoGap * (PHOTO_COLUMNS - 1)) / PHOTO_COLUMNS / PHOTO_ASPECT_RATIO
        val rows = ((photos.lastIndex / PHOTO_COLUMNS) + 1).coerceAtMost(GALLERY_ROWS)
        Row(
            Modifier.fillMaxWidth().height(tileHeight * rows + photoGap * (rows - 1)),
            horizontalArrangement = Arrangement.spacedBy(timelineGap),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(PHOTO_COLUMNS),
                modifier = Modifier.weight(1f).fillMaxHeight(),
                state = grid,
                horizontalArrangement = Arrangement.spacedBy(photoGap),
                verticalArrangement = Arrangement.spacedBy(photoGap),
            ) {
                items(photos, key = { it.id.toString() }) { PhotoTile(app, it, Modifier) }
            }
            if (showTimeline) PhotoTimeline(months, grid, Modifier.width(timelineWidth).fillMaxHeight())
        }
    }
}

private val calm = ColorFilter.colorMatrix(
    ColorMatrix().apply { setToSaturation(0.42f) }.also { m ->
        // Чуть темнее и холоднее — в тон графиту экрана
        listOf(0.86f, 0.89f, 0.94f).forEachIndexed { row, k -> for (col in 0..2) m[row, col] *= k }
    },
)

/** Превью приглушены и темнеют к углам: снимок не должен кричать громче цифр. Открытый — как снят. */
@Composable
fun PhotoThumb(image: ImageBitmap) =
    Image(image, null, Modifier.fillMaxSize().vignette(), contentScale = ContentScale.Crop, colorFilter = calm)

/** Первый и последний снимок одного ракурса рядом. */
@Composable
fun PhotoPair(app: AppState, photos: List<Photo>) {
    val shots = remember(photos) { comparisonGroups(photos).firstOrNull()?.photos } ?: return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PhotoTile(app, shots.last(), Modifier.weight(1f))
        PhotoTile(app, shots.first(), Modifier.weight(1f))
    }
}

private data class PhotoMonth(val date: LocalDate, val firstPhoto: Int)

@Composable
private fun PhotoTimeline(months: List<PhotoMonth>, grid: LazyGridState, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val timeline = rememberLazyListState()
    val visibleMonths by remember(months, grid) {
        derivedStateOf {
            val first = grid.firstVisibleItemIndex
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: first
            months.indexOfLast { it.firstPhoto <= first }..months.indexOfLast { it.firstPhoto <= last }
        }
    }
    LaunchedEffect(visibleMonths) {
        if (timeline.layoutInfo.visibleItemsInfo.none { it.index in visibleMonths }) {
            timeline.scrollToItem(visibleMonths.first)
        }
    }
    LazyColumn(
        modifier.clip(RoundedCornerShape(10.dp)).background(C.Panel),
        state = timeline,
    ) {
        itemsIndexed(months, key = { _, month -> month.date.toString() }) { index, month ->
            val visible = index in visibleMonths
            val label = month.date.monthAlone()
            Column(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (visible) C.Field else Color.Transparent)
                    .tap { scope.launch { grid.scrollToItem(month.firstPhoto) } }
                    .semantics {
                        role = Role.Button
                        contentDescription = "Фото за $label ${month.date.year}"
                        if (visible) stateDescription = "Виден в галерее"
                    },
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Txt(label, ts(12.sp, if (visible) C.Lime else C.Soft, FontWeight.SemiBold))
                Txt(month.date.year.toString(), T.small)
            }
        }
    }
}

@Composable
private fun PhotoTile(app: AppState, photo: Photo, modifier: Modifier) {
    LaunchedEffect(photo.id) { app.progress.thumb(photo.id) }
    val img = app.progress.thumbs[photo.id]
    Box(modifier.aspectRatio(PHOTO_ASPECT_RATIO).clip(RoundedCornerShape(10.dp)).background(C.Field).tap { app.progress.open(photo.id) }) {
        if (img != null) PhotoThumb(img)
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Ico(Icon.Image, 24.dp, C.Faint) }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 3.dp)) {
            Txt(photo.takenAt.date().dayMonth() + (poseLabel(photo.pose)?.let { " · " + it.lowercase() } ?: ""), ts(10.sp, C.Soft), maxLines = 1)
        }
    }
}

/** Поверх любого экрана: лист нового фото и просмотр открытого. */
@Composable
fun PhotoOverlays(app: AppState) {
    val p = app.progress
    BackPriority(1000) {
        BackLayer(enabled = p.picking != Picking.None, dismissEnabled = p.picking == Picking.Waiting) { p.stopPicking() }
        p.draft?.let { DraftSheet(app, it) }
    }
    p.opened?.let { (id, img) -> BackPriority(2000) { Viewer(app, p.photos.firstOrNull { it.id == id }, id, img) } }
}

@Composable
private fun DraftSheet(app: AppState, d: PhotoDraft) {
    val p = app.progress
    val shot = d.takenAt.date()
    val today = app.today()
    var day by remember(d.id) { mutableStateOf(minOf(shot, today)) }
    var pose by remember(d.id) { mutableStateOf<String?>(null) }
    var picking by remember(d.id) { mutableStateOf(false) }
    if (picking) LaunchedEffect(Unit) {
        // Системный выбор даты отвечает строкой в bridge: опрашиваем, пока лист открыт
        repeat(600) {
            val s = takeDate()
            if (s.isNotEmpty()) {
                runCatching { LocalDate.parse(s) }.getOrNull()?.let { day = minOf(it, today) }
                picking = false
                return@LaunchedEffect
            }
            delay(200)
        }
        picking = false
    }
    Sheet(p::discard, dismissEnabled = !p.uploading) {
        Txt(if (d.workoutId != null) "Фото к тренировке" else "Фото прогресса", T.strong)
        Box(Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(12.dp)).background(C.Bg), contentAlignment = Alignment.Center) {
            if (d.preview != null) Image(d.preview, null, Modifier.fillMaxWidth().heightIn(max = 300.dp), contentScale = ContentScale.Fit)
            else Txt("Превью нет — браузер не показывает этот формат, но сервер фото примет", T.meta, Modifier.padding(20.dp))
        }
        Txt("Когда снято", ts(13.sp, C.Muted, FontWeight.Medium))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconBtn(Icon.Back, { day = day.minus(DatePeriod(days = 1)) }, 40.dp, label = "День раньше")
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(C.Field)
                    .tap { picking = true; pickDate(day.toString(), today.toString()) }.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ico(Icon.Calendar, 18.dp, C.Muted)
                Txt(if (day == today) "Сегодня" else day.short(), ts(15.sp, weight = FontWeight.SemiBold))
            }
            IconBtn(Icon.Next, { if (day < today) day = day.plus(DatePeriod(days = 1)) }, 40.dp, if (day < today) C.Soft else C.Dash, label = "День позже")
        }
        Txt("Ракурс", ts(13.sp, C.Muted, FontWeight.Medium))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            poses.forEach { (v, label) ->
                Btn(label, { pose = if (pose == v) null else v }, Modifier.weight(1f), if (pose == v) Kind.ChipOn else Kind.Chip)
            }
        }
        p.uploadError?.let { Txt(it, ts(13.sp, if (p.waitingForNetwork) C.Warn else C.Danger)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Не сохранять", p::discard, Modifier.weight(1f), Kind.Ghost, enabled = !p.uploading)
            Btn(
                when {
                    p.uploading -> "Загружаю…"
                    p.uploadError != null -> "Ещё раз"
                    else -> "Сохранить"
                },
                // Тот же день, что у файла, — точное время снимка; другой день — полдень
                { p.upload(if (day == shot) d.takenAt else day.noon(), pose) },
                Modifier.weight(1f), enabled = !p.uploading,
            )
        }
    }
}

@Composable
private fun Viewer(app: AppState, photo: Photo?, id: Uuid, img: androidx.compose.ui.graphics.ImageBitmap?) {
    val p = app.progress
    var confirm by remember(id) { mutableStateOf(false) }
    BackLayer { p.closePhoto() }
    BackLayer(enabled = confirm, priority = 10) { confirm = false }
    Box(Modifier.fillMaxSize().background(Color.Black).tapQuiet {}) {
        if (img != null) Image(img, null, Modifier.fillMaxSize().padding(top = 64.dp, bottom = 96.dp), contentScale = ContentScale.Fit)
        else Txt("Загружаю…", T.meta, Modifier.align(Alignment.Center))
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                photo?.let {
                    Txt(it.takenAt.date().long(), T.strong)
                    val sub = listOfNotNull(poseLabel(it.pose), if (it.workoutId != null) "с тренировки" else null).joinToString(" · ")
                    if (sub.isNotEmpty()) Txt(sub, T.meta)
                }
            }
            IconBtn(Icon.Close, p::closePhoto, label = "Закрыть")
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            p.deleteError?.let { Txt(it, ts(13.sp, C.Danger)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (confirm) {
                    Btn("Оставить", { confirm = false }, Modifier.weight(1f), Kind.Ghost)
                    Btn("Удалить", { p.delete(id) }, Modifier.weight(1f))
                } else {
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(C.Field).tap { confirm = true }.padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Ico(Icon.Trash, 18.dp, C.Danger)
                        Txt("В корзину", ts(14.sp, C.Danger, FontWeight.SemiBold))
                    }
                }
            }
        }
    }
}
