package co.intact.argos.mock

import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.AuditRecord
import kotlinx.serialization.Serializable
import java.io.File
import java.security.SecureRandom
import java.util.Base64

@Serializable
data class EnrollmentTicket(
    val tenantId: String,
    val expiresAt: Long,
    /** Equipo que lo usó; el mismo equipo puede repetir la petición si perdió la respuesta. */
    val deviceId: String? = null,
)

@Serializable
data class Device(
    val deviceId: String,
    val tenantId: String,
    val publicKey: String,
    val encryptionKey: String,
    /** Base64url. En el servidor real va cifrado (§6.3). */
    val secret: String,
    val serial: String = "",
    val model: String = "",
    val lastHeartbeat: Long = 0,
    val lastState: String = "",
    val events: List<AuditRecord> = emptyList(),
)

@Serializable
private data class Snapshot(
    val tickets: Map<String, EnrollmentTicket> = emptyMap(),
    val devices: Map<String, Device> = emptyMap(),
)

/** Estado del mock: en memoria y, si hay [file], guardado en disco (§10). */
class MockStore(
    private val file: File? = null,
) {
    private var data =
        file?.takeIf { it.isFile }?.let { ApiJson.decodeFromString(Snapshot.serializer(), it.readText()) }
            ?: Snapshot()
    private val nonces = mutableMapOf<String, Pair<String, Long>>()
    private val random = SecureRandom()

    fun randomText(bytes: Int = 24): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))

    fun randomHex(bytes: Int): String = ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    @Synchronized
    fun ticket(token: String): EnrollmentTicket? = data.tickets[token]

    @Synchronized
    fun putTicket(
        token: String,
        ticket: EnrollmentTicket,
    ) = save(data.copy(tickets = data.tickets + (token to ticket)))

    @Synchronized
    fun device(deviceId: String): Device? = data.devices[deviceId]

    @Synchronized
    fun putDevice(device: Device) = save(data.copy(devices = data.devices + (device.deviceId to device)))

    @Synchronized
    fun putNonce(
        deviceId: String,
        nonce: String,
        expiresAt: Long,
    ) {
        nonces[deviceId] = nonce to expiresAt
    }

    /** Un solo uso: se borra aunque no coincida. */
    @Synchronized
    fun consumeNonce(
        deviceId: String,
        nonce: String,
        now: Long,
    ): Boolean = nonces.remove(deviceId)?.let { it.first == nonce && now < it.second } ?: false

    private fun save(next: Snapshot) {
        data = next
        val target = file ?: return
        target.parentFile?.mkdirs()
        target.writeText(ApiJson.encodeToString(Snapshot.serializer(), next))
        // Contiene los secretos de desarrollo de cada equipo.
        target.setReadable(false, false)
        target.setReadable(true, true)
    }
}
