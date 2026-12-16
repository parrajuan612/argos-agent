package co.intact.argos.agent

import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import co.intact.argos.agent.api.ArgosAgentApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Los intents obligatorios de Android 12 y el servicio AIDL resuelven a los componentes del agente. */
@RunWith(AndroidJUnit4::class)
class ProvisioningIntentsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val pm = context.packageManager

    private fun resolveActivity(action: String) =
        pm.resolveActivity(Intent(action).setPackage(context.packageName), PackageManager.MATCH_DEFAULT_ONLY)

    @Test
    fun getProvisioningModeResuelve() {
        val info = resolveActivity(DevicePolicyManager.ACTION_GET_PROVISIONING_MODE)
        assertNotNull(info)
        assertEquals("co.intact.argos.agent.provisioning.GetProvisioningModeActivity", info!!.activityInfo.name)
        assertEquals("android.permission.BIND_DEVICE_ADMIN", info.activityInfo.permission)
    }

    @Test
    fun adminPolicyComplianceResuelve() {
        val info = resolveActivity(DevicePolicyManager.ACTION_ADMIN_POLICY_COMPLIANCE)
        assertNotNull(info)
        assertEquals("co.intact.argos.agent.provisioning.PolicyComplianceActivity", info!!.activityInfo.name)
        assertEquals("android.permission.BIND_DEVICE_ADMIN", info.activityInfo.permission)
    }

    @Test
    fun servicioAidlResuelve() {
        val info = pm.resolveService(ArgosAgentApi.bindIntent(), 0)
        assertNotNull(info)
        assertEquals(true, info!!.serviceInfo.exported)
    }
}
