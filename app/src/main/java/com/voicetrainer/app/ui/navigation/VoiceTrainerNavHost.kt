package com.voicetrainer.app.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.voicetrainer.app.ui.screens.dashboard.DashboardScreen
import com.voicetrainer.app.ui.screens.dataset.DatasetManagerScreen
import com.voicetrainer.app.ui.screens.details.RecordingDetailsScreen
import com.voicetrainer.app.ui.screens.drive.GoogleDriveScreen
import com.voicetrainer.app.ui.screens.models.ModelManagerScreen
import com.voicetrainer.app.ui.screens.settings.SettingsScreen
import com.voicetrainer.app.ui.screens.studio.RecordingStudioScreen
import com.voicetrainer.app.ui.screens.training.TrainingCenterScreen
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.CyanSoft
import com.voicetrainer.app.ui.theme.NavyDeep
import com.voicetrainer.app.ui.theme.NavySurface
import com.voicetrainer.app.ui.theme.TextPrimary
import com.voicetrainer.app.ui.theme.TextSecondary

private data class BottomNavItem(
    val screen: Screen,
    val label: String,
    val icon: ImageVector
)

private val bottomNavItems = listOf(
    BottomNavItem(Screen.Dashboard, "Home", Icons.Rounded.Dashboard),
    BottomNavItem(Screen.RecordingStudio, "Studio", Icons.Rounded.Mic),
    BottomNavItem(Screen.DatasetManager, "Dataset", Icons.Rounded.FolderCopy),
    BottomNavItem(Screen.TrainingCenter, "Train", Icons.Rounded.Hub),
    BottomNavItem(Screen.ModelManager, "Models", Icons.Rounded.Memory)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceTrainerRoot(
    navController: NavHostController = rememberNavController()
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: Screen.Dashboard.route
    val isTopLevel = currentRoute in Screen.topLevelRoutes

    val title = when {
        currentRoute == Screen.Dashboard.route -> Screen.Dashboard.title
        currentRoute == Screen.RecordingStudio.route -> Screen.RecordingStudio.title
        currentRoute == Screen.DatasetManager.route -> Screen.DatasetManager.title
        currentRoute.startsWith("details/") -> Screen.RecordingDetails.title
        currentRoute == Screen.GoogleDrive.route -> Screen.GoogleDrive.title
        currentRoute == Screen.TrainingCenter.route -> Screen.TrainingCenter.title
        currentRoute == Screen.ModelManager.route -> Screen.ModelManager.title
        currentRoute == Screen.Settings.route -> Screen.Settings.title
        else -> "Voice Trainer"
    }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        containerColor = NavyDeep,
        topBar = {
            TopAppBar(
                title = { Text(text = title) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = NavySurface,
                    titleContentColor = TextPrimary
                ),
                navigationIcon = {
                    if (!isTopLevel) {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = TextPrimary
                            )
                        }
                    }
                },
                actions = {
                    if (currentRoute != Screen.GoogleDrive.route) {
                        IconButton(onClick = { navController.navigate(Screen.GoogleDrive.route) }) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = "Google Drive",
                                tint = CyanPrimary
                            )
                        }
                    }
                    if (currentRoute != Screen.Settings.route) {
                        IconButton(onClick = { navController.navigate(Screen.Settings.route) }) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Settings",
                                tint = TextSecondary
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (isTopLevel) {
                NavigationBar(containerColor = NavySurface) {
                    bottomNavItems.forEach { item ->
                        val selected = currentRoute == item.screen.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateTopLevel(item.screen.route) },
                            icon = {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label
                                )
                            },
                            label = { Text(item.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = CyanPrimary,
                                selectedTextColor = CyanPrimary,
                                unselectedIconColor = TextSecondary,
                                unselectedTextColor = TextSecondary,
                                indicatorColor = CyanSoft
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Dashboard.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Screen.Dashboard.route) {
                DashboardScreen(
                    onQuickRecord = { navigateTopLevel(Screen.RecordingStudio.route) },
                    onOpenDataset = { navigateTopLevel(Screen.DatasetManager.route) },
                    onOpenDrive = { navController.navigate(Screen.GoogleDrive.route) },
                    onOpenTraining = { navigateTopLevel(Screen.TrainingCenter.route) },
                    onOpenModels = { navigateTopLevel(Screen.ModelManager.route) },
                    onOpenSettings = { navController.navigate(Screen.Settings.route) }
                )
            }
            composable(Screen.RecordingStudio.route) {
                RecordingStudioScreen()
            }
            composable(Screen.DatasetManager.route) {
                DatasetManagerScreen(
                    onOpenStudio = { navigateTopLevel(Screen.RecordingStudio.route) },
                    onOpenDetails = { recordingId ->
                        navController.navigate(Screen.RecordingDetails.createRoute(recordingId))
                    }
                )
            }
            composable(
                route = Screen.RecordingDetails.route,
                arguments = listOf(
                    navArgument(Screen.RecordingDetails.ARG_RECORDING_ID) {
                        type = NavType.StringType
                    }
                )
            ) { backStackEntry ->
                val recordingId = backStackEntry.arguments
                    ?.getString(Screen.RecordingDetails.ARG_RECORDING_ID)
                    .orEmpty()
                RecordingDetailsScreen(
                    recordingId = recordingId,
                    onDeleted = { navController.popBackStack() }
                )
            }
            composable(Screen.GoogleDrive.route) {
                GoogleDriveScreen()
            }
            composable(Screen.TrainingCenter.route) {
                TrainingCenterScreen()
            }
            composable(Screen.ModelManager.route) {
                ModelManagerScreen()
            }
            composable(Screen.Settings.route) {
                SettingsScreen()
            }
        }
    }
}
