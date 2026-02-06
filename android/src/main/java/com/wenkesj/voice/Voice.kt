package com.wenkesj.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.util.Log
import androidx.annotation.Nullable
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Callback
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContext.RCTDeviceEventEmitter
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.PermissionAwareActivity
import java.util.Locale
import java.util.concurrent.Executors


/**
 * Voice - Android Speech Recognition implementation
 * Handles speech-to-text using Android's SpeechRecognizer API
 * Events are emitted via RCTDeviceEventEmitter to JavaScript
 */
class Voice(context: ReactApplicationContext) : RecognitionListener {
  val reactContext: ReactApplicationContext = context
  private var speech: SpeechRecognizer? = null
  private var isRecognizing = false
  private var locale: String? = null

  private fun getLocale(locale: String?): String {
    if (locale != null && locale.isNotEmpty()) {
      return locale
    }
    // Default to device locale, fallback to en-US
    val deviceLocale = Locale.getDefault()
    return "${deviceLocale.language}-${deviceLocale.country}".takeIf { deviceLocale.country.isNotEmpty() } 
      ?: deviceLocale.language.takeIf { it.isNotEmpty() } 
      ?: "en-US"
  }

  private fun startListening(opts: ReadableMap) {
    if (speech != null) {
      speech?.destroy()
      speech = null
    }

    // Check if speech recognition is available
    if (!SpeechRecognizer.isRecognitionAvailable(this.reactContext)) {
      throw Exception("Speech recognition is not available on this device")
    }

    speech = if (opts.hasKey("RECOGNIZER_ENGINE")) {
      when (opts.getString("RECOGNIZER_ENGINE")) {
        "GOOGLE" -> {
          SpeechRecognizer.createSpeechRecognizer(
            this.reactContext,
            ComponentName.unflattenFromString("com.google.android.googlequicksearchbox/com.google.android.voicesearch.serviceapi.GoogleRecognitionService")
          )
        }

        else -> SpeechRecognizer.createSpeechRecognizer(this.reactContext)
      }
    } else {
      SpeechRecognizer.createSpeechRecognizer(this.reactContext)
    }

    if (speech == null) {
      throw Exception("Failed to create SpeechRecognizer")
    }

    speech?.setRecognitionListener(this)

    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    
    // Set default language model if not specified
    var languageModelSet = false

    // Load the intent with options from JS
    val iterator = opts.keySetIterator()
    while (iterator.hasNextKey()) {
      val key = iterator.nextKey()
      when (key) {
        "EXTRA_LANGUAGE_MODEL" -> {
          languageModelSet = true
          when (opts.getString(key)) {
            "LANGUAGE_MODEL_FREE_FORM" -> intent.putExtra(
              RecognizerIntent.EXTRA_LANGUAGE_MODEL,
              RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )

            "LANGUAGE_MODEL_WEB_SEARCH" -> intent.putExtra(
              RecognizerIntent.EXTRA_LANGUAGE_MODEL,
              RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH
            )

            else -> intent.putExtra(
              RecognizerIntent.EXTRA_LANGUAGE_MODEL,
              RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
          }
        }

        "EXTRA_MAX_RESULTS" -> {
          val extras = opts.getDouble(key)
          intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, extras.toInt())
        }

        "EXTRA_PARTIAL_RESULTS" -> {
          intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, opts.getBoolean(key))
        }

        "EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS" -> {
          val extras = opts.getDouble(key)
          intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, extras.toInt())
        }

        "EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS" -> {
          val extras = opts.getDouble(key)
          intent.putExtra(
            RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
            extras.toInt()
          )
        }

        "EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS" -> {
          val extras = opts.getDouble(key)
          intent.putExtra(
            RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
            extras.toInt()
          )
        }
      }
    }
    
    // Set default language model if not specified
    if (!languageModelSet) {
      intent.putExtra(
        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
      )
    }

    val localeString = getLocale(this.locale)
    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeString)
    
    // Add language preference hint for better recognition
    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeString)
    
    // Enable partial results by default for better UX
    if (!opts.hasKey("EXTRA_PARTIAL_RESULTS")) {
      intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    }
    
    speech?.startListening(intent)
  }

  private fun startSpeechWithPermissions(locale: String, opts: ReadableMap, callback: Callback) {
    this.locale = locale

    val mainHandler = Handler(reactContext.mainLooper)
    mainHandler.post {
      try {
        startListening(opts)
        isRecognizing = true
        callback.invoke(false)
      } catch (e: Exception) {
        callback.invoke(e.message)
      }
    }
  }

  fun startSpeech(locale: String?, opts: ReadableMap, callback: Callback?) {
    if (!isPermissionGranted() && opts.getBoolean("REQUEST_PERMISSIONS_AUTO")) {
      val PERMISSIONS = arrayOf<String>(Manifest.permission.RECORD_AUDIO)
      if (reactContext.currentActivity != null) {
        (reactContext.currentActivity as PermissionAwareActivity).requestPermissions(
          PERMISSIONS, 1
        ) { requestCode, permissions, grantResults ->
          var permissionsGranted = true
          for (i in permissions.indices) {
            val granted = grantResults[i] == PackageManager.PERMISSION_GRANTED
            permissionsGranted = permissionsGranted && granted
          }
          if (permissionsGranted) {
            startSpeechWithPermissions(locale!!, opts, callback!!)
          } else {
            val errorMessage = "Permission denied: RECORD_AUDIO permission is required"
            callback?.invoke(errorMessage)
          }
          permissionsGranted
        }
      } else {
        val errorMessage = "Current activity is null, cannot request permissions"
        callback?.invoke(errorMessage)
      }
      return
    }
    
    // Check if permission is granted before starting
    if (!isPermissionGranted()) {
      val errorMessage = "RECORD_AUDIO permission is required but not granted"
      callback?.invoke(errorMessage)
      return
    }
    
    startSpeechWithPermissions(locale!!, opts, callback!!)
  }


  fun stopSpeech(callback: Callback) {
    val mainHandler = Handler(reactContext.mainLooper)
    mainHandler.post {
      try {
        if (speech != null) {
          speech!!.stopListening()
        }
        isRecognizing = false
        callback.invoke(false)
      } catch (e: java.lang.Exception) {
        callback.invoke(e.message)
      }
    }
  }

  fun cancelSpeech(callback: Callback) {
    val mainHandler = Handler(reactContext.mainLooper)
    mainHandler.post {
      try {
        if (speech != null) {
          speech!!.cancel()
        }
        isRecognizing = false
        callback.invoke(false)
      } catch (e: java.lang.Exception) {
        callback.invoke(e.message)
      }
    }
  }

  fun destroySpeech(callback: Callback) {
    val mainHandler = Handler(reactContext.mainLooper)
    mainHandler.post {
      try {
        if (speech != null) {
          speech!!.destroy()
        }
        speech = null
        isRecognizing = false
        callback.invoke(false)
      } catch (e: java.lang.Exception) {
        callback.invoke(e.message)
      }
    }
  }

  fun isSpeechAvailable(callback: Callback) {
    val self: Voice = this
    val mainHandler = Handler(reactContext.mainLooper)
    mainHandler.post {
      try {
        val isSpeechAvailable = SpeechRecognizer.isRecognitionAvailable(self.reactContext)
        callback.invoke(isSpeechAvailable, false)
      } catch (e: java.lang.Exception) {
        callback.invoke(false, e.message)
      }
    }
  }

  fun getSpeechRecognitionServices(promise: Promise) {
    val mainHandler = Handler(reactContext.mainLooper)
    mainHandler.post {
      try {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val services = reactContext.packageManager
          .queryIntentServices(intent, PackageManager.MATCH_DEFAULT_ONLY)
        
        val serviceNames = Arguments.createArray()
        for (service in services) {
          serviceNames.pushString(service.serviceInfo.packageName)
        }
        promise.resolve(serviceNames)
      } catch (e: Exception) {
        promise.reject("GET_SERVICES_ERROR", e.message ?: "Failed to get speech recognition services", e)
      }
    }
  }

  fun getSupportedLocales(promise: Promise) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val result =
                    Arguments.createMap().apply {
                        putArray("locales", Arguments.createArray())
                        putArray("installedLocales", Arguments.createArray())
                    }

            promise.resolve(result)
            return
        }


        var serviceComponent: ComponentName? = null

        var didResolve = false

        // Speech Recognizer can only be ran on main thread
        Handler(reactContext.mainLooper).post {
            val recognizer =
                    if (serviceComponent != null) {
                        SpeechRecognizer.createSpeechRecognizer(
                                reactContext,
                                serviceComponent,
                        )
                    } else {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(reactContext)
                    }

            val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)

            recognizer?.checkRecognitionSupport(
                    recognizerIntent,
                    Executors.newSingleThreadExecutor(),
                    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
                    object : RecognitionSupportCallback {
                        override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                            Log.d(
                                    "VoiceGetSupportedLocales",
                                    "onSupportResult() called with recognitionSupport: $recognitionSupport"
                            )
                            // Seems to get called twice when using `createSpeechRecognizer()`
                            if (didResolve) {
                                return
                            }
                            didResolve = true
                            // These languages are supported but need to be downloaded before use.
                            val installedLocales = recognitionSupport.installedOnDeviceLanguages

                            val locales =
                                    recognitionSupport
                                            .supportedOnDeviceLanguages
                                            .union(installedLocales)
                                            .union(recognitionSupport.onlineLanguages)
                                            .sorted()
                            val result =
                                    Arguments.createMap().apply {
                                        putArray("locales", Arguments.fromList(locales))
                                        putArray(
                                                "installedLocales",
                                                Arguments.fromList(installedLocales)
                                        )
                                    }

                            promise.resolve(result)
                            recognizer.destroy()
                        }

                        override fun onError(error: Int) {
                            Log.e(
                                    "ExpoSpeechService",
                                    "getSupportedLocales.onError() called with error code: $error"
                            )
                            // This is a workaround for when both the onSupportResult and onError
                            // callbacks are called
                            // This occurs when providing some packages such as
                            // com.google.android.tts
                            // com.samsung.android.bixby.agent usually errors though
                            Handler(reactContext.mainLooper)
                                    .postDelayed(
                                            {
                                                if (didResolve) {
                                                    return@postDelayed
                                                }
                                                promise.reject(
                                                        "error_$error",
                                                        "Failed to retrieve supported locales with error: $error",
                                                        Throwable(),
                                                )
                                            },
                                            50
                                    )

                            recognizer.destroy()
                        }
                    },
            )
        }
    }

  private fun isPermissionGranted(): Boolean {
    val permission = Manifest.permission.RECORD_AUDIO
    val res: Int = ContextCompat.checkSelfPermission(reactContext, permission)
    return res == PackageManager.PERMISSION_GRANTED
  }

  fun isRecognizing(callback: Callback) {
    callback.invoke(isRecognizing)
  }

  /**
   * Send an event to JavaScript via RCTDeviceEventEmitter
   * Works with both Bridge mode and Bridgeless mode (new architecture)
   */
  private fun sendEvent(eventName: String, params: WritableMap) {
    val mainHandler = Handler(reactContext.mainLooper)
    mainHandler.post {
      try {
        val deviceEventEmitter = reactContext.getJSModule(RCTDeviceEventEmitter::class.java)
        deviceEventEmitter?.emit(eventName, params)
      } catch (e: Exception) {
        // Silently ignore event emission errors
      }
    }
  }

  private fun getErrorText(errorCode: Int): String {
    val message = when (errorCode) {
      SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
      SpeechRecognizer.ERROR_CLIENT -> "Client side error"
      SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Insufficient permissions"
      SpeechRecognizer.ERROR_NETWORK -> "Network error"
      SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
      SpeechRecognizer.ERROR_NO_MATCH -> "No match"
      SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "RecognitionService busy"
      SpeechRecognizer.ERROR_SERVER -> "error from server"
      SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech input"
      else -> "Didn't understand, please try again."
    }
    return message
  }


  override fun onReadyForSpeech(params: Bundle?) {
    val event = Arguments.createMap()
    event.putBoolean("error", false)
    sendEvent("onSpeechStart", event)
  }

  override fun onBeginningOfSpeech() {
    val event = Arguments.createMap()
    event.putBoolean("error", false)
    sendEvent("onSpeechStart", event)
  }

  override fun onRmsChanged(rmsdB: Float) {
    val event = Arguments.createMap()
    event.putDouble("value", rmsdB.toDouble())
    sendEvent("onSpeechVolumeChanged", event)
  }

  override fun onBufferReceived(buffer: ByteArray?) {
    val event = Arguments.createMap()
    event.putBoolean("isFinal", false)
    sendEvent("onSpeechRecognized", event)
  }

  override fun onEndOfSpeech() {
    val event = Arguments.createMap()
    event.putBoolean("error", false)
    sendEvent("onSpeechEnd", event)
    isRecognizing = false
  }

  override fun onError(error: Int) {
    isRecognizing = false
    val errorMessage = String.format("%d/%s", error, getErrorText(error))
    val errorData = Arguments.createMap()
    errorData.putString("message", errorMessage)
    errorData.putString("code", java.lang.String.valueOf(error))
    val event = Arguments.createMap()
    event.putMap("error", errorData)
    sendEvent("onSpeechError", event)
  }

  override fun onResults(results: Bundle?) {
    isRecognizing = false
    val arr = Arguments.createArray()
    
    if (results != null) {
      val matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
      if (matches != null) {
        for (result in matches) {
          if (!result.isNullOrEmpty()) {
            arr.pushString(result)
          }
        }
      }
    }
    
    val event = Arguments.createMap()
    event.putArray("value", arr)
    sendEvent("onSpeechResults", event)
  }

  override fun onPartialResults(partialResults: Bundle?) {
    val arr = Arguments.createArray()
    
    if (partialResults != null) {
      val matches = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
      
      if (matches != null && matches.isNotEmpty()) {
        for (result in matches) {
          if (!result.isNullOrEmpty()) {
            arr.pushString(result)
          }
        }
      }
    }
    
    val event = Arguments.createMap()
    event.putArray("value", arr)
    sendEvent("onSpeechPartialResults", event)
  }

  override fun onEvent(eventType: Int, params: Bundle?) {
    TODO("Not yet implemented")
  }
}
