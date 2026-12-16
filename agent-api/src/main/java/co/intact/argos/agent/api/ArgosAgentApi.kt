package co.intact.argos.agent.api

import android.content.ComponentName
import android.content.Intent

/** Constantes del contrato entre el agente y la app Argos (SDD §9.5). */
object ArgosAgentApi {
    /** Versión del contrato. Se sube cada vez que se agrega un método a IArgosAgent. */
    const val API_VERSION = 1

    const val AGENT_PACKAGE = "co.intact.argos.agent"
    const val ACTION_BIND = "co.intact.argos.agent.action.BIND_AGENT"
    private const val SERVICE_CLASS = "co.intact.argos.agent.service.ArgosAgentService"

    /** Errores de [ITokenCallback.onError]. */
    const val ERROR_NOT_ENROLLED = 1
    const val ERROR_NETWORK = 2
    const val ERROR_INTERNAL = 3

    /** Intent explícito para `bindService` desde la app Argos. */
    fun bindIntent(): Intent = Intent(ACTION_BIND).setComponent(ComponentName(AGENT_PACKAGE, SERVICE_CLASS))
}
