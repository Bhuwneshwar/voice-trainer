package com.voicetrainer.app.colab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrainingScriptFactoryTest {

    @Test
    fun slugifiesWakePhraseAndParsesProgressMarkers() {
        assertEquals("hello_max", TrainingScriptFactory.slugifyPhrase("Hello Max"))
        assertEquals("hey_jarvis", TrainingScriptFactory.slugifyPhrase("  Hey, Jarvis! "))
        assertEquals("hello_max.onnx", TrainingPreset.WAKE_WORD_FAST.defaultModelFileName("Hello Max"))
        assertEquals("voice_verifier.onnx", TrainingPreset.VOICE_VERIFICATION.defaultModelFileName("Hello Max"))

        val marker = TrainingScriptFactory.parseProgressMarker("[VT_PROGRESS] 65% Training epoch 15/25...")!!
        assertEquals(65, marker.percent)
        assertEquals("Training epoch 15/25...", marker.message)
        assertNull(TrainingScriptFactory.parseProgressMarker("normal log line"))
    }

    @Test
    fun buildsAllThreeScriptsWithEscapedPhrase() {
        val phrase = """Hello "Max" \ AI"""
        val fast = TrainingScriptFactory.buildScript(
            preset = TrainingPreset.WAKE_WORD_FAST,
            wakePhrase = phrase,
            modelVersion = "v1.1.0",
            modelFileName = "hello_max.onnx"
        )
        val expectedPhraseAssign = "WAKE_PHRASE = \"Hello \\\"Max\\\" \\\\ AI\""
        assertTrue(fast.contains(expectedPhraseAssign))
        assertTrue(fast.contains("openwakeword"))
        assertTrue(fast.contains("training_report.json"))

        val full = TrainingScriptFactory.buildScript(
            preset = TrainingPreset.WAKE_WORD_FULL_OWW,
            wakePhrase = "Hello Max",
            modelVersion = "v1.2.0",
            modelFileName = "hello_max.onnx"
        )
        assertTrue(full.contains("piper-sample-generator"))
        assertTrue(full.contains("MIT_environmental_impulse_responses"))
        assertTrue(full.contains("validation_set_features.npy"))

        val verifier = TrainingScriptFactory.buildScript(
            preset = TrainingPreset.VOICE_VERIFICATION,
            wakePhrase = "",
            modelVersion = "v1.0.0",
            modelFileName = "voice_verifier.onnx"
        )
        assertTrue(verifier.contains("SpeakerVerifierCNN"))
        assertTrue(verifier.contains("voice_verifier_config.json"))
    }
}
