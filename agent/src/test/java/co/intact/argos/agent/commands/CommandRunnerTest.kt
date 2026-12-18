package co.intact.argos.agent.commands

import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.AgentStatus
import co.intact.argos.agent.state.StateMachine
import co.intact.argos.agent.state.Transition
import co.intact.argos.protocol.Command
import co.intact.argos.protocol.CommandAck
import co.intact.argos.protocol.CommandStatus
import co.intact.argos.protocol.CommandType
import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.SignedDocument
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class CommandRunnerTest {
    private val server = Ed25519.generate()
    private var clock = 1_000_000L
    private var status = AgentStatus(AgentMode.KIOSK)
    private var unsynced = 0
    private var busy = false
    private var resetOk = true
    private val calls = mutableListOf<String>()
    private val audit = mutableListOf<String>()
    private val seen =
        object : SeenCommands {
            override var entries: Map<String, CommandAck> = emptyMap()
        }
    private val machine = StateMachine({ clock }, { 60 })
    private val actions =
        object : CommandActions {
            override fun resetAppData(packageName: String): Boolean {
                calls += "reset:$packageName"
                return resetOk
            }

            override fun reboot() {
                calls += "reboot"
            }

            override fun checkUpdate() {
                calls += "update"
            }

            override fun wipe() {
                calls += "wipe"
            }

            override fun diagnostics() = "diag"
        }

    private fun runner(keys: List<ByteArray> = listOf(server.publicKey)) =
        CommandRunner(
            seen = seen,
            serverKeys = { keys },
            deviceId = { "dev-1" },
            now = { clock },
            dispatch = { event: AgentEvent ->
                val t: Transition = machine.reduce(status, event)
                status = t.next
                t
            },
            status = { status },
            homePackage = { "com.app" },
            unsyncedCount = { unsynced },
            appBusy = { busy },
            actions = actions,
            audit = { type, detail, result -> audit += "$type $detail $result" },
            localNow = { clock },
        )

    private fun sign(
        type: CommandType,
        id: String = "c1",
        deviceId: String = "dev-1",
        expiresAt: Long = clock + 60_000,
        minutes: Int? = null,
        force: Boolean = false,
        key: ByteArray = server.privateKey,
        docType: String = SignedDocument.COMMAND,
    ) = SignedDocument.issue(
        key,
        docType,
        Command.serializer(),
        Command(id, deviceId, type, clock, expiresAt, minutes, "aviso", force),
    )

    private fun one(
        document: String,
        r: CommandRunner = runner(),
    ) = r.handle(listOf(document)).singleOrNull()

    @Test
    fun bloquearYDesbloquear() {
        assertEquals(CommandStatus.DONE, one(sign(CommandType.LOCK))?.ack?.status)
        assertEquals(AgentMode.LOCKED, status.mode)
        assertEquals("aviso", status.lockMessage)
        assertEquals(CommandStatus.DONE, one(sign(CommandType.UNLOCK, "c2"))?.ack?.status)
        assertEquals(AgentMode.KIOSK, status.mode)
    }

    @Test
    fun noEjecutaDosVecesElMismoComandoPeroRepiteElAck() {
        val doc = sign(CommandType.LOCK)
        val first = one(doc)
        status = AgentStatus(AgentMode.KIOSK) // si se ejecutara de nuevo, volvería a bloquear
        val second = one(doc)
        assertEquals(first?.ack, second?.ack)
        assertEquals(AgentMode.KIOSK, status.mode)
    }

    @Test
    fun descartaFirmaAjenaTipoEquivocadoOtroEquipoYVencido() {
        val other = Ed25519.generate()
        assertNull(one(sign(CommandType.LOCK, key = other.privateKey)))
        assertNull(one(sign(CommandType.LOCK, docType = SignedDocument.LICENSE)))
        assertNull(one(sign(CommandType.LOCK, deviceId = "dev-2")))
        val expired = one(sign(CommandType.LOCK, expiresAt = clock - 1))
        assertEquals(CommandStatus.REFUSED, expired?.ack?.status)
        assertEquals(AgentMode.KIOSK, status.mode)
    }

    @Test
    fun mantenimientoRemotoRespetaDuracionYLimite() {
        assertEquals(CommandStatus.REFUSED, one(sign(CommandType.START_MAINTENANCE, "a"))?.ack?.status)
        assertEquals(CommandStatus.REFUSED, one(sign(CommandType.START_MAINTENANCE, "b", minutes = 120))?.ack?.status)
        assertEquals(CommandStatus.DONE, one(sign(CommandType.START_MAINTENANCE, "c", minutes = 30))?.ack?.status)
        assertEquals(AgentMode.MAINTENANCE, status.mode)
        assertEquals(CommandStatus.DONE, one(sign(CommandType.END_MAINTENANCE, "d"))?.ack?.status)
        assertEquals(AgentMode.KIOSK, status.mode)
    }

    @Test
    fun desbloquearSinEstarBloqueadoSeRechaza() {
        assertEquals(CommandStatus.REFUSED, one(sign(CommandType.UNLOCK))?.ack?.status)
    }

    @Test
    fun borrarDatosSeNiegaConDatosSinSincronizarSalvoForce() {
        unsynced = 3
        val refused = one(sign(CommandType.RESET_APP_DATA, "a"))
        assertEquals(CommandStatus.REFUSED, refused?.ack?.status)
        assertTrue(refused?.ack?.detail?.startsWith("datos_sin_sincronizar") == true)
        assertTrue(calls.isEmpty())
        assertEquals(CommandStatus.DONE, one(sign(CommandType.RESET_APP_DATA, "b", force = true))?.ack?.status)
        assertEquals(listOf("reset:com.app"), calls)
    }

    @Test
    fun borrarDatosSeNiegaConLaAppOcupada() {
        busy = true
        assertEquals("app_ocupada", one(sign(CommandType.RESET_APP_DATA))?.ack?.detail)
    }

    @Test
    fun borrarDatosQueFallaSeInforma() {
        resetOk = false
        assertEquals(CommandStatus.FAILED, one(sign(CommandType.RESET_APP_DATA))?.ack?.status)
    }

    @Test
    fun reiniciarYBorrarTodoSeEjecutanDespuesDelAck() {
        val reboot = one(sign(CommandType.REBOOT, "a"))
        assertNotNull(reboot?.afterAck)
        assertTrue(calls.isEmpty())
        reboot?.afterAck?.invoke()
        assertEquals(listOf("reboot"), calls)

        unsynced = 1
        assertNull(one(sign(CommandType.WIPE, "b"))?.afterAck)
        val wipe = one(sign(CommandType.WIPE, "c", force = true))
        wipe?.afterAck?.invoke()
        assertEquals(listOf("reboot", "wipe"), calls)
    }

    @Test
    fun auditaRecibidoYEjecutado() {
        one(sign(CommandType.LOCK))
        assertTrue(audit.any { it.startsWith("COMMAND_RECEIVED c1 LOCK") })
        assertTrue(audit.any { it.startsWith("COMMAND_EXECUTED c1 LOCK DONE") })
    }

    @Test
    fun diagnosticoYActualizacionPendiente() {
        assertEquals("diag", one(sign(CommandType.COLLECT_DIAGNOSTICS, "a"))?.ack?.detail)
        assertEquals(CommandStatus.DONE, one(sign(CommandType.CHECK_UPDATE, "b"))?.ack?.status)
        assertEquals(listOf("update"), calls)
        busy = true
        assertEquals("app_ocupada", one(sign(CommandType.CHECK_UPDATE, "c"))?.ack?.detail)
        assertEquals(CommandStatus.DONE, one(sign(CommandType.CHECK_UPDATE, "d", force = true))?.ack?.status)
    }
}
