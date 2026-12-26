package com.almalikexpress.notifications

import org.junit.Assert.*
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class KuraimiNotificationParserTest {
    private val sample = """
        بنك الكريمي
        تم تنفيذ عملية تحويل مالي
        اسم المرسل: [وليد احمد عبده محمد]
        اسم المستلم: [بلال عالم الدخان]
        رقم الحساب / المحفظة: [220552]
        المبلغ المحوَّل: [25,000]
        العملة: [ريال يمني]
        الرقم المرجعي للحوالة (رقم العملية): [967737052218]
        تاريخ ووقت التحويل: [1/6/2026] - [5:22]
        الغرض من التحويل: [سداد مستحقات]
    """.trimIndent()

    @Test fun parsesArabicTransferAndPreservesPossiblyPartialAccount() {
        val parsed = KuraimiNotificationParser.parse(sample)
        assertNotNull(parsed)
        assertEquals("وليد احمد عبده محمد", parsed!!.sender)
        assertEquals("بلال عالم الدخان", parsed.recipient)
        assertEquals("220552", parsed.account)
        assertEquals(25000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("967737052218", parsed.reference)
        assertEquals("سداد مستحقات", parsed.purpose)
    }

    @Test fun parsesUnvocalizedAndArabicIndicDigits() {
        val text = sample.replace("المحوَّل", "المحول")
            .replace("25,000", "٢٥,٠٠٠")
            .replace("967737052218", "٩٦٧٧٣٧٠٥٢٢١٨")
        val parsed = KuraimiNotificationParser.parse(text)
        assertNotNull(parsed)
        assertEquals(25000.0, parsed!!.amount, 0.0)
        assertEquals("967737052218", parsed.reference)
    }

    @Test fun keepsTransferWithMissingReferenceAndDateForManualReview() {
        val incomplete = sample
            .replace(Regex("(?m)^.*الرقم المرجعي للحوالة.*\\n?"), "")
            .replace(Regex("(?m)^.*تاريخ ووقت التحويل:.*\\n?"), "")
        val parsed = KuraimiNotificationParser.parse(incomplete)
        assertNotNull(parsed)
        assertTrue(parsed!!.reference.isBlank())
        assertTrue(parsed.dateMissing)
    }

    @Test fun rejectsUnrelatedNotifications() {
        assertNull(KuraimiNotificationParser.parse("تم استلام رسالة جديدة"))
    }
    @Test fun refusesToTreatAnExplicitPurchaseAsAnIncomingTransfer() {
        assertNull(KuraimiNotificationParser.parse(sample + "\nتمت عملية دفع مبلغ 25000 ريال يمني"))
    }
}
