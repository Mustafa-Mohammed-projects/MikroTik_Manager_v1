package com.mikrotik.manager.ui.screens

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mikrotik.manager.data.settings.AppSettings
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.*
import com.mikrotik.manager.print.ShareUtil
import com.mikrotik.manager.ui.common.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class PrintUi(
    val batch: VoucherBatch? = null,
    val vouchers: List<Voucher> = emptyList(),
    val routerHost: String = "",
    val routerName: String = "",
    val busy: Boolean = false
)

class PrintVm(c: AppContainer, private val batchId: Long) : BaseVm(c) {
    val ui = MutableStateFlow(PrintUi())
    val templates = c.vouchers.observeTemplates()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<CardTemplate>())
    val settings = c.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    init {
        launchOp {
            val b = c.vouchers.getBatch(batchId) ?: return@launchOp
            val v = c.vouchers.vouchers(batchId)
            val r = c.routers.get(b.routerId)
            ui.update { it.copy(batch = b, vouchers = v, routerHost = r?.host ?: "", routerName = r?.name ?: "") }
        }
    }

    fun selectTemplate(id: Long) = launchOp { c.settings.setLastTemplate(id) }
    fun setPaper(mm: Int) = launchOp { c.settings.setThermalWidth(mm) }
    fun setPrinter(address: String) = launchOp { c.settings.setPrinter(address) }

    private fun busy(b: Boolean) = ui.update { it.copy(busy = b) }

    private fun resolve(t: CardTemplate): CardTemplate {
        val u = ui.value
        return t.copy(
            loginHost = t.loginHost.ifBlank { u.routerHost },
            networkName = t.networkName.ifBlank { u.routerName }
        )
    }

    fun sharePdf(t: CardTemplate, title: String) = launchOp {
        val u = ui.value
        val b = u.batch ?: return@launchOp
        busy(true)
        try {
            val file = File(ShareUtil.exportsDir(c.context), "cards-${b.tag}.pdf")
            withContext(Dispatchers.IO) { c.pdf.generate(file, u.vouchers, b, resolve(t)) }
            ShareUtil.share(c.context, file, "application/pdf", title)
        } finally { busy(false) }
    }

    fun shareEscPos(t: CardTemplate, paper: Int, title: String) = launchOp {
        val u = ui.value
        val b = u.batch ?: return@launchOp
        busy(true)
        try {
            val file = File(ShareUtil.exportsDir(c.context), "cards-${b.tag}-${paper}mm.escpos.bin")
            withContext(Dispatchers.IO) { file.writeBytes(c.thermal.buildEscPos(u.vouchers, b, resolve(t), paper)) }
            ShareUtil.share(c.context, file, "application/octet-stream", title)
        } finally { busy(false) }
    }

    fun printBluetooth(t: CardTemplate, paper: Int, address: String) = launchOp("✓") {
        val u = ui.value
        val b = u.batch ?: return@launchOp
        busy(true)
        try {
            val data = withContext(Dispatchers.IO) { c.thermal.buildEscPos(u.vouchers, b, resolve(t), paper) }
            c.thermal.send(address, data)
        } finally { busy(false) }
    }

    fun previewTemplate(t: CardTemplate): CardTemplate = resolve(t)
}

private fun defaultTemplate() = CardTemplate(name = "Default")

