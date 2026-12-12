package dev.csmobile.ui.main

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.csmobile.AppContainer
import dev.csmobile.data.AppConfig
import dev.csmobile.ui.alerts.AlertDetailScreen
import dev.csmobile.ui.alerts.AlertsScreen
import dev.csmobile.ui.dashboard.DashboardScreen
import dev.csmobile.ui.decisions.DecisionsScreen
import kotlinx.serialization.Serializable

@Serializable data object DashboardRoute
@Serializable data object AlertsRoute
@Serializable data object DecisionsRoute
@Serializable data class AlertDetailRoute(val id: String, val instanceId: String? = null)

private class TopLevel(
    val label: String,
    val icon: ImageVector,
    val route: Any,
    val matches: (NavDestination) -> Boolean,
)

private val topLevel = listOf(
    TopLevel("Dashboard", Icons.Filled.Home, DashboardRoute) { it.hasRoute<DashboardRoute>() },
    TopLevel("Alerts", Icons.Filled.Warning, AlertsRoute) { it.hasRoute<AlertsRoute>() || it.hasRoute<AlertDetailRoute>() },
    TopLevel("Decisions", Icons.Filled.Lock, DecisionsRoute) { it.hasRoute<DecisionsRoute>() },
)

@Composable
fun MainScaffold(
    container: AppContainer,
    config: AppConfig,
    username: String?,
    onLogout: () -> Unit,
) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination
    val canManage = config.permissions.canManageEnforcement

    Scaffold(
        bottomBar = {
            NavigationBar {
                topLevel.forEach { item ->
                    NavigationBarItem(
                        selected = current?.hierarchy?.any(item.matches) == true,
                        onClick = {
                            nav.navigate(item.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = DashboardRoute,
            modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
        ) {
            composable<DashboardRoute> {
                DashboardScreen(container.api, username, onLogout)
            }
            composable<AlertsRoute> {
                AlertsScreen(container.api) { alert ->
                    nav.navigate(AlertDetailRoute(alert.id, alert.instanceId))
                }
            }
            composable<AlertDetailRoute> { entry ->
                val route = entry.toRoute<AlertDetailRoute>()
                AlertDetailScreen(
                    api = container.api,
                    id = route.id,
                    instanceId = route.instanceId,
                    canManage = canManage,
                    onBack = { nav.popBackStack() },
                )
            }
            composable<DecisionsRoute> {
                DecisionsScreen(container.api, canManage)
            }
        }
    }
}
