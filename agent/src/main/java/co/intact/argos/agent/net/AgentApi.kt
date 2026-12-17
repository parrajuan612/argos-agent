package co.intact.argos.agent.net

import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.ChallengeRequest
import co.intact.argos.protocol.CommandAck
import co.intact.argos.protocol.ChallengeResponse
import co.intact.argos.protocol.EnrollRequest
import co.intact.argos.protocol.EnrollResponse
import co.intact.argos.protocol.HeartbeatRequest
import co.intact.argos.protocol.HeartbeatResponse
import co.intact.argos.protocol.PolicyResponse
import co.intact.argos.protocol.ReleasesResponse
import co.intact.argos.protocol.TokenRequest
import co.intact.argos.protocol.TokenResponse
import co.intact.argos.protocol.WifiSecretsResponse
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import okhttp3.CertificatePinner
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Rutas del contrato §10 que usa el agente en F3. */
interface AgentApi {
    fun enroll(request: EnrollRequest): EnrollResponse

    fun challenge(request: ChallengeRequest): ChallengeResponse

    fun token(request: TokenRequest): TokenResponse

    fun heartbeat(
        token: String,
        request: HeartbeatRequest,
    ): HeartbeatResponse

    fun policy(token: String): PolicyResponse

    fun wifiSecrets(token: String): WifiSecretsResponse

    fun releases(
        token: String,
        channel: String,
    ): ReleasesResponse

    /** Baja [url] (absoluta o relativa al servidor) a [to]. */
    fun download(
        token: String,
        url: String,
        to: File,
    )

    fun ack(
        token: String,
        commandId: String,
        ack: CommandAck,
    ): CommandAck
}

/** El servidor respondió con un error HTTP. */
class ApiException(
    val status: Int,
    message: String,
) : IOException(message)

/** A qué servidor se puede hablar y con qué pines (§9.4). */
class ApiEndpointPolicy(
    /** `sha256/…`: llave principal y de respaldo. */
    private val pins: List<String>,
    /** Solo debug: http contra localhost (mock-server por `adb reverse`). */
    private val allowLocalCleartext: Boolean,
) {
    fun isLocal(apiUrl: String): Boolean = apiUrl.toHttpUrlOrNull()?.host in LOCAL_HOSTS

    /** Cliente para esa URL; IOException si no cumple la política. */
    fun client(
        apiUrl: String,
        timeoutSeconds: Long = TIMEOUT_SECONDS,
    ): OkHttpClient {
        val url = apiUrl.toHttpUrlOrNull() ?: throw IOException("URL del servidor inválida")
        val builder = OkHttpClient.Builder().callTimeout(timeoutSeconds, TimeUnit.SECONDS).followRedirects(false)
        if (allowLocalCleartext && url.host in LOCAL_HOSTS) return builder.build()
        if (!url.isHttps) throw IOException("El servidor debe usar HTTPS")
        if (pins.size < MIN_PINS) throw IOException("Faltan los pines del servidor (principal y respaldo)")
        return builder
            .certificatePinner(CertificatePinner.Builder().add(url.host, *pins.toTypedArray()).build())
            .build()
    }

    private companion object {
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1")
        const val MIN_PINS = 2
        const val TIMEOUT_SECONDS = 30L
    }
}

class HttpAgentApi(
    private val apiUrl: String,
    private val policy: ApiEndpointPolicy,
) : AgentApi {
    override fun enroll(request: EnrollRequest) =
        post("enroll", request, EnrollRequest.serializer(), EnrollResponse.serializer())

    override fun challenge(request: ChallengeRequest) =
        post("auth/challenge", request, ChallengeRequest.serializer(), ChallengeResponse.serializer())

    override fun token(request: TokenRequest) =
        post("auth/token", request, TokenRequest.serializer(), TokenResponse.serializer())

    override fun heartbeat(
        token: String,
        request: HeartbeatRequest,
    ) = post("heartbeat", request, HeartbeatRequest.serializer(), HeartbeatResponse.serializer(), token)

    override fun policy(token: String) = get("policy", PolicyResponse.serializer(), token)

    override fun wifiSecrets(token: String) = get("wifi-secrets", WifiSecretsResponse.serializer(), token)

    override fun releases(
        token: String,
        channel: String,
    ) = get("releases?channel=" + URLEncoder.encode(channel, "UTF-8"), ReleasesResponse.serializer(), token)

    override fun download(
        token: String,
        url: String,
        to: File,
    ) {
        // Relativa: el mismo servidor. Absoluta: tiene que ser https (el cliente lo exige) y no se le manda el token.
        val absolute = url.startsWith("https://")
        val target = if (absolute) url else apiUrl.trimEnd('/') + "/" + url.trimStart('/')
        val request = Request.Builder().url(target).get()
        if (!absolute) request.header("Authorization", "Bearer $token")
        policy.client(if (absolute) url else apiUrl, DOWNLOAD_SECONDS).newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw ApiException(response.code, "HTTP ${response.code} al bajar el APK")
            val body = response.body ?: throw IOException("Respuesta vacía al bajar el APK")
            to.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }
        }
    }

    override fun ack(
        token: String,
        commandId: String,
        ack: CommandAck,
    ) = post("commands/$commandId/ack", ack, CommandAck.serializer(), CommandAck.serializer(), token)

    private fun <Q, R> post(
        path: String,
        body: Q,
        requestSerializer: KSerializer<Q>,
        responseSerializer: KSerializer<R>,
        token: String? = null,
    ): R = call(path, responseSerializer, token) { post(ApiJson.encodeToString(requestSerializer, body).toRequestBody(JSON)) }

    private fun <R> get(
        path: String,
        responseSerializer: KSerializer<R>,
        token: String,
    ): R = call(path, responseSerializer, token) { get() }

    private fun <R> call(
        path: String,
        responseSerializer: KSerializer<R>,
        token: String?,
        method: Request.Builder.() -> Request.Builder,
    ): R {
        val request = Request.Builder().url("${apiUrl.trimEnd('/')}/agent/v1/$path").method()
        if (token != null) request.header("Authorization", "Bearer $token")
        policy.client(apiUrl).newCall(request.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw ApiException(response.code, "HTTP ${response.code} en $path")
            return try {
                ApiJson.decodeFromString(responseSerializer, text)
            } catch (e: SerializationException) {
                throw IOException("Respuesta inválida en $path", e)
            }
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        const val DOWNLOAD_SECONDS = 600L
    }
}
