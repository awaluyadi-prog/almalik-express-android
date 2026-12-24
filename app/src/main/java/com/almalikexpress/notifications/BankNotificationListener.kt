package com.almalikexpress.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.almalikexpress.data.LocalDatabase

/** Reads supported transfer notifications locally on this device only. */
class BankNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        val extras = sbn?.notification?.extras ?: return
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

        val shellan = ShellanNotificationParser.parse(message)
        if (shellan != null) {
            val note = buildString {
                append("المستلم: ").append(shellan.recipient.ifBlank { "غير محدد" })
                append(" | رقم المحفظة: ").append(shellan.walletPhone.ifBlank { "غير محدد" })
                append("\nالمرسل: ").append(shellan.sender.ifBlank { "غير محدد" })
                append("\nنص الإشعار الأصلي:\n").append(shellan.originalText)
            }
            runCatching {
                LocalDatabase(applicationContext).addIncomingNotification(
                    person = shellan.sender.ifBlank { shellan.recipient },
                    amount = shellan.amount,
                    currency = "YER",
                    reference = shellan.reference,
                    createdAt = shellan.createdAt,
                    note = note,
                    source = "محفظة شلن - بنك القطيبي"
                )
            }
            return
        }

        val sharq = SharqNotificationParser.parse(message) ?: return
        val sharqNote = buildString {
            append("المستلم: ").append(sharq.recipient.ifBlank { "غير محدد" })
            append("\nالمرسل: ").append(sharq.sender.ifBlank { "غير محدد" })
            append("\nالخدمة: ").append(sharq.service)
            append("\nنص الإشعار الأصلي:\n").append(sharq.originalText)
        }
        runCatching {
            LocalDatabase(applicationContext).addIncomingNotification(
                person = sharq.sender.ifBlank { sharq.recipient },
                amount = sharq.amount,
                currency = sharq.currency,
                reference = sharq.reference,
                createdAt = sharq.createdAt,
                note = sharqNote,
                source = "بنك الشرق اليمني"
            )
        }
    }
}
