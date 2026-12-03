package train.core

import kotlin.time.Instant

/** Хранилище строк по ключу. В браузере — `localStorage`: запись синхронная (ADR 0007). */
interface Storage {
    fun read(key: String): String?

    fun write(key: String, value: String)

    fun remove(key: String)
}

/** Ключ документа [Session]: тренировка и очередь. Его потеря — потеря неотправленного. */
const val SESSION_KEY = "session"

fun Storage.loadSession(): Session? =
    read(SESSION_KEY)?.let { runCatching { TrainJson.decodeFromString(Session.serializer(), it) }.getOrNull() }

fun Storage.saveSession(s: Session) = write(SESSION_KEY, TrainJson.encodeToString(Session.serializer(), s))

/**
 * Отдых и таймер с секундомером — отдельно от сессии: их потерять не страшно, и правило
 * совместимости сессии (ADR 0007) на них не распространяется.
 */
const val REST_KEY = "rest"
const val TOOLS_KEY = "tools"

/** Отдых после перезапуска: истёкший обратный отсчёт уже не показываем. Открытый — идёт дальше. */
fun Storage.loadRest(now: Instant): RestTimer? =
    read(REST_KEY)?.let { runCatching { TrainJson.decodeFromString(RestTimer.serializer(), it) }.getOrNull() }
        ?.takeIf { r -> r.until.let { it == null || it > now } }

fun Storage.saveRest(r: RestTimer?) =
    if (r == null) remove(REST_KEY) else write(REST_KEY, TrainJson.encodeToString(RestTimer.serializer(), r))

fun Storage.loadTools(): Tools =
    read(TOOLS_KEY)?.let { runCatching { TrainJson.decodeFromString(Tools.serializer(), it) }.getOrNull() } ?: Tools()

fun Storage.saveTools(t: Tools) = write(TOOLS_KEY, TrainJson.encodeToString(Tools.serializer(), t))
