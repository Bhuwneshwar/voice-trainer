package com.voicetrainer.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AutoClipDao {
    @Query("SELECT * FROM auto_clips ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<AutoClipEntity>>

    @Query("SELECT * FROM auto_clips WHERE bucket IN (:buckets) AND importedRecordingId IS NULL ORDER BY createdAtMs ASC")
    suspend fun getUnimportedByBuckets(buckets: List<String>): List<AutoClipEntity>

    @Query("SELECT * FROM auto_clips WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AutoClipEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AutoClipEntity)

    @Query("UPDATE auto_clips SET bucket = :bucket WHERE id = :id")
    suspend fun updateBucket(id: String, bucket: String)

    @Query("UPDATE auto_clips SET importedRecordingId = :recordingId WHERE id = :id")
    suspend fun markImported(id: String, recordingId: String)

    @Query("DELETE FROM auto_clips WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM auto_clips WHERE bucket IN (:buckets) AND importedRecordingId IS NULL")
    suspend fun deleteUnimportedByBuckets(buckets: List<String>): Int

    @Query("DELETE FROM auto_clips WHERE rawId = :rawId AND importedRecordingId IS NULL")
    suspend fun deleteUnimportedByRawId(rawId: String)
}
