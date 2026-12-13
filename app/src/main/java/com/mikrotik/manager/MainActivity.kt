package com.mikrotik.manager

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mikrotik.manager.ui.common.LocalContainer
import com.mikrotik.manager.ui.common.tr
import com.mikrotik.manager.ui.screens.AppRoot
import com.mikrotik.manager.ui.theme.MikroTikTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class MainActivity : AppCompatActivity() {

    private var unlocked by mutableStateOf(true)
    private var lockEnabled = false
    private var stoppedAt = 0L
    private var prompting = false

    private val authenticators =
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as App).container
        refreshLockSetting()
        unlocked = !lockEnabled

        setContent {
            MikroTikTheme {
                CompositionLocalProvider(LocalContainer provides container) {
                    if (unlocked) {
                        AppRoot(container)
                    } else {
                        LockedScreen(onUnlock = ::authenticate)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        refreshLockSetting()
        // re-lock only after 30 s away, so share sheets / pickers don't trigger the prompt
        if (lockEnabled && unlocked && stoppedAt != 0L && SystemClock.elapsedRealtime() - stoppedAt > 30_000) {
            unlocked = false
        }
        if (!lockEnabled) unlocked = true
        if (!unlocked) authenticate()
    }

    override fun onStop() {
        super.onStop()
        stoppedAt = SystemClock.elapsedRealtime()
    }

    private fun refreshLockSetting() {
        val app = application as App
        lockEnabled = runBlocking { app.container.settings.settings.first().biometricLock }
    }

    private fun authenticate() {
        if (prompting) return
        val can = BiometricManager.from(this).canAuthenticate(authenticators)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {   // nothing enrolled: do not lock the user out
            unlocked = true
            return
        }
        prompting = true
        val prompt = BiometricPrompt(
            this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompting = false
                    unlocked = true
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    prompting = false
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(if (isArabicLocale()) "فتح التطبيق" else "Unlock MikroTik Manager")
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(info)
    }

    private fun isArabicLocale() = resources.configuration.locales[0].language == "ar"
}

@androidx.compose.runtime.Composable
private fun LockedScreen(onUnlock: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(tr("App locked", "التطبيق مقفل"), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onUnlock) { Text(tr("Unlock", "فتح")) }
        }
    }
}
