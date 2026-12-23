package train.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Clock
import train.core.RestTimer
import train.core.TOOLS_KEY
import train.core.REST_KEY
import train.core.Tools
import train.core.loadRest

internal class WorkoutClocks(private val storage: LocalStorage, active: Boolean) {
    // Отдых и таймеры пишутся на диск при каждой смене: обновление APK или выгрузка приложения
    // системой посреди отдыха не сбрасывают полоску и сигнал. Отдых — только у идущей тренировки.
    private var restState by mutableStateOf(if (active) storage.loadRest(Clock.System.now()) else null)
    var rest: RestTimer?
        get() = restState
        set(v) {
            if (v == restState) return
            restState = v
            if (v == null) storage.remove(REST_KEY) else storage.encode(REST_KEY, RestTimer.serializer(), v)
        }
    private var toolsState by mutableStateOf(storage.decode(TOOLS_KEY, Tools.serializer()) ?: Tools())
    var tools: Tools
        get() = toolsState
        set(v) {
            if (v == toolsState) return
            toolsState = v
            storage.encode(TOOLS_KEY, Tools.serializer(), v)
        }
}
