package com.voicetrainer.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY isActive DESC, importedAtMs DESC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ModelEntity?

    @Query("SELECT * FROM models WHERE sha256 = :sha256 AND pipelineType = :pipelineType LIMIT 1")
    suspend fun findByHashAndPipeline(sha256: String, pipelineType: String): ModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ModelEntity)

    @Query("UPDATE models SET isActive = 0 WHERE pipelineType = :pipelineType")
    suspend fun deactivatePipeline(pipelineType: String)

    @Query("UPDATE models SET isActive = :active WHERE id = :id")
    suspend fun setActive(id: String, active: Boolean)

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun deleteById(id: String)
}
