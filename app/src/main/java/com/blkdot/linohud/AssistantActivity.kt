package com.blkdot.linohud

import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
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
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener as VoskRecognitionListener
import org.vosk.android.SpeechService
import org.json.JSONObject

private data class AssistantPalette(
    val name: String,
    val background: Color,
    val panel: Color,
    val accent: Color,
    val muted: Color,
    val text: Color,
    val userBubble: Color,
    val cornerDp: Int,
    val tagline: String
)

private val AssistantPalettes = listOf(
    AssistantPalette("OBSIDIAN", Color(0xFF0B0B0D), Color(0xFF171719), Color(0xFFB8F36B), Color(0xFF9A9AA2), Color(0xFFF3F3EF), Color(0xFF344522), 12, "QUIET MODE · READY"),
    AssistantPalette("AURORA", Color(0xFF07131A), Color(0xFF102B33), Color(0xFF55E6D0), Color(0xFF92B8BD), Color(0xFFE8FFFF), Color(0xFF17443F), 22, "AURORA LINK · ACTIVE"),
    AssistantPalette("CYBERDECK", Color(0xFF030806), Color(0xFF09150F), Color(0xFF54FF8A), Color(0xFF77A58A), Color(0xFFD8FFE5), Color(0xFF123A23), 5, "CORE ONLINE // 01"),
    AssistantPalette("SOLAR", Color(0xFFF2EFE7), Color(0xFFFFFFFF), Color(0xFFB95F32), Color(0xFF756E64), Color(0xFF24231F), Color(0xFFF0D8C9), 16, "YOUR DAY, IN ORDER"),
    AssistantPalette("ORBIT", Color(0xFF0A0618), Color(0xFF17102A), Color(0xFFC18CFF), Color(0xFFA99BC4), Color(0xFFF4EDFF), Color(0xFF39234F), 24, "ORBITAL SYSTEM · ONLINE")
)

private data class ChatLine(val role: String, val text: String)

class AssistantActivity : ComponentActivity() {

