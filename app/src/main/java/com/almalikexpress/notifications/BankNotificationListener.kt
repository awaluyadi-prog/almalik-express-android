package com.almalikexpress.notifications

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.almalikexpress.data.LocalDatabase

/** Reads supported transfer notifications locally on this device only. */
class BankNotificationListener : NotificationListenerService() {
    private inline fun <T> withLocalDatabase(block: (LocalDatabase) -> T): T {
        val db = LocalDatabase(applicationContext)
        return try { block(db) } finally { db.close() }
    }
    override fun onListenerConnected() {
        super.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        // Ask Android to reconnect this listener if the system temporarily disconnects it.
        NotificationListenerService.requestRebind(
            ComponentName(this, BankNotificationListener::class.java)
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        val notification = sbn?.notification ?: return
        val extras = notification.extras ?: return
        val packageName = sbn.packageName.orEmpty()
        val isWhatsApp = packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b"
        val parts = linkedSetOf<String>()

        // Read one WhatsApp message only. MessagingStyle may expose older conversation
        // history alongside the current alert; combining those entries can mix transactions.
        if (isWhatsApp) {
            val visibleText = sequenceOf(
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
                extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ).firstOrNull { !it.isNullOrBlank() }
            val latestMessagingText = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                ?.lastOrNull()
                ?.let { (it as? android.os.Bundle)?.getCharSequence("text")?.toString() }
            (visibleText ?: latestMessagingText)
                ?.takeIf { it.isNotBlank() }
                ?.let(parts::add)
        } else {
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
        }

        val message = parts.joinToString("\n")
        if (packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b") {
            val parsed = WhatsAppTransferParser.parse(message) ?: return
            val note = buildString {
                append("مصدر الرسالة: واتساب")
                if (parsed.sender.isNotBlank()) append("\nالمرسل: ").append(parsed.sender)
                if (parsed.reference.isBlank()) append("\nرقم المرجع غير ظاهر؛ يلزم استكماله يدوياً.")
                if (parsed.dateMissing) append("\nتاريخ العملية غير ظاهر؛ يلزم التحقق اليدوي.")
                append("\nيرجى مراجعة بيانات الرسالة قبل التسليم.")
                append("\nنص الرسالة الأصلي:\n").append(parsed.originalText)
            }
            runCatching {
                withLocalDatabase { db -> db.addIncomingNotification(
                    person = parsed.sender.ifBlank { "غير محدد" },
                    amount = parsed.amount,
                    currency = parsed.currency,
                    reference = parsed.reference,
                    createdAt = parsed.createdAt,
                    note = note,
                    source = "واتساب",
                    requiresReview = parsed.reference.isBlank() || parsed.sender.isBlank() || parsed.dateMissing,
                    allowFuzzyCrossSourceMatch = !parsed.dateMissing && parsed.sender.isNotBlank()
                ) }
            }
            return
        }

        val shellan = ShellanNotificationParser.parse(message)
        if (shellan != null) {
            val note = buildString {
                append("المستلم: ").append(shellan.recipient.ifBlank { "غير محدد" })
                append(" | رقم المحفظة: ").append(shellan.walletPhone.ifBlank { "غير محدد" })
                append("\nالمرسل: ").append(shellan.sender.ifBlank { "غير محدد" })
                if (shellan.dateMissing) append("\nتاريخ الإشعار غير مكتمل أو غير صالح؛ يلزم التحقق اليدوي.")
                if (shellan.reference.isBlank()) append("\nرقم المرجع غير موجود في الإشعار؛ يلزم استكماله.")
                append("\nنص الإشعار الأصلي:\n").append(shellan.originalText)
            }
            runCatching {
                withLocalDatabase { db -> db.addIncomingNotification(
                    person = shellan.sender.ifBlank { shellan.recipient },
                    amount = shellan.amount,
                    currency = "YER",
                    reference = shellan.reference,
                    createdAt = shellan.createdAt,
                    note = note,
                    source = "محفظة شلن",
                    requiresReview = shellan.dateMissing,
                    allowFuzzyCrossSourceMatch = !shellan.dateMissing && shellan.sender.isNotBlank()
                ) }
            }
            return
        }


        val kuraimi = KuraimiNotificationParser.parse(message)
        if (kuraimi != null) {
            val kuraimiNote = buildString {
                append("المستلم: ").append(kuraimi.recipient.ifBlank { "غير محدد" })
                append("\nرقم الحساب/المحفظة: ").append(kuraimi.account.ifBlank { "غير مكتمل في الإشعار" })
                append("\nالغرض: ").append(kuraimi.purpose.ifBlank { "غير مذكور" })
                if (kuraimi.dateMissing) append("\nتاريخ الإشعار غير مكتمل أو غير صالح؛ يلزم التحقق اليدوي.")
                if (kuraimi.reference.isBlank()) append("\nرقم المرجع غير موجود في الإشعار؛ يلزم استكماله.")
                append("\nنص الإشعار الأصلي:\n").append(kuraimi.originalText)
            }
            runCatching {
                withLocalDatabase { db -> db.addIncomingNotification(
                    person = kuraimi.sender.ifBlank { kuraimi.recipient },
                    amount = kuraimi.amount,
                    currency = kuraimi.currency,
                    reference = kuraimi.reference,
                    createdAt = kuraimi.createdAt,
                    note = kuraimiNote,
                    source = "بنك الكريمي",
                    requiresReview = kuraimi.dateMissing || kuraimi.reference.isBlank(),
                    allowFuzzyCrossSourceMatch = !kuraimi.dateMissing && kuraimi.sender.isNotBlank()
                ) }
            }
            return
        }

        val sharq = SharqNotificationParser.parse(message) ?: return
        val sharqNote = buildString {
            append("المستلم: ").append(sharq.recipient.ifBlank { "غير محدد" })
            append("\nالمرسل: ").append(sharq.sender.ifBlank { "غير محدد" })
            append("\nالخدمة: ").append(sharq.service)
            if (sharq.dateMissing) append("\nتاريخ الإشعار غير مكتمل أو غير صالح؛ يلزم التحقق اليدوي.")
            if (sharq.reference.isBlank()) append("\nرقم المرجع غير موجود في الإشعار؛ يلزم استكماله.")
            append("\nنص الإشعار الأصلي:\n").append(sharq.originalText)
        }
        runCatching {
            withLocalDatabase { db -> db.addIncomingNotification(
                person = sharq.sender.ifBlank { sharq.recipient },
                amount = sharq.amount,
                currency = sharq.currency,
                reference = sharq.reference,
                createdAt = sharq.createdAt,
                note = sharqNote,
                source = "بنك الشرق اليمني",
                requiresReview = sharq.dateMissing || sharq.reference.isBlank(),
                allowFuzzyCrossSourceMatch = !sharq.dateMissing && sharq.sender.isNotBlank()
            ) }
        }
    }
}
