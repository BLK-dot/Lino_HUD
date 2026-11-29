package com.blkdot.linohud

import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private val AssistantBackground = Color(0xFF080D16)
private val AssistantPanel = Color(0xFF111B2A)
private val AssistantAccent = Color(0xFF42C8F5)
private val AssistantMuted = Color(0xFF91A4B8)
private val AssistantText = Color(0xFFEAF4FC)

private data class ChatLine(val role: String, val text: String)

class AssistantActivity : ComponentActivity() {

    private val chat = mutableStateOf<List<ChatLine>>(emptyList())
    private val draft = mutableStateOf("")
    private val status = mutableStateOf("Gemma responde en local. Las consultas de información externa se envían a DuckDuckGo.")
    private val busy = mutableStateOf(false)
    private val modelReady = mutableStateOf(false)
    private val engineReady = mutableStateOf(false)
    private val importProgress = mutableStateOf(0f)
    private val importing = mutableStateOf(false)
    private var engine: LocalAssistantEngine? = null
    private val modelReadyCallbacks = mutableListOf<() -> Unit>()
    private var speechRecognizer: SpeechRecognizer? = null
    private val webSearch = DuckDuckGoSearch()
    private var speechCaptureActive = false
    private var speechResultHandled = true
    private var voiceSessionId = 0
    private var wakeRearmGeneration = 0

    private val modelFile: File
        get() = File(filesDir, "models/gemma3-1b-it-int4.litertlm")

