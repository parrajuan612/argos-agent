package co.intact.argos.agent.api

import android.os.Parcel
import android.os.Parcelable

/** Identidad de la pistola (SDD §8). Antes del enrolamiento `enrolled` es false y los IDs vienen vacíos. */
data class DeviceIdentity(
    val deviceId: String,
    val tenantId: String,
    val serial: String,
    val enrolled: Boolean,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(
        dest: Parcel,
        flags: Int,
    ) {
        dest.writeString(deviceId)
        dest.writeString(tenantId)
        dest.writeString(serial)
        dest.writeInt(if (enrolled) 1 else 0)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<DeviceIdentity> =
            object : Parcelable.Creator<DeviceIdentity> {
                override fun createFromParcel(source: Parcel) =
                    DeviceIdentity(
                        deviceId = source.readString().orEmpty(),
                        tenantId = source.readString().orEmpty(),
                        serial = source.readString().orEmpty(),
                        enrolled = source.readInt() == 1,
                    )

                override fun newArray(size: Int) = arrayOfNulls<DeviceIdentity>(size)
            }
    }
}
