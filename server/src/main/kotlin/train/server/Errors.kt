package train.server

import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.container.ContainerRequestContext
import jakarta.ws.rs.container.ContainerResponseContext
import jakarta.ws.rs.container.ResourceInfo
import jakarta.ws.rs.core.MediaType
import org.jboss.logging.Logger
import org.jboss.resteasy.reactive.server.ServerResponseFilter
import jakarta.ws.rs.core.Response
import kotlinx.serialization.SerializationException
import org.jboss.resteasy.reactive.RestResponse
import org.jboss.resteasy.reactive.server.ServerExceptionMapper
import train.core.ApiError
import kotlin.uuid.Uuid

fun apiError(status: Response.Status, message: String) =
    WebApplicationException(Response.status(status).entity(ApiError(message)).type(MediaType.APPLICATION_JSON).build())

fun notFound(what: String = "не найдено") = apiError(Response.Status.NOT_FOUND, what)

fun badRequest(message: String) = apiError(Response.Status.BAD_REQUEST, message)

/** ID из пути; кривой — как будто записи нет. */
fun parseId(s: String): Uuid = runCatching { Uuid.parse(s) }.getOrElse { throw notFound() }

fun parseDate(s: String?): kotlinx.datetime.LocalDate? =
    s?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrElse { throw badRequest("дата не в формате YYYY-MM-DD: $s") } }

class ErrorMappers {
    private val log = Logger.getLogger("train.http")

    @ServerResponseFilter
    fun request(request: ContainerRequestContext, response: ContainerResponseContext, resource: ResourceInfo) {
        // URL, заголовки и тело могут содержать личные данные.
        log.infof("event=request method=%s resource=%s operation=%s status=%d",
            request.method, resource.resourceClass?.simpleName, resource.resourceMethod?.name, response.status)
    }

    @ServerExceptionMapper
    fun unexpected(e: Exception): RestResponse<ApiError> {
        log.errorf("event=unhandled type=%s location=%s", e.javaClass.name, e.stackTrace.firstOrNull())
        return RestResponse.status(Response.Status.INTERNAL_SERVER_ERROR, ApiError("Внутренняя ошибка сервера"))
    }

    @ServerExceptionMapper
    fun http(e: WebApplicationException): Response {
        val response = e.response
        if (response.status < 400 || response.entity is ApiError) return response
        return Response.fromResponse(response).type(MediaType.APPLICATION_JSON)
            .entity(ApiError(response.statusInfo.reasonPhrase.ifBlank { "Ошибка HTTP " + response.status })).build()
    }

    @ServerExceptionMapper
    fun serialization(e: SerializationException): RestResponse<ApiError> =
        RestResponse.status(Response.Status.BAD_REQUEST, ApiError(e.message ?: "некорректный JSON"))
}
