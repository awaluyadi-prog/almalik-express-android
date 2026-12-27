package com.almalikexpress.notifications

import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedWhatsAppTransfer(
    val sender: String, val amount: Double, val currency: String,
    val reference: String, val createdAt: Long, val originalText: String,
    val direction: String,
    val dateMissing: Boolean
)

/**
 * Parses only clearly identifiable incoming or outgoing payment/transfer notifications.
 * Ambiguous direction is rejected, and balance figures are excluded from amount extraction.
 */
object WhatsAppTransferParser {
    fun parse(raw: String): ParsedWhatsAppTransfer? {
        val text = normalize(raw)
        // A confirmed merchant POS deposit is incoming to the merchant,
        // even though the customer's purchase wording contains "عملية دفع".
        val merchantPurchaseDeposit =
            text.contains("تم إيداع مبلغ") &&
            text.contains("حساب نقطة البيع") &&
            text.contains("مقابل عملية دفع مشتريات")
        val outgoingHint = !merchantPurchaseDeposit && listOf(
            "تم ارسال", "تم إرسال", "ارسلت", "أرسلت", "خصم من حساب",
            "عملية شراء", "عملية دفع", "تم الدفع", "تم سداد",
            "sent", "payment sent", "purchase", "paid"
        ).any { text.contains(it, ignoreCase = true) }
        val incomingHint = listOf(
            "حوالة واردة", "تحويل وارد", "تم استلام", "استلمت", "أستلمت",
            "تم ايداع", "تم إيداع", "ايداع مبلغ",
            "إيداع مبلغ", "تم تحويل مبلغ إليك", "تم تحويل مبلغ اليك",
            "received", "deposit received", "incoming transfer"
        ).any { text.contains(it, ignoreCase = true) }
        // Ambiguous or contradictory messages are not classified automatically.
        if (outgoingHint == incomingHint) return null
        val direction = if (outgoingHint) "صادر" else "وارد"

        // Prefer an amount explicitly associated with the transaction, not the later balance.
        val currencyPattern = """(ريال\s*(?:يمني|سعودي)?|ر\.ي|ر\.س|دولار|USD|SAR|YER)"""
        val labelledAmounts = Regex(
            """(?is)(?:المبلغ(?:\s*(?:المحول|المستلم|المدفوع|المخصوم))?|قيمة(?:\s+المشتريات)?|مبلغ|amount|value)\s*[:：]?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*$currencyPattern"""
        ).findAll(text).toList()
        if (labelledAmounts.size > 1) return null
        val amountMatch = labelledAmounts.singleOrNull() ?: run {
            val unlabelledAmounts = Regex(
                """(?i)([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*$currencyPattern"""
            ).findAll(text).toList()
            unlabelledAmounts.singleOrNull() ?: return null
        }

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

        val partyPattern = if (direction == "صادر") {
            Regex("""(?i)(?:المستلم|إلى|الى|recipient|to)\s*[:：]?\s*(.+?)(?=\s+(?:عبر|عن\s+طريق|المرجع|رقم\s+القيد|قيد\s+رقم|رصيدك|رصيدك\s+الحالي)\b|[,،\n]|$)""")
        } else {
            Regex("""(?i)(?:من\s+العميل|اسم\s+العميل|العميل|المشتري|المرسل|من|sender|from)\s*[:：]?\s*(.+?)(?=\s+(?:عبر|عن\s+طريق|المرجع|رقم\s+القيد|قيد\s+رقم|رصيدك|رصيدك\s+الحالي)\b|[,،\n]|$)""")
        }
        val sender = partyPattern.find(text)?.groupValues?.get(1)?.trim()?.trimEnd('.', '،')?.take(100).orEmpty()

        val date = Regex("""((?:[0-3]?[0-9]/[0-1]?[0-9]/20[0-9]{2})|(?:20[0-9]{2}/[0-1]?[0-9]/[0-3]?[0-9]))""").find(text)?.value
        val time = Regex("""([0-2]?[0-9]:[0-5][0-9])""").find(text)?.value
        val period = Regex("""(?:^|[\\s-])([صم])(?:[\\s،,.]|$)""").find(text)?.groupValues?.get(1)
        val timestamp = if (date != null && time != null) runCatching {
            val pieces = time.split(":")
            var hour = pieces[0].toInt()
            if (period == "م" && hour in 1..11) hour += 12
            if (period == "ص" && hour == 12) hour = 0
            val normalizedTime = "%02d:%s".format(Locale.US, hour, pieces[1])
            val pattern = if (date.startsWith("20")) "yyyy/M/d H:mm" else "d/M/yyyy H:mm"
            SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                .parse("$date $normalizedTime")?.time
        }.getOrNull() else null

        return ParsedWhatsAppTransfer(
            sender, amount, currency, reference,
            timestamp ?: System.currentTimeMillis(), raw, direction,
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
                    ch == '٬' -> ','
                    ch == '٫' -> '.'
                    else -> ch
                })
            }
        }
    }
}
