package co.intact.argos.agent.audit

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = android.app.Application::class)
class AuditLogTest {
    private lateinit var db: AuditDatabase
    private var now = TimeUnit.DAYS.toMillis(100)

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AuditDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun tearDown() = db.close()

    private fun auditLog() = AuditLog(db.auditDao(), TestScope(), clock = { now })

    @Test
    fun registraEventoConTodosLosCampos() =
        runTest {
            val saved = auditLog().record(AuditType.AIDL_CALLER_REJECTED, AuditActor.LOCAL, "uid=10200", AuditResult.REJECTED)
            val stored = db.auditDao().recent(10).single()
            assertEquals(saved, stored)
            assertEquals(now, stored.ts)
            assertEquals(false, stored.uploaded)
        }

    @Test
    fun recientesEnOrdenDescendente() =
        runTest {
            val log = auditLog()
            log.record(AuditType.ADMIN_ENABLED, AuditActor.SYSTEM, "", AuditResult.OK)
            now += 1000
            log.record(AuditType.AIDL_CALLER_REJECTED, AuditActor.LOCAL, "", AuditResult.REJECTED)
            assertEquals(
                listOf(AuditType.AIDL_CALLER_REJECTED, AuditType.ADMIN_ENABLED),
                log.recent(10).map { it.type },
            )
        }

    @Test
    fun podaBorraLoQuePasaDe30Dias() =
        runTest {
            val log = auditLog()
            log.record(AuditType.ADMIN_ENABLED, AuditActor.SYSTEM, "viejo", AuditResult.OK)
            now += TimeUnit.DAYS.toMillis(31)
            log.record(AuditType.ADMIN_ENABLED, AuditActor.SYSTEM, "nuevo", AuditResult.OK)
            assertEquals(1, log.prune())
            assertEquals(listOf("nuevo"), log.recent(10).map { it.detail })
        }

    @Test
    fun pendientesDeSubirYMarcado() =
        runTest {
            val log = auditLog()
            val a = log.record(AuditType.ADMIN_ENABLED, AuditActor.SYSTEM, "", AuditResult.OK)
            log.record(AuditType.ADMIN_DISABLED, AuditActor.SYSTEM, "", AuditResult.OK)
            db.auditDao().markUploaded(listOf(a.id))
            assertEquals(listOf(AuditType.ADMIN_DISABLED), db.auditDao().pendingUpload(10).map { it.type })
        }
}
