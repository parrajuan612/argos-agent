package co.intact.argos.mock

import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.AuditRecord
import co.intact.argos.protocol.CommandAck
import co.intact.argos.protocol.CommandType
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.ReleaseManifest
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
data class QueuedCommand(
    val id: String,
    val deviceId: String,
    val type: CommandType,
    val signed: String,
    val expiresAt: Long,
    val ack: CommandAck? = null,
)

@Serializable
data class PublishedPolicy(
    val policy: Policy,
    val signed: String,
)

@Serializable
data class PublishedRelease(
    val manifest: ReleaseManifest,
    val signed: String,
)

@Serializable
private data class Snapshot(
    val tickets: Map<String, EnrollmentTicket> = emptyMap(),
    val devices: Map<String, Device> = emptyMap(),
    val commands: Map<String, QueuedCommand> = emptyMap(),
    /** Última política de cada cliente. */
    val policies: Map<String, PublishedPolicy> = emptyMap(),
    /** Contraseñas Wi-Fi por cliente y referencia (en claro: es un mock; el real las guarda en el Vault). */
    val wifiSecrets: Map<String, Map<String, String>> = emptyMap(),
    /** Versión vigente de cada paquete en cada canal: canal → paquete → manifiesto firmado. */
    val releases: Map<String, Map<String, PublishedRelease>> = emptyMap(),
)

/** Estado del mock: en memoria y, si hay [file], guardado en disco (§10). */
class MockStore(
    private val file: File? = null,
) {
    private var data =
        file?.takeIf { it.isFile }?.let { ApiJson.decodeFromString(Snapshot.serializer(), it.readText()) }
            ?: Snapshot()
    private val nonces = mutableMapOf<String, Pair<String, Long>>()
    private val apks = mutableMapOf<String, ByteArray>()
    private val apkDir = file?.parentFile?.let { File(it, "apks") }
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
    fun command(id: String): QueuedCommand? = data.commands[id]

    @Synchronized
    fun putCommand(command: QueuedCommand) = save(data.copy(commands = data.commands + (command.id to command)))

    /** Sin confirmar y sin vencer, en el orden en que se encolaron. */
    @Synchronized
    fun pendingCommands(
        deviceId: String,
        now: Long,
    ): List<QueuedCommand> =
        data.commands.values.filter { it.deviceId == deviceId && it.ack == null && now < it.expiresAt }

    @Synchronized
    fun policy(tenantId: String): PublishedPolicy? = data.policies[tenantId]

    @Synchronized
    fun putPolicy(
        tenantId: String,
        policy: PublishedPolicy,
    ) = save(data.copy(policies = data.policies + (tenantId to policy)))

    @Synchronized
    fun wifiSecrets(tenantId: String): Map<String, String> = data.wifiSecrets[tenantId].orEmpty()

    @Synchronized
    fun putWifiSecret(
        tenantId: String,
        ref: String,
        password: String,
    ) = save(data.copy(wifiSecrets = data.wifiSecrets + (tenantId to (wifiSecrets(tenantId) + (ref to password)))))

    @Synchronized
    fun releases(channel: String): List<PublishedRelease> =
        data.releases[channel]
            .orEmpty()
            .values
            .toList()

    @Synchronized
    fun release(
        channel: String,
        packageName: String,
    ): PublishedRelease? = data.releases[channel]?.get(packageName)

    /** Guarda el APK (en disco si el almacén lo está) y deja el manifiesto como vigente del paquete. */
    @Synchronized
    fun putRelease(
        release: PublishedRelease,
        apk: ByteArray,
    ) {
        apks[release.manifest.sha256] = apk
        apkDir?.let {
            it.mkdirs()
            File(it, release.manifest.sha256 + ".apk").writeBytes(apk)
        }
        val channel = release.manifest.channel
        val current = data.releases[channel].orEmpty()
        save(data.copy(releases = data.releases + (channel to (current + (release.manifest.packageName to release)))))
    }

    @Synchronized
    fun apk(sha256: String): ByteArray? =
        apks[sha256] ?: apkDir?.let { File(it, "$sha256.apk") }?.takeIf { it.isFile }?.readBytes()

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
