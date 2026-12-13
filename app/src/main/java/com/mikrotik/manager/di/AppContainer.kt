package com.mikrotik.manager.di

import android.content.Context
import androidx.room.Room
import com.mikrotik.manager.core.KeystoreCipher
import com.mikrotik.manager.data.local.AppDatabase
import com.mikrotik.manager.data.local.RouterRepositoryImpl
import com.mikrotik.manager.data.local.VoucherRepositoryImpl
import com.mikrotik.manager.data.remote.ConnectionManager
import com.mikrotik.manager.data.remote.MikroTikRepositoryImpl
import com.mikrotik.manager.data.settings.SettingsRepository
import com.mikrotik.manager.domain.model.Router
import com.mikrotik.manager.domain.repository.MikroTikRepository
import com.mikrotik.manager.domain.repository.RouterRepository
import com.mikrotik.manager.domain.repository.VoucherRepository
import com.mikrotik.manager.domain.usecase.GenerateVouchersUseCase
import com.mikrotik.manager.domain.usecase.SecureRouterUseCase
import com.mikrotik.manager.print.CardRenderer
import com.mikrotik.manager.print.ThermalPrinter
import com.mikrotik.manager.print.VoucherPdfGenerator
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first

/** One-shot UI messages (snackbars) from anywhere in the app. */
class MessageBus {
    val flow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    fun post(message: String) { flow.tryEmit(message) }
}

/** Manual dependency container (keeps the build free of annotation-processing for DI). */
class AppContainer(val context: Context) {
    val cipher = KeystoreCipher()
    val db: AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "mikrotik_manager.db").build()

    val settings = SettingsRepository(context)
    val bus = MessageBus()
    val connection = ConnectionManager()

    val routers: RouterRepository = RouterRepositoryImpl(db.routerDao(), cipher)
    val vouchers: VoucherRepository = VoucherRepositoryImpl(db)
    val mikrotik: MikroTikRepository = MikroTikRepositoryImpl(connection)

    val generateVouchers = GenerateVouchersUseCase(mikrotik, vouchers)
    val secureRouter = SecureRouterUseCase(mikrotik)

    val renderer = CardRenderer(context)
    val pdf = VoucherPdfGenerator(renderer)
    val thermal = ThermalPrinter(context, renderer)

    suspend fun connectRouter(router: Router) {
        settings.setSelectedRouter(router.id)
        connection.connect(router)
    }

    suspend fun connectSelected() {
        val id = settings.settings.first().selectedRouterId
        routers.get(id)?.let { connection.connect(it) }
    }
}
