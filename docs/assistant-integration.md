# Lino assistant integration — foundation

## Current state

Lino HUD currently provides the launcher (favorites, most-used apps, and alphabetical app list). The "ASISTENTE PERSONAL" area is a greeting only; it is not connected to a conversational model.

## Integration approach

Keep the launcher and assistant as separate features inside the same Android app. The assistant should be opened from the existing assistant area, without changing the three launcher sections.

### Phase 1 — conversation interface

- Turn the assistant area into an entry point for a dedicated conversation screen.
- Add a message list, composer, send action, loading state, and clear error states.
- Keep the existing dark visual language and accessibility-friendly touch targets.
- Keep conversation state out of `MainActivity` as much as possible.

### Phase 2 — model connection

- Connect the UI through the provider-neutral `AssistantEngine` contract in `AssistantEngine.kt`.
- Select the model/provider before implementing the network client.
- If a hosted model is selected, route requests through a secure backend. Never package a private API key or service secret in the APK.
- Define what conversation data is sent, how long it is retained, and how the user can clear it before enabling remote processing.
- Handle offline mode, timeouts, rate limits, and malformed responses explicitly.

### Phase 3 — voice

- Add push-to-talk speech recognition and optional text-to-speech after text conversation is stable.
- Request microphone permission only when the user activates voice.
- Keep text interaction available if voice permission is denied or unavailable.

## Architecture boundary

`AssistantMessage` is the conversation data model. `AssistantEngine` is the boundary between the UI and whichever AI service is selected. This lets the interface be built and tested independently of a specific provider.

## Decisions still required

1. Which AI model/provider should power Lino.
2. Whether requests will go through a small private backend or an approved managed integration.
3. Whether conversation history should be session-only initially or saved locally with a clear/delete control.

No live AI provider, microphone access, or remote data transfer is enabled by this foundation commit.
