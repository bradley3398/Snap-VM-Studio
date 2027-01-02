package com.ruralerides.snapvm.engine

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores optional Windows/Linux VM unlock PINs and user AI override keys encrypted
 * strictly inside the Android Hardware Keystore (`AES/GCM/NoPadding`).
 * Zero secrets are ever written to plaintext prefs or logcat.
 */
object SnapBiometricUnlockManager {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "snapvm_studio_keystore_aes_v1"
    private const val PREFS_NAME = "snapvm_keystore_blobs"
    private const val GCM_TAG_BITS = 128

    fun isBiometricAvailable(context: Context): Boolean {
        val bm = BiometricManager.from(context)
        val res = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        return res == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun storeSecret(context: Context, slotKey: String, plaintext: CharArray): Boolean {
        return try {
            val secretKey = getOrCreateKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val bytes = String(plaintext).toByteArray(Charsets.UTF_8)
            val encrypted = cipher.doFinal(bytes)
            bytes.fill(0)
            val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString("${slotKey}_iv", ivB64)
                .putString("${slotKey}_ct", ctB64)
                .apply()
            true
        } catch (_: Throwable) {
            false
        } finally {
            plaintext.fill('\u0000')
        }
    }

    fun loadSecret(context: Context, slotKey: String): CharArray? {
        return try {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val ivB64 = sp.getString("${slotKey}_iv", null) ?: return null
            val ctB64 = sp.getString("${slotKey}_ct", null) ?: return null
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val ct = Base64.decode(ctB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = cipher.doFinal(ct)
            val chars = String(plainBytes, Charsets.UTF_8).toCharArray()
            plainBytes.fill(0)
            chars
        } catch (_: Throwable) {
            null
        }
    }

    fun clearSecret(context: Context, slotKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove("${slotKey}_iv")
            .remove("${slotKey}_ct")
            .apply()
    }

    fun promptAndUnlockVm(
        activity: FragmentActivity,
        slotKey: String,
        onPinReady: (CharArray) -> Unit,
        onError: (String) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val pin = loadSecret(activity, slotKey)
                    if (pin == null || pin.isEmpty()) {
                        onError("No VM unlock PIN saved for this slot.")
                        return
                    }
                    try {
                        onPinReady(pin)
                    } finally {
                        pin.fill('\u0000')
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError(errString.toString())
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock VM with Biometrics")
            .setSubtitle("Decrypts your Keystore-protected PIN and types it into the guest")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        prompt.authenticate(info)
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }
}
