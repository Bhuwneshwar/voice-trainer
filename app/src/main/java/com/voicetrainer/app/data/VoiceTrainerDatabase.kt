package com.voicetrainer.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        RecordingEntity::class,
        TrainingRunEntity::class,
        ModelEntity::class,
        RemoteJobEntity::class,
        AutoRawRecordingEntity::class,
        AutoClipEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class VoiceTrainerDatabase : RoomDatabase() {
    abstract fun recordingDao(): RecordingDao
    abstract fun trainingRunDao(): TrainingRunDao
    abstract fun modelDao(): ModelDao
    abstract fun remoteJobDao(): RemoteJobDao
    abstract fun autoRawRecordingDao(): AutoRawRecordingDao
    abstract fun autoClipDao(): AutoClipDao

    companion object {
        @Volatile
        private var INSTANCE: VoiceTrainerDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS upload_records (
                        id TEXT NOT NULL PRIMARY KEY,
                        recordingId TEXT NOT NULL,
                        targetKey TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        category TEXT NOT NULL,
                        sha256 TEXT NOT NULL,
                        status TEXT NOT NULL,
                        remoteFileId TEXT NOT NULL,
                        errorMessage TEXT,
                        attemptCount INTEGER NOT NULL,
                        updatedAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS training_runs (
                        id TEXT NOT NULL PRIMARY KEY,
                        pipelineType TEXT NOT NULL,
                        modelName TEXT NOT NULL,
                        modelVersion TEXT NOT NULL,
                        wakePhrase TEXT NOT NULL,
                        trainedAtUtc TEXT NOT NULL,
                        trainedAtMs INTEGER NOT NULL,
                        positiveSamplesUsed INTEGER NOT NULL,
                        negativeSamplesUsed INTEGER NOT NULL,
                        unseenTestSamples INTEGER NOT NULL,
                        falseAcceptanceRate REAL NOT NULL,
                        falseRejectionRate REAL NOT NULL,
                        precision REAL NOT NULL,
                        recall REAL NOT NULL,
                        accuracy REAL NOT NULL,
                        notes TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS models (
                        id TEXT NOT NULL PRIMARY KEY,
                        fileName TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        pipelineType TEXT NOT NULL,
                        version TEXT NOT NULL,
                        wakePhrase TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL,
                        sha256 TEXT NOT NULL,
                        isValidOnnx INTEGER NOT NULL,
                        validationMessage TEXT NOT NULL,
                        inputSignature TEXT NOT NULL,
                        outputSignature TEXT NOT NULL,
                        isActive INTEGER NOT NULL,
                        sourceLabel TEXT NOT NULL,
                        importedAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS remote_training_jobs (
                        id TEXT NOT NULL PRIMARY KEY,
                        preset TEXT NOT NULL,
                        pipelineType TEXT NOT NULL,
                        wakePhrase TEXT NOT NULL,
                        modelFileName TEXT NOT NULL,
                        modelVersion TEXT NOT NULL,
                        runtimeName TEXT NOT NULL,
                        runtimeSpecLabel TEXT NOT NULL,
                        autoDeleteRuntime INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        progressPercent INTEGER NOT NULL,
                        currentStep TEXT NOT NULL,
                        logTail TEXT NOT NULL,
                        errorMessage TEXT,
                        createdAtMs INTEGER NOT NULL,
                        updatedAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS auto_raw_recordings (
                        id TEXT NOT NULL PRIMARY KEY,
                        fileName TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        sampleCount INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        speechProgress INTEGER NOT NULL,
                        noiseProgress INTEGER NOT NULL,
                        errorMessage TEXT,
                        startedAtMs INTEGER NOT NULL,
                        endedAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS auto_clips (
                        id TEXT NOT NULL PRIMARY KEY,
                        rawId TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        bucket TEXT NOT NULL,
                        detectedStartSample INTEGER NOT NULL,
                        detectedEndSample INTEGER NOT NULL,
                        expandedStartSample INTEGER NOT NULL,
                        expandedEndSample INTEGER NOT NULL,
                        durationMs INTEGER NOT NULL,
                        confidence REAL NOT NULL,
                        wakeWordScore REAL,
                        yamnetTopLabel TEXT NOT NULL,
                        saveReason TEXT NOT NULL,
                        importedRecordingId TEXT,
                        createdAtMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS upload_records")
            }
        }

        fun getInstance(context: Context): VoiceTrainerDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoiceTrainerDatabase::class.java,
                    "voice_trainer.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
