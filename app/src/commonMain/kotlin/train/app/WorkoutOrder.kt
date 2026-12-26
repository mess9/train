package train.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Стрелка порядка: лаймовая, чтобы в режиме порядка её было видно сразу. */
@Composable
internal fun ArrowBtn(icon: Icon, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).tactile(C.Key, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Ico(icon, 20.dp, C.Lime, 2.5f) }
}

/** Плашка режима порядка в правом нижнем углу: «Закрепить» — оставить, «Отмена» — вернуть как было. */
@Composable
internal fun ReorderBar(modifier: Modifier, onCancel: () -> Unit, onKeep: () -> Unit) {
    Row(
        modifier.padding(12.dp).clip(RoundedCornerShape(Round.M)).background(C.Bar).border(1.dp, C.Border, RoundedCornerShape(Round.M)).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Btn("Отмена", onCancel, kind = Kind.Ghost)
        Btn("Закрепить", onKeep)
    }
}