@Composable
fun PrintScreen(batchId: Long) {
    val vm = appVm(key = "print-$batchId") { PrintVm(it, batchId) }
    val container = LocalContainer.current
    val ctx = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()

    val template = templates.firstOrNull { it.id == settings.lastTemplateId } ?: templates.firstOrNull() ?: defaultTemplate()
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }

    fun loadDevices() { devices = container.thermal.bondedDevices() }
    val btPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) loadDevices()
    }
    fun needsBtPermission() = Build.VERSION.SDK_INT >= 31 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED

    LaunchedEffect(Unit) {
        if (needsBtPermission()) btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT) else loadDevices()
    }

    val batch = ui.batch
    if (batch == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val chooser = tr("Share cards", "مشاركة الكروت")
    val deviceNames = devices.map { d -> (try { d.name } catch (_: SecurityException) { null } ?: "?") + "  " + d.address }
    val selectedDevice = devices.firstOrNull { it.address == settings.printerAddress }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(title = "${batch.profile}  •  ${ui.vouchers.size} " + tr("cards", "كرت")) {
                if (templates.isEmpty()) {
                    Text(tr("Using the default template. Create your own in Tools → Card templates.",
                        "يُستخدم القالب الافتراضي. أنشئ قالبك من الأدوات ← قوالب الكروت."),
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    Dropdown(tr("Template", "القالب"), template.name, templates.map { it.name }, { n ->
                        templates.firstOrNull { it.name == n }?.let { vm.selectTemplate(it.id) }
                    })
                }
            }
        }
        item {
            SectionCard(title = tr("Preview", "معاينة")) {
                val first = ui.vouchers.firstOrNull()
                if (first != null) {
                    val resolved = vm.previewTemplate(template)
                    val bmp = remember(resolved, batch, first) {
                        container.renderer.renderBitmap(first, batch, resolved, 720).asImageBitmap()
                    }
                    Image(bmp, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                }
            }
        }
        item {
            SectionCard(title = tr("A4 sheet (PDF)", "ورق A4 (PDF)")) {
                Text(tr("${template.columns} columns × ${template.rows} rows per page", "${template.columns} أعمدة × ${template.rows} صفوف في الصفحة"),
                    style = MaterialTheme.typography.bodySmall)
                Button(enabled = !ui.busy, onClick = { vm.sharePdf(template, chooser) }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Export PDF / Share / Print", "تصدير PDF / مشاركة / طباعة"))
                }
            }
        }
        item {
            SectionCard(title = tr("Thermal printer (ESC/POS)", "الطابعة الحرارية (ESC/POS)")) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(settings.thermalWidth == 58, { vm.setPaper(58) }, label = { Text("58 mm") })
                    FilterChip(settings.thermalWidth == 80, { vm.setPaper(80) }, label = { Text("80 mm") })
                }
                if (devices.isEmpty()) {
                    Text(tr("No paired Bluetooth printers. Pair the printer in Android settings first.",
                        "لا توجد طابعات بلوتوث مقترنة. اقرن الطابعة من إعدادات الأندرويد أولاً."),
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    Dropdown(tr("Printer", "الطابعة"),
                        selectedDevice?.let { d -> (try { d.name } catch (_: SecurityException) { null } ?: "?") + "  " + d.address } ?: "",
                        deviceNames, { sel -> devices.getOrNull(deviceNames.indexOf(sel))?.let { vm.setPrinter(it.address) } })
                }
                Button(
                    enabled = !ui.busy && selectedDevice != null,
                    onClick = { vm.printBluetooth(template, settings.thermalWidth, settings.printerAddress) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr("Print via Bluetooth", "طباعة عبر البلوتوث")) }
                OutlinedButton(
                    enabled = !ui.busy,
                    onClick = { vm.shareEscPos(template, settings.thermalWidth, chooser) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr("Share print file (ESC/POS)", "مشاركة ملف الطباعة (ESC/POS)")) }
                if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

// ====================================================================== templates

class TemplatesVm(c: AppContainer) : BaseVm(c) {
    val templates = c.vouchers.observeTemplates()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<CardTemplate>())

    fun save(t: CardTemplate) = launchOp("✓") { c.vouchers.saveTemplate(t) }
    fun delete(t: CardTemplate) = launchOp("✓") { c.vouchers.deleteTemplate(t.id) }

    /** Copies + downsizes the picked logo into app storage. */
    fun importLogo(uri: Uri, onDone: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val path = withContext(Dispatchers.IO) {
                    val bytes = c.context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Cannot read image")
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 512) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: error("Not an image")
                    val dir = File(c.context.filesDir, "logos").apply { mkdirs() }
                    val f = File(dir, "logo-${System.currentTimeMillis()}.png")
                    FileOutputStream(f).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    f.absolutePath
                }
                onDone(path)
            } catch (e: Exception) {
                c.bus.post(e.message ?: "Error")
            }
        }
    }
}

private val AccentPresets = listOf(0xFF0A6C9B, 0xFFC62828, 0xFF2E7D32, 0xFF6A1B9A, 0xFFEF6C00, 0xFF212121)

