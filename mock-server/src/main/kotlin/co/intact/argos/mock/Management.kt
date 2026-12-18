package co.intact.argos.mock

import co.intact.argos.protocol.Command
import co.intact.argos.protocol.CommandAck
import co.intact.argos.protocol.CommandRequest
import co.intact.argos.protocol.CommandResponse
import co.intact.argos.protocol.CommandType
import co.intact.argos.protocol.DevKeys
import co.intact.argos.protocol.EventsRequest
import co.intact.argos.protocol.HeartbeatResponse
import co.intact.argos.protocol.License
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.PolicyResponse
import co.intact.argos.protocol.PublishPolicyResponse
import co.intact.argos.protocol.PublishReleaseResponse
import co.intact.argos.protocol.PutWifiSecretRequest
import co.intact.argos.protocol.PutWifiSecretResponse
import co.intact.argos.protocol.ReleaseManifest
import co.intact.argos.protocol.ReleasesResponse
import co.intact.argos.protocol.SecretEnvelope
import co.intact.argos.protocol.SignedDocument
import co.intact.argos.protocol.WifiSecrets
import co.intact.argos.protocol.WifiSecretsResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.RoutingContext
import java.security.MessageDigest

private const val COMMAND_MILLIS = 24 * 60 * 60 * 1000L
private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
private const val MAX_MAINTENANCE_MINUTES = 30
private const val MIN_HEARTBEAT_MINUTES = 15
private const val SHA256_HEX = 64
private const val HEX = "0123456789ABCDEF"
private val WIFI_SECURITY = setOf("OPEN", "WPA2")

