package com.almalikexpress.notifications

import org.junit.Assert.*
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class SharqNotificationParserTest {
    private val sample = """
        بنك الشرق اليمني
        الشرق موبايلي - ثواني كاش
        تم تحويل مبلغ وقدره: [200] ريال سعودي
        مرحباً [بلال عالم الدخان]
        رقم الحوالة / المرجع: [15824315]
        اسم المرسل: [وليد احمد عبده محمد]
        تاريخ التحويل: [5:12 1/6/2026]
    """.trimIndent()

    @Test fun parsesSuppliedSharqTransferFields() {
        val parsed = SharqNotificationParser.parse(sample)
        assertNotNull(parsed)
        assertEquals("بلال عالم الدخان", parsed!!.recipient)
        assertEquals("وليد احمد عبده محمد", parsed.sender)
        assertEquals(200.0, parsed.amount, 0.0)
        assertEquals("SAR", parsed.currency)
        assertEquals("15824315", parsed.reference)
        assertEquals("ثواني كاش", parsed.service)
    }

    @Test fun parsesDateUsingDocumentedDayMonthOrder() {
        val parsed = SharqNotificationParser.parse(sample)
        assertNotNull(parsed)
        val expected = SimpleDateFormat("H:mm d/M/yyyy", Locale.US)
            .parse("5:12 1/6/2026")!!.time
        assertEquals(expected, parsed!!.createdAt)
    }

    @Test fun keepsTransferWithMissingDateForManualReview() {
        val incomplete = sample.replace(Regex("(?m)^.*تاريخ التحويل:.*\\n?"), "")
        val parsed = SharqNotificationParser.parse(incomplete)
        assertNotNull(parsed)
        assertTrue(parsed!!.dateMissing)
    }

    @Test fun parsesEastBankAccountDepositVoucher() {
        val voucher = """
            بنك الشرق اليمني للتمويل الأصغر الإسلامي
            SYB
            الإدارة العامة اليمن - مأرب
            إيداع الى الحساب
            تاريخ السند: 12/4/2026
            رقم السند: 2679689
            الفرع: المركز الرئيسي مأرب
            الحساب: 411126914 (بلال عبدالغني احمد علي)
            الإيداع: 10,000 (عشرة آلاف ريال يمني)
            العمولة: 0.00
            المودع: عبدالرحيم جمال عبدالله العصري
            البيان: تحويل من حساب عبدالرحيم جمال عبدالله العصري مبلغ 10000
            التسلسل: 0
            الإدخال: Friday, December 4, 2026
            المدخل: 69
        """.trimIndent()

        val parsed = SharqNotificationParser.parse(voucher)
        assertNotNull(parsed)
        assertEquals("بلال عبدالغني احمد علي", parsed!!.recipient)
        assertEquals("عبدالرحيم جمال عبدالله العصري", parsed.sender)
        assertEquals(10000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("2679689", parsed.reference)
        assertEquals("إيداع إلى الحساب", parsed.service)
        assertFalse(parsed.dateMissing)
        val expected = SimpleDateFormat("d/M/yyyy", Locale.US).apply { isLenient = false }
            .parse("12/4/2026")!!.time
        assertEquals(expected, parsed.createdAt)
    }

    @Test fun keepsEastBankDepositWithoutVoucherDateForReview() {
        val voucher = """
            بنك الشرق اليمني للتمويل الأصغر الإسلامي
            إيداع الى الحساب
            رقم السند: 2679689
            الحساب: 411126914 (بلال عبدالغني احمد علي)
            الإيداع: 10,000 (عشرة آلاف ريال يمني)
            المودع: عبدالرحيم جمال عبدالله العصري
        """.trimIndent()
        val parsed = SharqNotificationParser.parse(voucher)
        assertNotNull(parsed)
        assertTrue(parsed!!.dateMissing)
    }

    @Test fun rejectsUnrelatedNotification() {
        assertNull(SharqNotificationParser.parse("تم استلام رسالة جديدة"))
    }
}
