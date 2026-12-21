package com.voicetrainer.app

import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.training.TrainingReportParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrainingReportParserTest {

    @Test
    fun parseWakeWordReportExtractsAllEvaluationMetrics() {
        val json = """
            {
              "schema_version": 1,
              "pipeline_type": "WAKE_WORD",
              "model_name": "hello_max.onnx",
              "model_version": "v1.2.0",
              "wake_phrase": "Hello Max",
              "trained_at_utc": "2026-12-21T02:00:00Z",
              "positive_samples_used": 40,
              "negative_samples_used": 80,
              "unseen_test_samples": 30,
              "false_acceptance_rate": 0.025,
              "false_rejection_rate": 0.05,
              "precision": 0.95,
              "recall": 0.95,
              "accuracy": 0.9667,
              "notes": "openWakeWord classifier"
            }
        """.trimIndent()

        val parsed = TrainingReportParser.parseReportJson(json).getOrThrow()
        assertEquals(TrainingRunEntity.PIPELINE_WAKE_WORD, parsed.pipelineType)
        assertEquals("hello_max.onnx", parsed.modelName)
        assertEquals("v1.2.0", parsed.modelVersion)
        assertEquals("Hello Max", parsed.wakePhrase)
        assertEquals(40, parsed.positiveSamplesUsed)
        assertEquals(80, parsed.negativeSamplesUsed)
        assertEquals(30, parsed.unseenTestSamples)
        assertEquals(0.025, parsed.falseAcceptanceRate, 0.0001)
        assertEquals(0.05, parsed.falseRejectionRate, 0.0001)
        assertEquals(0.95, parsed.precision, 0.0001)
        assertEquals(0.95, parsed.recall, 0.0001)
        assertEquals(0.9667, parsed.accuracy, 0.0001)
    }

    @Test
    fun parseVoiceVerificationReportAndRejectUnknownPipeline() {
        val valid = """
            {
              "pipeline_type": "VOICE_VERIFICATION",
              "model_name": "voice_verifier.onnx",
              "model_version": "v1.0.0",
              "unseen_test_samples": 20,
              "false_acceptance_rate": 0.05,
              "false_rejection_rate": 0.1,
              "precision": 0.9,
              "recall": 0.9,
              "accuracy": 0.925
            }
        """.trimIndent()

        val parsed = TrainingReportParser.parseReportJson(valid).getOrThrow()
        assertEquals(TrainingRunEntity.PIPELINE_VOICE_VERIFICATION, parsed.pipelineType)
        assertEquals("voice_verifier.onnx", parsed.modelName)

        val invalid = """{ "pipeline_type": "UNKNOWN", "model_name": "x.onnx" }"""
        assertTrue(TrainingReportParser.parseReportJson(invalid).isFailure)
    }
}
