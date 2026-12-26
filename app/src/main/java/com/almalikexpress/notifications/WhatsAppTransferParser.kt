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
    val direction: String,
    val dateMissing: Boolean
)

/**
 * Parses only explicitly directional WhatsApp financial notices.
 * Generic words (payment/transfer/purchase) and balance-only amounts are not enough.
 */
object WhatsAppTransferParser {
    fun parse(raw: String): ParsedWhatsAppTransfer? {
        val text = normalize(raw)
        val lower = canonical(text).lowercase(Locale.ROOT)

        // The user explicitly excluded this Shellan wording from the accepted templates.
        if (lower.contains("شلن مشتريات") &&
            (lower.contains("ايداع") || lower.contains("إيداع"))) return null

        val outgoingHints = listOf(
            "تمت عملية دفع", "تمت عملية شراء", "تم الدفع", "تم خصم",
            "خصم من", "مبلغ مخصوم", "قيمة المشتريات", "عملية شراء",
            "شراء من", "سداد فاتورة", "سداد خدمة", "شحن رصيد",
            "حوالة صادرة", "تحويل صادر", "تم ارسال", "تم إرسال",
            "قمت بالتحويل", "سحب مبلغ", "سحب نقدي", "you paid", "purchase", "withdrawal", "withdraw", "debited", "you sent"
        )
        val incomingHints = listOf(
            "تم استلام", "استلمت", "أستلمت", "وصلتك حوالة", "حوالة واردة",
            "تحويل وارد", "تم ايداع", "تم إيداع", "ايداع مبلغ", "إيداع مبلغ",
            "إيداع الى الحساب", "إيداع إلى الحساب", "إيداع في الحساب",
            "تمت إضافة مبلغ", "تم إضافة مبلغ", "أضيف إلى حسابك",
            "اضيف الى حسابك", "تمت إضافة", "credited", "received", "deposit",
            "incoming transfer"
        )
        val outgoing = outgoingHints.any { lower.contains(canonical(it).lowercase(Locale.ROOT)) }
        val incoming = incomingHints.any { lower.contains(canonical(it).lowercase(Locale.ROOT)) }
        // Conflicting direction language is never guessed.
        if (outgoing == incoming) return null
        val direction = if (outgoing) "صادر" else "وارد"

        val currencyPattern = "(ريال\\s*(?:يمني|سعودي)|ر\\.ي|ر\\.س|دولار(?:\\s*أمريكي)?|USD|SAR|YER)"
        val labeledAmountMatches = Regex(
            "(?is)(?:المبلغ(?:\\s*(?:المدفوع|المخصوم|المحول|المضاف))?|قيمة(?:\\s*المشتريات)?|تم\\s*خصم|خصم|شراء|دفع|amount)\\s*[:：]?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*$currencyPattern"
        ).findAll(text).toList()
        if (labeledAmountMatches.size > 1) return null
        val labeledAmount = labeledAmountMatches.singleOrNull()
        // Prefer a transaction-labelled amount. Without a label, accept only one
        // currency amount in the whole notification; never guess between amount and balance.
        val amountMatch = labeledAmount ?: run {
            val all = Regex("(?i)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*$currencyPattern")
                .findAll(text).toList()
            all.singleOrNull()?.takeIf {
                !lower.contains("رصيدك") && !lower.contains("الرصيد")
            }
        } ?: return null

        val amount = amountMatch.groupValues[1].replace(",", "").toDoubleOrNull()
            ?.takeIf { it > 0 } ?: return null
        val currencyText = amountMatch.groupValues[2]
        val currency = when {
            currencyText.contains("سعودي") || currencyText.equals("ر.س") || currencyText.equals("SAR", true) -> "SAR"
            currencyText.contains("دولار") || currencyText.equals("USD", true) -> "USD"
            currencyText.contains("يمني") || currencyText.equals("ر.ي") || currencyText.equals("YER", true) -> "YER"
            else -> return null
        }

        val reference = Regex(
            """(?i)(?:رقم\s*(?:ال)?مرجع|المرجع|reference|ref|قيد\s*رقم|قيد|رقم\s*القيد|رقم\s*العملية)\s*[:：#-]?\s*([A-Za-z0-9-]{4,})"""
        ).find(text)?.groupValues?.get(1).orEmpty()

        val personLabel = if (direction == "وارد") {
            """(?:المرسل|اسم المرسل|من|sender|from)"""
        } else {
            """(?:التاجر|اسم المتجر|المستفيد|الجهة|merchant|to|اسم المستفيد)"""
        }
        val sender = Regex(
            """(?im)$personLabel\s*[:：]\s*(.+?)(?=\s+(?:عبر|عن\s+طريق|المرجع|رقم\s+المرجع|رقم\s+القيد|قيد\s+رقم|قيد|رقم\s+العملية|رصيدك|الرصيد)\s*[:：]?|[,،\n]|$)"""
        ).find(text)?.groupValues?.get(1)?.trim()?.take(100).orEmpty()

        val date = Regex("""([0-3]?[0-9]/[0-1]?[0-9]/20[0-9]{2})""").find(text)?.value
        val time = Regex("""([0-2]?[0-9]:[0-5][0-9])""").find(text)?.value
        val timestamp = if (date != null && time != null) runCatching {
            SimpleDateFormat("d/M/yyyy H:mm", Locale.US).apply { isLenient = false }
                .parse("$date $time")?.time
        }.getOrNull() else null

        return ParsedWhatsAppTransfer(
            sender, amount, currency, reference,
            timestamp ?: System.currentTimeMillis(), raw, direction, timestamp == null
        )
    }

    /**
     * Joins only a short tail of same-sender message fragments supplied by the
     * current MessagingStyle notification. Complete individual transactions are
     * never combined with neighboring chat messages.
     */
    fun parseFragments(parts: List<String>): ParsedWhatsAppTransfer? {
        val fragments = parts.map { it.trim() }.filter { it.isNotBlank() }.takeLast(4)
        if (fragments.size < 2) return null
        val individual = fragments.mapNotNull { parse(it) }
        if (individual.any {
                it.reference.isNotBlank() && it.sender.isNotBlank()
            }) return null

        val combined = fragments.joinToString(" ")
        val amountCurrencyCount = Regex(
            """[0-9][0-9,]*(?:\.[0-9]{1,2})?\s*(?:ريال\s*(?:يمني|سعودي)|ر\.ي|ر\.س|دولار|USD|SAR|YER)""",
            RegexOption.IGNORE_CASE
        ).findAll(normalize(combined)).count()
        if (amountCurrencyCount != 1) return null

        val parsed = parse(combined) ?: return null
        return parsed.takeIf { it.sender.isNotBlank() || it.reference.isNotBlank() }
    }

    private fun canonical(value: String): String =
        normalize(value).replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')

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
