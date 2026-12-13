package com.mikrotik.manager.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mikrotik.manager.core.Fmt
import com.mikrotik.manager.core.errorText
import com.mikrotik.manager.data.remote.ConnectionState
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.LogEntry
import com.mikrotik.manager.domain.model.SystemResource
import com.mikrotik.manager.ui.common.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope

data class DashboardState(
    val resource: SystemResource? = null,
    val active: Int = 0,
    val users: Int = 0,
    val interfaces: List<String> = emptyList(),
    val iface: String = "",
    val rx: List<Long> = emptyList(),
    val tx: List<Long> = emptyList(),
    val error: String? = null
)

class DashboardVm(c: AppContainer) : BaseVm(c) {
    val state = MutableStateFlow(DashboardState())

    init {
        // new router -> start with a clean slate
        viewModelScope.launch {
            c.connection.state
                .map { (it as? ConnectionState.Connected)?.router?.id }
                .distinctUntilChanged()
                .collect { state.value = DashboardState() }
        }
    }

    /** Polls every 2 s while the screen is visible. */
    suspend fun pollLoop() {
        while (true) {
            if (c.connection.state.value is ConnectionState.Connected) refresh()
            delay(2_000)
        }
    }

    private suspend fun refresh() {
        try {
            val res = c.mikrotik.resource()
            val (active, users) = c.mikrotik.counts()
            var ifs = state.value.interfaces
            var sel = state.value.iface
            if (ifs.isEmpty()) {
                val all = c.mikrotik.interfaces()
                ifs = all.filter { it.running }.map { it.name }.ifEmpty { all.map { it.name } }
                sel = ifs.firstOrNull { it.startsWith("ether") || it.startsWith("sfp") } ?: ifs.firstOrNull() ?: ""
            }
            val t = if (sel.isNotEmpty()) c.mikrotik.traffic(sel) else null
            state.update {
                it.copy(
                    resource = res, active = active, users = users, interfaces = ifs, iface = sel,
                    rx = if (t != null) (it.rx + t.rxBps).takeLast(40) else it.rx,
                    tx = if (t != null) (it.tx + t.txBps).takeLast(40) else it.tx,
                    error = null
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.update { it.copy(error = errorText(e)) }
        }
    }

    fun selectInterface(name: String) {
        state.update { it.copy(iface = name, rx = emptyList(), tx = emptyList()) }
    }

    fun reboot() = launchOp {
        c.mikrotik.reboot()
        c.connection.disconnect()
        c.bus.post("Rebooting router…")
    }

    fun reconnect() = launchOp {
        c.connection.currentRouter?.let { c.connectRouter(it) } ?: c.connectSelected()
    }
}

@Composable
fun DashboardScreen(onNavigate: (String) -> Unit) {
    val vm = appVm { DashboardVm(it) }
    val s by vm.state.collectAsStateWithLifecycle()
    val conn by LocalContainer.current.connection.state.collectAsStateWithLifecycle()
    var confirmReboot by remember { mutableStateOf(false) }

    OnStarted { vm.pollLoop() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (val st = conn) {
            is ConnectionState.Connected -> {
                val r = s.resource
                item {
                    SectionCard(title = r?.identity?.ifBlank { st.router.name } ?: st.router.name) {
                        Text("RouterOS ${r?.version ?: "…"}  •  ${r?.board ?: ""}", style = MaterialTheme.typography.bodyMedium)
                        Text(tr("Uptime", "مدة التشغيل") + ": ${r?.uptime ?: "…"}")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { confirmReboot = true }) {
                                Icon(Icons.Filled.PowerSettingsNew, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr("Reboot", "إعادة تشغيل"))
                            }
                            OutlinedButton(onClick = { onNavigate("logs") }) {
                                Icon(Icons.Filled.History, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr("Logs", "السجل"))
                            }
                        }
                        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatTile(tr("Active users", "المتصلون الآن"), s.active.toString(), Icons.Filled.People, Modifier.weight(1f))
                        StatTile(tr("Total cards", "إجمالي الكروت"), s.users.toString(), Icons.Filled.ConfirmationNumber, Modifier.weight(1f))
                    }
                }
                item {
                    SectionCard(title = tr("System resources", "موارد النظام")) {
                        Gauge("CPU", r?.cpuLoad ?: 0, "")
                        Gauge("RAM", r?.memoryUsedPct ?: 0,
                            r?.let { "${Fmt.bytes(it.totalMemory - it.freeMemory)} / ${Fmt.bytes(it.totalMemory)}" } ?: "")
                        Gauge(tr("Storage", "التخزين"), r?.hddUsedPct ?: 0,
                            r?.let { "${Fmt.bytes(it.totalHdd - it.freeHdd)} / ${Fmt.bytes(it.totalHdd)}" } ?: "")
                    }
                }
                item {
                    SectionCard(title = tr("Live traffic", "السحب الحالي")) {
                        if (s.interfaces.isNotEmpty()) {
                            Dropdown(tr("Interface", "الإنترفيس"), s.iface, s.interfaces, vm::selectInterface)
                        }
                        Row {
                            Text("↓ ${Fmt.bps(s.rx.lastOrNull() ?: 0)}", color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("↑ ${Fmt.bps(s.tx.lastOrNull() ?: 0)}", color = MaterialTheme.colorScheme.tertiary,
                                fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            tr("Download = router receives (rx) • Upload = router sends (tx) on this interface",
                                "التحميل = استقبال الراوتر • الرفع = إرسال الراوتر على هذا الإنترفيس"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
                        )
                        TrafficChart(s.rx, s.tx, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
            ConnectionState.Connecting -> item {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        Text(tr("Connecting…", "جارٍ الاتصال…"))
                    }
                }
            }
            is ConnectionState.Failed -> item {
                SectionCard(title = tr("Connection failed", "فشل الاتصال")) {
                    Text(st.message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = vm::reconnect) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(tr("Retry", "إعادة المحاولة"))
                    }
                    OutlinedButton(onClick = { onNavigate("routers") }) { Text(tr("Manage routers", "إدارة الراوترات")) }
                }
            }
            ConnectionState.Disconnected -> item { NoRouterCard { onNavigate("routers") } }
        }
    }

    if (confirmReboot) {
        ConfirmDialog(
            tr("Reboot router", "إعادة تشغيل الراوتر"),
            tr("All users will be disconnected. Continue?", "سيتم فصل جميع المستخدمين. هل تريد المتابعة؟"),
            onConfirm = { vm.reboot() }, onDismiss = { confirmReboot = false }
        )
    }
}

@Composable
private fun Gauge(label: String, pct: Int, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(label, modifier = Modifier.weight(1f))
            Text("$pct%", fontWeight = FontWeight.SemiBold)
        }
        LinearProgressIndicator(
            progress = { pct.coerceIn(0, 100) / 100f },
            modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))
        )
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
    }
}

