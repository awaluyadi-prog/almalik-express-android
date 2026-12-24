package com.almalikexpress.notifications

import org.junit.Assert.*
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class ShellanNotificationParserTest {
    private val sample = """
        السلام عليكم ورحمة الله وبركاته،
        تم تحويل مبلغ وقدره: [50000ريال يمني] إلى حسابكم في محفظة شلن.
        • اسم المستلم: [ابلال عالم الكيف]
        • رقم المحفظة / الهاتف: [777913681]
        • رقم المرجع / العملية: [15002219]
        • التاريخ والوقت: [6:45 11/1/2026]
        • المرسل: [وليد احمد عبده محمد]
    """.trimIndent()

    @Test fun parsesSuppliedShellanTransferSample() {
        val parsed = ShellanNotificationParser.parse(sample)
        assertNotNull(parsed)
        assertEquals("وليد احمد عبده محمد", parsed!!.sender)
        assertEquals("ابلال عالم الكيف", parsed.recipient)
        assertEquals("777913681", parsed.walletPhone)
        assertEquals(50000.0, parsed.amount, 0.0)
        assertEquals("15002219", parsed.reference)
        val expected = SimpleDateFormat("H:mm d/M/yyyy", Locale.US)
            .parse("6:45 11/1/2026")!!.time
        assertEquals(expected, parsed.createdAt)
    }

    @Test fun keepsTransferWithMissingDateForManualReview() {
        val incomplete = sample.replace(Regex("(?m)^.*التاريخ والوقت:.*\\n?"), "")
        val parsed = ShellanNotificationParser.parse(incomplete)
        assertNotNull(parsed)
        assertTrue(parsed!!.dateMissing)
    }

    @Test fun rejectsUnrelatedNotification() {
        assertNull(ShellanNotificationParser.parse("تم استلام رسالة جديدة"))
    }
}
