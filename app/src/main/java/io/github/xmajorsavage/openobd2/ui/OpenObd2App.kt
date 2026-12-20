package io.github.xmajorsavage.openobd2.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.xmajorsavage.openobd2.ObdViewModel

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    CONNECT("connect", "Connect", Icons.Filled.Bluetooth),
    FAULTS("codes", "Faults", Icons.Filled.Warning),
    LIVE("live", "Live Data", Icons.Filled.Speed),
    TERMINAL("terminal", "Terminal", Icons.Filled.Terminal),
    PROFILES("profiles", "Profiles", Icons.Filled.DirectionsCar),
}

@Composable
fun OpenObd2App(vm: ObdViewModel = viewModel()) {
    val nav = rememberNavController()
    val state by vm.state.collectAsStateWithLifecycle()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1, softWrap = false) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Tab.CONNECT.route,
            modifier = Modifier.padding(padding),
        ) {
            composable(Tab.CONNECT.route) { ConnectScreen(vm, state) }
            composable(Tab.FAULTS.route) { FaultCodesScreen(vm, state) }
            composable(Tab.LIVE.route) { LiveDataScreen(vm, state) }
            composable(Tab.TERMINAL.route) { TerminalScreen(vm, state) }
            composable(Tab.PROFILES.route) { ProfilesScreen(vm, state) }
        }
    }
}
