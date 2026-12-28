package train.cli

import com.github.ajalt.clikt.command.parse
import com.github.ajalt.clikt.testing.CliktCommandTestResult
import com.github.ajalt.clikt.testing.test
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import kotlinx.serialization.builtins.ListSerializer
import train.core.BODYWEIGHT
import train.core.Block
import train.core.BlockItem
import train.core.DoneSet
import train.core.HistorySession
import train.core.Rating
import train.core.TargetSet
import train.core.Coach
import train.core.Comparison
import train.core.Exercise
import train.core.HealthDay
import train.core.HealthExcluded
import train.core.HealthExclusion
import train.core.HealthExclusionCreate
import train.core.HealthReport
import train.core.ExerciseHistory
import train.core.JournalEntry
import train.core.JournalPut
import train.core.Measurement
import train.core.Profile
import train.core.Plan
import train.core.PlanBody
import train.core.PlanStatus
import train.core.EquipmentStep
import train.core.Trash
import train.core.RecordType
import train.core.Totals
import train.core.TrainJson
import train.core.newId
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/** Текстовый вывод для агента (ADR 0014): brief, compare, history, weeks, journal. */
class AgentCliTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val env = mapOf("GYM_API_KEY" to "k", "GYM_CONFIG" to Files.createTempDirectory("gym").resolve("none").toString())
    private val bench = Exercise(newId(), "Жим")

    private fun run(vararg args: String, reply: (HttpRequestData) -> String): CliktCommandTestResult {
        val engine = MockEngine { req ->
            requests += req
            respond(reply(req), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val cmd = train.cli.gym { HttpClient(engine) }
        return cmd.test(args.toList(), envvars = env) { runBlocking { cmd.parse(it) } }
    }

    private val comparison = Comparison(
        workoutId = newId(),
        startedAt = Instant.parse("2026-11-11T10:00:00Z"),
        date = LocalDate(2026, 11, 11),
        totals = Totals(durationSec = 3600, setsPlanned = 0, setsDone = 0, setsSkipped = 0, setsAdded = 0, workSets = 0, volumeKg = 0.0, volumeUnknownSets = 0, timeUnderLoadSec = 0),
        blocks = emptyList(),
        previous = emptyList(),
    )

    @Test
    fun compareIsTextByDefault() {
        val json = TrainJson.encodeToString(Comparison.serializer(), comparison)
        val text = run("compare", comparison.workoutId.toString()) { json }
        assertEquals(0, text.statusCode, text.stderr)
        assertTrue(text.stdout.startsWith("ср 11.11.2026 · 60 мин · тренировка ${comparison.workoutId}"), text.stdout)
        val raw = run("compare", comparison.workoutId.toString(), "--json") { json }
        assertEquals(comparison, TrainJson.decodeFromString(Comparison.serializer(), raw.stdout))
    }

    @Test
    fun historyWithoutIdsAsksProgram() {
        val h = ExerciseHistory(bench.id, bench.nameRu, RecordType.WEIGHT_REPS, sessions = 0, recent = emptyList())
        val r = run("history", "--recent", "3") { TrainJson.encodeToString(ListSerializer(ExerciseHistory.serializer()), listOf(h)) }
        assertEquals(0, r.statusCode, r.stderr)
        assertEquals("/api/history", requests.single().url.encodedPath)
        assertEquals("3", requests.single().url.parameters["recent"])
        assertEquals(null, requests.single().url.parameters["ids"])
        assertEquals("Жим · вес×повторы · не делал · id ${bench.id}\n", r.stdout)
    }

    private fun entry(put: JournalPut, id: kotlin.uuid.Uuid) = TrainJson.encodeToString(
        JournalEntry.serializer(),
        JournalEntry(id, put.date, put.decision, put.reason, put.review, exerciseIds = put.exerciseIds, revises = put.revises, createdAt = Instant.parse("2026-11-11T12:00:00Z")),
    )

    @Test
    fun journalAddNeedsAllThreeKeys() {
        val old = newId()
        val r = run(
            "journal", "add", "--decision", "держать 40 кг", "--reason", "два ✕ на 10-м", "--review", "три ✓ подряд",
            "--revises", old.toString(), "--exercise", bench.id.toString(), "--date", "2026-11-11",
        ) { req ->
            if (req.method == HttpMethod.Put) {
                val put = TrainJson.decodeFromString(JournalPut.serializer(), (req.body as TextContent).text)
                assertEquals(listOf("держать 40 кг", "два ✕ на 10-м", "три ✓ подряд"), listOf(put.decision, put.reason, put.review))
                assertEquals(listOf(old), put.revises)
                entry(put, kotlin.uuid.Uuid.parse(req.url.encodedPath.substringAfterLast('/')))
            } else TrainJson.encodeToString(Exercise.serializer(), bench)
        }
        assertEquals(0, r.statusCode, r.stderr)
        assertEquals(HttpMethod.Put, requests.first().method)
        assertTrue(r.stdout.startsWith("11.11.2026 [Жим] решение: «держать 40 кг»\n  почему: «два ✕ на 10-м»\n  пересмотр: «три ✓ подряд»\n"), r.stdout)
        assertTrue("пересматривает $old" in r.stdout, r.stdout)

        requests.clear()
        val missing = run("journal", "add", "--decision", "держать", "--reason", "так") { "{}" }
        assertEquals(1, missing.statusCode)
        assertTrue("--review" in missing.stderr, missing.stderr)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun journalListDeletedAndRestore() {
        run("journal", "list", "--deleted") { "[]" }
        assertEquals("true", requests.single().url.parameters["deleted"])
        assertEquals(null, requests.single().url.parameters["active"])
        requests.clear()
        val id = newId()
        val r = run("journal", "restore", id.toString()) {
            entry(JournalPut(LocalDate(2026, 11, 11), "a", "b", "c"), id)
        }
        assertEquals(0, r.statusCode, r.stderr)
        assertEquals(HttpMethod.Post, requests.single().method)
        assertEquals("/api/journal/$id/restore", requests.single().url.encodedPath)
    }

    @Test
    fun trashListOnly() {
        val e = JournalEntry(newId(), LocalDate(2026, 11, 11), "a", "b", "c", createdAt = Instant.parse("2026-11-11T12:00:00Z"))
        val w = TrainJson.encodeToString(Trash.serializer(), Trash(journal = listOf(e)))
        val all = TrainJson.decodeFromString(Trash.serializer(), run("trash", "list") { w }.stdout)
        assertEquals(listOf(e), all.journal)
        val plans = run("trash", "list", "--only", "plans") { w }
        assertEquals(0, plans.statusCode, plans.stderr)
        assertEquals(Trash(), TrainJson.decodeFromString(Trash.serializer(), plans.stdout))
        assertEquals(1, run("trash", "list", "--only", "кошки") { w }.statusCode)
    }

    @Test
    fun briefShowsEquipmentInAgentOrderWithExerciseNames() {
        val plan = Plan(newId(), LocalDate(2026, 11, 22), "План", 1, PlanBody(emptyList(), equipment = listOf(
            EquipmentStep(setup = "гантели 2×12,5"),
            EquipmentStep(exerciseId = bench.id, setup = "гриф 1×15"),
            EquipmentStep(exerciseId = bench.id, at = "Круг 2", setup = "доска"),
        )), PlanStatus.PLANNED)
        val r = run("brief") { req ->
            when (req.url.encodedPath) {
                "/api/profile" -> "{}"
                "/api/measurements" -> TrainJson.encodeToString(ListSerializer(Measurement.serializer()),
                    listOf(Measurement(newId(), BODYWEIGHT, 80.5, "kg", Instant.parse("2026-11-11T10:00:00Z"))))
                "/api/plans" -> TrainJson.encodeToString(ListSerializer(Plan.serializer()), listOf(plan))
                "/api/exercises/${bench.id}" -> TrainJson.encodeToString(Exercise.serializer(), bench)
                else -> "[]"
            }
        }
        assertEquals(0, r.statusCode, r.stderr)
        assertTrue("\nвес тела 80.5 кг" in r.stdout, r.stdout)
        assertTrue("\n  Начало → гантели 2×12,5\n  Жим → гриф 1×15\n  Круг 2 → доска" in r.stdout, r.stdout)
        assertEquals(1, requests.count { it.url.encodedPath == "/api/exercises/${bench.id}" })
    }

    @Test
    fun briefHasAllSections() {
        val r = run("brief") { req ->
            when (req.url.encodedPath) {
                "/api/profile" -> TrainJson.encodeToString(Profile.serializer(), Profile(equipment = "гантели до 15 кг"))
                else -> "[]"
            }
        }
        assertEquals(0, r.statusCode, r.stderr)
        // Легенда — в самом выводе; под каждым заголовком — строка «> …» о том, как читать раздел
        assertTrue(r.stdout.startsWith("## легенда\nОценки:"), r.stdout)
        assertTrue("\nоборудование: гантели до 15 кг\n\n## планы с недели назад\n> overdue" in r.stdout, r.stdout)
        assertTrue("\nвес тела неизвестен" in r.stdout, r.stdout)
        // Старый сервер без /health — раздел есть, brief не падает
        assertTrue("дольше — gym health days --days 60\nсервер не отдал данные сна" in r.stdout, r.stdout)
        val order = listOf("## профиль\n> ", "## журнал", "## программа сейчас", "для закрытия\n—", "## недели",
            "## тренировки: последняя и неразобранные", "## история упражнений программы за 30 дн.").map { r.stdout.indexOf(it) }
        assertTrue(order.all { it >= 0 } && order == order.sorted(), r.stdout)
        assertEquals(
            listOf("/api/profile", "/api/measurements", "/api/plans", "/api/journal", "/api/journal", "/api/stats/weeks", "/api/workouts", "/api/history", "/api/health"),
            requests.map { it.url.encodedPath },
        )
        val (active, recent) = requests.filter { it.url.encodedPath == "/api/journal" }
        assertEquals("true", active.url.parameters["active"])
        assertEquals(null, active.url.parameters["from"])
        assertTrue(recent.url.parameters["from"] != null)
        assertTrue(requests.single { it.url.encodedPath == "/api/history" }.url.parameters["since"] != null)
    }

    @Test
    fun briefAsksToGetAcquaintedUntilCoachIsSet() {
        fun brief(p: Profile) = run("brief") { req ->
            if (req.url.encodedPath == "/api/profile") TrainJson.encodeToString(Profile.serializer(), p) else "[]"
        }.also { assertEquals(0, it.statusCode, it.stderr) }.stdout

        val fresh = brief(Profile())
        assertTrue("profile put\nтренер не настроен — начни со знакомства" in fresh, fresh)
        assertTrue("8 → coach.style" in fresh, fresh)
        // Правила можно задать и до знакомства — характера всё ещё нет
        assertTrue("тренер не настроен" in brief(Profile(coach = Coach(weightStep = 2.5))))

        val set = brief(Profile(coach = Coach(style = "мягко, без шуток", warmup = false, cooldown = false)))
        assertTrue("тренер не настроен" !in set, set)
        assertTrue("характер тренера (coach.style):\nмягко, без шуток\n" in set, set)
        assertTrue("до 2 · разминка и заминка по желанию\n" in set, set)
    }

    @Test
    fun briefFoldsRevisedJournalEntries() {
        val old = newId()
        val live = newId()
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        fun revised(daysAgo: Int, decision: String) = JournalEntry(newId(), today.minus(DatePeriod(days = daysAgo)), decision, "потому", "позже", revisedBy = live, createdAt = Instant.parse("2026-11-11T12:00:00Z"))
        val entries = listOf(
            revised(5, "недавно отменённое"),
            revised(9, "прошлая затея"),
            JournalEntry(live, LocalDate(2026, 11, 12), "держать 45 кг", "три ✓", "два ✕", exerciseIds = listOf(bench.id), revises = listOf(old), createdAt = Instant.parse("2026-11-12T12:00:00Z")),
            JournalEntry(old, LocalDate(2026, 11, 11), "держать 40 кг", "два ✕ на 10-м", "три ✓ подряд", exerciseIds = listOf(bench.id), revisedBy = live, createdAt = Instant.parse("2026-11-11T12:00:00Z")),
        )
        val r = run("brief") { req ->
            when (req.url.encodedPath) {
                "/api/profile" -> "{}"
                "/api/journal" -> TrainJson.encodeToString(ListSerializer(JournalEntry.serializer()), entries)
                "/api/exercises/${bench.id}" -> TrainJson.encodeToString(Exercise.serializer(), bench)
                else -> "[]"
            }
        }
        assertEquals(0, r.statusCode, r.stderr)
        // Действующая — целиком, пересмотренная за неделю — одной строкой без обоснования
        assertTrue("12.11.2026 [Жим] решение: «держать 45 кг»\n  почему: «три ✓»" in r.stdout, r.stdout)
        assertTrue(" — кратко; раньше — ещё 2, загляни, прежде чем вернуть старую идею; целиком: gym journal list --from " in r.stdout, r.stdout)
        assertTrue(" «недавно отменённое»\n" in r.stdout, r.stdout)
        // Закрытые решения — числом, их id brief не печатает
        assertTrue("id $live · пересматривает 1\n" in r.stdout && old.toString() !in r.stdout, r.stdout)
        // Старше недели — только числом
        assertTrue("прошлая затея" !in r.stdout && "держать 40 кг" !in r.stdout, r.stdout)
        assertTrue("два ✕ на 10-м" !in r.stdout, r.stdout)
    }

    @Test
    fun briefShowsProgram() {
        val plank = Exercise(newId(), "Планка", recordType = RecordType.TIME)
        val plan = Plan(newId(), LocalDate(2026, 11, 14), "План", 1, PlanBody(listOf(Block(items = listOf(
            BlockItem(exerciseId = bench.id, sets = listOf(TargetSet(weight = 45.0, repsMin = 8, repsMax = 10, rir = 2))),
            BlockItem(exerciseId = plank.id, sets = listOf(TargetSet(seconds = 30))),
        )))), PlanStatus.PLANNED)
        val history = ExerciseHistory(bench.id, "Жим", RecordType.WEIGHT_REPS, sessions = 1, first = LocalDate(2026, 11, 11),
            recent = listOf(HistorySession(newId(), LocalDate(2026, 11, 11), listOf(DoneSet(1, RecordType.WEIGHT_REPS, weight = 45.0, reps = 10, rating = Rating.NORMAL)), liked = true)))
        val entry = JournalEntry(newId(), LocalDate(2026, 11, 12), "держать 45 кг", "три ✓", "два ✕", exerciseIds = listOf(bench.id), createdAt = Instant.parse("2026-11-12T12:00:00Z"))
        val r = run("brief") { req ->
            when (req.url.encodedPath) {
                "/api/profile" -> "{}"
                "/api/plans" -> TrainJson.encodeToString(ListSerializer(Plan.serializer()), listOf(plan))
                "/api/history" -> TrainJson.encodeToString(ListSerializer(ExerciseHistory.serializer()), listOf(history))
                "/api/journal" -> TrainJson.encodeToString(ListSerializer(JournalEntry.serializer()), listOf(entry))
                "/api/exercises/${bench.id}" -> TrainJson.encodeToString(Exercise.serializer(), bench)
                "/api/exercises/${plank.id}" -> TrainJson.encodeToString(Exercise.serializer(), plank)
                else -> "[]"
            }
        }
        assertEquals(0, r.statusCode, r.stderr)
        assertTrue(
            "готовые --revises для закрытия\n" +
                "Жим ♥ 11.11: 11.11 45кг: 10✓ | план сб 14.11: 45кг 8–10 r2 | решение 12.11: «держать 45 кг»\n" +
                "Планка: не делал | план сб 14.11: 30с | решения нет\n\n## недели" in r.stdout,
            r.stdout,
        )
        // Название нового упражнения — один запрос; упражнения из истории за названием не ходят
        assertEquals(1, requests.count { it.url.encodedPath == "/api/exercises/${plank.id}" })
    }

    @Test
    fun healthDaysAndExclude() {
        val day = HealthDay(LocalDate(2026, 11, 15), steps = 1062)
        val report = HealthReport(LocalDate(2026, 11, 2), LocalDate(2026, 11, 15), listOf(day), sources = listOf("com.xiaomi.wearable"))
        val r = run("health", "days", "--to", "2026-11-15") { TrainJson.encodeToString(HealthReport.serializer(), report) }
        assertEquals(0, r.statusCode, r.stderr)
        assertEquals("2026-11-02", requests.single().url.parameters["from"])
        assertTrue(r.stdout.endsWith("15.11 вс шаги 1062\n"), r.stdout)

        requests.clear()
        val ex = HealthExclusion(newId(), LocalDate(2026, 3, 1), LocalDate(2026, 3, 10), "band.app", "заметка")
        val x = run("health", "exclude", "--from", "2026-03-01", "--to", "2026-03-10", "--source", "band.app", "--note", "заметка") {
            TrainJson.encodeToString(HealthExcluded.serializer(), HealthExcluded(ex, 120))
        }
        assertEquals(0, x.statusCode, x.stderr)
        assertEquals(HttpMethod.Post, requests.single().method)
        val body = TrainJson.decodeFromString(HealthExclusionCreate.serializer(), (requests.single().body as TextContent).text)
        assertEquals(HealthExclusionCreate(ex.from, ex.to, ex.source, ex.note), body)
        assertEquals("исключено 01.03.2026–10.03.2026, удалено записей: 120 · id ${ex.id}\n", x.stdout)
    }
}
