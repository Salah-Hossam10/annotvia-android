package com.annotvia.app

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * v1.2 The call's sound chooses itself: wired or USB earphones if they are plugged in, else Bluetooth earphones if they are
 * connected, else the phone at the ear like a normal phone call (the screen turns off at the ear, see CallService). When
 * something is plugged in, connected or disconnected during a call, the sound moves by itself.
 */
class AudioRouter(ctx: Context, private val onChange: (String) -> Unit) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private var applied = false
    private var listening = false
    private var last = ""

    private val again = Runnable { if (applied) choose() }
    private val watcher = object : AudioDeviceCallback() {
        // several devices are reported at once: wait a moment, then choose once
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) { main.removeCallbacks(again); main.postDelayed(again, 500) }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) { main.removeCallbacks(again); main.postDelayed(again, 500) }
    }

    private fun kind(type: Int): String = when {
        type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_USB_HEADSET -> "wired"
        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bluetooth"
        Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET -> "bluetooth"
        type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE || type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "builtin"
        else -> "other"
    }

    /** a call or a microphone check opened */
    fun start() {
        try {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            applied = true
            choose()
            if (!listening) { am.registerAudioDeviceCallback(watcher, main); listening = true }
        } catch (_: Exception) { }
    }

    private fun choose() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val devices = am.availableCommunicationDevices
                val pick = devices.firstOrNull { kind(it.type) == "wired" }
                    ?: devices.firstOrNull { kind(it.type) == "bluetooth" }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (pick != null && am.communicationDevice?.id != pick.id) am.setCommunicationDevice(pick)
            } else {
                @Suppress("DEPRECATION")
                run {
                    val all = am.getDevices(AudioManager.GET_DEVICES_ALL)
                    val wired = all.any { kind(it.type) == "wired" }
                    val bluetooth = !wired && all.any { kind(it.type) == "bluetooth" }
                    if (bluetooth && !am.isBluetoothScoOn) { am.startBluetoothSco(); am.isBluetoothScoOn = true }
                    if (!bluetooth && am.isBluetoothScoOn) { am.isBluetoothScoOn = false; am.stopBluetoothSco() }
                    am.isSpeakerphoneOn = false
                }
            }
        } catch (_: Exception) { }
        val now = route()
        if (now != last) { last = now; onChange(now) }
    }

    /** "wired", "bluetooth", "builtin" or "other" (the portal keeps this with the recording) */
    fun route(): String {
        return try {
            if (Build.VERSION.SDK_INT >= 31) {
                val d = am.communicationDevice
                if (d == null) "builtin" else kind(d.type)
            } else {
                @Suppress("DEPRECATION")
                if (am.isWiredHeadsetOn) "wired" else if (am.isBluetoothScoOn) "bluetooth" else "builtin"
            }
        } catch (_: Exception) { "other" }
    }

    fun release() {
        main.removeCallbacks(again)
        if (listening) { try { am.unregisterAudioDeviceCallback(watcher) } catch (_: Exception) { }; listening = false }
        last = ""
        if (!applied) return
        applied = false
        try {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            else {
                @Suppress("DEPRECATION")
                if (am.isBluetoothScoOn) { am.isBluetoothScoOn = false; am.stopBluetoothSco() }
            }
            am.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) { }
    }
}
