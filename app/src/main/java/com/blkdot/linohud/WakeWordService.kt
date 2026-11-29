package com.blkdot.linohud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.alphacephei.vosk.Model
import com.alphacephei.vosk.Recognizer
import com.alphacephei.vosk.android.RecognitionListener
import com.alphacephei.vosk.android.SpeechService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * User-enabled foreground wake-word listener powered by continuous local Vosk recognition.
 * The Spanish model is downloaded once into app-private storage and reused by the chat.
 */
class WakeWordService : Service() {
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speechService: SpeechService? = null
    private var modelLoading = false
    private var listeningRequested = false
    private var serviceStopping = false
    private var recognitionHandled = false
    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var restartRunnable: Runnable? = null
    private val channelId = "lino_wake_word"

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                listeningRequested = false
                stopListening()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_LISTENING -> {
                listeningRequested = false
                stopRecognitionOnly()
                return START_STICKY
            }
        }
        serviceStopping = false
        listeningRequested = true
        startForeground(NOTIFICATION_ID, buildNotification("Preparando reconocimiento español local…"))
        startVoskRecognition()
        return START_NOT_STICKY
    }

    private fun startVoskRecognition() {
        if (!listeningRequested || serviceStopping || modelLoading || speechService != null) return
        modelLoading = true
        updateNotification("Preparando el modelo español de voz…")
        serviceScope.launch {
            try {
                val loaded = VoskModelManager.load(applicationContext) { progress ->
                    handler.post { updateNotification("Descargando modelo español: $progress%") }
                }
                if (!listeningRequested || serviceStopping) return@launch
                model = loaded
                val activeRecognizer = Recognizer(loaded, 16_000.0f)
                val activeService = SpeechService(activeRecognizer, 16_000.0f)
                recognizer = activeRecognizer
                speechService = activeService
                recognitionHandled = false
                activeService.startListening(object : RecognitionListener {
                    override fun onPartialResult(hypothesis: String?) {
                        if (hypothesis.isNullOrBlank()) return
                        handleRecognizedText(readHypothesis(hypothesis, "partial"))
                    }

                    override fun onResult(hypothesis: String?) {
                        if (hypothesis.isNullOrBlank()) return
                        handleRecognizedText(readHypothesis(hypothesis, "text"))
                    }

                    override fun onFinalResult(hypothesis: String?) {
                        if (hypothesis.isNullOrBlank()) return
                        handleRecognizedText(readHypothesis(hypothesis, "text"))
                    }

                    override fun onError(exception: Exception?) {
                        if (!listeningRequested || serviceStopping) return
                        updateNotification("Error del micrófono local. Reintentando en unos segundos…")
                        scheduleRestart(2500L)
                    }

                    override fun onTimeout() {
                        if (listeningRequested && !serviceStopping) scheduleRestart(900L)
                    }
                })
                updateNotification("Escuchando «Lino» · reconocimiento local")
            } catch (error: Exception) {
                updateNotification("No se pudo iniciar la voz local: ${error.message ?: "error desconocido"}")
                if (listeningRequested && !serviceStopping) scheduleRestart(5000L)
            } finally {
                modelLoading = false
            }
        }
    }

    private fun readHypothesis(json: String, field: String): String =
        runCatching { JSONObject(json).optString(field, "") }.getOrDefault("")

    private fun handleRecognizedText(rawText: String): Boolean {
        if (recognitionHandled || serviceStopping || !listeningRequested) return recognitionHandled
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
                scheduleRestart(700L)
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

    private fun scheduleRestart(delayMs: Long) {
        stopRecognitionOnly()
        restartRunnable?.let(handler::removeCallbacks)
        val task = Runnable {
            restartRunnable = null
            startVoskRecognition()
        }
        restartRunnable = task
        handler.postDelayed(task, delayMs)
    }

    private fun stopRecognitionOnly() {
        restartRunnable?.let(handler::removeCallbacks)
        restartRunnable = null
        val oldService = speechService
        val oldRecognizer = recognizer
        speechService = null
        recognizer = null
        runCatching { oldService?.cancel() }
        runCatching { oldService?.shutdown() }
        runCatching { oldRecognizer?.close() }
    }

    private fun stopListening() {
        serviceStopping = true
        listeningRequested = false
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
            val channel = NotificationChannel(
                channelId, "Activación por voz de Lino", NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        serviceStopping = true
        listeningRequested = false
        stopRecognitionOnly()
        serviceScope.cancel()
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
