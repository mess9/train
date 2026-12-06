package train.client.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import train.client.ApiException
import train.client.Link
import train.client.SendResult
import train.core.Me
import train.core.Measurement
import train.core.Outbox
import train.core.Pending
import train.core.Session
import train.core.Workout
import train.core.WorkoutLayout
import train.core.accepted
import train.core.conflict
import train.core.measure
import train.core.newId
import train.core.taken
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid

@OptIn(ExperimentalCoroutinesApi::class)
class QueueSynchronizerTest {
    @Test
    fun confirmsOwnerBeforeSendingAndStopsWhenQueueIsEmpty() = runTest {
        val h = Phone()
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        assertEquals(listOf("identify", "send", "apply"), h.events)
        assertEquals(0, h.session.outbox.size)
        assertEquals(1, h.session.workout?.rev)
        h.sync.poke()
        runCurrent()
        assertEquals(1, h.sent.size)
    }

    @Test
    fun keyOfAnotherOwnerNeverReceivesQueuedRecords() = runTest {
        val h = Phone()
        val original = h.session
        h.identify = { Me(newId(), "another@example.test") }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        assertEquals(Link.OTHER_USER, h.link)
        assertTrue(h.sent.isEmpty())
        assertEquals(original, h.session)
    }

    @Test
    fun pausedAndRejectedQueuesWaitForExplicitWakeUp() = runTest {
        val h = Phone()
        h.paused = true
        h.blocked = true
        backgroundScope.launch { h.sync.run() }
        repeat(3) { h.sync.poke() }
        runCurrent()
        assertTrue(h.events.isEmpty())
        h.paused = false
        h.sync.poke()
        runCurrent()
        assertTrue(h.events.isEmpty())
        h.blocked = false
        h.sync.poke()
        runCurrent()
        assertEquals(1, h.sent.size)
    }

