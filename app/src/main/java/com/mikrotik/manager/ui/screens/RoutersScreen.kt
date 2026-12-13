package com.mikrotik.manager.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mikrotik.manager.data.remote.ConnectionState
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.Router
import com.mikrotik.manager.ui.common.*
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

class RoutersVm(c: AppContainer) : BaseVm(c) {
    val routers = c.routers.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<Router>())

    fun save(r: Router) = launchOp {
        val id = c.routers.save(r)
        val saved = r.copy(id = if (r.id == 0L) id else r.id)
        val selected = c.settings.settings.first().selectedRouterId
        if (selected == 0L || c.connection.currentRouter?.id == saved.id) connectAndReport(saved)
    }

    fun connect(r: Router) = launchOp { connectAndReport(r) }

    private suspend fun connectAndReport(r: Router) {
        c.connectRouter(r)
        val st = c.connection.state.value
        if (st is ConnectionState.Failed) c.bus.post(st.message)
    }

    fun delete(r: Router) = launchOp {
        if (c.connection.currentRouter?.id == r.id) c.connection.disconnect()
        c.routers.delete(r.id)
        if (c.settings.settings.first().selectedRouterId == r.id) c.settings.setSelectedRouter(0)
    }
}

@Composable
fun RoutersScreen() {
    val vm = appVm { RoutersVm(it) }
    val routers by vm.routers.collectAsStateWithLifecycle()
    val conn by LocalContainer.current.connection.state.collectAsStateWithLifecycle()
    var form by remember { mutableStateOf<Router?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Router?>(null) }

    Box(Modifier.fillMaxSize()) {
        if (routers.isEmpty()) {
            EmptyState(tr("No routers yet. Tap + to add one.", "لا توجد راوترات بعد. اضغط + للإضافة."), Modifier.align(Alignment.Center))
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(routers, key = { it.id }) { r ->
                    val active = (conn as? ConnectionState.Connected)?.router?.id == r.id
                    ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(r.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f))
                                if (r.useSsl) Icon(Icons.Filled.Lock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
                            }
                            Text("${r.host}:${r.port}  •  ${r.username}", style = MaterialTheme.typography.bodyMedium)
                            if (active) Text(tr("Connected", "متصل"), color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!active) FilledTonalButton(onClick = { vm.connect(r) }) { Text(tr("Connect", "اتصال")) }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { form = r; showForm = true }) { Icon(Icons.Filled.Edit, null) }
                                IconButton(onClick = { deleting = r }) { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { form = null; showForm = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Filled.Add, null) },
            text = { Text(tr("Add router", "إضافة راوتر")) }
        )
    }

    if (showForm) {
        RouterDialog(
            initial = form,
            onSave = { vm.save(it); showForm = false },
            onDismiss = { showForm = false }
        )
    }
    deleting?.let { r ->
        ConfirmDialog(
            title = tr("Delete router", "حذف الراوتر"),
            text = tr("Remove \"${r.name}\" from this app? (the router itself is untouched)", "حذف \"${r.name}\" من التطبيق؟ (الراوتر نفسه لن يتأثر)"),
            onConfirm = { vm.delete(r) },
            onDismiss = { deleting = null }
        )
    }
}

@Composable
private fun RouterDialog(initial: Router?, onSave: (Router) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: 8728).toString()) }
    var user by remember { mutableStateOf(initial?.username ?: "admin") }
    var pass by remember { mutableStateOf(initial?.password ?: "") }
    var ssl by remember { mutableStateOf(initial?.useSsl ?: false) }
    var trust by remember { mutableStateOf(initial?.trustSelfSigned ?: true) }
    val valid = name.isNotBlank() && host.isNotBlank() && port.toIntOrNull() in 1..65535 && user.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("Add router", "إضافة راوتر") else tr("Edit router", "تعديل الراوتر")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it }, tr("Name", "الاسم"))
                Field(host, { host = it }, tr("IP / Domain", "العنوان IP / الدومين"))
                Field(port, { port = it.filter(Char::isDigit) }, tr("API port", "منفذ API"), number = true)
                Field(user, { user = it }, tr("Username", "اسم المستخدم"))
                Field(pass, { pass = it }, tr("Password", "كلمة المرور"))
                SwitchRow(tr("SSL (API-SSL)", "اتصال مشفر SSL"), ssl, {
                    ssl = it
                    if (port == "8728" && it) port = "8729"
                    if (port == "8729" && !it) port = "8728"
                })
                if (ssl) SwitchRow(
                    tr("Accept self-signed certificate", "قبول الشهادة الذاتية"), trust, { trust = it },
                    tr("Routers use self-signed certificates by default", "الراوترات تستخدم شهادات ذاتية افتراضياً")
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onSave(
                        Router(
                            id = initial?.id ?: 0, name = name.trim(), host = host.trim(),
                            port = port.toInt(), username = user.trim(), password = pass,
                            useSsl = ssl, trustSelfSigned = trust
                        )
                    )
                }
            ) { Text(tr("Save", "حفظ")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "إلغاء")) } }
    )
}
