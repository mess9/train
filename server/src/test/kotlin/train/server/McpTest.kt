package train.server

import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.response.Response
import jakarta.inject.Inject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import train.core.API_KEY_HEADER
import train.core.Coach
import train.core.Gear
import train.core.Handle
import train.core.KeyCreated
import train.core.Plan
import train.core.PlanPut
import train.core.Plate
import train.core.Profile
import train.core.TrainJson
import train.core.newId
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Клиент MCP тестов: Streamable HTTP с сессией, как у настоящих клиентов. */
class McpClient(private val key: String?, private val bearer: Boolean = true) {
    private var session: String? = null

    fun send(method: String, id: Int? = 1, params: JsonObjectBuilder.() -> Unit = {}): Response = given()
        .contentType("application/json").accept("application/json, text/event-stream").header("MCP-Protocol-Version", "2025-06-18")
        .apply {
            key?.let { if (bearer) header("Authorization", "Bearer $it") else header(API_KEY_HEADER, it) }
            session?.let { header("Mcp-Session-Id", it) }
        }
        .body(buildJsonObject {
            put("jsonrpc", "2.0")
            id?.let { put("id", it) }
            put("method", method)
            putJsonObject("params", params)
        }.toString())
        .post(MCP_PATH)

    fun connect(): JsonObject {
        val r = send("initialize") {
            put("protocolVersion", "2025-06-18")
            putJsonObject("capabilities") {}
            putJsonObject("clientInfo") { put("name", "тест"); put("version", "1") }
        }
        assertEquals(200, r.statusCode, r.asString())
        session = r.header("Mcp-Session-Id")
        send("notifications/initialized", id = null)
        return r.result()
    }

    /** Ответ — JSON или один event-stream. */
    fun Response.result(): JsonObject {
        val body = asString().lines().firstOrNull { it.startsWith("data:") }?.removePrefix("data:") ?: asString()
        val o = TrainJson.parseToJsonElement(body).jsonObject
        return (o["result"] ?: error("нет result: $body")).jsonObject
    }

    fun list(): JsonArray = send("tools/list").result()["tools"]!!.jsonArray

    fun call(tool: String, error: Boolean = false, args: JsonObjectBuilder.() -> Unit = {}): String {
        val r = send("tools/call") {
            put("name", tool)
            putJsonObject("arguments", args)
        }.result()
        val text = r["content"]!!.jsonArray.joinToString("\n") { it.jsonObject["text"]!!.jsonPrimitive.content }
        assertEquals(error, r["isError"]?.jsonPrimitive?.boolean ?: false, text)
        return text
    }
}

/** MCP для агента без CLI (ADR 0020). */
@QuarkusTest
class McpTest {
    @Inject
    lateinit var users: Users

    private class Person(val api: TestApi, val mcp: McpClient, val key: KeyCreated)

    private fun person(): Person {
        val key = users.addKey(users.ensure("${newId()}@test"), "test")
        return Person(TestApi(key.key), McpClient(key.key).also { it.connect() }, key)
    }

    private inline fun <reified T> json(v: T): JsonElement = TrainJson.encodeToJsonElement(kotlinx.serialization.serializer<T>(), v)

    @Test
    fun keyIsRequired() {
        assertEquals(401, McpClient(null).send("tools/list").statusCode)
        assertEquals(401, McpClient("чужой").send("tools/list").statusCode)
        assertEquals(401, McpClient("no-such-key").send("tools/list").statusCode)
        assertEquals(401, given().get("$MCP_PATH/sse").statusCode)
        val p = person()
        McpClient(p.key.key, bearer = false).connect()
        // Отозванный ключ не работает и в открытой сессии
        users.revoke(p.api.get<train.core.Me>("/api/me").userId, p.key.id)
        assertEquals(401, p.mcp.send("tools/list").statusCode)
    }

    @Test
    fun bearerDoesNotOpenApi() {
        val key = person().key.key
        assertEquals(401, given().header("Authorization", "Bearer $key").get("/api/profile").statusCode)
    }

