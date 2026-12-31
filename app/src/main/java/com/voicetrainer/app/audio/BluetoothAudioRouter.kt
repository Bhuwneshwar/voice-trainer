package com.voicetrainer.app.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AudioInputStatus(
    val isBluetoothConnected: Boolean = false,
    val bluetoothDeviceName: String = "",
    val isBluetoothActive: Boolean = false,
    val hasBluetoothPermission: Boolean = true,
    val activeInputLabel: String = "Phone Mic"
)

/**
 * Monitors Bluetooth headset/headphone microphone availability and routes AudioRecord
 * to the Bluetooth mic (BLE Headset / SCO) when connected and enabled.
 * Always restores AudioManager.MODE_NORMAL on [deactivate] / [release] so A2DP music resumes.
 */
class BluetoothAudioRouter(private val context: Context) {
    private val tag = "BluetoothAudioRouter"
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _status = MutableStateFlow(AudioInputStatus())
    val status: StateFlow<AudioInputStatus> = _status.asStateFlow()

    private var previousMode: Int? = null
    private var scoRequested = false
    private var commDeviceActive = false
    private var activeBtDevice: AudioDeviceInfo? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshDevices()
        }
    }

    init {
        runCatching {
            audioManager.registerAudioDeviceCallback(deviceCallback, null)
        }
        refreshDevices()
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshDevices() {
        val hasBtPerm = hasBluetoothConnectPermission()
        val btDevice = if (hasBtPerm) findBluetoothInputDevice() else null
        val devName = btDevice?.productName?.toString()?.trim().orEmpty()
            .ifBlank { if (btDevice != null) "Bluetooth Headset" else "" }
        val activeLabel = when {
            (commDeviceActive || scoRequested) && btDevice != null -> "Bluetooth Mic: $devName"
            btDevice != null -> "Phone Mic (BT ready: $devName)"
            else -> "Phone Mic"
        }
        _status.value = AudioInputStatus(
            isBluetoothConnected = btDevice != null,
            bluetoothDeviceName = devName,
            isBluetoothActive = (commDeviceActive || scoRequested) && btDevice != null,
            hasBluetoothPermission = hasBtPerm,
            activeInputLabel = activeLabel
        )
    }

    /**
     * Activates Bluetooth mic routing when connected & permitted and returns the matching
     * [MediaRecorder.AudioSource] for AudioRecord.
     */
    @SuppressLint("MissingPermission")
    fun activatePreferredInput(useBluetooth: Boolean): Pair<Int, AudioDeviceInfo?> {
        deactivate()
        if (!useBluetooth || !hasBluetoothConnectPermission()) {
            refreshDevices()
            return MediaRecorder.AudioSource.MIC to null
        }

        val btDevice = findBluetoothInputDevice()
        if (btDevice == null) {
            refreshDevices()
            return MediaRecorder.AudioSource.MIC to null
        }

        return try {
            previousMode = audioManager.mode
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val ok = audioManager.setCommunicationDevice(btDevice)
                commDeviceActive = ok
                if (ok) {
                    activeBtDevice = btDevice
                    Log.i(tag, "Activated BT communication device: ${btDevice.productName}")
                    refreshDevices()
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION to btDevice
                } else {
                    Log.w(tag, "setCommunicationDevice returned false; falling back to phone mic")
                    restoreAudioMode()
                    refreshDevices()
                    MediaRecorder.AudioSource.MIC to null
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.startBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = true
                scoRequested = true
                activeBtDevice = btDevice
                Log.i(tag, "Started legacy Bluetooth SCO routing")
                refreshDevices()
                MediaRecorder.AudioSource.VOICE_COMMUNICATION to btDevice
            }
        } catch (t: Throwable) {
            Log.w(tag, "Failed to activate Bluetooth mic routing: ${t.message}")
            deactivate()
            MediaRecorder.AudioSource.MIC to null
        }
    }

    fun deactivate() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && commDeviceActive) {
                audioManager.clearCommunicationDevice()
            }
            if (scoRequested) {
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
            }
        }
        commDeviceActive = false
        scoRequested = false
        activeBtDevice = null
        restoreAudioMode()
        refreshDevices()
    }

    fun release() {
        deactivate()
        runCatching {
            audioManager.unregisterAudioDeviceCallback(deviceCallback)
        }
    }

    private fun restoreAudioMode() {
        val prev = previousMode
        previousMode = null
        if (prev != null) {
            runCatching { audioManager.mode = prev }
        }
    }

    private fun findBluetoothInputDevice(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commDevices = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
            commDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }?.let { return it }
        }
        val inputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }.getOrDefault(emptyArray())
        return inputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        }
    }
}
