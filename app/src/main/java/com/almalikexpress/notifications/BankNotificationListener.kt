package com.almalikexpress.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.almalikexpress.data.LocalDatabase
import java.security.MessageDigest

/** Reads supported transfer notifications locally on this device only. */
class BankNotificationListener : NotificationListenerService() {
    private inline fun <T> withLocalDatabase(block: (LocalDatabase) -> T): T {
        val db = LocalDatabase(applicationContext)
        return try { block(db) } finally { db.close() }
    }
    private fun saveUnparsedIfFinancial(raw: String, packageName: String, receivedAt: Long) {
        val normalized = raw.lowercase()
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace(Regex("\\s+"), " ").trim()
        val source = when {
            packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b" -> "واتساب"
            normalized.contains("شلن") || normalized.contains("القطيبي") -> "محفظة شلن"
            normalized.contains("بنك الشرق") || normalized.contains("الشرق اليمني") ||
                normalized.contains("الشرق موبايلي") || normalized.contains("ثواني كاش") ||
                Regex("\\bsyb\\b").containsMatchIn(normalized) -> "بنك الشرق اليمني"
            normalized.contains("بنك الكريمي") || normalized.contains("الكريمي") ||
                normalized.contains("كريمي جوال") || normalized.contains("ام فلوس") -> "بنك الكريمي"
            normalized.contains("ايزي كاش") || normalized.contains("easy cash") ||
                normalized.contains("easycash") -> "إيزي كاش"
            normalized.contains("haseb") || normalized.contains("حاسب بايمنت") -> "Haseb Payment"
            else -> return
        }
        if (normalized.contains("شلن مشتريات") && normalized.contains("ايداع")) return
        val financial = Regex("[0-9٠-٩۰-۹]").containsMatchIn(normalized) ||
            listOf("حوالة", "تحويل", "ايداع", "اضافة", "مبلغ", "شراء", "مشتريات",
                "خصم", "سداد", "دفع", "سحب", "deposit", "transfer", "payment", "purchase")
                .any { normalized.contains(it) }
        if (!financial) return
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest("$packageName|$normalized".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        runCatching {
            withLocalDatabase { db -> db.saveUnparsedNotification(
                source = source,
                rawText = raw,
                receivedAt = receivedAt,
                fingerprint = fingerprint,
                reason = "إشعار مالي غير مكتمل أو بصيغة غير معروفة؛ لم يُسجل كحوالة حتى لا يُخمن المبلغ أو الاتجاه أو العملة."
            ) }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        val extras = sbn?.notification?.extras ?: return
        val packageName = sbn.packageName.orEmpty()
        val isWhatsApp = packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b"
        // SMS is never a ledger source. WhatsApp remains explicitly permitted.
        if (!isWhatsApp) {
            val defaultSmsPackage = runCatching {
                android.provider.Telephony.Sms.getDefaultSmsPackage(this)
            }.getOrNull()
            val smsCapablePackages = runCatching {
                packageManager.queryIntentActivities(
                    android.content.Intent(
                        android.content.Intent.ACTION_SENDTO,
                        android.net.Uri.parse("smsto:")
                    ),
                    android.content.pm.PackageManager.MATCH_ALL
                ).mapTo(mutableSetOf()) { it.activityInfo.packageName }
            }.getOrDefault(emptySet())
            val applicationLabel = runCatching {
                packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(packageName, 0)
                ).toString()
            }.getOrDefault("")
            if (NotificationSourceFilter.isSmsSource(
                    packageName, applicationLabel, defaultSmsPackage, smsCapablePackages
                )) return
        }
        // MessagingStyle can contain conversation history. Process only the newest message;
        // never concatenate older messages, which could create a false amount/reference pair.
        val newestWhatsAppMessage = if (isWhatsApp) runCatching {
            Notification.MessagingStyle.Message.getMessagesFromBundleArray(
                extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            ).lastOrNull()?.text?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } else null
        val parts = mutableListOf<String>()
        if (!isWhatsApp) {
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
        val message = newestWhatsAppMessage ?: if (isWhatsApp) {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        } else {
            parts.distinct().joinToString("\n")
        }
        if (isWhatsApp) {
            val parsed = WhatsAppTransferParser.parse(message) ?: run {
                saveUnparsedIfFinancial(message, packageName, sbn?.postTime ?: System.currentTimeMillis())
                return
            }
            val note = buildString {
                append("مصدر الرسالة: واتساب")
                if (parsed.sender.isNotBlank()) append("\nالطرف الآخر: ").append(parsed.sender)
                if (parsed.reference.isBlank()) append("\nرقم المرجع غير ظاهر؛ يلزم استكماله يدوياً.")
                if (parsed.dateMissing) append("\nتاريخ أو وقت العملية غير ظاهر؛ يلزم التحقق اليدوي.")
                append("\nيرجى مراجعة بيانات الرسالة قبل التسليم.")
                append("\nنص الرسالة الأصلي:\\n").append(parsed.originalText)
            }
            runCatching {
                withLocalDatabase { db -> db.addIncomingNotification(
                    person = parsed.sender.ifBlank { "غير محدد" },
                    amount = parsed.amount,
                    currency = parsed.currency,
                    reference = parsed.reference,
                    createdAt = if (parsed.dateMissing) (sbn?.postTime ?: System.currentTimeMillis()) else parsed.createdAt,
                    note = note,
                    source = "واتساب",
                    requiresReview = parsed.dateMissing || parsed.reference.isBlank() || parsed.sender.isBlank(),
                    direction = parsed.direction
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
                    currency = shellan.currency,
                    reference = shellan.reference,
                    createdAt = if (shellan.dateMissing) (sbn?.postTime ?: System.currentTimeMillis()) else shellan.createdAt,
                    note = note,
                    source = "محفظة شلن",
                    requiresReview = shellan.dateMissing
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
                    createdAt = if (kuraimi.dateMissing) (sbn?.postTime ?: System.currentTimeMillis()) else kuraimi.createdAt,
                    note = kuraimiNote,
                    source = "بنك الكريمي",
                    requiresReview = kuraimi.dateMissing || kuraimi.reference.isBlank()
                ) }
            }
            return
        }

        val sharq = SharqNotificationParser.parse(message)
        if (sharq == null) {
            val generic = BankFinancialNotificationParser.parse(message) ?: run {
                saveUnparsedIfFinancial(message, packageName, sbn?.postTime ?: System.currentTimeMillis())
                return
            }
            val genericNote = buildString {
                append("نوع العملية: ").append(generic.direction)
                append("\nالطرف الآخر: ").append(generic.party.ifBlank { "غير محدد" })
                if (generic.reference.isBlank()) append("\nرقم المرجع غير ظاهر؛ يلزم استكماله يدوياً.")
                if (generic.dateMissing) append("\nتاريخ العملية غير مكتمل أو غير صالح؛ يلزم التحقق اليدوي.")
                if (generic.party.isBlank()) append("\nاسم الطرف الآخر غير ظاهر؛ يلزم استكماله يدوياً.")
                append("\nنص الإشعار الأصلي:\n").append(generic.originalText)
            }
            runCatching {
                withLocalDatabase { db -> db.addIncomingNotification(
                    person = generic.party.ifBlank { "غير محدد" },
                    amount = generic.amount,
                    currency = generic.currency,
                    reference = generic.reference,
                    createdAt = if (generic.dateMissing) (sbn?.postTime ?: System.currentTimeMillis()) else generic.createdAt,
                    note = genericNote,
                    source = generic.source,
                    requiresReview = generic.dateMissing || generic.reference.isBlank() || generic.party.isBlank(),
                    direction = generic.direction
                ) }
            }
            return
        }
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
                createdAt = if (sharq.dateMissing) (sbn?.postTime ?: System.currentTimeMillis()) else sharq.createdAt,
                note = sharqNote,
                source = "بنك الشرق اليمني",
                requiresReview = sharq.dateMissing || sharq.reference.isBlank()
            ) }
        }
    }
}
