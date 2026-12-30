package com.genealogie.webtrees

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Encrypts the password and the API secret with a key that never leaves the Android key store
object SecretCipher {

    private const val KEY_STORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "webtrees_secrets"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    // The key store is slow and every screen reads the credentials
    private val decrypted = ConcurrentHashMap<String, String>()

    // null if the key store of the phone does not work
    fun encrypt(text: String): String? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.iv + cipher.doFinal(text.toByteArray())
        Base64.encodeToString(data, Base64.NO_WRAP).also { decrypted[it] = text }
    } catch (e: Exception) {
        Log.e("SecretCipher", "encrypt: $e")
        null
    }

    // null if the key is lost, for example when the data was copied to another phone
    fun decrypt(value: String): String? = decrypted[value] ?: try {
        val data = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
        }
        String(cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)).also { decrypted[value] = it }
    } catch (e: Exception) {
        Log.e("SecretCipher", "decrypt: $e")
        null
    }

    fun forget() = decrypted.clear()

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEY_STORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEY_STORE).run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, purposes)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
            generateKey()
        }
    }
}
