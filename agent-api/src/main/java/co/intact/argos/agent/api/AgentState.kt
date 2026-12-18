package co.intact.argos.agent.api

import android.os.Parcel
import android.os.Parcelable

/**
 * Estado del agente (SDD §5). `mode` es una de las constantes MODE_*.
 * `leaseExpiresAt` es epoch en milisegundos, 0 si no hay licencia.
 */
data class AgentState(
    val mode: Int,
    val policyVersion: Long,
    val leaseExpiresAt: Long,
    /** versionCode del agente instalado (contrato v2); 0 si el agente es de la versión 1. */
    val agentVersionCode: Long = 0,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(
        dest: Parcel,
        flags: Int,
    ) {
        dest.writeInt(mode)
        dest.writeLong(policyVersion)
        dest.writeLong(leaseExpiresAt)
        dest.writeLong(agentVersionCode)
    }

    companion object {
        const val MODE_UNMANAGED = 0
        const val MODE_PROVISIONING = 1
        const val MODE_KIOSK = 2
        const val MODE_MAINTENANCE = 3
        const val MODE_LOCKED = 4

        @JvmField
        val CREATOR: Parcelable.Creator<AgentState> =
            object : Parcelable.Creator<AgentState> {
                override fun createFromParcel(source: Parcel) =
                    AgentState(
                        mode = source.readInt(),
                        policyVersion = source.readLong(),
                        leaseExpiresAt = source.readLong(),
                        agentVersionCode = if (source.dataAvail() >= Long.SIZE_BYTES) source.readLong() else 0,
                    )

                override fun newArray(size: Int) = arrayOfNulls<AgentState>(size)
            }
    }
}
