package train.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import train.client.ApiClient
import train.core.Me
import train.core.Measurement
import train.core.Records
import train.core.Session
import train.core.SetFact
import train.core.SyncRecord
import train.core.Workout
import train.core.withPending

internal class AppCache(private val storage: LocalStorage, private val currentSession: () -> Session?) {
    private val session get() = currentSession()
    var cache by mutableStateOf(storage.decode(CACHE_KEY, Cache.serializer()) ?: Cache())
        private set
    private fun pendingWorkoutIds(): Set<Uuid> = session?.outbox?.pending.orEmpty().mapNotNull {
        when (val r = it.record) {
            is Workout -> r.id
            is SetFact -> r.workoutId
            is Measurement -> r.workoutId
        }
    }.toSet()

    suspend fun fetchRecords(c: ApiClient, exclude: Uuid? = null): Records {
        val pending = pendingWorkoutIds()
        val local = cache.records
        return try {
            // Запрос и отправка очереди идут одновременно: учитываем её и до запроса, и после.
            c.records(exclude = exclude).withPending(local, pending, exclude)
                .withPending(cache.records, pendingWorkoutIds(), exclude)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            exclude?.let { cache.records.without(it) } ?: cache.records
        }
    }

    fun saveCache(c: Cache) {
        cache = c
        storage.encode(CACHE_KEY, Cache.serializer(), c)
    }

    /**
     * Неотправленное из очереди — поверх ответа сервера: обновление не прячет из истории и
     * замеров то, чего сервер ещё не видел.
     */
    fun withUnsent(c: Cache): Cache {
        val s = session?.takeIf { it.userId == c.me?.userId } ?: return c
        val local = s.outbox.pending.map { it.record }
        return c.copy(
            workouts = merged(c.workouts, local.filterIsInstance<Workout>()).sortedByDescending { it.startedAt },
            measurements = merged(c.measurements, local.filterIsInstance<Measurement>()).sortedByDescending { it.measuredAt },
        )
    }

    private fun <T : SyncRecord> merged(base: List<T>, newer: List<T>): List<T> {
        val ids = newer.map { it.id }.toSet()
        return base.filterNot { it.id in ids } + newer.filterNot { it.deleted }
    }

    /** Ответ сервера на отправку — сразу в историю и замеры, не дожидаясь обновления. */
    fun remember(server: SyncRecord) {
        val c = cache
        val next = when (server) {
            is Workout -> c.copy(workouts = merged(c.workouts, listOf(server)).sortedByDescending { it.startedAt })
            is Measurement -> c.copy(measurements = merged(c.measurements, listOf(server)).sortedByDescending { it.measuredAt })
            is SetFact -> return
        }
        saveCache(withUnsent(next))
    }


    suspend fun download(c: ApiClient, me: Me, now: Instant): Cache {
        val today = now.date()
        val plans = c.plans(today.minus(DatePeriod(days = 60)), today.plus(DatePeriod(days = 14)))
        val exercises = c.exercises()
        val workouts = c.workouts(today.minus(DatePeriod(days = 120)), null)
        val measurements = c.measurements()
        val lastSets = exercises.map { it.id }.chunked(40).flatMap { c.lastSets(it) }
        val records = fetchRecords(c)
        val profile = runCatching { c.profile() }.getOrNull() ?: cache.profile
        return Cache(me, plans, exercises, lastSets, workouts, measurements, now, profile, records)
    }
}
