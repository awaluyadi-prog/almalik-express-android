package com.almalikexpress.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppTransferParserTest {
    @Test
    fun acceptsExplicitIncomingDepositAndNormalizesArabicDigits() {
        val parsed = WhatsAppTransferParser.parse(
            "تم استلام مبلغ ٢٥٠٠ ريال يمني، رقم المرجع: 12345، التاريخ 12/4/2026 10:30"
        )

        assertNotNull(parsed)
        assertEquals(2500.0, parsed!!.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("12345", parsed.reference)
        assertTrue(!parsed.dateMissing)
    }

    @Test
    fun rejectsOutgoingTransferEvenWhenItContainsAnAmount() {
        val parsed = WhatsAppTransferParser.parse(
            "تم إرسال حوالة بمبلغ 1000 ريال يمني، رقم المرجع: OUT-1234"
        )

        assertNull(parsed)
    }

    @Test
    fun rejectsGenericTransferOrPaymentTextWithoutIncomingEvidence() {
        assertNull(WhatsAppTransferParser.parse("تم تحويل مبلغ 1000 ريال يمني"))
        assertNull(WhatsAppTransferParser.parse("تمت عملية دفع مبلغ 1000 ريال يمني"))
        assertNull(WhatsAppTransferParser.parse("Transfer payment 100 USD"))
    }

    @Test
    fun missingDateIsMarkedForManualReview() {
        val parsed = WhatsAppTransferParser.parse(
            "تم إيداع مبلغ 5000 ريال يمني، رقم المرجع: DEP-5000"
        )

        assertNotNull(parsed)
        assertTrue(parsed!!.dateMissing)
    }

    @Test
    fun parsesSaudiRiyalAndDollarCurrencies() {
        assertEquals(
            "SAR",
            WhatsAppTransferParser.parse("تم استلام مبلغ 50 ريال سعودي رقم المرجع SAR-1234")!!.currency
        )
        assertEquals(
            "USD",
            WhatsAppTransferParser.parse("Received deposit 25 USD reference USD-1234")!!.currency
        )
    }
}
