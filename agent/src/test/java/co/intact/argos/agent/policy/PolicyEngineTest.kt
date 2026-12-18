package co.intact.argos.agent.policy

import co.intact.argos.agent.state.AgentMode
import co.intact.argos.protocol.Policy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class PolicyEngineTest {
    private val applied = mutableListOf<DeviceConfig>()
    private val policy =
        Policy(
            version = 1,
            kiosk = Policy.Kiosk(homePackage = "com.vault.argos", allowedPackages = listOf("com.vault.argos", "com.pda.scanner")),
        )

    private fun engine(keepUsbDebugging: Boolean = false) =
        PolicyEngine(
            gateway = { applied += it },
            agentPackage = "co.intact.argos.agent",
            homeActivity = "co.intact.argos.agent.kiosk.KioskHomeActivity",
            keepUsbDebugging = keepUsbDebugging,
        )

    @Test
    fun kioscoAplicaTodaLaPolitica() {
        val config = engine().plan(policy, AgentMode.KIOSK)!!
        assertEquals(listOf("co.intact.argos.agent", "com.vault.argos", "com.pda.scanner"), config.lockTaskPackages)
        assertEquals(setOf(LockTaskFeature.GLOBAL_ACTIONS), config.lockTaskFeatures)
        assertTrue(config.statusBarDisabled)
        assertTrue(config.keyguardDisabled)
        assertEquals(UserRestriction.entries.toSet(), config.restrictions)
        assertEquals("co.intact.argos.agent.kiosk.KioskHomeActivity", config.persistentHome)
        assertEquals("America/Bogota", config.timeZone)
        assertEquals(listOf("co.intact.argos.agent", "com.vault.argos"), config.uninstallBlocked)
        assertEquals("Equipo de Intact Solutions · Soporte: +57 313 4963159", config.lockScreenInfo)
    }

    @Test
    fun laConfiguracionDeLaAppLlegaEnTodosLosEstados() {
        val appConfig = mapOf("com.vault.argos" to buildJsonObject { put("siteId", "s_castellana") })
        val config = policy.copy(appConfig = appConfig)
        for (mode in listOf(AgentMode.PROVISIONING, AgentMode.KIOSK, AgentMode.MAINTENANCE, AgentMode.LOCKED)) {
            assertEquals(appConfig, engine().plan(config, mode)!!.appRestrictions)
        }
    }

    @Test
    fun debugNuncaDesactivaLaDepuracionUsb() {
        val config = engine(keepUsbDebugging = true).plan(policy, AgentMode.KIOSK)!!
        assertFalse(UserRestriction.DEBUGGING_FEATURES in config.restrictions)
    }

    @Test
    fun mantenimientoHabilitaBarraPeroMantieneLoCritico() {
        val config = engine().plan(policy, AgentMode.MAINTENANCE)!!
        assertFalse(config.statusBarDisabled)
        assertTrue(config.lockTaskPackages.isEmpty())
        assertEquals(
            setOf(UserRestriction.FACTORY_RESET, UserRestriction.ADD_USER, UserRestriction.MODIFY_ACCOUNTS),
            config.restrictions,
        )
        assertEquals(listOf("co.intact.argos.agent", "com.vault.argos"), config.uninstallBlocked)
    }

    @Test
    fun bloqueadoSoloPermiteAlAgente() {
        val config = engine().plan(policy, AgentMode.LOCKED)!!
        assertEquals(listOf("co.intact.argos.agent"), config.lockTaskPackages)
        assertTrue(config.lockTaskFeatures.isEmpty())
        assertTrue(config.statusBarDisabled)
    }

    @Test
    fun aprovisionandoNoActivaKiosco() {
        val config = engine().plan(policy, AgentMode.PROVISIONING)!!
        assertTrue(config.lockTaskPackages.isEmpty())
        assertNull(config.persistentHome)
        assertFalse(config.statusBarDisabled)
    }

    @Test
    fun sinAdministrarNoAplicaNada() {
        assertNull(engine().apply(policy, AgentMode.UNMANAGED))
        assertTrue(applied.isEmpty())
    }

    @Test
    fun aplicarDosVecesProduceLaMismaConfiguracion() {
        val engine = engine()
        engine.apply(policy, AgentMode.KIOSK)
        engine.apply(policy, AgentMode.KIOSK)
        assertEquals(2, applied.size)
        assertEquals(applied[0], applied[1])
    }

    @Test
    fun funcionesDeLockTaskDesconocidasSeIgnoran() {
        val custom = policy.copy(kiosk = policy.kiosk.copy(lockTaskFeatures = listOf("GLOBAL_ACTIONS", "INVENTADA")))
        assertEquals(setOf(LockTaskFeature.GLOBAL_ACTIONS), engine().plan(custom, AgentMode.KIOSK)!!.lockTaskFeatures)
    }
}
