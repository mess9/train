package train.app

/**
 * Звуки таймера и секундомера, одни у PWA и APK: файлы `commonMain/resources/signal/<имя>.wav` — 16 бит,
 * моно, [RATE] Гц, заголовок 44 байта. Источники — `signal/README.txt`. Хеша в имени нет, а Cloudflare
 * держит файл в кэше: меняешь запись — дай ей новое имя.
 */
internal object Signal {
    const val RATE = 44100

    /** Конец отдыха и ручного таймера — случайный затвор: по 1,4 с и одной громкости. */
    val finish = listOf("shotgun", "carbine", "garand")

    /** Секундомер на секунде [second]: тик-так, а четверть, половина и целая минута — своими звуками. */
    fun stopwatch(second: Long): String = when {
        second % 60 == 0L -> "sword"
        second % 30 == 0L -> "bell"
        second % 15 == 0L -> "zippo"
        second % 2 == 0L -> "tick"
        else -> "tock"
    }
}
