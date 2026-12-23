package train.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.KSerializer
import train.core.SESSION_KEY
import train.core.Session
import train.core.Storage
import train.core.TrainJson

/** Не пишем значения и ключи доступа в лог. Повреждённую сессию нельзя заменить пустой. */
internal class LocalStorage(private val disk: Storage) : Storage {
    var errors by mutableStateOf(0)
        private set
    var warning by mutableStateOf<String?>(null)
        private set
    var blocked = false
        private set

    private fun failed(key: String, operation: String, e: Throwable) {
        errors++
        val quota = e.message == "QuotaExceededError"
        println("event=storage_error operation=$operation count=$errors quota=$quota session=${key == SESSION_KEY}")
        if (key == SESSION_KEY && operation != "write") blocked = true
        if (blocked) warning = "Не удалось прочитать тренировку и очередь. Не очищай данные приложения. Проверь доступ к хранилищу и перезапусти."
        else if (key == SESSION_KEY) warning = "Тренировка не сохранена на устройстве. Не закрывай приложение до отправки очереди."
        else if (warning == null) warning = when {
            quota -> "Хранилище заполнено. Освободи место без очистки данных приложения. Офлайн-данные могут устареть."
            key == CACHE_KEY -> "Ошибка кэша. Без сети данные могут быть неполными."
            else -> "Ошибка хранилища. Часть данных может не сохраниться."
        }
    }

    override fun read(key: String): String? = runCatching { disk.read(key) }
        .onFailure { failed(key, "read", it) }.getOrNull()

    override fun write(key: String, value: String) {
        runCatching { disk.write(key, value) }.onFailure { failed(key, "write", it) }
    }

    override fun remove(key: String) {
        runCatching { disk.remove(key) }.onFailure { failed(key, "remove", it) }
    }

    fun <T> decode(key: String, serializer: KSerializer<T>): T? = read(key)?.let { raw ->
        runCatching { TrainJson.decodeFromString(serializer, raw) }
            .onFailure { failed(key, "decode", it) }.getOrNull()
    }

    fun <T> encode(key: String, serializer: KSerializer<T>, value: T) {
        runCatching { write(key, TrainJson.encodeToString(serializer, value)) }
            .onFailure { failed(key, "encode", it) }
    }

    fun session() = decode(SESSION_KEY, Session.serializer())

    fun saveSession(value: Session) {
        check(!blocked)
        encode(SESSION_KEY, Session.serializer(), value)
    }
}
