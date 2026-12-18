package co.intact.argos.agent.commands

import android.content.Context
import androidx.core.content.edit
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType
import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.AgentStatus
import co.intact.argos.agent.state.EndCause
import co.intact.argos.agent.state.LockReason
import co.intact.argos.agent.state.MaintenanceVia
import co.intact.argos.agent.state.Transition
import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.Command
import co.intact.argos.protocol.CommandAck
import co.intact.argos.protocol.CommandStatus
import co.intact.argos.protocol.CommandType
import co.intact.argos.protocol.SignedDocument
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** Lo que un comando hace sobre el equipo y que no es de la máquina de estados. */
interface CommandActions {
    /** Borra los datos de la app; false si el sistema no lo logró. Bloquea hasta saberlo. */
    fun resetAppData(packageName: String): Boolean

    fun reboot()

    /** Pide una búsqueda de versiones sin esperar la ventana horaria. */
    fun checkUpdate()

    fun wipe()

    /** Resumen del equipo para soporte; va a la auditoría. */
    fun diagnostics(): String
}

/** Comandos ya vistos y lo que se respondió, para no ejecutar dos veces uno que el servidor reenvíe. */
interface SeenCommands {
    var entries: Map<String, CommandAck>
}

class PrefsSeenCommands(
    context: Context,
) : SeenCommands {
    private val prefs =
        context.createDeviceProtectedStorageContext().getSharedPreferences("agent_commands", Context.MODE_PRIVATE)
    private val serializer = MapSerializer(String.serializer(), CommandAck.serializer())

    override var entries: Map<String, CommandAck>
        get() =
            prefs.getString(KEY, null)?.let { runCatching { ApiJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
        set(value) {
            // commit: si el proceso muere justo después de ejecutar, el comando no debe repetirse.
            prefs.edit(commit = true) { putString(KEY, ApiJson.encodeToString(serializer, value)) }
        }

    private companion object {
        const val KEY = "seen"
    }
}

/**
 * Ejecuta los comandos firmados que trae el latido (§9.2). Solo corre el que cumple todo: firma del servidor,
 * tipo de documento, este equipo, vigente y no visto. Cada uno termina en un [CommandAck] que se devuelve al servidor.
 */
class CommandRunner(
    private val seen: SeenCommands,
    private val serverKeys: () -> List<ByteArray>,
    private val deviceId: () -> String?,
    /** Reloj del servidor (§7) si se conoce; si no, el del equipo. */
    private val now: () -> Long,
    private val dispatch: (AgentEvent) -> Transition,
    private val status: () -> AgentStatus,
    private val homePackage: () -> String,
    private val unsyncedCount: () -> Int,
    private val appBusy: () -> Boolean,
    private val actions: CommandActions,
    private val audit: (type: String, detail: String, result: String) -> Unit,
    private val localNow: () -> Long = System::currentTimeMillis,
) {
    /** Un comando atendido: su ack y, si lo hay, lo que debe pasar después de entregarlo (reiniciar, borrar). */
    class Handled(
        val id: String,
        val ack: CommandAck,
        val afterAck: (() -> Unit)? = null,
    )

    fun handle(documents: List<String>): List<Handled> = documents.mapNotNull { handle(it) }

    @Synchronized
    private fun handle(document: String): Handled? {
        val command = SignedDocument.verify(serverKeys(), SignedDocument.COMMAND, Command.serializer(), document)
        if (command == null) {
            audit(AuditType.COMMAND_RECEIVED, "comando descartado: firma o formato inválidos", AuditResult.REJECTED)
            return null
        }
        if (command.deviceId != deviceId()) {
            audit(AuditType.COMMAND_RECEIVED, "${command.id} ${command.type}: es de otro equipo", AuditResult.REJECTED)
            return null
        }
        seen.entries[command.id]?.let { return Handled(command.id, it) } // ya ejecutado: solo se repite el ack
        audit(AuditType.COMMAND_RECEIVED, "${command.id} ${command.type}", AuditResult.OK)
        if (now() >= command.expiresAt) return finish(command, CommandAck(CommandStatus.REFUSED, "vencido"))
        return execute(command)
    }

    private fun execute(command: Command): Handled =
        when (command.type) {
            CommandType.LOCK ->
                viaState(command, AgentEvent.Lock(LockReason.ADMIN, command.message))

            CommandType.UNLOCK -> viaState(command, AgentEvent.Unlock)

            CommandType.START_MAINTENANCE -> {
                val minutes = command.durationMinutes
                if (minutes == null || minutes <= 0) {
                    finish(command, CommandAck(CommandStatus.REFUSED, "falta_duracion"))
                } else {
                    viaState(command, AgentEvent.StartMaintenance(localNow() + minutes * MINUTE, MaintenanceVia.REMOTE_COMMAND))
                }
            }

            CommandType.END_MAINTENANCE -> viaState(command, AgentEvent.EndMaintenance(EndCause.REMOTE_COMMAND))

            CommandType.SYNC_POLICY -> finish(command, CommandAck(CommandStatus.DONE, "la política se baja en este latido"))

            CommandType.CHECK_UPDATE ->
                if (appBusy() && !command.force) {
                    finish(command, CommandAck(CommandStatus.REFUSED, "app_ocupada"))
                } else {
                    actions.checkUpdate()
                    finish(command, CommandAck(CommandStatus.DONE, "buscando versión nueva"))
                }

            CommandType.COLLECT_DIAGNOSTICS -> finish(command, CommandAck(CommandStatus.DONE, actions.diagnostics()))

            CommandType.RESET_APP_DATA -> guarded(command) { resetAppData(command) }

            CommandType.REBOOT -> finish(command, CommandAck(CommandStatus.DONE, "reinicia"), afterAck = actions::reboot)

            CommandType.WIPE -> guarded(command) { finish(command, CommandAck(CommandStatus.DONE, "borra"), afterAck = actions::wipe) }
        }

    /** RESET_APP_DATA y WIPE pierden datos: se niegan con datos sin subir o la app ocupada, salvo `force`. */
    private fun guarded(
        command: Command,
        run: () -> Handled,
    ): Handled {
        if (!command.force) {
            val pending = unsyncedCount()
            if (pending > 0) return finish(command, CommandAck(CommandStatus.REFUSED, "datos_sin_sincronizar:$pending"))
            if (appBusy()) return finish(command, CommandAck(CommandStatus.REFUSED, "app_ocupada"))
        }
        return run()
    }

    private fun resetAppData(command: Command): Handled {
        val ok = actions.resetAppData(homePackage())
        val ack = if (ok) CommandAck(CommandStatus.DONE) else CommandAck(CommandStatus.FAILED, "el sistema no pudo borrar los datos")
        return finish(command, ack)
    }

    private fun viaState(
        command: Command,
        event: AgentEvent,
    ): Handled {
        val transition = dispatch(event)
        val ack =
            transition.rejection?.let { CommandAck(CommandStatus.REFUSED, it) }
                ?: CommandAck(CommandStatus.DONE, status().mode.name)
        return finish(command, ack)
    }

    private fun finish(
        command: Command,
        ack: CommandAck,
        afterAck: (() -> Unit)? = null,
    ): Handled {
        // Se recuerda antes de actuar: un reinicio o borrado en medio no debe repetir el comando.
        seen.entries = (seen.entries + (command.id to ack)).entries.toList().takeLast(MAX_SEEN).associate { it.key to it.value }
        val result = if (ack.status == CommandStatus.DONE) AuditResult.OK else AuditResult.REJECTED
        audit(AuditType.COMMAND_EXECUTED, "${command.id} ${command.type} ${ack.status} ${ack.detail}".trim(), result)
        return Handled(command.id, ack, afterAck)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val MAX_SEEN = 100
    }
}
