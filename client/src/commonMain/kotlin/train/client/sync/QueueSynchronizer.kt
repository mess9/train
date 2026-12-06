package train.client.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import train.client.Link
import train.client.SendResult
import train.client.linkOf
import train.core.Me
import train.core.Pending
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** Снимок только того состояния телефона, от которого зависит отправка очереди. */
data class QueueState(
    val key: String?,
    val userId: Uuid?,
    val pending: Pending?,
    val owner: Pair<String, Uuid>?,
    val paused: Boolean = false,
    val blocked: Boolean = false,
)

/**
 * Отправка очереди (ADR 0007/0008), без UI и хранилища. Применение ответа читает свежую сессию
 * у вызывающего: пока шёл запрос, подход мог измениться. После смены ключа или пользователя
 * старый ответ не применяется; оставшаяся запись повторится со своим прежним opId.
 */
class QueueSynchronizer(
    private val state: () -> QueueState,
    private val identify: suspend (String) -> Me,
    private val send: suspend (String, Pending) -> SendResult,
    private val onOwner: (Me, String) -> Unit,
    private val onResult: suspend (String, Pending, SendResult) -> Unit,
    private val onLink: (Link) -> Unit,
) {
    private val wakeUp = Channel<Unit>(Channel.CONFLATED)

    fun poke() {
        wakeUp.trySend(Unit)
    }

    suspend fun run() {
        var backoff = 2
        while (true) {
            currentCoroutineContext().ensureActive()
            val s = state()
            val key = s.key
            val pending = s.pending
            if (key == null || s.userId == null || s.paused || s.blocked || pending == null) {
                wakeUp.receive()
                continue
            }
            // Чей ключ, подтверждаем до первой отправки, а не после ответа сервера.
            val owner = s.owner
            if (owner?.first != key) {
                try {
                    val me = identify(key)
                    currentCoroutineContext().ensureActive()
                    if (state().key == key) onOwner(me, key)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (state().key != key) continue
                    onLink(linkOf(e).let { if (it == Link.ONLINE) Link.SERVER_ERROR else it })
                    waitForRetry(backoff)
                    backoff = (backoff * 2).coerceAtMost(60)
                }
                continue
            }
            if (s.userId != owner.second) {
                onLink(Link.OTHER_USER)
                wakeUp.receive()
                continue
            }
            val result = send(key, pending)
            currentCoroutineContext().ensureActive()
            val fresh = state()
            if (fresh.key != key || fresh.userId != s.userId || fresh.owner != owner) continue
            if (result is SendResult.Failed) {
                onLink(result.link)
                waitForRetry(backoff)
                backoff = (backoff * 2).coerceAtMost(60)
            } else {
                onResult(key, pending, result)
                if (result is SendResult.Accepted) backoff = 2
            }
        }
    }

    private suspend fun waitForRetry(seconds: Int) {
        withTimeoutOrNull(seconds.seconds) { wakeUp.receive() }
    }
}
