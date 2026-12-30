package com.unoone.agent.ui.screens

/** Only label the combined model and speech setup ready after Android grants input. */
internal object VoiceInputStatus {
    fun loadedLabel(micGranted: Boolean) =
        if (micGranted) "Offline model + voice ready" else "Model ready · mic off"

    fun explanation(denied: Boolean) = if (denied) {
        "Microphone access is off. You can keep typing or open Permissions → Microphone in Android settings."
    } else {
        "To speak, tap the microphone and allow access. You can also keep typing."
    }
}
