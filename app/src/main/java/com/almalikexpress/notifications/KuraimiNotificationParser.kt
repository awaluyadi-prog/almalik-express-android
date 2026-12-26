package com.almalikexpress.notifications

import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedKuraimiTransfer(
    val sender: String,
    val recipient: String,
    val account: String,
    val amount: Double,
    val currency: String,
    val reference: String,
    val createdAt: Long,
    val dateMissing: Boolean,
    val purpose: String,
    val originalText: String
)

/** Parser for Al Kuraimi / Um Floos / Kuraimi Jawal incoming alerts. */
object KuraimiNotificationParser {
    fun parse(raw: String): ParsedKuraimiTransfer? {
        val text = normalizeText(raw).replace('٬', ',').replace('٫', '.')
        if (!(text.contains("بنك الكريمي") || text.contains("كريمي جوال") || text.contains("ام فلوس"))) return null
        if (!(text.contains("تم تنفيذ عملية تحويل مالي") || text.contains("المبلغ المحول"))) return null
        if (listOf("تم خصم", "عملية شراء", "تمت عملية دفع", "تم ارسال حوالة", "تم إرسال حوالة", "حوالة صادرة", "تحويل صادر", "سحب مبلغ", "مشتريات")
                .any { text.contains(it) }) return null

        fun field(regex: Regex): String =
            regex.find(text)?.groupValues?.getOrNull(1)?.trim()?.trimEnd(']', ' ', '،').orEmpty()

        val sender = field(Regex("(?is)اسم المرسل\\s*:\\s*\\[?([^\\]\\r\\n•]+)"))
        val recipient = field(Regex("(?is)اسم المستلم\\s*:\\s*\\[?([^\\]\\r\\n•]+)"))
            .ifBlank { field(Regex("(?is)المحترم/ة\\s*:\\s*\\[?([^\\]\\r\\n•]+)")) }
        val account = field(Regex("(?is)رقم الحساب\\s*/\\s*المحفظة\\s*:\\s*\\[?([^\\]\\r\\n•]+)"))
        val amountText = Regex("(?is)المبلغ\\s*المحول\\s*:\\s*\\[?([0-9,]+(?:\\.[0-9]+)?)").find(text)
            ?: return null
        val amount = amountText.groupValues[1].replace(",", "").toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        val currencyText = field(Regex("(?is)العملة\\s*:\\s*([^\\]\\r\\n•]+)"))
        val currency = when {
            currencyText.contains("يمني") || currencyText.equals("ر.ي") || currencyText.equals("YER", true) -> "YER"
            currencyText.contains("سعودي") || currencyText.equals("ر.س") || currencyText.equals("SAR", true) -> "SAR"
            currencyText.contains("دولار") || currencyText.equals("USD", true) -> "USD"
            else -> return null
        }
        val reference = field(Regex("(?is)الرقم المرجعي للحوالة\\s*\\([^)]*\\)\\s*:\\s*\\[?([0-9]+)"))
            .ifBlank { field(Regex("(?is)الرقم المرجعي للحوالة\\s*:\\s*\\[?([0-9]+)")) }
        val dateTime = Regex("(?is)تاريخ ووقت التحويل\\s*:\\s*\\[?([0-9]{1,2}/[0-9]{1,2}/[0-9]{4})\\]?\\s*-\\s*\\[?([0-9]{1,2}:[0-9]{2})").find(text)
        val parsedTimestamp = dateTime?.let {
            runCatching {
                SimpleDateFormat("d/M/yyyy H:mm", Locale.US).apply { isLenient = false }
                    .parse("${it.groupValues[1]} ${it.groupValues[2]}")?.time
            }.getOrNull()
        }
        val timestamp = parsedTimestamp ?: System.currentTimeMillis()
        val purpose = field(Regex("(?is)الغرض من التحويل\\s*:\\s*\\[?([^\\]\\r\\n•]+)"))
        return ParsedKuraimiTransfer(sender, recipient, account, amount, currency, reference, timestamp, parsedTimestamp == null, purpose, raw)
    }

    private fun normalizeText(value: String): String {
        val arabic = "٠١٢٣٤٥٦٧٨٩"
        val persian = "۰۱۲۳۴۵۶۷۸۹"
        return buildString(value.length) {
            value.forEach { ch ->
                val a = arabic.indexOf(ch)
                val p = persian.indexOf(ch)
                append(when {
                    a >= 0 -> ('0'.code + a).toChar().toString()
                    p >= 0 -> ('0'.code + p).toChar().toString()
                    ch.code in 0x064B..0x065F || ch.code == 0x0670 -> ""
                    ch == 'أ' || ch == 'إ' || ch == 'آ' -> "ا"
                    else -> ch.toString()
                })
            }
        }
    }
}
