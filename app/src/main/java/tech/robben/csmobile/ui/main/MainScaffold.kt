package tech.robben.csmobile.ui.main

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import tech.robben.csmobile.data.LapiProfile
import tech.robben.csmobile.ui.login.LoginScreen
import tech.robben.csmobile.ui.profiles.ProfilesScreen
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import tech.robben.csmobile.R
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import tech.robben.csmobile.AppContainer
import tech.robben.csmobile.ui.DeepLink
import tech.robben.csmobile.ui.settings.SettingsScreen
import tech.robben.csmobile.ui.manage.AllowlistsScreen
import tech.robben.csmobile.ui.manage.ComponentsScreen
import tech.robben.csmobile.ui.manage.ManageScreen
import tech.robben.csmobile.ui.alerts.AlertDetailScreen
import tech.robben.csmobile.ui.alerts.AlertFilter
import tech.robben.csmobile.ui.alerts.AlertsScreen
import tech.robben.csmobile.ui.dashboard.DashboardScreen
import tech.robben.csmobile.ui.decisions.DecisionsScreen
import tech.robben.csmobile.ui.ip.IpProfileScreen
import kotlinx.serialization.Serializable

@Serializable data object DashboardRoute
@Serializable data object AlertsRoute
@Serializable data object DecisionsRoute
@Serializable data class AlertDetailRoute(val id: Long)
@Serializable data object SettingsRoute
@Serializable data object ManageRoute
@Serializable data object ProfilesRoute
@Serializable data object AddProfileRoute
@Serializable data object AllowlistsRoute
@Serializable data object ComponentsRoute
@Serializable data class IpProfileRoute(val value: String)
/** Alerts with one exact scenario, country or AS, opened from the dashboard. */
@Serializable data class FilteredAlertsRoute(val kind: String, val value: String)

private class TopLevel(
    @StringRes val label: Int,
    val icon: ImageVector,
    val route: Any,
    val matches: (NavDestination) -> Boolean,
)

private val topLevel = listOf(
    TopLevel(R.string.nav_dashboard, Icons.Filled.Home, DashboardRoute) { it.hasRoute<DashboardRoute>() },
    TopLevel(R.string.nav_alerts, Icons.Filled.Warning, AlertsRoute) { it.hasRoute<AlertsRoute>() || it.hasRoute<AlertDetailRoute>() },
    // IpProfileRoute belongs to whichever tab opened it, so no tab claims it.
    TopLevel(R.string.nav_decisions, Icons.Filled.Lock, DecisionsRoute) { it.hasRoute<DecisionsRoute>() },
    TopLevel(R.string.nav_manage, Icons.Filled.Build, ManageRoute) {
        it.hasRoute<ManageRoute>() || it.hasRoute<AllowlistsRoute>() || it.hasRoute<ComponentsRoute>()
    },
)

@Composable
fun MainScaffold(
    container: AppContainer,
    profile: LapiProfile,
    deepLink: DeepLink?,
    onDeepLinkHandled: () -> Unit,
) {
    val backend = remember(profile.id) { container.profiles.backendFor(profile) }
    val profiles by container.profiles.profiles.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination

    LaunchedEffect(deepLink) {
        when (deepLink) {
            is DeepLink.Alert -> nav.navigate(AlertDetailRoute(deepLink.id)) { launchSingleTop = true }
            is DeepLink.Decisions -> nav.navigate(DecisionsRoute) {
                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
            }
            is DeepLink.Profile -> Unit
            null -> return@LaunchedEffect
        }
        onDeepLinkHandled()
    }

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
                        label = { Text(stringResource(item.label)) },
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
                DashboardScreen(
                    backend = backend,
                    profile = profile,
                    profiles = profiles,
                    onSwitchProfile = { id -> scope.launch { container.profiles.setActive(id) } },
                    onManageProfiles = { nav.navigate(ProfilesRoute) { launchSingleTop = true } },
                    onOpenSettings = { nav.navigate(SettingsRoute) { launchSingleTop = true } },
                    onOpenIp = { nav.navigate(IpProfileRoute(it)) },
                    onOpenFiltered = { nav.navigate(FilteredAlertsRoute(it.kind.name, it.value)) },
                )
            }
            composable<AlertsRoute> {
                AlertsScreen(backend) { alert -> nav.navigate(AlertDetailRoute(alert.id)) }
            }
            composable<FilteredAlertsRoute> { entry ->
                val route = entry.toRoute<FilteredAlertsRoute>()
                AlertsScreen(
                    backend = backend,
                    filter = AlertFilter(AlertFilter.Kind.valueOf(route.kind), route.value),
                    onBack = { nav.popBackStack() },
                ) { alert -> nav.navigate(AlertDetailRoute(alert.id)) }
            }
            composable<AlertDetailRoute> { entry ->
                AlertDetailScreen(
                    backend = backend,
                    id = entry.toRoute<AlertDetailRoute>().id,
                    onBack = { nav.popBackStack() },
                    onOpenIp = { nav.navigate(IpProfileRoute(it)) },
                )
            }
            composable<IpProfileRoute> { entry ->
                IpProfileScreen(
                    container = container,
                    backend = backend,
                    value = entry.toRoute<IpProfileRoute>().value,
                    onBack = { nav.popBackStack() },
                    onOpenAlert = { nav.navigate(AlertDetailRoute(it)) },
                )
            }
            composable<DecisionsRoute> {
                DecisionsScreen(backend, onOpenIp = { nav.navigate(IpProfileRoute(it)) })
            }
            composable<ManageRoute> {
                ManageScreen(
                    onOpenAllowlists = { nav.navigate(AllowlistsRoute) },
                    onOpenComponents = { nav.navigate(ComponentsRoute) },
                    onLookupIp = { nav.navigate(IpProfileRoute(it)) },
                )
            }
            composable<AllowlistsRoute> {
                AllowlistsScreen(backend = backend, onBack = { nav.popBackStack() })
            }
            composable<ComponentsRoute> {
                ComponentsScreen(container = container, onBack = { nav.popBackStack() })
            }
            composable<SettingsRoute> {
                SettingsScreen(container = container, onBack = { nav.popBackStack() })
            }
            composable<ProfilesRoute> {
                ProfilesScreen(
                    container = container,
                    onAdd = { nav.navigate(AddProfileRoute) },
                    onBack = { nav.popBackStack() },
                )
            }
            composable<AddProfileRoute> {
                // A successful add makes the new profile active; the app then reloads for it.
                LoginScreen(
                    profiles = container.profiles,
                    firstProfile = false,
                    onConnected = {},
                    onCancel = { nav.popBackStack() },
                )
            }
        }
    }
}
