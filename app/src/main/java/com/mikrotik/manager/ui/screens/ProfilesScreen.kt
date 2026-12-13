package com.mikrotik.manager.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mikrotik.manager.core.Fmt
import com.mikrotik.manager.data.remote.ConnectionState
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.HotspotProfile
import com.mikrotik.manager.ui.common.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class ProfilesState(val profiles: List<HotspotProfile> = emptyList(), val loading: Boolean = false)

class ProfilesVm(c: AppContainer) : BaseVm(c) {
    val state = MutableStateFlow(ProfilesState())

    private fun routerId(): Long = c.connection.currentRouter?.id ?: 0L

    fun load() = launchOp { loadNow() }

    private suspend fun loadNow() {
        state.update { it.copy(loading = true) }
        try {
            val prices = c.vouchers.prices(routerId())
            val list = c.mikrotik.profiles().map { it.copy(price = prices[it.name] ?: 0.0) }
            state.update { it.copy(profiles = list) }
        } finally {
            state.update { it.copy(loading = false) }
        }
    }

    fun save(p: HotspotProfile) = launchOp("✓") {
        c.mikrotik.saveProfile(p)
        c.vouchers.setPrice(routerId(), p.name, p.price)
        loadNow()
    }

    fun delete(p: HotspotProfile) = launchOp("✓") {
        c.mikrotik.deleteProfile(p.id)
        c.vouchers.deletePrice(routerId(), p.name)
        loadNow()
    }
}

@Composable
fun ProfilesScreen(onNavigate: (String) -> Unit) {
    val vm = appVm { ProfilesVm(it) }
    val s by vm.state.collectAsStateWithLifecycle()
    val conn by LocalContainer.current.connection.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<HotspotProfile?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<HotspotProfile?>(null) }

    LaunchedEffect(conn) { if (conn is ConnectionState.Connected) vm.load() }

    if (conn !is ConnectionState.Connected) {
        Column(Modifier.padding(16.dp)) { NoRouterCard { onNavigate("routers") } }
        return
    }

    Box(Modifier.fillMaxSize()) {
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (s.profiles.isEmpty() && !s.loading) {
            EmptyState(tr("No profiles", "لا توجد باقات"), Modifier.align(Alignment.Center))
        }
        LazyColumn(
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(s.profiles, key = { it.id }) { p ->
                ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (p.price > 0) AssistChip(onClick = {}, label = { Text(Fmt.money(p.price)) })
                        }
                        Text(
                            "⚡ ${p.rateLimit.ifBlank { "∞" }}   ⏱ ${p.sessionTimeout.ifBlank { "∞" }}   " +
                                "💤 ${p.idleTimeout.ifBlank { "-" }}   👥 ${p.sharedUsers}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Row {
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { editing = p; showForm = true }) { Icon(Icons.Filled.Edit, null) }
                            if (p.name != "default") {
                                IconButton(onClick = { deleting = p }) { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { editing = null; showForm = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Filled.Add, null) },
            text = { Text(tr("New profile", "باقة جديدة")) }
        )
    }

    if (showForm) {
        ProfileDialog(editing, onSave = { vm.save(it); showForm = false }, onDismiss = { showForm = false })
    }
    deleting?.let { p ->
        ConfirmDialog(tr("Delete profile", "حذف الباقة"), tr("Delete \"${p.name}\"?", "حذف \"${p.name}\"؟"),
            { vm.delete(p) }, { deleting = null })
    }
}

@Composable
private fun ProfileDialog(initial: HotspotProfile?, onSave: (HotspotProfile) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var rate by remember { mutableStateOf(initial?.rateLimit ?: "") }
    var session by remember { mutableStateOf(initial?.sessionTimeout ?: "") }
    var idle by remember { mutableStateOf(initial?.idleTimeout ?: "") }
    var shared by remember { mutableStateOf((initial?.sharedUsers ?: 1).toString()) }
    var keepalive by remember { mutableStateOf(initial?.keepalive ?: "") }
    var price by remember { mutableStateOf(initial?.price?.takeIf { it > 0 }?.let { Fmt.money(it) } ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("New profile", "باقة جديدة") else tr("Edit profile", "تعديل الباقة")) },
        text = {
            Column(Modifier.then(Modifier), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it.trim() }, tr("Profile name", "اسم الباقة"), enabled = initial == null)
                Field(rate, { rate = it.trim() }, tr("Rate limit (rx/tx)", "السرعة (رفع/تحميل)"), placeholder = "512k/2M")
                Field(session, { session = it.trim() }, tr("Session timeout", "مدة الصلاحية"), placeholder = "1d / 12h / 30m")
                Field(idle, { idle = it.trim() }, tr("Idle timeout", "وقت الخمول"), placeholder = "5m")
                Field(shared, { shared = it.filter(Char::isDigit) }, tr("Shared users", "عدد الأجهزة لكل كرت"), number = true)
                Field(keepalive, { keepalive = it.trim() }, tr("Keepalive timeout", "مهلة التحديث"), placeholder = "2m")
                Field(price, { price = it.filter { ch -> ch.isDigit() || ch == '.' } }, tr("Price (for cards & invoices)", "السعر المحلي (للكروت والفواتير)"))
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        HotspotProfile(
                            id = initial?.id ?: "", name = name, rateLimit = rate, sessionTimeout = session,
                            idleTimeout = idle, sharedUsers = shared.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                            keepalive = keepalive, price = price.toDoubleOrNull() ?: 0.0
                        )
                    )
                }
            ) { Text(tr("Save", "حفظ")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "إلغاء")) } }
    )
}
