package com.voicetrainer.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UploadRecordDao {
    @Query("SELECT * FROM upload_records WHERE targetKey = :targetKey ORDER BY updatedAtMs DESC")
    fun observeByTarget(targetKey: String): Flow<List<UploadRecordEntity>>

    @Query("SELECT * FROM upload_records WHERE targetKey = :targetKey")
    suspend fun getByTargetOnce(targetKey: String): List<UploadRecordEntity>

    @Query("SELECT * FROM upload_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): UploadRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: UploadRecordEntity)

    @Query("DELETE FROM upload_records WHERE recordingId = :recordingId")
    suspend fun deleteForRecording(recordingId: String)

    @Query("DELETE FROM upload_records WHERE targetKey = :targetKey")
    suspend fun deleteByTarget(targetKey: String)
}
