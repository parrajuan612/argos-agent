package co.intact.argos.agent.api

import android.os.Parcel
import android.os.Parcelable
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class ParcelablesTest {
    private fun <T : Parcelable> roundTrip(
        value: T,
        creator: Parcelable.Creator<T>,
    ): T {
        val parcel = Parcel.obtain()
        try {
            value.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return creator.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun deviceIdentitySobreviveAlParcel() {
        val identity = DeviceIdentity("d_123", "t_cafe_wm", "N78SERIAL", enrolled = true)
        assertEquals(identity, roundTrip(identity, DeviceIdentity.CREATOR))
    }

    @Test
    fun agentStateSobreviveAlParcel() {
        val state =
            AgentState(AgentState.MODE_KIOSK, policyVersion = 12, leaseExpiresAt = 1_800_000_000_000, agentVersionCode = 7)
        assertEquals(state, roundTrip(state, AgentState.CREATOR))
    }

    @Test
    fun agentStateDeLaVersion1SeLeeConVersionCero() {
        val parcel = Parcel.obtain()
        try {
            parcel.writeInt(AgentState.MODE_KIOSK)
            parcel.writeLong(3)
            parcel.writeLong(99)
            parcel.setDataPosition(0)
            val state = AgentState.CREATOR.createFromParcel(parcel)
            assertEquals(AgentState(AgentState.MODE_KIOSK, 3, 99, 0), state)
        } finally {
            parcel.recycle()
        }
    }
}