    companion object { const val EXTRA_START_VOICE_CAPTURE = "com.blkdot.linohud.EXTRA_START_VOICE_CAPTURE" }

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
    private var voskRecognizer: Recognizer? = null
    private var voskSpeechService: SpeechService? = null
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
        val hudPreferences = getSharedPreferences("lino_hud_preferences", MODE_PRIVATE)
        val selectedTheme = hudPreferences.getInt("hud_theme_index", 0).coerceIn(0, AssistantPalettes.lastIndex)
        val showBrand = hudPreferences.getBoolean("show_brand_name", true)
        setContent {
            val assistantPalette = AssistantPalettes[selectedTheme]
            MaterialTheme {
                AssistantConversationScreen(
                    palette = assistantPalette,
                    showBrand = showBrand,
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
        if (source.getBooleanExtra(EXTRA_START_VOICE_CAPTURE, false)) {
            initializeModel { requestVoiceInput() }
            return
        }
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
        stopVoiceCapture()
        speechCaptureActive = true
        speechResultHandled = false
        val sessionId = ++voiceSessionId
        status.value = "Preparando el reconocimiento español local…"

        lifecycleScope.launch {
            try {
                val model = VoskModelManager.load(applicationContext) { progress ->
                    runOnUiThread { status.value = "Descargando modelo español: $progress%" }
                }
                if (sessionId != voiceSessionId || !speechCaptureActive || isFinishing || isDestroyed) return@launch

                val activeRecognizer = Recognizer(model, 16_000.0f)
                val activeService = SpeechService(activeRecognizer, 16_000.0f)
                voskRecognizer = activeRecognizer
                voskSpeechService = activeService
                status.value = "Escuchando. Puede hablar con Lino."

                activeService.startListening(object : VoskRecognitionListener {
                    override fun onPartialResult(hypothesis: String?) {
                        if (sessionId != voiceSessionId || speechResultHandled || hypothesis.isNullOrBlank()) return
                        val partial = readVoskText(hypothesis, "partial")
                        if (partial.isNotBlank()) status.value = "Escuchando: $partial"
                    }

                    override fun onResult(hypothesis: String?) {
                        handleVoskFinalText(sessionId, hypothesis)
                    }

                    override fun onFinalResult(hypothesis: String?) {
                        handleVoskFinalText(sessionId, hypothesis)
                    }

                    override fun onError(exception: Exception?) {
                        if (sessionId != voiceSessionId || speechResultHandled || isFinishing || isDestroyed) return
                        status.value = "Error del reconocimiento local: ${exception?.message ?: "micrófono no disponible"}"
                        finishVoiceCaptureAndRearm(2500L)
                    }

                    override fun onTimeout() {
                        if (sessionId == voiceSessionId && !speechResultHandled) {
                            status.value = "No se ha detectado voz. Puede volver a intentarlo."
                            finishVoiceCaptureAndRearm(1200L)
                        }
                    }
                })
            } catch (error: Exception) {
                if (sessionId == voiceSessionId) {
                    status.value = "No se pudo preparar la voz local: ${error.message ?: "error desconocido"}"
                    finishVoiceCaptureAndRearm(3000L)
                }
            }
        }
    }

    private fun readVoskText(json: String, field: String): String =
        runCatching { JSONObject(json).optString(field, "") }.getOrDefault("")

    private fun handleVoskFinalText(sessionId: Int, hypothesis: String?) {
        if (sessionId != voiceSessionId || speechResultHandled || isFinishing || isDestroyed || hypothesis.isNullOrBlank()) return
        val spoken = readVoskText(hypothesis, "text").trim()
        if (spoken.isBlank()) return
        val command = spoken.replace(Regex("^lino[,.!?\\s]*", RegexOption.IGNORE_CASE), "").trim()
        if (command.isBlank()) {
            status.value = "Le escucho. Diga la orden."
            return
        }
        speechResultHandled = true
        stopVoiceCapture()
        draft.value = command
        sendMessage()
    }

    private fun stopVoiceCapture() {
        voiceSessionId++
        speechCaptureActive = false
        speechResultHandled = true
        val oldService = voskSpeechService
        val oldRecognizer = voskRecognizer
        voskSpeechService = null
        voskRecognizer = null
        runCatching { oldService?.cancel() }
        runCatching { oldService?.shutdown() }
        runCatching { oldRecognizer?.close() }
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
                    appendassistantText(deterministic)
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
                        appendassistantText("No he podido recuperar resultados web para verificar esta pregunta. No voy a inventar una respuesta.")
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
                    runOnUiThread { appendassistantText(chunk) }
                }

                // LiteRT can complete a stream without yielding usable text.
                // Never leave the user with only a source list in that case.
                if (sources.isNotEmpty() && generatedText.toString().isBlank()) {
                    val evidenceFallback = sources.take(3).joinToString("\\n\\n") { result ->
                        val excerpt = result.snippet.trim().ifBlank { "El resultado no incluye un extracto." }
                        "• ${result.title}: ${excerpt}"
                    }
                    appendassistantText(
                        "He encontrado estos resultados, pero el modelo no ha generado una respuesta. " +
                            "No voy a inventar una conclusión. Esto es lo que muestran los extractos:\\n\\n" +
                            evidenceFallback
                    )
                    status.value = "El modelo no generó texto; se muestran los extractos recuperados."
                }

                if (sources.isNotEmpty()) {
                    val sourceText = "\n\nFuentes consultadas:\n" +
                        sources.joinToString("\n") { "• ${it.title} — ${it.url}" }
                    appendassistantText(sourceText)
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

    private fun appendassistantText(chunk: String) {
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
private fun AssistantLinoAvatar(palette: AssistantPalette) {
    Canvas(Modifier.height(58.dp).width(58.dp)) {
        val accent = palette.accent
        val cx = size.width / 2f
        val cy = size.height / 2f
        drawCircle(accent.copy(alpha = 0.12f), radius = size.minDimension * 0.48f)
        drawCircle(accent, radius = size.minDimension * 0.43f, style = Stroke(width = 2.5.dp.toPx()))
        val face = Path().apply {
            moveTo(cx, cy - size.height * 0.28f)
            lineTo(cx + size.width * 0.25f, cy - size.height * 0.13f)
            lineTo(cx + size.width * 0.25f, cy + size.height * 0.16f)
            lineTo(cx, cy + size.height * 0.29f)
            lineTo(cx - size.width * 0.25f, cy + size.height * 0.16f)
            lineTo(cx - size.width * 0.25f, cy - size.height * 0.13f)
            close()
        }
        drawPath(face, palette.background, style = Stroke(width = 2.5.dp.toPx()))
        drawCircle(accent, radius = size.minDimension * 0.05f, center = androidx.compose.ui.geometry.Offset(cx - size.width * 0.105f, cy))
        drawCircle(accent, radius = size.minDimension * 0.05f, center = androidx.compose.ui.geometry.Offset(cx + size.width * 0.105f, cy))
    }
}

@Composable
private fun AssistantConversationScreen(
    palette: AssistantPalette,
    showBrand: Boolean,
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
    val assistantBackground = palette.background
    val assistantPanel = palette.panel
    val assistantAccent = palette.accent
    val assistantMuted = palette.muted
    val assistantText = palette.text
    Surface(modifier = Modifier.fillMaxSize(), color = assistantBackground) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AssistantLinoAvatar(palette)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (showBrand) {
                            Text(if (palette.name == "CYBERDECK") "LINO // CORE" else "LINO", color = assistantText, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                        } else {
                            Text("ASISTENTE", color = assistantText, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                        }
                        Text(palette.tagline, color = assistantAccent, fontSize = 10.sp, letterSpacing = 2.sp)
                    }
                }
                Button(
                    onClick = onBack,
                    colors = ButtonDefaults.buttonColors(containerColor = assistantPanel, contentColor = assistantText)
                ) { Text("VOLVER") }
            }

            if (!modelReady) {
                Column(
                    modifier = Modifier.fillMaxWidth().background(assistantPanel, RoundedCornerShape(palette.cornerDp.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("MODELO NO INSTALADO", color = assistantAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Gemma 3 1B INT4 ocupa aproximadamente 584 MB. Por licencia, el modelo no se incluye en la APK.",
                        color = assistantText, fontSize = 13.sp
                    )
                    Text(
                        "El archivo esperado se llama gemma3-1b-it-int4.litertlm. El repositorio exige revisar sus condiciones antes de acceder al archivo. Si no tiene capacidad legal para aceptar esos términos, un adulto responsable debe revisarlos y gestionar el acceso.",
                        color = assistantMuted, fontSize = 11.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenTerms, colors = ButtonDefaults.buttonColors(containerColor = assistantPanel)) {
                            Text("LICENCIA", color = assistantAccent, fontSize = 10.sp)
                        }
                        Button(onClick = onOpenModelInfo, colors = ButtonDefaults.buttonColors(containerColor = assistantAccent)) {
                            Text("FICHA OFICIAL", color = assistantBackground, fontSize = 10.sp)
                        }
                    }
                    Button(
                        onClick = onImportModel,
                        enabled = !importing,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = assistantAccent, contentColor = assistantBackground)
                    ) { Text(if (importing) "IMPORTANDO…" else "IMPORTAR ARCHIVO DEL MODELO") }
                    if (importing) {
                        CircularProgressIndicator(progress = { importProgress }, color = assistantAccent)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().background(assistantPanel, RoundedCornerShape(palette.cornerDp.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("GEMMA 3 1B · INSTALADO", color = assistantAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Button(
                        onClick = onPrepareModel,
                        enabled = !busy && !engineReady,
                        colors = ButtonDefaults.buttonColors(containerColor = assistantAccent)
                    ) {
                        Text(if (engineReady) "MOTOR LISTO" else "INICIAR", color = assistantBackground, fontSize = 10.sp)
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
                            color = assistantMuted, fontSize = 13.sp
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
                                if (fromUser) palette.userBubble else assistantPanel,
                                RoundedCornerShape(palette.cornerDp.dp)
                            ).padding(12.dp),
                            color = assistantText,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            Text(status, color = assistantMuted, fontSize = 11.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Escriba a Lino…", color = assistantMuted) },
                    enabled = engineReady && !busy,
                    maxLines = 4,
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = assistantAccent,
                        unfocusedBorderColor = assistantMuted,
                        focusedTextColor = assistantText,
                        unfocusedTextColor = assistantText,
                        cursorColor = assistantAccent,
                        focusedContainerColor = assistantPanel,
                        unfocusedContainerColor = assistantPanel
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() })
                )
                Button(
                    onClick = onVoice,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = assistantPanel, contentColor = assistantAccent)
                ) { Text("MIC", fontSize = 10.sp) }
                Button(
                    onClick = onSend,
                    enabled = engineReady && !busy && draft.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = assistantAccent, contentColor = assistantBackground)
                ) { Text("ENVIAR", fontSize = 10.sp) }
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp, color = assistantAccent)
                    Text("Procesando en el dispositivo…", color = assistantMuted, fontSize = 10.sp)
                }
            }
        }
    }
}
