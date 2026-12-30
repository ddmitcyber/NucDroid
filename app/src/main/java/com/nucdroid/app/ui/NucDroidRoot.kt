package com.nucdroid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nucdroid.app.NucDroidApp
import com.nucdroid.app.ui.screens.HistoryScreen
import com.nucdroid.app.ui.screens.HomeScreen
import com.nucdroid.app.ui.screens.ResultsScreen
import com.nucdroid.app.ui.screens.SettingsScreen
import com.nucdroid.app.ui.screens.TemplatesScreen
import com.nucdroid.app.ui.theme.BackgroundBlack
import com.nucdroid.app.ui.theme.BackgroundGreen
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.SurfaceDark
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.viewmodel.NucDroidViewModelFactory

private data class BottomItem(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val BOTTOM_ITEMS = listOf(
    BottomItem("home", "Home", Icons.Default.Home),
    BottomItem("results", "Results", Icons.Default.List),
    BottomItem("history", "History", Icons.Default.DateRange),
    BottomItem("templates", "Templates", Icons.Default.Folder),
    BottomItem("settings", "Settings", Icons.Default.Settings)
)

@Composable
fun NucDroidRoot() {
    val context = LocalContext.current
    val app = context.applicationContext as NucDroidApp
    val container = app.container
    val factory = remember(container) { NucDroidViewModelFactory(container) }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: "home"

    Scaffold(
        containerColor = BackgroundBlack,
        bottomBar = {
            Column {
                HorizontalDivider(color = BorderGreen.copy(alpha = 0.7f))
                NavigationBar(
                    containerColor = SurfaceDark,
                    tonalElevation = 0.dp
                ) {
                    BOTTOM_ITEMS.forEach { item ->
                        NavigationBarItem(
                            selected = currentRoute == item.route,
                            onClick = {
                                if (currentRoute != item.route) {
                                    navController.navigate(item.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label
                                )
                            },
                            label = {
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color(0xFF001A00),
                                selectedTextColor = NeonGreen,
                                indicatorColor = NeonGreen,
                                unselectedIconColor = TextMuted,
                                unselectedTextColor = TextMuted
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(BackgroundBlack, BackgroundGreen, BackgroundBlack)
                    )
                )
                .padding(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = "home",
                modifier = Modifier.fillMaxSize()
            ) {
                composable("home") {
                    HomeScreen(
                        factory = factory,
                        onOpenResults = {
                            navController.navigate("results") {
                                launchSingleTop = true
                            }
                        }
                    )
                }
                composable("results") {
                    ResultsScreen(
                        factory = factory,
                        onOpenSettings = {
                            navController.navigate("settings") {
                                launchSingleTop = true
                            }
                        }
                    )
                }
                composable("history") {
                    HistoryScreen(
                        factory = factory,
                        onRescanReady = {
                            navController.navigate("home") {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    inclusive = false
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onOpenResults = {
                            navController.navigate("results") {
                                launchSingleTop = true
                            }
                        }
                    )
                }
                composable("templates") {
                    TemplatesScreen(factory = factory)
                }
                composable("settings") {
                    SettingsScreen(factory = factory)
                }
            }
        }
    }
}