// ====================================================================== logs

class LogsVm(c: AppContainer) : BaseVm(c) {
    val logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val filter = MutableStateFlow(0)        // 0 all, 1 errors, 2 logins
    val error = MutableStateFlow<String?>(null)

    suspend fun loop() {
        while (true) {
            if (c.connection.state.value is ConnectionState.Connected) {
                try {
                    logs.value = c.mikrotik.logs(300)
                    error.value = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error.value = errorText(e)
                }
            }
            delay(4_000)
        }
    }
}

@Composable
fun LogsScreen() {
    val vm = appVm { LogsVm(it) }
    val logs by vm.logs.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    OnStarted { vm.loop() }

    val shown = remember(logs, filter) {
        when (filter) {
            1 -> logs.filter { it.topics.contains("error", true) || it.topics.contains("critical", true) }
            2 -> logs.filter { it.message.contains("login", true) || it.message.contains("logged", true) || it.topics.contains("account", true) }
            else -> logs
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(filter == 0, { vm.filter.value = 0 }, label = { Text(tr("All", "الكل")) })
            FilterChip(filter == 1, { vm.filter.value = 1 }, label = { Text(tr("Errors", "الأخطاء")) })
            FilterChip(filter == 2, { vm.filter.value = 2 }, label = { Text(tr("Logins", "محاولات الدخول")) })
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
        if (shown.isEmpty()) EmptyState(tr("No log entries", "لا توجد سجلات"))
        LazyColumn(
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(shown) { e ->
                val isErr = e.topics.contains("error", true) || e.topics.contains("critical", true)
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    )
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text("${e.time}  •  ${e.topics}", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                        Text(e.message, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
