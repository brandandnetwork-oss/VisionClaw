package com.meta.wearable.dat.externalsampleapps.cameraaccess.livekit

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.livekit.android.audio.AudioHandler

/**
 * Routes call audio to the glasses whenever they are connected.
 *
 * LiveKit's default AudioSwitch only knows classic Bluetooth SCO headsets, so
 * glasses that show up as an LE Audio headset (TYPE_BLE_HEADSET) were ignored
 * and the voice played on the phone speaker. This picks the communication
 * device directly (API 31+), preferring the glasses, then a wired headset,
 * then the loudspeaker, and re-picks when devices come and go.
 */
class GlassesAudioHandler(context: Context) : AudioHandler {

  companion object {
    private const val TAG = "GlassesAudioHandler"

    // Highest priority first.
    private val PREFERRED_TYPES =
        listOf(
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        )
  }

  private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  private val mainHandler = Handler(Looper.getMainLooper())
  private var started = false
  private var focusRequest: AudioFocusRequest? = null

  private val deviceCallback =
      object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = route()

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = route()
      }

  override fun start() {
    if (started) return
    started = true
    val attributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    focusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .build()
            .also { audioManager.requestAudioFocus(it) }
    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
    audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
    route()
  }

  override fun stop() {
    if (!started) return
    started = false
    audioManager.unregisterAudioDeviceCallback(deviceCallback)
    try {
      audioManager.clearCommunicationDevice()
    } catch (e: Exception) {
      Log.w(TAG, "clearCommunicationDevice failed: ${e.message}")
    }
    audioManager.mode = AudioManager.MODE_NORMAL
    focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
    focusRequest = null
  }

  private fun route() {
    if (!started) return
    val available = audioManager.availableCommunicationDevices
    Log.i(TAG, "communication devices: ${available.joinToString { "${it.type}:${it.productName}" }}")
    val target =
        PREFERRED_TYPES.firstNotNullOfOrNull { type -> available.firstOrNull { it.type == type } }
    if (target == null) {
      Log.w(TAG, "no preferred communication device available")
      return
    }
    if (audioManager.communicationDevice?.id == target.id) return
    val ok =
        try {
          audioManager.setCommunicationDevice(target)
        } catch (e: Exception) {
          Log.w(TAG, "setCommunicationDevice failed: ${e.message}")
          false
        }
    Log.i(TAG, "route audio to ${target.type}:${target.productName} -> $ok")
  }
}
