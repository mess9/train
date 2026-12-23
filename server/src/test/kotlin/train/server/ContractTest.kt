package train.server

import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import org.junit.jupiter.api.Test
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertTrue
import train.core.*

@QuarkusTest
class ContractTest {
    @Test
    fun openApiFields() {
        val spec = given().accept("application/json").get("/q/openapi?format=json")
            .then().statusCode(200).extract().jsonPath()
        val schemas = spec.getMap<String, Any>("components.schemas")
        for (model in listOf(
            JournalEntry.serializer(), JournalPut.serializer(), HealthRecord.serializer(),
            HealthUpload.serializer(), HealthUploaded.serializer(), HealthDay.serializer(),
            HealthReport.serializer(), HealthExclusion.serializer(),
            HealthExclusionCreate.serializer(), HealthExcluded.serializer(),
        )) {
            val descriptor = model.descriptor
            val name = descriptor.serialName.substringAfterLast('.')
            check(name in schemas) { "В OpenAPI нет схемы $name" }
            val fields = spec.getMap<String, Any>("components.schemas.$name.properties")
            repeat(descriptor.elementsCount) { i ->
                check(descriptor.getElementName(i) in fields) { "$name." + descriptor.getElementName(i) }
            }
        }
    }

    @Inject
    lateinit var users: Users

    @Test
    fun metrics() {
        val api = users.newApi().on("a")
        val exercise = api.exercise()
        val w = api.startFrom(api.plan(exercise), exercise)
        api.putWorkout(w, baseRev = 0, status = 409)
        val fact = api.fact(w, 1)
        api.on("b").put<_, ApiError>("/api/workouts/${w.id}/sets/${fact.id}", SyncPut(fact, 0, newId()), status = 423)
        val metrics = given().get("/q/metrics").then().statusCode(200).extract().asString()
        val counts = metrics.lineSequence().filter { it.startsWith("train_sync_total{") }
        assertTrue(counts.any { "conflict" in it && "workout" in it })
        assertTrue(counts.any { "locked" in it && "set" in it })
    }

    @Test
    fun httpError() {
        val response = users.newApi().spec().contentType("text/plain").body("bad").put("/api/plans/" + newId())
        response.then().statusCode(415).contentType("application/json")
        assertTrue(response.jsonPath().getString("error").isNotBlank())
    }
}
