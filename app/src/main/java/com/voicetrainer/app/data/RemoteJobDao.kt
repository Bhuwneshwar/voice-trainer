package com.voicetrainer.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RemoteJobDao {
    @Query("SELECT * FROM remote_training_jobs ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<RemoteJobEntity>>

    @Query("SELECT * FROM remote_training_jobs ORDER BY createdAtMs DESC LIMIT 1")
    fun observeLatest(): Flow<RemoteJobEntity?>

    @Query("SELECT * FROM remote_training_jobs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): RemoteJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RemoteJobEntity)

    @Query(
        "UPDATE remote_training_jobs SET status = :status, progressPercent = :progressPercent, " +
            "currentStep = :currentStep, errorMessage = :errorMessage, updatedAtMs = :updatedAtMs WHERE id = :id"
    )
    suspend fun updateState(
        id: String,
        status: String,
        progressPercent: Int,
        currentStep: String,
        errorMessage: String?,
        updatedAtMs: Long
    )

    @Query("UPDATE remote_training_jobs SET runtimeName = :runtimeName, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateRuntime(id: String, runtimeName: String, updatedAtMs: Long)

    @Query("UPDATE remote_training_jobs SET logTail = :logTail, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateLog(id: String, logTail: String, updatedAtMs: Long)
}
