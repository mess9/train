package train.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import train.core.BackLayers

internal class AppNavigation(private val closeFinished: () -> Boolean) {
    // Навигация: стек экранов в такт истории браузера — «назад» на Android работает как в приложении.
    // Каждая запись истории помнит свою глубину; popstate сверяет стек с ней. Счётчика «пропустить
    // следующий popstate» нет: потерянное или лишнее событие не съедает следующее «назад».

    var stack by mutableStateOf(listOf<Screen>(Screen.Home))
        private set

    val screen get() = stack.last()

    val backLayers = BackLayers { syncBackDepth() }
    private val depth get() = stack.size - 1 + backLayers.size
    private var receivingPop = false

    private fun syncBackDepth() {
        if (!receivingPop) BackStack.sync(depth)
    }


    fun go(s: Screen) {
        stack = stack + s
        syncBackDepth()
    }

    /** Заменить текущий экран, не добавляя шаг «назад». */
    fun replace(s: Screen) {
        stack = stack.dropLast(1) + s
    }

    /** Вкладки нижней панели и выход из тренировки: стек сначала. */
    fun root(s: Screen) {
        stack = if (s == Screen.Home) listOf(Screen.Home) else listOf(Screen.Home, s)
        syncBackDepth()
    }

    fun back() {
        if (backLayers.back()) {
            syncBackDepth()
            return
        }
        if (stack.size <= 1) return
        // Закрыть нечего (тренировку забрали) — обычный шаг назад, иначе «назад» застрянет на экране
        if (screen != Screen.Finish || !closeFinished()) stack = stack.dropLast(1)
        syncBackDepth()
    }

    fun onPop() {
        var remaining = (depth - BackStack.depth()).coerceAtLeast(0)
        receivingPop = true
        try {
            while (remaining-- > 0) {
                val previous = depth
                back()
                if (depth >= previous) break // Занятый слой поглощает возврат.
            }
        } finally {
            receivingPop = false
            syncBackDepth()
        }
    }

}