    private val chooseModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
    }

    private val requestAudioPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceInput() else status.value = "Se necesita permiso de micrófono para recibir órdenes de voz."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        modelReady.value = modelFile.isFile && modelFile.length() > 500_000_000L
        setContent {
            MaterialTheme {
                AssistantConversationScreen(
                    messages = chat.value,
                    draft = draft.value,
                    status = status.value,
                    busy = busy.value,
                    modelReady = modelReady.value,
                    engineReady = engineReady.value,
                    importing = importing.value,
                    importProgress = importProgress.value,
                    onDraftChange = { draft.value = it },
                    onSend = ::sendMessage,
                    onVoice = ::requestVoiceInput,
                    onPrepareModel = ::prepareModel,
                    onOpenModelInfo = ::openModelInfo,
                    onOpenTerms = ::openTerms,
                    onImportModel = { chooseModel.launch(arrayOf("*/*")) },
                    onBack = ::finish
                )
            }
        }
        window.decorView.post { handleWakeWordIntent(intent) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        window.decorView.post { handleWakeWordIntent(intent) }
    }

    override fun onStop() {
        stopVoiceCapture()
        armWakeWordListener()
        super.onStop()
    }

    private fun handleWakeWordIntent(source: Intent) {
        if (!source.getBooleanExtra(WakeWordService.EXTRA_WAKE_WORD, false)) {
            initializeModel()
            return
        }
        pauseWakeWordListener()
        val spokenCommand = source.getStringExtra(WakeWordService.EXTRA_WAKE_WORD_COMMAND).orEmpty().trim()
        initializeModel {
            if (spokenCommand.isNotBlank()) {
                draft.value = spokenCommand
                sendMessage()
            } else {
                requestVoiceInput()
            }
        }
    }

    private fun requestVoiceInput() {
        pauseWakeWordListener()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startVoiceInput()
        else requestAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startVoiceInput() {
        if (isFinishing || isDestroyed || busy.value || speechCaptureActive) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.value = "El reconocimiento de voz de Android no está disponible."
            rearmWakeWordListenerDelayed(1800L)
            return
        }

        // A single active recognizer is allowed. Old callbacks are invalidated
        // before a new instance is created to avoid overlapping audio sessions.
        stopVoiceCapture()
        speechCaptureActive = true
        speechResultHandled = false
        val sessionId = ++voiceSessionId

        val recognizer = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
        } catch (error: Exception) {
            speechCaptureActive = false
            speechResultHandled = true
            status.value = "No se pudo preparar el reconocimiento: ${error.message ?: "error desconocido"}"
            rearmWakeWordListenerDelayed(2200L)
            return
        }

        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (sessionId == voiceSessionId && !speechResultHandled) status.value = "Escuchando su orden…"
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (sessionId == voiceSessionId && !speechResultHandled) status.value = "Interpretando la orden…"
            }
            override fun onError(error: Int) {
                if (sessionId != voiceSessionId || speechResultHandled || isFinishing || isDestroyed) return
                val waitMs = when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> 2500L
                    SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> 6000L
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 1200L
                    else -> 1800L
                }
                status.value = "No se ha podido reconocer la orden (código $error)."
                finishVoiceCaptureAndRearm(waitMs)
            }
            override fun onResults(results: Bundle?) {
                if (sessionId != voiceSessionId || speechResultHandled || isFinishing || isDestroyed) return
                speechResultHandled = true
                speechCaptureActive = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (spoken.isBlank()) {
                    status.value = "No se ha reconocido ninguna orden."
                    finishVoiceCaptureAndRearm(1200L)
                    return
                }
                val command = spoken.replace(Regex("^lino[,.!?\\s]*", RegexOption.IGNORE_CASE), "").trim()
                if (command.isBlank()) {
                    status.value = "No se ha recibido ninguna orden después de la palabra clave."
                    finishVoiceCaptureAndRearm(1200L)
                    return
                }
                stopVoiceCapture()
                draft.value = command
                sendMessage()
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        runCatching { recognizer.startListening(request) }
            .onFailure { error ->
                status.value = "No se pudo iniciar el micrófono: ${error.message ?: "error desconocido"}"
                finishVoiceCaptureAndRearm(1800L)
            }
    }

    private fun stopVoiceCapture() {
        voiceSessionId++
        speechCaptureActive = false
        speechResultHandled = true
        val oldRecognizer = speechRecognizer
        speechRecognizer = null
        runCatching { oldRecognizer?.cancel() }
        runCatching { oldRecognizer?.destroy() }
    }

    private fun finishVoiceCaptureAndRearm(delayMs: Long = 1200L) {
        stopVoiceCapture()
        rearmWakeWordListenerDelayed(delayMs)
    }

    private fun rearmWakeWordListenerDelayed(delayMs: Long = 400L) {
        val generation = ++wakeRearmGeneration
        lifecycleScope.launch {
            delay(delayMs)
            if (generation == wakeRearmGeneration) armWakeWordListener()
        }
    }

    private fun pauseWakeWordListener() {
        wakeRearmGeneration++
        val enabled = getSharedPreferences("lino_hud_preferences", MODE_PRIVATE)
            .getBoolean("wake_word_enabled", false)
        if (!enabled) return
        runCatching {
            startService(Intent(this, WakeWordService::class.java).setAction(WakeWordService.ACTION_PAUSE_LISTENING))
        }
    }

    private fun armWakeWordListener() {
        if (isFinishing || isDestroyed) return
        val enabled = getSharedPreferences("lino_hud_preferences", MODE_PRIVATE)
            .getBoolean("wake_word_enabled", false)
        if (!enabled) return
        runCatching {
            val serviceIntent = Intent(this, WakeWordService::class.java).setAction(WakeWordService.ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
            else startService(serviceIntent)
        }
    }

    private fun openModelInfo() {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
            "https://huggingface.co/litert-community/Gemma3-1B-IT"
        )))
    }

    private fun openTerms() {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://gemma.ai/resources/terms/")))
    }

    private fun importModel(uri: Uri) {
        if (importing.value) return
        lifecycleScope.launch {
            importing.value = true
            importProgress.value = 0f
            status.value = "Copiando el modelo al almacenamiento privado de Lino…"
            val destination = modelFile
            val temporary = File(destination.parentFile, destination.name + ".part")
            try {
                withContext(Dispatchers.IO) {
                    destination.parentFile?.mkdirs()
                    val total = contentResolver.openAssetFileDescriptor(uri, "r")?.use {
                        it.length
                    } ?: -1L
                    contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { "No se pudo abrir el archivo seleccionado." }
                        FileOutputStream(temporary).use { output ->
                            val buffer = ByteArray(1024 * 1024)
                            var copied = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                copied += count
                                if (total > 0L) {
                                    val progress = (copied.toFloat() / total).coerceIn(0f, 1f)
                                    runOnUiThread { importProgress.value = progress }
                                }
                            }
                            output.fd.sync()
                        }
                    }
                    require(temporary.length() > 500_000_000L) {
                        "El archivo no parece ser el modelo Gemma 3 1B INT4 esperado (aprox. 584 MB)."
                    }
                    if (destination.exists()) destination.delete()
                    check(temporary.renameTo(destination)) {
                        "No se pudo guardar el modelo en el almacenamiento privado."
                    }
                }
                engine?.let { old -> Thread { old.close() }.start() }
                engine = null
                engineReady.value = false
                modelReady.value = true
                status.value = "Modelo importado. Ya puede inicializar el motor local."
            } catch (error: Exception) {
                temporary.delete()
                status.value = error.message ?: "No se pudo importar el modelo."
            } finally {
                importing.value = false
            }
        }
    }

    private fun prepareModel() {
        initializeModel()
    }

    /**
     * Initializes Gemma once. The optional callback is used by wake-word activation
     * so speech capture starts only after model initialization has completed.
     * System commands remain available even if the local model is not installed.
     */
    private fun initializeModel(onComplete: (() -> Unit)? = null) {
        if (engineReady.value) {
            onComplete?.invoke()
            return
        }
        if (busy.value || importing.value) {
            if (onComplete != null) modelReadyCallbacks.add(onComplete)
            return
        }
        if (!modelFile.isFile) {
            status.value = "No se ha encontrado Gemma. Podré ejecutar órdenes directas del sistema, pero para conversar debe importar e iniciar el modelo."
            onComplete?.invoke()
            return
        }
        lifecycleScope.launch {
            busy.value = true
            status.value = "Activación detectada. Preparando Gemma automáticamente…"
            try {
                val candidate = LocalAssistantEngine(modelFile, cacheDir)
                candidate.initialize()
                engine = candidate
                engineReady.value = true
                status.value = "Gemma está preparado. Ya puede hablar con Lino."
            } catch (error: Exception) {
                status.value = error.message ?: "No se pudo iniciar el motor local."
            } finally {
                busy.value = false
                onComplete?.invoke()
                val callbacks = modelReadyCallbacks.toList()
                modelReadyCallbacks.clear()
                callbacks.forEach { callback -> callback() }
            }
        }
    }

    private fun sendMessage() {
        val prompt = draft.value.trim()
        if (prompt.isEmpty() || busy.value) return
        val commandResult = SystemCommandRouter.execute(this, prompt)
        if (commandResult != null) {
            draft.value = ""
            chat.value = chat.value + ChatLine("user", prompt) + ChatLine("assistant", commandResult)
            status.value = "Orden del sistema procesada localmente."
            rearmWakeWordListenerDelayed()
            return
        }
        val activeEngine = engine
        if (activeEngine == null || !engineReady.value) {
            status.value = "El modelo todavía no está preparado. Impórtelo e inicialice el motor."
            armWakeWordListener()
            return
        }

        draft.value = ""
        chat.value = chat.value + ChatLine("user", prompt) + ChatLine("assistant", "")
        busy.value = true
        status.value = "Lino está analizando la pregunta…"

        lifecycleScope.launch {
            try {
                val deterministic = AssistantTools.deterministicAnswer(prompt)
                if (deterministic != null) {
                    appendAssistantText(deterministic)
                    status.value = "Respuesta calculada con herramientas locales."
                    return@launch
                }

                var modelPrompt = prompt
                var sources: List<WebSearchResult> = emptyList()
                if (AssistantTools.shouldSearch(prompt)) {
                    status.value = "Buscando información en internet…"
                    sources = try {
                        webSearch.search(prompt)
                    } catch (error: Exception) {
                        status.value = "No se pudo completar la búsqueda web; se indicará que no hay fuentes verificadas."
                        emptyList()
                    }
                    if (sources.isEmpty()) {
                        appendAssistantText("No he podido recuperar resultados web para verificar esta pregunta. No voy a inventar una respuesta.")
                        status.value = "Búsqueda sin resultados; respuesta no verificada."
                        return@launch
                    }
                    modelPrompt = AssistantTools.promptWithSources(prompt, sources)
                }

                status.value = if (sources.isNotEmpty()) {
                    "Fuentes recuperadas. Lino está preparando la respuesta…"
                } else {
                    "Lino está generando la respuesta…"
                }

                val generatedText = StringBuilder()
                activeEngine.sendMessage(modelPrompt) { chunk ->
                    generatedText.append(chunk)
                    runOnUiThread { appendAssistantText(chunk) }
                }

                // LiteRT can complete a stream without yielding usable text.
                // Never leave the user with only a source list in that case.
                if (sources.isNotEmpty() && generatedText.toString().isBlank()) {
                    val evidenceFallback = sources.take(3).joinToString("\\n\\n") { result ->
                        val excerpt = result.snippet.trim().ifBlank { "El resultado no incluye un extracto." }
                        "• ${result.title}: ${excerpt}"
                    }
                    appendAssistantText(
                        "He encontrado estos resultados, pero el modelo no ha generado una respuesta. " +
                            "No voy a inventar una conclusión. Esto es lo que muestran los extractos:\\n\\n" +
                            evidenceFallback
                    )
                    status.value = "El modelo no generó texto; se muestran los extractos recuperados."
                }

                if (sources.isNotEmpty()) {
                    val sourceText = "\n\nFuentes consultadas:\n" +
                        sources.joinToString("\n") { "• ${it.title} — ${it.url}" }
                    appendAssistantText(sourceText)
                    status.value = "Respuesta generada localmente con resultados de DuckDuckGo."
                } else {
                    status.value = "Respuesta generada localmente. No se han adjuntado fuentes web."
                }
            } catch (error: Exception) {
                status.value = error.message ?: "Se produjo un error al generar la respuesta."
            } finally {
                busy.value = false
                rearmWakeWordListenerDelayed()
            }
        }
    }

    private fun appendAssistantText(chunk: String) {
        val current = chat.value.toMutableList()
        if (current.isNotEmpty() && current.last().role == "assistant") {
            val last = current.last()
            current[current.lastIndex] = last.copy(text = last.text + chunk)
            chat.value = current
        }
    }

    override fun onDestroy() {
        engine?.let { old -> Thread { old.close() }.start() }
        engine = null
        stopVoiceCapture()
        super.onDestroy()
    }
}

