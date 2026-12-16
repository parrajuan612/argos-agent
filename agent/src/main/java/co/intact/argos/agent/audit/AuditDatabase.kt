package co.intact.argos.agent.audit

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [AuditEvent::class], version = 1, exportSchema = true)
abstract class AuditDatabase : RoomDatabase() {
    abstract fun auditDao(): AuditDao

    companion object {
        private const val NAME = "argos-agent-audit.db"

        /** En almacenamiento protegido: se audita también antes de que Android desbloquee (arranque directo). */
        fun create(context: Context): AuditDatabase {
            val path = context.createDeviceProtectedStorageContext().getDatabasePath(NAME).absolutePath
            return Room.databaseBuilder(context.applicationContext, AuditDatabase::class.java, path).build()
        }
    }
}
