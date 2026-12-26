package com.almalikexpress.notifications

import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedWhatsAppTransfer(
    val sender: String,
    val amount: Double,
    val currency: String,
    val reference: String,
    val createdAt: Long,
    val originalText: String,
    val dateMissing: Boolean
)

/**
 * Accepts only explicit incoming-payment wording.
 * Generic words such as "transfer" or "payment" are intentionally insufficient:
 * they can describe money sent out as well as money received.
 */
object WhatsAppTransferParser {
    fun parse(raw: String): ParsedWhatsAppTransfer? {
        val text = normalize(raw)
        val lower = text.lowercase(Locale.ROOT)

        val outgoingHints = listOf(
            "تم ارسال", "تم إرسال", "ارسلت", "أرسلت", "قمت بالتحويل",
            "حوالة صادرة", "تحويل صادر", "تم خصم", "خصم من", "سحب مبلغ",
            "sent", "you sent", "outgoing", "debited"
        )
        if (outgoingHints.any { lower.contains(it.lowercase(Locale.ROOT)) }) return null

        val incomingHints = listOf(
            "تم استلام", "استلمت", "أستلمت", "وصلتك حوالة", "حوالة واردة",
            "تحويل وارد", "استلام قيمة مشتريات", "تم ايداع", "تم إيداع",
            "ايداع مبلغ", "إيداع مبلغ", "إيداع الى الحساب", "إيداع إلى الحساب",
            "إيداع في الحساب", "تمت إضافة مبلغ", "تم إضافة مبلغ",
            "received", "deposit", "credited", "incoming transfer"
        )
        if (incomingHints.none { lower.contains(it.lowercase(Locale.ROOT)) }) return null

        val amountMatch = Regex(
            """(?i)(?:(?:مبلغ|قيمة(?:\s+المشتريات)?)\s*[:：]?\s*)?([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(ريال\s*(?:يمني|سعودي)?|ر\.ي|ر\.س|دولار|USD|SAR|YER)"""
        ).find(text) ?: return null

        val amount = amountMatch.groupValues[1].replace(",", "").toDoubleOrNull()
            ?.takeIf { it > 0 } ?: return null
        val currencyText = amountMatch.groupValues[2]
        val currency = when {
            currencyText.contains("سعودي") || currencyText.equals("ر.س") || currencyText.equals("SAR", true) -> "SAR"
            currencyText.contains("دولار") || currencyText.equals("USD", true) -> "USD"
            else -> "YER"
        }

        val reference = Regex(
            """(?i)(?:رقم\s*(?:ال)?مرجع|المرجع|reference|ref|قيد\s*رقم)\s*[:：#-]?\s*([A-Za-z0-9-]{4,})"""
        ).find(text)?.groupValues?.get(1).orEmpty()

        // Accept sender names only from explicit, labeled fields.
        // A free-standing "من" in ordinary prose must not become a person name.
        val sender = Regex(
            """(?im)(?:^|[,،\n]\s*)(?:المرسل|sender|from|من)\s*[:：]\s*(.+?)(?=\s+(?:عبر|عن\s+طريق|المرجع|رقم\s+القيد|قيد\s+رقم|رصيدك|رصيدك\s+الحالي)\b|[,،\n]|$)"""
        ).find(text)?.groupValues?.get(1)?.trim()?.take(100).orEmpty()

        val date = Regex("""([0-3]?[0-9]/[0-1]?[0-9]/20[0-9]{2})""").find(text)?.value
        val time = Regex("""([0-2]?[0-9]:[0-5][0-9])""").find(text)?.value
        val timestamp = if (date != null && time != null) runCatching {
            SimpleDateFormat("d/M/yyyy H:mm", Locale.US).apply { isLenient = false }
                .parse("$date $time")?.time
        }.getOrNull() else null

        return ParsedWhatsAppTransfer(
            sender = sender,
            amount = amount,
            currency = currency,
            reference = reference,
            createdAt = timestamp ?: System.currentTimeMillis(),
            originalText = raw,
            dateMissing = timestamp == null
        )
    }

    private fun normalize(value: String): String {
        val ar = "٠١٢٣٤٥٦٧٨٩"
        val fa = "۰۱۲۳۴۵۶۷۸۹"
        return buildString(value.length) {
            value.forEach { ch ->
                val a = ar.indexOf(ch)
                val f = fa.indexOf(ch)
                append(when {
                    a >= 0 -> ('0'.code + a).toChar()
                    f >= 0 -> ('0'.code + f).toChar()
                    else -> ch
                })
            }
        }
    }
}
