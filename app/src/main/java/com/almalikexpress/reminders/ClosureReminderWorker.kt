package com.almalikexpress.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.almalikexpress.data.LocalDatabase
import java.util.Calendar

class ClosureReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val db = LocalDatabase(applicationContext)
        return try {
            if (!db.isTodayClosed()) notify("daily_closure", 7101, "تذكير الإقفال اليومي", "راجع عمليات اليوم ثم نفّذ الإقفال اليومي.")
            val calendar = Calendar.getInstance()
            val lastDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
            if (calendar.get(Calendar.DAY_OF_MONTH) == lastDay && !db.isCurrentMonthClosed()) {
                notify("monthly_closure", 7102, "تذكير الإقفال الشهري", "اليوم آخر الشهر؛ راجع العمليات غير المكتملة ثم أقفل الشهر.")
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            db.close()
        }
    }

    private fun notify(channelId: String, id: Int, title: String, message: String) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(channelId, "تذكيرات الإقفال", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        manager.notify(id, notification)
    }
}
