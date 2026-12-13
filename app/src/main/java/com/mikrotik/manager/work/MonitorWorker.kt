package com.mikrotik.manager.work

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mikrotik.manager.App
import com.mikrotik.manager.R
import com.mikrotik.manager.core.isArabicNow
import com.mikrotik.manager.data.api.MikroTikApiClient
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Every 15 minutes: alert when the selected router is unreachable or its CPU is >= 90 %. */
class MonitorWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as App).container
        val settings = container.settings.settings.first()
        if (!settings.alerts) return Result.success()
        val router = container.routers.get(settings.selectedRouterId) ?: return Result.success()
        val ar = isArabicNow()

        val client = MikroTikApiClient(router.host, router.port, router.useSsl, router.trustSelfSigned, 6_000, 8_000)
        try {
            client.connect(router.username, router.password)
            val res = client.execute("/system/resource/print").firstOrNull()
            val cpu = res?.get("cpu-load")?.toIntOrNull() ?: 0
            if (cpu >= 90) {
                notify(
                    ID_CPU,
                    if (ar) "ارتفاع المعالج: ${router.name}" else "High CPU: ${router.name}",
                    if (ar) "استهلاك المعالج $cpu%" else "CPU load is $cpu%"
                )
            }
        } catch (e: Exception) {
            notify(
                ID_OFFLINE,
                if (ar) "الراوتر غير متصل: ${router.name}" else "Router offline: ${router.name}",
                if (ar) "تعذر الاتصال بـ ${router.host}" else "Could not reach ${router.host}"
            )
        } finally {
            client.close()
        }
        return Result.success()
    }

    private fun notify(id: Int, title: String, text: String) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val n: Notification = NotificationCompat.Builder(ctx, App.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id, n)
    }

    companion object {
        private const val ID_OFFLINE = 1001
        private const val ID_CPU = 1002
        private const val WORK_NAME = "mtm_monitor"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<MonitorWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
