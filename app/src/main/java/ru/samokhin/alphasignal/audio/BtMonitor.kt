package ru.samokhin.alphasignal.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Следит за активным выходом. Bluetooth-устройство пропало — сообщаем наверх,
 * чтобы приложение немедленно остановило генерацию.
 */
class BtMonitor(private val context: Context) {

    private val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var callback: AudioDeviceCallback? = null

    @Volatile
    var deviceName: String? = null
        private set

    @Volatile
    var linkUp: Boolean = false
        private set

    @Volatile
    var outputType: String = "выход не определён"
        private set

    var onChanged: ((String?, Boolean) -> Unit)? = null
    var onLost: (() -> Unit)? = null

    fun start() {
        callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refresh()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refresh()
            }
        }
        try {
            am.registerAudioDeviceCallback(callback, handler)
        } catch (_: Exception) {
        }
        refresh()
    }

    fun stop() {
        val cb = callback ?: return
        try {
            am.unregisterAudioDeviceCallback(cb)
        } catch (_: Exception) {
        }
        callback = null
    }

    fun refresh() {
        val wasUp = linkUp
        val device = findBluetoothOutput()
        if (device != null) {
            deviceName = describe(device)
            outputType = "Bluetooth"
            linkUp = true
        } else {
            deviceName = null
            outputType = currentWiredOrSpeaker()
            linkUp = false
        }
        onChanged?.invoke(deviceName, linkUp)
        if (wasUp && !linkUp) onLost?.invoke()
    }

    private fun findBluetoothOutput(): AudioDeviceInfo? {
        val outputs = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        } catch (_: Exception) {
            return null
        }
        return outputs.firstOrNull { isBluetooth(it.type) }
    }

    private fun isBluetooth(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (android.os.Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET) ||
            (android.os.Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_SPEAKER)

    private fun describe(d: AudioDeviceInfo): String {
        val name = try {
            d.productName?.toString()
        } catch (_: Exception) {
            null
        }
        return name?.takeIf { it.isNotBlank() } ?: "Bluetooth-аудио"
    }

    private fun currentWiredOrSpeaker(): String {
        val outputs = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        } catch (_: Exception) {
            return "выход не определён"
        }
        return when {
            outputs.any { it.type == AudioDeviceInfo.TYPE_USB_HEADSET } -> "USB-гарнитура"
            outputs.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET } -> "проводная гарнитура"
            outputs.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } -> "динамик телефона"
            else -> "выход не определён"
        }
    }
}
