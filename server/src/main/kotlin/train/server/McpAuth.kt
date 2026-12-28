package train.server

import io.quarkus.security.AuthenticationFailedException
import io.quarkus.security.identity.AuthenticationRequestContext
import io.quarkus.security.identity.IdentityProvider
import io.quarkus.security.identity.IdentityProviderManager
import io.quarkus.security.identity.SecurityIdentity
import io.quarkus.security.identity.request.AuthenticationRequest
import io.quarkus.security.identity.request.BaseAuthenticationRequest
import io.quarkus.security.runtime.QuarkusPrincipal
import io.quarkus.security.runtime.QuarkusSecurityIdentity
import io.quarkus.vertx.http.runtime.security.ChallengeData
import io.quarkus.vertx.http.runtime.security.HttpAuthenticationMechanism
import io.smallrye.mutiny.Uni
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import train.core.API_KEY_HEADER

/** Путь MCP: сюда [AuthFilter] не достаёт — это маршрут Vert.x, а не JAX-RS. */
const val MCP_PATH = "/mcp"

/** Кто вызвал инструмент: пара из [Users.byKey] в личности запроса. */
const val MCP_CALLER = "train.caller"

class KeyRequest(val key: String) : BaseAuthenticationRequest()

/**
 * Ключ приложения для MCP (ADR 0020): `Authorization: Bearer <ключ>` — его умеют все клиенты — или
 * `X-Api-Key`. Работает только на [MCP_PATH]; `/api` и `/media` проверяет [AuthFilter].
 */
@ApplicationScoped
class McpAuth : HttpAuthenticationMechanism {
    override fun authenticate(context: RoutingContext, identityProviderManager: IdentityProviderManager): Uni<SecurityIdentity> {
        val path = context.normalizedPath()
        if (path != MCP_PATH && !path.startsWith("$MCP_PATH/")) return Uni.createFrom().nullItem()
        val headers = context.request().headers()
        val key = headers["Authorization"]?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
            ?: headers[API_KEY_HEADER]
        if (key.isNullOrBlank()) return Uni.createFrom().nullItem()
        return identityProviderManager.authenticate(KeyRequest(key))
    }

    override fun getChallenge(context: RoutingContext): Uni<ChallengeData> =
        Uni.createFrom().item(ChallengeData(401, "WWW-Authenticate", "Bearer realm=\"train\""))

    override fun getCredentialTypes(): Set<Class<out AuthenticationRequest>> = setOf(KeyRequest::class.java)
}

@ApplicationScoped
class KeyIdentityProvider(private val users: Users) : IdentityProvider<KeyRequest> {
    override fun getRequestType(): Class<KeyRequest> = KeyRequest::class.java

    override fun authenticate(request: KeyRequest, context: AuthenticationRequestContext): Uni<SecurityIdentity> = context.runBlocking {
        val caller = users.byKey(request.key) ?: throw AuthenticationFailedException()
        QuarkusSecurityIdentity.builder()
            .setPrincipal(QuarkusPrincipal(caller.first.userId.toString()))
            .addAttribute(MCP_CALLER, caller)
            .build()
    }
}
