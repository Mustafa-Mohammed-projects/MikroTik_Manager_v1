package com.mikrotik.manager.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mikrotik.manager.data.remote.ConnectionState
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.*
import com.mikrotik.manager.print.ShareUtil
import com.mikrotik.manager.ui.common.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ====================================================================== menu

@Composable
fun ToolsScreen(onNavigate: (String) -> Unit) {
    data class Item(val route: String, val icon: ImageVector, val en: String, val ar: String, val subEn: String, val subAr: String)
    val entries = listOf(
        Item("bindings", Icons.Filled.SwapHoriz, "IP Bindings", "ربط IP/MAC", "Bypassed & blocked devices", "المستثنون والمحظورون"),
        Item("walled", Icons.Filled.Public, "Walled Garden", "المواقع المجانية", "Free sites before login", "مواقع مجانية قبل تسجيل الدخول"),
        Item("ping", Icons.Filled.NetworkCheck, "Ping & Traceroute", "فحص الاتصال", "Run from the router itself", "من داخل الراوتر نفسه"),
        Item("backup", Icons.Filled.Backup, "Backup & Export", "نسخ احتياطي", "Backup, RSC export, share", "نسخة احتياطية وتصدير RSC"),
        Item("security", Icons.Filled.Security, "Quick security", "تأمين سريع", "Close DNS / Telnet / FTP", "إغلاق DNS وTelnet وFTP"),
        Item("reports", Icons.Filled.Receipt, "Sales reports", "تقارير المبيعات", "Cards sold & revenue", "الكروت المباعة والإيرادات"),
        Item("templates", Icons.Filled.Description, "Card templates", "قوالب الكروت", "Logo, grid, colors, QR", "الشعار والشبكة والألوان وQR"),
        Item("routers", Icons.Filled.Router, "Routers", "الراوترات", "Add / switch routers", "إضافة وتبديل الراوترات"),
        Item("settings", Icons.Filled.Settings, "Settings", "الإعدادات", "Language, theme, security", "اللغة والمظهر والأمان")
    )
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(entries) { it ->
            ElevatedCard(Modifier.clickable { onNavigate(it.route) }, shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(it.icon, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(tr(it.en, it.ar), fontWeight = FontWeight.SemiBold)
                        Text(tr(it.subEn, it.subAr), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

@Composable
private fun RequireRouter(onNavigate: (String) -> Unit, content: @Composable () -> Unit) {
    val conn by LocalContainer.current.connection.state.collectAsStateWithLifecycle()
    if (conn is ConnectionState.Connected) content()
    else Column(Modifier.padding(16.dp)) { NoRouterCard { onNavigate("routers") } }
}

// ====================================================================== IP bindings

class BindingsVm(c: AppContainer) : BaseVm(c) {
    val list = MutableStateFlow<List<IpBinding>>(emptyList())
    fun load() = launchOp { list.value = c.mikrotik.bindings() }
    fun add(mac: String, ip: String, type: String, comment: String) = launchOp("✓") {
        c.mikrotik.addBinding(mac, ip, type, comment); list.value = c.mikrotik.bindings()
    }
    fun remove(b: IpBinding) = launchOp("✓") { c.mikrotik.removeBinding(b.id); list.value = c.mikrotik.bindings() }
}

@Composable
fun BindingsScreen(onNavigate: (String) -> Unit) = RequireRouter(onNavigate) {
    val vm = appVm { BindingsVm(it) }
    val list by vm.list.collectAsStateWithLifecycle()
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load() }

    Box(Modifier.fillMaxSize()) {
        if (list.isEmpty()) EmptyState(tr("No bindings", "لا توجد عناصر"), Modifier.align(Alignment.Center))
        LazyColumn(contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.id }) { b ->
                ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.mac.ifBlank { b.address }, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                            Text(b.type + (if (b.address.isNotBlank() && b.mac.isNotBlank()) "  •  ${b.address}" else "") +
                                (if (b.comment.isNotBlank()) "  •  ${b.comment}" else ""), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { vm.remove(b) }) { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
        FloatingActionButton(onClick = { show = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(Icons.Filled.Add, null)
        }
    }
    if (show) {
        var mac by remember { mutableStateOf("") }
        var ip by remember { mutableStateOf("") }
        var type by remember { mutableStateOf("bypassed") }
        var comment by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(tr("New binding", "عنصر جديد")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(mac, { mac = it.trim().uppercase() }, "MAC", placeholder = "AA:BB:CC:DD:EE:FF")
                    Field(ip, { ip = it.trim() }, "IP (" + tr("optional", "اختياري") + ")")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("bypassed", "blocked", "regular").forEach { t ->
                            FilterChip(type == t, { type = t }, label = { Text(t) })
                        }
                    }
                    Field(comment, { comment = it }, tr("Comment", "ملاحظة"))
                }
            },
            confirmButton = {
                TextButton(enabled = mac.isNotBlank() || ip.isNotBlank(), onClick = { vm.add(mac, ip, type, comment); show = false }) {
                    Text(tr("Add", "إضافة"))
                }
            },
            dismissButton = { TextButton(onClick = { show = false }) { Text(tr("Cancel", "إلغاء")) } }
        )
    }
}

// ====================================================================== walled garden

class WalledVm(c: AppContainer) : BaseVm(c) {
    val list = MutableStateFlow<List<WalledGardenEntry>>(emptyList())
    fun load() = launchOp { list.value = c.mikrotik.walledGarden() }
    fun add(host: String, comment: String) = launchOp("✓") {
        c.mikrotik.addWalledGarden(host, comment); list.value = c.mikrotik.walledGarden()
    }
    fun remove(e: WalledGardenEntry) = launchOp("✓") { c.mikrotik.removeWalledGarden(e.id); list.value = c.mikrotik.walledGarden() }
}

@Composable
fun WalledGardenScreen(onNavigate: (String) -> Unit) = RequireRouter(onNavigate) {
    val vm = appVm { WalledVm(it) }
    val list by vm.list.collectAsStateWithLifecycle()
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load() }

    Box(Modifier.fillMaxSize()) {
        if (list.isEmpty()) EmptyState(tr("No entries", "لا توجد مواقع"), Modifier.align(Alignment.Center))
        LazyColumn(contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.id }) { e ->
                ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.host.ifBlank { "-" }, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                            Text(e.action + (if (e.comment.isNotBlank()) "  •  ${e.comment}" else ""), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { vm.remove(e) }) { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
        FloatingActionButton(onClick = { show = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(Icons.Filled.Add, null)
        }
    }
    if (show) {
        var host by remember { mutableStateOf("") }
        var comment by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(tr("Allow a site", "السماح بموقع")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(host, { host = it.trim() }, tr("Host", "الدومين"), placeholder = "*.example.com")
                    Field(comment, { comment = it }, tr("Comment", "ملاحظة"))
                }
            },
            confirmButton = { TextButton(enabled = host.isNotBlank(), onClick = { vm.add(host, comment); show = false }) { Text(tr("Add", "إضافة")) } },
            dismissButton = { TextButton(onClick = { show = false }) { Text(tr("Cancel", "إلغاء")) } }
        )
    }
}

// ====================================================================== ping / traceroute

class PingVm(c: AppContainer) : BaseVm(c) {
    val lines = MutableStateFlow<List<String>>(emptyList())
    val busy = MutableStateFlow(false)

    fun ping(host: String, count: Int) = exec { c.mikrotik.ping(host, count) }
    fun trace(host: String) = exec { c.mikrotik.traceroute(host) }

    private fun exec(block: suspend () -> List<String>) = launchOp {
        busy.value = true; lines.value = emptyList()
        try { lines.value = block().ifEmpty { listOf("(no reply)") } } finally { busy.value = false }
    }
}

@Composable
fun PingScreen(onNavigate: (String) -> Unit) = RequireRouter(onNavigate) {
    val vm = appVm { PingVm(it) }
    val lines by vm.lines.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var host by remember { mutableStateOf("8.8.8.8") }
    var count by remember { mutableIntStateOf(4) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Field(host, { host = it.trim() }, tr("Host / IP", "العنوان / IP"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(4, 8, 16).forEach { n -> FilterChip(count == n, { count = n }, label = { Text("$n") }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy && host.isNotBlank(), onClick = { vm.ping(host, count) }) { Text("Ping") }
            OutlinedButton(enabled = !busy && host.isNotBlank(), onClick = { vm.trace(host) }) { Text("Traceroute") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (lines.isNotEmpty()) {
            SectionCard {
                lines.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            }
        }
    }
}

// ====================================================================== backup & export

class BackupVm(c: AppContainer) : BaseVm(c) {
    val busy = MutableStateFlow(false)

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())

    private fun wrap(ok: String, block: suspend () -> Unit) = launchOp(ok) {
        busy.value = true
        try { block() } finally { busy.value = false }
    }

    fun backupOnRouter() = wrap("✓ .backup") { c.mikrotik.backupOnRouter("mtm-${stamp()}") }
    fun exportOnRouter() = wrap("✓ .rsc") { c.mikrotik.exportOnRouter("mtm-${stamp()}") }

    /** Builds an RSC of the hotspot config locally, saves it in app storage and opens the share sheet. */
    fun localRsc(title: String) = launchOp {
        busy.value = true
        try {
            val text = c.mikrotik.buildRsc()
            val name = (c.connection.currentRouter?.name ?: "router").replace(Regex("[^A-Za-z0-9_-]"), "_")
            val f = File(ShareUtil.backupsDir(c.context), "$name-${stamp()}.rsc")
            withContext(Dispatchers.IO) { f.writeText(text) }
            ShareUtil.share(c.context, f, "text/plain", title)
        } finally { busy.value = false }
    }
}

@Composable
fun BackupScreen(onNavigate: (String) -> Unit) = RequireRouter(onNavigate) {
    val vm = appVm { BackupVm(it) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val title = tr("Share backup", "مشاركة النسخة")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard(title = tr("Local RSC copy", "نسخة RSC محلية")) {
            Text(tr("Hotspot profiles, cards, bindings and walled garden as a restorable .rsc script, saved on this phone and shareable.",
                "باقات وكروت وروابط وWalled Garden كسكربت .rsc قابل للاستعادة، يُحفظ على الهاتف ويمكن مشاركته."),
                style = MaterialTheme.typography.bodyMedium)
            Button(enabled = !busy, onClick = { vm.localRsc(title) }, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Create & share RSC", "إنشاء ومشاركة RSC"))
            }
        }
        SectionCard(title = tr("On the router", "على الراوتر نفسه")) {
            Text(tr("The API cannot download files. These create the files on the router (Files menu); download them with WinBox/FTP.",
                "الـ API لا يستطيع تنزيل الملفات. هذه الأزرار تنشئ الملفات داخل الراوتر (قائمة Files) لتنزّلها عبر WinBox/FTP."),
                style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(enabled = !busy, onClick = vm::backupOnRouter, modifier = Modifier.fillMaxWidth()) { Text("Backup (.backup)") }
            OutlinedButton(enabled = !busy, onClick = vm::exportOnRouter, modifier = Modifier.fillMaxWidth()) { Text("Export (.rsc)") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

// ====================================================================== security

class SecurityVm(c: AppContainer) : BaseVm(c) {
    val services = MutableStateFlow<List<ServiceInfo>>(emptyList())
    val interfaces = MutableStateFlow<List<String>>(emptyList())
    val results = MutableStateFlow<List<String>>(emptyList())
    val busy = MutableStateFlow(false)

    fun load() = launchOp {
        services.value = c.mikrotik.services()
        interfaces.value = c.mikrotik.interfaces().map { it.name }
    }

    fun apply(o: SecurityOptions) = launchOp {
        busy.value = true
        try {
            results.value = c.secureRouter(o)
            services.value = c.mikrotik.services()
        } finally { busy.value = false }
    }
}

@Composable
fun SecurityScreen(onNavigate: (String) -> Unit) = RequireRouter(onNavigate) {
    val vm = appVm { SecurityVm(it) }
    val services by vm.services.collectAsStateWithLifecycle()
    val ifaces by vm.interfaces.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.load() }

    var wan by remember { mutableStateOf("") }
    var blockDns by remember { mutableStateOf(true) }
    var telnet by remember { mutableStateOf(true) }
    var ftp by remember { mutableStateOf(true) }
    var dnsRemote by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(ifaces) { if (wan.isBlank()) wan = ifaces.firstOrNull { it.startsWith("ether1") } ?: ifaces.firstOrNull() ?: "" }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard(title = tr("Hardening options", "خيارات التأمين")) {
            SwitchRow(tr("Block DNS from the internet (WAN)", "حظر DNS القادم من الإنترنت (WAN)"), blockDns, { blockDns = it },
                tr("Safe: hotspot clients keep working", "آمن: عملاء الهوتسبوت يعملون كالمعتاد"))
            if (blockDns) Dropdown(tr("WAN interface", "إنترفيس الإنترنت (WAN)"), wan, ifaces, { wan = it })
            SwitchRow(tr("Disable Telnet", "تعطيل Telnet"), telnet, { telnet = it })
            SwitchRow(tr("Disable FTP", "تعطيل FTP"), ftp, { ftp = it })
            SwitchRow(tr("DNS allow-remote-requests = no", "إيقاف طلبات DNS الخارجية بالكامل"), dnsRemote, { dnsRemote = it },
                tr("Warning: breaks DNS for clients if the router is their DNS server", "تحذير: يقطع DNS عن العملاء إذا كان الراوتر هو خادم DNS لهم"))
            Button(enabled = !busy, onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Apply now", "تطبيق الآن"))
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (results.isNotEmpty()) SectionCard(title = tr("Result", "النتيجة")) {
            results.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        }
        SectionCard(title = tr("Services", "الخدمات")) {
            services.forEach { s ->
                Row {
                    Text("${s.name} (${s.port})", Modifier.weight(1f))
                    Text(if (s.disabled) tr("off", "مغلق") else tr("on", "مفتوح"),
                        color = if (s.disabled) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    if (confirm) {
        ConfirmDialog(
            tr("Apply security changes", "تطبيق تغييرات التأمين"),
            tr("Make sure you are not connected through a service you are about to disable. Continue?",
                "تأكد أنك لست متصلاً عبر خدمة توشك على تعطيلها. المتابعة؟"),
            onConfirm = { vm.apply(SecurityOptions(blockDns, wan, telnet, ftp, dnsRemote)) },
            onDismiss = { confirm = false }
        )
    }
}
