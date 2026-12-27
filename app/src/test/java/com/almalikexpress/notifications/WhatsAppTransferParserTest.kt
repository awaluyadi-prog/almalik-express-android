package com.almalikexpress.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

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
    fun classifiesOutgoingPaymentAndTransferAsOutgoing() {
        val purchase = WhatsAppTransferParser.parse(
            "تم الدفع بنجاح، عملية شراء بقيمة 5,000 ريال يمني، المرجع: WA-OUT-001"
        )
        assertEquals("صادر", purchase?.direction)
        val transfer = WhatsAppTransferParser.parse(
            "تم إرسال حوالة بمبلغ 5,000 ريال يمني، المرجع: WA-OUT-002"
        )
        assertEquals("صادر", transfer?.direction)
    }

    @Test
    fun flagsIncomingTransferWithoutDateForManualReview() {
        val parsed = WhatsAppTransferParser.parse(
            "تم استلام حوالة واردة، المبلغ: 5,000 ريال يمني، رقم المرجع: WA-DATE-MISSING-01، المرسل: أحمد"
        )
        assertEquals(true, parsed?.dateMissing)
    }

    @Test
    fun doesNotTreatUnclearGenericTransferTextAsIncoming() {
        assertNull(WhatsAppTransferParser.parse(
            "تحويل مبلغ 5,000 ريال يمني، المرجع: WA-UNCLEAR-001"
        ))
        assertNull(WhatsAppTransferParser.parse(
            "استلام قيمة مشتريات 5,000 ريال يمني، المرجع: WA-UNCLEAR-002"
        ))
    }
 
    @Test
    fun parsesShellanMerchantPurchaseDepositForwardedFromPersonalWhatsApp() {
        val parsed = WhatsAppTransferParser.parse(
            """عزيزي التاجر: بلال غانم
تم إيداع مبلغ 250.00 ريال سعودي في حساب نقطة البيع الخاص بكم، مقابل عملية دفع مشتريات من العميل: وليد احمد عبده.
رقم المرجع: 89451203
التاريخ: 2026/12/27 - 05:01 ص
شكراً لاستخدامكم محفظة شلن"""
        )
        assertEquals("وارد", parsed?.direction)
        assertEquals(250.0, parsed?.amount ?: 0.0, 0.0)
        assertEquals("SAR", parsed?.currency)
        assertEquals("89451203", parsed?.reference)
        assertEquals("وليد احمد عبده", parsed?.sender)
        val expected = SimpleDateFormat("yyyy/M/d H:mm", Locale.US).parse("2026/12/27 5:01")!!.time
        assertEquals(expected, parsed?.createdAt)
    }
    
    @Test
    fun prefersLabelledTransactionAmountWhenBalanceAppearsEarlier() {
        val parsed = WhatsAppTransferParser.parse(
            "رصيدك السابق 20,000 ريال يمني. تم استلام حوالة واردة، المبلغ: 5,000 ريال يمني، رقم المرجع: WA-LABEL-001"
        )
        assertEquals(5000.0, parsed?.amount ?: 0.0, 0.0)
        assertEquals("WA-LABEL-001", parsed?.reference)
    }

    @Test
    fun rejectsMultipleUnlabelledMoneyValuesAsAmbiguous() {
        val parsed = WhatsAppTransferParser.parse(
            "تم استلام حوالة واردة 5,000 ريال يمني، رصيدك الحالي 20,000 ريال يمني، المرجع: WA-AMBIG-001"
        )
        assertNull(parsed)
    }

    @Test
    fun normalizesArabicIndicDigitsAndSeparatorsInTransactionAmount() {
        val parsed = WhatsAppTransferParser.parse(
            "تم استلام حوالة واردة، المبلغ: ٥٬٢٥٠٫٥٠ ريال يمني، رقم المرجع: WA-ARABIC-001"
        )
        assertEquals(5250.50, parsed?.amount ?: 0.0, 0.0)
        assertEquals("YER", parsed?.currency)
    }
}
