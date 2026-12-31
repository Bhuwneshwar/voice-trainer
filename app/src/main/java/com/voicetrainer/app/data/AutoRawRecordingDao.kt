package com.voicetrainer.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AutoRawRecordingDao {
    @Query("SELECT * FROM auto_raw_recordings ORDER BY startedAtMs DESC")
    fun observeAll(): Flow<List<AutoRawRecordingEntity>>

    @Query("SELECT * FROM auto_raw_recordings ORDER BY startedAtMs ASC")
    suspend fun getAllOnce(): List<AutoRawRecordingEntity>

    @Query("SELECT * FROM auto_raw_recordings WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AutoRawRecordingEntity?

    @Query(
        "SELECT * FROM auto_raw_recordings WHERE status IN ('RECORDED','SPEECH_PROCESSING','NOISE_PROCESSING') ORDER BY startedAtMs ASC LIMIT 1"
    )
    suspend fun nextPending(): AutoRawRecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AutoRawRecordingEntity)

    @Query("UPDATE auto_raw_recordings SET status = :status, speechProgress = :speechProgress, noiseProgress = :noiseProgress, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateProgress(
        id: String,
        status: String,
        speechProgress: Int,
        noiseProgress: Int,
        errorMessage: String?
    )

    @Query("UPDATE auto_raw_recordings SET status = 'RECORDED', speechProgress = 0, noiseProgress = 0, errorMessage = NULL WHERE status = 'FAILED'")
    suspend fun retryFailed()

    @Query("UPDATE auto_raw_recordings SET status = 'RECORDED' WHERE status IN ('SPEECH_PROCESSING','NOISE_PROCESSING')")
    suspend fun resetInFlight()

    @Query("DELETE FROM auto_raw_recordings WHERE id = :id")
    suspend fun deleteById(id: String)
}
