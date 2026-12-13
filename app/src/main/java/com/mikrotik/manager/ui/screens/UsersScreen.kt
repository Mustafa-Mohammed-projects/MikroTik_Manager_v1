package com.mikrotik.manager.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ToggleOff
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mikrotik.manager.core.Fmt
import com.mikrotik.manager.core.errorText
import com.mikrotik.manager.data.remote.ConnectionState
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.ActiveSession
import com.mikrotik.manager.domain.model.HotspotUser
import com.mikrotik.manager.ui.common.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class UsersState(
    val tab: Int = 0,
    val query: String = "",
    val active: List<ActiveSession> = emptyList(),
    val all: List<HotspotUser> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null
)

class UsersVm(c: AppContainer) : BaseVm(c) {
    val state = MutableStateFlow(UsersState())

    fun setQuery(q: String) = state.update { it.copy(query = q) }

    fun setTab(t: Int) {
        state.update { it.copy(tab = t) }
        refresh()
    }

    /** Auto-refresh the live sessions every 5 s while visible. */
    suspend fun loop() {
        while (true) {
            if (c.connection.state.value is ConnectionState.Connected && state.value.tab == 0) refreshActive()
            delay(5_000)
        }
    }

    fun refresh() = launchOp {
        if (state.value.tab == 0) refreshActive() else refreshAll()
    }

    private suspend fun refreshActive() {
        try {
            val list = c.mikrotik.activeSessions()
            state.update { it.copy(active = list, error = null, loading = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.update { it.copy(error = errorText(e), loading = false) }
        }
    }

    private suspend fun refreshAll() {
        state.update { it.copy(loading = true) }
        try {
            val list = c.mikrotik.hotspotUsers()
            state.update { it.copy(all = list, error = null, loading = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.update { it.copy(error = errorText(e), loading = false) }
        }
    }

    fun kick(s: ActiveSession) = launchOp("✓") { c.mikrotik.kick(s.id); refreshActive() }
    fun block(s: ActiveSession) = launchOp("✓") { c.mikrotik.blockDevice(s.mac, s.user, s.id); refreshActive() }
    fun bypass(s: ActiveSession) = launchOp("✓") { c.mikrotik.bypassDevice(s.mac, s.user, s.id); refreshActive() }
    fun reset(name: String) = launchOp("✓") { c.mikrotik.resetCounters(name); refreshBoth() }
    fun toggle(u: HotspotUser) = launchOp("✓") { c.mikrotik.setUserDisabled(u.name, !u.disabled); refreshAll() }
    fun remove(u: HotspotUser) = launchOp("✓") { c.mikrotik.removeUser(u.name); refreshAll() }

    private suspend fun refreshBoth() {
        if (state.value.tab == 0) refreshActive() else refreshAll()
    }
}

private sealed interface Pending {
    data class Kick(val s: ActiveSession) : Pending
    data class Block(val s: ActiveSession) : Pending
    data class Bypass(val s: ActiveSession) : Pending
    data class Remove(val u: HotspotUser) : Pending
}

@Composable
fun UsersScreen(onNavigate: (String) -> Unit) {
    val vm = appVm { UsersVm(it) }
    val s by vm.state.collectAsStateWithLifecycle()
    val conn by LocalContainer.current.connection.state.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<Pending?>(null) }

    OnStarted { vm.loop() }
    LaunchedEffect(conn) { if (conn is ConnectionState.Connected) vm.refresh() }

    if (conn !is ConnectionState.Connected) {
        Column(Modifier.padding(16.dp)) { NoRouterCard { onNavigate("routers") } }
        return
    }

    val q = s.query.trim().lowercase()
    val active = remember(s.active, q) {
        if (q.isEmpty()) s.active else s.active.filter {
            it.user.lowercase().contains(q) || it.address.contains(q) || it.mac.lowercase().contains(q)
        }
    }
    val all = remember(s.all, q) {
        if (q.isEmpty()) s.all else s.all.filter {
            it.name.lowercase().contains(q) || it.profile.lowercase().contains(q) || it.comment.lowercase().contains(q)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(s.tab == 0, { vm.setTab(0) }, label = { Text(tr("Online (${s.active.size})", "المتصلون (${s.active.size})")) })
            FilterChip(s.tab == 1, { vm.setTab(1) }, label = { Text(tr("All cards", "كل الكروت")) })
        }
        OutlinedTextField(
            value = s.query, onValueChange = vm::setQuery, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            placeholder = { Text(tr("Search name / IP / MAC", "بحث بالاسم / IP / MAC")) },
            shape = RoundedCornerShape(28.dp)
        )
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp, 8.dp)) }
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (s.tab == 0) {
                if (active.isEmpty()) item { EmptyState(tr("Nobody online", "لا يوجد متصلون")) }
                items(active, key = { it.id.ifBlank { it.user + it.mac } }) { a ->
                    ActiveCard(
                        a,
                        onKick = { pending = Pending.Kick(a) },
                        onBlock = { pending = Pending.Block(a) },
                        onBypass = { pending = Pending.Bypass(a) },
                        onReset = { vm.reset(a.user) }
                    )
                }
            } else {
                if (all.isEmpty() && !s.loading) item { EmptyState(tr("No cards", "لا توجد كروت")) }
                items(all, key = { it.id }) { u ->
                    CardRow(u, onToggle = { vm.toggle(u) }, onReset = { vm.reset(u.name) }, onDelete = { pending = Pending.Remove(u) })
                }
            }
        }
    }

    when (val p = pending) {
        is Pending.Kick -> ConfirmDialog(tr("Disconnect", "فصل المستخدم"),
            tr("Disconnect ${p.s.user}? He must log in again.", "فصل ${p.s.user}؟ سيُطلب منه تسجيل الدخول مجدداً."),
            { vm.kick(p.s) }, { pending = null })
        is Pending.Block -> ConfirmDialog(tr("Block device", "حظر الجهاز"),
            tr("Block MAC ${p.s.mac} permanently (IP binding: blocked)?", "حظر الجهاز ${p.s.mac} نهائياً (IP Binding: blocked)؟"),
            { vm.block(p.s) }, { pending = null })
        is Pending.Bypass -> ConfirmDialog(tr("Bypass login", "تجاوز صفحة الدخول"),
            tr("Let ${p.s.mac} connect without the login page?", "السماح للجهاز ${p.s.mac} بالاتصال دون صفحة دخول؟"),
            { vm.bypass(p.s) }, { pending = null })
        is Pending.Remove -> ConfirmDialog(tr("Delete card", "حذف الكرت"),
            tr("Delete ${p.u.name} from the router?", "حذف ${p.u.name} من الراوتر؟"),
            { vm.remove(p.u) }, { pending = null })
        null -> {}
    }
}