@Composable
private fun AssistantConversationScreen(
    messages: List<ChatLine>,
    draft: String,
    status: String,
    busy: Boolean,
    modelReady: Boolean,
    engineReady: Boolean,
    importing: Boolean,
    importProgress: Float,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onVoice: () -> Unit,
    onPrepareModel: () -> Unit,
    onOpenModelInfo: () -> Unit,
    onOpenTerms: () -> Unit,
    onImportModel: () -> Unit,
    onBack: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = AssistantBackground) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("LINO", color = AssistantText, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                    Text("ASISTENTE LOCAL", color = AssistantAccent, fontSize = 10.sp, letterSpacing = 2.sp)
                }
                Button(
                    onClick = onBack,
                    colors = ButtonDefaults.buttonColors(containerColor = AssistantPanel, contentColor = AssistantText)
                ) { Text("VOLVER") }
            }

            if (!modelReady) {
                Column(
                    modifier = Modifier.fillMaxWidth().background(AssistantPanel, RoundedCornerShape(14.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("MODELO NO INSTALADO", color = AssistantAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Gemma 3 1B INT4 ocupa aproximadamente 584 MB. Por licencia, el modelo no se incluye en la APK.",
                        color = AssistantText, fontSize = 13.sp
                    )
                    Text(
                        "El archivo esperado se llama gemma3-1b-it-int4.litertlm. El repositorio exige revisar sus condiciones antes de acceder al archivo. Si no tiene capacidad legal para aceptar esos términos, un adulto responsable debe revisarlos y gestionar el acceso.",
                        color = AssistantMuted, fontSize = 11.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenTerms, colors = ButtonDefaults.buttonColors(containerColor = AssistantPanel)) {
                            Text("LICENCIA", color = AssistantAccent, fontSize = 10.sp)
                        }
                        Button(onClick = onOpenModelInfo, colors = ButtonDefaults.buttonColors(containerColor = AssistantAccent)) {
                            Text("FICHA OFICIAL", color = AssistantBackground, fontSize = 10.sp)
                        }
                    }
                    Button(
                        onClick = onImportModel,
                        enabled = !importing,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = AssistantAccent, contentColor = AssistantBackground)
                    ) { Text(if (importing) "IMPORTANDO…" else "IMPORTAR ARCHIVO DEL MODELO") }
                    if (importing) {
                        CircularProgressIndicator(progress = { importProgress }, color = AssistantAccent)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().background(AssistantPanel, RoundedCornerShape(12.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("GEMMA 3 1B · INSTALADO", color = AssistantAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Button(
                        onClick = onPrepareModel,
                        enabled = !busy && !engineReady,
                        colors = ButtonDefaults.buttonColors(containerColor = AssistantAccent)
                    ) {
                        Text(if (engineReady) "MOTOR LISTO" else "INICIAR", color = AssistantBackground, fontSize = 10.sp)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        Text(
                            "Gemma genera las respuestas en el dispositivo. Las preguntas que requieren información externa se consultan en DuckDuckGo; solo se envía la consulta de búsqueda.",
                            color = AssistantMuted, fontSize = 13.sp
                        )
                    }
                }
                items(messages) { line ->
                    val fromUser = line.role == "user"
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = if (fromUser) Alignment.CenterEnd else Alignment.CenterStart
                    ) {
                        Text(
                            text = line.text.ifBlank { if (busy && !fromUser) "…" else "" },
                            modifier = Modifier.background(
                                if (fromUser) Color(0xFF17364A) else AssistantPanel,
                                RoundedCornerShape(14.dp)
                            ).padding(12.dp),
                            color = AssistantText,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            Text(status, color = AssistantMuted, fontSize = 11.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Escriba a Lino…", color = AssistantMuted) },
                    enabled = engineReady && !busy,
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() })
                )
                Button(
                    onClick = onVoice,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = AssistantPanel, contentColor = AssistantAccent)
                ) { Text("MIC", fontSize = 10.sp) }
                Button(
                    onClick = onSend,
                    enabled = engineReady && !busy && draft.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = AssistantAccent, contentColor = AssistantBackground)
                ) { Text("ENVIAR", fontSize = 10.sp) }
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp, color = AssistantAccent)
                    Text("Procesando en el dispositivo…", color = AssistantMuted, fontSize = 10.sp)
                }
            }
        }
    }
}
