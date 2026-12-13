package com.mikrotik.manager.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mikrotik.manager.App
import com.mikrotik.manager.core.Fmt
import com.mikrotik.manager.core.errorText
import com.mikrotik.manager.data.remote.ConnectionState
import com.mikrotik.manager.data.settings.AppSettings
import com.mikrotik.manager.di.AppContainer
import com.mikrotik.manager.domain.model.BatchReport
import com.mikrotik.manager.print.ShareUtil
import com.mikrotik.manager.ui.common.*
import com.mikrotik.manager.work.MonitorWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ====================================================================== reports

data class ReportsUi(val rows: List<BatchReport> = emptyList(), val loading: Boolean = false, val error: String? = null)

class ReportsVm(c: AppContainer) : BaseVm(c) {
    val ui = MutableStateFlow(ReportsUi())

    /** Issued cards come from Room; "used" cards (uptime > 0) are counted live on the router. */
    fun load() = launchOp {
        val rid = c.connection.currentRouter?.id ?: return@launchOp
        ui.value = ReportsUi(loading = true)
        try {
            val batches = c.vouchers.batches(rid)
            val used = try { c.mikrotik.usedCountByComment() } catch (e: Exception) {
                ui.value = ui.value.copy(error = errorText(e)); emptyMap()
            }
            ui.value = ui.value.copy(rows = batches.map { BatchReport(it, used[it.routerComment] ?: 0) }, loading = false)
        } finally {
            ui.value = ui.value.copy(loading = false)
        }
    }

    fun exportCsv(title: String) = launchOp {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val sb = StringBuilder("date,profile,issued,used,price,issued_value,sold_value\n")
        ui.value.rows.forEach {
            sb.append("${sdf.format(Date(it.batch.createdAt))},${it.batch.profile},${it.batch.count},${it.used},")
                .append("${Fmt.money(it.batch.price)},${Fmt.money(it.issuedValue)},${Fmt.money(it.soldValue)}\n")
        }
        val f = File(ShareUtil.exportsDir(c.context), "sales-report.csv")
        withContext(Dispatchers.IO) { f.writeText(sb.toString()) }
        ShareUtil.share(c.context, f, "text/csv", title)
    }
}

@Composable
fun ReportsScreen(onNavigate: (String) -> Unit) {
    val vm = appVm { ReportsVm(it) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val conn by LocalContainer.current.connection.state.collectAsStateWithLifecycle()
    LaunchedEffect(conn) { if (conn is ConnectionState.Connected) vm.load() }

    if (conn !is ConnectionState.Connected) {
        Column(Modifier.padding(16.dp)) { NoRouterCard { onNavigate("routers") } }
        return
    }
    val issued = ui.rows.sumOf { it.batch.count }
    val used = ui.rows.sumOf { it.used }
    val issuedValue = ui.rows.sumOf { it.issuedValue }
    val sold = ui.rows.sumOf { it.soldValue }
    val sdf = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val title = tr("Share report", "مشاركة التقرير")

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            SectionCard(title = tr("Summary", "الملخص")) {
                Text(tr("Cards issued: $issued", "الكروت المولّدة: $issued"))
                Text(tr("Cards used: $used", "الكروت المستخدمة: $used"))
                Text(tr("Revenue (used × price): ${Fmt.money(sold)}", "الإيراد (المستخدم × السعر): ${Fmt.money(sold)}"),
                    fontWeight = FontWeight.Bold)
                Text(tr("Total value issued: ${Fmt.money(issuedValue)}", "قيمة كل الكروت المولّدة: ${Fmt.money(issuedValue)}"))
                ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = { vm.exportCsv(title) }, enabled = ui.rows.isNotEmpty()) { Text("CSV") }
            }
        }
        items(ui.rows, key = { it.batch.id }) { r ->
            ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text("${r.batch.profile}  •  ${sdf.format(Date(r.batch.createdAt))}", fontWeight = FontWeight.SemiBold)
                    Text(tr("${r.used} used of ${r.batch.count}  •  ${Fmt.money(r.soldValue)} / ${Fmt.money(r.issuedValue)}",
                        "${r.used} مستخدم من ${r.batch.count}  •  ${Fmt.money(r.soldValue)} / ${Fmt.money(r.issuedValue)}"),
                        style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(
                        progress = { if (r.batch.count == 0) 0f else r.used / r.batch.count.toFloat() },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    )
                }
            }
        }
    }
}

// ====================================================================== settings

class SettingsVm(c: AppContainer) : BaseVm(c) {
    val settings = c.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    fun setLanguage(tag: String) {
        launchOp { c.settings.setLanguage(tag) }
        AppCompatDelegate.setApplicationLocales(
            if (tag == "system") LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag)
        )
    }

    fun setTheme(v: String) {
        launchOp { c.settings.setTheme(v) }
        App.applyNightMode(v)
    }

    fun setBiometric(v: Boolean) = launchOp { c.settings.setBiometric(v) }

    fun setAlerts(v: Boolean) = launchOp {
        c.settings.setAlerts(v)
        if (v) MonitorWorker.schedule(c.context) else MonitorWorker.cancel(c.context)
    }
}

@Composable
fun SettingsScreen() {
    val vm = appVm { SettingsVm(it) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    val currentLang = remember(s) {
        val l = AppCompatDelegate.getApplicationLocales()
        if (l.isEmpty()) "system" else l[0]?.language ?: "system"
    }
    val canLock = remember {
        BiometricManager.from(ctx).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionCard(title = tr("Language", "اللغة")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(currentLang == "ar", { vm.setLanguage("ar") }, label = { Text("العربية") })
                FilterChip(currentLang == "en", { vm.setLanguage("en") }, label = { Text("English") })
                FilterChip(currentLang == "system", { vm.setLanguage("system") }, label = { Text(tr("System", "النظام")) })
            }
        }
        SectionCard(title = tr("Appearance", "المظهر")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(s.theme == "system", { vm.setTheme("system") }, label = { Text(tr("System", "النظام")) })
                FilterChip(s.theme == "light", { vm.setTheme("light") }, label = { Text(tr("Light", "فاتح")) })
                FilterChip(s.theme == "dark", { vm.setTheme("dark") }, label = { Text(tr("Dark", "ليلي")) })
            }
        }
        SectionCard(title = tr("Security & alerts", "الأمان والتنبيهات")) {
            SwitchRow(
                tr("Lock app with fingerprint / device lock", "قفل التطبيق بالبصمة / قفل الجهاز"),
                s.biometricLock && canLock, { vm.setBiometric(it) },
                if (!canLock) tr("No fingerprint or screen lock set on this device", "لا توجد بصمة أو قفل شاشة على هذا الجهاز") else null
            )
            SwitchRow(
                tr("Background alerts (router offline / CPU ≥ 90%)", "تنبيهات الخلفية (سقوط الراوتر / المعالج ≥ 90%)"),
                s.alerts, {
                    if (it && Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    vm.setAlerts(it)
                },
                tr("Checks the selected router about every 15 minutes", "يفحص الراوتر المحدد كل 15 دقيقة تقريباً")
            )
        }
        SectionCard(title = tr("About", "حول")) {
            Text("MikroTik Manager 1.0.0")
            Text("RouterOS API 8728 / 8729 (v6 & v7)", style = MaterialTheme.typography.bodySmall)
        }
    }
}
