package com.blkdot.linohud

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
    private val status = mutableStateOf("El asistente funciona en local. Instale el modelo para empezar.")
    private val busy = mutableStateOf(false)
    private val modelReady = mutableStateOf(false)
    private val engineReady = mutableStateOf(false)
    private val importProgress = mutableStateOf(0f)
    private val importing = mutableStateOf(false)
    private var engine: LocalAssistantEngine? = null

    private val modelFile: File
        get() = File(filesDir, "models/gemma3-1b-it-int4.litertlm")

    private val chooseModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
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
                    onPrepareModel = ::prepareModel,
                    onOpenModelInfo = ::openModelInfo,
                    onOpenTerms = ::openTerms,
                    onImportModel = { chooseModel.launch(arrayOf("*/*")) },
                    onBack = ::finish
                )
            }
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
        if (busy.value || importing.value || engineReady.value) return
        if (!modelFile.isFile) {
            status.value = "Primero debe importar el archivo del modelo."
            return
        }
        lifecycleScope.launch {
            busy.value = true
            status.value = "Cargando Gemma en el dispositivo. La primera carga puede tardar."
            try {
                val candidate = LocalAssistantEngine(modelFile, cacheDir)
                candidate.initialize()
                engine = candidate
                engineReady.value = true
                status.value = "Lino está preparado. Las respuestas se generan en este dispositivo."
            } catch (error: Exception) {
                status.value = error.message ?: "No se pudo iniciar el motor local."
            } finally {
                busy.value = false
            }
        }
    }

    private fun sendMessage() {
        val prompt = draft.value.trim()
        if (prompt.isEmpty() || busy.value) return
        val activeEngine = engine
        if (activeEngine == null || !engineReady.value) {
            status.value = "El modelo todavía no está preparado. Impórtelo e inicialice el motor."
            return
        }

        draft.value = ""
        chat.value = chat.value + ChatLine("user", prompt) + ChatLine("assistant", "")
        busy.value = true
        status.value = "Lino está pensando…"

        lifecycleScope.launch {
            try {
                activeEngine.sendMessage(prompt) { chunk ->
                    runOnUiThread {
                        val current = chat.value.toMutableList()
                        if (current.isNotEmpty() && current.last().role == "assistant") {
                            val last = current.last()
                            current[current.lastIndex] = last.copy(text = last.text + chunk)
                            chat.value = current
                        }
                    }
                }
                status.value = "Respuesta generada localmente."
            } catch (error: Exception) {
                status.value = error.message ?: "Se produjo un error al generar la respuesta."
            } finally {
                busy.value = false
            }
        }
    }

    override fun onDestroy() {
        engine?.let { old -> Thread { old.close() }.start() }
        engine = null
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
                            "Cuando el motor esté preparado, podrá conversar con Lino sin enviar sus mensajes a un servidor.",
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
