package com.mikrotik.manager.data.settings

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

data class AppSettings(
    val theme: String = "system",          // system | light | dark
    val language: String = "system",       // system | ar | en
    val biometricLock: Boolean = false,
    val alerts: Boolean = false,
    val selectedRouterId: Long = 0,
    val thermalWidth: Int = 58,            // 58 | 80 (mm)
    val printerAddress: String = "",
    val lastTemplateId: Long = 0
)

class SettingsRepository(private val context: Context) {
    private object K {
        val THEME = stringPreferencesKey("theme")
        val LANG = stringPreferencesKey("lang")
        val BIO = booleanPreferencesKey("biometric")
        val ALERTS = booleanPreferencesKey("alerts")
        val ROUTER = longPreferencesKey("router")
        val THERMAL = intPreferencesKey("thermal")
        val PRINTER = stringPreferencesKey("printer")
        val TEMPLATE = longPreferencesKey("template")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            theme = p[K.THEME] ?: "system",
            language = p[K.LANG] ?: "system",
            biometricLock = p[K.BIO] ?: false,
            alerts = p[K.ALERTS] ?: false,
            selectedRouterId = p[K.ROUTER] ?: 0,
            thermalWidth = p[K.THERMAL] ?: 58,
            printerAddress = p[K.PRINTER] ?: "",
            lastTemplateId = p[K.TEMPLATE] ?: 0
        )
    }

    suspend fun setTheme(v: String) = edit { it[K.THEME] = v }
    suspend fun setLanguage(v: String) = edit { it[K.LANG] = v }
    suspend fun setBiometric(v: Boolean) = edit { it[K.BIO] = v }
    suspend fun setAlerts(v: Boolean) = edit { it[K.ALERTS] = v }
    suspend fun setSelectedRouter(v: Long) = edit { it[K.ROUTER] = v }
    suspend fun setThermalWidth(v: Int) = edit { it[K.THERMAL] = v }
    suspend fun setPrinter(v: String) = edit { it[K.PRINTER] = v }
    suspend fun setLastTemplate(v: Long) = edit { it[K.TEMPLATE] = v }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }
}
