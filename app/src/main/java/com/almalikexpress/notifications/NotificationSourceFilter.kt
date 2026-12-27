package com.almalikexpress.notifications

/**
 * Identifies notification publishers that are SMS/MMS clients. These apps must never
 * contribute transaction records, even when an SMS contains a bank's original wording.
 */
object NotificationSourceFilter {
    private val knownSmsPackages = setOf(
        "com.google.android.apps.messaging",
        "com.android.messaging",
        "com.android.mms",
        "com.samsung.android.messaging",
        "com.miui.sms",
        "com.coloros.mms",
        "com.oneplus.mms",
        "com.microsoft.android.smsorganizer",
        "com.sonyericsson.conversations",
        "com.motorola.messaging",
        "com.lge.message",
        "com.htc.sense.mms"
    )
    private val smsIdentity = Regex(
        """(?i)(^|[._\\s-])(sms|mms|messaging|messages?)([._\\s-]|$)|رسائل|الرسائل|رسالة"""
    )

    fun isSmsSource(
        packageName: String,
        applicationLabel: String,
        defaultSmsPackage: String?,
        smsCapablePackages: Set<String> = emptySet()
    ): Boolean {
        if (packageName.isBlank()) return false
        if (packageName == defaultSmsPackage) return true
        if (packageName in knownSmsPackages || packageName in smsCapablePackages) return true
        return smsIdentity.containsMatchIn("$packageName $applicationLabel")
    }
}
