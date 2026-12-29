package com.fastbridge

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class BridgeService : Service() {

    var hid: HidModule? = null
    var files: FileModule? = null

    companion object {
        @Volatile var instance: BridgeService? = null
        @Volatile var lastHidState: String = "Starting HID..."
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        hid = HidModule(this).also { h ->
            h.onState = { msg -> lastHidState = msg }
            h.start()
        }
        files = FileModule(this).also { it.startServer() }
        val n = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(1, n)
            }
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val ch = NotificationChannel("bridge", "Bridge", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        return NotificationCompat.Builder(this, "bridge")
            .setContentTitle("FastBridge running")
            .setContentText("Bluetooth HID + HTTP server")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .build()
    }

    override fun onDestroy() {
        instance = null
        files?.stopServer()
        super.onDestroy()
    }
}
