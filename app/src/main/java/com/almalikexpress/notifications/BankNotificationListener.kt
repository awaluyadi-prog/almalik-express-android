package com.almalikexpress.notifications

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * نقطة استقبال إشعارات الهاتف بعد منح المستخدم صلاحية Notification Access.
 * لا تُرسل الإشعارات إلى خادم؛ تتم المعالجة محلياً على الجهاز.
 * لاستخراج بيانات البنوك يجب إضافة قواعد موثقة ومختبرة لكل صيغة إشعار.
 */
class BankNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        // Intentionally no parsing or persistence until source formats are verified.
    }
}
