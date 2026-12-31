package com.voicetrainer.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.voicetrainer.app.ui.screens.tester.ModelTesterScreen
import com.voicetrainer.app.ui.screens.training.TrainingCenterScreen
import com.voicetrainer.app.ui.theme.CyanPrimary
import com.voicetrainer.app.ui.theme.CyanSoft
import com.voicetrainer.app.ui.theme.NavyBorder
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
    val configuration = LocalConfiguration.current
    val isWideWindow = configuration.screenWidthDp >= 600
    val isCompactHeight = configuration.screenHeightDp < 520
    val isVeryCompactHeight = configuration.screenHeightDp < 380
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: Screen.Dashboard.route
    val isTopLevel = currentRoute in Screen.topLevelRoutes
    val useNavigationRail = isWideWindow && isTopLevel
    val showBottomBar = isTopLevel && !isWideWindow && !isImeVisible

    val title = when {
        currentRoute == Screen.Dashboard.route -> Screen.Dashboard.title
        currentRoute == Screen.RecordingStudio.route -> Screen.RecordingStudio.title
        currentRoute == Screen.DatasetManager.route -> Screen.DatasetManager.title
        currentRoute.startsWith("details/") -> Screen.RecordingDetails.title
        currentRoute == Screen.GoogleDrive.route -> Screen.GoogleDrive.title
        currentRoute == Screen.TrainingCenter.route -> Screen.TrainingCenter.title
        currentRoute == Screen.ModelManager.route -> Screen.ModelManager.title
        currentRoute == Screen.ModelTester.route -> Screen.ModelTester.title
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

    val topBarInsets = if (useNavigationRail) {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)
    } else {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    }
    val scaffoldContentInsets = if (useNavigationRail) {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)
    } else {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(NavyDeep)
    ) {
        if (useNavigationRail) {
            NavigationRail(
                containerColor = NavySurface,
                windowInsets = WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Vertical + WindowInsetsSides.Start
                ),
                modifier = Modifier.fillMaxHeight()
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 2.dp else 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    bottomNavItems.forEach { item ->
                        val selected = currentRoute == item.screen.route
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTopLevel(item.screen.route) },
                            icon = {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label
                                )
                            },
                            label = if (isVeryCompactHeight) {
                                null
                            } else {
                                {
                                    Text(
                                        text = item.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            alwaysShowLabel = !isCompactHeight,
                            colors = NavigationRailItemDefaults.colors(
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
            VerticalDivider(color = NavyBorder, thickness = 1.dp)
        }

        Scaffold(
            modifier = Modifier.weight(1f),
            containerColor = NavyDeep,
            contentWindowInsets = scaffoldContentInsets,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = title,
                            style = if (isCompactHeight) {
                                MaterialTheme.typography.titleMedium
                            } else {
                                MaterialTheme.typography.titleLarge
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    expandedHeight = if (isCompactHeight) 48.dp else 64.dp,
                    windowInsets = topBarInsets,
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
                if (showBottomBar) {
                    if (isCompactHeight) {
                        CompactBottomNavigationBar(
                            currentRoute = currentRoute,
                            showLabels = !isVeryCompactHeight,
                            onSelect = ::navigateTopLevel
                        )
                    } else {
                        NavigationBar(
                            containerColor = NavySurface,
                            windowInsets = WindowInsets.safeDrawing.only(
                                WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                            )
                        ) {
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
                                    label = {
                                        Text(
                                            text = item.label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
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
            }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = Screen.Dashboard.route,
                modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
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
                    ModelManagerScreen(
                        onOpenTester = { navController.navigate(Screen.ModelTester.route) }
                    )
                }
                composable(Screen.ModelTester.route) {
                    ModelTesterScreen()
                }
                composable(Screen.Settings.route) {
                    SettingsScreen()
                }
            }
        }
    }
}

@Composable
private fun CompactBottomNavigationBar(
    currentRoute: String,
    showLabels: Boolean,
    onSelect: (String) -> Unit
) {
    Surface(color = NavySurface) {
        Column {
            HorizontalDivider(color = NavyBorder, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                        )
                    )
                    .height(if (showLabels) 56.dp else 44.dp)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                bottomNavItems.forEach { item ->
                    val selected = currentRoute == item.screen.route
                    val tint = if (selected) CyanPrimary else TextSecondary
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(vertical = 4.dp, horizontal = 2.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) CyanSoft else NavySurface)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(item.screen.route) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = tint,
                                modifier = Modifier.size(20.dp)
                            )
                            if (showLabels) {
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