    @Test
    fun toolsAreDescribed() {
        val p = person()
        val info = McpClient(p.key.key).connect()
        assertTrue("brief" in info["instructions"]!!.jsonPrimitive.content)
        assertEquals("Журнал тренировок", info["serverInfo"]!!.jsonObject["title"]!!.jsonPrimitive.content)

        val tools = p.mcp.list().map { it.jsonObject }
        val byName = tools.associateBy { it["name"]!!.jsonPrimitive.content }
        assertTrue(byName.keys.containsAll(listOf("guide", "brief", "compare", "plan_check", "plan_put", "journal_add", "profile_put")), byName.keys.toString())
        // Необратимого и чужого здесь нет
        assertTrue(byName.keys.none { "purge" in it || "admin" in it || "key" in it || "user" in it }, byName.keys.toString())
        tools.forEach { t ->
            assertTrue(t["description"]!!.jsonPrimitive.content.isNotBlank())
            val props = t["inputSchema"]!!.jsonObject["properties"]?.jsonObject.orEmpty()
            // У каждого параметра есть тип: без него часть моделей не вызывает инструмент
            props.forEach { (name, schema) -> assertTrue("type" in schema.jsonObject, "${t["name"]}.$name: $schema") }
        }
        val put = byName.getValue("plan_put")["inputSchema"]!!.jsonObject
        assertEquals(listOf("plan"), put["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("object", put["properties"]!!.jsonObject["plan"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertFalse("required" in byName.getValue("brief")["inputSchema"]!!.jsonObject.filterValues { it.jsonArrayOrNull()?.isNotEmpty() == true })
    }

    private fun JsonElement.jsonArrayOrNull() = this as? JsonArray

    @Test
    fun guideSpeaksInTools() {
        val mcp = person().mcp
        val main = mcp.call("guide")
        assertTrue("plan_put" in main && "journal_add" in main && "dumbbell_plan" in main, main.take(500))
        // Команд, у которых есть инструмент, в тексте не осталось; шапки skill — тоже
        assertFalse(Regex("gym (plan put|journal add|brief|compare)").containsMatchIn(main))
        assertFalse("name: gym" in main)
        assertTrue("bodyweightFactor" in mcp.call("guide") { put("topic", "catalog") })
        assertTrue("fold_chest" in mcp.call("guide") { put("topic", "body") })
        assertTrue("нет темы" in mcp.call("guide", error = true) { put("topic", "../application") })
    }

    @Test
    fun planFromBriefToWorkout() {
        val p = person()
        val ex = p.api.exercise()
        p.api.put<Profile, Profile>("/api/profile", Profile(coach = Coach(style = "коротко", warmup = false, cooldown = false)))
        val put = TestApi.planPut(ex)

        val bad = put.copy(body = put.body.copy(blocks = put.body.blocks.map { b -> b.copy(items = b.items.map { i -> i.copy(sets = i.sets.map { it.copy(weight = 40.3) }) }) }))
        assertTrue("вес 40,3" in p.mcp.call("plan_put", error = true) { put("plan", json(bad)) })
        assertEquals(emptyList<Plan>(), p.api.get<List<Plan>>("/api/plans"))

        assertEquals("состав в порядке", p.mcp.call("plan_check") { put("plan", json(put)) })
        assertTrue(p.mcp.call("plan_put") { put("plan", json(put)) }.startsWith("записан: "))
        val plan = p.api.get<List<Plan>>("/api/plans").single()
        assertEquals(put.body.blocks.single().items, plan.body.blocks.single().items)

        // Вывод plan_get можно отправить обратно; id — из него же
        val got = TrainJson.parseToJsonElement(p.mcp.call("plan_get") { put("id", plan.id.toString()) }).jsonObject
        assertTrue("v2" in p.mcp.call("plan_put") { put("plan", JsonObject(got + ("title" to json("Спина")))) })
        assertEquals("Спина", p.api.get<Plan>("/api/plans/${plan.id}").title)

        val brief = p.mcp.call("brief")
        assertTrue(brief.startsWith("сегодня "), brief.take(100))
        assertTrue("характер тренера (coach.style):\nкоротко" in brief && "«Спина»" in brief && "measure_add weight" in brief, brief)

        val w = p.api.startFrom(p.api.get("/api/plans/${plan.id}"), ex)
        p.api.putSet(p.api.fact(w, 1))
        assertTrue("план уже начат" in p.mcp.call("plan_put", error = true) { put("plan", json(put)); put("id", plan.id.toString()) })
        assertTrue(w.id.toString() in p.mcp.call("workout_list"))
        assertTrue("Жим лёжа" in p.mcp.call("compare") { put("workout", w.id.toString()) })
        assertTrue("\"setNo\":1" in p.mcp.call("exercise_last") { putJsonArray("ids") { add(json(ex.id)) } })
        assertTrue("Жим лёжа" in p.mcp.call("history") { putJsonArray("ids") { add(json(ex.id)) } })

        val entry = p.mcp.call("journal_add") {
            put("decision", "держать 40"); put("reason", "первый раз"); put("review", "три ✓"); put("workout", w.id.toString())
            putJsonArray("exercise") { add(json(ex.id)) }
        }
        assertTrue("[Жим лёжа] решение: «держать 40»" in entry, entry)
        assertTrue("держать 40" in p.mcp.call("journal_list"))
    }

    @Test
    fun wrongFieldsAreNamed() {
        val p = person()
        val ex = p.api.exercise()
        val plan = TrainJson.encodeToString(PlanPut.serializer(), TestApi.planPut(ex)).replace("repsMin", "reps")
        val text = p.mcp.call("plan_put", error = true) { put("plan", TrainJson.parseToJsonElement(plan)) }
        assertTrue("неизвестное поле 'reps'" in text, text)
        assertTrue("не найдено" in p.mcp.call("plan_get", error = true) { put("id", newId().toString()) })
        assertTrue("нужен plan или id" in p.mcp.call("plan_check", error = true))
    }

    @Test
    fun profileIsPatched() {
        val p = person()
        p.api.put<Profile, Profile>("/api/profile", Profile(name = "Имя", notes = "спина", heightCm = 180.0, coach = Coach(style = "мягко", warmup = false)))
        p.mcp.call("profile_put") {
            putJsonObject("profile") { put("notes", "спина, колено"); putJsonObject("coach") { put("cooldown", false) } }
        }
        val now = p.api.get<Profile>("/api/profile")
        assertEquals("спина, колено", now.notes)
        // Непереданное — прежнее, и внутри coach тоже
        assertEquals("Имя" to 180.0, now.name to now.heightCm)
        assertEquals(Coach(style = "мягко", warmup = false, cooldown = false), now.coach)

        // null стирает поле; неизвестное поле — ошибка, а не тихая потеря
        p.mcp.call("profile_put") { putJsonObject("profile") { put("heightCm", kotlinx.serialization.json.JsonNull) } }
        assertEquals(null, p.api.get<Profile>("/api/profile").heightCm)
        assertTrue("weight" in p.mcp.call("profile_put", error = true) { putJsonObject("profile") { put("weight", 80) } })
    }

    @Test
    fun dumbbellsAndMeasures() {
        val p = person()
        assertTrue("gear_put" in p.mcp.call("dumbbell_weights", error = true))
        val gear = Gear(handles = listOf(Handle("гриф", 2.0, 100.0, 2)), plates = listOf(Plate("2,5", 2.5, 20.0, 8)))
        p.mcp.call("gear_put") { put("gear", json(gear)) }
        // Подсказка в ошибке тоже называет инструмент, а не команду CLI
        val put = TestApi.planPut(p.api.exercise())
        val odd = put.copy(body = put.body.copy(blocks = put.body.blocks.map { b -> b.copy(items = b.items.map { i -> i.copy(sets = i.sets.map { it.copy(weight = 11.0) }) }) }))
        val refused = p.mcp.call("plan_put", error = true) { put("plan", json(odd)) }
        assertTrue("dumbbell_setup" in refused && "gym " !in refused, refused)
        assertEquals(gear, TrainJson.decodeFromString(Gear.serializer(), p.mcp.call("gear_get")))
        assertTrue("гриф 12" in p.mcp.call("dumbbell_setup") { putJsonArray("weights") { add(json(12)); add(json(12.0)) } })

        assertTrue("\"unit\":\"mm\"" in p.mcp.call("measure_add") { put("type", "fold_chest"); put("value", 9) })
        assertTrue("weight 81.5 kg" in p.mcp.run { call("measure_add") { put("type", "weight"); put("value", 81.5) }; call("measure_list") { put("type", "weight") } })
    }

    @Test
    fun photosAreShown() {
        val a = person()
        val b = person()
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) + ByteArray(64) { it.toByte() }
        val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray() + ByteArray(32)
        fun upload(bytes: ByteArray) = newId().also { id ->
            val r = given().header(API_KEY_HEADER, a.key.key).contentType("application/octet-stream").body(bytes).put("/api/photos/$id?pose=front&note=утро")
            assertEquals(200, r.statusCode, r.asString())
        }
        val id = upload(png)

        assertTrue("front · «утро» · id $id" in a.mcp.call("photo_list"))
        val content = a.mcp.run { send("tools/call") { put("name", "photo_get"); putJsonObject("arguments") { put("id", id.toString()) } }.result() }["content"]!!.jsonArray
        assertTrue("front" in content[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("image/png", content[1].jsonObject["mimeType"]!!.jsonPrimitive.content)
        assertTrue(png.contentEquals(java.util.Base64.getDecoder().decode(content[1].jsonObject["data"]!!.jsonPrimitive.content)))

        // HEIC модели не читают; чужое фото — как будто его нет
        assertTrue("image/heic" in a.mcp.call("photo_get", error = true) { put("id", upload(heic).toString()) })
        assertEquals("фото нет", b.mcp.call("photo_list"))
        b.mcp.call("photo_get", error = true) { put("id", id.toString()) }
    }

    @Test
    fun catalogOfOwner() {
        val p = person()
        val found = p.mcp.call("exercise_search") { put("q", "bench") }
        assertTrue("sourceId 0025" in found, found)
        p.mcp.call("exercise_add") { putJsonObject("exercise") { put("nameRu", "Жим мой"); put("sourceId", "0025") } }
        val line = p.mcp.call("exercise_list") { put("q", "мой") }
        val id = line.substringBefore(" ")
        p.mcp.call("exercise_edit") { put("id", id); putJsonObject("exercise") { put("implements", 2) } }
        assertTrue("\"implements\":2" in p.mcp.call("exercise_get") { put("id", id) })
    }

    @Test
    fun peopleDoNotSeeEachOther() {
        val a = person()
        val b = person()
        val ex = a.api.exercise()
        val plan = a.api.plan(ex)
        val w = a.api.startFrom(plan, ex)
        a.api.put<Profile, Profile>("/api/profile", Profile(notes = "секрет-а"))
        a.mcp.call("measure_add") { put("type", "weight"); put("value", 77.7) }
        val entry = a.mcp.call("journal_add") { put("decision", "решение-а"); put("reason", "п"); put("review", "р"); putJsonArray("exercise") { add(json(ex.id)) } }
        val entryId = Regex("[0-9a-f]{8}-[0-9a-f-]{27}").find(entry)!!.value

        // Чужого нет ни в одном чтении
        listOf("brief", "plan_list", "workout_list", "journal_list", "measure_list", "history", "weeks", "exercise_list", "profile_get", "health_days").forEach { tool ->
            val text = b.mcp.call(tool)
            listOf("секрет-а", "решение-а", "77.7", plan.id.toString(), w.id.toString(), ex.id.toString(), "Жим лёжа").forEach {
                assertFalse(it in text, "$tool выдал чужое: $it")
            }
        }
        // Чужой id — как будто записи нет, и ничего не изменилось
        b.mcp.call("plan_get", error = true) { put("id", plan.id.toString()) }
        b.mcp.call("plan_check", error = true) { put("id", plan.id.toString()) }
        b.mcp.call("plan_rm", error = true) { put("id", plan.id.toString()) }
        b.mcp.call("plan_put", error = true) { put("id", plan.id.toString()); put("plan", json(TestApi.planPut(ex))) }
        b.mcp.call("dumbbell_plan", error = true) { put("id", plan.id.toString()); put("apply", true) }
        b.mcp.call("compare", error = true) { put("workout", w.id.toString()) }
        b.mcp.call("exercise_get", error = true) { put("id", ex.id.toString()) }
        b.mcp.call("exercise_edit", error = true) { put("id", ex.id.toString()); putJsonObject("exercise") { put("nameRu", "взлом") } }
        b.mcp.call("journal_add", error = true) { put("id", entryId); put("decision", "взлом"); put("reason", "п"); put("review", "р") }
        b.mcp.call("journal_add", error = true) { putJsonArray("revises") { add(json(entryId)) }; put("decision", "взлом"); put("reason", "п"); put("review", "р") }
        assertEquals("[]", b.mcp.call("exercise_last") { putJsonArray("ids") { add(json(ex.id)) } })
        assertFalse("Жим лёжа" in b.mcp.call("history") { putJsonArray("ids") { add(json(ex.id)) } })
        assertEquals(plan.version, a.api.get<Plan>("/api/plans/${plan.id}").version)
        assertTrue("решение-а" in a.mcp.call("journal_list"))
    }

    @Test
    fun parallelCallsKeepTheirOwner() {
        // Кто вызвал — в контексте запроса: одновременные вызовы разных людей не путаются
        val people = List(4) { i -> person().also { it.api.put<Profile, Profile>("/api/profile", Profile(notes = "метка-$i-")) } }
        val pool = Executors.newFixedThreadPool(8)
        try {
            val jobs = List(80) { n -> Callable { val i = n % people.size; i to people[i].mcp.call("profile_get") } }
            pool.invokeAll(jobs).map { it.get() }.forEach { (i, text) -> assertTrue("метка-$i-" in text, "вызов $i получил: $text") }
        } finally {
            pool.shutdown()
        }
    }
}
