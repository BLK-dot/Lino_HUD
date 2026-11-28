package com.blkdot.linohud.assistant

/**
 * A single message in an assistant conversation.
 *
 * The conversation UI owns presentation; an AssistantEngine owns generating replies.
 */
data class AssistantMessage(
    val id: String,
    val role: Role,
    val content: String,
    val timestampMillis: Long
) {
    enum class Role {
        USER,
        ASSISTANT
    }
}

/**
 * Provider-neutral boundary between the Lino HUD interface and the future AI service.
 *
 * Implementations must not embed private provider credentials in the Android application.
 */
interface AssistantEngine {
    suspend fun generateReply(
        conversation: List<AssistantMessage>
    ): AssistantReply
}

sealed interface AssistantReply {
    data class Success(val message: String) : AssistantReply
    data class Failure(val reason: FailureReason) : AssistantReply
}

enum class FailureReason {
    NOT_CONFIGURED,
    NETWORK_UNAVAILABLE,
    SERVICE_UNAVAILABLE,
    INVALID_RESPONSE
}
