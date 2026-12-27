package com.almalikexpress.security

import android.content.Context

/** Stores the merchant's optional contact details locally on this device only. */
object MerchantProfileStore {
    private const val PREFS = "almalik_merchant_profile"

    fun name(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("name", "").orEmpty()

    fun phone(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("phone", "").orEmpty()

    fun email(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("email", "").orEmpty()

    fun isConfigured(context: Context): Boolean = name(context).isNotBlank()

    fun save(context: Context, name: String, phone: String, email: String): Boolean {
        if (name.isBlank()) return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("name", name.trim())
            .putString("phone", phone.trim())
            .putString("email", email.trim())
            .commit()
    }
}
