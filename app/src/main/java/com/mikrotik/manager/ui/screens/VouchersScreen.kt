package com.mikrotik.manager.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mikrotik.manager.core.Fmt
import com.mikrotik.manager.core.errorText
import com.mikrotik.manager.data.remote.ConnectionState
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.*
import com.mikrotik.manager.domain.usecase.GenEvent
import com.mikrotik.manager.ui.common.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GenUi(
    val profiles: List<String> = emptyList(),
    val prices: Map<String, Double> = emptyMap(),
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0
)

class VouchersVm(c: AppContainer) : BaseVm(c) {
    val ui = MutableStateFlow(GenUi())

    @OptIn(ExperimentalCoroutinesApi::class)
    val batches: StateFlow<List<VoucherBatch>> = c.connection.state
        .flatMapLatest { st ->
            val id = (st as? ConnectionState.Connected)?.router?.id
            if (id == null) flowOf(emptyList()) else c.vouchers.observeBatches(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun loadProfiles() = launchOp {
        val rid = c.connection.currentRouter?.id ?: return@launchOp
        val prices = c.vouchers.prices(rid)
        val names = c.mikrotik.profiles().map { it.name }
        ui.update { it.copy(profiles = names, prices = prices) }
    }

    fun generate(req: VoucherRequest, onDone: (Long) -> Unit) {
        if (ui.value.running) return
        viewModelScope.launch {
            ui.update { it.copy(running = true, done = 0, total = req.count) }
            try {
                c.generateVouchers(req).collect { ev ->
                    when (ev) {
                        is GenEvent.Progress -> ui.update { it.copy(done = ev.done, total = ev.total) }
                        is GenEvent.Done -> { c.bus.post("✓ ${ev.created}"); onDone(ev.batchId) }
                        is GenEvent.Failed -> {
                            c.bus.post(ev.message + if (ev.created > 0) "  (${ev.created} created)" else "")
                            if (ev.batchId != null) onDone(ev.batchId)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                c.bus.post(errorText(e))
            } finally {
                ui.update { it.copy(running = false) }
            }
        }
    }

    fun deleteBatch(b: VoucherBatch) = launchOp("✓") {
        c.mikrotik.removeUsersByComment(b.routerComment)
        c.vouchers.deleteBatch(b.id)
    }

    fun deleteLocalOnly(b: VoucherBatch) = launchOp("✓") { c.vouchers.deleteBatch(b.id) }
}

@Composable
fun VouchersScreen(onNavigate: (String) -> Unit) {
    val vm = appVm { VouchersVm(it) }
    val conn by LocalContainer.current.connection.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }

    LaunchedEffect(conn) { if (conn is ConnectionState.Connected) vm.loadProfiles() }

    if (conn !is ConnectionState.Connected) {
        Column(Modifier.padding(16.dp)) { NoRouterCard { onNavigate("routers") } }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(tab == 0, { tab = 0 }, label = { Text(tr("Generate", "توليد")) })
            FilterChip(tab == 1, { tab = 1 }, label = { Text(tr("Batches", "الدفعات")) })
        }
        if (tab == 0) GenerateForm(vm) { id -> onNavigate("print/$id") } else BatchList(vm, onNavigate)
    }
}

@Composable
private fun GenerateForm(vm: VouchersVm, onGenerated: (Long) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val routerId = LocalContainer.current.connection.currentRouter?.id ?: 0L

    var profile by remember { mutableStateOf("") }
    var count by remember { mutableStateOf("50") }
    var length by remember { mutableStateOf("6") }
    var prefix by remember { mutableStateOf("") }
    var charSet by remember { mutableStateOf(CharSet.NUMERIC) }
    var mode by remember { mutableStateOf(VoucherMode.PIN_ONLY) }
    var limitUptime by remember { mutableStateOf("") }
    var limitGb by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }

    LaunchedEffect(ui.profiles) {
        if (profile.isBlank() || profile !in ui.profiles) profile = ui.profiles.firstOrNull { it != "default" } ?: ui.profiles.firstOrNull() ?: ""
    }
    LaunchedEffect(profile, ui.prices) {
        price = ui.prices[profile]?.takeIf { it > 0 }?.let { Fmt.money(it) } ?: ""
    }

    val n = count.toIntOrNull() ?: 0
    val len = length.toIntOrNull() ?: 0
    val valid = profile.isNotBlank() && n in 1..2000 && len in 3..16 && !ui.running

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard(title = tr("Batch options", "خيارات الدفعة")) {
                Dropdown(tr("Profile", "الباقة"), profile, ui.profiles, { profile = it })
                Field(count, { count = it.filter(Char::isDigit) }, tr("Number of cards (max 2000)", "عدد الكروت (حتى 2000)"), number = true)
                Text(tr("Card type", "نوع الكرت"), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(mode == VoucherMode.PIN_ONLY, { mode = VoucherMode.PIN_ONLY }, label = { Text(tr("Card number only", "رقم كرت فقط")) })
                    FilterChip(mode == VoucherMode.USER_PASS, { mode = VoucherMode.USER_PASS }, label = { Text(tr("User + password", "مستخدم وكلمة مرور")) })
                }
                Field(length, { length = it.filter(Char::isDigit) }, tr("Code length (3-16)", "طول الكود (3-16)"), number = true)
                Text(tr("Characters", "نوع الأحرف"), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(charSet == CharSet.NUMERIC, { charSet = CharSet.NUMERIC }, label = { Text(tr("Digits", "أرقام")) })
                    FilterChip(charSet == CharSet.LOWER, { charSet = CharSet.LOWER }, label = { Text("a-z 0-9") })
                    FilterChip(charSet == CharSet.UPPER, { charSet = CharSet.UPPER }, label = { Text("A-Z 0-9") })
                }
                Field(prefix, { prefix = it.trim() }, tr("Prefix (optional)", "البادئة (اختياري)"))
            }
        }
        item {
            SectionCard(title = tr("Limits & price", "الحدود والسعر")) {
                Field(limitUptime, { limitUptime = it.trim() }, tr("Limit uptime", "حد الوقت"), placeholder = "2h / 1d / 30m")
                Field(limitGb, { limitGb = it.filter { ch -> ch.isDigit() || ch == '.' } }, tr("Limit data (GB)", "حد البيانات (جيجابايت)"))
                Field(price, { price = it.filter { ch -> ch.isDigit() || ch == '.' } }, tr("Price per card", "سعر الكرت"))
            }
        }
        item {
            if (ui.running) {
                SectionCard {
                    Text(tr("Creating cards on the router… ${ui.done}/${ui.total}", "جارٍ إنشاء الكروت على الراوتر… ${ui.done}/${ui.total}"))
                    LinearProgressIndicator(progress = { if (ui.total == 0) 0f else ui.done / ui.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Button(
                    enabled = valid,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    onClick = {
                        vm.generate(
                            VoucherRequest(
                                routerId = routerId, count = n, length = len, charSet = charSet, prefix = prefix,
                                mode = mode, profile = profile, limitUptime = limitUptime,
                                limitBytes = ((limitGb.toDoubleOrNull() ?: 0.0) * 1073741824.0).toLong(),
                                price = price.toDoubleOrNull() ?: 0.0
                            ),
                            onGenerated
                        )
                    }
                ) { Text(tr("Generate cards", "توليد الكروت")) }
            }
        }
    }
}

@Composable
private fun BatchList(vm: VouchersVm, onNavigate: (String) -> Unit) {
    val batches by vm.batches.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<VoucherBatch?>(null) }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    if (batches.isEmpty()) {
        EmptyState(tr("No saved batches", "لا توجد دفعات محفوظة"))
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(batches, key = { it.id }) { b ->
            ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${b.profile}  •  ${b.count} " + tr("cards", "كرت"), fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium)
                    Text(fmt.format(Date(b.createdAt)) + (if (b.price > 0) "  •  ${Fmt.money(b.price)}" else ""),
                        style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(onClick = { onNavigate("print/${b.id}") }) {
                            Icon(Icons.Filled.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                            Text(tr("Print / PDF", "طباعة / PDF"))
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { deleting = b }) { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
    deleting?.let { b ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr("Delete batch", "حذف الدفعة")) },
            text = { Text(tr("Delete all ${b.count} cards of this batch from the router and from this app?",
                "حذف كل كروت الدفعة (${b.count}) من الراوتر ومن التطبيق؟")) },
            confirmButton = { TextButton(onClick = { vm.deleteBatch(b); deleting = null }) { Text(tr("Delete from router", "حذف من الراوتر")) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.deleteLocalOnly(b); deleting = null }) { Text(tr("App only", "من التطبيق فقط")) }
                    TextButton(onClick = { deleting = null }) { Text(tr("Cancel", "إلغاء")) }
                }
            }
        )
    }
}
