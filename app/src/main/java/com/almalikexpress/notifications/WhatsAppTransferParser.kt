package com.almalikexpress.notifications

import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedWhatsAppTransfer(
    val sender: String, val amount: Double, val currency: String,
    val reference: String, val createdAt: Long, val originalText: String
)

/**
 * WhatsApp is intentionally conservative: only clearly formatted transfer
 * messages with an amount and currency are accepted. Ordinary chat is ignored.
 */
object WhatsAppTransferParser {
    fun parse(raw: String): ParsedWhatsAppTransfer? {
        val text = normalize(raw)
        val transferHint = listOf("حوالة", "تحويل", "تم ارسال", "تم استلام", "transfer", "payment", "sent", "received")
            .any { text.contains(it, ignoreCase = true) }
        if (!transferHint) return null

        val amountMatch = Regex("""(?i)(?:المبلغ\s*[:：]?\s*)?([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(ريال\s*(?:يمني|سعودي)?|ر\.ي|ر\.س|دولار|USD|SAR|YER)""")
            .find(text) ?: return null
        val amount = amountMatch.groupValues[1].replace(",", "").toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        val currencyText = amountMatch.groupValues[2]
        val currency = when {
            currencyText.contains("سعودي") || currencyText.equals("ر.س") || currencyText.equals("SAR", true) -> "SAR"
            currencyText.contains("دولار") || currencyText.equals("USD", true) -> "USD"
            else -> "YER"
        }
        val reference = Regex("""(?i)(?:رقم\s*(?:ال)?مرجع|المرجع|reference|ref)\s*[:：#-]?\s*([A-Za-z0-9-]{4,})""")
            .find(text)?.groupValues?.get(1).orEmpty()
        val sender = Regex("""(?i)(?:المرسل|من|sender|from)\s*[:：]?\s*([^\n،]{2,60})""")
            .find(text)?.groupValues?.get(1)?.trim().orEmpty()
        val date = Regex("""([0-3]?[0-9]/[0-1]?[0-9]/20[0-9]{2})""").find(text)?.value
        val time = Regex("""([0-2]?[0-9]:[0-5][0-9])""").find(text)?.value
        val timestamp = if (date != null && time != null) runCatching {
            SimpleDateFormat("d/M/yyyy H:mm", Locale.US).apply { isLenient = false }.parse("$date $time")?.time
        }.getOrNull() else null
        return ParsedWhatsAppTransfer(sender, amount, currency, reference, timestamp ?: System.currentTimeMillis(), raw)
    }

    private fun normalize(value: String): String {
        val ar = "٠١٢٣٤٥٦٧٨٩"; val fa = "۰۱۲۳۴۵۶۷۸۹"
        return buildString(value.length) {
            value.forEach { ch ->
                val a = ar.indexOf(ch); val f = fa.indexOf(ch)
                append(when { a >= 0 -> ('0'.code + a).toChar(); f >= 0 -> ('0'.code + f).toChar(); else -> ch })
            }
        }
    }
}
