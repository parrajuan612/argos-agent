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

        fun create(context: Context): AuditDatabase =
            Room.databaseBuilder(context.applicationContext, AuditDatabase::class.java, NAME).build()
    }
}
