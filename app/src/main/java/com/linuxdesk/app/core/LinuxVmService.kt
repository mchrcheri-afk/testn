package com.linuxdesk.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.linuxdesk.app.R

class LinuxVmService : Service() {

    companion object {
        const val CHANNEL_ID = "linuxdesk_vm_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "ACTION_START_VM"
        const val ACTION_STOP = "ACTION_STOP_VM"
        const val EXTRA_VM_NAME = "EXTRA_VM_NAME"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val vmName = intent?.getStringExtra(EXTRA_VM_NAME) ?: "Ubuntu Desktop"
                startForeground(NOTIFICATION_ID, buildNotification(vmName))
            }
        }
        return START_STICKY
    }

    private fun buildNotification(vmName: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LinuxDesk • الجلسة نشطة")
            .setContentText("نظام $vmName يعمل في الخلفية")
            .setSmallIcon(R.drawable.ic_linuxdesk_logo)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "جلسات أنظمة لينكس",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
