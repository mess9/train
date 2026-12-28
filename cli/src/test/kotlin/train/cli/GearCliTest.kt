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
import kotlinx.datetime.LocalDate
import train.core.Block
import train.core.BlockItem
import train.core.Exercise
import train.core.Gear
import train.core.Handle
import train.core.Loose
import train.core.Plan
import train.core.PlanBody
import train.core.PlanPut
import train.core.PlanStatus
import train.core.Plate
import train.core.Profile
import train.core.SetupOut
import train.core.TargetSet
import train.core.TrainJson
import train.core.newId
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `gym gear` и `gym dumbbell`: набор в профиле и расчёт из него (ADR 0017). */
class GearCliTest {
    private val requests = mutableListOf<Pair<HttpRequestData, String?>>()
    private val env = mapOf("GYM_API_KEY" to "k", "GYM_CONFIG" to Files.createTempDirectory("gym").resolve("none").toString())

    private val gear = Gear(
        handles = listOf(
            Handle("пластиковый гантельный гриф", 0.35, 154.0, 2),
            Handle("металлический гантельный гриф", 1.55, 112.0, 2, quick = true),
        ),
        plates = listOf(
            Plate("2,5", 2.35, 37.0, 4, "пластик"),
            Plate("2", 1.95, 36.0, 4, "пластик"),
            Plate("1,5", 1.45, 33.0, 4, "пластик"),
            Plate("1,25", 1.15, 28.0, 4, "пластик"),
            Plate("1,25", 1.25, 20.0, 4, "металл"),
        ),
        loose = listOf(Loose("бутылка 1,5 л", 1.5, 2)),
    )
    private val profile = Profile(name = "Я", notes = "заметки", gear = gear)

    private fun file(text: String) = Files.createTempFile("gear", ".json").also { Files.writeString(it, text) }.toString()

