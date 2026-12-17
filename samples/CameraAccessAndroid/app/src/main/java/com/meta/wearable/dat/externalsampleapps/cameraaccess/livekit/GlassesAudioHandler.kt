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
import java.util.concurrent.Executor

/**
 * Routes call audio to the glasses whenever they are connected.
 *
 * LiveKit's default AudioSwitch left the voice on the phone. This handler:
 * 1. Tries the glasses' hands-free link (HFP/SCO, or LE Audio): two-way audio,
 *    the glasses' microphones included. This is what Meta's docs recommend.
 * 2. Some phone + glasses pairs drop that link a fraction of a second after
 *    opening it (seen on a Galaxy S25 Ultra with Ray-Ban Meta). After
 *    [MAX_HFP_FAILURES] drops it falls back to normal audio mode with no
 *    communication device: Android then plays the voice over the glasses'
 *    media link (A2DP, better quality) and records from the phone mic.
 * 3. With no glasses, it uses a wired/USB headset or the loudspeaker.
 */
class GlassesAudioHandler(context: Context) : AudioHandler {

  companion object {
    private const val TAG = "GlassesAudioHandler"
    private const val MAX_HFP_FAILURES = 2

    private val BLUETOOTH_CALL_TYPES =
        setOf(AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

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
  private val mainExecutor = Executor { mainHandler.post(it) }
  private var started = false
  private var focusRequest: AudioFocusRequest? = null

  // Set while we asked for the glasses' call link and wait to see it hold.
  private var requestedBluetooth = false
  private var hfpFailures = 0
  private var mediaFallback = false

  private val deviceCallback =
      object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = route()

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = route()
      }

  private val communicationListener =
      AudioManager.OnCommunicationDeviceChangedListener { device ->
        if (!started || mediaFallback) return@OnCommunicationDeviceChangedListener
        Log.i(TAG, "communication device now: ${device?.type}:${device?.productName}")
        val onBluetooth = device != null && device.type in BLUETOOTH_CALL_TYPES
        if (requestedBluetooth && !onBluetooth && glassesAvailable()) {
          hfpFailures++
          Log.w(TAG, "glasses call link dropped ($hfpFailures/$MAX_HFP_FAILURES)")
          if (hfpFailures >= MAX_HFP_FAILURES) {
            useMediaFallback()
          } else {
            mainHandler.postDelayed({ route(force = true) }, 500)
          }
        }
      }

  override fun start() {
    if (started) return
    started = true
    hfpFailures = 0
    mediaFallback = false
    requestedBluetooth = false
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
    audioManager.addOnCommunicationDeviceChangedListener(mainExecutor, communicationListener)
    route()
  }

  override fun stop() {
    if (!started) return
    started = false
    requestedBluetooth = false
    mainHandler.removeCallbacksAndMessages(null)
    audioManager.unregisterAudioDeviceCallback(deviceCallback)
    audioManager.removeOnCommunicationDeviceChangedListener(communicationListener)
    try {
      audioManager.clearCommunicationDevice()
    } catch (e: Exception) {
      Log.w(TAG, "clearCommunicationDevice failed: ${e.message}")
    }
    audioManager.mode = AudioManager.MODE_NORMAL
    focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
    focusRequest = null
  }

  private fun glassesAvailable(): Boolean =
      audioManager.availableCommunicationDevices.any { it.type in BLUETOOTH_CALL_TYPES }

  private fun hasBluetoothMedia(): Boolean =
      audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
      }

  /** Normal mode, no communication device: voice goes over A2DP to the glasses. */
  private fun useMediaFallback() {
    if (!hasBluetoothMedia()) {
      Log.w(TAG, "no A2DP output to fall back to; staying on phone audio")
      requestedBluetooth = false
      route(force = true, skipBluetooth = true)
      return
    }
    Log.i(TAG, "falling back to the glasses' media audio (A2DP) + phone mic")
    mediaFallback = true
    requestedBluetooth = false
    try {
      audioManager.clearCommunicationDevice()
    } catch (e: Exception) {
      Log.w(TAG, "clearCommunicationDevice failed: ${e.message}")
    }
    audioManager.mode = AudioManager.MODE_NORMAL
  }

  private fun route(force: Boolean = false, skipBluetooth: Boolean = false) {
    if (!started) return
    if (mediaFallback) {
      // Glasses gone: go back to the normal call routing.
      if (!hasBluetoothMedia()) {
        mediaFallback = false
        hfpFailures = 0
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
      } else {
        return
      }
    }
    val available = audioManager.availableCommunicationDevices
    Log.i(TAG, "communication devices: ${available.joinToString { "${it.type}:${it.productName}" }}")
    val target =
        PREFERRED_TYPES.filter { !(skipBluetooth && it in BLUETOOTH_CALL_TYPES) }
            .firstNotNullOfOrNull { type -> available.firstOrNull { it.type == type } }
    if (target == null) {
      Log.w(TAG, "no preferred communication device available")
      return
    }
    if (!force && audioManager.communicationDevice?.id == target.id) return
    requestedBluetooth = target.type in BLUETOOTH_CALL_TYPES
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
