package com.vinay.assistant

import android.os.Bundle
import com.getcapacitor.BridgeActivity

// HINT: यह ऐप की मुख्य शुरुआत (Entry Point) है — यहाँ VinayAssistantPlugin को Capacitor से जोड़ा जाता है
class MainActivity : BridgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // HINT: इस लाइन के बिना JavaScript और Kotlin आपस में बात नहीं कर सकते
        registerPlugin(VinayAssistantPlugin::class.java)
        super.onCreate(savedInstanceState)
    }
}
