package co.intact.argos.agent.audit

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface AuditDao {
    @Insert
    suspend fun insert(event: AuditEvent): Long

    @Query("SELECT * FROM audit_events ORDER BY ts DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<AuditEvent>

    @Query("SELECT * FROM audit_events WHERE uploaded = 0 ORDER BY ts, id LIMIT :limit")
    suspend fun pendingUpload(limit: Int): List<AuditEvent>

    @Query("UPDATE audit_events SET uploaded = 1 WHERE id IN (:ids)")
    suspend fun markUploaded(ids: List<Long>)

    @Query("DELETE FROM audit_events WHERE ts < :before")
    suspend fun deleteOlderThan(before: Long): Int

    @Query("SELECT COUNT(*) FROM audit_events WHERE type = :type")
    suspend fun countByType(type: String): Int
}