/** Comandos, política y licencia (F4). */
internal class Management(
    private val keys: DevKeys,
    private val store: MockStore,
    private val clock: () -> Long,
    /** Para pruebas: vigencia de la licencia en vez de `lease.days` de la política. */
    private val leaseMillis: Long?,
) {
    /** Lo que el latido le entrega al equipo. */
    fun heartbeatResponse(device: Device): HeartbeatResponse {
        val now = clock()
        val policy = store.policy(device.tenantId)?.policy
        val lifetime = leaseMillis ?: ((policy?.lease ?: Policy.Lease()).days * DAY_MILLIS)
        val license = License(device.deviceId, device.tenantId, now, now + lifetime)
        return HeartbeatResponse(
            serverTime = now,
            policyVersion = policy?.version ?: 0,
            license = SignedDocument.issue(keys.privateKey, SignedDocument.LICENSE, License.serializer(), license),
            commands = store.pendingCommands(device.deviceId, now).map { it.signed },
        )
    }

    suspend fun enqueue(context: RoutingContext) =
        with(context) {
            val request = body(CommandRequest.serializer()) ?: return
            val device =
                store.device(call.parameters["id"].orEmpty())
                    ?: return fail(HttpStatusCode.NotFound, "equipo_desconocido")
            val duration = request.durationMinutes
            if (request.type == CommandType.START_MAINTENANCE &&
                (duration == null || duration !in 1..MAX_MAINTENANCE_MINUTES)
            ) {
                return fail(HttpStatusCode.BadRequest, "duracion_invalida")
            }
            if (request.type == CommandType.WIPE && request.confirm != device.deviceId) {
                return fail(HttpStatusCode.BadRequest, "wipe_sin_confirmar")
            }
            val now = clock()
            val command =
                Command(
                    id = "cmd-" + store.randomHex(8),
                    deviceId = device.deviceId,
                    type = request.type,
                    issuedAt = now,
                    expiresAt = now + COMMAND_MILLIS,
                    durationMinutes = duration,
                    message = request.message,
                    force = request.force,
                )
            val signed =
                SignedDocument.issue(keys.privateKey, SignedDocument.COMMAND, Command.serializer(), command)
            store.putCommand(QueuedCommand(command.id, device.deviceId, command.type, signed, command.expiresAt))
            reply(CommandResponse.serializer(), CommandResponse(command.id, command.expiresAt))
        }

    suspend fun ack(
        context: RoutingContext,
        device: Device,
    ) = with(context) {
        val request = body(CommandAck.serializer()) ?: return
        val command =
            store.command(call.parameters["id"].orEmpty())?.takeIf { it.deviceId == device.deviceId }
                ?: return fail(HttpStatusCode.NotFound, "comando_desconocido")
        store.putCommand(command.copy(ack = request))
        reply(CommandAck.serializer(), request)
    }

    suspend fun events(
        context: RoutingContext,
        device: Device,
    ) = with(context) {
        val request = body(EventsRequest.serializer()) ?: return
        store.putDevice(device.copy(events = (device.events + request.events).takeLast(MAX_STORED_EVENTS)))
        call.response.status(HttpStatusCode.NoContent)
    }

    suspend fun policy(
        context: RoutingContext,
        device: Device,
    ) = with(context) {
        val published = store.policy(device.tenantId) ?: return fail(HttpStatusCode.NotFound, "sin_politica")
        reply(PolicyResponse.serializer(), PolicyResponse(published.signed))
    }

    suspend fun releases(
        context: RoutingContext,
        device: Device,
    ) = with(context) {
        val channel = call.request.queryParameters["channel"] ?: "stable"
        reply(ReleasesResponse.serializer(), ReleasesResponse(store.releases(channel).map { it.signed }))
    }

    suspend fun apk(context: RoutingContext) =
        with(context) {
            val bytes =
                store.apk(call.parameters["sha256"].orEmpty())
                    ?: return fail(HttpStatusCode.NotFound, "apk_desconocido")
            call.respondBytes(bytes, ContentType.Application.OctetStream)
        }

    /** El APK va en el cuerpo; los datos del manifiesto en la consulta. El hash lo calcula el servidor. */
    suspend fun publishRelease(context: RoutingContext) =
        with(context) {
            val query = call.request.queryParameters
            val apk = call.receive<ByteArray>()
            val versionCode = query["versionCode"]?.toLongOrNull()
            val packageName = query["package"].orEmpty()
            val cert = query["certSha256"].orEmpty().uppercase()
            val rollout = query["rollout"]?.toIntOrNull() ?: 100
            val channel = call.parameters["channel"].orEmpty()
            when {
                apk.isEmpty() -> return fail(HttpStatusCode.BadRequest, "apk_vacio")
                versionCode == null || versionCode <= 0 -> return fail(HttpStatusCode.BadRequest, "falta_version_code")
                packageName.isBlank() -> return fail(HttpStatusCode.BadRequest, "falta_paquete")
                cert.length != SHA256_HEX || !cert.all { it in HEX } -> return fail(
                    HttpStatusCode.BadRequest,
                    "cert_invalido",
                )
                rollout !in 0..100 -> return fail(HttpStatusCode.BadRequest, "rollout_fuera_de_rango")
            }
            val sha256 = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
            val manifest =
                ReleaseManifest(
                    channel = channel,
                    packageName = packageName,
                    versionCode = versionCode!!,
                    versionName = query["versionName"].orEmpty(),
                    url = "/agent/v1/apk/$sha256",
                    sha256 = sha256,
                    signingCertSha256 = cert,
                    minAgentVersion = query["minAgentVersion"]?.toLongOrNull() ?: 0,
                    rollout = rollout,
                )
            val signed =
                SignedDocument.issue(
                    keys.privateKey,
                    SignedDocument.RELEASE,
                    ReleaseManifest.serializer(),
                    manifest,
                )
            store.putRelease(PublishedRelease(manifest, signed), apk)
            reply(PublishReleaseResponse.serializer(), PublishReleaseResponse(sha256, versionCode))
        }

    /** Las contraseñas que pide la política del cliente, cada una cifrada para este equipo y todo firmado. */
    suspend fun wifiSecrets(
        context: RoutingContext,
        device: Device,
    ) = with(context) {
        val refs =
            store
                .policy(device.tenantId)
                ?.policy
                ?.wifi
                .orEmpty()
                .map { it.passwordRef }
                .toSet()
        val sealed =
            store
                .wifiSecrets(device.tenantId)
                .filterKeys { it in refs }
                .mapValues { SecretEnvelope.seal(device.encryptionKey, it.value.toByteArray(Charsets.UTF_8)) }
        val document = WifiSecrets(device.deviceId, device.tenantId, sealed)
        val signed = SignedDocument.issue(keys.privateKey, SignedDocument.WIFI, WifiSecrets.serializer(), document)
        reply(WifiSecretsResponse.serializer(), WifiSecretsResponse(signed))
    }

    suspend fun putWifiSecret(context: RoutingContext) =
        with(context) {
            val request = body(PutWifiSecretRequest.serializer()) ?: return
            val ref = call.parameters["ref"].orEmpty()
            if (request.password.isEmpty() || ref.isBlank()) return fail(HttpStatusCode.BadRequest, "secreto_vacio")
            store.putWifiSecret(call.parameters["id"].orEmpty(), ref, request.password)
            reply(PutWifiSecretResponse.serializer(), PutWifiSecretResponse(ref))
        }

    /** El servidor pone la versión y el cliente; lo demás viene de quien publica. */
    suspend fun publish(context: RoutingContext) =
        with(context) {
            val request = body(Policy.serializer()) ?: return
            val tenantId = call.parameters["id"].orEmpty()
            val problem = problemIn(request)
            if (problem != null) return fail(HttpStatusCode.BadRequest, problem)
            val version = (store.policy(tenantId)?.policy?.version ?: 0) + 1
            val policy = request.copy(version = version, tenantId = tenantId)
            val signed = SignedDocument.issue(keys.privateKey, SignedDocument.POLICY, Policy.serializer(), policy)
            store.putPolicy(tenantId, PublishedPolicy(policy, signed))
            reply(PublishPolicyResponse.serializer(), PublishPolicyResponse(version))
        }

    private fun problemIn(policy: Policy): String? =
        when {
            policy.kiosk.homePackage.isBlank() -> "falta_home_package"
            policy.kiosk.homePackage !in policy.kiosk.allowedPackages -> "home_package_no_permitido"
            policy.maintenance.maxMinutes !in 1..MAX_MAINTENANCE_MINUTES -> "mantenimiento_fuera_de_rango"
            policy.heartbeat.intervalMinutes < MIN_HEARTBEAT_MINUTES -> "latido_muy_frecuente"
            policy.lease.days < 1 -> "licencia_sin_dias"
            policy.wifi.any { it.ssid.isBlank() } -> "wifi_sin_ssid"
            policy.wifi.any { it.security !in WIFI_SECURITY } -> "wifi_seguridad_desconocida"
            policy.wifi.any { it.security != "OPEN" && it.passwordRef.isBlank() } -> "wifi_sin_referencia"
            else -> null
        }
}