@Composable
fun TemplatesScreen() {
    val vm = appVm { TemplatesVm(it) }
    val templates by vm.templates.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<CardTemplate?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CardTemplate?>(null) }

    Box(Modifier.fillMaxSize()) {
        if (templates.isEmpty()) EmptyState(tr("No templates yet", "لا توجد قوالب بعد"), Modifier.align(Alignment.Center))
        LazyColumn(contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(templates, key = { it.id }) { t ->
                ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = Color(t.accent), shape = CircleShape, modifier = Modifier.size(28.dp)) {}
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.name, fontWeight = FontWeight.SemiBold)
                            Text("${t.columns}×${t.rows}  •  ${t.networkName.ifBlank { "-" }}", style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { editing = t; showForm = true }) { Icon(Icons.Filled.Edit, null) }
                        IconButton(onClick = { deleting = t }) { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { editing = null; showForm = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Filled.Add, null) },
            text = { Text(tr("New template", "قالب جديد")) }
        )
    }
    if (showForm) TemplateDialog(editing, vm, onSave = { vm.save(it); showForm = false }, onDismiss = { showForm = false })
    deleting?.let { t ->
        ConfirmDialog(tr("Delete template", "حذف القالب"), "\"${t.name}\"", { vm.delete(t) }, { deleting = null })
    }
}

@Composable
private fun TemplateDialog(initial: CardTemplate?, vm: TemplatesVm, onSave: (CardTemplate) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var network by remember { mutableStateOf(initial?.networkName ?: "") }
    var phone by remember { mutableStateOf(initial?.supportPhone ?: "") }
    var host by remember { mutableStateOf(initial?.loginHost ?: "") }
    var cols by remember { mutableStateOf((initial?.columns ?: 2).toString()) }
    var rows by remember { mutableStateOf((initial?.rows ?: 5).toString()) }
    var showPrice by remember { mutableStateOf(initial?.showPrice ?: true) }
    var showQr by remember { mutableStateOf(initial?.showQr ?: true) }
    var accent by remember { mutableLongStateOf(initial?.accent ?: AccentPresets[0]) }
    var logo by remember { mutableStateOf(initial?.logoPath) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.importLogo(uri) { logo = it }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("New template", "قالب جديد") else tr("Edit template", "تعديل القالب")) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Field(name, { name = it }, tr("Template name", "اسم القالب")) }
                item { Field(network, { network = it }, tr("Network name (on card)", "اسم الشبكة (على الكرت)")) }
                item { Field(phone, { phone = it }, tr("Support number", "رقم الدعم")) }
                item { Field(host, { host = it.trim() }, tr("Login host for QR", "عنوان الدخول لرمز QR"), placeholder = "192.168.88.1") }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field(cols, { cols = it.filter(Char::isDigit) }, tr("Columns", "الأعمدة"), Modifier.weight(1f), number = true)
                        Field(rows, { rows = it.filter(Char::isDigit) }, tr("Rows", "الصفوف"), Modifier.weight(1f), number = true)
                    }
                }
                item { SwitchRow(tr("Show price", "إظهار السعر"), showPrice, { showPrice = it }) }
                item { SwitchRow(tr("Show QR (auto login)", "إظهار QR (دخول تلقائي)"), showQr, { showQr = it }) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        AccentPresets.forEach { col ->
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).clickable { accent = col }
                                    .border(if (accent == col) 3.dp else 1.dp,
                                        if (accent == col) MaterialTheme.colorScheme.onSurface else Color.Gray, CircleShape)
                            ) { Surface(color = Color(col), modifier = Modifier.fillMaxSize()) {} }
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { picker.launch("image/*") }) { Text(tr("Choose logo", "اختيار الشعار")) }
                        if (logo != null) {
                            Text(tr("Logo set", "تم تحديد الشعار"))
                            TextButton(onClick = { logo = null }) { Text(tr("Remove", "إزالة")) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        CardTemplate(
                            id = initial?.id ?: 0, name = name.trim(),
                            columns = (cols.toIntOrNull() ?: 2).coerceIn(1, 5),
                            rows = (rows.toIntOrNull() ?: 5).coerceIn(1, 12),
                            networkName = network.trim(), supportPhone = phone.trim(),
                            showPrice = showPrice, showQr = showQr, loginHost = host,
                            logoPath = logo, accent = accent
                        )
                    )
                }
            ) { Text(tr("Save", "حفظ")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "إلغاء")) } }
    )
}
