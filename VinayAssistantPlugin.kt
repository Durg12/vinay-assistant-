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
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.result.ActivityResult
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import java.io.File

// HINT: यह ब्रिज केवल UI को VinayForegroundService, फिंगरप्रिंट लॉक और 5-स्टेप वॉइस रिकॉर्डिंग से जोड़ता है
@CapacitorPlugin(name = "VinayAssistant")
class VinayAssistantPlugin : Plugin() {

    private val mainHandler = Handler(Looper.getMainLooper())

    companion object {
        var activeInstance: VinayAssistantPlugin? = null
    }

    override fun load() {
        super.load()
        activeInstance = this
        // HINT: ऐप खुलते ही बैकग्राउंड सर्विस चालू करें ताकि बैटरी डॉट व वॉइस सेवा तैयार रहे
        val intent = Intent(context, VinayForegroundService::class.java)
        ContextCompat.startForegroundService(context, intent)
    }

    fun emitMicState(active: Boolean) {
        val obj = JSObject()
        obj.put("active", active)
        notifyListeners("micStateChanged", obj)
    }

    fun emitVoiceText(text: String) {
        val obj = JSObject()
        obj.put("text", text)
        notifyListeners("voiceResult", obj)
    }

    @PluginMethod
    fun getSystemSummary(call: PluginCall) {
        val prefs = context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
        val ret = JSObject()
        ret.put("appCount", VinayForegroundService.instance?.getAppCount() ?: 0)
        ret.put("bossEnrolled", prefs.getBoolean("boss_voice_saved", false))
        call.resolve(ret)
    }

    @PluginMethod
    fun speak(call: PluginCall) {
        val text = call.getString("text") ?: ""
        val intent = Intent(context, VinayForegroundService::class.java).apply {
            action = VinayForegroundService.ACTION_SPEAK
            putExtra("text", text)
        }
        ContextCompat.startForegroundService(context, intent)
        call.resolve()
    }

    @PluginMethod
    fun setVoiceParams(call: PluginCall) {
        val intent = Intent(context, VinayForegroundService::class.java).apply {
            action = VinayForegroundService.ACTION_SET_TTS
            putExtra("pitch", call.getFloat("pitch") ?: 1.0f)
            putExtra("speed", call.getFloat("speed") ?: 1.0f)
        }
        ContextCompat.startForegroundService(context, intent)
        call.resolve()
    }

    @PluginMethod
    fun startListening(call: PluginCall) {
        val intent = Intent(context, VinayForegroundService::class.java).apply {
            action = VinayForegroundService.ACTION_START_MIC
        }
        ContextCompat.startForegroundService(context, intent)
        call.resolve()
    }

    @PluginMethod
    fun stopListening(call: PluginCall) {
        val intent = Intent(context, VinayForegroundService::class.java).apply {
            action = VinayForegroundService.ACTION_STOP_MIC
        }
        ContextCompat.startForegroundService(context, intent)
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        val missing = perms.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty() && activity != null) {
            ActivityCompat.requestPermissions(activity, missing.toTypedArray(), 1001)
        }
        call.resolve()
    }

    // HINT: 5 अलग-अलग वाक्यों में बॉस की आवाज़ रिकॉर्ड करके सेव करना (एक बार सेव होने पर दोबारा नहीं मांगेगा)
    @PluginMethod
    fun recordBossSampleStep(call: PluginCall) {
        val step = call.getInt("step") ?: 1
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestAllPermissions(call)
            return call.reject("Mic permission needed")
        }
        try {
            val outFile = File(context.filesDir, "boss_sample_$step.m4a")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setOutputFile(outFile.absolutePath)
            recorder.prepare()
            recorder.start()

            mainHandler.postDelayed({
                try {
                    recorder.stop()
                    recorder.release()
                } catch (_: Exception) {}
                if (step >= 5) {
                    context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
                        .edit().putBoolean("boss_voice_saved", true).apply()
                    VinayForegroundService.instance?.speakOut("बॉस, आपके सभी 5 वॉइस सैंपल सुरक्षित सेव हो गए हैं।")
                }
                val ret = JSObject()
                ret.put("saved", true)
                ret.put("step", step)
                call.resolve(ret)
            }, 3500)
        } catch (e: Exception) {
            call.reject("Recording failed: ${e.message}")
        }
    }

    @PluginMethod
    fun resetBossVoice(call: PluginCall) {
        context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("boss_voice_saved", false).apply()
        for (i in 1..5) File(context.filesDir, "boss_sample_$i.m4a").delete()
        call.resolve()
    }

    // HINT: एक बार में साफ फिंगरप्रिंट सत्यापन (बार-बार नहीं पूछेगा)
    @PluginMethod
    fun verifyFingerprint(call: PluginCall) {
        val act = activity ?: return call.reject("Activity unavailable")
        val executor = ContextCompat.getMainExecutor(act)
        act.runOnUiThread {
            val bm = BiometricManager.from(context)
            val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            if (bm.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
                return@runOnUiThread call.reject("No lock set")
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
                .setSubtitle("केवल एक बार फिंगरप्रिंट लगाएं")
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

    @PluginMethod
    fun enableBatteryOverlay(call: PluginCall) {
        if (!Settings.canDrawOverlays(context)) {
            VinayForegroundService.instance?.speakOut("कृपया ऊपर दिखने की अनुमति चालू करें")
            startActivity(call, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")), "onOverlayResult")
        } else {
            val intent = Intent(context, VinayForegroundService::class.java).apply {
                action = VinayForegroundService.ACTION_SHOW_OVERLAY
            }
            ContextCompat.startForegroundService(context, intent)
            VinayForegroundService.instance?.speakOut("बैटरी कॉर्नर डॉट और नीचे वाला वेव एनीमेशन चालू हो गया है।")
            call.resolve()
        }
    }

    @ActivityCallback
    private fun onOverlayResult(call: PluginCall?, result: ActivityResult) {
        if (Settings.canDrawOverlays(context)) {
            val intent = Intent(context, VinayForegroundService::class.java).apply {
                action = VinayForegroundService.ACTION_SHOW_OVERLAY
            }
            ContextCompat.startForegroundService(context, intent)
        }
        call?.resolve()
    }

    @PluginMethod
    fun openAccessibility(call: PluginCall) {
        VinayForegroundService.instance?.speakOut("कृपया सेटिंग्स में Vinaya की Accessibility अनुमति चालू करें।")
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        call.resolve()
    }

    @PluginMethod
    fun checkAndOpenInternetPanel(call: PluginCall) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        else Intent(Settings.ACTION_WIFI_SETTINGS)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        val ret = JSObject()
        ret.put("isOnline", online)
        call.resolve(ret)
    }

    @PluginMethod
    fun pickResearchFolder(call: PluginCall) {
        startActivityForResult(call, Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), "onFolderPicked")
    }

    @ActivityCallback
    private fun onFolderPicked(call: PluginCall?, result: ActivityResult) {
        if (call == null) return
        val uri = if (result.resultCode == Activity.RESULT_OK) result.data?.data else null
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            context.getSharedPreferences("vinay_prefs", Context.MODE_PRIVATE).edit().putString("saf_uri", uri.toString()).apply()
            val ret = JSObject()
            ret.put("uri", uri.toString())
            call.resolve(ret)
        } else {
            call.reject("Cancelled")
        }
    }
}
