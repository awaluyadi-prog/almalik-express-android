package com.almalikexpress.notifications

import org.junit.Assert.*
import org.junit.Test

class WhatsAppTransferParserTest {
    @Test fun parsesIncomingDeposit() {
        val parsed = WhatsAppTransferParser.parse(
            "تم إيداع مبلغ ٢٥,٠٠٠ ريال يمني من: وليد أحمد عبده محمد رقم المرجع: 967737052218"
        )
        assertNotNull(parsed)
        assertEquals("وارد", parsed!!.direction)
        assertEquals(25000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("967737052218", parsed.reference)
    }

    @Test fun parsesOutgoingPurchaseWithoutTurningItIntoIncoming() {
        val parsed = WhatsAppTransferParser.parse(
            "تمت عملية دفع قيمة المشتريات 2,500 ريال يمني التاجر: متجر الكيف رقم العملية: 5217378"
        )
        assertNotNull(parsed)
        assertEquals("صادر", parsed!!.direction)
        assertEquals(2500.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("متجر الكيف", parsed.sender)
    }

    @Test fun parsesOutgoingDeductionInSaudiRiyal() {
        val parsed = WhatsAppTransferParser.parse(
            "تم خصم مبلغ: 200 ريال سعودي من حسابك لصالح متجر النور"
        )
        assertNotNull(parsed)
        assertEquals("صادر", parsed!!.direction)
        assertEquals(200.0, parsed.amount, 0.0)
        assertEquals("SAR", parsed.currency)
    }

    @Test fun assemblesAdjacentPartsOfOneWhatsAppTransaction() {
        val parsed = WhatsAppTransferParser.parseFragments(listOf(
            "تم إيداع مبلغ 500 ريال يمني",
            "من: وليد أحمد عبده محمد رقم المرجع: 12345"
        ))
        assertNotNull(parsed)
        assertEquals("وارد", parsed!!.direction)
        assertEquals(500.0, parsed.amount, 0.0)
        assertEquals("وليد أحمد عبده محمد", parsed.sender)
        assertEquals("12345", parsed.reference)
    }

    @Test fun doesNotJoinTwoIndividuallyCompleteWhatsAppTransactions() {
        val first = "تم إيداع مبلغ 500 ريال يمني من: وليد رقم المرجع: 12345"
        val second = "تم إيداع مبلغ 700 ريال يمني من: أحمد رقم المرجع: 67890"
        assertNull(WhatsAppTransferParser.parseFragments(listOf(first, second)))
    }

    @Test fun doesNotJoinFragmentsWhenTheyContainMultipleTransactionAmounts() {
        assertNull(WhatsAppTransferParser.parseFragments(listOf(
            "تم إيداع مبلغ 500 ريال يمني",
            "تم إيداع مبلغ 700 ريال يمني من: وليد رقم المرجع: 12345"
        )))
    }

    @Test fun rejectsAmbiguousDirectionAndGenericPaymentWords() {
        assertNull(WhatsAppTransferParser.parse("تمت عملية دفع أو تم استلام مبلغ 500 ريال يمني"))
        assertNull(WhatsAppTransferParser.parse("تمت عملية مالية بمبلغ 500 ريال يمني"))
        assertNull(WhatsAppTransferParser.parse("Payment of 25 USD"))
    }

    @Test fun doesNotMistakeBalanceForTransactionAmount() {
        assertNull(WhatsAppTransferParser.parse(
            "تمت عملية دفع ناجحة. رصيدك الحالي 5,000 ريال يمني"
        ))
    }

    @Test fun excludesTheShellanPurchasesDepositWording() {
        assertNull(WhatsAppTransferParser.parse(
            "إيداع تم إرساله من شلن مشتريات بمبلغ 10,000 ريال يمني"
        ))
    }

    @Test fun rejectsUnknownCurrencyAndZeroAmount() {
        assertNull(WhatsAppTransferParser.parse("تم إيداع مبلغ 50 دينار من وليد"))
        assertNull(WhatsAppTransferParser.parse("تم إيداع مبلغ 0 ريال يمني"))
    }
}
