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

        // SYB account-deposit vouchers are a separate notification/document format
        // from the older East Mobile / Thawani Cash transfer alert.
        if (text.contains("إيداع الى الحساب") || text.contains("إيداع إلى الحساب") ||
            text.contains("ايداع الى الحساب") || text.contains("ايداع إلى الحساب")) {
            val amountText = Regex(
                "(?im)^\\s*(?:مبلغ\\s+)?الإيداع\\s*[:：]\\s*\\[?([0-9,]+(?:\\.[0-9]+)?)"
            ).find(text)?.groupValues?.getOrNull(1) ?: return null
            val amount = amountText.replace(",", "").toDoubleOrNull()?.takeIf { it > 0 } ?: return null
            val voucher = Regex("(?im)^\\s*رقم\\s+السند\\s*[:：]\\s*\\[?([0-9]+)")
                .find(text)?.groupValues?.getOrNull(1).orEmpty()
            val accountMatch = Regex(
                "(?im)^\\s*الحساب\\s*[:：]\\s*\\[?([0-9]+)\\]?\\s*(?:\\(([^)\\r\\n]+)\\)|\\[([^\\]\\r\\n]+)\\])?"
            ).find(text)
            val accountOwner = accountMatch?.groupValues?.getOrNull(2)?.ifBlank {
                accountMatch.groupValues.getOrNull(3).orEmpty()
            }.orEmpty()
            val depositor = Regex("(?im)^\\s*المودع\\s*[:：]\\s*\\[?([^\\]\\r\\n•]+)")
                .find(text)?.groupValues?.getOrNull(1)?.trim()?.trimEnd(']', '،').orEmpty()
            val voucherDate = Regex("(?im)^\\s*تاريخ\\s+السند\\s*[:：]\\s*\\[?([0-9]{1,2}/[0-9]{1,2}/[0-9]{4})")
                .find(text)?.groupValues?.getOrNull(1)
            val parsedDate = voucherDate?.let {
                runCatching {
                    SimpleDateFormat("d/M/yyyy", Locale.US).apply { isLenient = false }
                        .parse(it)?.time
                }.getOrNull()
            }
            val service = "إيداع إلى الحساب"
            return ParsedSharqTransfer(
                recipient = accountOwner,
                sender = depositor,
                amount = amount,
                currency = "YER",
                reference = voucher,
                createdAt = parsedDate ?: System.currentTimeMillis(),
                dateMissing = parsedDate == null,
                service = service,
                originalText = raw
            )
        }

        if (!text.contains("تم تحويل مبلغ وقدره")) return null

        fun field(regex: Regex): String =
            regex.find(text)?.groupValues?.getOrNull(1)?.trim()?.trimEnd(']', ' ', '،').orEmpty()

        val recipient = field(Regex("(?is)مرحباً\\s*\\[?([^\\]،\\r\\n]+)"))
        val amountMatch = Regex("(?is)مبلغ\\s*وقدره\\s*:\\s*\\[?([0-9,]+(?:\\.[0-9]+)?)\\s*\\]?\\s*(ريال\\s*(?:سعودي|يمني)|دولار(?:\\s*أمريكي)?)").find(text) ?: return null
        val amount = amountMatch.groupValues[1].replace(",", "").toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        val label = amountMatch.groupValues[2]
        val currency = when {
            label.contains("سعودي") -> "SAR"
            label.contains("يمني") -> "YER"
            label.contains("دولار") -> "USD"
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