    private fun run(
        vararg args: String,
        status: (HttpRequestData) -> HttpStatusCode = { HttpStatusCode.OK },
        reply: (HttpRequestData) -> String,
    ): CliktCommandTestResult {
        val engine = MockEngine { req ->
            requests += req to (req.body as? TextContent)?.text
            respond(reply(req), status(req), headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val cmd = gym { HttpClient(engine) }
        return cmd.test(args.toList(), envvars = env) { runBlocking { cmd.parse(it) } }
    }

    private fun profileJson(p: Profile = profile) = TrainJson.encodeToString(Profile.serializer(), p)

    @Test
    fun gearPutKeepsRestOfProfile() {
        val r = run("gear", "put", file(TrainJson.encodeToString(Gear.serializer(), gear))) { req ->
            if (req.method == HttpMethod.Put) requests.last().second!! else profileJson(Profile(name = "Я", notes = "заметки"))
        }
        assertEquals(0, r.statusCode, r.stderr)
        val sent = TrainJson.decodeFromString(Profile.serializer(), requests.single { it.first.method == HttpMethod.Put }.second!!)
        assertEquals(profile, sent)
        assertTrue(r.stdout.startsWith("грифы: пластиковый гантельный гриф ×2 — 0,35 кг, 154 мм на сторону"), r.stdout)
    }

    @Test
    fun gearPutRejectsBadGearWithoutWriting() {
        val bad = gear.copy(plates = listOf(Plate("2,5", 0.0, 37.0, 4)))
        val r = run("gear", "put", file(TrainJson.encodeToString(Gear.serializer(), bad))) { profileJson() }
        assertEquals(1, r.statusCode)
        assertTrue("plates[0].weight" in r.stderr, r.stderr)
        assertTrue(requests.isEmpty())
        val typo = run("gear", "put", file("""{"handels":[]}""")) { profileJson() }
        assertEquals(1, typo.statusCode)
        assertTrue("набор не разобран" in typo.stderr, typo.stderr)
    }

    @Test
    fun withoutGearAsksToPutIt() {
        val r = run("dumbbell", "weights") { profileJson(Profile(name = "Я")) }
        assertEquals(1, r.statusCode)
        assertTrue("gym gear put" in r.stderr, r.stderr)
    }

    @Test
    fun weightsPerHandle() {
        val r = run("dumbbell", "weights") { profileJson() }
        assertEquals(0, r.statusCode, r.stderr)
        assertTrue("пластиковый гантельный гриф ×2, блины меняются долго:\n  0,5 — 0,35: без блинов\n" in r.stdout, r.stdout)
        assertTrue("\n  14 — 13,95: 2+2+1,5+1,5\n" in r.stdout, r.stdout)
        assertTrue("металлический гантельный гриф ×2, блины меняются быстро:" in r.stdout, r.stdout)
    }

    @Test
    fun setupPairAndLoadFromRest() {
        val r = run("dumbbell", "setup", "16.5", "16.5", "--load", "6") { profileJson() }
        assertEquals(0, r.statusCode, r.stderr)
        val lines = r.stdout.trim().lines()
        assertEquals(List(2) { "пластиковый гантельный гриф 16,65 (~16,5): 2,5+2+1,5+1,25 металл+1,25 пластик на сторону" }, lines.take(2))
        assertTrue(lines[2].startsWith("груз: ") && "металлический гантельный гриф" in lines[2], lines[2])

        val json = run("dumbbell", "setup", "16,5", "4", "--json") { profileJson() }
        val out = TrainJson.decodeFromString(SetupOut.serializer(), json.stdout)
        assertEquals(listOf(16.5, 4.0), out.dumbbells.map { it.weight })
        assertNull(out.load)
    }

    @Test
    fun setupRejectsDifferentBuildsWithSameRoundedWeight() {
        val metalOnly = gear.copy(handles = listOf(gear.handles[0].copy(count = 0), gear.handles[1]))
        val r = run("dumbbell", "setup", "12", "12", "--json") { profileJson(profile.copy(gear = metalOnly)) }
        assertEquals(0, r.statusCode, r.stderr)
        val out = TrainJson.decodeFromString(SetupOut.serializer(), r.stdout)
        assertTrue(out.dumbbells.isEmpty(), r.stdout)
        assertEquals(listOf(12.0), out.nearest.map { it.weight })

        val valid = run("dumbbell", "setup", "11.5", "11.5") { profileJson(profile.copy(gear = metalOnly)) }
        assertEquals(0, valid.statusCode, valid.stderr)
        val lines = valid.stdout.trim().lines()
        assertEquals(2, lines.size)
        assertEquals(lines[0], lines[1])
        assertTrue("11,45 (~11,5)" in lines[0], valid.stdout)
    }

    @Test
    fun setupImpossibleShowsNearest() {
        val r = run("dumbbell", "setup", "17", "17") { profileJson() }
        assertEquals(0, r.statusCode, r.stderr)
        assertEquals("не собрать 17 + 17 из набора\n  17: собирается отдельно, вместе с остальными — нет", r.stdout.trim())
        val big = run("dumbbell", "setup", "30") { profileJson() }
        assertEquals("не собрать 30 из набора\n  30: ближайшие 18,5", big.stdout.trim())
    }

    @Test
    fun planStepsAreWrittenWithApply() {
        val romanian = Exercise(newId(), "Румынская тяга", implements = 2)
        val pullUp = Exercise(newId(), "Подтягивания")
        val block = Block(
            title = "Круг",
            items = listOf(
                BlockItem(exerciseId = romanian.id, sets = List(2) { TargetSet(weight = 16.5, repsMin = 10) }),
                BlockItem(exerciseId = pullUp.id, sets = List(2) { TargetSet(extraWeight = 6.0, repsMin = 5) }),
            ),
        )
        val plan = Plan(newId(), LocalDate(2026, 12, 6), "Суббота", 3, PlanBody(listOf(block)), PlanStatus.PLANNED)
        val r = run("dumbbell", "plan", plan.id.toString(), "--apply") { req ->
            when (req.url.encodedPath) {
                "/api/profile" -> profileJson()
                "/api/plans/${plan.id}" -> TrainJson.encodeToString(Plan.serializer(), plan.copy(version = if (req.method == HttpMethod.Put) 4 else 3))
                "/api/exercises/${romanian.id}" -> TrainJson.encodeToString(Exercise.serializer(), romanian)
                "/api/exercises/${pullUp.id}" -> TrainJson.encodeToString(Exercise.serializer(), pullUp)
                else -> error(req.url.encodedPath)
            }
        }
        assertEquals(0, r.statusCode, r.stderr)
        assertTrue(r.stdout.startsWith("Начало → 2× пластиковый гантельный гриф 16,65 (~16,5)"), r.stdout)
        assertTrue("перестановок: долгих 0, быстрых 0, груза 0" in r.stdout, r.stdout)
        val put = TrainJson.decodeFromString(PlanPut.serializer(), requests.single { it.first.method == HttpMethod.Put }.second!!)
        assertEquals(3, put.baseVersion)
        assertEquals(listOf("Начало"), put.body.equipment.map { it.at })
        assertEquals(plan.body.blocks, put.body.blocks)
    }

    @Test
    fun planStopsWhenCatalogFails() {
        // Без справочника не узнать, пара ли нужна: шаги не пишутся, команда падает
        val romanian = Exercise(newId(), "Румынская тяга", implements = 2)
        val block = Block(title = "Круг", items = listOf(BlockItem(exerciseId = romanian.id, sets = listOf(TargetSet(weight = 16.5, repsMin = 10)))))
        val plan = Plan(newId(), LocalDate(2026, 12, 6), "Суббота", 3, PlanBody(listOf(block)), PlanStatus.PLANNED)
        val down = { req: HttpRequestData -> req.url.encodedPath.startsWith("/api/exercises/") }
        val r = run(
            "dumbbell", "plan", plan.id.toString(), "--apply",
            status = { if (down(it)) HttpStatusCode.ServiceUnavailable else HttpStatusCode.OK },
        ) { req ->
            when {
                req.url.encodedPath == "/api/profile" -> profileJson()
                down(req) -> """{"error":"справочник недоступен","status":503}"""
                else -> TrainJson.encodeToString(Plan.serializer(), plan)
            }
        }
        assertEquals(1, r.statusCode, r.stdout)
        assertTrue(requests.none { it.first.method == HttpMethod.Put })
    }
}