@Composable
private fun ActiveCard(a: ActiveSession, onKick: () -> Unit, onBlock: () -> Unit, onBypass: () -> Unit, onReset: () -> Unit) {
    ElevatedCard(shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(a.user, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("${a.address}   ${a.mac}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            Text("↓ ${Fmt.bytes(a.bytesOut)}   ↑ ${Fmt.bytes(a.bytesIn)}   ⏱ ${a.uptime}" +
                (if (a.timeLeft.isNotBlank()) "   (${a.timeLeft})" else ""), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = onKick, label = { Text(tr("Kick", "فصل")) }, leadingIcon = { Icon(Icons.Filled.LinkOff, null, Modifier.size(18.dp)) })
                AssistChip(onClick = onBlock, label = { Text(tr("Block MAC", "حظر")) }, leadingIcon = { Icon(Icons.Filled.Block, null, Modifier.size(18.dp)) })
                AssistChip(onClick = onBypass, label = { Text(tr("Bypass", "تجاوز")) }, leadingIcon = { Icon(Icons.Filled.Public, null, Modifier.size(18.dp)) })
                AssistChip(onClick = onReset, label = { Text(tr("Reset counters", "تصفير العداد")) }, leadingIcon = { Icon(Icons.Filled.RestartAlt, null, Modifier.size(18.dp)) })
            }
        }
    }
}

@Composable
private fun CardRow(u: HotspotUser, onToggle: () -> Unit, onReset: () -> Unit, onDelete: () -> Unit) {
    ElevatedCard(shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(u.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                if (u.disabled) Text(tr("Disabled", "معطّل"), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            }
            Text("${u.profile}   ⏱ ${u.uptime.ifBlank { "0s" }}" +
                (if (u.limitUptime.isNotBlank()) " / ${u.limitUptime}" else "") +
                "   ↓ ${Fmt.bytes(u.bytesOut)} ↑ ${Fmt.bytes(u.bytesIn)}" +
                (if (u.limitBytes > 0) " / ${Fmt.bytes(u.limitBytes)}" else ""),
                style = MaterialTheme.typography.bodySmall)
            if (u.comment.isNotBlank()) Text(u.comment, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = onToggle,
                    label = { Text(if (u.disabled) tr("Enable", "تفعيل") else tr("Disable", "تعطيل")) },
                    leadingIcon = { Icon(if (u.disabled) Icons.Filled.ToggleOn else Icons.Filled.ToggleOff, null, Modifier.size(18.dp)) })
                AssistChip(onClick = onReset, label = { Text(tr("Reset counters", "تصفير العداد")) },
                    leadingIcon = { Icon(Icons.Filled.RestartAlt, null, Modifier.size(18.dp)) })
                AssistChip(onClick = onDelete, label = { Text(tr("Delete", "حذف")) },
                    leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)) })
            }
        }
    }
}
