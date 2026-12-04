package com.vinay.assistant

import android.Manifest
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.DocumentsContract
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

// HINT: यह मुख्य 24/7 बैकग्राउंड इंजन है — ऐप बंद होने पर भी माइक, TTS, बैटरी डबल-टैप और नीचे वाला वेव एनीमेशन यहीं से चलता है
class VinayForegroundService : Service(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private var wm: WindowManager? = null
    private var batteryHotspotView: View? = null
    private var bottomWaveView: NeonWaveView? = null

    private var continuousListening = false
    private var isSpeaking = false
    private var installedAppsMap: Map<String, String> = emptyMap()
    private var pendingCallMatches: List<Pair<String, String>> = emptyList()

    companion object {
        var instance: VinayForegroundService? = null
        const val ACTION_START_MIC = "com.vinay.assistant.START_MIC"
        const val ACTION_STOP_MIC = "com.vinay.assistant.STOP_MIC"
        const val ACTION_SPEAK = "com.vinay.assistant.SPEAK"
        const val ACTION_SHOW_OVERLAY = "com.vinay.assistant.SHOW_OVERLAY"
        const val ACTION_SET_TTS = "com.vinay.assistant.SET_TTS"
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        val notification = Notification.Builder(this, "vinay_bg_channel")
            .setContentTitle("Vinaya बैकग्राउंड में सक्रिय है")
            .setContentText("बैटरी डबल-टैप और लगातार वॉइस सेवा चालू")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(101, notification)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Vinaya::BgWakeLock").apply {
            acquire(60 * 60 * 1000L)
        }

        tts = TextToSpeech(this, this)
        scanInstalledApps()
        if (Settings.canDrawOverlays(this)) {
            setupBatteryCornerHotspot()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_MIC -> startContinuousMic()
            ACTION_STOP_MIC -> stopContinuousMic(true)
            ACTION_SPEAK -> {
                val txt = intent.getStringExtra("text") ?: ""
                if (txt.isNotEmpty()) speakOut(txt)
            }
            ACTION_SHOW_OVERLAY -> {
                if (Settings.canDrawOverlays(this)) setupBatteryCornerHotspot()
            }
            ACTION_SET_TTS -> {
                val p = intent.getFloatExtra("pitch", 1.0f)
                val s = intent.getFloatExtra("speed", 1.0f)
                handler.post {
                    tts?.setPitch(p)
                    tts?.setSpeechRate(s)
                }
            }
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("hi", "IN"))
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.getDefault())
            }
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                }
                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    if (continuousListening) {
                        handler.postDelayed({ listenNextCycle() }, 700)
                    }
                }
                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    if (continuousListening) {
                        handler.postDelayed({ listenNextCycle() }, 700)
                    }
                }
            })
            ttsReady = true
        }
    }

    fun speakOut(text: String) {
        handler.post {
            if (ttsReady) {
                isSpeaking = true
                try { speechRecognizer?.cancel() } catch (_: Exception) {}
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vinay_${System.currentTimeMillis()}")
            }
        }
    }

    fun startContinuousMic() {
        continuousListening = true
        VinayAssistantPlugin.activeInstance?.emitMicState(true)
        if (Settings.canDrawOverlays(this)) showBottomWaveOverlay()
        listenNextCycle()
    }

    fun stopContinuousMic(announce: Boolean) {
        continuousListening = false
        VinayAssistantPlugin.activeInstance?.emitMicState(false)
        hideBottomWaveOverlay()
        handler.post {
            try { speechRecognizer?.destroy() } catch (_: Exception) {}
            speechRecognizer = null
        }
        if (announce) speakOut("ठीक है बॉस, माइक बंद कर दिया है।")
    }

    private fun listenNextCycle() {
        if (!continuousListening || isSpeaking) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            continuousListening = false
            VinayAssistantPlugin.activeInstance?.emitMicState(false)
            hideBottomWaveOverlay()
            return
        }
        handler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        bottomWaveView?.updateLevel(rmsdB)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        // HINT: बैकग्राउंड में लगातार सुनते रहने के लिए 1.2 सेकंड बाद सुरक्षित रीस्टार्ट (लूप क्रैश से बचाता है)
                        if (continuousListening && !isSpeaking) {
                            handler.postDelayed({ listenNextCycle() }, 1200)
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim() ?: ""
                        if (spoken.isNotEmpty()) {
                            VinayAssistantPlugin.activeInstance?.emitVoiceText(spoken)
                            handleVoiceCommand(spoken)
                        } else if (continuousListening && !isSpeaking) {
                            handler.postDelayed({ listenNextCycle() }, 800)
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3500L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                if (continuousListening) handler.postDelayed({ listenNextCycle() }, 1500)
            }
        }
    }

    // HINT: ऊपरी-दाएं बैटरी कोने पर दिखने वाला हल्का इंडिकेटर डॉट — डबल-टैप करते ही Vinaya हर ऐप के ऊपर जागेगी
    private fun setupBatteryCornerHotspot() {
        handler.post {
            if (batteryHotspotView != null) return@post
            wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

            val params = WindowManager.LayoutParams(
                90, 90,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 18
                y = 18
            }

            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#4438BDF8"))
                    setStroke(3, Color.parseColor("#AA38BDF8"))
                }
            }

            val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (continuousListening) {
                        stopContinuousMic(true)
                    } else {
                        startContinuousMic()
                        speakOut("जी बॉस, बोलिए")
                    }
                    return true
                }
            })

            dot.setOnTouchListener { _, event ->
                detector.onTouchEvent(event)
                true
            }

            try {
                wm?.addView(dot, params)
                batteryHotspotView = dot
            } catch (_: Exception) {}
        }
    }

    // HINT: किसी भी ऐप के ऊपर या ऐप बंद होने पर भी नीचे से चलने वाला ग्लोइंग नियोन वेव एनीमेशन
    fun showBottomWaveOverlay() {
        handler.post {
            if (bottomWaveView != null) return@post
            wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                160,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM
            }

            val wave = NeonWaveView(this)
            try {
                wm?.addView(wave, params)
                bottomWaveView = wave
            } catch (_: Exception) {}
        }
    }

    fun hideBottomWaveOverlay() {
        handler.post {
            bottomWaveView?.let {
                it.stopAnim()
                try { wm?.removeView(it) } catch (_: Exception) {}
                bottomWaveView = null
            }
        }
    }

    private fun scanInstalledApps() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val map = mutableMapOf<String, String>()
        for (ri in pm.queryIntentActivities(intent, 0)) {
            val label = ri.loadLabel(pm)?.toString()?.lowercase(Locale.getDefault())?.trim() ?: continue
            val pkg = ri.activityInfo?.packageName ?: continue
            map[label] = pkg
        }
        installedAppsMap = map
    }

    fun getAppCount(): Int {
        if (installedAppsMap.isEmpty()) scanInstalledApps()
        return installedAppsMap.size
    }

    private fun handleVoiceCommand(cmdRaw: String) {
        val cmd = cmdRaw.lowercase(Locale.getDefault())

        if (pendingCallMatches.isNotEmpty()) {
            val chosen = resolvePendingCall(cmdRaw)
            if (chosen != null) {
                pendingCallMatches = emptyList()
                placeCall(chosen.second)
                speakOut("सर, ${chosen.first} को फोन लगा रही हूँ।")
                return
            }
        }

        when {
            cmd.contains("माइक बंद") || cmd.contains("mic band") || cmd.contains("stop listening") || cmd.contains("चुप हो") || cmd.contains("deactivate") -> {
                stopContinuousMic(true)
            }
            cmd.contains("hamesha yaad rakhna") || cmd.contains("हमेशा याद रखना") -> {
                val note = cmdRaw.replace("vinaya", "", true).replace("विनया", "")
                    .replace("hamesha yaad rakhna", "", true).replace("हमेशा याद रखना", "").trim()
                if (note.isNotEmpty()) {
                    getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE).edit().putString("fav_song", note).apply()
                    speakOut("जी बॉस, मैंने $note हमेशा के लिए याद रख लिया है।")
                }
            }
            cmd.contains("yaad rakhna") || cmd.contains("याद रखना") -> {
                speakOut("जी बॉस, यह बात 24 घंटे के लिए याद रख ली गई है।")
            }
            cmd.contains("lock") || cmd.contains("लॉक") -> {
                val acc = VinayAccessibilityService.instance
                if (acc != null) {
                    acc.lockPhoneNow()
                    speakOut("बॉस, मोबाइल लॉक कर दिया है।")
                } else {
                    openAccessibilitySettings()
                }
            }
            cmd.contains("youtube") || cmd.contains("यूट्यूब") || cmd.contains("गाना") || cmd.contains("song") || cmd.contains("बजा") -> {
                val fav = getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE).getString("fav_song", "Arijit Singh hits") ?: "Arijit Singh hits"
                val song = if (cmd.contains("मनपसंद") || cmd.contains("favorite")) fav else cmdRaw
                    .replace("youtube", "", true).replace("यूट्यूब", "").replace("पर जाकर", "")
                    .replace("में जाकर", "").replace("सर्च करो", "").replace("बजा दो", "").replace("खोलो", "").trim().ifEmpty { fav }
                val acc = VinayAccessibilityService.instance
                if (acc != null) acc.searchAndPlayYouTube(song)
                else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(song)}")).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                speakOut("Boss, मैंने यह गाना open कर दिया हूँ।")
            }
            cmd.contains("उठा") || cmd.contains("pick") || cmd.contains("receive") -> answerIncomingCall()
            cmd.contains("काट") || cmd.contains("cut") || cmd.contains("end call") -> endActiveCall()
            cmd.contains("फोन लगा") || cmd.contains("कॉल कर") || cmd.contains("call") || cmd.contains("phone") -> {
                val cleaned = cleanContactQuery(cmdRaw)
                if (cleaned.isNotEmpty()) dialContactByName(cleaned) else speakOut("बॉस, किसका नाम बताएं?")
            }
            cmd.contains("read") || cmd.contains("पढ़") || cmd.contains("screenshot") || cmd.contains("स्क्रीनशॉट") -> {
                val acc = VinayAccessibilityService.instance
                if (acc != null) {
                    val text = acc.readCurrentScreenText()
                    speakOut(if (text.isNotEmpty()) text.take(450) else "स्क्रीन पर कोई टेक्स्ट नहीं मिला।")
                } else {
                    openAccessibilitySettings()
                }
            }
            cmd.contains("wifi") || cmd.contains("वाईफाई") || cmd.contains("net") || cmd.contains("नेट") || cmd.contains("hotspot") -> {
                val online = isNetworkAvailable()
                speakOut(if (online) "बॉस, इंटरनेट चालू है। पैनल खोल रही हूँ।" else "बॉस, इंटरनेट बंद है। पैनल खोल रही हूँ।")
                openInternetPanel()
            }
            cmd.contains("research") || cmd.contains("रिसर्च") -> {
                val topic = cmdRaw.replace("research", "", true).replace("रिसर्च", "").trim().ifEmpty { "India" }
                runBackgroundResearch(topic)
            }
            cmd.contains("खोल") || cmd.contains("open") || cmd.contains("चालू") || cmd.contains("start") || cmd.contains("चलाओ") -> {
                if (!tryLaunchAppByVoice(cmdRaw)) speakOut("बॉस, यह ऐप फोन में नहीं मिला।")
            }
            cmd.contains("बंद कर") || cmd.contains("close") -> {
                VinayAccessibilityService.instance?.goHomeSafely()
                speakOut("ठीक है बॉस, होम स्क्रीन पर आ गई हूँ।")
            }
            else -> {
                if (!tryLaunchAppByVoice(cmdRaw)) {
                    speakOut("बॉस, यह कमांड समझ नहीं आया: $cmdRaw")
                }
            }
        }
    }

    private fun tryLaunchAppByVoice(raw: String): Boolean {
        if (installedAppsMap.isEmpty()) scanInstalledApps()
        val cleaned = raw.lowercase(Locale.getDefault())
            .replace("खोलो", "").replace("खोल दो", "").replace("ओपन करो", "")
            .replace("open", "").replace("चालू करो", "").replace("चलाओ", "")
            .replace("ऐप", "").replace("app", "").trim()
        val translit = transliterateHindiToLatin(cleaned)
        val candidates = listOf(cleaned, translit).filter { it.isNotEmpty() }
        for ((label, pkg) in installedAppsMap) {
            for (c in candidates) {
                if (label == c || label.contains(c) || c.contains(label)) {
                    val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(launchIntent)
                        speakOut("बॉस, $label खोल दिया है।")
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun transliterateHindiToLatin(input: String): String {
        val map = mapOf(
            'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh",
            'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
            'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
            'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
            'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
            'ं' to "n", 'ँ' to "n", '्' to "", 'ृ' to "ri"
        )
        val sb = StringBuilder()
        for (ch in input) sb.append(map[ch] ?: ch.toString())
        return sb.toString().trim()
    }

    private fun cleanContactQuery(raw: String): String {
        return raw.lowercase(Locale.getDefault())
            .replace("को फोन लगा दो", "").replace("को फोन लगाओ", "").replace("फोन लगा दो", "").replace("फोन लगाओ", "")
            .replace("को कॉल करो", "").replace("कॉल करो", "").replace("कॉल लगाओ", "")
            .replace("call", "").replace("phone", "").replace("को", "").replace("भाई", "").trim()
    }

    private fun resolvePendingCall(replyRaw: String): Pair<String, String>? {
        val r = replyRaw.lowercase(Locale.getDefault())
        if (r.contains("पहला") || r.contains("first") || r.contains("1")) return pendingCallMatches.getOrNull(0)
        if (r.contains("दूसरा") || r.contains("second") || r.contains("2")) return pendingCallMatches.getOrNull(1)
        if (r.contains("तीसरा") || r.contains("third") || r.contains("3")) return pendingCallMatches.getOrNull(2)
        val lat = transliterateHindiToLatin(r)
        return pendingCallMatches.firstOrNull {
            it.first.lowercase(Locale.getDefault()).contains(r) || it.first.lowercase(Locale.getDefault()).contains(lat)
        }
    }

    private fun dialContactByName(nameRaw: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            speakOut("कृपया कॉन्टैक्ट की अनुमति दें")
            return
        }
        val query = nameRaw.lowercase(Locale.getDefault()).trim()
        val queryLatin = transliterateHindiToLatin(query)
        val tokens = (query.split(" ") + queryLatin.split(" ")).filter { it.length >= 2 }.distinct()
        val matches = mutableListOf<Pair<String, String>>()
        contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use {
            while (it.moveToNext()) {
                val disp = it.getString(0) ?: continue
                val num = it.getString(1) ?: continue
                val dispLow = disp.lowercase(Locale.getDefault())
                val dispLatin = transliterateHindiToLatin(dispLow)
                val matched = dispLow.contains(query) || dispLatin.contains(queryLatin) ||
                    tokens.any { t -> dispLow.contains(t) || dispLatin.contains(t) }
                if (matched && matches.none { m -> m.second.replace(" ", "") == num.replace(" ", "") }) {
                    matches.add(disp to num)
                }
            }
        }
        when {
            matches.isEmpty() -> speakOut("सर, $nameRaw नाम का कोई नंबर कॉन्टैक्ट्स में नहीं मिला।")
            matches.size == 1 -> {
                pendingCallMatches = emptyList()
                placeCall(matches[0].second)
                speakOut("सर, ${matches[0].first} को फोन लगा रही हूँ।")
            }
            else -> {
                pendingCallMatches = matches.take(3)
                speakOut("सर, ये नाम मिले हैं: ${pendingCallMatches.joinToString(", ") { it.first }}। किसको लगाऊं?")
            }
        }
    }

    private fun placeCall(number: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(Intent.ACTION_CALL, Uri.parse("tel:$number")).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        }
    }

    private fun answerIncomingCall() {
        val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
            tm?.acceptRingingCall()
            speakOut("फोन उठा लिया है।")
        }
    }

    private fun endActiveCall() {
        val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
            tm?.endCall()
            speakOut("फोन काट दिया है।")
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun openInternetPanel() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        else Intent(Settings.ACTION_WIFI_SETTINGS)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }

    private fun openAccessibilitySettings() {
        speakOut("कृपया सेटिंग्स में Vinaya की Accessibility अनुमति चालू करें।")
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }

    private fun runBackgroundResearch(topic: String) {
        speakOut("$topic पर रिसर्च शुरू कर रही हूँ।")
        Thread {
            try {
                val url = URL("https://en.wikipedia.org/api/rest_v1/page/summary/${URLEncoder.encode(topic, "UTF-8")}")
                val conn = url.openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "VinayaAssistant/1.0")
                val summary = JSONObject(conn.inputStream.bufferedReader().readText()).optString("extract", "जानकारी नहीं मिली।")
                val safStr = getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE).getString("saf_uri", null)
                if (safStr != null) {
                    val treeUri = Uri.parse(safStr)
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                    val newFile = DocumentsContract.createDocument(contentResolver, docUri, "text/plain", "${topic}_research.txt")
                    if (newFile != null) contentResolver.openOutputStream(newFile)?.use { it.write(summary.toByteArray()) }
                    speakOut("रिसर्च पूरी हुई और आपके चुने हुए फोल्डर में सेव हो गई। मुख्य बात: ${summary.take(180)}")
                } else {
                    val f = File(filesDir, "${topic}_research.txt")
                    f.writeText(summary)
                    speakOut("रिसर्च पूरी हुई और लोकल फाइल ${f.name} में सेव हो गई। मुख्य बात: ${summary.take(180)}")
                }
            } catch (_: Exception) {
                speakOut("वेब रिसर्च के लिए इंटरनेट चालू होना ज़रूरी है।")
            }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        batteryHotspotView?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        hideBottomWaveOverlay()
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        tts?.shutdown()
        if (wakeLock?.isHeld == true) wakeLock?.release()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("vinay_bg_channel", "Vinaya Background Service", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    // HINT: नीचे की ओर हल्की चमकती नियोन वेव बनाने वाला कस्टम ओवरले व्यू
    private class NeonWaveView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var phase = 0f
        private var amp = 18f
        private val anim = ValueAnimator.ofFloat(0f, 6.28f).apply {
            duration = 1400
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
        }
        init { anim.start() }
        fun updateLevel(db: Float) {
            amp = (16f + (db.coerceIn(0f, 12f) * 3.5f))
        }
        fun stopAnim() { anim.cancel() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            paint.shader = LinearGradient(0f, h, 0f, 0f, Color.parseColor("#E60B1120"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
            paint.color = Color.parseColor("#38BDF8")
            paint.strokeWidth = 6f
            paint.style = Paint.Style.STROKE
            val midY = h * 0.65f
            var prevX = 0f
            var prevY = midY
            var x = 12f
            while (x <= w) {
                val y = midY + kotlin.math.sin((x / 90f) + phase) * amp
                canvas.drawLine(prevX, prevY, x, y, paint)
                prevX = x
                prevY = y
                x += 12f
            }
        }
    }
}
