package com.almalikexpress.security

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PinStore {
    private const val PREFS = "almalik_local_security"
    private const val SALT_KEY = "pin_salt"
    private const val HASH_KEY = "pin_hash"
    private const val ITERATIONS = 120_000
    private const val KEY_LENGTH = 256

    fun isConfigured(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(HASH_KEY)

    fun save(context: Context, pin: String) {
        require(pin.length == 6 && pin.all { it.isDigit() })
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derive(pin, salt)
        check(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(SALT_KEY, salt.toHex())
                .putString(HASH_KEY, hash.toHex())
                .commit()
        ) { "تعذر حفظ رمز الحماية على هذا الجهاز." }
    }

    fun verify(context: Context, pin: String): Boolean {
        if (pin.length != 6 || !pin.all { it.isDigit() }) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = prefs.getString(SALT_KEY, null)?.hexToBytes() ?: return false
        val expected = prefs.getString(HASH_KEY, null)?.hexToBytes() ?: return false
        return MessageDigest.isEqual(expected, derive(pin, salt))
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_LENGTH)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    private fun String.hexToBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
