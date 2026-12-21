package com.voicetrainer.app

import com.voicetrainer.app.ui.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenRouteTest {
    @Test
    fun dashboardInitializationDoesNotThrowAndTopLevelRoutesMatch() {
        val dashboardRoute = Screen.Dashboard.route
        assertEquals("dashboard", dashboardRoute)
        assertEquals(5, Screen.topLevelRoutes.size)
        assertTrue(dashboardRoute in Screen.topLevelRoutes)
        assertTrue(Screen.RecordingStudio.route in Screen.topLevelRoutes)
        assertTrue(Screen.DatasetManager.route in Screen.topLevelRoutes)
        assertTrue(Screen.TrainingCenter.route in Screen.topLevelRoutes)
        assertTrue(Screen.ModelManager.route in Screen.topLevelRoutes)
    }

    @Test
    fun recordingDetailsRouteFormatsId() {
        assertEquals("details/rec_001", Screen.RecordingDetails.createRoute("rec_001"))
    }
}
