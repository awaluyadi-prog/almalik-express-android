package com.almalikexpress.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.almalikexpress.data.LocalDatabase

/**
 * Reads notification text on-device only. No notification content is uploaded.
 * Currently supports the verified Shلن incoming-transfer message format.
 */
class BankNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        val notification = sbn?.notification ?: return
        val extras = notification.extras ?: return

        val parts = mutableListOf<String>()
        listOf(
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_INFO_TEXT
        ).forEach { key ->
            extras.getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() }?.let(parts::add)
        }
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
            line?.toString()?.takeIf { it.isNotBlank() }?.let(parts::add)
        }
        val message = parts.distinct().joinToString("\n")
        val parsed = ShellanNotificationParser.parse(message) ?: return

        val note = buildString {
            append("المستلم: ").append(parsed.recipient.ifBlank { "غير محدد" })
            append(" | رقم المحفظة: ").append(parsed.walletPhone.ifBlank { "غير محدد" })
            append("\nالمرسل: ").append(parsed.sender.ifBlank { "غير محدد" })
            append("\nمصدر التسجيل: إشعار محفظة شلن")
            append("\nنص الإشعار الأصلي:\n").append(parsed.originalText)
        }

        runCatching {
            LocalDatabase(applicationContext).addIncomingNotification(
                person = parsed.sender.ifBlank { parsed.recipient },
                amount = parsed.amount,
                currency = "YER",
                reference = parsed.reference,
                createdAt = parsed.createdAt,
                note = note
            )
        }
    }
}
