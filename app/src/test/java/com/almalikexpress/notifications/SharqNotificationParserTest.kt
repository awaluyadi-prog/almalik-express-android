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

    @Test fun rejectsUnrelatedNotification() {
        assertNull(SharqNotificationParser.parse("تم استلام رسالة جديدة"))
    }
    @Test fun refusesToTreatAnExplicitDebitAsAnIncomingTransfer() {
        assertNull(SharqNotificationParser.parse(sample + "\nتم خصم مبلغ 200 ريال سعودي"))
    }
}
