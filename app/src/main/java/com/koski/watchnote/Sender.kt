package com.koski.watchnote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/** Posts one chunk as a phone notification; Mi Fitness relays it to the watch. */
class Sender(private val context: Context) {

    private val manager: NotificationManager
        get() = context.getSystemService(NotificationManager::class.java)

    private val postedIds = mutableListOf<Int>()

    fun ensureChannel() {
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Сообщения на часы", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    fun canNotify(): Boolean = manager.areNotificationsEnabled()

    fun post(id: Int, title: String, text: String) {
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .build()
        manager.notify(id, notification)
        postedIds.add(id)
    }

    fun clearAll() {
        for (id in postedIds) manager.cancel(id)
        postedIds.clear()
    }

    companion object {
        const val CHANNEL_ID = "watch_chunks"
    }
}
