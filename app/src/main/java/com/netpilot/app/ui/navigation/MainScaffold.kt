package com.netpilot.app.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.netpilot.app.R
import com.netpilot.app.ui.dashboard.DashboardScreen
import com.netpilot.app.ui.firewall.FirewallScreen
import com.netpilot.app.ui.monitor.MonitorScreen
import com.netpilot.app.ui.packages.PackagesScreen
import com.netpilot.app.ui.settings.SettingsScreen
import com.netpilot.app.ui.speed.SpeedScreen

private data class TopLevelDestination(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
)

private val topLevelDestinations = listOf(
    TopLevelDestination(Routes.DASHBOARD, R.string.nav_dashboard, Icons.Filled.Home),
    TopLevelDestination(Routes.MONITOR, R.string.nav_monitor, Icons.AutoMirrored.Filled.List),
    TopLevelDestination(Routes.SPEED, R.string.nav_speed, Icons.Filled.PlayArrow),
    TopLevelDestination(Routes.FIREWALL, R.string.nav_firewall, Icons.Filled.Lock),
    TopLevelDestination(Routes.PACKAGES, R.string.nav_packages, Icons.Filled.ShoppingCart),
)

@Composable
fun MainScaffold() {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val navigateTopLevel: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar {
                    topLevelDestinations.forEach { destination ->
                        val label = stringResource(destination.labelRes)
                        NavigationBarItem(
                            selected = currentRoute == destination.route,
                            onClick = { navigateTopLevel(destination.route) },
                            icon = { Icon(imageVector = destination.icon, contentDescription = label) },
                            label = { Text(text = label) },
                        )
                    }
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = Routes.DASHBOARD,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(Routes.DASHBOARD) {
                    DashboardScreen(
                        onOpenSettings = {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        },
                        onOpenMonitor = { navigateTopLevel(Routes.MONITOR) },
                        onOpenSpeed = { navigateTopLevel(Routes.SPEED) },
                        onOpenPackages = { navigateTopLevel(Routes.PACKAGES) },
                    )
                }
                composable(Routes.MONITOR) { MonitorScreen() }
                composable(Routes.SPEED) { SpeedScreen() }
                composable(Routes.FIREWALL) { FirewallScreen() }
                composable(Routes.PACKAGES) { PackagesScreen() }
                composable(Routes.SETTINGS) {
                    SettingsScreen(onBack = { navController.popBackStack() })
                }
            }
        }
    }
}
