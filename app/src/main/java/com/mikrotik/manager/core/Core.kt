package com.mikrotik.manager.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.appcompat.app.AppCompatDelegate
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM with a key that never leaves the Android Keystore. */
class KeystoreCipher(private val alias: String = "mtm_router_key") {
    private val keyStore: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey {
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
    }

    fun decrypt(encoded: String): String {
        val all = Base64.decode(encoded, Base64.NO_WRAP)
        val iv = all.copyOfRange(0, 12)
        val ct = all.copyOfRange(12, all.size)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(c.doFinal(ct), Charsets.UTF_8)
    }
}

object Fmt {
    fun bytes(v: Long): String {
        if (v < 1024) return "$v B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var d = v.toDouble()
        var i = -1
        do { d /= 1024; i++ } while (d >= 1024 && i < units.lastIndex)
        return String.format(Locale.US, "%.1f %s", d, units[i])
    }

    fun bps(v: Long): String {
        if (v < 1000) return "$v bps"
        val units = arrayOf("Kbps", "Mbps", "Gbps")
        var d = v.toDouble()
        var i = -1
        do { d /= 1000; i++ } while (d >= 1000 && i < units.lastIndex)
        return String.format(Locale.US, "%.1f %s", d, units[i])
    }

    fun money(v: Double): String =
        if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.US, "%.2f", v)

    fun gb(bytes: Long): String =
        String.format(Locale.US, "%.1f GB", bytes / 1073741824.0)
}

/** True when the app UI language is Arabic (works outside of Compose too). */
fun isArabicNow(): Boolean {
    val app = AppCompatDelegate.getApplicationLocales()
    val lang = if (!app.isEmpty()) app[0]?.language else Locale.getDefault().language
    return lang == "ar"
}

fun errorText(e: Throwable): String =
    e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
