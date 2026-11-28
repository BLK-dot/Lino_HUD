package com.blkdot.linohud

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * On-device LLM runtime. The model file is stored in app-private storage and is
 * deliberately not packaged inside the APK.
 *
 * The owner must call initialize() before sendMessage(), and close() when done.
 */
class LocalAssistantEngine(
    private val modelFile: File
) : Closeable {

    private var engine: Engine? = null
    private var conversation: Conversation? = null

    suspend fun initialize() = withContext(Dispatchers.IO) {
        check(modelFile.isFile) {
            "No se ha instalado el modelo local de Lino."
        }
        check(engine == null) { "El motor de Lino ya está inicializado." }

        val candidate = Engine(
            EngineConfig(
                modelPath = modelFile.absolutePath,
                backend = Backend.CPU()
            )
        )
        try {
            candidate.initialize()
            val chat = candidate.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(
                        "Eres Lino, un asistente virtual útil, preciso y conciso. " +
                            "Responde en español de España. Si no sabes algo, dilo con claridad."
                    )
                )
            )
            engine = candidate
            conversation = chat
        } catch (error: Throwable) {
            // Do not close an Engine whose initialize() did not complete.
            throw error
        }
    }

    /**
     * Emits text chunks as the local model generates its answer.
     * The caller should collect this off the main thread.
     */
    suspend fun sendMessage(
        prompt: String,
        onText: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        require(prompt.isNotBlank()) { "El mensaje está vacío." }
        val activeConversation = checkNotNull(conversation) {
            "El motor local de Lino todavía no está preparado."
        }
        activeConversation.sendMessageAsync(prompt).collect { message ->
            onText(message.toString())
        }
    }

    override fun close() {
        conversation?.close()
        conversation = null
        engine?.close()
        engine = null
    }
}
