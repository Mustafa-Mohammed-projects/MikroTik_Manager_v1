package com.mikrotik.manager.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mikrotik.manager.data.remote.ConnectionState
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.Router
import com.mikrotik.manager.ui.common.*
import kotlinx.coroutines.launch

private data class BottomItem(val route: String, val icon: ImageVector, val en: String, val ar: String)

private val bottomItems = listOf(
    BottomItem("dashboard", Icons.Filled.Dashboard, "Dashboard", "الرئيسية"),
    BottomItem("users", Icons.Filled.People, "Users", "المتصلون"),
    BottomItem("profiles", Icons.Filled.Wifi, "Profiles", "الباقات"),
    BottomItem("vouchers", Icons.Filled.ConfirmationNumber, "Cards", "الكروت"),
    BottomItem("tools", Icons.Filled.Tune, "Tools", "الأدوات")
)

private val titles = mapOf(
    "routers" to ("Routers" to "الراوترات"),
    "logs" to ("System logs" to "سجل الأحداث"),
    "print" to ("Print cards" to "طباعة الكروت"),
    "templates" to ("Card templates" to "قوالب الكروت"),
    "bindings" to ("IP Bindings" to "ربط IP/MAC"),
    "walled" to ("Walled Garden" to "المواقع المجانية"),
    "ping" to ("Ping & Traceroute" to "فحص الاتصال"),
    "backup" to ("Backup & Export" to "نسخ احتياطي"),
    "security" to ("Quick security" to "تأمين سريع"),
    "reports" to ("Sales reports" to "تقارير المبيعات"),
    "settings" to ("Settings" to "الإعدادات")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(container: AppContainer) {
    val nav = rememberNavController()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { container.bus.flow.collect { snack.showSnackbar(it) } }
    LaunchedEffect(Unit) { container.connectSelected() }

    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: "dashboard"
    val isMain = bottomItems.any { it.route == route }

    fun go(r: String) = nav.navigate(r) { launchSingleTop = true }

    Scaffold(
        topBar = {
            if (isMain) {
                TopAppBar(
                    title = { RouterSwitcher(container) { go("routers") } },
                    actions = {
                        IconButton(onClick = { go("settings") }) { Icon(Icons.Filled.Settings, null) }
                    }
                )
            } else {
                val base = route.substringBefore("/")
                val t = titles[base]
                TopAppBar(
                    title = { Text(t?.let { tr(it.first, it.second) } ?: "") },
                    navigationIcon = {
                        IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
                    }
                )
            }
        },
        bottomBar = {
            if (isMain) {
                NavigationBar {
                    bottomItems.forEach { item ->
                        NavigationBarItem(
                            selected = route == item.route,
                            onClick = {
                                nav.navigate(item.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(item.icon, null) },
                            label = { Text(tr(item.en, item.ar), maxLines = 1) }
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) }
    ) { inner ->
        NavHost(nav, startDestination = "dashboard", modifier = Modifier.padding(inner)) {
            composable("dashboard") { DashboardScreen(::go) }
            composable("users") { UsersScreen(::go) }
            composable("profiles") { ProfilesScreen(::go) }
            composable("vouchers") { VouchersScreen(::go) }
            composable("tools") { ToolsScreen(::go) }
            composable("routers") { RoutersScreen() }
            composable("logs") { LogsScreen() }
            composable("templates") { TemplatesScreen() }
            composable("settings") { SettingsScreen() }
            composable("bindings") { BindingsScreen(::go) }
            composable("walled") { WalledGardenScreen(::go) }
            composable("ping") { PingScreen(::go) }
            composable("backup") { BackupScreen(::go) }
            composable("security") { SecurityScreen(::go) }
            composable("reports") { ReportsScreen(::go) }
            composable("print/{batchId}", arguments = listOf(navArgument("batchId") { type = NavType.LongType })) {
                PrintScreen(it.arguments?.getLong("batchId") ?: 0L)
            }
        }
    }
}

/** Top-bar title: current router + status dot; tap to switch router with one tap. */
@Composable
private fun RouterSwitcher(container: AppContainer, onManage: () -> Unit) {
    val routers by container.routers.observeAll().collectAsStateWithLifecycle(initialValue = emptyList<Router>())
    val conn by container.connection.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }

    val dot = when (conn) {
        is ConnectionState.Connected -> Color(0xFF2E7D32)
        ConnectionState.Connecting -> Color(0xFFF9A825)
        is ConnectionState.Failed -> Color(0xFFC62828)
        ConnectionState.Disconnected -> Color.Gray
    }
    val name = (conn as? ConnectionState.Connected)?.router?.name
        ?: container.connection.currentRouter?.name
        ?: tr("No router", "لا يوجد راوتر")

    Box {
        Row(Modifier.clickable { open = true }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(dot, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(name, maxLines = 1)
            Icon(Icons.Filled.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            routers.forEach { r ->
                DropdownMenuItem(
                    text = { Text("${r.name}  (${r.host})") },
                    onClick = { open = false; scope.launch { container.connectRouter(r) } }
                )
            }
            DropdownMenuItem(text = { Text(tr("Manage routers…", "إدارة الراوترات…")) }, onClick = { open = false; onManage() })
        }
    }
}
