package com.voicetrainer.app.ui.navigation

/**
 * Navigation destinations for all 8 screens of Voice Trainer.
 */
sealed class Screen(
    val route: String,
    val title: String,
    val isTopLevel: Boolean = false
) {
    data object Dashboard : Screen("dashboard", "Dashboard", isTopLevel = true)
    data object RecordingStudio : Screen("studio", "Recording Studio", isTopLevel = true)
    data object DatasetManager : Screen("dataset", "Dataset Manager", isTopLevel = true)
    data object RecordingDetails : Screen("details/{recordingId}", "Recording Details") {
        const val ARG_RECORDING_ID = "recordingId"
        fun createRoute(recordingId: String): String = "details/$recordingId"
    }
    data object TrainingCenter : Screen("training", "Training Center", isTopLevel = true)
    data object ModelManager : Screen("models", "Model Manager", isTopLevel = true)
    data object ModelTester : Screen("tester", "Live & WAV Tester")
    data object AutoCollector : Screen("auto_collector", "Auto Collector")
    data object Settings : Screen("settings", "Settings")

    companion object {
        // Lazy initialization avoids sealed-class <clinit> cycle when Dashboard is loaded first.
        val topLevelRoutes: Set<String> by lazy {
            setOf(
                Dashboard.route,
                RecordingStudio.route,
                DatasetManager.route,
                TrainingCenter.route,
                ModelManager.route
            )
        }
    }
}
