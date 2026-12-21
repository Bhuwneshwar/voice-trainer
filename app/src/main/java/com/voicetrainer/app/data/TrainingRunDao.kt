package com.voicetrainer.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TrainingRunDao {
    @Query("SELECT * FROM training_runs ORDER BY trainedAtMs DESC")
    fun observeAll(): Flow<List<TrainingRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(run: TrainingRunEntity)

    @Query("DELETE FROM training_runs WHERE id = :id")
    suspend fun deleteById(id: String)
}
