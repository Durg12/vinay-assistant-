package com.vinay.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView

// HINT: यह सर्विस बैटरी आइकन के कोने में अदृश्य Double-Tap बॉक्स, नीचे की 10% ग्लोइंग वेव और Partial WakeLock संभालती है
class VinayOverlayService : Service() {

    private var wm: WindowManager? = null
    private var batteryHotspotView: View? = null
    private var bottomWaveView: View? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())

    companion object {
        var instance: VinayOverlayService? = null
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        val notification = Notification.Builder(this, "vinay_overlay_ch")
            .setContentTitle("Vinaya System Service: Active")
            .setContentText("बैटरी-कॉर्नर डबल-टैप और बैकग्राउंड सेवा चालू है")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        startForeground(102, notification)

        // HINT: Partial WakeLock ताकि स्क्रीन बंद होने पर भी माइक और बैकग्राउंड काम न रुकें
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Vinaya::WakeLock").apply {
            acquire(10 * 60 * 1000L)
        }

        setupBatteryCornerHotspot()
    }

    // HINT: ऊपरी-दाएं कोने (बैटरी आइकन) पर Double-Tap पकड़ने वाला पारदर्शी बॉक्स
    private fun setupBatteryCornerHotspot() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            180, 120,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 0
            y = 0
        }

        val hotspot = View(this)
        hotspot.setBackgroundColor(Color.TRANSPARENT)

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                showBottomWaveOverlay()
                VinayAssistantPlugin.activeInstance?.let {
                    it.speakOut("जी बॉस, बोलिए")
                    it.triggerWakeFromOverlay()
                }
                return true
            }
        })

        hotspot.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            false
        }

        try {
            wm?.addView(hotspot, params)
            batteryHotspotView = hotspot
        } catch (_: Exception) {}
    }

    // HINT: किसी भी ऐप के ऊपर नीचे (Bottom 10%) से चमकती हुई नियोन पट्टी दिखाना
    fun showBottomWaveOverlay() {
        handler.post {
            if (bottomWaveView != null) return@post
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                220,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM
            }

            val tv = TextView(this).apply {
                text = "Vinaya सुन रही है..."
                setTextColor(Color.parseColor("#38BDF8"))
                textSize = 15f
                gravity = Gravity.CENTER
                background = GradientDrawable(
                    GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(Color.parseColor("#F00B1120"), Color.parseColor("#4438BDF8"), Color.TRANSPARENT)
                )
            }

            try {
                wm?.addView(tv, params)
                bottomWaveView = tv
                handler.postDelayed({ hideBottomWaveOverlay() }, 4500)
            } catch (_: Exception) {}
        }
    }

    fun hideBottomWaveOverlay() {
        handler.post {
            bottomWaveView?.let {
                try { wm?.removeView(it) } catch (_: Exception) {}
                bottomWaveView = null
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        batteryHotspotView?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        hideBottomWaveOverlay()
        if (wakeLock?.isHeld == true) wakeLock?.release()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("vinay_overlay_ch", "Vinaya Wake Service", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }
}