    @Test
    fun retriesUseExponentialDelayCappedAtOneMinute() = runTest {
        val h = Phone(confirmed = true)
        val sentAt = mutableListOf<Long>()
        h.send = { _, _ -> sentAt += testScheduler.currentTime; SendResult.Failed(Link.OFFLINE) }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        for (delay in listOf(2000L, 4000, 8000, 16000, 32000, 60000, 60000)) {
            val count = h.sent.size
            advanceTimeBy(delay - 1)
            runCurrent()
            assertEquals(count, h.sent.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(count + 1, h.sent.size)
        }
        assertEquals(listOf(0L, 2000, 6000, 14000, 30000, 62000, 122000, 182000), sentAt)
        assertEquals(1, h.session.outbox.size)
    }

    @Test
    fun wakingUpInterruptsBackoffWithoutWaitingForTimer() = runTest {
        val h = Phone(confirmed = true)
        h.send = { _, p -> if (h.sent.size == 1) SendResult.Failed(Link.OFFLINE) else SendResult.Accepted((p.record as Workout).copy(rev = 1)) }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        advanceTimeBy(500)
        h.sync.poke()
        runCurrent()
        assertEquals(2, h.sent.size)
        assertEquals(500L, testScheduler.currentTime)
        assertEquals(0, h.session.outbox.size)
    }

    @Test
    fun successfulSendResetsBackoffForNextRecord() = runTest {
        val h = Phone(confirmed = true)
        val m = Measurement(newId(), "weight", 70.0, "kg", at)
        h.session = h.session.measure(m)
        val sentAt = mutableListOf<Long>()
        h.send = { _, p ->
            sentAt += testScheduler.currentTime
            when (h.sent.size) {
                1, 3 -> SendResult.Failed(Link.SERVER_ERROR)
                2 -> SendResult.Accepted((p.record as Workout).copy(rev = 1))
                else -> SendResult.Accepted(m.copy(rev = 1))
            }
        }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        advanceTimeBy(2000)
        runCurrent()
        advanceTimeBy(2000)
        runCurrent()
        assertEquals(listOf(0L, 2000, 2000, 4000), sentAt)
        assertEquals(0, h.session.outbox.size)
    }

    @Test
    fun rejectedRecordBlocksFollowingOnesUntilRemoved() = runTest {
        val h = Phone(confirmed = true)
        val m = Measurement(newId(), "weight", 70.0, "kg", at)
        h.session = h.session.measure(m)
        h.send = { _, p -> if (p.record is Workout) SendResult.Rejected(400, "отклонено") else SendResult.Accepted(m.copy(rev = 1)) }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        h.sync.poke()
        runCurrent()
        assertEquals(1, h.sent.size)
        assertEquals(2, h.session.outbox.size)
        h.session = h.session.copy(outbox = h.session.outbox.copy(pending = h.session.outbox.pending.drop(1)))
        h.blocked = false
        h.sync.poke()
        runCurrent()
        assertEquals(2, h.sent.size)
        assertEquals(0, h.session.outbox.size)
    }

    @Test
    fun conflictIsAppliedBeforeRetryingWithNewRevision() = runTest {
        val h = Phone(confirmed = true)
        h.send = { _, p ->
            if (h.sent.size == 1) SendResult.Conflict((p.record as Workout).copy(rev = 5))
            else SendResult.Accepted((p.record as Workout).copy(rev = 6))
        }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        assertEquals(listOf(0L, 5L), h.sent.map { it.baseRev })
        assertNotEquals(h.sent[0].opId, h.sent[1].opId)
        assertEquals(6, h.session.workout?.rev)
        assertEquals(0, h.session.outbox.size)
    }

    @Test
    fun responseMergesIntoEditedSessionInsteadOfRequestSnapshot() = runTest {
        val h = Phone(confirmed = true)
        val response = CompletableDeferred<SendResult>()
        h.send = { _, _ -> response.await() }
        h.beforeResult = { h.paused = true }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        val edited = h.workout.copy(comment = "правка во время отправки")
        h.session = h.session.copy(workout = edited, outbox = h.session.outbox.put(edited))
        response.complete(SendResult.Accepted(h.workout.copy(rev = 1)))
        runCurrent()
        val next = h.session.outbox.next()!!
        assertEquals(1, next.baseRev)
        assertEquals(edited.comment, (next.record as Workout).comment)
        assertEquals(edited.comment, h.session.workout?.comment)
        assertEquals(1, h.sent.size)
    }

    @Test
    fun changingKeyDuringRequestDoesNotApplyOldResponse() = runTest {
        val h = Phone(confirmed = true)
        val response = CompletableDeferred<SendResult>()
        h.send = { _, _ -> response.await() }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        val before = h.session
        h.key = "new-key"
        h.owner = "new-key" to h.user
        h.paused = true
        response.complete(SendResult.Accepted(h.workout.copy(rev = 1)))
        runCurrent()
        assertEquals(before, h.session)
        assertTrue(h.results.isEmpty())
    }

    @Test
    fun changingUserDuringRequestKeepsNewSessionIntact() = runTest {
        val h = Phone(confirmed = true)
        val response = CompletableDeferred<SendResult>()
        h.send = { _, _ -> response.await() }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        val replacement = Session(newId())
        h.session = replacement
        response.complete(SendResult.Accepted(h.workout.copy(rev = 1)))
        runCurrent()
        assertEquals(replacement, h.session)
        assertTrue(h.results.isEmpty())
    }

    @Test
    fun cancellationDuringSendIsNotReportedAsNetworkFailure() = runTest {
        val h = Phone(confirmed = true)
        h.send = { _, _ -> CompletableDeferred<SendResult>().await() }
        val job = backgroundScope.launch { h.sync.run() }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(Link.ONLINE, h.link)
        assertTrue(h.results.isEmpty())
        assertEquals(1, h.session.outbox.size)
    }

    @Test
    fun cancellationDuringIdentificationDoesNotStartRetry() = runTest {
        val h = Phone()
        h.identify = { throw CancellationException("отмена") }
        val job = backgroundScope.launch { h.sync.run() }
        runCurrent()
        assertTrue(job.isCancelled)
        assertEquals(Link.ONLINE, h.link)
        assertTrue(h.sent.isEmpty())
        assertEquals(1, h.session.outbox.size)
    }

    @Test
    fun responseArrivingAfterCancellationIsNotApplied() = runTest {
        val h = Phone(confirmed = true)
        val response = CompletableDeferred<SendResult>()
        h.send = { _, _ -> withContext(NonCancellable) { response.await() } }
        val job = backgroundScope.launch { h.sync.run() }
        runCurrent()
        job.cancel()
        response.complete(SendResult.Accepted(h.workout.copy(rev = 1)))
        runCurrent()
        assertTrue(job.isCancelled)
        assertTrue(h.results.isEmpty())
        assertEquals(1, h.session.outbox.size)
    }

    @Test
    fun identificationFailureRetriesWithoutSendingUnconfirmedRecords() = runTest {
        val h = Phone()
        var attempts = 0
        h.identify = {
            if (++attempts == 1) throw ApiException(503, "временная ошибка сервера")
            Me(h.user, "owner@example.test")
        }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        assertEquals(Link.SERVER_ERROR, h.link)
        assertTrue(h.sent.isEmpty())
        advanceTimeBy(2000)
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(1, h.sent.size)
        assertEquals(0, h.session.outbox.size)
    }

    @Test
    fun identificationFailureForOldKeyDoesNotChangeNewConnectionState() = runTest {
        val h = Phone()
        val response = CompletableDeferred<Me>()
        h.identify = { response.await() }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        h.key = "new-key"
        h.paused = true
        response.completeExceptionally(IllegalStateException("ответ для старого ключа"))
        runCurrent()
        assertEquals(Link.ONLINE, h.link)
        assertTrue(h.sent.isEmpty())
    }

    @Test
    fun takenWorkoutIsForwardedToHostAndNotRetried() = runTest {
        val h = Phone(confirmed = true)
        h.send = { _, _ -> SendResult.Taken(h.workout.id) }
        backgroundScope.launch { h.sync.run() }
        runCurrent()
        assertEquals(listOf<SendResult>(SendResult.Taken(h.workout.id)), h.results)
        assertEquals(0, h.session.outbox.size)
        assertEquals(null, h.session.workout)
    }

    private class Phone(confirmed: Boolean = false) {
        val user = newId()
        val workout = Workout(newId(), startedAt = at, layout = WorkoutLayout(emptyList()))
        var session = Session(user, workout = workout, outbox = Outbox().put(workout))
        var key: String? = "key"
        var owner: Pair<String, Uuid>? = if (confirmed) "key" to user else null
        var paused = false
        var blocked = false
        var link = Link.ONLINE
        val events = mutableListOf<String>()
        val sent = mutableListOf<Pending>()
        val results = mutableListOf<SendResult>()
        var identify: suspend (String) -> Me = { Me(user, "owner@example.test") }
        var send: suspend (String, Pending) -> SendResult = { _, p -> SendResult.Accepted((p.record as Workout).copy(rev = 1)) }
        var beforeResult: (() -> Unit)? = null
        val sync = QueueSynchronizer(
            state = { QueueState(key, session.userId, session.outbox.next(), owner, paused, blocked) },
            identify = { events += "identify"; identify(it) },
            send = { k, p -> events += "send"; sent += p; send(k, p) },
            onOwner = { me, k -> owner = k to me.userId },
            onLink = { link = it },
            onResult = { _, p, r ->
                events += "apply"
                results += r
                beforeResult?.invoke()
                when (r) {
                    is SendResult.Accepted -> session = session.accepted(p, r.server)
                    is SendResult.Conflict -> session = session.conflict(r.server, r.serverOp)
                    is SendResult.Rejected -> blocked = true
                    is SendResult.Taken -> session = session.taken(r.workoutId)
                    is SendResult.Failed -> error("ошибка сети обрабатывается отправителем")
                }
            },
        )
    }

    private companion object {
        val at = Instant.parse("2026-11-01T12:00:00Z")
    }
}
