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
import android.telecom.TelecomManager
import androidx.activity.result.ActivityResult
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

// HINT: यह मुख्य Kotlin इंजन है जो असली बोलने (TTS), सुनने (STT), वॉइस रिकॉर्डिंग, कॉल, फिंगरप्रिंट और रिसर्च को चलाता है
@CapacitorPlugin(name = "VinayAssistant")
class VinayAssistantPlugin : Plugin(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    companion object {
        var activeInstance: VinayAssistantPlugin? = null
    }

    override fun load() {
        super.load()
        activeInstance = this
        tts = TextToSpeech(context, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("hi", "IN"))
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.getDefault())
            }
            ttsReady = true
        }
    }

    // HINT: Android की असली Google आवाज़ से बोलने का फ़ंक्शन (WebView की आवाज़ की जगह)
    fun speakOut(text: String) {
        mainHandler.post {
            if (ttsReady) {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vinay_tts_${System.currentTimeMillis()}")
            }
        }
    }

    @PluginMethod
    fun speak(call: PluginCall) {
        val text = call.getString("text") ?: ""
        if (text.isNotEmpty()) speakOut(text)
        call.resolve()
    }

    // HINT: ऐप खुलते ही माइक, कॉल और कॉन्टैक्ट की अनुमतियां मांगना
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

    // HINT: असली माइक्रोफ़ोन से यूज़र की आवाज़ सुनना और कमांड पहचानना
    @PluginMethod
    fun startListening(call: PluginCall) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            speakOut("कृपया माइक की अनुमति दें")
            requestAllPermissions(call)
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
                        val errObj = JSObject()
                        errObj.put("text", "")
                        errObj.put("error", error)
                        notifyListeners("voiceResult", errObj)
                    }
                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull() ?: ""
                        val obj = JSObject()
                        obj.put("text", spoken)
                        notifyListeners("voiceResult", obj)
                        if (spoken.isNotEmpty()) handleVoiceCommand(spoken)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                speechRecognizer?.startListening(intent)
                call.resolve()
            } catch (e: Exception) {
                speakOut("स्पीच पहचान शुरू नहीं हो सकी")
                call.reject(e.message)
            }
        }
    }

    // HINT: बोले गए कमांड को समझकर असली Android काम करना
    private fun handleVoiceCommand(cmdRaw: String) {
        val cmd = cmdRaw.lowercase(Locale.getDefault())
        when {
            cmd.contains("lock") || cmd.contains("लॉक") -> {
                val acc = VinayAccessibilityService.instance
                if (acc != null) {
                    acc.lockPhoneNow()
                    speakOut("बॉस, मोबाइल लॉक कर दिया है।")
                } else {
                    openAccessibilitySettings()
                }
            }
            cmd.contains("youtube") || cmd.contains("यूट्यूब") || cmd.contains("गाना") -> {
                val prefs = context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
                val fav = prefs.getString("fav_song", "Arijit Singh hits") ?: "Arijit Singh hits"
                val song = if (cmd.contains("मनपसंद") || cmd.contains("favorite")) fav else cmdRaw.replace("youtube", "", true).replace("यूट्यूब", "").trim().ifEmpty { fav }
                val acc = VinayAccessibilityService.instance
                if (acc != null) {
                    acc.searchAndPlayYouTube(song)
                    speakOut("Boss, मैंने यह गाना open कर दिया हूँ।")
                } else {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(song)}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    speakOut("Boss, मैंने यह गाना open कर दिया हूँ।")
                }
            }
            cmd.contains("उठा") || cmd.contains("pick") || cmd.contains("receive") -> {
                answerIncomingCall()
            }
            cmd.contains("काट") || cmd.contains("cut") || cmd.contains("end") -> {
                endActiveCall()
            }
            cmd.contains("फोन लगा") || cmd.contains("call") || cmd.contains("कॉल") -> {
                val name = cmdRaw.replace("को फोन लगा दो", "").replace("फोन लगा दो", "").replace("call", "", true).trim()
                if (name.isNotEmpty()) dialContactByName(name)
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
            cmd.contains("wifi") || cmd.contains("net") || cmd.contains("नेट") || cmd.contains("hotspot") -> {
                val isOnline = isNetworkAvailable()
                speakOut(if (isOnline) "बॉस, इंटरनेट चालू है। पैनल खोल रहा हूँ।" else "बॉस, इंटरनेट बंद है। पैनल खोल रहा हूँ।")
                openInternetPanel()
            }
            cmd.contains("research") || cmd.contains("रिसर्च") -> {
                val topic = cmdRaw.replace("research", "", true).replace("रिसर्च", "").trim().ifEmpty { "India" }
                runBackgroundResearch(topic)
            }
            else -> {
                speakOut("बॉस, आपने कहा: $cmdRaw")
            }
        }
    }

    // HINT: बॉस की आवाज़ 5 सेकंड तक असली फाइल में रिकॉर्ड करना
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
                speakOut("बॉस, आपकी आवाज़ का सैंपल लोकल स्टोरेज में सेव हो गया है।")
                val ret = JSObject()
                ret.put("saved", true)
                ret.put("path", outFile.absolutePath)
                call.resolve(ret)
            }, 5200)
        } catch (e: Exception) {
            call.reject("Recording failed: ${e.message}")
        }
    }

    // HINT: फिंगरप्रिंट सत्यापन
    @PluginMethod
    fun verifyFingerprint(call: PluginCall) {
        val act = activity ?: return call.reject("Activity unavailable")
        val executor = ContextCompat.getMainExecutor(act)
        act.runOnUiThread {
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
                .setSubtitle("वॉइस सेटिंग्स बदलने के लिए फिंगरप्रिंट लगाएं")
                .setNegativeButtonText("रद्द करें")
                .build()
            prompt.authenticate(info)
        }
    }

    // HINT: पसंदीदा गाना और लोकल प्रेफरेंस Kotlin में सिंक करना
    @PluginMethod
    fun syncFavoriteSong(call: PluginCall) {
        val song = call.getString("song") ?: ""
        context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
            .edit().putString("fav_song", song).apply()
        call.resolve()
    }

    // HINT: नाम से कॉन्टैक्ट खोजकर कॉल लगाना (एक से ज़्यादा नाम मिलने पर पूछना)
    @PluginMethod
    fun callByName(call: PluginCall) {
        val name = call.getString("name") ?: ""
        val result = dialContactByName(name)
        call.resolve(result)
    }

    private fun dialContactByName(name: String): JSObject {
        val ret = JSObject()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            speakOut("कृपया कॉन्टैक्ट की अनुमति दें")
            ret.put("status", "permission_needed")
            return ret
        }
        val matches = mutableListOf<Pair<String, String>>()
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"),
            null
        )
        cursor?.use {
            while (it.moveToNext()) {
                val n = it.getString(0) ?: ""
                val num = it.getString(1) ?: ""
                if (matches.none { m -> m.second == num }) matches.add(n to num)
            }
        }
        when {
            matches.isEmpty() -> {
                speakOut("सर, $name नाम का कोई नंबर नहीं मिला।")
                ret.put("status", "not_found")
            }
            matches.size == 1 -> {
                placeCall(matches[0].second)
                speakOut("सर, ${matches[0].first} को फोन लगा रहा हूँ।")
                ret.put("status", "calling")
            }
            else -> {
                val arr = JSArray()
                matches.take(3).forEach { arr.put("${it.first} (${it.second})") }
                speakOut("सर, इस नाम के ${matches.size} नंबर हैं: ${matches[0].first} और ${matches[1].first}। किसको लगाऊं?")
                ret.put("status", "duplicate")
                ret.put("matches", arr)
            }
        }
        return ret
    }

    private fun placeCall(number: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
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

    // HINT: SAF रिसर्च फोल्डर चुनना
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

    // HINT: फ्री वेब रिसर्च करके चुने हुए SAF फोल्डर में फाइल सेव करना और बोलकर बताना
    @PluginMethod
    fun runResearch(call: PluginCall) {
        val topic = call.getString("topic") ?: "India"
        runBackgroundResearch(topic)
        call.resolve()
    }

    private fun runBackgroundResearch(topic: String) {
        speakOut("$topic पर रिसर्च शुरू कर रहा हूँ।")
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
            } catch (e: Exception) {
                speakOut("वेब रिसर्च के लिए इंटरनेट चालू होना ज़रूरी है।")
            }
        }.start()
    }
}
