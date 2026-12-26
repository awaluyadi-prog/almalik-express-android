package com.almalikexpress.notifications

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.almalikexpress.data.UnparsedNotification
import com.almalikexpress.data.LocalDatabase
import java.security.MessageDigest

/** Reads supported financial notifications locally on this device only. */
private data class WhatsAppNotificationContent(
    val text: String,
    val conversationKey: String,
    val senderKey: String
)

class BankNotificationListener : NotificationListenerService() {
    private inline fun <T> withLocalDatabase(block: (LocalDatabase) -> T): T {
        val db = LocalDatabase(applicationContext)
        return try { block(db) } finally { db.close() }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        NotificationListenerService.requestRebind(
            ComponentName(this, BankNotificationListener::class.java)
        )
    }

    private fun fingerprint(sourcePackage: String, raw: String): String {
        val normalized = raw.lowercase()
            .replace(Regex("\\s+"), " ")
            .trim()
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("$sourcePackage|$normalized".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun normalizedFinancialText(raw: String): String =
        raw.lowercase()
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace(Regex("\\s+"), " ")

    private fun looksLikeFinancialAlert(raw: String): Boolean {
        val text = normalizedFinancialText(raw)
        if (text.contains("شلن مشتريات") && text.contains("ايداع")) return false
        val hasCurrencyAmount = Regex(
            """[0-9٠-٩۰-۹][0-9٠-٩۰-۹,٬]*(?:[٫.][0-9٠-٩۰-۹]{1,2})?\s*(?:ريال|ر\.ي|ر\.س|دولار|SAR|YER|USD)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(text)
        return hasCurrencyAmount || listOf(
            "حوالة", "تحويل", "ايداع", "اضافة", "اضيف", "مبلغ", "شراء",
            "مشتريات", "خصم", "سداد", "دفع", "سحب", "رصيد", "deposit", "withdrawal", "withdraw",
            "transfer", "purchase", "payment", "credited", "debited"
        ).any { text.contains(it) }
    }

    private fun bankSourceFromText(raw: String): String? {
        val text = normalizedFinancialText(raw)
        return when {
            text.contains("شلن") || text.contains("القطيبي") -> "محفظة شلن"
            text.contains("بنك الشرق") || text.contains("الشرق اليمني") || text.contains("الشرق موبايلي") ||
                text.contains("ثواني كاش") || Regex("\\bsyb\\b").containsMatchIn(text) ->
                "بنك الشرق اليمني"
            text.contains("بنك الكريمي") || text.contains("الكريمي") || text.contains("كريمي جوال") ||
                text.contains("ام فلوس") -> "بنك الكريمي"
            text.contains("ايزي كاش") || text.contains("easy cash") || text.contains("easycash") -> "إيزي كاش"
            text.contains("haseb payment") || text.contains("haseb") || text.contains("حاسب بايمنت") -> "Haseb Payment"
            else -> null
        }
    }

    private fun whatsappBody(notification: Notification): WhatsAppNotificationContent {
        val extras = notification.extras
            ?: return WhatsAppNotificationContent("", "", "")
        fun isSummary(value: String): Boolean {
            val lower = value.lowercase()
            return lower.contains("new messages") || lower.contains("رسائل جديدة") ||
                Regex("""^\s*[0-9٠-٩]+\s+(?:messages?|رسائل)""").containsMatchIn(lower)
        }
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val conversationKey = conversationTitle.takeIf {
            it.isNotBlank() && !isSummary(it) &&
                !it.equals("WhatsApp", true) && !it.equals("WhatsApp Business", true)
        }.orEmpty()
        val candidates = listOf(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        ).filter { it.isNotBlank() }
        val visible = candidates.firstOrNull { !isSummary(it) } ?: candidates.firstOrNull().orEmpty()

        val messages = runCatching {
            androidx.core.app.NotificationCompat.MessagingStyle
                .extractMessagingStyleFromNotification(notification)?.messages
        }.getOrNull().orEmpty()
        val latest = messages.maxByOrNull { it.timestamp }
        fun senderOf(message: androidx.core.app.NotificationCompat.MessagingStyle.Message): String =
            message.person?.name?.toString().orEmpty().ifBlank { message.sender?.toString().orEmpty() }
        val senderKey = latest?.let(::senderOf).orEmpty()

        val visibleParsed = WhatsAppTransferParser.parse(visible)
        if (visibleParsed != null &&
            visibleParsed.reference.isNotBlank() && visibleParsed.sender.isNotBlank()) {
            return WhatsAppNotificationContent(visible, conversationKey, senderKey)
        }

        // Assemble only a short, same-sender tail from this notification.
        if (latest != null && senderKey.isNotBlank()) {
            val fragments = messages
                .filter {
                    senderOf(it) == senderKey &&
                        kotlin.math.abs(it.timestamp - latest.timestamp) <= 90_000L
                }
                .sortedBy { it.timestamp }
                .takeLast(4)
                .mapNotNull { it.text?.toString()?.takeIf(String::isNotBlank) }
            if (WhatsAppTransferParser.parseFragments(fragments) != null) {
                return WhatsAppNotificationContent(
                    fragments.joinToString(" "), conversationKey, senderKey
                )
            }
        }
        val fallback = if (visible.isBlank() || isSummary(visible)) {
            latest?.text?.toString().orEmpty()
        } else visible
        return WhatsAppNotificationContent(fallback, conversationKey, senderKey)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        val notification = sbn?.notification ?: return
        val extras = notification.extras ?: return
        val packageName = sbn.packageName.orEmpty()
        val isWhatsApp = packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b"

        if (isWhatsApp) {
            val content = whatsappBody(notification)
            var message = content.text.takeIf { it.isNotBlank() } ?: return
            var parsed = WhatsAppTransferParser.parse(message)
            var whatsappFingerprint = fingerprint(packageName, "${content.conversationKey}|${content.senderKey}|$message")
            var priorFragments = emptyList<UnparsedNotification>()
            var hasRecentFragments = false

            if (parsed == null || parsed.reference.isBlank() || parsed.sender.isBlank()) {
                val recent = runCatching {
                    withLocalDatabase { db ->
                        db.listRecentWhatsAppFragments(
                            content.conversationKey, content.senderKey, sbn.postTime
                        )
                    }
                }.getOrDefault(emptyList())
                hasRecentFragments = recent.isNotEmpty()
                if (recent.isNotEmpty()) {
                    val combinedParts = recent.map { it.rawText } + message
                    if (WhatsAppTransferParser.parseFragments(combinedParts) != null) {
                        val combinedMessage = combinedParts.joinToString(" ")
                        val combinedParsed = WhatsAppTransferParser.parse(combinedMessage)
                        if (combinedParsed != null &&
                            combinedParsed.reference.isNotBlank() &&
                            combinedParsed.sender.isNotBlank()) {
                            message = combinedMessage
                            parsed = combinedParsed
                            priorFragments = recent
                            whatsappFingerprint = fingerprint(
                                packageName, "${content.conversationKey}|${content.senderKey}|$message"
                            )
                        }
                    }
                }
            }

            if (parsed == null || parsed.reference.isBlank() || parsed.sender.isBlank()) {
                if (looksLikeFinancialAlert(message) || hasRecentFragments) {
                    val reason = when {
                        parsed == null -> "تعذر استخراج عملية مالية مكتملة بثقة؛ حُفظ النص للمراجعة."
                        parsed.reference.isBlank() -> "المبلغ والاتجاه معروفان لكن رقم المرجع غير ظاهر؛ حُفظت الرسالة حتى تكتمل أو تُراجع يدوياً."
                        else -> "اسم الطرف الآخر غير ظاهر؛ حُفظت الرسالة حتى تكتمل أو تُراجع يدوياً."
                    }
                    runCatching {
                        withLocalDatabase { db -> db.saveUnparsedNotification(
                            source = "واتساب",
                            rawText = message,
                            receivedAt = sbn.postTime,
                            fingerprint = whatsappFingerprint,
                            reason = reason,
                            conversationKey = content.conversationKey,
                            senderKey = content.senderKey
                        ) }
                    }
                }
                return
            }
            val transaction = parsed ?: return
            val note = buildString {
                append("مصدر الرسالة: واتساب")
                if (transaction.sender.isNotBlank()) append("\nالطرف الآخر: ").append(transaction.sender)
                if (transaction.reference.isBlank()) append("\nرقم المرجع غير ظاهر؛ يلزم استكماله يدوياً.")
                if (transaction.dateMissing) append("\nتاريخ العملية غير ظاهر؛ يلزم التحقق اليدوي.")
                append("\nالاتجاه المستخرج: ").append(transaction.direction)
                append("\nيرجى مراجعة بيانات الرسالة قبل التسليم.")
                append("\nنص الرسالة الأصلي:\n").append(transaction.originalText)
            }
            runCatching {
                withLocalDatabase { db ->
                    db.addIncomingNotification(
                        person = transaction.sender.ifBlank { "غير محدد" },
                        amount = transaction.amount,
                        currency = transaction.currency,
                        reference = transaction.reference,
                        createdAt = transaction.createdAt,
                        note = note,
                        source = "واتساب",
                        requiresReview = transaction.reference.isBlank() || transaction.sender.isBlank() || transaction.dateMissing,
                        allowFuzzyCrossSourceMatch = !transaction.dateMissing && transaction.sender.isNotBlank(),
                        direction = transaction.direction,
                        notificationFingerprint = whatsappFingerprint
                    )
                    db.deleteRelatedUnparsedNotifications("واتساب", message, sbn.postTime)
                    db.deleteUnparsedNotifications(priorFragments.map { it.id })
                }
            }
            return
        }

        val parts = linkedSetOf<String>()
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
        val message = parts.joinToString("\n")
        if (message.isBlank()) return
        val eventFingerprint = fingerprint(packageName, message)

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
                    createdAt = shellan.createdAt,
                    note = note,
                    source = "محفظة شلن",
                    requiresReview = shellan.dateMissing || shellan.reference.isBlank(),
                    allowFuzzyCrossSourceMatch = !shellan.dateMissing && shellan.sender.isNotBlank(),
                    notificationFingerprint = eventFingerprint
                ) }
            }
            return
        }

        val kuraimi = KuraimiNotificationParser.parse(message)
        if (kuraimi != null) {
            val note = buildString {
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
                    note = note,
                    source = "بنك الكريمي",
                    requiresReview = kuraimi.dateMissing || kuraimi.reference.isBlank(),
                    allowFuzzyCrossSourceMatch = !kuraimi.dateMissing && kuraimi.sender.isNotBlank(),
                    notificationFingerprint = eventFingerprint
                ) }
            }
            return
        }

        val genericBank = BankFinancialNotificationParser.parse(message)
        if (genericBank != null) {
            val note = buildString {
                append("نوع العملية: ").append(genericBank.direction)
                append("\nالطرف الآخر: ").append(genericBank.party.ifBlank { "غير محدد" })
                if (genericBank.reference.isBlank()) append("\nرقم المرجع غير ظاهر؛ يلزم استكماله يدوياً.")
                if (genericBank.dateMissing) append("\nتاريخ العملية غير مكتمل أو غير صالح؛ يلزم التحقق اليدوي.")
                append("\nنص الإشعار الأصلي:\n").append(genericBank.originalText)
            }
            runCatching {
                withLocalDatabase { db -> db.addIncomingNotification(
                    person = genericBank.party.ifBlank { "غير محدد" },
                    amount = genericBank.amount,
                    currency = genericBank.currency,
                    reference = genericBank.reference,
                    createdAt = genericBank.createdAt,
                    note = note,
                    source = genericBank.source,
                    requiresReview = genericBank.dateMissing || genericBank.reference.isBlank() || genericBank.party.isBlank(),
                    allowFuzzyCrossSourceMatch = false,
                    direction = genericBank.direction,
                    notificationFingerprint = eventFingerprint
                ) }
            }
            return
        }

        val sharq = SharqNotificationParser.parse(message)
        if (sharq == null) {
            val unresolvedSource = bankSourceFromText(message)
            if (unresolvedSource != null && looksLikeFinancialAlert(message)) {
                runCatching {
                    withLocalDatabase { db -> db.saveUnparsedNotification(
                        source = unresolvedSource,
                        rawText = message,
                        receivedAt = sbn.postTime,
                        fingerprint = eventFingerprint,
                        reason = "صيغة مالية غير مكتملة أو غير معروفة؛ حُفظ الإشعار للمراجعة بدلاً من تجاهله أو تخمين بياناته."
                    ) }
                }
            }
            return
        }
        val note = buildString {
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
                note = note,
                source = "بنك الشرق اليمني",
                requiresReview = sharq.dateMissing || sharq.reference.isBlank(),
                allowFuzzyCrossSourceMatch = !sharq.dateMissing && sharq.sender.isNotBlank(),
                notificationFingerprint = eventFingerprint
            ) }
        }
    }
}
