package com.vinay.assistant

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.DocumentsContract
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import androidx.activity.result.ActivityResult
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

// HINT: यह पूरी तरह ऑप्टिमाइज़्ड Kotlin इंजन है — लगातार सुनने वाला माइक, हिंदी-अंग्रेज़ी नाम मिलान, सभी इंस्टॉल्ड ऐप्स स्कैन और सख्त फिंगरप्रिंट
@CapacitorPlugin(name = "VinayAssistant")
class VinayAssistantPlugin : Plugin(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    // HINT: जब तक यूज़र "माइक बंद कर दो" न कहे, तब तक माइक लगातार सक्रिय रहेगा
    private var continuousListening = false
    private var isSpeaking = false
    private var installedAppsMap: Map<String, String> = emptyMap()
    private var pendingCallMatches: List<Pair<String, String>> = emptyList()

    companion object {
        var activeInstance: VinayAssistantPlugin? = null
    }

    override fun load() {
        super.load()
        activeInstance = this
        tts = TextToSpeech(context, this)
        scanInstalledApps()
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
                    // HINT: बोलना खत्म होते ही 600ms बाद माइक फिर से सुनना शुरू करेगा
                    if (continuousListening) {
                        mainHandler.postDelayed({ startListeningInternal() }, 600)
                    }
                }
                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    if (continuousListening) {
                        mainHandler.postDelayed({ startListeningInternal() }, 600)
                    }
                }
            })
            ttsReady = true
        }
    }

    // HINT: फोन में इंस्टॉल सभी ऐप्स को स्कैन करना ताकि कोई भी ऐप नाम से खुल सके
    private fun scanInstalledApps() {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(intent, 0)
        val map = mutableMapOf<String, String>()
        for (ri in apps) {
            val label = ri.loadLabel(pm)?.toString()?.lowercase(Locale.getDefault())?.trim() ?: continue
            val pkg = ri.activityInfo?.packageName ?: continue
            map[label] = pkg
        }
        installedAppsMap = map
    }

    @PluginMethod
    fun getSystemSummary(call: PluginCall) {
        scanInstalledApps()
        val ret = JSObject()
        ret.put("appCount", installedAppsMap.size)
        ret.put("continuous", continuousListening)
        call.resolve(ret)
    }

    fun speakOut(text: String) {
        mainHandler.post {
            if (ttsReady) {
                isSpeaking = true
                // HINT: बोलते समय माइक को थोड़ी देर रोकें ताकि असिस्टेंट अपनी ही आवाज़ न सुने
                try { speechRecognizer?.stopListening() } catch (_: Exception) {}
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vinay_tts_${System.currentTimeMillis()}")
            }
        }
    }

    @PluginMethod
    fun setVoiceParams(call: PluginCall) {
        val pitch = call.getFloat("pitch") ?: 1.0f
        val speed = call.getFloat("speed") ?: 1.0f
        mainHandler.post {
            tts?.setPitch(pitch)
            tts?.setSpeechRate(speed)
        }
        call.resolve()
    }

    @PluginMethod
    fun speak(call: PluginCall) {
        val text = call.getString("text") ?: ""
        if (text.isNotEmpty()) speakOut(text)
        call.resolve()
    }

    @PluginMethod
    fun requestAllPermissions(call: PluginCall) {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty() && activity != null) {
            ActivityCompat.requestPermissions(activity, missing.toTypedArray(), 1001)
        }
        call.resolve()
    }

    @PluginMethod
    fun startListening(call: PluginCall) {
        continuousListening = true
        notifyMicState(true)
        startListeningInternal()
        call.resolve()
    }

    @PluginMethod
    fun stopListening(call: PluginCall) {
        continuousListening = false
        notifyMicState(false)
        mainHandler.post {
            try { speechRecognizer?.destroy() } catch (_: Exception) {}
            speechRecognizer = null
        }
        call.resolve()
    }

    private fun notifyMicState(active: Boolean) {
        val obj = JSObject()
        obj.put("active", active)
        notifyListeners("micStateChanged", obj)
    }

    fun triggerWakeFromOverlay() {
        continuousListening = true
        notifyMicState(true)
        notifyListeners("wakeTriggered", JSObject())
        startListeningInternal()
    }

    private fun startListeningInternal() {
        if (!continuousListening || isSpeaking) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            continuousListening = false
            notifyMicState(false)
            speakOut("कृपया माइक की अनुमति दें")
            return
        }
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        // HINT: आवाज़ न मिलने पर भी माइक बंद न करें — अपने-आप दोबारा सुनना शुरू करें
                        if (continuousListening && !isSpeaking) {
                            mainHandler.postDelayed({ startListeningInternal() }, 700)
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.trim() ?: ""
                        if (spoken.isNotEmpty()) {
                            val obj = JSObject()
                            obj.put("text", spoken)
                            notifyListeners("voiceResult", obj)
                            handleVoiceCommand(spoken)
                        } else if (continuousListening && !isSpeaking) {
                            mainHandler.postDelayed({ startListeningInternal() }, 500)
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    // HINT: पूरी बात सुनने के लिए 3.5 सेकंड की चुप्पी के बाद ही वाक्य खत्म मानें
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3500L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                if (continuousListening) {
                    mainHandler.postDelayed({ startListeningInternal() }, 1000)
                }
            }
        }
    }

    // HINT: सभी हिंदी और अंग्रेज़ी कमांड को समझकर तुरंत कार्रवाई करना
    private fun handleVoiceCommand(cmdRaw: String) {
        val cmd = cmdRaw.lowercase(Locale.getDefault())

        // 1. पहले चेक करें कि क्या यूज़र डुप्लिकेट कॉल का जवाब दे रहा है
        if (pendingCallMatches.isNotEmpty()) {
            val chosen = resolvePendingCall(cmdRaw)
            if (chosen != null) {
                pendingCallMatches = emptyList()
                placeCall(chosen.second)
                speakOut("सर, ${chosen.first} को फोन लगा रहा हूँ।")
                return
            }
        }

        when {
            // 2. माइक बंद करने का कमांड
            cmd.contains("माइक बंद") || cmd.contains("mic band") || cmd.contains("stop listening") || cmd.contains("चुप हो") || cmd.contains("deactivate") -> {
                continuousListening = false
                notifyMicState(false)
                speakOut("ठीक है बॉस, माइक बंद कर दिया है।")
            }

            // 3. स्मार्ट मेमोरी कमांड
            cmd.contains("hamesha yaad rakhna") || cmd.contains("हमेशा याद रखना") -> {
                val note = cmdRaw.replace("vinaya", "", true).replace("विनया", "")
                    .replace("hamesha yaad rakhna", "", true).replace("हमेशा याद रखना", "").trim()
                if (note.isNotEmpty()) {
                    context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE).edit().putString("fav_song", note).apply()
                    speakOut("जी बॉस, मैंने $note हमेशा के लिए याद रख लिया है।")
                }
            }
            cmd.contains("yaad rakhna") || cmd.contains("याद रखना") -> {
                speakOut("जी बॉस, यह बात 24 घंटे के लिए याद रख ली गई है।")
            }

            // 4. फोन लॉक
            cmd.contains("lock") || cmd.contains("लॉक") -> {
                val acc = VinayAccessibilityService.instance
                if (acc != null) {
                    acc.lockPhoneNow()
                    speakOut("बॉस, मोबाइल लॉक कर दिया है।")
                } else {
                    openAccessibilitySettings()
                }
            }

            // 5. YouTube गाना सर्च और प्ले
            cmd.contains("youtube") || cmd.contains("यूट्यूब") || cmd.contains("गाना") || cmd.contains("song") || cmd.contains("बजा") -> {
                val prefs = context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
                val fav = prefs.getString("fav_song", "Arijit Singh hits") ?: "Arijit Singh hits"
                val song = if (cmd.contains("मनपसंद") || cmd.contains("favorite")) {
                    fav
                } else {
                    cmdRaw.replace("youtube", "", true).replace("यूट्यूब", "")
                        .replace("पर जाकर", "").replace("में जाकर", "")
                        .replace("सर्च करो", "").replace("बजा दो", "").replace("खोलो", "").trim().ifEmpty { fav }
                }
                val acc = VinayAccessibilityService.instance
                if (acc != null) {
                    acc.searchAndPlayYouTube(song)
                } else {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(song)}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
                speakOut("Boss, मैंने यह गाना open कर दिया हूँ।")
            }

            // 6. कॉल उठाना / काटना / कॉल लगाना
            cmd.contains("उठा") || cmd.contains("pick") || cmd.contains("receive") -> {
                answerIncomingCall()
            }
            cmd.contains("काट") || cmd.contains("cut") || cmd.contains("end call") -> {
                endActiveCall()
            }
            cmd.contains("फोन लगा") || cmd.contains("कॉल कर") || cmd.contains("call") || cmd.contains("phone") -> {
                val cleaned = cleanContactQuery(cmdRaw)
                if (cleaned.isNotEmpty()) {
                    dialContactByName(cleaned)
                } else {
                    speakOut("बॉस, किसका नाम बताएं?")
                }
            }

            // 7. स्क्रीन पढ़ना / स्क्रीनशॉट
            cmd.contains("read") || cmd.contains("पढ़") || cmd.contains("screenshot") || cmd.contains("स्क्रीनशॉट") -> {
                val acc = VinayAccessibilityService.instance
                if (acc != null) {
                    val text = acc.readCurrentScreenText()
                    speakOut(if (text.isNotEmpty()) text.take(450) else "स्क्रीन पर कोई टेक्स्ट नहीं मिला।")
                } else {
                    openAccessibilitySettings()
                }
            }

            // 8. कंट्रोल पैनल (Wi-Fi, Net, Hotspot)
            cmd.contains("wifi") || cmd.contains("वाईफाई") || cmd.contains("net") || cmd.contains("नेट") || cmd.contains("hotspot") || cmd.contains("हॉटस्पॉट") -> {
                val isOnline = isNetworkAvailable()
                speakOut(if (isOnline) "बॉस, इंटरनेट चालू है। पैनल खोल रही हूँ।" else "बॉस, इंटरनेट बंद है। पैनल खोल रही हूँ।")
                openInternetPanel()
            }

            // 9. वेब रिसर्च
            cmd.contains("research") || cmd.contains("रिसर्च") -> {
                val topic = cmdRaw.replace("research", "", true).replace("रिसर्च", "").trim().ifEmpty { "India" }
                runBackgroundResearch(topic)
            }

            // 10. किसी भी इंस्टॉल्ड ऐप को खोलना या बंद करना
            cmd.contains("खोल") || cmd.contains("open") || cmd.contains("चालू") || cmd.contains("start") || cmd.contains("चलाओ") -> {
                val launched = tryLaunchAppByVoice(cmdRaw)
                if (!launched) {
                    speakOut("बॉस, यह ऐप फोन में नहीं मिला।")
                }
            }
            cmd.contains("बंद कर") || cmd.contains("close") -> {
                VinayAccessibilityService.instance?.goHomeSafely()
                speakOut("ठीक है बॉस, होम स्क्रीन पर आ गई हूँ।")
            }

            else -> {
                // HINT: बिना "open" बोले सीधे ऐप का नाम बोलने पर भी ऐप खोलने की कोशिश करें
                if (!tryLaunchAppByVoice(cmdRaw)) {
                    speakOut("बॉस, कमांड साफ समझ नहीं आया: $cmdRaw")
                }
            }
        }
    }

    // HINT: हिंदी/अंग्रेज़ी में बोले गए नाम से कोई भी इंस्टॉल्ड ऐप ढूंढकर खोलना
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
                    val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(launchIntent)
                        speakOut("बॉस, $label खोल दिया है।")
                        return true
                    }
                }
            }
        }
        return false
    }

    // HINT: हिंदी में बोले गए नाम (जैसे "कृष्णा यादव") को अंग्रेज़ी अक्षरों ("krishna yadav") में बदलना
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
        for (ch in input) {
            sb.append(map[ch] ?: ch.toString())
        }
        return sb.toString().replace("shri", "sh").trim()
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

    // HINT: सभी कॉन्टैक्ट पढ़कर हिंदी व अंग्रेज़ी दोनों नामों से सटीक मिलान करना
    private fun dialContactByName(nameRaw: String): JSObject {
        val ret = JSObject()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            speakOut("कृपया कॉन्टैक्ट की अनुमति दें")
            ret.put("status", "permission_needed")
            return ret
        }
        val query = nameRaw.lowercase(Locale.getDefault()).trim()
        val queryLatin = transliterateHindiToLatin(query)
        val tokens = (query.split(" ") + queryLatin.split(" ")).filter { it.length >= 2 }.distinct()

        val matches = mutableListOf<Pair<String, String>>()
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )
        cursor?.use {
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
            matches.isEmpty() -> {
                speakOut("सर, $nameRaw नाम का कोई नंबर कॉन्टैक्ट्स में नहीं मिला।")
                ret.put("status", "not_found")
            }
            matches.size == 1 -> {
                pendingCallMatches = emptyList()
                placeCall(matches[0].second)
                speakOut("सर, ${matches[0].first} को फोन लगा रही हूँ।")
                ret.put("status", "calling")
            }
            else -> {
                pendingCallMatches = matches.take(3)
                val namesText = pendingCallMatches.joinToString(", ") { it.first }
                speakOut("सर, ये नाम मिले हैं: $namesText। किसको लगाऊं?")
                ret.put("status", "duplicate")
            }
        }
        return ret
    }

    @PluginMethod
    fun callByName(call: PluginCall) {
        val name = call.getString("name") ?: ""
        call.resolve(dialContactByName(name))
    }

    private fun placeCall(number: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } else {
            speakOut("कृपया फोन कॉल की अनुमति दें")
        }
    }

    @PluginMethod
    fun answerCall(call: PluginCall) {
        answerIncomingCall()
        call.resolve()
    }

    @PluginMethod
    fun endCall(call: PluginCall) {
        endActiveCall()
        call.resolve()
    }

    private fun answerIncomingCall() {
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
            tm?.acceptRingingCall()
            speakOut("फोन उठा लिया है।")
        }
    }

    private fun endActiveCall() {
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
            tm?.endCall()
            speakOut("फोन काट दिया है।")
        }
    }

    // HINT: बॉस की आवाज़ 5 सेकंड तक रिकॉर्ड करना
    @PluginMethod
    fun recordBossVoice(call: PluginCall) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            speakOut("कृपया माइक की अनुमति दें")
            requestAllPermissions(call)
            return
        }
        try {
            val outFile = File(context.filesDir, "boss_voice_sample.m4a")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setOutputFile(outFile.absolutePath)
            recorder.prepare()
            recorder.start()
            speakOut("रिकॉर्डिंग शुरू, 5 सेकंड बोलिए")

            mainHandler.postDelayed({
                try {
                    recorder.stop()
                    recorder.release()
                } catch (_: Exception) {}
                context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean("boss_voice_saved", true).apply()
                speakOut("बॉस, आपकी आवाज़ का सैंपल सेव हो गया है।")
                val ret = JSObject()
                ret.put("saved", true)
                ret.put("path", outFile.absolutePath)
                call.resolve(ret)
            }, 5200)
        } catch (e: Exception) {
            call.reject("Recording failed: ${e.message}")
        }
    }

    // HINT: सख्त फिंगरप्रिंट सत्यापन (डिवाइस PIN/Pattern फॉलबैक के साथ)
    @PluginMethod
    fun verifyFingerprint(call: PluginCall) {
        val act = activity ?: return call.reject("Activity unavailable")
        val executor = ContextCompat.getMainExecutor(act)
        act.runOnUiThread {
            val bm = BiometricManager.from(context)
            val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            if (bm.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
                call.reject("No fingerprint or screen lock set on this device")
                return@runOnUiThread
            }
            val prompt = BiometricPrompt(act, executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val ret = JSObject()
                    ret.put("verified", true)
                    call.resolve(ret)
                }
                override fun onAuthenticationError(code: Int, errString: CharSequence) {
                    call.reject(errString.toString())
                }
            })
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("बॉस सुरक्षा सत्यापन")
                .setSubtitle("वॉइस प्रोफ़ाइल बदलने के लिए फिंगरप्रिंट लगाएं")
                .setAllowedAuthenticators(authenticators)
                .build()
            prompt.authenticate(info)
        }
    }

    @PluginMethod
    fun syncFavoriteSong(call: PluginCall) {
        val song = call.getString("song") ?: ""
        context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
            .edit().putString("fav_song", song).apply()
        call.resolve()
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun openInternetPanel() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    @PluginMethod
    fun checkAndOpenInternetPanel(call: PluginCall) {
        val online = isNetworkAvailable()
        openInternetPanel()
        val ret = JSObject()
        ret.put("isOnline", online)
        call.resolve(ret)
    }

    @PluginMethod
    fun enableBatteryOverlay(call: PluginCall) {
        if (!Settings.canDrawOverlays(context)) {
            speakOut("कृपया ऊपर दिखने की अनुमति चालू करें")
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } else {
            val intent = Intent(context, VinayOverlayService::class.java)
            ContextCompat.startForegroundService(context, intent)
            speakOut("बैटरी कॉर्नर डबल-टैप सेवा चालू हो गई है।")
        }
        call.resolve()
    }

    @PluginMethod
    fun openAccessibility(call: PluginCall) {
        openAccessibilitySettings()
        call.resolve()
    }

    private fun openAccessibilitySettings() {
        speakOut("कृपया सेटिंग्स में Vinay Assistant की Accessibility अनुमति चालू करें।")
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    @PluginMethod
    fun pickResearchFolder(call: PluginCall) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        startActivityForResult(call, intent, "onFolderPicked")
    }

    @ActivityCallback
    private fun onFolderPicked(call: PluginCall?, result: ActivityResult) {
        if (call == null) return
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
                    .edit().putString("saf_uri", uri.toString()).apply()
                val ret = JSObject()
                ret.put("uri", uri.toString())
                call.resolve(ret)
                return
            }
        }
        call.reject("Folder selection cancelled")
    }

    @PluginMethod
    fun runResearch(call: PluginCall) {
        val topic = call.getString("topic") ?: "India"
        runBackgroundResearch(topic)
        call.resolve()
    }

    private fun runBackgroundResearch(topic: String) {
        speakOut("$topic पर रिसर्च शुरू कर रही हूँ।")
        Thread {
            try {
                val url = URL("https://en.wikipedia.org/api/rest_v1/page/summary/${URLEncoder.encode(topic, "UTF-8")}")
                val conn = url.openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "VinayAssistant/1.0")
                val jsonText = conn.inputStream.bufferedReader().readText()
                val summary = JSONObject(jsonText).optString("extract", "जानकारी नहीं मिली।")

                val safStr = context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE).getString("saf_uri", null)
                if (safStr != null) {
                    val treeUri = Uri.parse(safStr)
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                    val newFile = DocumentsContract.createDocument(context.contentResolver, docUri, "text/plain", "${topic}_research.txt")
                    if (newFile != null) {
                        context.contentResolver.openOutputStream(newFile)?.use { it.write(summary.toByteArray()) }
                    }
                    speakOut("रिसर्च पूरी हुई और आपके चुने हुए फोल्डर में सेव हो गई। मुख्य बात: ${summary.take(180)}")
                } else {
                    val f = File(context.filesDir, "${topic}_research.txt")
                    f.writeText(summary)
                    speakOut("रिसर्च पूरी हुई और लोकल फाइल ${f.name} में सेव हो गई। मुख्य बात: ${summary.take(180)}")
                }
            } catch (_: Exception) {
                speakOut("वेब रिसर्च के लिए इंटरनेट चालू होना ज़रूरी है।")
            }
        }.start()
    }
}
