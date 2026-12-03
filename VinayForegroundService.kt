package com.vinay.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder

// HINT: यह सर्विस असिस्टेंट को 24/7 बैकग्राउंड में ज़िंदा रखती है ताकि कॉल आने या बटन दबाने पर यह तुरंत बोले
class VinayForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = Notification.Builder(this, "vinay_bg_channel")
            .setContentTitle("Vinay Assistant सक्रिय है")
            .setContentText("बॉस की आवाज़ और कॉल निगरानी चालू है")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        startForeground(101, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // HINT: Google AI Studio यहाँ Sherpa-ONNX ऑफलाइन STT/TTS और 24-घंटे WorkManager मेमोरी क्लीनअप जोड़ेगा
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "vinay_bg_channel",
                "Vinay Background Service",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
