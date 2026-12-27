package com.almalikexpress.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSourceFilterTest {
    @Test
    fun blocksTheConfiguredDefaultSmsApplication() {
        assertTrue(
            NotificationSourceFilter.isSmsSource(
                packageName = "com.vendor.chat",
                applicationLabel = "Chat",
                defaultSmsPackage = "com.vendor.chat"
            )
        )
    }

    @Test
    fun blocksKnownSmsClientsEvenWhenTheyAreNotTheDefault() {
        assertTrue(
            NotificationSourceFilter.isSmsSource(
                packageName = "com.google.android.apps.messaging",
                applicationLabel = "Messages",
                defaultSmsPackage = "com.other.sms"
            )
        )
    }

    @Test
    fun blocksEveryPackageDiscoveredAsAnSmsHandler() {
        assertTrue(
            NotificationSourceFilter.isSmsSource(
                packageName = "com.thirdparty.client",
                applicationLabel = "Client",
                defaultSmsPackage = null,
                smsCapablePackages = setOf("com.thirdparty.client")
            )
        )
    }

    @Test
    fun blocksSmsApplicationsIdentifiedByTheirVisibleName() {
        assertTrue(
            NotificationSourceFilter.isSmsSource(
                packageName = "com.vendor.inbox",
                applicationLabel = "الرسائل",
                defaultSmsPackage = null
            )
        )
        assertTrue(
            NotificationSourceFilter.isSmsSource(
                packageName = "com.vendor.messages",
                applicationLabel = "Inbox",
                defaultSmsPackage = null
            )
        )
    }

    @Test
    fun doesNotBlockWhatsAppOrRecognizedWalletApplications() {
        assertFalse(
            NotificationSourceFilter.isSmsSource(
                packageName = "com.whatsapp",
                applicationLabel = "WhatsApp",
                defaultSmsPackage = "com.android.messaging"
            )
        )
        assertFalse(
            NotificationSourceFilter.isSmsSource(
                packageName = "com.alqutaibi.wallet",
                applicationLabel = "القطيبي",
                defaultSmsPackage = "com.android.messaging"
            )
        )
    }
}
