package com.annotvia.app

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * Keeps calls on the phone's own microphone or on wired earphones, never on Bluetooth: Bluetooth earbuds clean and gate the
 * voice inside the earbud (breath pops, cuts) and drop audio. With wired earphones the voice plays in the earphones; with no
 * earphones it plays at the ear like a normal phone call (the screen turns off at the ear, see CallService).
 */
class AudioRouter(ctx: Context) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var applied = false

    fun preferWiredOrBuiltIn() {
        try {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                val devices = am.availableCommunicationDevices
                val wired = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                }
                val pick = wired
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (pick != null) am.setCommunicationDevice(pick)
            } else {
                @Suppress("DEPRECATION")
                run {
                    if (am.isBluetoothScoOn) { am.stopBluetoothSco(); am.isBluetoothScoOn = false }
                    am.isSpeakerphoneOn = false
                }
            }
            applied = true
        } catch (_: Exception) { }
    }

    /** "wired", "builtin" or "other" (the portal shows this in the call's details) */
    fun route(): String {
        return try {
            if (Build.VERSION.SDK_INT >= 31) {
                when (am.communicationDevice?.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired"
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "builtin"
                    null -> "builtin"
                    else -> "other"
                }
            } else {
                @Suppress("DEPRECATION")
                if (am.isWiredHeadsetOn) "wired" else if (am.isBluetoothScoOn) "other" else "builtin"
            }
        } catch (_: Exception) { "other" }
    }

    fun release() {
        if (!applied) return
        try {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            am.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) { }
        applied = false
    }
}
