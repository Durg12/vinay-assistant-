package com.vinay.assistant

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

// HINT: फोन आने पर बैकग्राउंड सर्विस से तुरंत कॉलर का नाम बुलवाता है
class VinayCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            val callerName = if (!number.isNullOrEmpty()) lookupContactName(context, number) else "अज्ञात नंबर"
            val svcIntent = Intent(context, VinayForegroundService::class.java).apply {
                action = VinayForegroundService.ACTION_SPEAK
                putExtra("text", "सर, $callerName का phone आया है, क्या मैं phone उठा दूँ?")
            }
            ContextCompat.startForegroundService(context, svcIntent)
        }
    }

    private fun lookupContactName(context: Context, number: String): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return number
        }
        val uri = android.net.Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number))
        context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0) ?: number
        }
        return number
    }
}
