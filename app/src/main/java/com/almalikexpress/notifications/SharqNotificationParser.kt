package com.almalikexpress.notifications

import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedSharqTransfer(
    val recipient: String,
    val sender: String,
    val amount: Double,
    val currency: String,
    val reference: String,
    val createdAt: Long,
    val dateMissing: Boolean,
    val service: String,
    val originalText: String
)

/** Parses the supplied East Yemen Bank / Thawani Cash notification pattern. */
object SharqNotificationParser {
    fun parse(raw: String): ParsedSharqTransfer? {
        val text = normalizeDigits(raw).replace('٬', ',').replace('٫', '.')
        if (!(text.contains("بنك الشرق") || text.contains("الشرق موبايلي") || text.contains("ثواني كاش"))) return null
        if (!text.contains("تم تحويل مبلغ وقدره")) return null
        if (listOf("تم خصم", "عملية شراء", "تمت عملية دفع", "تم ارسال حوالة", "تم إرسال حوالة", "حوالة صادرة", "تحويل صادر", "سحب مبلغ", "مشتريات")
                .any { text.contains(it) }) return null

        fun field(regex: Regex): String =
            regex.find(text)?.groupValues?.getOrNull(1)?.trim()?.trimEnd(']', ' ', '،').orEmpty()

        val recipient = field(Regex("(?is)مرحباً\\s*\\[?([^\\]،\\r\\n]+)"))
        val amountMatch = Regex("(?is)مبلغ\\s*وقدره\\s*:\\s*\\[?([0-9,]+(?:\\.[0-9]+)?)\\s*\\]?\\s*(ريال\\s*(?:سعودي|يمني)|ر\\.س|ر\\.ي|دولار(?:\\s*أمريكي)?|SAR|YER|USD)").find(text) ?: return null
        val amount = amountMatch.groupValues[1].replace(",", "").toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        val label = amountMatch.groupValues[2]
        val currency = when {
            label.contains("سعودي") || label.equals("ر.س") || label.equals("SAR", true) -> "SAR"
            label.contains("يمني") || label.equals("ر.ي") || label.equals("YER", true) -> "YER"
            label.contains("دولار") || label.equals("USD", true) -> "USD"
            else -> return null
        }
        val reference = field(Regex("(?is)رقم الحوالة\\s*/\\s*المرجع\\s*:\\s*\\[?([^\\]\\r\\n•]+)"))
        val sender = field(Regex("(?is)اسم المرسل\\s*:\\s*\\[?([^\\]\\r\\n•]+)"))
        val dateTime = Regex("(?is)تاريخ التحويل\\s*:\\s*\\[?([0-9]{1,2}:[0-9]{2})\\s+([0-9]{1,2}/[0-9]{1,2}/[0-9]{4})").find(text)
        val parsedTimestamp = dateTime?.let {
            runCatching {
                SimpleDateFormat("H:mm d/M/yyyy", Locale.US).apply { isLenient = false }
                    .parse("${it.groupValues[1]} ${it.groupValues[2]}")?.time
            }.getOrNull()
        }
        val timestamp = parsedTimestamp ?: System.currentTimeMillis()
        val service = when {
            text.contains("ثواني كاش") -> "ثواني كاش"
            text.contains("الشرق موبايلي") -> "الشرق موبايلي"
            else -> "بنك الشرق اليمني"
        }
        return ParsedSharqTransfer(recipient, sender, amount, currency, reference, timestamp, parsedTimestamp == null, service, raw)
    }

    private fun normalizeDigits(value: String): String {
        val arabic = "٠١٢٣٤٥٦٧٨٩"
        val persian = "۰۱۲۳۴۵۶۷۸۹"
        return buildString(value.length) {
            value.forEach { ch ->
                val a = arabic.indexOf(ch)
                val p = persian.indexOf(ch)
                append(when {
                    a >= 0 -> ('0'.code + a).toChar()
                    p >= 0 -> ('0'.code + p).toChar()
                    else -> ch
                })
            }
        }
    }
}
