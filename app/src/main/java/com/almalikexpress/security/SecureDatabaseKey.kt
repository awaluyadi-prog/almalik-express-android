package com.almalikexpress.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps a random database passphrase encrypted by an Android Keystore AES key.
 * The raw database key is never written to preferences or source code.
 */
object SecureDatabaseKey {
    private const val PREFS = "almalik_database_key"
    private const val VALUE_KEY = "wrapped_database_key"
    private const val ALIAS = "almalik_database_wrapping_key_v1"
    private const val DATABASE_FILE = "almalik_express_secure.db"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Synchronized
    fun getOrCreate(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wrapped = prefs.getString(VALUE_KEY, null)
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existingKey = store.getKey(ALIAS, null) as? SecretKey

        if (wrapped != null) {
            val key = existingKey ?: throw IllegalStateException(
                "مفتاح تشفير قاعدة البيانات غير متاح على هذا الجهاز. أوقفنا فتح البيانات لحمايتها."
            )
            val parts = wrapped.split(":")
            require(parts.size == 2) { "بيانات مفتاح قاعدة البيانات غير صالحة." }
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val raw = cipher.doFinal(ciphertext)
            return raw.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        val secureDb = context.getDatabasePath(DATABASE_FILE)
        if (existingKey != null || secureDb.exists()) {
            throw IllegalStateException(
                "تعذر العثور على مفتاح قاعدة البيانات المحفوظ. لم ننشئ مفتاحاً جديداً حتى لا نفقد إمكانية فتح البيانات الحالية."
            )
        }

        val wrappingKey = generateWrappingKey()
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
        val encrypted = cipher.doFinal(raw)
        val encoded = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        check(prefs.edit().putString(VALUE_KEY, encoded).commit()) {
            "تعذر حفظ مفتاح قاعدة البيانات بأمان."
        }
        return raw.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun generateWrappingKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
