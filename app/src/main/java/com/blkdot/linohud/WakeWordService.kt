package com.blkdot.linohud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat

/**
 * User-enabled foreground wake-word listener. Prefers Android on-device recognition.
 * If the on-device recognizer is unavailable or disconnects, it falls back to the
 * Android system recognizer with EXTRA_PREFER_OFFLINE (a preference, not a guarantee).
 */
class WakeWordService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private var recognitionActive = false
    private var serviceStopping = false
    private var usingOnDeviceRecognizer = true
    private var consecutiveErrors = 0
    private var recognitionHandled = false
    private val handler = Handler(Looper.getMainLooper())
    private var restartRunnable: Runnable? = null
    private val channelId = "lino_wake_word"

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopListening()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PAUSE_LISTENING) {
            stopRecognitionOnly()
            return START_STICKY
        }
        serviceStopping = false
        startForeground(NOTIFICATION_ID, buildNotification("Escuchando la palabra «Lino»"))
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            updateNotification("El servicio de reconocimiento de voz de Android no está disponible.")
            stopSelf()
            return START_NOT_STICKY
        }
        usingOnDeviceRecognizer =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        consecutiveErrors = 0
        startRecognition()
        return START_NOT_STICKY
    }

    private fun startRecognition() {
        if (recognitionActive) return
        recognitionActive = true
        recognitionHandled = false
        recognizer?.destroy()
        recognizer = try {
            if (usingOnDeviceRecognizer &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                usingOnDeviceRecognizer = false
                SpeechRecognizer.createSpeechRecognizer(this)
            }
        } catch (_: Exception) {
            recognitionActive = false
            scheduleRestart(null, 1500L)
            return
        }
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { }
            override fun onError(error: Int) {
                // cancel()/destroy() after a successful partial match may itself
                // produce an error callback. Do not restart the listener then.
                if (recognitionHandled || serviceStopping) return
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    stopSelf()
                    return
                }
                consecutiveErrors++
                if (usingOnDeviceRecognizer &&
                    (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED || consecutiveErrors >= 3)) {
                    usingOnDeviceRecognizer = false
                    updateNotification("Reiniciando el reconocimiento de voz de Android…")
                }
                scheduleRestart(error)
            }
            override fun onResults(results: Bundle?) {
                if (recognitionHandled || serviceStopping) return
                recognitionActive = false
                consecutiveErrors = 0
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (!handleRecognizedText(heard)) {
                    scheduleRestart(null, 1000L)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val heard = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                handleRecognizedText(heard)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        runCatching { recognizer?.startListening(request) }
            .onFailure { scheduleRestart(null, 1000L) }
    }


    /**
     * Handles both partial and final hypotheses. Returns true once the wake word
     * has been consumed, preventing duplicate launches from later callbacks.
     */
    private fun handleRecognizedText(rawText: String): Boolean {
        if (recognitionHandled || serviceStopping) return recognitionHandled
        val heard = rawText.lowercase()
        val wakeMatch = Regex("\\blino\\b", RegexOption.IGNORE_CASE).find(heard)
            ?: return false

        recognitionHandled = true
        val command = heard.substring(wakeMatch.range.last + 1)
            .trim().trimStart(',', '.', '!', '?', ':', ';').trim()
        stopRecognitionOnly()

        if (command.isNotBlank()) {
            val systemResult = SystemCommandRouter.execute(this, command)
            if (systemResult != null) {
                updateNotification(systemResult)
                scheduleRestart(null, 450L)
                return true
            }
        }

        val openChat = Intent(this, AssistantActivity::class.java).apply {
            putExtra(EXTRA_WAKE_WORD, true)
            if (command.isNotBlank()) putExtra(EXTRA_WAKE_WORD_COMMAND, command)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val opened = runCatching { startActivity(openChat) }.isSuccess
        updateNotification(
            if (opened) "Lino detectado. Abriendo el chat."
            else "Lino detectado. Toque para abrir el chat de voz."
        )
        return true
    }

    private fun scheduleRestart(error: Int?, delayOverride: Long? = null) {
        recognitionActive = false
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        restartRunnable?.let(handler::removeCallbacks)
        val delay = delayOverride ?: when (error) {
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> 2500L
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 1000L
            else -> 1600L
        }
        val task = Runnable {
            restartRunnable = null
            if (!serviceStopping && !recognitionActive) startRecognition()
        }
        restartRunnable = task
        handler.postDelayed(task, delay)
    }

    private fun stopRecognitionOnly() {
        restartRunnable?.let(handler::removeCallbacks)
        restartRunnable = null
        recognitionActive = false
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
    }

    private fun stopListening() {
        serviceStopping = true
        stopRecognitionOnly()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun buildNotification(message: String): Notification {
        val openChat = Intent(this, AssistantActivity::class.java).putExtra(EXTRA_WAKE_WORD, true)
        val content = PendingIntent.getActivity(
            this, 20, openChat,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 21, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Lino · escucha por voz")
            .setContentText(message)
            .setContentIntent(content)
            .setOngoing(true)
            .addAction(0, "Desactivar", stop)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Activación por voz de Lino", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        serviceStopping = true
        stopRecognitionOnly()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.blkdot.linohud.action.START_WAKE_WORD"
        const val ACTION_STOP = "com.blkdot.linohud.action.STOP_WAKE_WORD"
        const val ACTION_PAUSE_LISTENING = "com.blkdot.linohud.action.PAUSE_WAKE_WORD_LISTENING"
        const val EXTRA_WAKE_WORD = "lino_wake_word_detected"
        const val EXTRA_WAKE_WORD_COMMAND = "lino_wake_word_command"
        private const val NOTIFICATION_ID = 7104
    }
}
