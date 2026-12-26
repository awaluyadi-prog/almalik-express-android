package com.almalikexpress.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhatsAppTransferParserTest {
    @Test
    fun parsesExplicitIncomingTransferWithoutUsingBalanceAsAmount() {
        val parsed = WhatsAppTransferParser.parse(
            "تم استلام حوالة واردة، المبلغ: 5,000 ريال يمني، رقم المرجع: WA-2026-001، المرسل: أحمد"
        )
        assertEquals(5000.0, parsed?.amount ?: 0.0, 0.0)
        assertEquals("YER", parsed?.currency)
        assertEquals("WA-2026-001", parsed?.reference)
    }

    @Test
    fun doesNotClassifyOutgoingPurchaseOrPaymentAsIncoming() {
        assertNull(WhatsAppTransferParser.parse(
            "تم الدفع بنجاح، عملية شراء بقيمة 5,000 ريال يمني، المرجع: WA-OUT-001"
        ))
        assertNull(WhatsAppTransferParser.parse(
            "تم إرسال حوالة بمبلغ 5,000 ريال يمني، المرجع: WA-OUT-002"
        ))
    }

    @Test
    fun doesNotTreatUnclearGenericTransferTextAsIncoming() {
        assertNull(WhatsAppTransferParser.parse(
            "تحويل مبلغ 5,000 ريال يمني، المرجع: WA-UNCLEAR-001"
        ))
    }
}
