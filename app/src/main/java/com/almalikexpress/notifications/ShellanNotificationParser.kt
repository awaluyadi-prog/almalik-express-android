package com.almalikexpress.notifications

import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedShellanTransfer(
    val sender: String,
    val recipient: String,
    val walletPhone: String,
    val amount: Double,
    val reference: String,
    val createdAt: Long,
    val dateMissing: Boolean,
    val originalText: String
)

/** Parser for the verified Shلن transfer-notification text pattern. */
object ShellanNotificationParser {
    fun parse(raw: String): ParsedShellanTransfer? {
        val text = normalizeDigits(raw)
            .replace('٬', ',')
            .replace('٫', '.')
        if (!text.contains("تم تحويل مبلغ وقدره") || !text.contains("محفظة شلن")) return null

        fun field(label: String): String? {
            val regex = Regex("(?is)"+Regex.escape(label)+"\\s*:\\s*\\[?([^\\]\\r\\n•]+)")
            return regex.find(text)?.groupValues?.getOrNull(1)?.trim()?.trimEnd(']', ' ').orEmpty().ifBlank { null }
        }

        val amountText = Regex("(?is)مبلغ\\s*وقدره\\s*:\\s*\\[?([0-9,]+(?:\\.[0-9]+)?)\\s*ريال")
            .find(text)?.groupValues?.getOrNull(1) ?: return null
        val amount = amountText.replace(",", "").toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        val recipient = field("اسم المستلم").orEmpty()
        val phone = field("رقم المحفظة / الهاتف").orEmpty()
        val reference = field("رقم المرجع / العملية").orEmpty()
        val sender = field("المرسل").orEmpty()

        val dateTime = Regex("(?is)التاريخ والوقت\\s*:\\s*\\[?([0-9]{1,2}:[0-9]{2})\\s+([0-9]{1,2}/[0-9]{1,2}/[0-9]{4})")
            .find(text)
        val parsedTimestamp = dateTime?.let {
            runCatching {
                SimpleDateFormat("H:mm d/M/yyyy", Locale.US).apply { isLenient = false }
                    .parse("${it.groupValues[1]} ${it.groupValues[2]}")?.time
            }.getOrNull()
        }
        val timestamp = parsedTimestamp ?: System.currentTimeMillis()

        return ParsedShellanTransfer(
            sender = sender,
            recipient = recipient,
            walletPhone = phone,
            amount = amount,
            reference = reference,
            createdAt = timestamp,
            dateMissing = parsedTimestamp == null,
            originalText = raw
        )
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
