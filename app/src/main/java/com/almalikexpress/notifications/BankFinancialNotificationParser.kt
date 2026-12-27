package com.almalikexpress.notifications

import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedBankFinancialNotification(
    val source: String,
    val direction: String,
    val party: String,
    val amount: Double,
    val currency: String,
    val reference: String,
    val createdAt: Long,
    val dateMissing: Boolean,
    val originalText: String
)

/**
 * Conservative fallback for explicit bank and payment-provider deposit/addition and purchase/debit alerts.
 * Verified bank-specific transfer templates are parsed by their dedicated parsers first.
 */
object BankFinancialNotificationParser {
    fun parse(raw: String): ParsedBankFinancialNotification? {
        val text = normalize(raw)
        val lower = canonical(text).lowercase(Locale.ROOT)

        if (lower.contains("شلن مشتريات") &&
            (lower.contains("ايداع") || lower.contains("إيداع"))) return null

        val source = when {
            lower.contains("محفظة شلن") || lower.contains("شلن") || lower.contains("القطيبي") -> "محفظة شلن"
            lower.contains("بنك الشرق") || lower.contains("الشرق اليمني") || lower.contains("الشرق موبايلي") ||
                lower.contains("ثواني كاش") || Regex("\\bsyb\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) ->
                "بنك الشرق اليمني"
            lower.contains("بنك الكريمي") || lower.contains("الكريمي") || lower.contains("كريمي جوال") ||
                lower.contains("ام فلوس") || lower.contains("أم فلوس") -> "بنك الكريمي"
            lower.contains("ايزي كاش") || lower.contains("easy cash") || lower.contains("easycash") -> "إيزي كاش"
            lower.contains("haseb payment") || lower.contains("haseb") || lower.contains("حاسب بايمنت") -> "Haseb Payment"
            else -> return null
        }

        // Leave established, fully structured transfer formats to their dedicated parsers.
        if (text.contains("تم تحويل مبلغ وقدره") || text.contains("تم تنفيذ عملية تحويل مالي")) return null

        val outgoingHints = listOf(
            "تمت عملية دفع", "تمت عملية شراء", "تم الدفع", "تم خصم",
            "خصم من الحساب", "المبلغ المخصوم", "المبلغ المدفوع",
            "قيمة المشتريات", "عملية شراء", "شراء من", "سداد فاتورة",
            "سداد خدمة", "شحن رصيد", "حوالة صادرة", "تحويل صادر",
            "تم إرسال حوالة", "تم ارسال حوالة", "سحب مبلغ", "سحب نقدي", "سحب من الحساب", "withdrawal", "withdraw"
        )
        val incomingHints = listOf(
            "إيداع إلى الحساب", "ايداع الى الحساب", "إيداع الى الحساب",
            "إيداع في الحساب", "تم إيداع", "تم ايداع", "إيداع مبلغ",
            "ايداع مبلغ", "تمت إضافة مبلغ", "تم إضافة مبلغ",
            "أضيف إلى حسابك", "اضيف الى حسابك", "إضافة إلى الحساب", "تمت إضافة", "تمت اضافة",
            "تم استلام مبلغ", "حوالة واردة", "تحويل وارد", "تم إضافة رصيد"
        )
        // A confirmed POS deposit is money received by the merchant. The words
        // "عملية دفع مشتريات" describe the customer's payment, not a merchant debit.
        val merchantPurchaseDeposit =
            lower.contains("تم ايداع مبلغ") &&
            lower.contains("حساب نقطة البيع") &&
            lower.contains("مقابل عملية دفع مشتريات")
        val outgoing = !merchantPurchaseDeposit &&
            outgoingHints.any { lower.contains(canonical(it).lowercase(Locale.ROOT)) }
        val incoming = merchantPurchaseDeposit ||
            incomingHints.any { lower.contains(canonical(it).lowercase(Locale.ROOT)) } ||
            (source == "Haseb Payment" && lower.contains("مقابل مشتريات"))
        if (outgoing == incoming) return null
        val direction = if (outgoing) "صادر" else "وارد"

        // A bare "ريال" is the app's approved shorthand for Yemeni rial.
        // Normalize it before amount extraction so provider templates with no country suffix
        // follow the same deterministic path as explicit "ريال يمني" notifications.
        val amountText = text.replace(
            Regex("ريال(?!\\s*(?:يمني|سعودي))"),
            "ريال يمني"
        )
        val currency = "(ريال\\s*(?:يمني|سعودي)?|ر\\.ي|ر\\.س|دولار(?:\\s*أمريكي)?|USD|SAR|YER)"
        val amountRegex = Regex("([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*$currency", RegexOption.IGNORE_CASE)
        val labelledMatches = Regex(
            "(?is)(?:الإيداع|الايداع|المبلغ(?:\\s*(?:المضاف|المودع|المدفوع|المخصوم))?|مبلغ|قيمة(?:\\s*المشتريات)?|تم\\s*خصم|خصم|شراء|دفع(?:\\s+مبلغ)?)\\s*[:：]?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)[^\\r\\n]{0,45}?(ريال\\s*(?:يمني|سعودي)?|ر\\.ي|ر\\.س|دولار(?:\\s*أمريكي)?|USD|SAR|YER)",
            RegexOption.IGNORE_CASE
        ).findAll(amountText).toList()
        if (labelledMatches.size > 1) return null
        val labelled = labelledMatches.singleOrNull()
        val amountMatch = labelled ?: run {
            val matches = amountRegex.findAll(amountText).toList()
            if (matches.size == 1 && !lower.contains("الرصيد") && !lower.contains("رصيدك")) matches.single()
            else return null
        }
        val amount = amountMatch.groupValues[1].replace(",", "").toDoubleOrNull()
            ?.takeIf { it > 0 } ?: return null
        val currencyText = amountMatch.groupValues[2]
        val currencyCode = when {
            currencyText.contains("سعودي") || currencyText.equals("ر.س") ||
                currencyText.equals("SAR", true) -> "SAR"
            currencyText.contains("دولار") || currencyText.equals("USD", true) -> "USD"
            currencyText.contains("يمني") || currencyText.equals("ريال", true) || currencyText.equals("ر.ي") ||
                currencyText.equals("YER", true) -> "YER"
            else -> return null
        }

        val reference = Regex(
            """(?i)(?:رقم\s*(?:السند|المرجع|العملية|الحوالة)|المرجع|الرقم\s*المرجعي|قيد\s*رقم|قيد)\s*[:：#-]?\s*([A-Za-z0-9-]{4,})"""
        ).find(text)?.groupValues?.get(1).orEmpty()

        val partyLabels = if (direction == "وارد") {
            """(?:من\s+العميل|المودع|اسم المودع|المحول|اسم المحول|المرسل|اسم المرسل|اسم العميل|العميل|المشتري|من)"""
        } else {
            """(?:التاجر|اسم التاجر|المتجر|اسم المتجر|المستفيد|الجهة|الدافع|اسم الدافع|من|merchant)"""
        }
        val party = Regex(
            """(?im)$partyLabels\s*[:：]\s*(.+?)(?=\s+(?:البيان|الغرض|المرجع|رقم\s+المرجع|رقم\s+السند|رقم\s+العملية|قيد|العمولة|الرصيد)\s*[:：]?|[,،\n]|$)"""
        ).find(text)?.groupValues?.get(1)?.trim()?.trimEnd('.', '،')?.take(120).orEmpty()

        val dateLabels = """(?:تاريخ\s*(?:ووقت\s*)?(?:التحويل|السند|العملية|الإيداع|الايداع)|التاريخ)"""
        val datePattern = """(?:[0-3]?[0-9]/[0-1]?[0-9]/20[0-9]{2}|20[0-9]{2}/[0-1]?[0-9]/[0-3]?[0-9])"""
        val timePattern = """([0-2]?[0-9]:[0-5][0-9])\s*([صم])?"""
        val dateText = Regex("""$dateLabels\s*[:：]?\s*($datePattern)""")
            .find(text)?.groupValues?.get(1)
        val timeText = Regex("""(?:الوقت|الساعة)\s*[:：]?\s*$timePattern""")
            .find(text)
        val inlineDateTime = Regex("""$dateLabels\s*[:：]?\s*$datePattern\s*[-–]?\s*$timePattern""")
            .find(text)
        val reverseDateTime = Regex("""$dateLabels\s*[:：]?\s*$timePattern\s+($datePattern)""")
            .find(text)
        val operationDate = dateText ?: reverseDateTime?.groupValues?.get(3)
        val timestamp = operationDate?.let { date ->
            runCatching {
                val rawTime = timeText?.groupValues?.get(1) ?: inlineDateTime?.groupValues?.get(1)
                    ?: reverseDateTime?.groupValues?.get(1)
                val period = timeText?.groupValues?.get(2) ?: inlineDateTime?.groupValues?.get(2)
                    ?: reverseDateTime?.groupValues?.get(2)
                val time = rawTime?.let {
                    val pieces = it.split(":")
                    var hour = pieces[0].toInt()
                    if (period == "م" && hour in 1..11) hour += 12
                    if (period == "ص" && hour == 12) hour = 0
                    "%02d:%s".format(Locale.US, hour, pieces[1])
                }
                val pattern = when {
                    date.startsWith("20") && time != null -> "yyyy/M/d H:mm"
                    date.startsWith("20") -> "yyyy/M/d"
                    time != null -> "d/M/yyyy H:mm"
                    else -> "d/M/yyyy"
                }
                val value = if (time == null) date else "$date $time"
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(value)?.time
            }.getOrNull()
        }

        return ParsedBankFinancialNotification(
            source, direction, party, amount, currencyCode,
            reference, timestamp ?: System.currentTimeMillis(), timestamp == null || (timeText == null && inlineDateTime == null && reverseDateTime == null), raw
        )
    }

    private fun canonical(value: String): String =
        normalize(value).replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')

    private fun normalize(value: String): String {
        val arabic = "٠١٢٣٤٥٦٧٨٩"
        val persian = "۰۱۲۳۴۵۶۷۸۹"
        return buildString(value.length) {
            value.forEach { ch ->
                val a = arabic.indexOf(ch)
                val p = persian.indexOf(ch)
                append(when {
                    a >= 0 -> ('0'.code + a).toChar()
                    p >= 0 -> ('0'.code + p).toChar()
                    ch == '٬' -> ','
                    ch == '٫' -> '.'
                    else -> ch
                })
            }
        }
    }
}
