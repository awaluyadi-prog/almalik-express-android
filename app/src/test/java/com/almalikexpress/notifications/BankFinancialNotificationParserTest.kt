package com.almalikexpress.notifications

import org.junit.Assert.*
import org.junit.Test

class BankFinancialNotificationParserTest {
    @Test fun parsesEastBankAccountDepositVoucher() {
        val parsed = BankFinancialNotificationParser.parse("""
            بنك الشرق اليمني للتمويل الأصغر الإسلامي
            SYB
            إيداع الى الحساب
            تاريخ السند: 12/4/2026
            رقم السند: 2679689
            الحساب: 411126914 (بلال عبدالغني أحمد علي)
            الإيداع: 10,000 (عشرة آلاف ريال يمني)
            المودع: عبدالرحيم جمال عبدالله العصري
        """.trimIndent())
        assertNotNull(parsed)
        assertEquals("بنك الشرق اليمني", parsed!!.source)
        assertEquals("وارد", parsed.direction)
        assertEquals(10000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("2679689", parsed.reference)
        assertEquals("عبدالرحيم جمال عبدالله العصري", parsed.party)
        assertTrue(parsed.dateMissing)
    }

    @Test fun parsesWalletAmountAddedToAccount() {
        val parsed = BankFinancialNotificationParser.parse(
            "محفظة شلن: تمت إضافة مبلغ ٥٠,٠٠٠ ريال يمني إلى حسابك رقم المرجع: 15002219"
        )
        assertNotNull(parsed)
        assertEquals("محفظة شلن", parsed!!.source)
        assertEquals("وارد", parsed.direction)
        assertEquals(50000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
    }

    @Test fun parsesApprovedEasyCashSampleAsOutgoingYemeniRial() {
        val parsed = BankFinancialNotificationParser.parse(
            "إيزي كاش - تمت عملية دفع مبلغ 2,500 ريال من: حسين عبدالحكيم محمد مجاهد غالب قيد 5217378"
        )
        assertNotNull(parsed)
        assertEquals("صادر", parsed!!.direction)
        assertEquals(2500.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("5217378", parsed.reference)
    }

    @Test fun parsesApprovedHasebPurchaseAsIncomingAndLeavesMissingPartyForReview() {
        val parsed = BankFinancialNotificationParser.parse(
            "Haseb Payment - مبلغ 8,000 ريال مقابل مشتريات ملك الكيف المرجع FT26338D7CCJ"
        )
        assertNotNull(parsed)
        assertEquals("وارد", parsed!!.direction)
        assertEquals(8000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("FT26338D7CCJ", parsed.reference)
        assertTrue(parsed.party.isBlank())
    }

    @Test fun parsesEasyCashPurchaseWhenCurrencyIsExplicit() {
        val parsed = BankFinancialNotificationParser.parse(
            "إيزي كاش - تمت عملية دفع مبلغ 2,500 ريال يمني من: حسين عبدالحكيم محمد مجاهد غالب قيد 5217378"
        )
        assertNotNull(parsed)
        assertEquals("إيزي كاش", parsed!!.source)
        assertEquals("صادر", parsed.direction)
        assertEquals(2500.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("حسين عبدالحكيم محمد مجاهد غالب", parsed.party)
        assertEquals("5217378", parsed.reference)
    }

    @Test fun parsesHasebPurchaseOnlyWhenCurrencyIsExplicit() {
        val parsed = BankFinancialNotificationParser.parse(
            "Haseb Payment - مبلغ 8,000 ريال يمني مقابل مشتريات ملك الكيف المرجع FT26338D7CCJ"
        )
        assertNotNull(parsed)
        assertEquals("Haseb Payment", parsed!!.source)
        assertEquals("وارد", parsed.direction)
        assertEquals(8000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("FT26338D7CCJ", parsed.reference)
        assertTrue(parsed.party.isBlank())
    }

    @Test fun recognizesAlQutaibiAsTheSameShellanSource() {
        val parsed = BankFinancialNotificationParser.parse(
            "مصرف القطيبي - تمت إضافة مبلغ 1,000 ريال يمني إلى حسابك"
        )
        assertNotNull(parsed)
        assertEquals("محفظة شلن", parsed!!.source)
        assertEquals("وارد", parsed.direction)
        assertEquals(1000.0, parsed.amount, 0.0)
    }

    @Test fun parsesKuraimiPurchaseAsOutgoing() {
        val parsed = BankFinancialNotificationParser.parse(
            "بنك الكريمي - تمت عملية دفع قيمة المشتريات 2,500 ريال يمني التاجر: متجر الكيف رقم العملية: 5217378"
        )
        assertNotNull(parsed)
        assertEquals("بنك الكريمي", parsed!!.source)
        assertEquals("صادر", parsed.direction)
        assertEquals(2500.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("5217378", parsed.reference)
        assertEquals("متجر الكيف", parsed.party)
    }

    @Test fun parsesSharqDebitInSaudiRiyal() {
        val parsed = BankFinancialNotificationParser.parse(
            "بنك الشرق اليمني - تم خصم المبلغ المدفوع: 200 ريال سعودي من الحساب"
        )
        assertNotNull(parsed)
        assertEquals("صادر", parsed!!.direction)
        assertEquals(200.0, parsed.amount, 0.0)
        assertEquals("SAR", parsed.currency)
    }

    @Test fun rejectsAmbiguousAndUnrelatedNotifications() {
        assertNull(BankFinancialNotificationParser.parse(
            "بنك الشرق اليمني تمت عملية دفع أو إيداع مبلغ 500 ريال يمني"
        ))
        assertNull(BankFinancialNotificationParser.parse(
            "بنك الكريمي تم إشعارك بعملية ناجحة"
        ))
        assertNull(BankFinancialNotificationParser.parse(
            "محفظة شلن إيداع تم إرساله من شلن مشتريات بمبلغ 10,000 ريال يمني"
        ))
    }

    @Test fun rejectsBalanceOnlyAmount() {
        assertNull(BankFinancialNotificationParser.parse(
            "بنك الكريمي تمت عملية دفع ناجحة ورصيدك الحالي 5,000 ريال يمني"
        ))
    }

    @Test
    fun recognizesShellanMerchantPurchaseDepositAsIncomingNotOutgoing() {
        val parsed = BankFinancialNotificationParser.parse(
            """عزيزي التاجر: بلال غانم
تم إيداع مبلغ 250.00 ريال سعودي في حساب نقطة البيع الخاص بكم، مقابل عملية دفع مشتريات من العميل: وليد احمد عبده.
رقم المرجع: 89451203
التاريخ: 2026/12/27 - 05:01 ص
شكراً لاستخدامكم محفظة شلن"""
        )
        assertNotNull(parsed)
        assertEquals("محفظة شلن", parsed!!.source)
        assertEquals("وارد", parsed.direction)
        assertEquals("وليد احمد عبده", parsed.party)
        assertEquals(250.0, parsed.amount, 0.0)
        assertEquals("SAR", parsed.currency)
        assertEquals("89451203", parsed.reference)
        assertEquals(false, parsed.dateMissing)
    }

    @Test fun parsesKuraimiDepositWithDateTimeLabel() {
        val parsed = BankFinancialNotificationParser.parse("""
            بنك الكريمي الإسلامي
            تم إيداع مبلغ 125,000 ريال يمني في حسابكم.
            اسم المودع: أحمد محمد حسن
            رقم المرجع: 628194735
            تاريخ ووقت التحويل: 28/12/2026 - 02:15
        """.trimIndent())
        assertNotNull(parsed)
        assertEquals("بنك الكريمي", parsed!!.source)
        assertEquals("وارد", parsed.direction)
        assertEquals(125000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("628194735", parsed.reference)
        assertFalse(parsed.dateMissing)
    }

    @Test fun missingOperationDateUsesReceiptTimeAndRemainsForReview() {
        val before = System.currentTimeMillis()
        val parsed = BankFinancialNotificationParser.parse(
            "بنك الشرق - تم إيداع مبلغ 75,000 ريال يمني في حسابكم بنجاح. اسم المحول: صالح علي محمد رقم العملية: 582741963"
        )
        val after = System.currentTimeMillis()
        assertNotNull(parsed)
        assertTrue(parsed!!.dateMissing)
        assertTrue(parsed.createdAt in before..after)
    }

    @Test fun parsesSharqDepositWithTimeBeforeDate() {
        val parsed = BankFinancialNotificationParser.parse("""
            بنك الشرق
            تم إيداع مبلغ 75,000 ريال يمني في حسابكم بنجاح.
            اسم المحول: صالح علي محمد
            رقم العملية: 582741963
            تاريخ التحويل: 02:25 28/12/2026
        """.trimIndent())
        assertNotNull(parsed)
        assertEquals("بنك الشرق اليمني", parsed!!.source)
        assertEquals("وارد", parsed.direction)
        assertEquals(75000.0, parsed.amount, 0.0)
        assertEquals("YER", parsed.currency)
        assertEquals("582741963", parsed.reference)
        assertEquals("صالح علي محمد", parsed.party)
        assertFalse(parsed.dateMissing)
    }
}
